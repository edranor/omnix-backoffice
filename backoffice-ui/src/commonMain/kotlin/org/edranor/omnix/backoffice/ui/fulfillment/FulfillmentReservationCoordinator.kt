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

package org.edranor.omnix.backoffice.ui.fulfillment

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import kotlin.random.Random

data class CreateReservationRequest(
    val inventoryItemId: String,
    val itemTitle: String,
    val sku: String,
    val agreedPrice: Double,
    val postageAmount: Double,
    val paymentMethod: String,
    val holdDurationDays: Int,
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val notes: String? = null,
    val sourceInquiryId: String? = null,
)

internal class FulfillmentReservationCoordinator(
    private val engine: BackofficeEngine,
    private val json: Json,
    private val uiState: MutableStateFlow<FulfillmentUiState>,
    private val scope: CoroutineScope,
    private val onCloseReservationDialog: () -> Unit,
    private val onReloadData: () -> Unit,
) {
    private data class AddedOrderLine(
        val reservationId: String,
        val line: ManualOrderLineRequest,
        val resolvedSku: String,
        val storefrontListingId: String?,
    )

    /**
     * Serializes background remote Storefront order/listing sync calls so rapid local transitions
     * (e.g. Mark Paid followed immediately by Dispatch) always arrive at Storefront in order.
     */
    private val remoteOrderSyncMutex = Mutex()
    fun createReservation(request: CreateReservationRequest) {
        val inventoryItemId = request.inventoryItemId
        val itemTitle = request.itemTitle
        val sku = request.sku
        val agreedPrice = request.agreedPrice
        val postageAmount = request.postageAmount
        val paymentMethod = request.paymentMethod
        val holdDurationDays = request.holdDurationDays
        val buyerName = request.buyerName
        val buyerEmail = request.buyerEmail
        val buyerPostalAddress = request.buyerPostalAddress
        val notes = request.notes
        val sourceInquiryId = request.sourceInquiryId
        scope.launch {
            val resId = "res_${Random.nextInt(100000, 999999)}"
            val nowStr = engine.currentIsoTimestamp()
            val expireStr = PlatformTime.addDaysToNowLocalDateTimeIso(holdDurationDays.toLong())

            val listing = engine.getListing(inventoryItemId)
            val effectiveSourceInquiryId = if (!sourceInquiryId.isNullOrBlank() && engine.getInquiry(sourceInquiryId) != null) {
                sourceInquiryId
            } else null

            engine.saveReservation(
                SaveReservationParams(
                    reservationId = resId,
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = listing?.storefrontListingId,
                    sku = sku.ifBlank { listing?.sku ?: "SKU-PENDING" },
                    itemTitle = itemTitle,
                    buyerName = buyerName,
                    buyerEmail = buyerEmail,
                    buyerPostalAddress = buyerPostalAddress,
                    paymentMethod = paymentMethod,
                    agreedPrice = agreedPrice,
                    postageAmount = postageAmount,
                    currency = listing?.currency ?: "GBP",
                    paymentReference = "REF-$resId",
                    status = ReservationStatus.PENDING_PAYMENT.name,
                    reservedAt = nowStr,
                    holdExpiresAt = expireStr,
                    notes = notes,
                    sourceInquiryId = effectiveSourceInquiryId,
                ),
            )

            // Synchronize RESERVED status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            var remoteWarning: String? = null
            engine.transitionToReserved(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    fallbackSku = sku,
                    fallbackTitle = itemTitle,
                    agreedPrice = agreedPrice,
                    currency = listing?.currency ?: "GBP",
                    onRemoteWarning = { remoteWarning = it },
                ),
            )

            // If converted from inquiry, mark inquiry CONVERTED_TO_HOLD
            if (effectiveSourceInquiryId != null) {
                val currentInq = engine.getInquiry(effectiveSourceInquiryId)
                engine.updateInquiryStatus(
                    inquiryId = effectiveSourceInquiryId,
                    status = "CONVERTED_TO_HOLD",
                    sellerReplyNotes = currentInq?.sellerReplyNotes ?: "Converted to reservation",
                )
            }

            val resolvedSku = sku.ifBlank {
                listing?.sku?.takeIf { it.isNotBlank() }
                    ?: listing?.toDerivedDescription(json)
                    ?: "SKU-PENDING"
            }
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_hold_$resId",
                    timestamp = nowStr,
                    eventType = "ITEM_RESERVED",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Placed $resolvedSku on hold for $buyerName (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(agreedPrice, listing?.currency)}).",
                ),
            )

            onCloseReservationDialog()
            onReloadData()
            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            uiState.update { it.copy(feedbackMessage = "Hold confirmed for $buyerName ($resolvedSku).$warnSuffix") }
        }
    }

    fun createManualOrder(
        request: CreateManualOrderRequest,
        onCloseDialog: () -> Unit,
    ) {
        if (request.items.isEmpty() || request.buyerName.isBlank()) return
        scope.launch {
            try {
                val orderNumSuffix = Random.nextInt(100000, 999999)
                val orderRef = "MAN-$orderNumSuffix"
                val baseResId = "res_man_$orderNumSuffix"
                val nowStr = engine.currentIsoTimestamp()
                val expireStr = PlatformTime.addDaysToNowLocalDateTimeIso(request.holdDurationDays.toLong().coerceAtLeast(1L))
                val normalizedMethod = org.edranor.omnix.backoffice.storefront.domain.PaymentMethod.normalizeDbCode(request.paymentMethod)
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val remoteWarnings = mutableListOf<String>()

                request.items.forEachIndexed { idx, line ->
                    val resId = if (idx == 0) baseResId else "${baseResId}_${idx + 1}"
                    val listing = engine.getListing(line.inventoryItemId)
                    val explicitSku = line.sku.trim().takeIf { it.isNotBlank() && !it.equals("UNLISTED", ignoreCase = true) }
                    val baseNotes = request.notes?.trim()?.takeIf { it.isNotBlank() }
                    val initialStatus = if (request.markPaidImmediately) {
                        ReservationStatus.PAID_SOLD.name
                    } else {
                        ReservationStatus.PENDING_PAYMENT.name
                    }

                    val transitionedListing = if (request.markPaidImmediately) {
                        engine.transitionToSold(
                            org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                                inventoryItemId = line.inventoryItemId,
                                soldPrice = line.agreedPrice,
                                soldDate = nowStr,
                                soldTo = request.buyerName.trim(),
                                fallbackSku = explicitSku,
                                fallbackTitle = line.itemTitle,
                                currency = line.currency.ifBlank { listing?.currency ?: "GBP" },
                                baseUrlOverride = sfUrl,
                                tokenOverride = sfToken,
                                onRemoteWarning = { remoteWarnings += it },
                            ),
                        )
                    } else {
                        engine.transitionToReserved(
                            org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                                inventoryItemId = line.inventoryItemId,
                                timestamp = nowStr,
                                fallbackSku = explicitSku,
                                fallbackTitle = line.itemTitle,
                                agreedPrice = line.agreedPrice,
                                currency = line.currency.ifBlank { listing?.currency ?: "GBP" },
                                baseUrlOverride = sfUrl,
                                tokenOverride = sfToken,
                                onRemoteWarning = { remoteWarnings += it },
                            ),
                        )
                    }

                    val resolvedSku = transitionedListing?.sku?.takeIf { it.isNotBlank() }
                        ?: explicitSku
                        ?: listing?.sku?.takeIf { it.isNotBlank() }
                        ?: "MAN-$orderNumSuffix-${idx + 1}"

                    engine.saveReservation(
                        SaveReservationParams(
                            reservationId = resId,
                            inventoryItemId = line.inventoryItemId,
                            storefrontListingId = transitionedListing?.storefrontListingId ?: listing?.storefrontListingId,
                            sku = resolvedSku,
                            itemTitle = line.itemTitle,
                            buyerName = request.buyerName.trim(),
                            buyerEmail = request.buyerEmail?.trim()?.takeIf { it.isNotBlank() },
                            buyerPostalAddress = request.buyerPostalAddress?.trim()?.takeIf { it.isNotBlank() },
                            paymentMethod = normalizedMethod,
                            agreedPrice = line.agreedPrice,
                            postageAmount = if (idx == 0) request.postageAmount else 0.0,
                            currency = line.currency.ifBlank { listing?.currency ?: "GBP" },
                            paymentReference = orderRef,
                            status = initialStatus,
                            reservedAt = nowStr,
                            holdExpiresAt = expireStr,
                            notes = baseNotes,
                            sourceInquiryId = null,
                        ),
                    )

                    if (request.markPaidImmediately) {
                        if (request.markDispatchedImmediately) {
                            val dispatchedNotes = listOfNotNull(baseNotes, "[Dispatched - Handed Over / Collected]").joinToString(" ")
                            engine.updateReservationDispatch(
                                reservationId = resId,
                                status = ReservationStatus.PAID_SOLD.name,
                                completedAt = nowStr,
                                dispatchedAt = nowStr,
                                trackingNumber = null,
                                trackingCarrier = "In Person / Fair",
                                notes = dispatchedNotes,
                            )
                        } else {
                            engine.updateReservationStatus(
                                reservationId = resId,
                                status = ReservationStatus.PAID_SOLD.name,
                                completedAt = nowStr,
                                notes = baseNotes,
                            )
                        }
                        engine.logSyncEvent(
                            LogSyncEventRequest(
                                eventId = "evt_man_sold_$resId",
                                timestamp = nowStr,
                                eventType = "ITEM_SOLD",
                                inventoryItemId = line.inventoryItemId,
                                channel = transitionedListing?.targetChannel ?: "OFFLINE",
                                summary = "Manual order $orderRef ($resolvedSku): sold to ${request.buyerName.trim()} for ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(line.agreedPrice, line.currency)}.",
                            ),
                        )
                    } else {
                        engine.logSyncEvent(
                            LogSyncEventRequest(
                                eventId = "evt_man_hold_$resId",
                                timestamp = nowStr,
                                eventType = "ITEM_RESERVED",
                                inventoryItemId = line.inventoryItemId,
                                channel = transitionedListing?.targetChannel ?: "OFFLINE",
                                summary = "Manual hold $orderRef ($resolvedSku) placed for ${request.buyerName.trim()} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(line.agreedPrice, line.currency)}).",
                            ),
                        )
                    }
                }

                onCloseDialog()
                onReloadData()
                val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                    ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                    .orEmpty()
                val statusLabel = when {
                    request.markPaidImmediately && request.markDispatchedImmediately -> "Paid & Dispatched"
                    request.markPaidImmediately -> "Paid (Ready to Dispatch)"
                    else -> "On Hold"
                }
                val itemCountLabel = if (request.items.size == 1) "1 item" else "${request.items.size} items"
                uiState.update {
                    it.copy(
                        feedbackMessage = "Manual order $orderRef created ($itemCountLabel, $statusLabel) for ${request.buyerName.trim()}.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(feedbackMessage = "Failed to create manual order: ${e.message ?: e::class.simpleName}")
                }
            }
        }
    }

    fun addItemsToOrder(
        group: ReservationOrderGroup,
        items: List<ManualOrderLineRequest>,
        onCloseDialog: () -> Unit,
    ) {
        if (items.isEmpty() || group.typedStatus != ReservationStatus.PENDING_PAYMENT) return
        scope.launch {
            try {
                val nowStr = engine.currentIsoTimestamp()
                val primary = group.primaryReservation
                val paymentRef = primary.paymentReference?.takeIf { it.isNotBlank() } ?: group.orderRef
                val orderRef = resolveOrderReference(primary).removePrefix("REF-")
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)

                // If this order originated only in the Storefront mirror (storefront_order),
                // materialize existing line items into storefront_reservation first so they are
                // preserved once local reservations exist for this orderRef.
                val existingLocalIds = engine.getAllReservations().map { it.reservationId }.toMutableSet()
                val normalizedPrimaryMethod = org.edranor.omnix.backoffice.storefront.domain.PaymentMethod.normalizeDbCode(primary.paymentMethod)
                for (existing in group.items) {
                    if (existing.reservationId !in existingLocalIds) {
                        engine.saveReservation(
                            SaveReservationParams(
                                reservationId = existing.reservationId,
                                inventoryItemId = existing.inventoryItemId,
                                storefrontListingId = existing.storefrontListingId,
                                sku = existing.sku,
                                itemTitle = existing.itemTitle,
                                buyerName = existing.buyerName,
                                buyerEmail = existing.buyerEmail,
                                buyerPostalAddress = existing.buyerPostalAddress,
                                paymentMethod = org.edranor.omnix.backoffice.storefront.domain.PaymentMethod.normalizeDbCode(existing.paymentMethod),
                                agreedPrice = existing.agreedPrice,
                                postageAmount = existing.postageAmount,
                                currency = existing.currency,
                                paymentReference = paymentRef,
                                status = existing.status,
                                reservedAt = existing.reservedAt,
                                holdExpiresAt = existing.holdExpiresAt,
                                notes = existing.notes,
                                sourceInquiryId = existing.sourceInquiryId,
                            ),
                        )
                        existingLocalIds.add(existing.reservationId)
                    }
                }

                // Preserve the primary reservation ID as prefix unless it is already a numbered
                // sibling of another item in the same group (avoids stripping random/numeric IDs
                // such as `res_man_123456` or `res_ord_1` and colliding with unrelated orders).
                val strippedPrimary = Regex("^(.+)_\\d+$").matchEntire(primary.reservationId)?.groupValues?.get(1)
                val baseId = if (strippedPrimary != null && group.items.any { it.reservationId == strippedPrimary }) {
                    strippedPrimary
                } else {
                    primary.reservationId
                }
                val siblingSeqRegex = Regex("^${Regex.escape(baseId)}_(\\d+)$")
                var nextSeq = (
                    group.items.mapNotNull { siblingSeqRegex.matchEntire(it.reservationId)?.groupValues?.get(1)?.toIntOrNull() }
                        .maxOrNull() ?: 1
                    ) + 1
                val addedEntries = mutableListOf<AddedOrderLine>()

                for (line in items) {
                    var resId = "${baseId}_${nextSeq++}"
                    while (resId in existingLocalIds) {
                        resId = "${baseId}_${nextSeq++}"
                    }
                    existingLocalIds.add(resId)
                    val listing = engine.getListing(line.inventoryItemId)
                    val explicitSku = line.sku.trim().takeIf { it.isNotBlank() && !it.equals("UNLISTED", ignoreCase = true) }
                    val resolvedSku = listing?.sku?.takeIf { it.isNotBlank() }
                        ?: explicitSku
                        ?: "ITEM-${nextSeq - 1}"
                    val itemCurrency = line.currency.ifBlank { listing?.currency ?: primary.currency }

                    engine.saveReservation(
                        SaveReservationParams(
                            reservationId = resId,
                            inventoryItemId = line.inventoryItemId,
                            storefrontListingId = listing?.storefrontListingId,
                            sku = resolvedSku,
                            itemTitle = line.itemTitle,
                            buyerName = primary.buyerName,
                            buyerEmail = primary.buyerEmail,
                            buyerPostalAddress = primary.buyerPostalAddress,
                            paymentMethod = normalizedPrimaryMethod,
                            agreedPrice = line.agreedPrice,
                            postageAmount = 0.0,
                            currency = itemCurrency,
                            paymentReference = paymentRef,
                            status = ReservationStatus.PENDING_PAYMENT.name,
                            reservedAt = primary.reservedAt.ifBlank { nowStr },
                            holdExpiresAt = primary.holdExpiresAt,
                            notes = primary.notes,
                            sourceInquiryId = null,
                        ),
                    )
                    addedEntries += AddedOrderLine(
                        reservationId = resId,
                        line = line,
                        resolvedSku = resolvedSku,
                        storefrontListingId = listing?.storefrontListingId,
                    )
                }

                // Update local mirrored Storefront order if present so Reports/Customers stay consistent
                updateLocalMirroredOrder(orderRef) { ord ->
                    val newOrderItems = addedEntries.map { entry ->
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_${entry.reservationId}",
                            orderId = ord.id,
                            listingId = entry.storefrontListingId,
                            inventoryItemId = entry.line.inventoryItemId,
                            sku = entry.resolvedSku,
                            title = entry.line.itemTitle,
                            price = entry.line.agreedPrice,
                            currency = entry.line.currency.ifBlank { ord.currency },
                        )
                    }
                    val updatedItems = ord.items + newOrderItems
                    val newSubtotal = updatedItems.sumOf { it.price }
                    ord.copy(
                        items = updatedItems,
                        subtotalAmount = newSubtotal,
                        totalAmount = newSubtotal + ord.shippingAmount + ord.taxAmount,
                        updatedAt = nowStr,
                    )
                }

                val addedLabel = if (addedEntries.size == 1) "1 item" else "${addedEntries.size} items"
                val baseMsg = "Added $addedLabel to order ${group.orderRef}."
                onCloseDialog()
                onReloadData()
                uiState.update { it.copy(feedbackMessage = baseMsg) }

                // Synchronize RESERVED status across listings, warehouse, and remote Storefront in background
                scope.launch {
                    remoteOrderSyncMutex.withLock {
                        val remoteWarnings = mutableListOf<String>()
                        for (entry in addedEntries) {
                            try {
                                val transitioned = engine.transitionToReserved(
                                    org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                                        inventoryItemId = entry.line.inventoryItemId,
                                        timestamp = nowStr,
                                        fallbackSku = entry.resolvedSku,
                                        fallbackTitle = entry.line.itemTitle,
                                        agreedPrice = entry.line.agreedPrice,
                                        currency = entry.line.currency.ifBlank { primary.currency },
                                        baseUrlOverride = sfUrl,
                                        tokenOverride = sfToken,
                                        onRemoteWarning = { remoteWarnings += it },
                                    ),
                                )
                                engine.logSyncEvent(
                                    LogSyncEventRequest(
                                        eventId = "evt_add_hold_${entry.reservationId}",
                                        timestamp = nowStr,
                                        eventType = "ITEM_RESERVED",
                                        inventoryItemId = entry.line.inventoryItemId,
                                        channel = transitioned?.targetChannel ?: "DIRECT",
                                        summary = "Added ${entry.resolvedSku} to order ${group.orderRef} for ${primary.buyerName} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(entry.line.agreedPrice, entry.line.currency)}).",
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                remoteWarnings += e.message ?: "Failed to sync reserved status for ${entry.resolvedSku}"
                            }
                        }
                        val distinctWarnings = remoteWarnings.distinct()
                        if (distinctWarnings.isNotEmpty()) {
                            uiState.update {
                                it.copy(feedbackMessage = "$baseMsg (Storefront sync warning: ${distinctWarnings.joinToString("; ")})")
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onCloseDialog()
                uiState.update {
                    it.copy(feedbackMessage = "Failed to add item(s) to order: ${e.message ?: e::class.simpleName}")
                }
            }
        }
    }

    suspend fun getRelatedOrderReservations(reservation: BackofficeReservation): List<BackofficeReservation> {
        val targetRef = resolveOrderReference(reservation)
        val targetStatus = reservation.status.uppercase()
        val localMatches = engine.getAllReservations().filter {
            resolveOrderReference(it).equals(targetRef, ignoreCase = true) &&
                it.status.uppercase() == targetStatus
        }
        val matching = if (localMatches.isNotEmpty()) {
            localMatches
        } else {
            engine.getMergedReservationsWithMirrorAndArchive().filter {
                resolveOrderReference(it).equals(targetRef, ignoreCase = true) &&
                    it.status.uppercase() == targetStatus
            }
        }
        return if (matching.isNotEmpty()) {
            matching.sortedWith(
                compareBy<BackofficeReservation> { reservationItemSequenceIndex(it.reservationId) }
                    .thenBy { it.reservationId },
            )
        } else {
            listOf(reservation)
        }
    }

    private suspend fun updateLocalMirroredOrder(
        orderRef: String,
        transform: (org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto) -> org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto,
    ) {
        val matchingMirrored = engine.getAllStorefrontOrders().filter { ord ->
            ord.orderNumber.trim().removePrefix("REF-").equals(orderRef, ignoreCase = true)
        }
        if (matchingMirrored.isNotEmpty()) {
            engine.upsertStorefrontOrders(matchingMirrored.map(transform))
        }
    }

    fun markReservationSold(reservation: BackofficeReservation) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservationId) }
            try {
                val nowStr = engine.currentIsoTimestamp()
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")

                // 1. Update local reservations & mirrored Storefront order immediately (offline-first)
                for (item in groupItems) {
                    engine.updateReservationStatus(
                        reservationId = item.reservationId,
                        status = ReservationStatus.PAID_SOLD.name,
                        completedAt = nowStr,
                        notes = (item.notes ?: "") + " [Payment Cleared - Item Sold]",
                    )
                }
                updateLocalMirroredOrder(orderRef) { ord ->
                    ord.copy(
                        status = "PAID",
                        paidAt = ord.paidAt ?: nowStr,
                        updatedAt = nowStr,
                    )
                }

                val baseMsg = if (groupItems.size > 1) {
                    "Payment cleared! All ${groupItems.size} items in order marked as SOLD."
                } else {
                    "Payment cleared! Item marked as SOLD."
                }
                onReloadData()
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = baseMsg,
                    )
                }

                // 2. Synchronize listing SOLD status, warehouse, and remote Storefront order in background
                scope.launch {
                    remoteOrderSyncMutex.withLock {
                        val remoteWarnings = mutableListOf<String>()
                        for (item in groupItems) {
                            try {
                                val listing = engine.transitionToSold(
                                    org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                                        inventoryItemId = item.inventoryItemId,
                                        soldPrice = item.agreedPrice,
                                        soldDate = nowStr,
                                        soldTo = item.buyerName,
                                        fallbackSku = item.sku,
                                        fallbackTitle = item.itemTitle,
                                        currency = item.currency,
                                        baseUrlOverride = sfUrl,
                                        tokenOverride = sfToken,
                                        onRemoteWarning = { remoteWarnings += it },
                                    ),
                                )
                                engine.logSyncEvent(
                                    LogSyncEventRequest(
                                        eventId = "evt_sold_${item.reservationId}",
                                        timestamp = nowStr,
                                        eventType = "ITEM_SOLD",
                                        inventoryItemId = item.inventoryItemId,
                                        channel = listing?.targetChannel ?: "DIRECT",
                                        summary = "Payment cleared (${item.sku}): sold to ${item.buyerName} for ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(item.agreedPrice, item.currency)}.",
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                remoteWarnings += e.message ?: "Failed to sync sold status for ${item.sku}"
                            }
                        }

                        if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                            try {
                                val ordRes = engine.updateRemoteOrder(
                                    baseUrl = sfUrl,
                                    token = sfToken,
                                    request = UpdateStorefrontOrderRequest(
                                        orderNumber = orderRef,
                                        status = "PAID",
                                    ),
                                )
                                if (ordRes.isFailure) {
                                    remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                remoteWarnings += e.message ?: "Storefront order sync failed"
                            }
                        }

                        val distinctWarnings = remoteWarnings.distinct()
                        if (distinctWarnings.isNotEmpty()) {
                            uiState.update {
                                it.copy(feedbackMessage = "$baseMsg (Storefront sync warning: ${distinctWarnings.joinToString("; ")})")
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to mark order as paid: ${e.message ?: e::class.simpleName}",
                    )
                }
            }
        }
    }

    fun markOrderDispatched(
        reservation: BackofficeReservation,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
    ) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservationId) }
            try {
                val nowStr = engine.currentIsoTimestamp()
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val cleanTracking = trackingNumber?.trim()?.takeIf { it.isNotBlank() }
                val cleanCarrier = trackingCarrier?.trim()?.takeIf { it.isNotBlank() }
                val trackingSuffix = if (cleanTracking != null) {
                    val carrier = cleanCarrier?.let { "$it: " } ?: ""
                    " [Dispatched - $carrier$cleanTracking]"
                } else {
                    " [Dispatched]"
                }

                for (item in groupItems) {
                    val baseNotes = stripDispatchedNotesMarker(item.notes).orEmpty()
                    val updatedNotes = (baseNotes + trackingSuffix).trim()
                    engine.updateReservationDispatch(
                        reservationId = item.reservationId,
                        status = ReservationStatus.PAID_SOLD.name,
                        completedAt = item.completedAt ?: nowStr,
                        dispatchedAt = nowStr,
                        trackingNumber = cleanTracking,
                        trackingCarrier = cleanCarrier,
                        notes = updatedNotes,
                    )
                }

                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
                updateLocalMirroredOrder(orderRef) { ord ->
                    ord.copy(
                        status = "DISPATCHED",
                        dispatchedAt = nowStr,
                        trackingNumber = cleanTracking,
                        updatedAt = nowStr,
                    )
                }

                val baseMsg = "Order $orderRef marked as Dispatched${if (cleanTracking != null) " ($cleanTracking)" else ""}."
                onReloadData()
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = baseMsg,
                    )
                }

                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    scope.launch {
                        remoteOrderSyncMutex.withLock {
                            var remoteWarning: String? = null
                            try {
                                val ordRes = engine.updateRemoteOrder(
                                    baseUrl = sfUrl,
                                    token = sfToken,
                                    request = UpdateStorefrontOrderRequest(
                                        orderNumber = orderRef,
                                        status = "DISPATCHED",
                                        trackingNumber = cleanTracking,
                                        trackingCarrier = cleanCarrier,
                                    ),
                                )
                                if (ordRes.isFailure) {
                                    remoteWarning = ordRes.exceptionOrNull()?.message ?: "Storefront dispatch sync failed"
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                remoteWarning = e.message ?: "Storefront dispatch sync failed"
                            }
                            if (remoteWarning != null) {
                                uiState.update {
                                    it.copy(feedbackMessage = "$baseMsg (Storefront sync warning: $remoteWarning)")
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to mark order as dispatched: ${e.message}",
                    )
                }
            }
        }
    }

    fun undoOrderDispatched(reservation: BackofficeReservation) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservationId) }
            try {
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")

                for (item in groupItems) {
                    val cleanedNotes = stripDispatchedNotesMarker(item.notes)
                    engine.updateReservationDispatch(
                        reservationId = item.reservationId,
                        status = ReservationStatus.PAID_SOLD.name,
                        completedAt = item.completedAt,
                        dispatchedAt = null,
                        trackingNumber = null,
                        trackingCarrier = null,
                        notes = cleanedNotes,
                    )
                }

                val nowStr = engine.currentIsoTimestamp()
                updateLocalMirroredOrder(orderRef) { ord ->
                    ord.copy(
                        status = "PAID",
                        dispatchedAt = null,
                        trackingNumber = null,
                        updatedAt = nowStr,
                    )
                }

                val baseMsg = "Dispatch status undone for order $orderRef. Status restored to Paid."
                onReloadData()
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = baseMsg,
                    )
                }

                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    scope.launch {
                        remoteOrderSyncMutex.withLock {
                            var remoteWarning: String? = null
                            try {
                                val ordRes = engine.updateRemoteOrder(
                                    baseUrl = sfUrl,
                                    token = sfToken,
                                    request = UpdateStorefrontOrderRequest(
                                        orderNumber = orderRef,
                                        status = "PAID",
                                        trackingNumber = null,
                                        trackingCarrier = null,
                                    ),
                                )
                                if (ordRes.isFailure) {
                                    remoteWarning = ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                remoteWarning = e.message ?: "Storefront order sync failed"
                            }
                            if (remoteWarning != null) {
                                uiState.update {
                                    it.copy(feedbackMessage = "$baseMsg (Storefront sync warning: $remoteWarning)")
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to undo dispatch: ${e.message}",
                    )
                }
            }
        }
    }

    fun refundOrCancelPaidOrder(
        reservation: BackofficeReservation,
        reason: String?,
        relistItems: Boolean,
    ) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservationId) }
            try {
                val nowStr = engine.currentIsoTimestamp()
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
                val cleanReason = reason?.trim()?.takeIf { it.isNotBlank() }
                val noteMarker = if (cleanReason != null) {
                    " [Refunded / Cancelled: $cleanReason]"
                } else {
                    " [Refunded / Cancelled]"
                }
                val remoteWarnings = mutableListOf<String>()

                for (item in groupItems) {
                    val baseNotes = stripDispatchedNotesMarker(item.notes).orEmpty()
                    val updatedNotes = (baseNotes + noteMarker).trim()
                    engine.updateReservationDispatch(
                        reservationId = item.reservationId,
                        status = ReservationStatus.CANCELLED.name,
                        completedAt = nowStr,
                        dispatchedAt = null,
                        trackingNumber = null,
                        trackingCarrier = null,
                        notes = updatedNotes,
                    )
                }

                // Update local mirrored Storefront order immediately so Reports & Customer history exclude it
                updateLocalMirroredOrder(orderRef) { ord ->
                    ord.copy(
                        status = ReservationStatus.CANCELLED.name,
                        updatedAt = nowStr,
                    )
                }

                // Serialize listing/order sync behind any in-flight Mark Paid / Dispatch transitions
                remoteOrderSyncMutex.withLock {
                    for (item in groupItems) {
                        val listing = if (relistItems) {
                            engine.transitionToActive(
                                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                                    inventoryItemId = item.inventoryItemId,
                                    timestamp = nowStr,
                                    fallbackSku = item.sku,
                                    fallbackTitle = item.itemTitle,
                                    fallbackPrice = item.agreedPrice,
                                    currency = item.currency,
                                    baseUrlOverride = sfUrl,
                                    tokenOverride = sfToken,
                                    onRemoteWarning = { remoteWarnings += it },
                                ),
                            )
                        } else {
                            engine.transitionToEnded(
                                org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                                    inventoryItemId = item.inventoryItemId,
                                    timestamp = nowStr,
                                    baseUrlOverride = sfUrl,
                                    tokenOverride = sfToken,
                                    onRemoteWarning = { remoteWarnings += it },
                                ),
                            )
                        }

                        val relistDesc = if (relistItems) "relisted as Active" else "marked Ended (not relisted)"
                        val reasonDesc = cleanReason?.let { " — $it" }.orEmpty()
                        engine.logSyncEvent(
                            LogSyncEventRequest(
                                eventId = "evt_refund_${item.reservationId}_${nowStr.hashCode().toUInt()}",
                                timestamp = nowStr,
                                eventType = "ORDER_REFUNDED",
                                inventoryItemId = item.inventoryItemId,
                                channel = listing?.targetChannel ?: "DIRECT",
                                summary = "Order $orderRef refunded/cancelled (${item.sku}); item $relistDesc$reasonDesc.",
                            ),
                        )
                    }

                    // Sync CANCELLED status back to remote Storefront if linked to an ORD- number
                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                        try {
                            val ordRes = engine.updateRemoteOrder(
                                baseUrl = sfUrl,
                                token = sfToken,
                                request = UpdateStorefrontOrderRequest(
                                    orderNumber = orderRef,
                                    status = ReservationStatus.CANCELLED.name,
                                ),
                            )
                            if (ordRes.isFailure) {
                                remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order cancellation sync failed"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            remoteWarnings += e.message ?: "Storefront order cancellation sync failed"
                        }
                    }
                }

                onReloadData()
                val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                    ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                    .orEmpty()
                val itemOutcome = if (relistItems) {
                    if (groupItems.size > 1) "${groupItems.size} items relisted as Active" else "item relisted as Active"
                } else {
                    if (groupItems.size > 1) "${groupItems.size} items marked Ended" else "item marked Ended"
                }
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Order $orderRef refunded/cancelled ($itemOutcome) and excluded from Sales Reports.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to refund/cancel order: ${e.message}",
                    )
                }
            }
        }
    }

    fun extendHold(reservation: BackofficeReservation, daysToAdd: Int = 7) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val currentExp = reservation.holdExpiresAt
            val suffix = currentExp.drop(10).ifBlank { "T12:00:00" }
            val extendedExp = PlatformTime.addDaysToLocalDateIso(currentExp.take(10), daysToAdd.toLong()) + suffix

            for (item in groupItems) {
                engine.extendReservationHold(item.reservationId, extendedExp)
            }
            onReloadData()
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            uiState.update { it.copy(feedbackMessage = "Hold for $label extended by $daysToAdd days.") }
        }
    }

    fun updateReservationPostage(reservation: BackofficeReservation, postageAmount: Double) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            groupItems.forEachIndexed { idx, item ->
                val itemPostage = if (idx == 0) postageAmount else 0.0
                engine.updateReservationPostage(item.reservationId, itemPostage)
            }
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val nowStr = engine.currentIsoTimestamp()
            updateLocalMirroredOrder(orderRef) { ord ->
                ord.copy(
                    shippingAmount = postageAmount,
                    totalAmount = ord.subtotalAmount + postageAmount + ord.taxAmount,
                    updatedAt = nowStr,
                )
            }
            val subtotal = groupItems.sumOf { it.agreedPrice }
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            onReloadData()
            uiState.update {
                it.copy(
                    feedbackMessage = "Postage updated to ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(postageAmount, reservation.currency)} for $label (Total: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(subtotal + postageAmount, reservation.currency)}).",
                )
            }
        }
    }

    fun releaseHold(reservation: BackofficeReservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val nowStr = engine.currentIsoTimestamp()
            updateLocalMirroredOrder(orderRef) { ord ->
                ord.copy(
                    status = ReservationStatus.EXPIRED_RELEASED.name,
                    updatedAt = nowStr,
                )
            }
            val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            val remoteWarnings = mutableListOf<String>()
            remoteOrderSyncMutex.withLock {
                remoteWarnings += releaseReservationsInternal(groupItems)
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val ordRes = engine.updateRemoteOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = orderRef,
                                status = ReservationStatus.CANCELLED.name,
                            ),
                        )
                        if (ordRes.isFailure) {
                            remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        remoteWarnings += e.message ?: "Storefront order sync failed"
                    }
                }
            }
            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            val msg = if (groupItems.size > 1) {
                "Order hold released. All ${groupItems.size} items restored to AVAILABLE status.$warnSuffix"
            } else {
                "Hold released. Item restored to AVAILABLE status.$warnSuffix"
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun releaseAllExpiredHolds() {
        scope.launch {
            val today = engine.currentIsoTimestamp().take(10)
            val allGroups = buildReservationGroups(engine.getMergedReservationsWithMirrorAndArchive())
            val expiredGroups = allGroups.filter { it.isHoldExpired(today) }
            if (expiredGroups.isEmpty()) {
                uiState.update { it.copy(feedbackMessage = "No expired holds found.") }
                return@launch
            }
            val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            val nowStr = engine.currentIsoTimestamp()
            val remoteWarnings = mutableListOf<String>()
            val mirroredOrders = engine.getAllStorefrontOrders()
            val mirroredUpdates = mutableListOf<org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto>()
            var totalItemsReleased = 0

            remoteOrderSyncMutex.withLock {
                for (group in expiredGroups) {
                    remoteWarnings += releaseReservationsInternal(group.items)
                    totalItemsReleased += group.items.size
                    val orderRef = resolveOrderReference(group.primaryReservation).removePrefix("REF-")
                    mirroredOrders.filter { ord ->
                        ord.orderNumber.trim().removePrefix("REF-").equals(orderRef, ignoreCase = true)
                    }.forEach { ord ->
                        mirroredUpdates += ord.copy(
                            status = ReservationStatus.EXPIRED_RELEASED.name,
                            updatedAt = nowStr,
                        )
                    }
                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                        try {
                            val ordRes = engine.updateRemoteOrder(
                                baseUrl = sfUrl,
                                token = sfToken,
                                request = UpdateStorefrontOrderRequest(
                                    orderNumber = orderRef,
                                    status = ReservationStatus.CANCELLED.name,
                                ),
                            )
                            if (ordRes.isFailure) {
                                remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            remoteWarnings += e.message ?: "Storefront order sync failed"
                        }
                    }
                }
            }

            if (mirroredUpdates.isNotEmpty()) {
                engine.upsertStorefrontOrders(mirroredUpdates)
            }

            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            uiState.update {
                it.copy(
                    feedbackMessage = "Released ${expiredGroups.size} expired hold${if (expiredGroups.size == 1) "" else "s"} ($totalItemsReleased item${if (totalItemsReleased == 1) "" else "s"} restored to Active).$warnSuffix",
                )
            }
        }
    }

    fun releaseSingleItemHold(reservation: BackofficeReservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val remaining = groupItems.filter { it.reservationId != reservation.reservationId }
            if (reservation.postageAmount > 0.0 && remaining.isNotEmpty()) {
                val nextPrimary = remaining.first()
                engine.updateReservationPostage(
                    reservationId = nextPrimary.reservationId,
                    postageAmount = nextPrimary.postageAmount + reservation.postageAmount,
                )
                engine.updateReservationPostage(
                    reservationId = reservation.reservationId,
                    postageAmount = 0.0,
                )
            }
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val nowStr = engine.currentIsoTimestamp()
            updateLocalMirroredOrder(orderRef) { ord ->
                val updatedItems = ord.items.filterNot { it.inventoryItemId == reservation.inventoryItemId }
                val newSubtotal = updatedItems.sumOf { it.price }
                ord.copy(
                    status = if (updatedItems.isEmpty()) ReservationStatus.EXPIRED_RELEASED.name else ord.status,
                    items = updatedItems,
                    subtotalAmount = newSubtotal,
                    totalAmount = if (updatedItems.isEmpty()) 0.0 else newSubtotal + ord.shippingAmount + ord.taxAmount,
                    updatedAt = nowStr,
                )
            }
            val remoteWarnings = remoteOrderSyncMutex.withLock {
                releaseReservationsInternal(listOf(reservation))
            }
            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            uiState.update {
                it.copy(feedbackMessage = "Released ${reservation.sku} from order. Item restored to AVAILABLE status.$warnSuffix")
            }
        }
    }

    private suspend fun releaseReservationsInternal(itemsToRelease: List<BackofficeReservation>): List<String> {
        val nowStr = engine.currentIsoTimestamp()
        val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
        val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
        val remoteWarnings = mutableListOf<String>()

        for (item in itemsToRelease) {
            // 1. Mark reservation expired/released
            engine.updateReservationStatus(
                reservationId = item.reservationId,
                status = ReservationStatus.EXPIRED_RELEASED.name,
                completedAt = nowStr,
                notes = (item.notes ?: "") + " [Hold Released / Item Restored]",
            )

            // 2. Synchronize ACTIVE status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            val listing = engine.transitionToActive(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                    inventoryItemId = item.inventoryItemId,
                    timestamp = nowStr,
                    fallbackSku = item.sku,
                    fallbackTitle = item.itemTitle,
                    fallbackPrice = item.agreedPrice,
                    currency = item.currency,
                    baseUrlOverride = sfUrl,
                    tokenOverride = sfToken,
                    onRemoteWarning = { remoteWarnings += it },
                ),
            )

            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_rel_${item.reservationId}",
                    timestamp = nowStr,
                    eventType = "HOLD_RELEASED",
                    inventoryItemId = item.inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Released hold (${item.sku}); restored to Active listing.",
                ),
            )
        }
        return remoteWarnings
    }
}
