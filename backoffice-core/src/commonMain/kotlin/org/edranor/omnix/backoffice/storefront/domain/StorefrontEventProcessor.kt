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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveInquiryParams
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class StorefrontEventProcessor(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val json: Json,
    private val syncGeneration: MutableStateFlow<Long>,
    private val onNotification: () -> ((StorefrontNotification) -> Unit)?,
    private val onOrderCreated: () -> ((orderId: String, orderNumber: String, totalAmount: Double, currency: String) -> Unit)? = { null },
    internal val lifecycleCoordinator: ListingLifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    ),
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
            val existingListing = repository.getListing(inventoryItemId)
            val assignedSku = lifecycleCoordinator.resolveOrAssignSku(
                inventoryItemId = inventoryItemId,
                categoryCode = remote.item?.categoryCode,
                categoryName = null,
                existingListing = existingListing,
                candidateSku = remote.sku,
            )

            val itemDetails = (remote.item ?: ListingItemDetails(title = "Item")).copy(sku = assignedSku)
            val payload = ListingPayload(
                inventoryItemId = inventoryItemId,
                targetChannel = remote.targetChannel,
                pricing = remote.pricing ?: ListingPricing(askingPrice = 0.0),
                item = itemDetails,
                sku = assignedSku,
                storefrontListingId = remote.storefrontListingId,
                status = BackofficeListingStatus.ACTIVE.name,
            )

            val outcome = lifecycleCoordinator.updateListingPayload(
                UpdateListingPayloadRequest(
                    payload = payload,
                    storefrontListingIdHint = remote.storefrontListingId,
                    validateInput = false,
                    syncImages = true,
                    failOnRemoteError = true,
                    listingTitleOverride = null,
                    fallbackShowcaseUrl = remote.showcaseUrl,
                    baseUrlOverride = baseUrl,
                    tokenOverride = token,
                    eventType = "QUEUE_DRAINED",
                    eventId = "evt_drain_${remote.storefrontListingId}",
                    eventSummaryBuilder = { _, sku, payloadJson ->
                        val drainedLabel = resolveHumanItemLabel(
                            inventoryItemId = inventoryItemId,
                            payloadJson = payloadJson,
                            sku = sku,
                        )
                        "Drained queued listing $drainedLabel, assigned SKU $sku and activated."
                    },
                ),
            )
            if (outcome is ListingUpdateOutcome.Updated) {
                activatedCount++
            }
        }

        return Result.success(activatedCount)
    }

    suspend fun pollSyncUpdates(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        val cursor = repository.getSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR)
        val updatesRes = apiClient.pullUpdates(baseUrl, token, sinceCursor = cursor)
        val updateData = updatesRes.getOrElse { return Result.failure(it) }

        var processedCount = 0
        for (event in updateData.events) {
            val itemId = event.inventoryItemId
            val rawJson = json.encodeToString(SyncEvent.serializer(), event)

            when (event.type) {
                "ITEM_SOLD" -> {
                    if (!itemId.isNullOrBlank()) {
                        lifecycleCoordinator.transitionToSold(
                            TransitionToSoldRequest(
                                inventoryItemId = itemId,
                                soldPrice = event.saleDetails?.soldPrice,
                                soldDate = event.timestamp,
                                soldTo = event.saleDetails?.buyerHandle,
                                syncRemote = false,
                            ),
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
                                SaveInquiryParams(
                                    inquiryId = event.eventId,
                                    inventoryItemId = resolvedItemId,
                                    sku = listing?.sku,
                                    itemTitle = listing?.listing_title_override,
                                    channel = event.channel ?: "showcase",
                                    senderName = inquiry.senderName,
                                    senderEmail = inquiry.senderEmail,
                                    message = inquiry.message,
                                    status = InquiryStatus.UNREAD.name,
                                    receivedAt = event.timestamp,
                                ),
                            )
                            if (!resolvedItemId.isNullOrBlank()) {
                                warehouseGateway.addProvenanceNote(
                                    inventoryItemId = resolvedItemId,
                                    note = "Enquiry received from ${inquiry.senderName} (${inquiry.senderEmail ?: "no email"}): ${inquiry.message}",
                                    title = "Storefront Enquiry",
                                )
                            }
                            val sender = inquiry.senderName.takeIf { it.isNotBlank() } ?: inquiry.senderEmail ?: "Buyer"
                            val notifSubject = listing?.sku?.takeIf { it.isNotBlank() }
                                ?: listing?.listing_title_override?.takeIf { it.isNotBlank() }
                                ?: "General enquiry"
                            val snippet = inquiry.message.trim().replace(Regex("\\s+"), " ").take(100)
                            val notifMessage = if (snippet.isNotBlank()) {
                                "$sender ($notifSubject): $snippet"
                            } else {
                                "Enquiry from $sender ($notifSubject)"
                            }
                            onNotification()?.invoke(
                                StorefrontNotification(
                                    title = "New Buyer Enquiry",
                                    message = notifMessage,
                                    type = StorefrontNotificationType.INFO,
                                ),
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

        val nextCursor = updateData.cursor
        if (!nextCursor.isNullOrBlank()) {
            apiClient.ackUpdates(baseUrl, token, nextCursor)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, nextCursor)
        }

        if (processedCount > 0) {
            syncGeneration.update { it + 1L }
        }

        return Result.success(processedCount)
    }

    private data class AutoHoldOrderContext(
        val baseUrl: String,
        val token: String,
        val event: SyncEvent,
        val inquiry: InquiryDetails?,
        val resId: String,
        val holdExpiresAt: String,
        val buyerName: String,
        val paymentMethod: String,
        val isOnlinePaid: Boolean,
        val resolvedDeliveryMethod: String?,
        val orderPostageAmount: Double,
        val sourceInquiryId: String?,
        val sharedPaymentRef: String,
        val targetReservationStatus: String,
        val orderNotes: String?,
        val itemCount: Int,
    )

    private suspend fun handleAutoHoldFromOrderEvent(
        baseUrl: String,
        token: String,
        event: SyncEvent,
        rawItemId: String,
        rawJson: String,
    ) {
        val inquiry = event.inquiryDetails
        val targetItems = resolveOrderTargetItems(inquiry, rawItemId)
        val primaryBundleItem = targetItems.first()
        val primaryListing = findListingByAnyId(primaryBundleItem.inventoryItemId)
        val resolvedPrimaryId = primaryListing?.inventory_item_id ?: primaryBundleItem.inventoryItemId

        val resId = "res_${event.eventId.removePrefix("evt_")}"
        val holdDays = (inquiry?.holdDurationDays ?: 14).coerceAtLeast(1)
        val holdExpiresAt = org.edranor.omnix.backoffice.platform.PlatformTime
            .addDaysToLocalDateIso(event.timestamp.take(10), holdDays.toLong()) + "T23:59:59"
        val isOnlinePaid = inquiry?.orderStatus?.equals("PAID", ignoreCase = true) == true
        val (resolvedDeliveryMethod, orderPostageAmount) = resolveOrderShippingAndPostage(inquiry)
        val orderContext = AutoHoldOrderContext(
            baseUrl = baseUrl,
            token = token,
            event = event,
            inquiry = inquiry,
            resId = resId,
            holdExpiresAt = holdExpiresAt,
            buyerName = inquiry?.senderName?.takeIf { it.isNotBlank() } ?: "Buyer Reservation",
            paymentMethod = PaymentMethod.normalizeDbCode(inquiry?.paymentMethod),
            isOnlinePaid = isOnlinePaid,
            resolvedDeliveryMethod = resolvedDeliveryMethod,
            orderPostageAmount = orderPostageAmount,
            sourceInquiryId = if (repository.getInquiry(event.eventId) != null) event.eventId else null,
            sharedPaymentRef = inquiry?.orderNumber?.takeIf { it.isNotBlank() } ?: "REF-$resId",
            targetReservationStatus = if (isOnlinePaid) ReservationStatus.PAID_SOLD.name else ReservationStatus.PENDING_PAYMENT.name,
            orderNotes = buildOrderNotes(inquiry, isOnlinePaid),
            itemCount = targetItems.size,
        )

        val totalAgreedPrice = targetItems.withIndex().sumOf { (index, bItem) ->
            applyOrderItemHoldOrSale(orderContext, index, bItem)
        }

        val summaryDesc = buildAutoHoldSummary(
            context = orderContext,
            primaryListing = primaryListing,
            primaryBundleItem = primaryBundleItem,
            resolvedPrimaryId = resolvedPrimaryId,
            totalAgreedPrice = totalAgreedPrice,
        )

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
            ),
        )

        onOrderCreated()?.invoke(
            resId,
            orderContext.sharedPaymentRef,
            totalAgreedPrice + orderPostageAmount,
            primaryListing?.currency ?: "GBP",
        )
    }

    private fun findListingByAnyId(rawId: String) =
        repository.getListing(rawId)
            ?: repository.getListingByStorefrontId(rawId)
            ?: repository.getListingBySku(rawId)

    private fun resolveOrderTargetItems(
        inquiry: InquiryDetails?,
        rawItemId: String,
    ): List<BundleItemSummary> {
        val bundleItems = inquiry?.bundleItems.orEmpty()
        if (bundleItems.isNotEmpty()) return bundleItems
        val singleListing = findListingByAnyId(rawItemId)
        return listOf(
            BundleItemSummary(
                inventoryItemId = singleListing?.inventory_item_id ?: rawItemId,
                sku = singleListing?.sku,
                title = singleListing?.listing_title_override ?: "Item Hold",
                askingPrice = inquiry?.agreedPrice ?: singleListing?.asking_price ?: 0.0,
            ),
        )
    }

    private fun resolveOrderShippingAndPostage(inquiry: InquiryDetails?): Pair<String?, Double> {
        val configuredRates = repository.getShippingRateOptions()
        val zoneKey = inquiry?.shippingZone?.trim()
        val matchedRateOption = if (!zoneKey.isNullOrBlank()) {
            configuredRates.firstOrNull {
                it.id.equals(zoneKey, ignoreCase = true) ||
                    it.label.equals(zoneKey, ignoreCase = true) ||
                    it.label.contains(zoneKey, ignoreCase = true)
            }
        } else {
            configuredRates.firstOrNull()
        }
        val resolvedDeliveryMethod = matchedRateOption?.label ?: zoneKey?.takeIf { it.isNotBlank() }
        val orderPostageAmount = inquiry?.postageAmount ?: if (!zoneKey.isNullOrBlank()) {
            matchedRateOption?.amount ?: when (zoneKey.uppercase()) {
                "EUROPE", "EU" -> repository.getSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE)?.toDoubleOrNull() ?: 4.00
                "ROW", "REST_OF_WORLD", "WORLD" -> repository.getSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW)?.toDoubleOrNull() ?: 6.00
                "FREE", "NONE" -> 0.0
                else -> configuredRates.firstOrNull()?.amount ?: 1.25
            }
        } else {
            configuredRates.firstOrNull()?.amount ?: 1.25
        }
        return resolvedDeliveryMethod to orderPostageAmount
    }

    private fun buildOrderNotes(inquiry: InquiryDetails?, isOnlinePaid: Boolean): String? =
        buildList {
            inquiry?.message?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (isOnlinePaid) {
                val pRef = inquiry?.paymentReference?.takeIf { it.isNotBlank() }
                add(if (pRef != null) "[Online Payment Confirmed: $pRef]" else "[Online Payment Confirmed]")
            }
        }.joinToString(" ").ifBlank { null }

    private suspend fun applyOrderItemHoldOrSale(
        ctx: AutoHoldOrderContext,
        index: Int,
        bItem: BundleItemSummary,
    ): Double {
        val itemListing = findListingByAnyId(bItem.inventoryItemId)
        val resolvedItemId = itemListing?.inventory_item_id ?: bItem.inventoryItemId
        val resolvedSku = bItem.sku ?: itemListing?.sku ?: "UNKNOWN"
        val itemTitle = bItem.title.takeIf { it.isNotBlank() }
            ?: itemListing?.listing_title_override
            ?: "Item Hold"
        val itemPrice = if (ctx.itemCount == 1) {
            ctx.inquiry?.agreedPrice ?: itemListing?.asking_price ?: bItem.askingPrice
        } else {
            bItem.askingPrice.takeIf { it > 0.0 } ?: itemListing?.asking_price ?: 0.0
        }

        if (ctx.isOnlinePaid) {
            lifecycleCoordinator.transitionToSold(
                TransitionToSoldRequest(
                    inventoryItemId = resolvedItemId,
                    soldPrice = itemPrice,
                    soldDate = ctx.event.timestamp,
                    soldTo = ctx.buyerName,
                    fallbackSku = resolvedSku,
                    fallbackTitle = itemTitle,
                    currency = itemListing?.currency ?: "GBP",
                    syncRemote = !itemListing?.storefront_listing_id.isNullOrBlank(),
                    baseUrlOverride = ctx.baseUrl,
                    tokenOverride = ctx.token,
                ),
            )
        } else {
            lifecycleCoordinator.transitionToReserved(
                TransitionToReservedRequest(
                    inventoryItemId = resolvedItemId,
                    timestamp = ctx.event.timestamp,
                    fallbackSku = resolvedSku,
                    fallbackTitle = itemTitle,
                    agreedPrice = itemPrice,
                    currency = itemListing?.currency ?: "GBP",
                    syncRemote = !itemListing?.storefront_listing_id.isNullOrBlank(),
                    baseUrlOverride = ctx.baseUrl,
                    tokenOverride = ctx.token,
                ),
            )
        }

        val itemResId = if (index == 0) ctx.resId else "${ctx.resId}_${index + 1}"
        val itemPostage = if (index == 0) ctx.orderPostageAmount else 0.0
        repository.saveReservation(
            SaveReservationParams(
                reservationId = itemResId,
                inventoryItemId = resolvedItemId,
                storefrontListingId = itemListing?.storefront_listing_id,
                sku = resolvedSku,
                itemTitle = itemTitle,
                buyerName = ctx.buyerName,
                buyerEmail = ctx.inquiry?.senderEmail,
                buyerPostalAddress = ctx.inquiry?.postalAddress,
                paymentMethod = ctx.paymentMethod,
                agreedPrice = itemPrice,
                postageAmount = itemPostage,
                currency = itemListing?.currency ?: "GBP",
                paymentReference = ctx.sharedPaymentRef,
                status = ctx.targetReservationStatus,
                reservedAt = ctx.event.timestamp,
                holdExpiresAt = ctx.holdExpiresAt,
                completedAt = if (ctx.isOnlinePaid) ctx.event.timestamp else null,
                notes = ctx.orderNotes,
                sourceInquiryId = ctx.sourceInquiryId,
                deliveryMethod = ctx.resolvedDeliveryMethod,
            ),
        )

        val orderNumberText = ctx.inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
        warehouseGateway.addProvenanceNote(
            inventoryItemId = resolvedItemId,
            note = if (ctx.isOnlinePaid) {
                "Order$orderNumberText paid online by ${ctx.buyerName} (${ctx.inquiry?.senderEmail ?: "no email"}) via ${ctx.paymentMethod}."
            } else {
                "Order hold$orderNumberText placed by ${ctx.buyerName} (${ctx.inquiry?.senderEmail ?: "no email"}) via ${ctx.paymentMethod}."
            },
            title = if (ctx.isOnlinePaid) "Order Paid Online" else "Order Placed on Hold",
        )
        return itemPrice
    }

    private suspend fun buildAutoHoldSummary(
        context: AutoHoldOrderContext,
        primaryListing: org.edranor.omnix.backoffice.database.Storefront_listing?,
        primaryBundleItem: BundleItemSummary,
        resolvedPrimaryId: String,
        totalAgreedPrice: Double,
    ): String {
        val orderNumberTag = context.inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        val formattedTotal = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(totalAgreedPrice)
        return when {
            context.isOnlinePaid ->
                "Order$orderNumberTag (${context.itemCount} item(s)) paid online by ${context.buyerName} ($formattedTotal)."
            context.itemCount > 1 ->
                "Basket order placed on hold$orderNumberTag (${context.itemCount} items) for ${context.buyerName} ($formattedTotal)."
            else -> {
                val primaryLabel = resolveHumanItemLabel(
                    inventoryItemId = primaryListing?.inventory_item_id ?: resolvedPrimaryId,
                    sku = primaryListing?.sku ?: primaryBundleItem.sku,
                )
                "Order placed on hold$orderNumberTag for ${context.buyerName} ($primaryLabel, $formattedTotal)."
            }
        }
    }

    suspend fun resolveHumanItemLabel(
        inventoryItemId: String?,
        payloadJson: String? = null,
        sku: String? = null,
    ): String {
        val listing = inventoryItemId?.takeIf { it.isNotBlank() }?.let { repository.getListing(it) }
        val whItem = inventoryItemId?.takeIf { it.isNotBlank() }?.let {
            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "StorefrontEventProcessor",
                "Failed to load warehouse item $it for display label",
                null,
            ) {
                warehouseGateway.getItemById(it)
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
