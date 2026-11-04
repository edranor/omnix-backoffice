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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate

class StorefrontSyncOrchestrator(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var syncJob: Job? = null
    private val syncMutex = Mutex()

    suspend fun drainHoldingQueue(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        val result = apiClient.getListings(baseUrl, token, status = "QUEUED")
        val queuedListings = result.getOrElse { return Result.failure(it) }

        var activatedCount = 0
        for (remote in queuedListings) {
            val inventoryItemId = remote.inventoryItemId ?: continue
            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = remote.item?.categoryCode,
                categoryName = null,
            )

            // 1. Resolve or generate immutable specimen SKU
            val existingListing = repository.getListing(inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existingListing?.sku ?: remote.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            // 2. Prepare updated payload with ACTIVE status and assigned SKU
            val itemDetails = (remote.item ?: ListingItemDetails(title = "Specimen")).copy(sku = assignedSku)
            val payload = ListingPayload(
                inventoryItemId = inventoryItemId,
                targetChannel = remote.targetChannel,
                pricing = remote.pricing ?: ListingPricing(askingPrice = 0.0),
                item = itemDetails,
                sku = assignedSku,
                storefrontListingId = remote.storefrontListingId,
                status = "ACTIVE",
            )

            // 3. Check and upload any missing images from warehouse if available
            val imageHashes = itemDetails.imageHashes.map { it.hash }
            if (imageHashes.isNotEmpty()) {
                val missing = apiClient.checkImages(baseUrl, token, imageHashes).getOrDefault(emptyList())
                for (missingHash in missing) {
                    val bytes = warehouseGateway.getImageBytes(missingHash)
                    if (bytes != null) {
                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                    }
                }
            }

            // 4. Update listing on Storefront to ACTIVE with assigned SKU
            val updateRes = apiClient.updateListing(baseUrl, token, remote.storefrontListingId, payload)
            if (updateRes.isSuccess) {
                val updated = updateRes.getOrThrow()
                // Persist in backoffice.db
                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)
                repository.saveListing(
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = remote.storefrontListingId,
                    sku = assignedSku,
                    targetChannel = remote.targetChannel,
                    showcaseUrl = updated.showcaseUrl ?: remote.showcaseUrl,
                    listingStatus = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    currency = payload.pricing.currency,
                    allowBestOffer = payload.pricing.bestOffer?.enabled == true,
                    autoAcceptPrice = payload.pricing.bestOffer?.autoAcceptPrice,
                    minimumOfferPrice = payload.pricing.bestOffer?.minimumOfferPrice,
                    listingTitleOverride = null,
                    sellerNotes = payload.item.sellerNotes,
                    payloadJson = payloadJson,
                    lastSyncedAt = updated.storefrontListingId,
                )

                // Update omnix.db warehouse tracking
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = remote.storefrontListingId,
                    sku = assignedSku,
                    status = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    showcaseUrl = updated.showcaseUrl ?: remote.showcaseUrl,
                )

                repository.logSyncEvent(
                    eventId = "evt_drain_${remote.storefrontListingId}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "QUEUE_DRAINED",
                    inventoryItemId = inventoryItemId,
                    channel = remote.targetChannel,
                    summary = "Drained queued listing ${remote.storefrontListingId}, assigned SKU $assignedSku and activated.",
                    rawPayloadJson = payloadJson,
                )

                activatedCount++
            }
        }

        return Result.success(activatedCount)
    }

    suspend fun pollSyncUpdates(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        val cursor = repository.getSetting("storefront_sync_cursor")
        val updatesRes = apiClient.pullUpdates(baseUrl, token, sinceCursor = cursor)
        val updateData = updatesRes.getOrElse { return Result.failure(it) }

        var processedCount = 0
        for (event in updateData.events) {
            val itemId = event.inventoryItemId
            val rawJson = json.encodeToString(SyncEvent.serializer(), event)

            when (event.type) {
                "ITEM_SOLD" -> {
                    if (!itemId.isNullOrBlank()) {
                        repository.updateListingStatus(itemId, "SOLD", lastSyncedAt = event.timestamp)
                        warehouseGateway.markItemSold(
                            inventoryItemId = itemId,
                            soldPrice = event.saleDetails?.soldPrice,
                            soldDate = event.timestamp,
                            soldTo = event.saleDetails?.buyerHandle,
                        )
                    }
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "ITEM_SOLD",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Item $itemId sold on channel ${event.channel} for ${event.saleDetails?.soldPrice} ${event.saleDetails?.currency}",
                        rawPayloadJson = rawJson,
                    )
                }
                "INQUIRY_RECEIVED" -> {
                    val inquiry = event.inquiryDetails
                    val listing = if (!itemId.isNullOrBlank()) repository.getListing(itemId) else null
                    if (inquiry != null) {
                        repository.saveInquiry(
                            inquiryId = event.eventId,
                            inventoryItemId = itemId,
                            sku = listing?.sku,
                            itemTitle = listing?.listing_title_override,
                            channel = event.channel ?: "showcase",
                            senderName = inquiry.senderName,
                            senderEmail = inquiry.senderEmail,
                            message = inquiry.message,
                            status = "UNREAD",
                            receivedAt = event.timestamp,
                        )
                        if (!itemId.isNullOrBlank()) {
                            warehouseGateway.addProvenanceNote(
                                inventoryItemId = itemId,
                                note = "Inquiry received from ${inquiry.senderName} (${inquiry.senderEmail ?: "no email"}): ${inquiry.message}",
                                title = "Storefront Inquiry",
                            )
                        }
                    }
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "INQUIRY_RECEIVED",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Inquiry received from ${inquiry?.senderName} regarding ${itemId ?: "general"}",
                        rawPayloadJson = rawJson,
                    )
                }
                "ITEM_RESERVED" -> {
                    if (!itemId.isNullOrBlank()) {
                        val listing = repository.getListing(itemId)
                        repository.updateListingStatus(itemId, "RESERVED", lastSyncedAt = event.timestamp)
                        warehouseGateway.markItemReserved(itemId)
                        val resId = "res_${event.eventId.removePrefix("evt_")}"
                        val sourceInquiryId = if (repository.getInquiry(event.eventId) != null) event.eventId else null
                        repository.saveReservation(
                            reservationId = resId,
                            inventoryItemId = itemId,
                            storefrontListingId = listing?.storefront_listing_id,
                            sku = listing?.sku ?: "UNKNOWN",
                            itemTitle = listing?.listing_title_override ?: "Specimen Hold",
                            buyerName = event.inquiryDetails?.senderName ?: "Buyer Reservation",
                            buyerEmail = event.inquiryDetails?.senderEmail,
                            buyerPostalAddress = null,
                            paymentMethod = "CHEQUE",
                            agreedPrice = listing?.asking_price ?: 0.0,
                            postageAmount = 0.0,
                            currency = listing?.currency ?: "GBP",
                            status = "PENDING_PAYMENT",
                            reservedAt = event.timestamp,
                            holdExpiresAt = event.timestamp,
                            sourceInquiryId = sourceInquiryId,
                        )
                    }
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "ITEM_RESERVED",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Item $itemId reserved / placed on payment hold",
                        rawPayloadJson = rawJson,
                    )
                }
                "LISTING_ERROR" -> {
                    if (!itemId.isNullOrBlank()) {
                        repository.updateListingStatus(
                            inventoryItemId = itemId,
                            listingStatus = "ERROR",
                            lastErrorMessage = event.error,
                            lastSyncedAt = event.timestamp,
                        )
                        warehouseGateway.updateStorefrontTracking(
                            inventoryItemId = itemId,
                            storefrontListingId = null,
                            sku = null,
                            status = "ERROR",
                            askingPrice = null,
                            showcaseUrl = null,
                            lastErrorMessage = event.error,
                        )
                    }
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "LISTING_ERROR",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Listing error on item $itemId: ${event.error}",
                        rawPayloadJson = rawJson,
                    )
                }
            }
            processedCount++
        }

        if (!updateData.cursor.isNullOrBlank()) {
            apiClient.ackUpdates(baseUrl, token, updateData.cursor)
            repository.setSetting("storefront_sync_cursor", updateData.cursor)
        }

        return Result.success(processedCount)
    }

    suspend fun reconcileCatalog(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        return try {
            var reconciledCount = 0

            val whAvailable = warehouseGateway.isAvailable()
            val warehouseItems = if (whAvailable) {
                try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
            } else emptyList()
            val whById = warehouseItems.associateBy { it.inventoryItemId }
            val existingById = repository.getAllListings().associateBy { it.inventory_item_id }.toMutableMap()

            // 1. Ingest all listings from Storefront API
            val remoteRes = apiClient.getListings(baseUrl, token, status = null)
            val remoteListings = remoteRes.getOrDefault(emptyList())
            val warehouseUpdates = mutableListOf<WarehouseTrackingUpdate>()

            repository.transaction {
                for (remote in remoteListings) {
                    val itemId = remote.inventoryItemId
                    if (itemId.isNullOrBlank()) continue

                    val existing = existingById[itemId]
                    val sku = remote.sku ?: remote.item?.sku ?: existing?.sku
                    if (sku.isNullOrBlank()) continue

                    val rawChannel = remote.targetChannel.ifBlank { existing?.target_channel ?: "DIRECT" }
                    val channel = when (rawChannel.uppercase()) {
                        "EBAY" -> "EBAY"
                        "COLNECT" -> "COLNECT"
                        else -> "DIRECT"
                    }
                    val rawStatus = remote.status.uppercase()
                    val status = when (rawStatus) {
                        "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                        else -> "ACTIVE"
                    }
                    val whItem = whById[itemId]
                    val price = whItem?.askingPrice ?: remote.pricing?.askingPrice ?: existing?.asking_price
                    val title = whItem?.title?.takeIf { it.isNotBlank() } ?: remote.item?.title ?: existing?.listing_title_override
                    val extListingId = remote.channelResult?.externalListingId ?: existing?.external_listing_id
                    val extListingUrl = remote.channelResult?.externalUrl ?: existing?.external_listing_url

                    repository.saveListing(
                        inventoryItemId = itemId,
                        storefrontListingId = remote.storefrontListingId,
                        sku = sku,
                        targetChannel = channel,
                        channelCustomName = existing?.channel_custom_name,
                        externalListingId = extListingId,
                        externalListingUrl = extListingUrl,
                        showcaseUrl = remote.showcaseUrl ?: existing?.showcase_url,
                        listingStatus = status,
                        askingPrice = price,
                        currency = remote.pricing?.currency ?: "GBP",
                        listingTitleOverride = title,
                        sellerNotes = remote.item?.sellerNotes ?: existing?.seller_notes,
                        payloadJson = json.encodeToString(StorefrontRemoteListing.serializer(), remote),
                        lastSyncedAt = remote.updatedAt,
                        createdAt = remote.createdAt,
                    )

                    if (whAvailable) {
                        warehouseUpdates.add(
                            WarehouseTrackingUpdate(
                                inventoryItemId = itemId,
                                storefrontListingId = remote.storefrontListingId,
                                sku = sku,
                                status = status,
                                askingPrice = price,
                                showcaseUrl = remote.showcaseUrl,
                            ),
                        )
                    }
                    reconciledCount++
                }
            }

            if (whAvailable && warehouseUpdates.isNotEmpty()) {
                try {
                    warehouseGateway.updateStorefrontTrackingBatch(warehouseUpdates)
                } catch (_: Exception) {}
            }

            // 2. Also ensure warehouse inventory items with pre-existing storefront tracking are ingested
            if (whAvailable) {
                val updatedBoIds = repository.getAllListings().map { it.inventory_item_id }.toSet()
                repository.transaction {
                    for (wh in warehouseItems) {
                        val itemId = wh.inventoryItemId
                        if (itemId.isBlank()) continue
                        if (!updatedBoIds.contains(itemId) && !wh.sku.isNullOrBlank() && wh.storefrontListingId != null) {
                            val rawStatus = wh.storefrontStatus?.uppercase() ?: "ACTIVE"
                            val status = when (rawStatus) {
                                "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                                else -> "ACTIVE"
                            }
                            val rawChannel = wh.targetChannel?.uppercase() ?: "DIRECT"
                            val channel = when (rawChannel) {
                                "EBAY" -> "EBAY"
                                "COLNECT" -> "COLNECT"
                                else -> "DIRECT"
                            }
                            repository.saveListing(
                                inventoryItemId = itemId,
                                storefrontListingId = wh.storefrontListingId,
                                sku = wh.sku,
                                targetChannel = channel,
                                listingStatus = status,
                                askingPrice = wh.askingPrice,
                                listingTitleOverride = wh.title,
                                sellerNotes = wh.sellerNotes,
                                payloadJson = "{}",
                            )
                            reconciledCount++
                        }
                    }
                }
            }

            Result.success(reconciledCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val activeListings = repository.getAllListings().filter {
            it.listing_status in listOf("ACTIVE", "RESERVED")
        }
        if (activeListings.isEmpty()) return Result.success(0)

        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (_: Exception) {
            emptyList()
        }
        val whById = warehouseItems.associateBy { it.inventoryItemId }

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        var revisionsCount = 0

        for (listing in activeListings) {
            val whItem = whById[listing.inventory_item_id]
                ?: warehouseGateway.getItemById(listing.inventory_item_id)
                ?: continue

            // 1. If merchant marked the specimen as OWNED, DISPOSAL, or anything other than FOR_SALE
            if (whItem.status != "FOR_SALE") {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_delist_${listing.inventory_item_id}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "LISTING_ENDED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} because physical specimen status changed to ${whItem.status} in warehouse.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 2. If price was reduced to <= 0.0 and zero-price listings are not permitted
            val currentPrice = whItem.askingPrice ?: whItem.purchasePrice ?: 0.0
            if (currentPrice <= 0.0 && !allowZeroPrice) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_VALIDATION")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = 0.0,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Asking price reduced to £0.00 and zero-price listings are not permitted by policy.",
                    title = "Listing Withdrawn: £0.00 Price",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_val_${listing.inventory_item_id}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00 in warehouse.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 3. If specimen has no images attached (at least one image required)
            if (whItem.images.isEmpty()) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_VALIDATION")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Specimen has no images attached. At least one image is required by validation policy.",
                    title = "Listing Withdrawn: Missing Images",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: specimen has no images attached.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 4. If asking price in warehouse was modified
            val priceDiffers = whItem.askingPrice != null &&
                whItem.askingPrice > 0.0 &&
                (listing.asking_price == null || kotlin.math.abs(whItem.askingPrice - listing.asking_price) >= 0.01)

            if (priceDiffers) {
                val updatedPayload = StorefrontPayloadBuilder.buildListingPayload(
                    item = whItem,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    askingPrice = whItem.askingPrice,
                )
                if (listing.storefront_listing_id != null) {
                    val updRes = apiClient.updateListing(baseUrl, token, listing.storefront_listing_id, updatedPayload)
                    if (!updRes.isSuccess) {
                        continue
                    }
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), updatedPayload)
                repository.saveListing(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    showcaseUrl = listing.showcase_url,
                    listingStatus = listing.listing_status,
                    askingPrice = whItem.askingPrice,
                    currency = updatedPayload.pricing.currency,
                    listingTitleOverride = listing.listing_title_override,
                    sellerNotes = listing.seller_notes,
                    payloadJson = payloadJson,
                )
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = listing.listing_status,
                    askingPrice = whItem.askingPrice,
                    showcaseUrl = listing.showcase_url,
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_rev_${listing.inventory_item_id}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "LISTING_REVISED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Revised asking price for ${listing.sku} from £${listing.asking_price} to £${whItem.askingPrice} based on warehouse change.",
                    rawPayloadJson = payloadJson,
                )
                revisionsCount++
            }
        }

        return Result.success(revisionsCount)
    }

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val existingBoIds = repository.getAllListings()
            .filter { it.listing_status in listOf("ACTIVE", "RESERVED", "SOLD", "ENDED") }
            .map { it.inventory_item_id }
            .toSet()

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (_: Exception) {
            emptyList()
        }

        val candidates = warehouseItems.filter {
            !existingBoIds.contains(it.inventoryItemId) &&
                it.storefrontStatus != "ACTIVE" &&
                it.storefrontStatus != "ENDED" &&
                it.storefrontStatus != "SOLD"
        }

        var publishedCount = 0
        for (item in candidates) {
            val effectivePrice = item.askingPrice ?: item.purchasePrice ?: 0.0

            // 1. Validate zero asking price policy
            if (effectivePrice <= 0.0 && !allowZeroPrice) {
                if (item.status != "FOR_SALE_VALIDATION") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                        title = "Validation Failed: £0.00 Price",
                    )
                }
                continue
            }

            // 2. Validate mandatory images policy
            if (item.images.isEmpty()) {
                if (item.status != "FOR_SALE_VALIDATION") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Specimen has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                }
                continue
            }

            if (item.status == "FOR_SALE_VALIDATION") {
                continue
            }

            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = item.categoryCode,
                categoryName = item.categoryName,
            )
            val existing = repository.getListing(item.inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = item.inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existing?.sku ?: item.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            val resolvedChannel = item.targetChannel ?: "EBAY"
            val payload = StorefrontPayloadBuilder.buildListingPayload(
                item = item,
                sku = assignedSku,
                targetChannel = resolvedChannel,
                askingPrice = effectivePrice,
            )

            val imageHashes = payload.item.imageHashes.map { it.hash }
            if (imageHashes.isNotEmpty()) {
                val missing = apiClient.checkImages(baseUrl, token, imageHashes).getOrDefault(emptyList())
                for (missingHash in missing) {
                    val bytes = warehouseGateway.getImageBytes(missingHash)
                    if (bytes != null) {
                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                    }
                }
            }

            val pubRes = apiClient.publishListing(baseUrl, token, payload)
            if (pubRes.isSuccess) {
                val resp = pubRes.getOrThrow()
                val remoteId = resp.storefrontListingId.ifBlank {
                    "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)

                repository.saveListing(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    targetChannel = payload.targetChannel,
                    showcaseUrl = resp.showcaseUrl,
                    listingStatus = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    currency = payload.pricing.currency,
                    listingTitleOverride = item.title,
                    sellerNotes = item.sellerNotes,
                    payloadJson = payloadJson,
                )

                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    status = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    showcaseUrl = resp.showcaseUrl,
                )

                repository.logSyncEvent(
                    eventId = "evt_autopub_${item.inventoryItemId}",
                    timestamp = "CURRENT_TIMESTAMP",
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = item.inventoryItemId,
                    channel = payload.targetChannel,
                    summary = "Auto-published staged warehouse item ${item.inventoryItemId} with SKU $assignedSku.",
                    rawPayloadJson = payloadJson,
                )
                publishedCount++
            } else {
                val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Auto-publish rejected by storefront: $errorDetail",
                    title = "Publishing Error",
                )
            }
        }

        return Result.success(publishedCount)
    }

    suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean = false,
    ): Result<SyncCycleResult> = syncMutex.withLock {
        val shouldReconcile = reconcileCatalog || repository.getAllListings().isEmpty()
        val reconciled = if (shouldReconcile) {
            reconcileCatalog(baseUrl, token).getOrDefault(0)
        } else 0
        val warehouseItems = if (warehouseGateway.isAvailable()) {
            try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
        } else emptyList()
        val autoPublished = publishStagedWarehouseItems(baseUrl, token, warehouseItems).getOrDefault(0)
        val drained = drainHoldingQueue(baseUrl, token).getOrDefault(0)
        val polled = pollSyncUpdates(baseUrl, token).getOrDefault(0)
        val revisions = propagateWarehouseRevisions(baseUrl, token, warehouseItems).getOrDefault(0)
        Result.success(
            SyncCycleResult(
                drainedCount = drained + autoPublished,
                polledCount = polled,
                reconciledCount = reconciled,
                revisionsCount = revisions,
            ),
        )
    }

    fun startSyncLoop(
        baseUrlProvider: () -> String?,
        tokenProvider: () -> String?,
        intervalMs: Long = 30_000L,
    ) {
        stopSyncLoop()
        syncJob = scope.launch {
            while (isActive) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    try {
                        runSyncCycle(baseUrl, token)
                    } catch (_: Exception) {
                        // Resilient polling continues on next tick
                    }
                }
                delay(intervalMs)
            }
        }
    }

    fun stopSyncLoop() {
        syncJob?.cancel()
        syncJob = null
    }
}
