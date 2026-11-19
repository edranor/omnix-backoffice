package org.edranor.omnix.backoffice.ui.fulfillment

import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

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
    val reservedAt: String get() = primaryReservation.reserved_at
    val holdExpiresAt: String get() = primaryReservation.hold_expires_at
    val notes: String? get() = primaryReservation.notes
    val isDispatched: Boolean get() = notes?.contains("[Dispatched") == true
    val isActionable: Boolean
        get() = status.equals("PENDING_PAYMENT", ignoreCase = true) ||
            (status.equals("PAID_SOLD", ignoreCase = true) && !isDispatched)
}

fun isInquiryOnHoldOrReserved(
    inquiry: Storefront_inquiry,
    reservations: List<Storefront_reservation>,
): Boolean {
    return inquiry.status.uppercase() in listOf("CONVERTED", "CONVERTED_TO_HOLD", "RESERVED") ||
        reservations.any { res ->
            res.status.uppercase() in listOf("PENDING_PAYMENT", "PAID_SOLD") && (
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
    return inquiry.status.equals("UNREAD", ignoreCase = true) && !isInquiryOnHoldOrReserved(inquiry, reservations)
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

internal fun applyReservationGroupFilter(
    groups: List<ReservationOrderGroup>,
    filter: String,
    searchQuery: String,
): List<ReservationOrderGroup> {
    return groups.filter { grp ->
        val matchesFilter = when (filter.uppercase()) {
            "ALL" -> true
            "ACTIVE" -> grp.isActionable
            "NEEDS_DISPATCH" -> grp.status.uppercase() == "PAID_SOLD" && !grp.isDispatched
            "DISPATCHED" -> grp.status.uppercase() == "PAID_SOLD" && grp.isDispatched
            else -> grp.status.uppercase() == filter.uppercase()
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
            "ALL" -> true
            "UNREAD" -> isInquiryActionableUnread(inq, reservations)
            "RESERVED", "CONVERTED" -> isInquiryOnHoldOrReserved(inq, reservations)
            else -> inq.status.uppercase() == filter.uppercase()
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
        val isDispatched = res.notes?.contains("[Dispatched") == true
        val matchesFilter = when (filter.uppercase()) {
            "ALL" -> true
            "ACTIVE" -> res.status.uppercase() == "PENDING_PAYMENT" || (res.status.uppercase() == "PAID_SOLD" && !isDispatched)
            "NEEDS_DISPATCH" -> res.status.uppercase() == "PAID_SOLD" && !isDispatched
            "DISPATCHED" -> res.status.uppercase() == "PAID_SOLD" && isDispatched
            else -> res.status.uppercase() == filter.uppercase()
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
    val inquiryFilter: String = "ALL",
    val reservations: List<Storefront_reservation> = emptyList(),
    val filteredReservations: List<Storefront_reservation> = emptyList(),
    val reservationGroups: List<ReservationOrderGroup> = emptyList(),
    val filteredReservationGroups: List<ReservationOrderGroup> = emptyList(),
    val reservationFilter: String = "ACTIVE",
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
        get() = reservationGroups.count { it.status.equals("PENDING_PAYMENT", ignoreCase = true) }

    val needsDispatchCount: Int
        get() = reservationGroups.count { it.status.equals("PAID_SOLD", ignoreCase = true) && !it.isDispatched }

    val actionableOrdersCount: Int
        get() = pendingHoldsCount + needsDispatchCount

    val totalActionableCount: Int
        get() = unreadInquiriesCount + actionableOrdersCount
}
