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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveListingParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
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
    private val json: Json = org.edranor.omnix.backoffice.util.BackofficeJson.Default,
) {
    internal val statusTransitionService = ListingStatusTransitionService(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
        resolveCredentials = ::resolveCredentials,
    )

    fun isZeroPriceAllowed(): Boolean =
        repository.getSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS)?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false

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
        val bytesByHash = runCatchingNonFatal("ListingLifecycle", "Failed to load ${missing.size} missing warehouse image(s)", emptyMap()) {
            warehouseGateway.getImageBytesBatch(missing)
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

        if (skipDuplicateInvalidMarking && item.status == WarehouseItemStatus.FOR_SALE_INVALID.name) {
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

        val resolvedChannel = ChannelPolicy.resolveForItem(item).effectiveChannel
        val payload = StorefrontPayloadBuilder.buildListingPayload(
            item = item,
            sku = assignedSku,
            targetChannel = resolvedChannel,
            askingPrice = effectiveAskingPrice,
        )

        return executePublishAndPersist(
            ExecutePublishParams(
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
            ),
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

        val effectivePayload = payload.copy(
            sku = assignedSku,
            targetChannel = ChannelPolicy.DIRECT_CHANNEL,
            item = payload.item.copy(sku = assignedSku),
        )

        return executePublishAndPersist(
            ExecutePublishParams(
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
            ),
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
        val routedChannel = ChannelPolicy.DIRECT_CHANNEL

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
            SaveListingParams(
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
            ),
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
    ): ListingPayload = statusTransitionService.buildStatusPayload(
        inventoryItemId = inventoryItemId,
        targetStatus = targetStatus,
        existingListing = existingListing,
        fallbackStorefrontId = fallbackStorefrontId,
        fallbackSku = fallbackSku,
        fallbackTitle = fallbackTitle,
        fallbackPrice = fallbackPrice,
        fallbackCurrency = fallbackCurrency,
        fallbackChannel = fallbackChannel,
    )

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
    ): Storefront_listing? = statusTransitionService.transitionToReserved(
        inventoryItemId = inventoryItemId,
        timestamp = timestamp,
        fallbackSku = fallbackSku,
        fallbackTitle = fallbackTitle,
        agreedPrice = agreedPrice,
        currency = currency,
        syncRemote = syncRemote,
        baseUrlOverride = baseUrlOverride,
        tokenOverride = tokenOverride,
        onRemoteWarning = onRemoteWarning,
    )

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
    ): Storefront_listing? = statusTransitionService.transitionToSold(
        inventoryItemId = inventoryItemId,
        soldPrice = soldPrice,
        soldDate = soldDate,
        soldTo = soldTo,
        fallbackSku = fallbackSku,
        fallbackTitle = fallbackTitle,
        currency = currency,
        updateListingAskingPrice = updateListingAskingPrice,
        syncRemote = syncRemote,
        baseUrlOverride = baseUrlOverride,
        tokenOverride = tokenOverride,
        onRemoteWarning = onRemoteWarning,
    )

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
    ): Storefront_listing? = statusTransitionService.transitionToActive(
        inventoryItemId = inventoryItemId,
        timestamp = timestamp,
        fallbackStorefrontId = fallbackStorefrontId,
        fallbackSku = fallbackSku,
        fallbackTitle = fallbackTitle,
        fallbackPrice = fallbackPrice,
        currency = currency,
        expirePendingReservationNotesSuffix = expirePendingReservationNotesSuffix,
        syncRemote = syncRemote,
        baseUrlOverride = baseUrlOverride,
        tokenOverride = tokenOverride,
        onRemoteWarning = onRemoteWarning,
    )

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
    ): Storefront_listing? = statusTransitionService.transitionToEnded(
        inventoryItemId = inventoryItemId,
        storefrontListingIdOverride = storefrontListingIdOverride,
        purge = purge,
        warehouseStatusOnEnd = warehouseStatusOnEnd,
        askingPriceOverride = askingPriceOverride,
        timestamp = timestamp,
        syncRemote = syncRemote,
        baseUrlOverride = baseUrlOverride,
        tokenOverride = tokenOverride,
        onRemoteWarning = onRemoteWarning,
    )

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
    ): Result<ListingResponse>? = statusTransitionService.pushRemoteStatusUpdate(
        inventoryItemId = inventoryItemId,
        targetStatus = targetStatus,
        existingListing = existingListing,
        fallbackStorefrontId = fallbackStorefrontId,
        fallbackSku = fallbackSku,
        fallbackTitle = fallbackTitle,
        fallbackPrice = fallbackPrice,
        fallbackCurrency = fallbackCurrency,
        baseUrlOverride = baseUrlOverride,
        tokenOverride = tokenOverride,
    )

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
            if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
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
            if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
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
                if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                    warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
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

    private data class ExecutePublishParams(
        val inventoryItemId: String,
        val assignedSku: String,
        val payload: ListingPayload,
        val existingListing: Storefront_listing?,
        val listingTitleOverride: String?,
        val sellerNotes: String?,
        val baseUrlOverride: String?,
        val tokenOverride: String?,
        val timestamp: String,
        val rejectionNotePrefix: String,
        val markInvalidOnConnectivityFailure: Boolean,
        val eventId: String?,
        val eventSummaryBuilder: suspend (payload: ListingPayload, assignedSku: String, payloadJson: String) -> String,
        val onBeforeUploadImages: ((assignedSku: String, missingCount: Int) -> Unit)? = null,
        val onBeforePublish: ((assignedSku: String) -> Unit)? = null,
    )

    private suspend fun executePublishAndPersist(
        params: ExecutePublishParams,
    ): ListingPublishOutcome {
        val inventoryItemId = params.inventoryItemId
        val assignedSku = params.assignedSku
        val payload = params.payload
        val existingListing = params.existingListing
        val listingTitleOverride = params.listingTitleOverride
        val sellerNotes = params.sellerNotes
        val baseUrlOverride = params.baseUrlOverride
        val tokenOverride = params.tokenOverride
        val timestamp = params.timestamp
        val rejectionNotePrefix = params.rejectionNotePrefix
        val markInvalidOnConnectivityFailure = params.markInvalidOnConnectivityFailure
        val eventId = params.eventId
        val eventSummaryBuilder = params.eventSummaryBuilder
        val onBeforeUploadImages = params.onBeforeUploadImages
        val onBeforePublish = params.onBeforePublish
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
                    warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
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
            SaveListingParams(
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
            ),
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

    private suspend fun loadWarehouseItemOrNull(inventoryItemId: String): WarehouseItemSummary? {
        if (inventoryItemId.isBlank() || !warehouseGateway.isAvailable()) return null
        return runCatchingNonFatal("ListingLifecycle", "Failed to load warehouse item $inventoryItemId", null) {
            warehouseGateway.getItemById(inventoryItemId)
        }
    }

    private fun resolveCredentials(
        baseUrlOverride: String?,
        tokenOverride: String?,
    ): Pair<String?, String?> {
        val url = baseUrlOverride?.takeIf { it.isNotBlank() } ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
        val token = tokenOverride?.takeIf { it.isNotBlank() } ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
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
