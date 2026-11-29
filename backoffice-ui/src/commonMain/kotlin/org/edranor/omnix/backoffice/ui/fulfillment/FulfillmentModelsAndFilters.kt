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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

private val DISPATCHED_NOTES_MARKER_REGEX = Regex("""\s*\[Dispatched[^]]*\]""", RegexOption.IGNORE_CASE)
private val SHIPPING_NOTES_EXTRACTOR_REGEX = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""", RegexOption.IGNORE_CASE)

val BackofficeReservation.reservationStatus: ReservationStatus?
    get() = ReservationStatus.fromRaw(status)

val BackofficeReservation.isReservationDispatched: Boolean
    get() = !dispatchedAt.isNullOrBlank() || notes?.contains("[Dispatched", ignoreCase = true) == true

val BackofficeReservation.resolvedDeliveryMethod: String?
    get() = deliveryMethod?.takeIf { it.isNotBlank() }
        ?: SHIPPING_NOTES_EXTRACTOR_REGEX.find(notes ?: "")?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

internal fun stripDispatchedNotesMarker(rawNotes: String?): String? =
    rawNotes?.replace(DISPATCHED_NOTES_MARKER_REGEX, "")?.trim()?.ifBlank { null }

val BackofficeInquiry.inquiryStatus: InquiryStatus?
    get() = InquiryStatus.fromRaw(status)

data class ReservationOrderGroup(
    val groupKey: String,
    val orderRef: String,
    val primaryReservation: BackofficeReservation,
    val items: List<BackofficeReservation>,
) {
    val isBasketOrder: Boolean get() = items.size > 1
    val itemCount: Int get() = items.size
    val itemsSubtotal: Double get() = items.sumOf { it.agreedPrice }
    val postageAmount: Double get() = items.sumOf { it.postageAmount }
    val totalAmount: Double get() = itemsSubtotal + postageAmount
    val currency: String get() = primaryReservation.currency
    val buyerName: String get() = primaryReservation.buyerName
    val buyerEmail: String? get() = primaryReservation.buyerEmail
    val buyerPostalAddress: String? get() = primaryReservation.buyerPostalAddress
    val paymentMethod: String get() = primaryReservation.paymentMethod
    val status: String get() = primaryReservation.status
    val typedStatus: ReservationStatus? get() = primaryReservation.reservationStatus
    val reservedAt: String get() = primaryReservation.reservedAt
    val holdExpiresAt: String get() = primaryReservation.holdExpiresAt
    val notes: String? get() = primaryReservation.notes
    val dispatchedAt: String? get() = items.firstNotNullOfOrNull { it.dispatchedAt?.takeIf(String::isNotBlank) }
    val trackingNumber: String? get() = items.firstNotNullOfOrNull { it.trackingNumber?.takeIf(String::isNotBlank) }
    val trackingCarrier: String? get() = items.firstNotNullOfOrNull { it.trackingCarrier?.takeIf(String::isNotBlank) }
    val deliveryMethod: String? get() = items.firstNotNullOfOrNull { it.resolvedDeliveryMethod }
    val isDispatched: Boolean get() = items.any { it.isReservationDispatched }
    val isActionable: Boolean
        get() = typedStatus == ReservationStatus.PENDING_PAYMENT ||
            (typedStatus == ReservationStatus.PAID_SOLD && !isDispatched)

    fun isHoldExpired(todayIsoDate: String = org.edranor.omnix.backoffice.platform.PlatformTime.currentIsoTimestamp().take(10)): Boolean {
        if (typedStatus != ReservationStatus.PENDING_PAYMENT) return false
        val expDate = holdExpiresAt.trim().take(10)
        return expDate.length == 10 && todayIsoDate.length == 10 && expDate < todayIsoDate
    }
}

fun isInquiryOnHoldOrReserved(
    inquiry: BackofficeInquiry,
    reservations: List<BackofficeReservation>,
): Boolean {
    return inquiry.inquiryStatus?.isConvertedOrReserved == true ||
        reservations.any { res ->
            res.reservationStatus?.isActiveOrPaid == true && (
                res.sourceInquiryId == inquiry.inquiryId ||
                    (!inquiry.inventoryItemId.isNullOrBlank() && res.inventoryItemId == inquiry.inventoryItemId) ||
                    (!inquiry.sku.isNullOrBlank() && res.sku.equals(inquiry.sku, ignoreCase = true))
                )
        }
}

fun isInquiryActionableUnread(
    inquiry: BackofficeInquiry,
    reservations: List<BackofficeReservation>,
): Boolean {
    return inquiry.inquiryStatus == InquiryStatus.UNREAD && !isInquiryOnHoldOrReserved(inquiry, reservations)
}

fun buildReservationGroups(reservations: List<BackofficeReservation>): List<ReservationOrderGroup> {
    if (reservations.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<BackofficeReservation>>()
    for (res in reservations) {
        val ref = res.paymentReference?.trim()
        val orderRef = if (!ref.isNullOrBlank()) {
            ref
        } else {
            val id = res.reservationId
            Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)?.groupValues?.get(1) ?: id
        }
        val key = "${orderRef.uppercase()}|${res.status.uppercase()}"
        grouped.getOrPut(key) { mutableListOf() }.add(res)
    }
    return grouped.map { (key, list) ->
        val sortedItems = list.sortedWith(
            compareBy<BackofficeReservation> {
                Regex("^.+_(\\d+)$").matchEntire(it.reservationId)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            }.thenBy { it.reservationId },
        )
        val primary = sortedItems.first()
        val rawRef = primary.paymentReference?.trim()
        val fallbackRef = if (!rawRef.isNullOrBlank()) {
            rawRef
        } else {
            val id = primary.reservationId
            Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)?.groupValues?.get(1) ?: id
        }
        val displayRef = primary.paymentReference?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
            ?: fallbackRef
        ReservationOrderGroup(
            groupKey = key,
            orderRef = displayRef,
            primaryReservation = primary,
            items = sortedItems,
        )
    }
}

internal fun resolveOrderReference(res: BackofficeReservation): String {
    val ref = res.paymentReference?.trim()
    if (!ref.isNullOrBlank()) return ref
    val id = res.reservationId
    val match = Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)
    return match?.groupValues?.get(1) ?: id
}

internal fun reservationItemSequenceIndex(reservationId: String): Int {
    val match = Regex("^.+_(\\d+)$").matchEntire(reservationId)
    return match?.groupValues?.get(1)?.toIntOrNull() ?: 1
}

enum class ReservationFilterKey {
    ACTIVE,
    NEEDS_DISPATCH,
    DISPATCHED,
    ALL,
}

enum class InquiryFilterKey {
    ALL,
    UNREAD,
    REPLIED,
    RESERVED,
    CLOSED,
}

internal fun applyReservationGroupFilter(
    groups: List<ReservationOrderGroup>,
    filter: String,
    searchQuery: String,
): List<ReservationOrderGroup> {
    return groups.filter { grp ->
        val matchesFilter = when (filter.uppercase()) {
            ReservationFilterKey.ALL.name -> true
            ReservationFilterKey.ACTIVE.name -> grp.isActionable
            ReservationFilterKey.NEEDS_DISPATCH.name -> grp.typedStatus == ReservationStatus.PAID_SOLD && !grp.isDispatched
            ReservationFilterKey.DISPATCHED.name -> grp.typedStatus == ReservationStatus.PAID_SOLD && grp.isDispatched
            else -> grp.status.equals(filter, ignoreCase = true)
        }
        val matchesSearch = if (searchQuery.isBlank()) true else {
            grp.buyerName.contains(searchQuery, ignoreCase = true) ||
                (grp.buyerEmail?.contains(searchQuery, ignoreCase = true) == true) ||
                grp.orderRef.contains(searchQuery, ignoreCase = true) ||
                (grp.primaryReservation.paymentReference?.contains(searchQuery, ignoreCase = true) == true) ||
                grp.items.any { item ->
                    item.itemTitle.contains(searchQuery, ignoreCase = true) ||
                        item.sku.contains(searchQuery, ignoreCase = true) ||
                        item.reservationId.contains(searchQuery, ignoreCase = true)
                }
        }
        matchesFilter && matchesSearch
    }
}

internal fun applyInquiryFilter(
    items: List<BackofficeInquiry>,
    filter: String,
    searchQuery: String,
    reservations: List<BackofficeReservation>,
): List<BackofficeInquiry> {
    return items.filter { inq ->
        val matchesFilter = when (filter.uppercase()) {
            InquiryFilterKey.ALL.name -> true
            InquiryFilterKey.UNREAD.name -> isInquiryActionableUnread(inq, reservations)
            InquiryFilterKey.RESERVED.name, InquiryStatus.CONVERTED.name -> isInquiryOnHoldOrReserved(inq, reservations)
            else -> inq.status.equals(filter, ignoreCase = true)
        }
        val matchesSearch = if (searchQuery.isBlank()) true else {
            inq.senderName.contains(searchQuery, ignoreCase = true) ||
                (inq.itemTitle?.contains(searchQuery, ignoreCase = true) == true) ||
                (inq.sku?.contains(searchQuery, ignoreCase = true) == true) ||
                inq.message.contains(searchQuery, ignoreCase = true)
        }
        matchesFilter && matchesSearch
    }
}

internal fun applyReservationFilter(
    items: List<BackofficeReservation>,
    filter: String,
    searchQuery: String,
): List<BackofficeReservation> {
    return items.filter { res ->
        val isDispatched = res.isReservationDispatched
        val typed = res.reservationStatus
        val matchesFilter = when (filter.uppercase()) {
            ReservationFilterKey.ALL.name -> true
            ReservationFilterKey.ACTIVE.name -> typed == ReservationStatus.PENDING_PAYMENT || (typed == ReservationStatus.PAID_SOLD && !isDispatched)
            ReservationFilterKey.NEEDS_DISPATCH.name -> typed == ReservationStatus.PAID_SOLD && !isDispatched
            ReservationFilterKey.DISPATCHED.name -> typed == ReservationStatus.PAID_SOLD && isDispatched
            else -> res.status.equals(filter, ignoreCase = true)
        }
        val matchesSearch = if (searchQuery.isBlank()) true else {
            res.buyerName.contains(searchQuery, ignoreCase = true) ||
                (res.buyerEmail?.contains(searchQuery, ignoreCase = true) == true) ||
                res.itemTitle.contains(searchQuery, ignoreCase = true) ||
                res.sku.contains(searchQuery, ignoreCase = true) ||
                res.reservationId.contains(searchQuery, ignoreCase = true)
        }
        matchesFilter && matchesSearch
    }
}

data class ManualOrderItemCandidate(
    val inventoryItemId: String,
    val sku: String,
    val title: String,
    val askingPrice: Double,
    val currency: String = "GBP",
)

data class ManualOrderLineRequest(
    val inventoryItemId: String,
    val sku: String,
    val itemTitle: String,
    val agreedPrice: Double,
    val currency: String = "GBP",
)

data class CreateManualOrderRequest(
    val items: List<ManualOrderLineRequest>,
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val paymentMethod: String = "OTHER",
    val postageAmount: Double = 0.0,
    val markPaidImmediately: Boolean = true,
    val markDispatchedImmediately: Boolean = false,
    val holdDurationDays: Int = 14,
    val notes: String? = null,
)

data class FulfillmentUiState(
    val selectedTab: Int = 0, // 0 = Inquiries Inbox, 1 = Orders & Holds
    val inquiries: List<BackofficeInquiry> = emptyList(),
    val filteredInquiries: List<BackofficeInquiry> = emptyList(),
    val selectedInquiry: BackofficeInquiry? = null,
    val selectedInquiryItem: WarehouseItemSummary? = null,
    val isSelectedInquiryReserved: Boolean = false,
    val inquiryFilter: String = InquiryFilterKey.ALL.name,
    val reservations: List<BackofficeReservation> = emptyList(),
    val filteredReservations: List<BackofficeReservation> = emptyList(),
    val reservationGroups: List<ReservationOrderGroup> = emptyList(),
    val filteredReservationGroups: List<ReservationOrderGroup> = emptyList(),
    val reservationFilter: String = ReservationFilterKey.ACTIVE.name,
    val shippingRateOptions: List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions(),
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val dispatchingReservationId: String? = null,
    val feedbackMessage: String? = null,
    val showHoldDialog: Boolean = false,
    val holdDialogInquiry: BackofficeInquiry? = null,
    val holdDialogItemSummary: WarehouseItemSummary? = null,
    val showManualOrderDialog: Boolean = false,
    val addItemsOrderGroup: ReservationOrderGroup? = null,
    val manualOrderCandidates: List<ManualOrderItemCandidate> = emptyList(),
) {
    val unreadInquiriesCount: Int
        get() = inquiries.count { isInquiryActionableUnread(it, reservations) }

    val pendingHoldsCount: Int
        get() = reservationGroups.count { it.typedStatus == ReservationStatus.PENDING_PAYMENT }

    val expiredHoldsCount: Int
        get() {
            val today = org.edranor.omnix.backoffice.platform.PlatformTime.currentIsoTimestamp().take(10)
            return reservationGroups.count { it.isHoldExpired(today) }
        }

    val needsDispatchCount: Int
        get() = reservationGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && !it.isDispatched }

    val actionableOrdersCount: Int
        get() = pendingHoldsCount + needsDispatchCount

    val totalActionableCount: Int
        get() = unreadInquiriesCount + actionableOrdersCount
}
