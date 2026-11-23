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
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

internal class WarehouseCatalogPushService(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val lifecycleCoordinator: ListingLifecycleCoordinator,
    private val json: Json,
    private val isStopped: () -> Boolean,
    private val updateProgress: (String, String, Int, Int) -> Unit,
    private val resolveHumanItemLabel: suspend (String?, String?, String?) -> String,
) {
    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val activeListings = repository.getAllListings().filter {
            it.listing_status in listOf(BackofficeListingStatus.ACTIVE.name, BackofficeListingStatus.RESERVED.name)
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
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val existingBoIds = repository.getAllListings()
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
        for ((index, item) in candidates.withIndex()) {
            if (isStopped() || currentCoroutineContext()[Job]?.isActive == false) {
                return Result.success(publishedCount)
            }
            val itemNum = index + 1
            val outcome = lifecycleCoordinator.publishWarehouseItem(
                PublishWarehouseItemRequest(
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
                ),
            )
            when (outcome) {
                is ListingPublishOutcome.Published -> publishedCount++
                is ListingPublishOutcome.ValidationFailed -> continue
                is ListingPublishOutcome.RemoteRejected -> {
                    if (outcome.isConnectivityFailure) {
                        break
                    }
                }
            }
        }

        return Result.success(publishedCount)
    }
}
