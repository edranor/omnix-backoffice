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
import org.edranor.omnix.backoffice.warehouse.validationIssues

class StorefrontSyncOrchestrator(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + kotlinx.coroutines.SupervisorJob()),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var syncJob: Job? = null
    private var sseJob: Job? = null
    private val syncMutex = Mutex()
    @Volatile
    private var isStopped: Boolean = false
    private val _syncGeneration = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val syncGeneration: kotlinx.coroutines.flow.StateFlow<Long> = _syncGeneration
    private val _customers = kotlinx.coroutines.flow.MutableStateFlow<List<StorefrontCustomerDto>>(emptyList())
    val customers: kotlinx.coroutines.flow.StateFlow<List<StorefrontCustomerDto>> = _customers

    suspend fun refreshCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> {
        val res = apiClient.getCustomers(baseUrl, token)
        res.onSuccess { list ->
            _customers.value = list
        }
        return res
    }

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

            // 1. Resolve or generate immutable item SKU
            val existingListing = repository.getListing(inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existingListing?.sku ?: remote.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            // 2. Prepare updated payload with ACTIVE status and assigned SKU
            val itemDetails = (remote.item ?: ListingItemDetails(title = "Item")).copy(sku = assignedSku)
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
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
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
                    val isPurchaseOrder = inquiry?.inquiryType?.uppercase() in listOf("PURCHASE", "ORDER", "HOLD", "RESERVE") ||
                        !inquiry?.postalAddress.isNullOrBlank() ||
                        !inquiry?.paymentMethod.isNullOrBlank()

                    if (isPurchaseOrder && !itemId.isNullOrBlank()) {
                        handleAutoHoldFromOrderEvent(baseUrl, token, event, itemId, rawJson)
                    } else {
                        val listing = if (!itemId.isNullOrBlank()) {
                            repository.getListing(itemId)
                                ?: repository.getListingByStorefrontId(itemId)
                                ?: repository.getListingBySku(itemId)
                        } else null
                        val resolvedItemId = listing?.inventory_item_id ?: itemId
                        if (inquiry != null) {
                            repository.saveInquiry(
                                inquiryId = event.eventId,
                                inventoryItemId = resolvedItemId,
                                sku = listing?.sku,
                                itemTitle = listing?.listing_title_override,
                                channel = event.channel ?: "showcase",
                                senderName = inquiry.senderName,
                                senderEmail = inquiry.senderEmail,
                                message = inquiry.message,
                                status = "UNREAD",
                                receivedAt = event.timestamp,
                            )
                            if (!resolvedItemId.isNullOrBlank()) {
                                warehouseGateway.addProvenanceNote(
                                    inventoryItemId = resolvedItemId,
                                    note = "Enquiry received from ${inquiry.senderName} (${inquiry.senderEmail ?: "no email"}): ${inquiry.message}",
                                    title = "Storefront Enquiry",
                                )
                            }
                        }
                        repository.logSyncEvent(
                            eventId = event.eventId,
                            timestamp = event.timestamp,
                            eventType = "INQUIRY_RECEIVED",
                            inventoryItemId = resolvedItemId,
                            channel = event.channel,
                            summary = "Enquiry received from ${inquiry?.senderName} regarding ${listing?.sku ?: resolvedItemId ?: "general"}",
                            rawPayloadJson = rawJson,
                        )
                    }
                }
                "ITEM_RESERVED", "ORDER_RECEIVED" -> {
                    if (!itemId.isNullOrBlank()) {
                        handleAutoHoldFromOrderEvent(baseUrl, token, event, itemId, rawJson)
                    } else {
                        repository.logSyncEvent(
                            eventId = event.eventId,
                            timestamp = event.timestamp,
                            eventType = "ITEM_RESERVED",
                            inventoryItemId = null,
                            channel = event.channel,
                            summary = "Item placed on hold",
                            rawPayloadJson = rawJson,
                        )
                    }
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

        if (processedCount > 0) {
            _syncGeneration.value += 1L
        }

        return Result.success(processedCount)
    }

    private suspend fun handleAutoHoldFromOrderEvent(
        baseUrl: String,
        token: String,
        event: SyncEvent,
        rawItemId: String,
        rawJson: String,
    ) {
        val inquiry = event.inquiryDetails
        val bundleItems = inquiry?.bundleItems.orEmpty()

        val targetItems = if (bundleItems.isNotEmpty()) {
            bundleItems
        } else {
            val singleListing = repository.getListing(rawItemId)
                ?: repository.getListingByStorefrontId(rawItemId)
                ?: repository.getListingBySku(rawItemId)
            listOf(
                BundleItemSummary(
                    inventoryItemId = singleListing?.inventory_item_id ?: rawItemId,
                    sku = singleListing?.sku,
                    title = singleListing?.listing_title_override ?: "Item Hold",
                    askingPrice = inquiry?.agreedPrice ?: singleListing?.asking_price ?: 0.0,
                ),
            )
        }

        val primaryBundleItem = targetItems.first()
        val primaryListing = repository.getListing(primaryBundleItem.inventoryItemId)
            ?: repository.getListingByStorefrontId(primaryBundleItem.inventoryItemId)
            ?: repository.getListingBySku(primaryBundleItem.inventoryItemId)
        val resolvedPrimaryId = primaryListing?.inventory_item_id ?: primaryBundleItem.inventoryItemId

        val resId = "res_${event.eventId.removePrefix("evt_")}"
        val holdDays = (inquiry?.holdDurationDays ?: 14).coerceAtLeast(1)
        val holdExpiresAt = try {
            val baseDate = java.time.LocalDate.parse(event.timestamp.take(10))
            baseDate.plusDays(holdDays.toLong()).toString() + "T23:59:59"
        } catch (_: Exception) {
            java.time.LocalDateTime.now()
                .plusDays(holdDays.toLong())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }

        val buyerName = inquiry?.senderName?.takeIf { it.isNotBlank() } ?: "Buyer Reservation"
        val rawPaymentMethod = inquiry?.paymentMethod?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: "CHEQUE"
        val paymentMethod = when (rawPaymentMethod) {
            "CHEQUE", "POSTAL_ORDER", "PAYPAL_INVOICE", "BACS", "OTHER" -> rawPaymentMethod
            "PAYPAL" -> "PAYPAL_INVOICE"
            "BANK_TRANSFER", "WIRE" -> "BACS"
            else -> "OTHER"
        }
        val isOnlinePaid = inquiry?.orderStatus?.equals("PAID", ignoreCase = true) == true
        val configuredRates = repository.getShippingRateOptions()
        val zoneKey = inquiry?.shippingZone?.trim()
        val orderPostageAmount = inquiry?.postageAmount ?: if (!zoneKey.isNullOrBlank()) {
            configuredRates.firstOrNull {
                it.id.equals(zoneKey, ignoreCase = true) ||
                    it.label.equals(zoneKey, ignoreCase = true) ||
                    it.label.contains(zoneKey, ignoreCase = true)
            }?.amount ?: when (zoneKey.uppercase()) {
                "EUROPE", "EU" -> repository.getSetting("shipping_rate_europe")?.toDoubleOrNull() ?: 4.00
                "ROW", "REST_OF_WORLD", "WORLD" -> repository.getSetting("shipping_rate_row")?.toDoubleOrNull() ?: 6.00
                "FREE", "NONE" -> 0.0
                else -> configuredRates.firstOrNull()?.amount ?: 1.25
            }
        } else {
            configuredRates.firstOrNull()?.amount ?: 1.25
        }

        val sourceInquiryId = if (repository.getInquiry(event.eventId) != null) event.eventId else null
        val sharedPaymentRef = inquiry?.orderNumber?.takeIf { it.isNotBlank() } ?: "REF-$resId"
        val targetListingStatus = if (isOnlinePaid) "SOLD" else "RESERVED"
        val targetReservationStatus = if (isOnlinePaid) "PAID_SOLD" else "PENDING_PAYMENT"
        val orderNotes = buildList {
            inquiry?.message?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (isOnlinePaid) {
                val pRef = inquiry?.paymentReference?.takeIf { it.isNotBlank() }
                add(if (pRef != null) "[Online Payment Confirmed: $pRef]" else "[Online Payment Confirmed]")
            }
        }.joinToString(" ").ifBlank { null }
        var totalAgreedPrice = 0.0

        for ((index, bItem) in targetItems.withIndex()) {
            val itemListing = repository.getListing(bItem.inventoryItemId)
                ?: repository.getListingByStorefrontId(bItem.inventoryItemId)
                ?: repository.getListingBySku(bItem.inventoryItemId)
            val resolvedItemId = itemListing?.inventory_item_id ?: bItem.inventoryItemId
            val resolvedSku = bItem.sku ?: itemListing?.sku ?: "UNKNOWN"
            val itemTitle = bItem.title.takeIf { it.isNotBlank() }
                ?: itemListing?.listing_title_override
                ?: "Item Hold"
            val itemPrice = if (targetItems.size == 1) {
                inquiry?.agreedPrice ?: itemListing?.asking_price ?: bItem.askingPrice
            } else {
                bItem.askingPrice.takeIf { it > 0.0 } ?: itemListing?.asking_price ?: 0.0
            }
            totalAgreedPrice += itemPrice

            repository.updateListingStatus(resolvedItemId, targetListingStatus, lastSyncedAt = event.timestamp)
            if (isOnlinePaid) {
                warehouseGateway.markItemSold(
                    inventoryItemId = resolvedItemId,
                    soldPrice = itemPrice,
                    soldDate = event.timestamp,
                    soldTo = buyerName,
                )
            } else {
                warehouseGateway.markItemReserved(resolvedItemId)
            }
            warehouseGateway.updateStorefrontTracking(
                inventoryItemId = resolvedItemId,
                storefrontListingId = itemListing?.storefront_listing_id,
                sku = itemListing?.sku ?: bItem.sku,
                status = targetListingStatus,
                askingPrice = itemListing?.asking_price ?: itemPrice,
                showcaseUrl = itemListing?.showcase_url,
            )

            val itemResId = if (index == 0) resId else "${resId}_${index + 1}"
            val itemPostage = if (index == 0) orderPostageAmount else 0.0

            repository.saveReservation(
                reservationId = itemResId,
                inventoryItemId = resolvedItemId,
                storefrontListingId = itemListing?.storefront_listing_id,
                sku = resolvedSku,
                itemTitle = itemTitle,
                buyerName = buyerName,
                buyerEmail = inquiry?.senderEmail,
                buyerPostalAddress = inquiry?.postalAddress,
                paymentMethod = paymentMethod,
                agreedPrice = itemPrice,
                postageAmount = itemPostage,
                currency = itemListing?.currency ?: "GBP",
                paymentReference = sharedPaymentRef,
                status = targetReservationStatus,
                reservedAt = event.timestamp,
                holdExpiresAt = holdExpiresAt,
                notes = orderNotes,
                sourceInquiryId = sourceInquiryId,
            )
            if (isOnlinePaid) {
                repository.updateReservationStatus(
                    reservationId = itemResId,
                    status = "PAID_SOLD",
                    completedAt = event.timestamp,
                    notes = orderNotes,
                )
            }

            warehouseGateway.addProvenanceNote(
                inventoryItemId = resolvedItemId,
                note = if (isOnlinePaid) {
                    "Order $sharedPaymentRef paid online by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
                } else {
                    "Order hold ($itemResId, ref $sharedPaymentRef) placed by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
                },
                title = if (isOnlinePaid) "Order Paid Online" else "Order Placed on Hold",
            )

            val remoteListingId = itemListing?.storefront_listing_id
            if (!remoteListingId.isNullOrBlank()) {
                try {
                    val existingPayload = itemListing.payload_json.let { raw ->
                        try {
                            json.decodeFromString(ListingPayload.serializer(), raw)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val payload = (existingPayload ?: ListingPayload(
                        inventoryItemId = resolvedItemId,
                        targetChannel = itemListing.target_channel,
                        pricing = ListingPricing(askingPrice = itemPrice, currency = itemListing.currency),
                        item = ListingItemDetails(title = itemTitle, sku = resolvedSku),
                        sku = resolvedSku,
                        storefrontListingId = remoteListingId,
                        status = targetListingStatus,
                    )).copy(status = targetListingStatus)
                    apiClient.updateListing(baseUrl, token, remoteListingId, payload)
                } catch (_: Exception) {
                }
            }
        }

        val summaryDesc = if (isOnlinePaid) {
            "Order $sharedPaymentRef (${targetItems.size} item(s)) paid online by $buyerName (£%.2f).".format(totalAgreedPrice)
        } else if (targetItems.size > 1) {
            "Basket order placed on hold ($sharedPaymentRef, ${targetItems.size} items) for $buyerName (£%.2f).".format(totalAgreedPrice)
        } else {
            val skuLabel = primaryListing?.sku ?: primaryBundleItem.sku ?: "UNKNOWN"
            "Order placed on hold ($sharedPaymentRef) for $buyerName ($skuLabel, £%.2f).".format(totalAgreedPrice)
        }

        repository.logSyncEvent(
            eventId = event.eventId,
            timestamp = event.timestamp,
            eventType = if (isOnlinePaid) "ITEM_SOLD" else "ITEM_RESERVED",
            inventoryItemId = resolvedPrimaryId,
            channel = event.channel,
            summary = summaryDesc,
            rawPayloadJson = rawJson,
        )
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

            // 1. If merchant marked the item as OWNED, DISPOSAL, or anything other than FOR_SALE / RESERVED
            if (whItem.status !in listOf("FOR_SALE", "RESERVED")) {
                val displayStatus = if (whItem.status.equals("RESERVED", ignoreCase = true)) "HELD" else whItem.status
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
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ENDED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} because item status changed to $displayStatus.",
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
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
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
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 3. If item has no images attached (at least one image required)
            if (whItem.images.isEmpty()) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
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
                    note = "Listing withdrawn: Item has no images attached. At least one image is required by validation policy.",
                    title = "Listing Withdrawn: Missing Images",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: item has no images attached.",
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
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_REVISED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Revised asking price for ${listing.sku} from £${listing.asking_price} to £${whItem.askingPrice}.",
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
            if (isStopped || kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                return Result.success(publishedCount)
            }
            val effectivePrice = item.askingPrice ?: item.purchasePrice ?: 0.0

            // 1. Validate zero asking price policy
            if (effectivePrice <= 0.0 && !allowZeroPrice) {
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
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
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                }
                continue
            }

            // 3. Validate mandatory catalog metadata (Year, Country, Denomination/Title)
            val metadataIssues = item.validationIssues(allowZeroPrice = allowZeroPrice)
                .filterNot { it == "Missing Image(s)" || it == "£0.00 Asking Price" || it == item.lastErrorMessage?.trim() }
            if (metadataIssues.isNotEmpty()) {
                if (item.status != "FOR_SALE_INVALID") {
                    val reasonStr = metadataIssues.joinToString(", ")
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item is missing required catalog data ($reasonStr).",
                        title = "Validation Failed: $reasonStr",
                    )
                }
                continue
            }

            if (item.status == "FOR_SALE_INVALID") {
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

            val minEbayVal = repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: 2.50
            val channelRes = ChannelPolicy.resolveForItem(
                item = item,
                minEbayItemValue = minEbayVal,
                askingPriceOverride = effectivePrice,
            )
            val resolvedChannel = channelRes.effectiveChannel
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
                    targetChannel = payload.targetChannel,
                )

                repository.logSyncEvent(
                    eventId = "evt_autopub_${item.inventoryItemId}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = item.inventoryItemId,
                    channel = payload.targetChannel,
                    summary = "Auto-published item ${item.inventoryItemId} with SKU $assignedSku.",
                    rawPayloadJson = payloadJson,
                )
                publishedCount++
            } else {
                val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                if (isConnectivityFailure(errorDetail)) {
                    // Storefront is unreachable/offline: do not mark item as validation exception or spam Publishing Error notes
                    break
                }
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Auto-publish rejected by storefront: $errorDetail",
                    title = "Publishing Error",
                )
            }
        }

        return Result.success(publishedCount)
    }

    private fun isConnectivityFailure(errorMessage: String): Boolean {
        val lower = errorMessage.lowercase()
        return lower.contains("failed to connect") ||
            lower.contains("connection refused") ||
            lower.contains("connectexception") ||
            lower.contains("sockettimeoutexception") ||
            lower.contains("unresolvedaddressexception") ||
            lower.contains("connection reset") ||
            lower.contains("eofexception") ||
            lower.contains("network is unreachable") ||
            lower.contains("no route to host")
    }

    suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean = false,
    ): Result<SyncCycleResult> = syncMutex.withLock {
        // 1. Process customer orders, holds, and inquiries FIRST for immediate responsiveness
        val polled = pollSyncUpdates(baseUrl, token).getOrDefault(0)

        // 2. Reconcile or auto-publish listings
        val shouldReconcile = reconcileCatalog || repository.getAllListings().isEmpty()
        val reconciled = if (shouldReconcile) {
            reconcileCatalog(baseUrl, token).getOrDefault(0)
        } else 0
        val warehouseItems = if (warehouseGateway.isAvailable()) {
            try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
        } else emptyList()
        val autoPublished = publishStagedWarehouseItems(baseUrl, token, warehouseItems).getOrDefault(0)
        val drained = drainHoldingQueue(baseUrl, token).getOrDefault(0)
        val revisions = propagateWarehouseRevisions(baseUrl, token, warehouseItems).getOrDefault(0)
        try {
            refreshCustomers(baseUrl, token)
        } catch (_: Exception) {
        }
        _syncGeneration.value += 1L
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
        intervalMs: Long = 10_000L,
    ) {
        stopSyncLoop()
        isStopped = false
        syncJob = scope.launch {
            while (isActive && !isStopped) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank() && !isStopped) {
                    try {
                        runSyncCycle(baseUrl, token)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        // Resilient polling continues on next tick
                    }
                }
                delay(intervalMs)
            }
        }
        sseJob = scope.launch {
            while (isActive && !isStopped) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank() && !isStopped) {
                    try {
                        apiClient.listenToSyncStream(baseUrl, token) {
                            if (!isStopped) {
                                scope.launch {
                                    try {
                                        runSyncCycle(baseUrl, token)
                                    } catch (t: Throwable) {
                                        if (t is kotlinx.coroutines.CancellationException) throw t
                                    }
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                    }
                }
                delay(intervalMs.coerceAtLeast(3_000L))
            }
        }
    }

    fun stopSyncLoop() {
        isStopped = true
        syncJob?.cancel()
        syncJob = null
        sseJob?.cancel()
        sseJob = null
    }

    suspend fun stopSyncLoopAndAwait() {
        isStopped = true
        val job = syncJob
        val sJob = sseJob
        syncJob = null
        sseJob = null
        job?.cancel()
        sJob?.cancel()
        job?.join()
        sJob?.join()
    }
}
