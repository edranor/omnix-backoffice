package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class StorefrontEventProcessor(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val json: Json,
    private val syncGeneration: MutableStateFlow<Long>,
    private val onNotification: () -> ((StorefrontNotification) -> Unit)?,
) {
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
                    lastSyncedAt = BackofficeRepository.currentIsoTimestamp(),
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

                val drainedLabel = resolveHumanItemLabel(
                    inventoryItemId = inventoryItemId,
                    payloadJson = payloadJson,
                    sku = assignedSku,
                )
                repository.logSyncEvent(
                    eventId = "evt_drain_${remote.storefrontListingId}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "QUEUE_DRAINED",
                    inventoryItemId = inventoryItemId,
                    channel = remote.targetChannel,
                    summary = "Drained queued listing $drainedLabel, assigned SKU $assignedSku and activated.",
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
                    val soldLabel = resolveHumanItemLabel(itemId)
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "ITEM_SOLD",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "$soldLabel sold on channel ${event.channel} for ${event.saleDetails?.soldPrice} ${event.saleDetails?.currency}",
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
                            val sender = inquiry.senderName.takeIf { it.isNotBlank() } ?: inquiry.senderEmail ?: "Buyer"
                            onNotification()?.invoke(
                                StorefrontNotification(
                                    title = "New Buyer Enquiry",
                                    message = "Enquiry from $sender regarding ${listing?.sku ?: "catalog item"}",
                                    type = StorefrontNotificationType.INFO,
                                )
                            )
                        }
                        val inquirySubject = if (!resolvedItemId.isNullOrBlank()) {
                            resolveHumanItemLabel(resolvedItemId, sku = listing?.sku)
                        } else {
                            listing?.sku?.takeIf { it.isNotBlank() } ?: "general"
                        }
                        repository.logSyncEvent(
                            eventId = event.eventId,
                            timestamp = event.timestamp,
                            eventType = "INQUIRY_RECEIVED",
                            inventoryItemId = resolvedItemId,
                            channel = event.channel,
                            summary = "Enquiry received from ${inquiry?.senderName} regarding $inquirySubject",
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
                    val errorLabel = resolveHumanItemLabel(itemId)
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "LISTING_ERROR",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Listing error on $errorLabel: ${event.error}",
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
            syncGeneration.value += 1L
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

            val orderNumberText = inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
            warehouseGateway.addProvenanceNote(
                inventoryItemId = resolvedItemId,
                note = if (isOnlinePaid) {
                    "Order$orderNumberText paid online by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
                } else {
                    "Order hold$orderNumberText placed by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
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

        val orderNumberTag = inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        val summaryDesc = if (isOnlinePaid) {
            "Order$orderNumberTag (${targetItems.size} item(s)) paid online by $buyerName (£%.2f).".format(totalAgreedPrice)
        } else if (targetItems.size > 1) {
            "Basket order placed on hold$orderNumberTag (${targetItems.size} items) for $buyerName (£%.2f).".format(totalAgreedPrice)
        } else {
            val primaryLabel = resolveHumanItemLabel(
                inventoryItemId = primaryListing?.inventory_item_id ?: resolvedPrimaryId,
                sku = primaryListing?.sku ?: primaryBundleItem.sku,
            )
            "Order placed on hold$orderNumberTag for $buyerName ($primaryLabel, £%.2f).".format(totalAgreedPrice)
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

        onNotification()?.invoke(
            StorefrontNotification(
                title = if (isOnlinePaid) "New Order Received" else "New Order Hold",
                message = summaryDesc,
                type = StorefrontNotificationType.INFO,
            )
        )
    }

    suspend fun resolveHumanItemLabel(
        inventoryItemId: String?,
        payloadJson: String? = null,
        sku: String? = null,
    ): String {
        val listing = inventoryItemId?.takeIf { it.isNotBlank() }?.let { repository.getListing(it) }
        val whItem = inventoryItemId?.takeIf { it.isNotBlank() }?.let {
            try {
                warehouseGateway.getItemById(it)
            } catch (_: Exception) {
                null
            }
        }
        return whItem?.toDisplayLabel(fallbackSku = sku ?: listing?.sku)
            ?: extractPayloadDescription(payloadJson, json)
            ?: listing?.toDerivedDescription(json)
            ?: sku?.takeIf { it.isNotBlank() }
            ?: listing?.sku?.takeIf { it.isNotBlank() }
            ?: "item"
    }
}
