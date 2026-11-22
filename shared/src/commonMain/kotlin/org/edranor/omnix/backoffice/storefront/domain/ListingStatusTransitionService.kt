/*
 * Copyright (C) 2026 Robert Scott
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

data class TransitionToSoldRequest(
    val inventoryItemId: String,
    val soldPrice: Double?,
    val soldDate: String = BackofficeRepository.currentIsoTimestamp(),
    val soldTo: String?,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val currency: String? = null,
    val updateListingAskingPrice: Boolean = false,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)

data class TransitionToActiveRequest(
    val inventoryItemId: String,
    val timestamp: String = BackofficeRepository.currentIsoTimestamp(),
    val fallbackStorefrontId: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val fallbackPrice: Double? = null,
    val currency: String? = null,
    val expirePendingReservationNotesSuffix: String? = null,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)

internal class ListingStatusTransitionService(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val json: Json,
    private val resolveCredentials: (baseUrlOverride: String?, tokenOverride: String?) -> Pair<String?, String?>,
) {
    /**
     * Builds a complete [ListingPayload] for [targetStatus] by preserving all existing item metadata,
     * images, attributes, and pricing from [existingListing] if present, or falling back to minimal fields.
     */
    fun buildStatusPayload(
        inventoryItemId: String,
        targetStatus: String,
        existingListing: Storefront_listing? = repository.getListing(inventoryItemId),
        fallbackStorefrontId: String? = null,
        fallbackSku: String? = null,
        fallbackTitle: String? = null,
        fallbackPrice: Double? = null,
        fallbackCurrency: String? = null,
        fallbackChannel: String? = null,
    ): ListingPayload {
        val remoteId = existingListing?.storefront_listing_id?.takeIf { it.isNotBlank() }
            ?: fallbackStorefrontId?.takeIf { it.isNotBlank() }
            ?: inventoryItemId
        val resolvedSku = existingListing?.sku?.takeIf { it.isNotBlank() }
            ?: fallbackSku?.takeIf { it.isNotBlank() }
        val resolvedPrice = fallbackPrice
            ?: existingListing?.asking_price
        val resolvedCurrency = existingListing?.currency?.takeIf { it.isNotBlank() }
            ?: fallbackCurrency?.takeIf { it.isNotBlank() }
            ?: "GBP"
        val resolvedChannel = existingListing?.target_channel?.takeIf { it.isNotBlank() }
            ?: fallbackChannel?.takeIf { it.isNotBlank() }
            ?: "DIRECT"
        val resolvedTitle = existingListing?.listing_title_override?.takeIf { it.isNotBlank() }
            ?: fallbackTitle?.takeIf { it.isNotBlank() }
            ?: "Item Listing"

        val decoded = existingListing?.payload_json?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatchingNonFatal("ListingLifecycle", "Failed to decode cached listing payload for $inventoryItemId", null) {
                json.decodeFromString(ListingPayload.serializer(), raw)
            }
        }

        return if (decoded != null) {
            val updatedPricing = if (fallbackPrice != null) {
                decoded.pricing.copy(askingPrice = fallbackPrice)
            } else {
                decoded.pricing
            }
            decoded.copy(
                storefrontListingId = remoteId,
                sku = resolvedSku ?: decoded.sku,
                pricing = updatedPricing,
                status = targetStatus,
            )
        } else {
            ListingPayload(
                inventoryItemId = inventoryItemId,
                targetChannel = resolvedChannel,
                pricing = ListingPricing(askingPrice = resolvedPrice, currency = resolvedCurrency),
                item = ListingItemDetails(title = resolvedTitle, sku = resolvedSku),
                sku = resolvedSku,
                storefrontListingId = remoteId,
                status = targetStatus,
            )
        }
    }

    /**
     * Transitions an item across all 3 stores to `RESERVED` (on hold).
     */
    suspend fun transitionToReserved(
        inventoryItemId: String,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        fallbackSku: String? = null,
        fallbackTitle: String? = null,
        agreedPrice: Double? = null,
        currency: String? = null,
        syncRemote: Boolean = true,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        onRemoteWarning: ((String) -> Unit)? = null,
    ): Storefront_listing? {
        val listing = repository.getListing(inventoryItemId)
        repository.updateListingStatus(
            inventoryItemId = inventoryItemId,
            listingStatus = BackofficeListingStatus.RESERVED.name,
            lastSyncedAt = timestamp,
        )
        warehouseGateway.markItemReserved(inventoryItemId)
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = listing?.storefront_listing_id,
            sku = listing?.sku ?: fallbackSku,
            status = BackofficeListingStatus.RESERVED.name,
            askingPrice = listing?.asking_price ?: agreedPrice,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = BackofficeListingStatus.RESERVED.name,
                existingListing = listing,
                fallbackSku = fallbackSku,
                fallbackTitle = fallbackTitle,
                fallbackPrice = agreedPrice,
                fallbackCurrency = currency,
                baseUrlOverride = baseUrlOverride,
                tokenOverride = tokenOverride,
            )
            if (remoteRes?.isFailure == true) {
                onRemoteWarning?.invoke(
                    remoteRes.exceptionOrNull()?.message ?: "Storefront hold sync failed",
                )
            }
        }
        return listing
    }

    /**
     * Transitions an item across all 3 stores to `SOLD`.
     */
    suspend fun transitionToSold(request: TransitionToSoldRequest): Storefront_listing? {
        val inventoryItemId = request.inventoryItemId
        val soldPrice = request.soldPrice
        val soldDate = request.soldDate
        val soldTo = request.soldTo
        val fallbackSku = request.fallbackSku
        val fallbackTitle = request.fallbackTitle
        val currency = request.currency
        val updateListingAskingPrice = request.updateListingAskingPrice
        val syncRemote = request.syncRemote
        val baseUrlOverride = request.baseUrlOverride
        val tokenOverride = request.tokenOverride
        val onRemoteWarning = request.onRemoteWarning
        val listing = repository.getListing(inventoryItemId)
        repository.updateListingStatus(
            inventoryItemId = inventoryItemId,
            listingStatus = BackofficeListingStatus.SOLD.name,
            askingPrice = if (updateListingAskingPrice) soldPrice?.takeIf { it > 0.0 } else null,
            lastSyncedAt = soldDate,
        )
        warehouseGateway.markItemSold(
            inventoryItemId = inventoryItemId,
            soldPrice = soldPrice,
            soldDate = soldDate,
            soldTo = soldTo,
        )
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = listing?.storefront_listing_id,
            sku = listing?.sku ?: fallbackSku,
            status = BackofficeListingStatus.SOLD.name,
            askingPrice = soldPrice?.takeIf { it > 0.0 } ?: listing?.asking_price,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = BackofficeListingStatus.SOLD.name,
                existingListing = listing,
                fallbackSku = fallbackSku,
                fallbackTitle = fallbackTitle,
                fallbackPrice = soldPrice ?: listing?.asking_price,
                fallbackCurrency = currency,
                baseUrlOverride = baseUrlOverride,
                tokenOverride = tokenOverride,
            )
            if (remoteRes?.isFailure == true) {
                onRemoteWarning?.invoke(
                    remoteRes.exceptionOrNull()?.message ?: "Storefront sold sync failed",
                )
            }
        }
        return listing
    }

    /**
     * Transitions an item across all 3 stores back to `ACTIVE` (for sale), e.g., when releasing a hold or relisting.
     */
    suspend fun transitionToActive(request: TransitionToActiveRequest): Storefront_listing? {
        val inventoryItemId = request.inventoryItemId
        val timestamp = request.timestamp
        val fallbackStorefrontId = request.fallbackStorefrontId
        val fallbackSku = request.fallbackSku
        val fallbackTitle = request.fallbackTitle
        val fallbackPrice = request.fallbackPrice
        val currency = request.currency
        val expirePendingReservationNotesSuffix = request.expirePendingReservationNotesSuffix
        val syncRemote = request.syncRemote
        val baseUrlOverride = request.baseUrlOverride
        val tokenOverride = request.tokenOverride
        val onRemoteWarning = request.onRemoteWarning
        val listing = repository.getListing(inventoryItemId)
        repository.updateListingStatus(
            inventoryItemId = inventoryItemId,
            listingStatus = BackofficeListingStatus.ACTIVE.name,
            lastSyncedAt = timestamp,
        )
        warehouseGateway.markItemActive(inventoryItemId)
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = listing?.storefront_listing_id ?: fallbackStorefrontId,
            sku = listing?.sku ?: fallbackSku,
            status = BackofficeListingStatus.ACTIVE.name,
            askingPrice = listing?.asking_price ?: fallbackPrice,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (expirePendingReservationNotesSuffix != null) {
            val activeReservation = repository.getReservationForInventoryItem(inventoryItemId)
            if (activeReservation != null && activeReservation.status == ReservationStatus.PENDING_PAYMENT.name) {
                repository.updateReservationStatus(
                    reservationId = activeReservation.reservation_id,
                    status = ReservationStatus.EXPIRED_RELEASED.name,
                    completedAt = timestamp,
                    notes = ((activeReservation.notes ?: "") + " $expirePendingReservationNotesSuffix").trim(),
                )
            }
        }

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = BackofficeListingStatus.ACTIVE.name,
                existingListing = listing,
                fallbackStorefrontId = fallbackStorefrontId,
                fallbackSku = fallbackSku,
                fallbackTitle = fallbackTitle,
                fallbackPrice = fallbackPrice,
                fallbackCurrency = currency,
                baseUrlOverride = baseUrlOverride,
                tokenOverride = tokenOverride,
            )
            if (remoteRes?.isFailure == true) {
                onRemoteWarning?.invoke(
                    remoteRes.exceptionOrNull()?.message ?: "Storefront activation sync failed",
                )
            }
        }
        return listing
    }

    /**
     * Transitions an item across all 3 stores to `ENDED` (defaulting warehouse status to [warehouseStatusOnEnd],
     * or leaving warehouse item status unchanged when [warehouseStatusOnEnd] is null),
     * or purges the listing record if [purge] is true.
     */
    suspend fun transitionToEnded(
        inventoryItemId: String?,
        storefrontListingIdOverride: String? = null,
        purge: Boolean = false,
        warehouseStatusOnEnd: String? = WarehouseItemStatus.OWNED.name,
        askingPriceOverride: Double? = null,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        syncRemote: Boolean = true,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        onRemoteWarning: ((String) -> Unit)? = null,
    ): Storefront_listing? {
        val listing = inventoryItemId?.takeIf { it.isNotBlank() }?.let { repository.getListing(it) }
            ?: storefrontListingIdOverride?.takeIf { it.isNotBlank() }?.let { repository.getListingByStorefrontId(it) }
        val resolvedItemId = listing?.inventory_item_id ?: inventoryItemId?.takeIf { it.isNotBlank() }
        val remoteListingId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() }
            ?: storefrontListingIdOverride?.takeIf { it.isNotBlank() }

        if (syncRemote && !remoteListingId.isNullOrBlank()) {
            val (sfUrl, sfToken) = resolveCredentials(baseUrlOverride, tokenOverride)
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                try {
                    val res = apiClient.endListing(sfUrl, sfToken, remoteListingId, purge)
                    res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                    if (res.isFailure) {
                        onRemoteWarning?.invoke(res.exceptionOrNull()?.message ?: "Storefront end-listing sync failed")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onRemoteWarning?.invoke(e.message ?: "Storefront end-listing sync failed")
                }
            }
        }

        if (!resolvedItemId.isNullOrBlank()) {
            if (!warehouseStatusOnEnd.isNullOrBlank()) {
                warehouseGateway.markItemStatus(resolvedItemId, warehouseStatusOnEnd)
            }
            if (purge) {
                repository.deleteListing(resolvedItemId)
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = resolvedItemId,
                    storefrontListingId = null,
                    sku = listing?.sku,
                    status = BackofficeListingStatus.DRAFT.name,
                    askingPrice = null,
                    showcaseUrl = null,
                )
            } else {
                repository.updateListingStatus(resolvedItemId, BackofficeListingStatus.ENDED.name, lastSyncedAt = timestamp)
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = resolvedItemId,
                    storefrontListingId = listing?.storefront_listing_id ?: remoteListingId,
                    sku = listing?.sku,
                    status = BackofficeListingStatus.ENDED.name,
                    askingPrice = askingPriceOverride ?: listing?.asking_price,
                    showcaseUrl = listing?.showcase_url,
                    targetChannel = listing?.target_channel,
                )
            }
        }
        return listing
    }

    /**
     * Pushes a status or price update to the remote Storefront while preserving the full existing payload.
     */
    suspend fun pushRemoteStatusUpdate(
        inventoryItemId: String,
        targetStatus: String,
        existingListing: Storefront_listing? = repository.getListing(inventoryItemId),
        fallbackStorefrontId: String? = null,
        fallbackSku: String? = null,
        fallbackTitle: String? = null,
        fallbackPrice: Double? = null,
        fallbackCurrency: String? = null,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
    ): Result<ListingResponse>? {
        val (sfUrl, sfToken) = resolveCredentials(baseUrlOverride, tokenOverride)
        if (sfUrl.isNullOrBlank() || sfToken.isNullOrBlank()) return null

        val remoteId = existingListing?.storefront_listing_id?.takeIf { it.isNotBlank() }
            ?: fallbackStorefrontId?.takeIf { it.isNotBlank() }
            ?: inventoryItemId.takeIf { it.isNotBlank() }
            ?: return null

        return try {
            val payload = buildStatusPayload(
                inventoryItemId = inventoryItemId.ifBlank { remoteId },
                targetStatus = targetStatus,
                existingListing = existingListing,
                fallbackStorefrontId = remoteId,
                fallbackSku = fallbackSku,
                fallbackTitle = fallbackTitle,
                fallbackPrice = fallbackPrice,
                fallbackCurrency = fallbackCurrency,
            )
            val res = apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
            res.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            res
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
