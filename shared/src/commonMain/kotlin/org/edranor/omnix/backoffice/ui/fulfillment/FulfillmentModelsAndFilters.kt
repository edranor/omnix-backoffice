package org.edranor.omnix.backoffice.ui.fulfillment

import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

private val DISPATCHED_NOTES_MARKER_REGEX = Regex("""\s*\[Dispatched[^]]*\]""", RegexOption.IGNORE_CASE)
private val SHIPPING_NOTES_EXTRACTOR_REGEX = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""", RegexOption.IGNORE_CASE)

val Storefront_reservation.reservationStatus: ReservationStatus?
    get() = ReservationStatus.fromRaw(status)

val Storefront_reservation.isReservationDispatched: Boolean
    get() = !dispatched_at.isNullOrBlank() || notes?.contains("[Dispatched", ignoreCase = true) == true

val Storefront_reservation.resolvedDeliveryMethod: String?
    get() = delivery_method?.takeIf { it.isNotBlank() }
        ?: SHIPPING_NOTES_EXTRACTOR_REGEX.find(notes ?: "")?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

internal fun stripDispatchedNotesMarker(rawNotes: String?): String? =
    rawNotes?.replace(DISPATCHED_NOTES_MARKER_REGEX, "")?.trim()?.ifBlank { null }

val Storefront_inquiry.inquiryStatus: InquiryStatus?
    get() = InquiryStatus.fromRaw(status)

data class ReservationOrderGroup(
    val groupKey: String,
    val orderRef: String,
    val primaryReservation: Storefront_reservation,
    val items: List<Storefront_reservation>,
) {
    val isBasketOrder: Boolean get() = items.size > 1
    val itemCount: Int get() = items.size
    val itemsSubtotal: Double get() = items.sumOf { it.agreed_price }
    val postageAmount: Double get() = items.sumOf { it.postage_amount }
    val totalAmount: Double get() = itemsSubtotal + postageAmount
    val currency: String get() = primaryReservation.currency
    val buyerName: String get() = primaryReservation.buyer_name
    val buyerEmail: String? get() = primaryReservation.buyer_email
    val buyerPostalAddress: String? get() = primaryReservation.buyer_postal_address
    val paymentMethod: String get() = primaryReservation.payment_method
    val status: String get() = primaryReservation.status
    val typedStatus: ReservationStatus? get() = primaryReservation.reservationStatus
    val reservedAt: String get() = primaryReservation.reserved_at
    val holdExpiresAt: String get() = primaryReservation.hold_expires_at
    val notes: String? get() = primaryReservation.notes
    val dispatchedAt: String? get() = items.firstNotNullOfOrNull { it.dispatched_at?.takeIf(String::isNotBlank) }
    val trackingNumber: String? get() = items.firstNotNullOfOrNull { it.tracking_number?.takeIf(String::isNotBlank) }
    val trackingCarrier: String? get() = items.firstNotNullOfOrNull { it.tracking_carrier?.takeIf(String::isNotBlank) }
    val deliveryMethod: String? get() = items.firstNotNullOfOrNull { it.resolvedDeliveryMethod }
    val isDispatched: Boolean get() = items.any { it.isReservationDispatched }
    val isActionable: Boolean
        get() = typedStatus == ReservationStatus.PENDING_PAYMENT ||
            (typedStatus == ReservationStatus.PAID_SOLD && !isDispatched)
}

fun isInquiryOnHoldOrReserved(
    inquiry: Storefront_inquiry,
    reservations: List<Storefront_reservation>,
): Boolean {
    return inquiry.inquiryStatus?.isConvertedOrReserved == true ||
        reservations.any { res ->
            res.reservationStatus?.isActiveOrPaid == true && (
                res.source_inquiry_id == inquiry.inquiry_id ||
                    (!inquiry.inventory_item_id.isNullOrBlank() && res.inventory_item_id == inquiry.inventory_item_id) ||
                    (!inquiry.sku.isNullOrBlank() && res.sku.equals(inquiry.sku, ignoreCase = true))
                )
        }
}

fun isInquiryActionableUnread(
    inquiry: Storefront_inquiry,
    reservations: List<Storefront_reservation>,
): Boolean {
    return inquiry.inquiryStatus == InquiryStatus.UNREAD && !isInquiryOnHoldOrReserved(inquiry, reservations)
}

fun buildReservationGroups(reservations: List<Storefront_reservation>): List<ReservationOrderGroup> {
    if (reservations.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<Storefront_reservation>>()
    for (res in reservations) {
        val ref = res.payment_reference?.trim()
        val orderRef = if (!ref.isNullOrBlank()) {
            ref
        } else {
            val id = res.reservation_id
            Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)?.groupValues?.get(1) ?: id
        }
        val key = "${orderRef.uppercase()}|${res.status.uppercase()}"
        grouped.getOrPut(key) { mutableListOf() }.add(res)
    }
    return grouped.map { (key, list) ->
        val sortedItems = list.sortedWith(
            compareBy<Storefront_reservation> {
                Regex("^.+_(\\d+)$").matchEntire(it.reservation_id)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            }.thenBy { it.reservation_id },
        )
        val primary = sortedItems.first()
        val rawRef = primary.payment_reference?.trim()
        val fallbackRef = if (!rawRef.isNullOrBlank()) {
            rawRef
        } else {
            val id = primary.reservation_id
            Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)?.groupValues?.get(1) ?: id
        }
        val displayRef = primary.payment_reference?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
            ?: fallbackRef
        ReservationOrderGroup(
            groupKey = key,
            orderRef = displayRef,
            primaryReservation = primary,
            items = sortedItems,
        )
    }
}

internal fun resolveOrderReference(res: Storefront_reservation): String {
    val ref = res.payment_reference?.trim()
    if (!ref.isNullOrBlank()) return ref
    val id = res.reservation_id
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
                (grp.primaryReservation.payment_reference?.contains(searchQuery, ignoreCase = true) == true) ||
                grp.items.any { item ->
                    item.item_title.contains(searchQuery, ignoreCase = true) ||
                        item.sku.contains(searchQuery, ignoreCase = true) ||
                        item.reservation_id.contains(searchQuery, ignoreCase = true)
                }
        }
        matchesFilter && matchesSearch
    }
}

internal fun applyInquiryFilter(
    items: List<Storefront_inquiry>,
    filter: String,
    searchQuery: String,
    reservations: List<Storefront_reservation>,
): List<Storefront_inquiry> {
    return items.filter { inq ->
        val matchesFilter = when (filter.uppercase()) {
            InquiryFilterKey.ALL.name -> true
            InquiryFilterKey.UNREAD.name -> isInquiryActionableUnread(inq, reservations)
            InquiryFilterKey.RESERVED.name, InquiryStatus.CONVERTED.name -> isInquiryOnHoldOrReserved(inq, reservations)
            else -> inq.status.equals(filter, ignoreCase = true)
        }
        val matchesSearch = if (searchQuery.isBlank()) true else {
            inq.sender_name.contains(searchQuery, ignoreCase = true) ||
                (inq.item_title?.contains(searchQuery, ignoreCase = true) == true) ||
                (inq.sku?.contains(searchQuery, ignoreCase = true) == true) ||
                inq.message.contains(searchQuery, ignoreCase = true)
        }
        matchesFilter && matchesSearch
    }
}

internal fun applyReservationFilter(
    items: List<Storefront_reservation>,
    filter: String,
    searchQuery: String,
): List<Storefront_reservation> {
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
            res.buyer_name.contains(searchQuery, ignoreCase = true) ||
                (res.buyer_email?.contains(searchQuery, ignoreCase = true) == true) ||
                res.item_title.contains(searchQuery, ignoreCase = true) ||
                res.sku.contains(searchQuery, ignoreCase = true) ||
                res.reservation_id.contains(searchQuery, ignoreCase = true)
        }
        matchesFilter && matchesSearch
    }
}

data class FulfillmentUiState(
    val selectedTab: Int = 0, // 0 = Inquiries Inbox, 1 = Orders & Holds
    val inquiries: List<Storefront_inquiry> = emptyList(),
    val filteredInquiries: List<Storefront_inquiry> = emptyList(),
    val selectedInquiry: Storefront_inquiry? = null,
    val selectedInquiryItem: WarehouseItemSummary? = null,
    val isSelectedInquiryReserved: Boolean = false,
    val inquiryFilter: String = InquiryFilterKey.ALL.name,
    val reservations: List<Storefront_reservation> = emptyList(),
    val filteredReservations: List<Storefront_reservation> = emptyList(),
    val reservationGroups: List<ReservationOrderGroup> = emptyList(),
    val filteredReservationGroups: List<ReservationOrderGroup> = emptyList(),
    val reservationFilter: String = ReservationFilterKey.ACTIVE.name,
    val shippingRateOptions: List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions(),
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val dispatchingReservationId: String? = null,
    val feedbackMessage: String? = null,
    val showHoldDialog: Boolean = false,
    val holdDialogInquiry: Storefront_inquiry? = null,
    val holdDialogItemSummary: WarehouseItemSummary? = null,
) {
    val unreadInquiriesCount: Int
        get() = inquiries.count { isInquiryActionableUnread(it, reservations) }

    val pendingHoldsCount: Int
        get() = reservationGroups.count { it.typedStatus == ReservationStatus.PENDING_PAYMENT }

    val needsDispatchCount: Int
        get() = reservationGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && !it.isDispatched }

    val actionableOrdersCount: Int
        get() = pendingHoldsCount + needsDispatchCount

    val totalActionableCount: Int
        get() = unreadInquiriesCount + actionableOrdersCount
}
