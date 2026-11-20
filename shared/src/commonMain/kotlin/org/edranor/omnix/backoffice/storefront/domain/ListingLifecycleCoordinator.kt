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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.validationIssues
import kotlin.random.Random

enum class ListingValidationFailureKind {
    ZERO_PRICE,
    MISSING_IMAGES,
    MISSING_CATALOG_METADATA,
}

sealed class ListingPublishOutcome {
    data class Published(
        val response: ListingResponse,
        val payload: ListingPayload,
        val payloadJson: String,
    ) : ListingPublishOutcome()

    data class ValidationFailed(
        val kind: ListingValidationFailureKind,
        val message: String,
        val details: List<String> = emptyList(),
    ) : ListingPublishOutcome()

    data class RemoteRejected(
        val errorDetail: String,
        val isConnectivityFailure: Boolean,
    ) : ListingPublishOutcome()
}

sealed class ListingUpdateOutcome {
    data class Updated(
        val response: ListingResponse,
        val payload: ListingPayload,
        val payloadJson: String,
        val remoteWarning: String? = null,
    ) : ListingUpdateOutcome()

    data class ValidationFailed(
        val kind: ListingValidationFailureKind,
        val message: String,
    ) : ListingUpdateOutcome()

    data class RemoteRejected(
        val errorDetail: String,
        val isConnectivityFailure: Boolean,
    ) : ListingUpdateOutcome()
}

/**
 * Single source of truth for 3-way listing lifecycle operations (publish, revise/update, and status transitions) across:
 *  1. Local BackOffice database (`backoffice.db` -> `storefront_listing` + `sync_event_log`)
 *  2. Local Omnix Warehouse database (`omnix.db` -> `inventory_item` + `inventory_item_storefront`)
 *  3. Remote Storefront API (`POST /api/v1/listings`, `PUT / DELETE /api/v1/listings/{id}`, `/api/v1/images`)
 */
class ListingLifecycleCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    },
) {
    fun isZeroPriceAllowed(): Boolean =
        repository.getSetting("allow_zero_price_items")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false

    fun resolveMinEbayItemValue(): Double =
        repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull()
            ?: ChannelPolicy.DEFAULT_MIN_EBAY_VALUE

    fun resolveOrAssignSku(
        inventoryItemId: String,
        categoryCode: String?,
        categoryName: String? = null,
        existingListing: Storefront_listing? = repository.getListing(inventoryItemId),
        candidateSku: String? = null,
    ): String {
        val prefix = SkuGenerator.resolveCategoryPrefix(
            categoryCode = categoryCode,
            categoryName = categoryName,
        )
        val highestSeq = repository.getMaxSkuNumber(prefix)
        return SkuGenerator.resolveOrGenerateSku(
            inventoryItemId = inventoryItemId,
            categoryPrefix = prefix,
            existingSkuForThisItem = existingListing?.sku ?: candidateSku,
            highestSequenceNumberForPrefix = highestSeq,
        )
    }

    /**
     * Checks which of [imageHashes] are missing on the remote Storefront and uploads their binaries
     * from the local Omnix Warehouse in bounded parallel batches.
     */
    suspend fun syncMissingImages(
        baseUrl: String,
        token: String,
        imageHashes: List<String>,
        onMissingFound: ((missingCount: Int) -> Unit)? = null,
    ) {
        val distinctHashes = imageHashes.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (distinctHashes.isEmpty() || !warehouseGateway.isAvailable()) return

        val checkRes = apiClient.checkImages(baseUrl, token, distinctHashes)
        checkRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        val missing = checkRes.getOrDefault(emptyList())
        if (missing.isEmpty()) return

        onMissingFound?.invoke(missing.size)
        val bytesByHash = try {
            warehouseGateway.getImageBytesBatch(missing)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
        if (bytesByHash.isEmpty()) return

        coroutineScope {
            for (uploadGroup in missing.chunked(6)) {
                uploadGroup.mapNotNull { missingHash ->
                    val bytes = bytesByHash[missingHash] ?: return@mapNotNull null
                    async {
                        val upRes = apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                        upRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                    }
                }.awaitAll()
            }
        }
    }

    /**
     * Validates, assigns SKU, resolves channel policy, uploads missing images, publishes to Storefront,
     * and persists 3-way state + sync log for a [WarehouseItemSummary].
     */
    suspend fun publishWarehouseItem(
        item: WarehouseItemSummary,
        channelOverrideParam: String? = null,
        askingPriceOverride: Double? = null,
        requireCatalogMetadata: Boolean = false,
        skipDuplicateInvalidMarking: Boolean = false,
        markInvalidOnConnectivityFailure: Boolean = false,
        validationNotePrefix: String = "Publishing validation failed",
        rejectionNotePrefix: String = "Storefront publishing rejected",
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        eventId: String? = null,
        eventSummaryBuilder: (suspend (payload: ListingPayload, assignedSku: String, payloadJson: String) -> String)? = null,
        onBeforeUploadImages: ((assignedSku: String, missingCount: Int) -> Unit)? = null,
        onBeforePublish: ((assignedSku: String) -> Unit)? = null,
    ): ListingPublishOutcome {
        val explicitOverride = ChannelPolicy.normalizeChannel(channelOverrideParam)
        if (explicitOverride != null) {
            warehouseGateway.setItemChannelOverride(item.inventoryItemId, explicitOverride)
        }

        val effectiveAskingPrice = askingPriceOverride ?: item.askingPrice ?: item.purchasePrice
        val validationFailure = validateListingInput(
            inventoryItemId = item.inventoryItemId,
            askingPrice = effectiveAskingPrice,
            hasImages = item.images.isNotEmpty(),
            warehouseItemForMetadataCheck = item,
            requireCatalogMetadata = requireCatalogMetadata,
            currentItemStatus = item.status,
            skipDuplicateInvalidMarking = skipDuplicateInvalidMarking,
            validationNotePrefix = validationNotePrefix,
        )
        if (validationFailure != null) return validationFailure

        if (skipDuplicateInvalidMarking && item.status == "FOR_SALE_INVALID") {
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.MISSING_CATALOG_METADATA,
                message = "Item is currently marked FOR_SALE_INVALID.",
            )
        }

        val existingListing = repository.getListing(item.inventoryItemId)
        val assignedSku = resolveOrAssignSku(
            inventoryItemId = item.inventoryItemId,
            categoryCode = item.categoryCode,
            categoryName = item.categoryName,
            existingListing = existingListing,
            candidateSku = item.sku,
        )

        val minEbayVal = resolveMinEbayItemValue()
        val resolvedChannel = ChannelPolicy.resolveForItem(
            item = item,
            minEbayItemValue = minEbayVal,
            explicitOverrideParam = explicitOverride,
            askingPriceOverride = effectiveAskingPrice,
        ).effectiveChannel

        val payload = StorefrontPayloadBuilder.buildListingPayload(
            item = item,
            sku = assignedSku,
            targetChannel = resolvedChannel,
            askingPrice = effectiveAskingPrice,
        )

        return executePublishAndPersist(
            inventoryItemId = item.inventoryItemId,
            assignedSku = assignedSku,
            payload = payload,
            existingListing = existingListing,
            listingTitleOverride = item.title,
            sellerNotes = item.sellerNotes,
            baseUrlOverride = baseUrlOverride,
            tokenOverride = tokenOverride,
            timestamp = timestamp,
            rejectionNotePrefix = rejectionNotePrefix,
            markInvalidOnConnectivityFailure = markInvalidOnConnectivityFailure,
            eventId = eventId,
            eventSummaryBuilder = eventSummaryBuilder ?: { builtPayload, sku, _ ->
                "Published item ${item.title} with SKU $sku on ${builtPayload.targetChannel}."
            },
            onBeforeUploadImages = onBeforeUploadImages,
            onBeforePublish = onBeforePublish,
        )
    }

    /**
     * Validates, assigns SKU, resolves channel policy, uploads missing images, publishes to Storefront,
     * and persists 3-way state + sync log for an incoming [ListingPayload] (e.g., from local IPC API).
     */
    suspend fun publishListingPayload(
        payload: ListingPayload,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        validationNotePrefix: String = "Publishing validation failed",
        rejectionNotePrefix: String = "Storefront publishing rejected",
        markInvalidOnConnectivityFailure: Boolean = false,
        eventId: String? = null,
        eventSummaryBuilder: (suspend (payload: ListingPayload, assignedSku: String, payloadJson: String) -> String)? = null,
    ): ListingPublishOutcome {
        val inventoryItemId = payload.inventoryItemId
        val validationFailure = validateListingInput(
            inventoryItemId = inventoryItemId,
            askingPrice = payload.pricing.askingPrice,
            hasImages = payload.item.imageHashes.isNotEmpty(),
            validationNotePrefix = validationNotePrefix,
        )
        if (validationFailure != null) return validationFailure

        val existingListing = repository.getListing(inventoryItemId)
        val whItem = loadWarehouseItemOrNull(inventoryItemId)
        val assignedSku = resolveOrAssignSku(
            inventoryItemId = inventoryItemId,
            categoryCode = payload.item.categoryCode ?: whItem?.categoryCode,
            categoryName = whItem?.categoryName,
            existingListing = existingListing,
            candidateSku = payload.sku ?: whItem?.sku,
        )

        val routedChannel = resolveEffectiveChannel(
            requestedChannel = payload.targetChannel,
            channelOverride = whItem?.channelOverride,
            countryCode = payload.item.countryCode ?: whItem?.countryCode,
            countryName = payload.item.countryName ?: whItem?.countryName,
            askingPrice = payload.pricing.askingPrice,
        )

        val effectivePayload = payload.copy(
            sku = assignedSku,
            targetChannel = routedChannel,
            item = payload.item.copy(sku = assignedSku),
        )

        return executePublishAndPersist(
            inventoryItemId = inventoryItemId,
            assignedSku = assignedSku,
            payload = effectivePayload,
            existingListing = existingListing,
            listingTitleOverride = effectivePayload.item.title,
            sellerNotes = effectivePayload.item.sellerNotes,
            baseUrlOverride = baseUrlOverride,
            tokenOverride = tokenOverride,
            timestamp = timestamp,
            rejectionNotePrefix = rejectionNotePrefix,
            markInvalidOnConnectivityFailure = markInvalidOnConnectivityFailure,
            eventId = eventId,
            eventSummaryBuilder = eventSummaryBuilder ?: { builtPayload, sku, _ ->
                "Published item ${builtPayload.item.title} with SKU $sku on ${builtPayload.targetChannel}."
            },
        )
    }

    /**
     * Validates (optional), syncs missing images, updates remote Storefront listing, and persists
     * 3-way state + sync log for an existing listing revision/update.
     */
    suspend fun updateListingPayload(
        payload: ListingPayload,
        storefrontListingIdHint: String? = null,
        validateInput: Boolean = true,
        syncImages: Boolean = true,
        failOnRemoteError: Boolean = true,
        routeChannelThroughPolicy: Boolean = false,
        listingTitleOverride: String? = payload.item.title,
        fallbackShowcaseUrl: String? = null,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        validationNotePrefix: String = "Listing update validation failed",
        eventType: String? = "LISTING_REVISED",
        eventId: String? = null,
        eventSummaryBuilder: (suspend (effectivePayload: ListingPayload, immutableSku: String, payloadJson: String) -> String)? = null,
    ): ListingUpdateOutcome {
        if (validateInput) {
            val validationFailure = validateListingInput(
                inventoryItemId = payload.inventoryItemId,
                askingPrice = payload.pricing.askingPrice,
                hasImages = payload.item.imageHashes.isNotEmpty(),
                validationNotePrefix = validationNotePrefix,
            )
            if (validationFailure != null) {
                return ListingUpdateOutcome.ValidationFailed(
                    kind = validationFailure.kind,
                    message = validationFailure.message,
                )
            }
        }

        val existing = repository.getListing(payload.inventoryItemId)
            ?: storefrontListingIdHint?.takeIf { it.isNotBlank() }?.let { repository.getListingByStorefrontId(it) }

        val immutableSku = existing?.sku?.takeIf { it.isNotBlank() }
            ?: payload.sku?.takeIf { it.isNotBlank() }
            ?: ""
        val whItem = if (routeChannelThroughPolicy) loadWarehouseItemOrNull(payload.inventoryItemId) else null
        val routedChannel = if (routeChannelThroughPolicy) {
            resolveEffectiveChannel(
                requestedChannel = payload.targetChannel,
                channelOverride = whItem?.channelOverride,
                countryCode = payload.item.countryCode ?: whItem?.countryCode,
                countryName = payload.item.countryName ?: whItem?.countryName,
                askingPrice = payload.pricing.askingPrice,
            )
        } else {
            payload.targetChannel
        }

        val targetStatus = payload.status?.takeIf { it.isNotBlank() }
            ?: existing?.listing_status?.takeIf { it.isNotBlank() }
            ?: "ACTIVE"
        val remoteId = existing?.storefront_listing_id?.takeIf { it.isNotBlank() }
            ?: payload.storefrontListingId?.takeIf { it.isNotBlank() }
            ?: storefrontListingIdHint?.takeIf { it.startsWith("lst_") }

        val effectivePayload = payload.copy(
            sku = immutableSku.ifBlank { payload.sku },
            targetChannel = routedChannel,
            storefrontListingId = remoteId ?: payload.storefrontListingId,
            status = targetStatus,
            item = payload.item.copy(sku = immutableSku.ifBlank { payload.item.sku }),
        )

        val (sfUrl, sfToken) = resolveCredentials(baseUrlOverride, tokenOverride)
        var showcaseUrl = existing?.showcase_url ?: fallbackShowcaseUrl
        var channelResult = ChannelListingResult(channel = effectivePayload.targetChannel)
        var remoteWarning: String? = null

        if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
            if (syncImages) {
                syncMissingImages(
                    baseUrl = sfUrl,
                    token = sfToken,
                    imageHashes = effectivePayload.item.imageHashes.map { it.hash },
                )
            }

            val remoteIdForUpdate = remoteId
                ?: effectivePayload.inventoryItemId.takeIf { !failOnRemoteError && it.isNotBlank() }
            if (!remoteIdForUpdate.isNullOrBlank()) {
                val updRes = try {
                    apiClient.updateListing(sfUrl, sfToken, remoteIdForUpdate, effectivePayload)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                updRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }

                if (updRes.isSuccess) {
                    val r = updRes.getOrThrow()
                    showcaseUrl = r.showcaseUrl ?: showcaseUrl
                    channelResult = r.channelResult ?: channelResult
                } else {
                    val err = updRes.exceptionOrNull()?.message ?: "Storefront listing update failed"
                    if (failOnRemoteError) {
                        return ListingUpdateOutcome.RemoteRejected(
                            errorDetail = err,
                            isConnectivityFailure = isConnectivityFailure(err),
                        )
                    } else {
                        remoteWarning = err
                    }
                }
            }
        }

        val payloadJson = json.encodeToString(ListingPayload.serializer(), effectivePayload)
        repository.saveListing(
            inventoryItemId = effectivePayload.inventoryItemId,
            storefrontListingId = remoteId,
            sku = immutableSku,
            targetChannel = effectivePayload.targetChannel,
            showcaseUrl = showcaseUrl,
            listingStatus = targetStatus,
            askingPrice = effectivePayload.pricing.askingPrice,
            currency = effectivePayload.pricing.currency,
            allowBestOffer = effectivePayload.pricing.bestOffer?.enabled == true,
            autoAcceptPrice = effectivePayload.pricing.bestOffer?.autoAcceptPrice,
            minimumOfferPrice = effectivePayload.pricing.bestOffer?.minimumOfferPrice,
            listingTitleOverride = listingTitleOverride,
            sellerNotes = effectivePayload.item.sellerNotes,
            payloadJson = payloadJson,
            lastSyncedAt = timestamp,
        )

        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = effectivePayload.inventoryItemId,
            storefrontListingId = remoteId,
            sku = immutableSku,
            status = targetStatus,
            askingPrice = effectivePayload.pricing.askingPrice,
            showcaseUrl = showcaseUrl,
            targetChannel = effectivePayload.targetChannel,
        )

        if (eventType != null) {
            val summary = eventSummaryBuilder?.invoke(effectivePayload, immutableSku, payloadJson)
                ?: "Revised listing ${immutableSku.ifBlank { effectivePayload.inventoryItemId }} on ${effectivePayload.targetChannel}."
            repository.logSyncEvent(
                eventId = eventId ?: "evt_upd_${effectivePayload.inventoryItemId}_${randomHexId(8)}",
                timestamp = timestamp,
                eventType = eventType,
                inventoryItemId = effectivePayload.inventoryItemId,
                channel = effectivePayload.targetChannel,
                summary = summary,
                rawPayloadJson = payloadJson,
            )
        }

        return ListingUpdateOutcome.Updated(
            response = ListingResponse(
                storefrontListingId = remoteId ?: storefrontListingIdHint?.takeIf { it.isNotBlank() } ?: effectivePayload.inventoryItemId,
                inventoryItemId = effectivePayload.inventoryItemId,
                sku = immutableSku,
                status = targetStatus,
                showcaseUrl = showcaseUrl,
                channelResult = channelResult,
            ),
            payload = effectivePayload,
            payloadJson = payloadJson,
            remoteWarning = remoteWarning,
        )
    }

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
            try {
                json.decodeFromString(ListingPayload.serializer(), raw)
            } catch (_: Exception) {
                null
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
            listingStatus = "RESERVED",
            lastSyncedAt = timestamp,
        )
        warehouseGateway.markItemReserved(inventoryItemId)
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = listing?.storefront_listing_id,
            sku = listing?.sku ?: fallbackSku,
            status = "RESERVED",
            askingPrice = listing?.asking_price ?: agreedPrice,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = "RESERVED",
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
    suspend fun transitionToSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String = BackofficeRepository.currentIsoTimestamp(),
        soldTo: String?,
        fallbackSku: String? = null,
        fallbackTitle: String? = null,
        currency: String? = null,
        updateListingAskingPrice: Boolean = false,
        syncRemote: Boolean = true,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        onRemoteWarning: ((String) -> Unit)? = null,
    ): Storefront_listing? {
        val listing = repository.getListing(inventoryItemId)
        repository.updateListingStatus(
            inventoryItemId = inventoryItemId,
            listingStatus = "SOLD",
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
            status = "SOLD",
            askingPrice = soldPrice?.takeIf { it > 0.0 } ?: listing?.asking_price,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = "SOLD",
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
    suspend fun transitionToActive(
        inventoryItemId: String,
        timestamp: String = BackofficeRepository.currentIsoTimestamp(),
        fallbackStorefrontId: String? = null,
        fallbackSku: String? = null,
        fallbackTitle: String? = null,
        fallbackPrice: Double? = null,
        currency: String? = null,
        expirePendingReservationNotesSuffix: String? = null,
        syncRemote: Boolean = true,
        baseUrlOverride: String? = null,
        tokenOverride: String? = null,
        onRemoteWarning: ((String) -> Unit)? = null,
    ): Storefront_listing? {
        val listing = repository.getListing(inventoryItemId)
        repository.updateListingStatus(
            inventoryItemId = inventoryItemId,
            listingStatus = "ACTIVE",
            lastSyncedAt = timestamp,
        )
        warehouseGateway.markItemActive(inventoryItemId)
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = listing?.storefront_listing_id ?: fallbackStorefrontId,
            sku = listing?.sku ?: fallbackSku,
            status = "ACTIVE",
            askingPrice = listing?.asking_price ?: fallbackPrice,
            showcaseUrl = listing?.showcase_url,
            targetChannel = listing?.target_channel,
        )

        if (expirePendingReservationNotesSuffix != null) {
            val activeReservation = repository.getReservationForInventoryItem(inventoryItemId)
            if (activeReservation != null && activeReservation.status == "PENDING_PAYMENT") {
                repository.updateReservationStatus(
                    reservationId = activeReservation.reservation_id,
                    status = "EXPIRED_RELEASED",
                    completedAt = timestamp,
                    notes = ((activeReservation.notes ?: "") + " $expirePendingReservationNotesSuffix").trim(),
                )
            }
        }

        if (syncRemote) {
            val remoteRes = pushRemoteStatusUpdate(
                inventoryItemId = inventoryItemId,
                targetStatus = "ACTIVE",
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
        warehouseStatusOnEnd: String? = "OWNED",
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
                    status = "DRAFT",
                    askingPrice = null,
                    showcaseUrl = null,
                )
            } else {
                repository.updateListingStatus(resolvedItemId, "ENDED", lastSyncedAt = timestamp)
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = resolvedItemId,
                    storefrontListingId = listing?.storefront_listing_id ?: remoteListingId,
                    sku = listing?.sku,
                    status = "ENDED",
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

    private suspend fun validateListingInput(
        inventoryItemId: String,
        askingPrice: Double?,
        hasImages: Boolean,
        warehouseItemForMetadataCheck: WarehouseItemSummary? = null,
        requireCatalogMetadata: Boolean = false,
        currentItemStatus: String? = null,
        skipDuplicateInvalidMarking: Boolean = false,
        validationNotePrefix: String = "Publishing validation failed",
    ): ListingPublishOutcome.ValidationFailed? {
        val allowZeroPrice = isZeroPriceAllowed()
        val effectivePrice = askingPrice ?: 0.0

        if (effectivePrice <= 0.0 && !allowZeroPrice) {
            if (!skipDuplicateInvalidMarking || currentItemStatus != "FOR_SALE_INVALID") {
                warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = inventoryItemId,
                    note = "$validationNotePrefix: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                    title = "Validation Failed: £0.00 Price",
                )
            }
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.ZERO_PRICE,
                message = "Zero-price (£0.00) listings are not permitted by BackOffice policy.",
            )
        }

        if (!hasImages) {
            if (!skipDuplicateInvalidMarking || currentItemStatus != "FOR_SALE_INVALID") {
                warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = inventoryItemId,
                    note = "$validationNotePrefix: Item has no images attached. At least one image is required.",
                    title = "Validation Failed: Missing Images",
                )
            }
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.MISSING_IMAGES,
                message = "Item has no images attached. At least one image is required by BackOffice policy.",
            )
        }

        if (requireCatalogMetadata && warehouseItemForMetadataCheck != null) {
            val metadataIssues = warehouseItemForMetadataCheck.validationIssues(allowZeroPrice = allowZeroPrice)
                .filterNot {
                    it == "Missing Image(s)" ||
                        it == "£0.00 Asking Price" ||
                        it == warehouseItemForMetadataCheck.lastErrorMessage?.trim()
                }
            if (metadataIssues.isNotEmpty()) {
                val reasonStr = metadataIssues.joinToString(", ")
                if (!skipDuplicateInvalidMarking || currentItemStatus != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = inventoryItemId,
                        note = "$validationNotePrefix: Item is missing required catalog data ($reasonStr).",
                        title = "Validation Failed: $reasonStr",
                    )
                }
                return ListingPublishOutcome.ValidationFailed(
                    kind = ListingValidationFailureKind.MISSING_CATALOG_METADATA,
                    message = "Item is missing required catalog data ($reasonStr).",
                    details = metadataIssues,
                )
            }
        }

        return null
    }

    private suspend fun executePublishAndPersist(
        inventoryItemId: String,
        assignedSku: String,
        payload: ListingPayload,
        existingListing: Storefront_listing?,
        listingTitleOverride: String?,
        sellerNotes: String?,
        baseUrlOverride: String?,
        tokenOverride: String?,
        timestamp: String,
        rejectionNotePrefix: String,
        markInvalidOnConnectivityFailure: Boolean,
        eventId: String?,
        eventSummaryBuilder: suspend (payload: ListingPayload, assignedSku: String, payloadJson: String) -> String,
        onBeforeUploadImages: ((assignedSku: String, missingCount: Int) -> Unit)? = null,
        onBeforePublish: ((assignedSku: String) -> Unit)? = null,
    ): ListingPublishOutcome {
        val (sfUrl, sfToken) = resolveCredentials(baseUrlOverride, tokenOverride)
        var remoteId = existingListing?.storefront_listing_id?.takeIf { it.isNotBlank() }
            ?: payload.storefrontListingId?.takeIf { it.isNotBlank() }
        var showcaseUrl = existingListing?.showcase_url
        var channelResult = ChannelListingResult(channel = payload.targetChannel)

        if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
            syncMissingImages(
                baseUrl = sfUrl,
                token = sfToken,
                imageHashes = payload.item.imageHashes.map { it.hash },
                onMissingFound = { missingCount -> onBeforeUploadImages?.invoke(assignedSku, missingCount) },
            )

            onBeforePublish?.invoke(assignedSku)
            val pubRes = apiClient.publishListing(sfUrl, sfToken, payload)
            pubRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }

            if (pubRes.isSuccess) {
                val resp = pubRes.getOrThrow()
                remoteId = resp.storefrontListingId.takeIf { it.isNotBlank() } ?: remoteId
                showcaseUrl = resp.showcaseUrl ?: showcaseUrl
                channelResult = resp.channelResult ?: channelResult
            } else {
                val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                val connectivity = isConnectivityFailure(errorDetail)
                if (!connectivity || markInvalidOnConnectivityFailure) {
                    warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = inventoryItemId,
                        note = "$rejectionNotePrefix: $errorDetail",
                        title = "Publishing Error",
                    )
                }
                return ListingPublishOutcome.RemoteRejected(
                    errorDetail = errorDetail,
                    isConnectivityFailure = connectivity,
                )
            }
        }

        val resolvedRemoteId = remoteId?.takeIf { it.isNotBlank() } ?: "lst_${randomHexId(10)}"
        val persistedPayload = payload.copy(
            storefrontListingId = resolvedRemoteId,
            sku = assignedSku,
            status = "ACTIVE",
        )
        val payloadJson = json.encodeToString(ListingPayload.serializer(), persistedPayload)

        repository.saveListing(
            inventoryItemId = inventoryItemId,
            storefrontListingId = resolvedRemoteId,
            sku = assignedSku,
            targetChannel = persistedPayload.targetChannel,
            showcaseUrl = showcaseUrl,
            listingStatus = "ACTIVE",
            askingPrice = persistedPayload.pricing.askingPrice,
            currency = persistedPayload.pricing.currency,
            allowBestOffer = persistedPayload.pricing.bestOffer?.enabled == true,
            autoAcceptPrice = persistedPayload.pricing.bestOffer?.autoAcceptPrice,
            minimumOfferPrice = persistedPayload.pricing.bestOffer?.minimumOfferPrice,
            listingTitleOverride = listingTitleOverride,
            sellerNotes = sellerNotes,
            payloadJson = payloadJson,
            lastSyncedAt = timestamp,
        )

        warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE")
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = resolvedRemoteId,
            sku = assignedSku,
            status = "ACTIVE",
            askingPrice = persistedPayload.pricing.askingPrice,
            showcaseUrl = showcaseUrl,
            targetChannel = persistedPayload.targetChannel,
        )

        val summary = eventSummaryBuilder(persistedPayload, assignedSku, payloadJson)
        repository.logSyncEvent(
            eventId = eventId ?: "evt_pub_${inventoryItemId}_${randomHexId(8)}",
            timestamp = timestamp,
            eventType = "ITEM_PUBLISHED",
            inventoryItemId = inventoryItemId,
            channel = persistedPayload.targetChannel,
            summary = summary,
            rawPayloadJson = payloadJson,
        )

        return ListingPublishOutcome.Published(
            response = ListingResponse(
                storefrontListingId = resolvedRemoteId,
                inventoryItemId = inventoryItemId,
                sku = assignedSku,
                status = "ACTIVE",
                showcaseUrl = showcaseUrl,
                channelResult = channelResult,
            ),
            payload = persistedPayload,
            payloadJson = payloadJson,
        )
    }

    private fun resolveEffectiveChannel(
        requestedChannel: String,
        channelOverride: String?,
        countryCode: String?,
        countryName: String?,
        askingPrice: Double?,
    ): String {
        val policyRes = ChannelPolicy.resolve(
            countryDefaultChannel = requestedChannel,
            channelOverride = channelOverride,
            countryCode = countryCode,
            countryName = countryName,
            askingPrice = askingPrice,
            minEbayItemValue = resolveMinEbayItemValue(),
        )
        return JurisdictionPolicy.evaluateChannel(
            requestedChannel = policyRes.effectiveChannel,
            countryCode = countryCode,
            countryName = countryName,
        ).effectiveChannel
    }

    private suspend fun loadWarehouseItemOrNull(inventoryItemId: String): WarehouseItemSummary? {
        if (inventoryItemId.isBlank() || !warehouseGateway.isAvailable()) return null
        return try {
            warehouseGateway.getItemById(inventoryItemId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveCredentials(
        baseUrlOverride: String?,
        tokenOverride: String?,
    ): Pair<String?, String?> {
        val url = baseUrlOverride?.takeIf { it.isNotBlank() } ?: repository.getSetting("storefront_url")
        val token = tokenOverride?.takeIf { it.isNotBlank() } ?: repository.getSetting("storefront_token")
        return url to token
    }

    companion object {
        private const val HEX_CHARS = "0123456789abcdef"

        internal fun randomHexId(length: Int): String =
            CharArray(length) { HEX_CHARS[Random.nextInt(HEX_CHARS.length)] }.concatToString()

        fun isConnectivityFailure(errorMessage: String): Boolean {
            val lower = errorMessage.lowercase()
            return lower.contains("failed to connect") ||
                lower.contains("connection refused") ||
                lower.contains("connectexception") ||
                lower.contains("sockettimeoutexception") ||
                lower.contains("socket timeout") ||
                lower.contains("connect timeout") ||
                lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("unresolvedaddressexception") ||
                lower.contains("connection reset") ||
                lower.contains("eofexception") ||
                lower.contains("network is unreachable") ||
                lower.contains("no route to host") ||
                lower.contains("storefront offline")
        }
    }
}
