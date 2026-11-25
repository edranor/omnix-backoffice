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

import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveListingParams
import org.edranor.omnix.backoffice.storefront.data.SkuReservationRequest
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate

internal class WarehouseCatalogPushService(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val lifecycleCoordinator: ListingLifecycleCoordinator,
    private val json: Json,
    private val isStopped: () -> Boolean,
    private val updateProgress: (String, String, Int, Int) -> Unit,
    private val resolveHumanItemLabel: suspend (String?, String?, String?) -> String,
    private val onBatchPublished: () -> Unit = {},
    private val transientRetryDelayMs: Long = 500L,
) {
    private val pendingSkuByItemId = PlatformCollections.createConcurrentMap<String, String>()
    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
        skipItemIds: Set<String> = emptySet(),
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val activeListings = repository.getAllListings().filter {
            it.listing_status in listOf(BackofficeListingStatus.ACTIVE.name, BackofficeListingStatus.RESERVED.name) &&
                it.inventory_item_id !in skipItemIds
        }
        if (activeListings.isEmpty()) return Result.success(0)

        val whById = loadWarehouseItemsForActiveListings(activeListings, preloadedWarehouseItems)
        val allowZeroPrice = lifecycleCoordinator.isZeroPriceAllowed()
        var revisionsCount = 0

        for (listing in activeListings) {
            val whItem = whById[listing.inventory_item_id] ?: continue
            if (withdrawListingForPolicyViolation(listing, whItem, allowZeroPrice, baseUrl, token)) {
                revisionsCount++
                continue
            }
            if (syncListingRevisionIfChanged(listing, whItem, baseUrl, token)) {
                revisionsCount++
            }
        }

        return Result.success(revisionsCount)
    }

    private suspend fun loadWarehouseItemsForActiveListings(
        activeListings: List<org.edranor.omnix.backoffice.database.Storefront_listing>,
        preloadedWarehouseItems: List<WarehouseItemSummary>?,
    ): Map<String, WarehouseItemSummary> {
        val warehouseItems = preloadedWarehouseItems ?: runCatchingNonFatal(
            "StorefrontCatalogSync",
            "Failed to load warehouse items for revision propagation",
            emptyList(),
        ) {
            warehouseGateway.getItemsForSale()
        }
        val whById = warehouseItems.associateBy { it.inventoryItemId }.toMutableMap()
        val missingActiveIds = activeListings
            .map { it.inventory_item_id }
            .filter { it !in whById }
            .distinct()
        if (missingActiveIds.isNotEmpty()) {
            runCatchingNonFatal("StorefrontCatalogSync", "Failed to load ${missingActiveIds.size} active warehouse item(s) for revision propagation", Unit) {
                whById.putAll(warehouseGateway.getItemsByIds(missingActiveIds))
            }
        }
        return whById
    }

    private suspend fun withdrawListingForPolicyViolation(
        listing: org.edranor.omnix.backoffice.database.Storefront_listing,
        whItem: WarehouseItemSummary,
        allowZeroPrice: Boolean,
        baseUrl: String,
        token: String,
    ): Boolean {
        if (whItem.status !in listOf(WarehouseItemStatus.FOR_SALE.name, WarehouseItemStatus.RESERVED.name)) {
            val displayStatus = if (whItem.status.equals(WarehouseItemStatus.RESERVED.name, ignoreCase = true)) "HELD" else whItem.status
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            lifecycleCoordinator.transitionToEnded(
                TransitionToEndedRequest(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = null,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                ),
            )
            repository.logSyncEvent(
                eventId = "evt_wh_delist_${listing.inventory_item_id}",
                timestamp = nowStr,
                eventType = "LISTING_ENDED",
                inventoryItemId = listing.inventory_item_id,
                channel = listing.target_channel,
                summary = "Withdrew listing ${listing.sku} because item status changed to $displayStatus.",
                rawPayloadJson = "{}",
            )
            return true
        }

        val currentPrice = whItem.askingPrice ?: whItem.purchasePrice ?: 0.0
        if (currentPrice <= 0.0 && !allowZeroPrice) {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            lifecycleCoordinator.transitionToEnded(
                TransitionToEndedRequest(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = WarehouseItemStatus.FOR_SALE_INVALID.name,
                    askingPriceOverride = 0.0,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                ),
            )
            warehouseGateway.addProvenanceNote(
                inventoryItemId = listing.inventory_item_id,
                note = "Listing withdrawn: Asking price reduced to £0.00 and zero-price listings are not permitted by policy.",
                title = "Listing Withdrawn: £0.00 Price",
            )
            repository.logSyncEvent(
                eventId = "evt_wh_val_${listing.inventory_item_id}",
                timestamp = nowStr,
                eventType = "LISTING_ERROR",
                inventoryItemId = listing.inventory_item_id,
                channel = listing.target_channel,
                summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00.",
                rawPayloadJson = "{}",
            )
            return true
        }

        if (whItem.images.isEmpty()) {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            lifecycleCoordinator.transitionToEnded(
                TransitionToEndedRequest(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingIdOverride = listing.storefront_listing_id,
                    warehouseStatusOnEnd = WarehouseItemStatus.FOR_SALE_INVALID.name,
                    timestamp = nowStr,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                ),
            )
            warehouseGateway.addProvenanceNote(
                inventoryItemId = listing.inventory_item_id,
                note = "Listing withdrawn: Item has no images attached. At least one image is required by validation policy.",
                title = "Listing Withdrawn: Missing Images",
            )
            repository.logSyncEvent(
                eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                timestamp = nowStr,
                eventType = "LISTING_ERROR",
                inventoryItemId = listing.inventory_item_id,
                channel = listing.target_channel,
                summary = "Withdrew listing ${listing.sku} to Exceptions: item has no images attached.",
                rawPayloadJson = "{}",
            )
            return true
        }

        return false
    }

    private suspend fun syncListingRevisionIfChanged(
        listing: org.edranor.omnix.backoffice.database.Storefront_listing,
        whItem: WarehouseItemSummary,
        baseUrl: String,
        token: String,
    ): Boolean {
        val whAskingPrice = whItem.askingPrice
        val priceDiffers = whAskingPrice != null &&
            whAskingPrice > 0.0 &&
            (listing.asking_price == null || kotlin.math.abs(whAskingPrice - listing.asking_price) >= 0.01)

        val existingPayload = if (listing.payload_json.isNotBlank() && listing.payload_json != "{}") {
            runCatchingNonFatal("StorefrontCatalogSync", "Failed to decode listing payload for revision check (${listing.inventory_item_id})", null) {
                json.decodeFromString(ListingPayload.serializer(), listing.payload_json)
            }
        } else {
            null
        }
        val existingImageHashes = existingPayload?.item?.imageHashes?.map { it.hash }
        val currentImageHashes = whItem.images.map { it.hash }
        val imagesDiffer = existingImageHashes != null &&
            currentImageHashes.isNotEmpty() &&
            currentImageHashes != existingImageHashes

        if (!priceDiffers && !imagesDiffer) return false

        val effectiveAskingPrice = whItem.askingPrice?.takeIf { it > 0.0 }
            ?: listing.asking_price
            ?: whItem.purchasePrice
        val updatedPayload = StorefrontPayloadBuilder.buildListingPayload(
            item = whItem,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(
                sku = listing.sku,
                targetChannel = listing.target_channel,
                askingPrice = effectiveAskingPrice,
            ),
        ).copy(
            storefrontListingId = listing.storefront_listing_id,
            status = listing.listing_status,
        )

        val outcome = lifecycleCoordinator.updateListingPayload(
            UpdateListingPayloadRequest(
                payload = updatedPayload,
                storefrontListingIdHint = listing.storefront_listing_id,
                validateInput = false,
                syncImages = imagesDiffer,
                failOnRemoteError = true,
                listingTitleOverride = listing.listing_title_override,
                baseUrlOverride = baseUrl,
                tokenOverride = token,
                eventType = "LISTING_REVISED",
                eventId = "evt_wh_rev_${listing.inventory_item_id}",
                eventSummaryBuilder = { _, _, payloadJson ->
                    when {
                        priceDiffers && imagesDiffer -> {
                            val itemRef = listing.sku.takeIf { it.isNotBlank() }
                                ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                            "Revised asking price (£${listing.asking_price} -> £${whItem.askingPrice}) and synced ${currentImageHashes.size} image(s) for $itemRef."
                        }
                        imagesDiffer -> {
                            val itemRef = listing.sku.takeIf { it.isNotBlank() }
                                ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                            "Synced ${currentImageHashes.size} image(s) for $itemRef."
                        }
                        else -> "Revised asking price for ${listing.sku} from £${listing.asking_price} to £${whItem.askingPrice}."
                    }
                },
            ),
        )
        return outcome is ListingUpdateOutcome.Updated
    }

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
        publishedItemIdsOut: MutableSet<String>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val existingListingsById = repository.getAllListings().associateBy { it.inventory_item_id }
        val existingBoIds = existingListingsById.values
            .filter {
                it.listing_status in listOf(
                    BackofficeListingStatus.ACTIVE.name,
                    BackofficeListingStatus.RESERVED.name,
                    BackofficeListingStatus.SOLD.name,
                    BackofficeListingStatus.ENDED.name,
                )
            }
            .map { it.inventory_item_id }
            .toSet()

        val warehouseItems = preloadedWarehouseItems ?: runCatchingNonFatal(
            "StorefrontCatalogSync",
            "Failed to load warehouse items for staged publishing",
            emptyList(),
        ) {
            warehouseGateway.getItemsForSale()
        }

        val candidates = warehouseItems.filter {
            !existingBoIds.contains(it.inventoryItemId) &&
                it.storefrontStatus != BackofficeListingStatus.ACTIVE.name &&
                it.storefrontStatus != BackofficeListingStatus.ENDED.name &&
                it.storefrontStatus != BackofficeListingStatus.SOLD.name
        }

        var publishedCount = 0
        val totalCandidates = candidates.size
        for (chunk in candidates.withIndex().chunked(STAGED_PUBLISH_BATCH_SIZE)) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return Result.success(publishedCount)
            }

            val prepared = prepareStagedChunk(chunk, existingListingsById)
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return Result.success(publishedCount)
            }
            if (prepared.isEmpty()) continue

            if (prepared.size >= 2) {
                val batchOutcome = publishStagedChunkBatch(
                    baseUrl = baseUrl,
                    token = token,
                    prepared = prepared,
                    totalCandidates = totalCandidates,
                    publishedItemIdsOut = publishedItemIdsOut,
                )
                if (batchOutcome.handled) {
                    publishedCount += batchOutcome.publishedCount
                    if (batchOutcome.aborted) break
                    continue
                }
            }

            val (individualCount, aborted) = publishStagedChunkIndividually(
                baseUrl = baseUrl,
                token = token,
                prepared = prepared,
                totalCandidates = totalCandidates,
                publishedItemIdsOut = publishedItemIdsOut,
            )
            publishedCount += individualCount
            if (aborted) break
        }

        return Result.success(publishedCount)
    }

    private data class PreparedStagedItem(
        val item: WarehouseItemSummary,
        val assignedSku: String,
        val payload: ListingPayload,
        val existingListing: org.edranor.omnix.backoffice.database.Storefront_listing?,
    )

    private suspend fun prepareStagedChunk(
        chunk: List<IndexedValue<WarehouseItemSummary>>,
        existingListingsById: Map<String, org.edranor.omnix.backoffice.database.Storefront_listing>,
    ): List<Pair<Int, PreparedStagedItem>> {
        val validItems = mutableListOf<Triple<Int, WarehouseItemSummary, Double?>>()
        for ((index, item) in chunk) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return emptyList()
            }
            val effectiveAskingPrice = item.askingPrice ?: item.purchasePrice
            val validationFailure = lifecycleCoordinator.inputValidator.validateListingInput(
                inventoryItemId = item.inventoryItemId,
                askingPrice = effectiveAskingPrice,
                hasImages = item.images.isNotEmpty(),
                warehouseItemForMetadataCheck = item,
                requireCatalogMetadata = true,
                currentItemStatus = item.status,
                skipDuplicateInvalidMarking = true,
                validationNotePrefix = "Auto-publish validation failed",
            )
            if (validationFailure != null) continue
            if (item.status == WarehouseItemStatus.FOR_SALE_INVALID.name) continue
            validItems.add(Triple(index + 1, item, effectiveAskingPrice))
        }
        if (validItems.isEmpty()) return emptyList()

        val skuRequests = validItems.map { (_, item, _) ->
            val existingListing = existingListingsById[item.inventoryItemId]
            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = item.categoryCode,
                categoryName = item.categoryName,
            )
            SkuReservationRequest(
                inventoryItemId = item.inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existingListing?.sku ?: item.sku ?: pendingSkuByItemId[item.inventoryItemId],
            )
        }
        val assignedSkusByItemId = repository.reserveOrResolveSkusBatch(skuRequests)

        return validItems.mapNotNull { (itemNum, item, effectiveAskingPrice) ->
            val existingListing = existingListingsById[item.inventoryItemId]
            val assignedSku = assignedSkusByItemId[item.inventoryItemId] ?: return@mapNotNull null
            pendingSkuByItemId[item.inventoryItemId] = assignedSku
            val resolvedChannel = ChannelPolicy.resolveForItem(item).effectiveChannel
            val payload = StorefrontPayloadBuilder.buildListingPayload(
                item = item,
                options = StorefrontPayloadBuilder.ListingPayloadOptions(
                    sku = assignedSku,
                    targetChannel = resolvedChannel,
                    askingPrice = effectiveAskingPrice,
                ),
            )
            itemNum to PreparedStagedItem(
                item = item,
                assignedSku = assignedSku,
                payload = payload,
                existingListing = existingListing,
            )
        }
    }

    private data class StagedBatchOutcome(
        val handled: Boolean,
        val publishedCount: Int = 0,
        val aborted: Boolean = false,
    )

    private suspend fun publishStagedChunkBatch(
        baseUrl: String,
        token: String,
        prepared: List<Pair<Int, PreparedStagedItem>>,
        totalCandidates: Int,
        publishedItemIdsOut: MutableSet<String>? = null,
    ): StagedBatchOutcome {
        val chunkEndNum = prepared.last().first
        val chunkHashes = prepared.flatMap { it.second.payload.item.imageHashes.map { img -> img.hash } }
        lifecycleCoordinator.syncMissingImages(
            baseUrl = baseUrl,
            token = token,
            imageHashes = chunkHashes,
            onMissingFound = { missingCount ->
                updateProgress(
                    "Uploading images to Storefront ($chunkEndNum/$totalCandidates)",
                    "$missingCount image(s)",
                    chunkEndNum,
                    totalCandidates,
                )
            },
        )
        if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
            return StagedBatchOutcome(handled = true, publishedCount = 0, aborted = true)
        }

        val firstSku = prepared.first().second.assignedSku
        val lastSku = prepared.last().second.assignedSku
        updateProgress(
            "Publishing items to Storefront ($chunkEndNum/$totalCandidates)",
            "$firstSku .. $lastSku",
            chunkEndNum,
            totalCandidates,
        )

        val payloads = prepared.map { it.second.payload }
        var batchRes = lifecycleCoordinator.publishListingsBatchRemote(baseUrl, token, payloads)
        if (batchRes.isFailure) {
            val err = batchRes.exceptionOrNull()?.message.orEmpty()
            if (ListingLifecycleCoordinator.isConnectivityFailure(err) &&
                !isStopped() &&
                currentCoroutineContext()[Job]?.isActive != false
            ) {
                if (transientRetryDelayMs > 0L) {
                    delay(transientRetryDelayMs)
                }
                if (!isStopped() && currentCoroutineContext()[Job]?.isActive != false) {
                    batchRes = lifecycleCoordinator.publishListingsBatchRemote(baseUrl, token, payloads)
                }
            }
        }

        if (batchRes.isFailure) {
            val err = batchRes.exceptionOrNull()?.message.orEmpty()
            return if (ListingLifecycleCoordinator.isConnectivityFailure(err)) {
                StagedBatchOutcome(handled = true, publishedCount = 0, aborted = true)
            } else {
                // Non-connectivity failure (e.g. HTTP 404 on older Storefront without /batch) -> fall back to individual
                StagedBatchOutcome(handled = false)
            }
        }

        val batchBody = batchRes.getOrThrow()
        if (batchBody.results.isEmpty() && batchBody.errors.isEmpty()) {
            return StagedBatchOutcome(handled = false)
        }

        val resultByItemId = batchBody.results.associateBy { it.inventoryItemId }
        val errorByItemId = batchBody.errors.mapNotNull { e -> e.inventoryItemId?.let { it to e.error } }.toMap()
        val timestamp = BackofficeRepository.currentIsoTimestamp()
        val activeStatus = BackofficeListingStatus.ACTIVE.name
        val trackingBatch = mutableListOf<WarehouseTrackingUpdate>()
        val publishedItemIds = mutableListOf<String>()

        repository.transaction {
            for ((_, prep) in prepared) {
                val resItem = resultByItemId[prep.item.inventoryItemId] ?: continue
                val remoteId = resItem.storefrontListingId.takeIf { it.isNotBlank() }
                    ?: prep.existingListing?.storefront_listing_id?.takeIf { it.isNotBlank() }
                    ?: "lst_${ListingLifecycleCoordinator.randomHexId(10)}"
                val showcaseUrl = resItem.showcaseUrl ?: prep.existingListing?.showcase_url
                val persistedPayload = prep.payload.copy(
                    storefrontListingId = remoteId,
                    sku = prep.assignedSku,
                    status = activeStatus,
                )
                val payloadJson = json.encodeToString(ListingPayload.serializer(), persistedPayload)
                repository.saveListing(
                    SaveListingParams(
                        inventoryItemId = prep.item.inventoryItemId,
                        storefrontListingId = remoteId,
                        sku = prep.assignedSku,
                        targetChannel = persistedPayload.targetChannel,
                        externalListingId = resItem.channelResult?.externalListingId ?: prep.existingListing?.external_listing_id,
                        externalListingUrl = resItem.channelResult?.externalUrl ?: prep.existingListing?.external_listing_url,
                        showcaseUrl = showcaseUrl,
                        listingStatus = activeStatus,
                        askingPrice = persistedPayload.pricing.askingPrice,
                        currency = persistedPayload.pricing.currency,
                        allowBestOffer = persistedPayload.pricing.bestOffer?.enabled == true,
                        autoAcceptPrice = persistedPayload.pricing.bestOffer?.autoAcceptPrice,
                        minimumOfferPrice = persistedPayload.pricing.bestOffer?.minimumOfferPrice,
                        listingTitleOverride = prep.item.title,
                        sellerNotes = prep.item.sellerNotes,
                        payloadJson = payloadJson,
                        lastSyncedAt = timestamp,
                    ),
                )
                val itemLabel = prep.item.toDisplayLabel(fallbackSku = prep.assignedSku)
                repository.logSyncEvent(
                    eventId = "evt_autopub_${prep.item.inventoryItemId}",
                    timestamp = timestamp,
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = prep.item.inventoryItemId,
                    channel = ChannelPolicy.DIRECT_CHANNEL,
                    summary = "Auto-published item $itemLabel with SKU ${prep.assignedSku}.",
                    rawPayloadJson = payloadJson,
                )
                trackingBatch.add(
                    WarehouseTrackingUpdate(
                        inventoryItemId = prep.item.inventoryItemId,
                        storefrontListingId = remoteId,
                        sku = prep.assignedSku,
                        status = activeStatus,
                        askingPrice = persistedPayload.pricing.askingPrice,
                        showcaseUrl = showcaseUrl,
                    ),
                )
                publishedItemIds.add(prep.item.inventoryItemId)
            }
        }

        if (trackingBatch.isNotEmpty()) {
            runCatchingNonFatal("StorefrontCatalogSync", "Failed to batch-update warehouse tracking (${trackingBatch.size} items)", Unit) {
                warehouseGateway.updateStorefrontTrackingBatch(trackingBatch)
            }
            if (publishedItemIds.isNotEmpty()) {
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to batch-mark ${publishedItemIds.size} item(s) FOR_SALE after batch publish", Unit) {
                    warehouseGateway.markItemsStatusBatch(publishedItemIds, WarehouseItemStatus.FOR_SALE.name)
                }
            }
        }

        for ((itemId, errorDetail) in errorByItemId) {
            if (!ListingLifecycleCoordinator.isConnectivityFailure(errorDetail)) {
                runCatchingNonFatal("StorefrontCatalogSync", "Failed to mark batch-rejected item $itemId invalid", Unit) {
                    warehouseGateway.markItemStatus(itemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = itemId,
                        note = "Auto-publish rejected by storefront: $errorDetail",
                        title = "Publishing Error",
                    )
                }
            }
        }

        for (itemId in publishedItemIds) {
            pendingSkuByItemId.remove(itemId)
        }
        publishedItemIdsOut?.addAll(publishedItemIds)
        if (publishedItemIds.isNotEmpty()) {
            onBatchPublished()
        }

        return StagedBatchOutcome(handled = true, publishedCount = publishedItemIds.size, aborted = false)
    }

    private suspend fun publishStagedChunkIndividually(
        baseUrl: String,
        token: String,
        prepared: List<Pair<Int, PreparedStagedItem>>,
        totalCandidates: Int,
        publishedItemIdsOut: MutableSet<String>? = null,
    ): Pair<Int, Boolean> {
        var publishedCount = 0
        for ((itemNum, prep) in prepared) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return publishedCount to true
            }
            val item = prep.item.copy(sku = prep.assignedSku)
            val publishRequest = PublishWarehouseItemRequest(
                item = item,
                requireCatalogMetadata = true,
                skipDuplicateInvalidMarking = true,
                markInvalidOnConnectivityFailure = false,
                validationNotePrefix = "Auto-publish validation failed",
                rejectionNotePrefix = "Auto-publish rejected by storefront",
                baseUrlOverride = baseUrl,
                tokenOverride = token,
                eventId = "evt_autopub_${item.inventoryItemId}",
                eventSummaryBuilder = { _, assignedSku, payloadJson ->
                    val itemLabel = resolveHumanItemLabel(
                        item.inventoryItemId,
                        payloadJson,
                        assignedSku,
                    )
                    "Auto-published item $itemLabel with SKU $assignedSku."
                },
                onBeforeUploadImages = { assignedSku, missingCount ->
                    updateProgress(
                        "Uploading images to Storefront ($itemNum/$totalCandidates)",
                        "$assignedSku — $missingCount image(s)",
                        itemNum,
                        totalCandidates,
                    )
                },
                onBeforePublish = { assignedSku ->
                    updateProgress(
                        "Publishing items to Storefront ($itemNum/$totalCandidates)",
                        "$assignedSku — ${item.title}",
                        itemNum,
                        totalCandidates,
                    )
                },
            )
            var outcome = lifecycleCoordinator.publishWarehouseItem(publishRequest)
            if (outcome is ListingPublishOutcome.RemoteRejected &&
                outcome.isConnectivityFailure &&
                !isStopped() &&
                currentCoroutineContext()[Job]?.isActive != false
            ) {
                if (transientRetryDelayMs > 0L) {
                    delay(transientRetryDelayMs)
                }
                if (!isStopped() && currentCoroutineContext()[Job]?.isActive != false) {
                    outcome = lifecycleCoordinator.publishWarehouseItem(publishRequest)
                }
            }
            when (outcome) {
                is ListingPublishOutcome.Published -> {
                    pendingSkuByItemId.remove(item.inventoryItemId)
                    publishedItemIdsOut?.add(item.inventoryItemId)
                    publishedCount++
                }
                is ListingPublishOutcome.ValidationFailed -> continue
                is ListingPublishOutcome.RemoteRejected -> {
                    if (outcome.isConnectivityFailure) {
                        return publishedCount to true
                    }
                }
            }
        }
        return publishedCount to false
    }

    companion object {
        private const val STAGED_PUBLISH_BATCH_SIZE = 25
    }
}
