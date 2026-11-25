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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
    internal val inputValidator = ListingInputValidator(
        warehouseGateway = warehouseGateway,
        isZeroPriceAllowed = ::isZeroPriceAllowed,
    )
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
        return repository.reserveOrResolveSku(
            inventoryItemId = inventoryItemId,
            categoryPrefix = prefix,
            existingSkuForThisItem = existingListing?.sku ?: candidateSku,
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
            val uploadSemaphore = Semaphore(IMAGE_UPLOAD_CONCURRENCY)
            missing.mapNotNull { missingHash ->
                val bytes = bytesByHash[missingHash] ?: return@mapNotNull null
                async {
                    uploadSemaphore.withPermit {
                        val upRes = apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                        upRes.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                    }
                }
            }.awaitAll()
        }
    }

    internal suspend fun publishListingsBatchRemote(
        baseUrl: String,
        token: String,
        payloads: List<ListingPayload>,
    ): Result<BatchListingResponse> =
        apiClient.publishListingsBatch(baseUrl, token, payloads)

    /**
     * Validates, assigns SKU, resolves channel policy, uploads missing images, publishes to Storefront,
     * and persists 3-way state + sync log for a [WarehouseItemSummary].
     */
    suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome {
        val item = request.item
        val effectiveAskingPrice = request.askingPriceOverride ?: item.askingPrice ?: item.purchasePrice
        val validationFailure = inputValidator.validateListingInput(
            inventoryItemId = item.inventoryItemId,
            askingPrice = effectiveAskingPrice,
            hasImages = item.images.isNotEmpty(),
            warehouseItemForMetadataCheck = item,
            requireCatalogMetadata = request.requireCatalogMetadata,
            currentItemStatus = item.status,
            skipDuplicateInvalidMarking = request.skipDuplicateInvalidMarking,
            validationNotePrefix = request.validationNotePrefix,
        )
        if (validationFailure != null) return validationFailure

        if (request.skipDuplicateInvalidMarking && item.status == WarehouseItemStatus.FOR_SALE_INVALID.name) {
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.MISSING_CATALOG_METADATA,
                message = "Item is currently marked FOR_SALE_INVALID.",
            )
        }

        return repository.withItemLifecycleLock(item.inventoryItemId) {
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
                options = StorefrontPayloadBuilder.ListingPayloadOptions(
                    sku = assignedSku,
                    targetChannel = resolvedChannel,
                    askingPrice = effectiveAskingPrice,
                ),
            )

            executePublishAndPersist(
                ExecutePublishParams(
                    inventoryItemId = item.inventoryItemId,
                    assignedSku = assignedSku,
                    payload = payload,
                    existingListing = existingListing,
                    listingTitleOverride = item.title,
                    sellerNotes = item.sellerNotes,
                    baseUrlOverride = request.baseUrlOverride,
                    tokenOverride = request.tokenOverride,
                    timestamp = request.timestamp,
                    rejectionNotePrefix = request.rejectionNotePrefix,
                    markInvalidOnConnectivityFailure = request.markInvalidOnConnectivityFailure,
                    eventId = request.eventId,
                    eventSummaryBuilder = request.eventSummaryBuilder ?: { builtPayload, sku, _ ->
                        "Published item ${item.title} with SKU $sku on ${builtPayload.targetChannel}."
                    },
                    onBeforeUploadImages = request.onBeforeUploadImages,
                    onBeforePublish = request.onBeforePublish,
                ),
            )
        }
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
        val validationFailure = inputValidator.validateListingInput(
            inventoryItemId = inventoryItemId,
            askingPrice = payload.pricing.askingPrice,
            hasImages = payload.item.imageHashes.isNotEmpty(),
            validationNotePrefix = validationNotePrefix,
        )
        if (validationFailure != null) return validationFailure

        return repository.withItemLifecycleLock(inventoryItemId) {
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

            executePublishAndPersist(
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
    }

    /**
     * Validates (optional), syncs missing images, updates remote Storefront listing, and persists
     * 3-way state + sync log for an existing listing revision/update.
     */
    suspend fun updateListingPayload(request: UpdateListingPayloadRequest): ListingUpdateOutcome {
        val payload = request.payload
        val storefrontListingIdHint = request.storefrontListingIdHint
        val validateInput = request.validateInput
        val syncImages = request.syncImages
        val failOnRemoteError = request.failOnRemoteError
        val listingTitleOverride = request.listingTitleOverride
        val fallbackShowcaseUrl = request.fallbackShowcaseUrl
        val baseUrlOverride = request.baseUrlOverride
        val tokenOverride = request.tokenOverride
        val timestamp = request.timestamp
        val validationNotePrefix = request.validationNotePrefix
        val eventType = request.eventType
        val eventId = request.eventId
        val eventSummaryBuilder = request.eventSummaryBuilder
        if (validateInput) {
            val validationFailure = inputValidator.validateListingInput(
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

        val lockItemId = existing?.inventory_item_id ?: payload.inventoryItemId
        return repository.withItemLifecycleLock(lockItemId) {
            val latestExisting = repository.getListing(lockItemId) ?: existing
            val immutableSku = latestExisting?.sku?.takeIf { it.isNotBlank() }
                ?: payload.sku?.takeIf { it.isNotBlank() }
                ?: ""
            val routedChannel = ChannelPolicy.DIRECT_CHANNEL

            val targetStatus = payload.status?.takeIf { it.isNotBlank() }
                ?: latestExisting?.listing_status?.takeIf { it.isNotBlank() }
                ?: BackofficeListingStatus.ACTIVE.name
            val remoteId = latestExisting?.storefront_listing_id?.takeIf { it.isNotBlank() }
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
            var showcaseUrl = latestExisting?.showcase_url ?: fallbackShowcaseUrl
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
                            return@withItemLifecycleLock ListingUpdateOutcome.RemoteRejected(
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

            ListingUpdateOutcome.Updated(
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
    }

    fun buildStatusPayload(request: BuildStatusPayloadRequest): ListingPayload =
        statusTransitionService.buildStatusPayload(request)

    suspend fun transitionToReserved(request: TransitionToReservedRequest): Storefront_listing? =
        statusTransitionService.transitionToReserved(request)

    suspend fun transitionToSold(request: TransitionToSoldRequest): Storefront_listing? =
        statusTransitionService.transitionToSold(request)

    suspend fun transitionToActive(request: TransitionToActiveRequest): Storefront_listing? =
        statusTransitionService.transitionToActive(request)

    suspend fun transitionToEnded(request: TransitionToEndedRequest): Storefront_listing? =
        statusTransitionService.transitionToEnded(request)

    suspend fun pushRemoteStatusUpdate(request: PushRemoteStatusUpdateRequest): Result<ListingResponse>? =
        statusTransitionService.pushRemoteStatusUpdate(request)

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
        val activeStatus = BackofficeListingStatus.ACTIVE.name
        val persistedPayload = payload.copy(
            storefrontListingId = resolvedRemoteId,
            sku = assignedSku,
            status = activeStatus,
        )
        val payloadJson = json.encodeToString(ListingPayload.serializer(), persistedPayload)

        repository.saveListing(
            SaveListingParams(
                inventoryItemId = inventoryItemId,
                storefrontListingId = resolvedRemoteId,
                sku = assignedSku,
                targetChannel = persistedPayload.targetChannel,
                showcaseUrl = showcaseUrl,
                listingStatus = activeStatus,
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

        warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE.name)
        warehouseGateway.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = resolvedRemoteId,
            sku = assignedSku,
            status = activeStatus,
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
                status = activeStatus,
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
        private const val IMAGE_UPLOAD_CONCURRENCY = 6

        internal fun randomHexId(length: Int): String =
            ListingLifecycleSupport.randomHexId(length)

        fun isConnectivityFailure(errorMessage: String): Boolean =
            ListingLifecycleSupport.isConnectivityFailure(errorMessage)
    }
}
