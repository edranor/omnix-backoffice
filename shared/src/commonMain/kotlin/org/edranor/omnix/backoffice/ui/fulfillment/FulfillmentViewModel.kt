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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import java.io.File
import kotlin.random.Random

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

class FulfillmentViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter? = null,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val _uiState = MutableStateFlow(FulfillmentUiState())
    val uiState: StateFlow<FulfillmentUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    fun selectTab(tabIndex: Int) {
        _uiState.update { it.copy(selectedTab = tabIndex) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { current ->
            val filteredRes = applyReservationFilter(current.reservations, current.reservationFilter, query)
            current.copy(
                searchQuery = query,
                filteredInquiries = applyInquiryFilter(current.inquiries, current.inquiryFilter, query),
                filteredReservations = filteredRes,
                filteredReservationGroups = applyReservationGroupFilter(current.reservationGroups, current.reservationFilter, query),
            )
        }
    }

    fun setInquiryFilter(filter: String) {
        _uiState.update { current ->
            current.copy(
                inquiryFilter = filter,
                filteredInquiries = applyInquiryFilter(current.inquiries, filter, current.searchQuery),
            )
        }
    }

    fun setReservationFilter(filter: String) {
        _uiState.update { current ->
            current.copy(
                reservationFilter = filter,
                filteredReservations = applyReservationFilter(current.reservations, filter, current.searchQuery),
                filteredReservationGroups = applyReservationGroupFilter(current.reservationGroups, filter, current.searchQuery),
            )
        }
    }

    fun syncAndLoad() {
        loadData()
        val syncOrchestrator = orchestrator ?: return
        scope.launch {
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                if (repository.getSetting("storefront_name").isNullOrBlank()) {
                    try {
                        val config = apiClient.getStorefrontConfig(sfUrl, sfToken).getOrNull()
                        if (config != null) {
                            repository.setSetting("storefront_name", config.branding.storeName)
                            repository.setSetting("storefront_tagline", config.branding.tagline)
                        }
                    } catch (_: Exception) {}
                }
                val polled = syncOrchestrator.pollSyncUpdates(sfUrl, sfToken).getOrDefault(0)
                if (polled > 0) {
                    loadData()
                }
            }
        }
    }

    fun loadData() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val inquiries = repository.getAllInquiries()
            val localReservations = repository.getAllReservations()
            val mergedReservations = mergeRemoteAndArchiveReservations(localReservations)
            val reservationGroups = buildReservationGroups(mergedReservations)
            val shippingOptions = repository.getShippingRateOptions()

            _uiState.update { current ->
                val currentSelInquiry = current.selectedInquiry
                val selectedInquiry = if (currentSelInquiry != null) {
                    inquiries.find { it.inquiry_id == currentSelInquiry.inquiry_id } ?: inquiries.firstOrNull()
                } else {
                    inquiries.firstOrNull()
                }
                val hasActionable = reservationGroups.any { it.isActionable }
                val effectiveFilter = if (
                    !hasActionable &&
                    reservationGroups.any { it.isDispatched } &&
                    current.reservationFilter.equals("ACTIVE", ignoreCase = true)
                ) {
                    "ALL"
                } else {
                    current.reservationFilter
                }

                current.copy(
                    inquiries = inquiries,
                    filteredInquiries = applyInquiryFilter(inquiries, current.inquiryFilter, current.searchQuery, mergedReservations),
                    reservations = mergedReservations,
                    reservationFilter = effectiveFilter,
                    filteredReservations = applyReservationFilter(mergedReservations, effectiveFilter, current.searchQuery),
                    reservationGroups = reservationGroups,
                    filteredReservationGroups = applyReservationGroupFilter(reservationGroups, effectiveFilter, current.searchQuery),
                    shippingRateOptions = shippingOptions,
                    selectedInquiry = selectedInquiry,
                    isSelectedInquiryReserved = checkIsItemReserved(selectedInquiry, current.selectedInquiryItem, mergedReservations),
                    isLoading = false,
                )
            }

            _uiState.value.selectedInquiry?.let { loadItemDetailsForInquiry(it) }
        }
    }

    private suspend fun mergeRemoteAndArchiveReservations(
        localReservations: List<Storefront_reservation>,
    ): List<Storefront_reservation> {
        val sfUrl = repository.getSetting("storefront_url")
        if (sfUrl.isNullOrBlank() || sfUrl.contains("127.0.0.1") || sfUrl.contains("localhost")) {
            return localReservations
        }
        val existingRefs = localReservations.mapNotNull {
            it.payment_reference?.trim()?.removePrefix("REF-")?.uppercase()?.takeIf { r -> r.isNotBlank() }
        }.toMutableSet()

        val result = localReservations.toMutableList()
        val sfToken = repository.getSetting("storefront_token")
        if (!sfToken.isNullOrBlank()) {
            try {
                val remoteOrders = apiClient.getOrders(sfUrl, sfToken).getOrNull().orEmpty()
                for (ord in remoteOrders) {
                    val normRef = ord.orderNumber.trim().removePrefix("REF-").uppercase()
                    if (normRef.isBlank() || normRef in existingRefs) continue
                    existingRefs.add(normRef)
                    val isDispatched = ord.status.uppercase() in listOf("DISPATCHED", "COMPLETED")
                    val mappedStatus = when {
                        isDispatched || ord.status.uppercase() == "PAID" -> "PAID_SOLD"
                        ord.status.uppercase() in listOf("CANCELLED", "EXPIRED", "RELEASED") -> "EXPIRED_RELEASED"
                        else -> "PENDING_PAYMENT"
                    }
                    val baseNotes = ord.customerNote?.takeIf { it.isNotBlank() } ?: "Order ${ord.orderNumber}"
                    val notes = if (isDispatched && !baseNotes.contains("[Dispatched")) {
                        "$baseNotes [Dispatched]"
                    } else {
                        baseNotes
                    }
                    val items = ord.items
                    if (items.isNotEmpty()) {
                        items.forEachIndexed { idx, item ->
                            result.add(
                                Storefront_reservation(
                                    reservation_id = if (idx == 0) "res_${ord.id}" else "res_${ord.id}_${idx + 1}",
                                    inventory_item_id = item.inventoryItemId,
                                    storefront_listing_id = item.listingId,
                                    sku = item.sku?.takeIf { it.isNotBlank() } ?: "ITEM-${idx + 1}",
                                    item_title = item.title,
                                    buyer_name = ord.customerName.ifBlank { ord.customerEmail },
                                    buyer_email = ord.customerEmail,
                                    buyer_postal_address = null,
                                    payment_method = ord.paymentMethod.ifBlank { "INVOICE" },
                                    agreed_price = item.price,
                                    postage_amount = if (idx == 0) ord.shippingAmount else 0.0,
                                    currency = item.currency.ifBlank { ord.currency },
                                    payment_reference = ord.orderNumber,
                                    status = mappedStatus,
                                    reserved_at = ord.createdAt,
                                    hold_expires_at = ord.expiresAt ?: ord.createdAt,
                                    completed_at = ord.dispatchedAt ?: ord.paidAt ?: ord.updatedAt,
                                    notes = notes,
                                    source_inquiry_id = null,
                                ),
                            )
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }

        val archivePath = repository.getSetting("ocf_import_path")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("drupal_archive_orders_path")?.takeIf { it.isNotBlank() }
        val archiveFile = archivePath?.let { File(it) }
        if (archiveFile != null && archiveFile.exists() && archiveFile.isFile) {
            try {
                val archive = OcfArchiveParser.parse(archiveFile.readText())
                for (ord in archive.orders) {
                    if (ord.customerEmail.isBlank()) continue
                    val rawOrderId = ord.orderId?.contentOrNull?.takeIf { it.isNotBlank() }
                    val orderRef = ord.orderNumber?.takeIf { it.isNotBlank() }
                        ?: ord.orderReference?.takeIf { it.isNotBlank() }
                        ?: rawOrderId?.let { "LEGACY-$it" }
                        ?: ord.id?.takeIf { it.isNotBlank() }
                        ?: continue
                    val normRef = orderRef.trim().removePrefix("REF-").uppercase()
                    if (normRef in existingRefs) continue
                    existingRefs.add(normRef)
                    val ordKey = rawOrderId ?: ord.id ?: orderRef.replace(Regex("[^A-Za-z0-9_-]"), "_")
                    val orderDate = ord.createdAt?.takeIf { it.isNotBlank() }
                        ?: ord.orderDate?.takeIf { it.isNotBlank() }
                        ?: ""
                    val items = ord.items
                    items.forEachIndexed { idx, item ->
                        result.add(
                            Storefront_reservation(
                                reservation_id = if (idx == 0) "res_ocf_$ordKey" else "res_ocf_${ordKey}_${idx + 1}",
                                inventory_item_id = item.inventoryItemId
                                    ?: item.referenceItemId
                                    ?: "ocf_${item.drupalNid?.contentOrNull ?: idx}",
                                storefront_listing_id = item.listingId,
                                sku = item.sku?.takeIf { it.isNotBlank() } ?: "ARCHIVE-${idx + 1}",
                                item_title = item.title,
                                buyer_name = ord.customerName.ifBlank { ord.customerEmail },
                                buyer_email = ord.customerEmail.trim(),
                                buyer_postal_address = null,
                                payment_method = ord.paymentMethod.ifBlank { "ARCHIVE" },
                                agreed_price = item.resolvedPrice(),
                                postage_amount = if (idx == 0) ord.shippingAmount else 0.0,
                                currency = item.currency.ifBlank { ord.currency },
                                payment_reference = orderRef,
                                status = "PAID_SOLD",
                                reserved_at = orderDate,
                                hold_expires_at = orderDate,
                                completed_at = ord.dispatchedAt ?: ord.paidAt ?: orderDate,
                                notes = "Archived Order $orderRef [Dispatched]",
                                source_inquiry_id = null,
                            ),
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        return result
    }

    fun selectInquiry(inquiry: Storefront_inquiry) {
        val initialReserved = checkIsItemReserved(inquiry, null)
        _uiState.update {
            it.copy(
                selectedInquiry = inquiry,
                isSelectedInquiryReserved = initialReserved,
            )
        }
        loadItemDetailsForInquiry(inquiry)
    }

    private fun loadItemDetailsForInquiry(inquiry: Storefront_inquiry) {
        scope.launch {
            val itemId = inquiry.inventory_item_id
            val sku = inquiry.sku
            val itemSummary = if (!itemId.isNullOrBlank()) {
                warehouseGateway.getItemById(itemId)
            } else if (!sku.isNullOrBlank()) {
                val listing = repository.getListingBySku(sku)
                if (listing != null) warehouseGateway.getItemById(listing.inventory_item_id) else null
            } else null

            val isReserved = checkIsItemReserved(inquiry, itemSummary)
            _uiState.update {
                it.copy(
                    selectedInquiryItem = itemSummary,
                    isSelectedInquiryReserved = isReserved,
                )
            }
        }
    }

    fun checkIsItemReserved(
        inquiry: Storefront_inquiry?,
        itemSummary: WarehouseItemSummary? = _uiState.value.selectedInquiryItem,
        reservations: List<Storefront_reservation> = _uiState.value.reservations,
    ): Boolean {
        if (inquiry == null && itemSummary == null) return false

        // 1. Inquiry status
        if (inquiry != null && inquiry.status.uppercase() in listOf("CONVERTED_TO_HOLD", "RESERVED", "CONVERTED")) {
            return true
        }

        val itemId = inquiry?.inventory_item_id?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }

        // 2. Active reservations in BackOffice
        val hasActiveReservation = reservations.any { res ->
            res.status.uppercase() in listOf("PENDING_PAYMENT", "PAID_SOLD") && (
                (inquiry != null && res.source_inquiry_id == inquiry.inquiry_id) ||
                (itemId != null && res.inventory_item_id == itemId) ||
                (sku != null && res.sku.equals(sku, ignoreCase = true))
            )
        }
        if (hasActiveReservation) return true

        // 3. Warehouse status
        if (itemSummary != null) {
            if (itemSummary.status.uppercase() in listOf("RESERVED", "SOLD") ||
                itemSummary.storefrontStatus?.uppercase() in listOf("RESERVED", "SOLD")
            ) {
                return true
            }
        }

        // 4. BackOffice listing status
        val listing = if (itemId != null) {
            repository.getListing(itemId)
        } else if (sku != null) {
            repository.getListingBySku(sku)
        } else null

        if (listing != null && listing.listing_status.uppercase() in listOf("RESERVED", "SOLD")) {
            return true
        }

        return false
    }

    fun saveInquiryNotes(inquiryId: String, notes: String) {
        scope.launch {
            val inquiry = repository.getInquiry(inquiryId) ?: return@launch
            repository.updateInquiryStatus(
                inquiryId = inquiryId,
                status = inquiry.status,
                sellerReplyNotes = notes,
            )
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Enquiry notes saved.") }
        }
    }

    fun updateInquiryStatus(inquiryId: String, newStatus: String) {
        scope.launch {
            val inquiry = repository.getInquiry(inquiryId) ?: return@launch
            repository.updateInquiryStatus(
                inquiryId = inquiryId,
                status = newStatus,
                sellerReplyNotes = inquiry.seller_reply_notes,
            )
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Enquiry status updated to $newStatus.") }
        }
    }

    fun openReservationDialogForInquiry(inquiry: Storefront_inquiry) {
        if (checkIsItemReserved(inquiry)) {
            val displayRef = resolveInquiryDisplayRef(inquiry)
            _uiState.update { it.copy(feedbackMessage = "Item $displayRef is already on hold.") }
            return
        }
        scope.launch {
            val itemId = inquiry.inventory_item_id
            val sku = inquiry.sku
            val itemSummary = if (!itemId.isNullOrBlank()) {
                warehouseGateway.getItemById(itemId)
            } else if (!sku.isNullOrBlank()) {
                val listing = repository.getListingBySku(sku)
                if (listing != null) warehouseGateway.getItemById(listing.inventory_item_id) else null
            } else null

            if (checkIsItemReserved(inquiry, itemSummary)) {
                val holdRef = sku?.takeIf { it.isNotBlank() }
                    ?: itemSummary?.toDerivedDescription()?.takeIf { it.isNotBlank() }
                    ?: itemSummary?.title?.takeIf { it.isNotBlank() }
                    ?: resolveInquiryDisplayRef(inquiry)
                _uiState.update {
                    it.copy(
                        isSelectedInquiryReserved = true,
                        feedbackMessage = "Item $holdRef is already on hold.",
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    showHoldDialog = true,
                    holdDialogInquiry = inquiry,
                    holdDialogItemSummary = itemSummary,
                )
            }
        }
    }

    fun closeReservationDialog() {
        _uiState.update {
            it.copy(
                showHoldDialog = false,
                holdDialogInquiry = null,
                holdDialogItemSummary = null,
            )
        }
    }

    fun createReservation(
        inventoryItemId: String,
        itemTitle: String,
        sku: String,
        agreedPrice: Double,
        postageAmount: Double,
        paymentMethod: String,
        holdDurationDays: Int,
        buyerName: String,
        buyerEmail: String?,
        buyerPostalAddress: String?,
        notes: String?,
        sourceInquiryId: String?,
    ) {
        scope.launch {
            val resId = "res_${Random.nextInt(100000, 999999)}"
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val expireStr = java.time.LocalDateTime.now()
                .plusDays(holdDurationDays.toLong())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))

            val listing = repository.getListing(inventoryItemId)
            val effectiveSourceInquiryId = if (!sourceInquiryId.isNullOrBlank() && repository.getInquiry(sourceInquiryId) != null) {
                sourceInquiryId
            } else null

            repository.saveReservation(
                reservationId = resId,
                inventoryItemId = inventoryItemId,
                storefrontListingId = listing?.storefront_listing_id,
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
                status = "PENDING_PAYMENT",
                reservedAt = nowStr,
                holdExpiresAt = expireStr,
                notes = notes,
                sourceInquiryId = effectiveSourceInquiryId,
            )

            // Mark item reserved in warehouse & backoffice listing
            warehouseGateway.markItemReserved(inventoryItemId)
            repository.updateListingStatus(inventoryItemId, "RESERVED", lastSyncedAt = nowStr)

            // Update remote Storefront listing to RESERVED
            val remoteId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() } ?: inventoryItemId
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                try {
                    val existingPayload = listing?.payload_json?.let { raw ->
                        try {
                            json.decodeFromString(ListingPayload.serializer(), raw)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val payload = (existingPayload ?: ListingPayload(
                        inventoryItemId = inventoryItemId,
                        targetChannel = listing?.target_channel ?: "DIRECT",
                        pricing = ListingPricing(askingPrice = agreedPrice, currency = listing?.currency ?: "GBP"),
                        item = ListingItemDetails(title = itemTitle, sku = sku),
                        sku = sku,
                        storefrontListingId = remoteId,
                        status = "RESERVED",
                    )).copy(status = "RESERVED")
                    apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
                } catch (_: Exception) {
                    // Ignore network failure; local hold is saved
                }
            }

            // If converted from inquiry, mark inquiry CONVERTED_TO_HOLD
            if (effectiveSourceInquiryId != null) {
                val currentInq = repository.getInquiry(effectiveSourceInquiryId)
                repository.updateInquiryStatus(
                    inquiryId = effectiveSourceInquiryId,
                    status = "CONVERTED_TO_HOLD",
                    sellerReplyNotes = currentInq?.seller_reply_notes ?: "Converted to reservation",
                )
            }

            val resolvedSku = sku.ifBlank {
                listing?.sku?.takeIf { it.isNotBlank() }
                    ?: listing?.toDerivedDescription(json)
                    ?: "SKU-PENDING"
            }
            repository.logSyncEvent(
                eventId = "evt_hold_$resId",
                timestamp = nowStr,
                eventType = "ITEM_RESERVED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Placed $resolvedSku on hold for $buyerName (£%.2f).".format(agreedPrice),
            )

            closeReservationDialog()
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Hold confirmed for $buyerName ($resolvedSku).") }
        }
    }

    private fun resolveOrderReference(res: Storefront_reservation): String {
        val ref = res.payment_reference?.trim()
        if (!ref.isNullOrBlank()) return ref
        val id = res.reservation_id
        val match = Regex("^(res_[^_]+(?:_[^_]+)*)_\\d+$").matchEntire(id)
        return match?.groupValues?.get(1) ?: id
    }

    private fun reservationItemSequenceIndex(reservationId: String): Int {
        val match = Regex("^.+_(\\d+)$").matchEntire(reservationId)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }

    private fun getRelatedOrderReservations(reservation: Storefront_reservation): List<Storefront_reservation> {
        val targetRef = resolveOrderReference(reservation)
        val targetStatus = reservation.status.uppercase()
        val matching = repository.getAllReservations().filter {
            resolveOrderReference(it).equals(targetRef, ignoreCase = true) &&
                it.status.uppercase() == targetStatus
        }
        return if (matching.isNotEmpty()) {
            matching.sortedWith(
                compareBy<Storefront_reservation> { reservationItemSequenceIndex(it.reservation_id) }
                    .thenBy { it.reservation_id },
            )
        } else {
            listOf(reservation)
        }
    }

    fun markReservationSold(reservation: Storefront_reservation) {
        scope.launch {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val groupItems = getRelatedOrderReservations(reservation)
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")

            for (item in groupItems) {
                // 1. Mark sold in warehouse gateway
                warehouseGateway.markItemSold(
                    inventoryItemId = item.inventory_item_id,
                    soldPrice = item.agreed_price,
                    soldDate = nowStr,
                    soldTo = item.buyer_name,
                )

                // 2. Mark sold in repository reservation
                repository.updateReservationStatus(
                    reservationId = item.reservation_id,
                    status = "PAID_SOLD",
                    completedAt = nowStr,
                    notes = (item.notes ?: "") + " [Payment Cleared - Item Sold]",
                )

                // 3. Mark listing sold
                repository.updateListingStatus(item.inventory_item_id, "SOLD", lastSyncedAt = nowStr)

                // 4. Update remote Storefront listing to SOLD
                val listing = repository.getListing(item.inventory_item_id)
                val remoteId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() } ?: item.inventory_item_id
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                    try {
                        val existingPayload = listing?.payload_json?.let { raw ->
                            try {
                                json.decodeFromString(ListingPayload.serializer(), raw)
                            } catch (_: Exception) {
                                null
                            }
                        }
                        val payload = (existingPayload ?: ListingPayload(
                            inventoryItemId = item.inventory_item_id,
                            targetChannel = listing?.target_channel ?: "DIRECT",
                            pricing = ListingPricing(askingPrice = item.agreed_price, currency = item.currency),
                            item = ListingItemDetails(title = item.item_title, sku = item.sku),
                            sku = item.sku,
                            storefrontListingId = remoteId,
                            status = "SOLD",
                        )).copy(status = "SOLD")
                        apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
                    } catch (_: Exception) {
                    }
                }

                repository.logSyncEvent(
                    eventId = "evt_sold_${item.reservation_id}",
                    timestamp = nowStr,
                    eventType = "ITEM_SOLD",
                    inventoryItemId = item.inventory_item_id,
                    channel = listing?.target_channel ?: "DIRECT",
                    summary = "Payment cleared (${item.sku}): sold to ${item.buyer_name} for £%.2f.".format(item.agreed_price),
                )
            }

            // 5. Sync PAID status back to Storefront order if linked to an ORD- number
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                try {
                    apiClient.updateOrder(
                        baseUrl = sfUrl,
                        token = sfToken,
                        request = UpdateStorefrontOrderRequest(
                            orderNumber = orderRef,
                            status = "PAID",
                        ),
                    )
                } catch (_: Exception) {
                }
            }

            loadData()
            val msg = if (groupItems.size > 1) {
                "Payment cleared! All ${groupItems.size} items in order marked as SOLD."
            } else {
                "Payment cleared! Item marked as SOLD."
            }
            _uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun markOrderDispatched(
        reservation: Storefront_reservation,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
    ) {
        scope.launch {
            _uiState.update { it.copy(dispatchingReservationId = reservation.reservation_id) }
            try {
                val nowStr = BackofficeRepository.currentIsoTimestamp()
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = repository.getSetting("storefront_url")
                val sfToken = repository.getSetting("storefront_token")
                val trackingSuffix = if (!trackingNumber.isNullOrBlank()) {
                    val carrier = trackingCarrier?.takeIf { it.isNotBlank() }?.let { "$it: " } ?: ""
                    " [Dispatched - $carrier$trackingNumber]"
                } else {
                    " [Dispatched]"
                }

                for (item in groupItems) {
                    val updatedNotes = ((item.notes ?: "") + trackingSuffix).trim()
                    repository.updateReservationStatus(
                        reservationId = item.reservation_id,
                        status = "PAID_SOLD",
                        completedAt = item.completed_at ?: nowStr,
                        notes = updatedNotes,
                    )
                }

                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        apiClient.updateOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = orderRef,
                                status = "DISPATCHED",
                                trackingNumber = trackingNumber?.trim()?.takeIf { it.isNotBlank() },
                                trackingCarrier = trackingCarrier?.trim()?.takeIf { it.isNotBlank() },
                            ),
                        )
                    } catch (_: Exception) {
                    }
                }

                loadData()
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Order $orderRef marked as Dispatched${if (!trackingNumber.isNullOrBlank()) " ($trackingNumber)" else ""}.",
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to mark order as dispatched: ${e.message}",
                    )
                }
            }
        }
    }

    fun undoOrderDispatched(reservation: Storefront_reservation) {
        scope.launch {
            _uiState.update { it.copy(dispatchingReservationId = reservation.reservation_id) }
            try {
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = repository.getSetting("storefront_url")
                val sfToken = repository.getSetting("storefront_token")
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")

                for (item in groupItems) {
                    val cleanedNotes = (item.notes ?: "")
                        .replace(Regex("""\s*\[Dispatched[^]]*\]"""), "")
                        .trim()
                    repository.updateReservationStatus(
                        reservationId = item.reservation_id,
                        status = "PAID_SOLD",
                        completedAt = item.completed_at,
                        notes = cleanedNotes.ifBlank { null },
                    )
                }

                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        apiClient.updateOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = orderRef,
                                status = "PAID",
                                trackingNumber = null,
                                trackingCarrier = null,
                            ),
                        )
                    } catch (_: Exception) {
                    }
                }

                loadData()
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Dispatch status undone for order $orderRef. Status restored to Paid.",
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to undo dispatch: ${e.message}",
                    )
                }
            }
        }
    }

    fun extendHold(reservation: Storefront_reservation, daysToAdd: Int = 7) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val currentExp = reservation.hold_expires_at
            val extendedExp = try {
                val baseDate = java.time.LocalDate.parse(currentExp.take(10))
                val suffix = currentExp.drop(10).ifBlank { "T12:00:00" }
                baseDate.plusDays(daysToAdd.toLong()).toString() + suffix
            } catch (_: Exception) {
                java.time.LocalDate.now().plusDays(daysToAdd.toLong()).toString() + "T12:00:00"
            }

            for (item in groupItems) {
                repository.extendReservationHold(item.reservation_id, extendedExp)
            }
            loadData()
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            _uiState.update { it.copy(feedbackMessage = "Hold for $label extended by $daysToAdd days.") }
        }
    }

    fun updateReservationPostage(reservation: Storefront_reservation, postageAmount: Double) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            groupItems.forEachIndexed { idx, item ->
                val itemPostage = if (idx == 0) postageAmount else 0.0
                repository.updateReservationPostage(item.reservation_id, itemPostage)
            }
            val subtotal = groupItems.sumOf { it.agreed_price }
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            loadData()
            _uiState.update {
                it.copy(
                    feedbackMessage = "Postage updated to £%.2f for $label (Total: £%.2f).".format(
                        postageAmount,
                        subtotal + postageAmount,
                    ),
                )
            }
        }
    }

    fun releaseHold(reservation: Storefront_reservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            releaseReservationsInternal(groupItems)
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                try {
                    apiClient.updateOrder(
                        baseUrl = sfUrl,
                        token = sfToken,
                        request = UpdateStorefrontOrderRequest(
                            orderNumber = orderRef,
                            status = "CANCELLED",
                        ),
                    )
                } catch (_: Exception) {
                }
            }
            loadData()
            val msg = if (groupItems.size > 1) {
                "Order hold released. All ${groupItems.size} items restored to AVAILABLE status."
            } else {
                "Hold released. Item restored to AVAILABLE status."
            }
            _uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun releaseSingleItemHold(reservation: Storefront_reservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val remaining = groupItems.filter { it.reservation_id != reservation.reservation_id }
            if (reservation.postage_amount > 0.0 && remaining.isNotEmpty()) {
                val nextPrimary = remaining.first()
                repository.updateReservationPostage(
                    reservationId = nextPrimary.reservation_id,
                    postageAmount = nextPrimary.postage_amount + reservation.postage_amount,
                )
                repository.updateReservationPostage(
                    reservationId = reservation.reservation_id,
                    postageAmount = 0.0,
                )
            }
            releaseReservationsInternal(listOf(reservation))
            loadData()
            _uiState.update {
                it.copy(feedbackMessage = "Released ${reservation.sku} from order. Item restored to AVAILABLE status.")
            }
        }
    }

    private suspend fun releaseReservationsInternal(itemsToRelease: List<Storefront_reservation>) {
        val nowStr = BackofficeRepository.currentIsoTimestamp()
        val sfUrl = repository.getSetting("storefront_url")
        val sfToken = repository.getSetting("storefront_token")

        for (item in itemsToRelease) {
            // 1. Mark reservation expired/released
            repository.updateReservationStatus(
                reservationId = item.reservation_id,
                status = "EXPIRED_RELEASED",
                completedAt = nowStr,
                notes = (item.notes ?: "") + " [Hold Released / Item Restored]",
            )

            // 2. Re-activate listing and warehouse item
            repository.updateListingStatus(item.inventory_item_id, "ACTIVE", lastSyncedAt = nowStr)
            warehouseGateway.markItemActive(item.inventory_item_id)

            // 3. Update remote Storefront listing back to ACTIVE
            val listing = repository.getListing(item.inventory_item_id)
            val remoteId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() } ?: item.inventory_item_id
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                try {
                    val existingPayload = listing?.payload_json?.let { raw ->
                        try {
                            json.decodeFromString(ListingPayload.serializer(), raw)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val payload = (existingPayload ?: ListingPayload(
                        inventoryItemId = item.inventory_item_id,
                        targetChannel = listing?.target_channel ?: "DIRECT",
                        pricing = ListingPricing(askingPrice = item.agreed_price, currency = item.currency),
                        item = ListingItemDetails(title = item.item_title, sku = item.sku),
                        sku = item.sku,
                        storefrontListingId = remoteId,
                        status = "ACTIVE",
                    )).copy(status = "ACTIVE")
                    apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
                } catch (_: Exception) {
                }
            }

            repository.logSyncEvent(
                eventId = "evt_rel_${item.reservation_id}",
                timestamp = nowStr,
                eventType = "HOLD_RELEASED",
                inventoryItemId = item.inventory_item_id,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Released hold (${item.sku}); restored to Active listing.",
            )
        }
    }

    fun printOrderSlip(reservation: Storefront_reservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try { warehouseGateway.getItemById(r.inventory_item_id) } catch (_: Exception) { null }
                } else null
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.item_title,
                    price = r.agreed_price,
                    storageLocation = whItem?.storageLocation,
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postage_amount }
            val orderRef = reservation.payment_reference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
                ?: resolveOrderReference(reservation)
            val isPaid = reservation.status.uppercase() in listOf("PAID_SOLD", "PAID", "DISPATCHED")
            val deliveryMethod = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""").find(reservation.notes ?: "")?.groupValues?.get(1)?.trim()

            val orderData = buildOrderSlipData(
                reservation = reservation,
                relatedReservations = relatedReservations,
                lineItems = lineItems,
                totalPostage = totalPostage,
                orderRef = orderRef,
                isPaid = isPaid,
                deliveryMethod = deliveryMethod,
            )

            if (documentPrinter != null) {
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
                val ok = documentPrinter.printDocumentPdf(orderData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Order slip sent to printer '$docPrinterSetting'."
                    } else {
                        "Order slip PDF generated & opened successfully."
                    }
                    _uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    _uiState.update { it.copy(feedbackMessage = "Could not print or open order slip PDF.") }
                }
            } else {
                _uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun issueInvoice(
        reservation: Storefront_reservation,
        sendEmailToBuyer: Boolean = true,
        openPdf: Boolean = true,
    ) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try { warehouseGateway.getItemById(r.inventory_item_id) } catch (_: Exception) { null }
                } else null
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.item_title,
                    price = r.agreed_price,
                    storageLocation = whItem?.storageLocation,
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postage_amount }
            val orderRef = reservation.payment_reference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
                ?: resolveOrderReference(reservation)
            val isPaid = reservation.status.uppercase() in listOf("PAID_SOLD", "PAID", "DISPATCHED")
            val deliveryMethod = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""").find(reservation.notes ?: "")?.groupValues?.get(1)?.trim()

            val baseOrderData = buildOrderSlipData(
                reservation = reservation,
                relatedReservations = relatedReservations,
                lineItems = lineItems,
                totalPostage = totalPostage,
                orderRef = orderRef,
                isPaid = isPaid,
                deliveryMethod = deliveryMethod,
            )

            val invoicePrefix = repository.getSetting("invoice_prefix") ?: "INV-"
            val dueDays = repository.getSetting("invoice_due_days")?.toIntOrNull() ?: 7
            val vatNumber = repository.getSetting("invoice_vat_number")?.takeIf { it.isNotBlank() }
            val bankName = repository.getSetting("invoice_bank_name") ?: ""
            val accountName = repository.getSetting("invoice_bank_account_name") ?: ""
            val sortCode = repository.getSetting("invoice_bank_sort_code") ?: ""
            val accountNumber = repository.getSetting("invoice_bank_account_number") ?: ""
            val iban = repository.getSetting("invoice_bank_iban") ?: ""
            val footerNote = repository.getSetting("invoice_footer_note")

            val bankDetails = buildString {
                if (bankName.isNotBlank()) append("Bank: $bankName\n")
                if (accountName.isNotBlank()) append("Account Name: $accountName\n")
                if (sortCode.isNotBlank()) append("Sort Code: $sortCode\n")
                if (accountNumber.isNotBlank()) append("Account No: $accountNumber\n")
                if (iban.isNotBlank()) append("IBAN: $iban\n")
            }.trim().ifBlank { null }

            val invNumber = if (orderRef.startsWith(invoicePrefix)) orderRef else "$invoicePrefix$orderRef"
            val now = java.time.LocalDate.now()
            val invDate = now.toString()
            val invDueDate = now.plusDays(dueDays.toLong()).toString()

            val invoiceOrderData = baseOrderData.copy(
                isInvoice = true,
                invoiceNumber = invNumber,
                invoiceDate = invDate,
                invoiceDueDate = invDueDate,
                vatRegistrationNumber = vatNumber,
                bankDetails = bankDetails,
                invoiceFooterNote = footerNote,
            )

            var printedOk = true
            if (openPdf) {
                if (documentPrinter != null) {
                    val invoicePrinterSetting = repository.getSetting("printer_invoice").takeIf { !it.isNullOrBlank() && it != "SYSTEM_DEFAULT" }
                        ?: repository.getSetting("printer_document")
                    val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
                    printedOk = documentPrinter.printInvoicePdf(invoiceOrderData, invoicePrinterSetting, isDirect)
                } else {
                    printedOk = false
                }
            }

            var emailNotified = false
            if (sendEmailToBuyer) {
                val cleanOrderRef = orderRef.removePrefix("REF-")
                val sfUrl = repository.getSetting("storefront_url")
                val sfToken = repository.getSetting("storefront_token")
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && cleanOrderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val resp = apiClient.updateOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = cleanOrderRef,
                                invoiceSent = true,
                            ),
                        )
                        emailNotified = resp.isSuccess
                    } catch (_: Exception) {
                        // Keep going even if storefront sync fails
                    }
                }
            }

            // Append invoice audit entry to reservation notes
            val noteEntry = "[Invoice $invNumber issued: $invDate]"
            for (res in relatedReservations) {
                val curNotes = res.notes ?: ""
                if (!curNotes.contains("[Invoice $invNumber")) {
                    val newNotes = if (curNotes.isBlank()) noteEntry else "$curNotes $noteEntry"
                    repository.updateReservationStatus(
                        reservationId = res.reservation_id,
                        status = res.status,
                        completedAt = res.completed_at,
                        notes = newNotes,
                    )
                }
            }

            loadData()

            val emailSuffix = if (emailNotified) " & emailed to buyer" else ""
            val statusMsg = if (printedOk) {
                "Commercial invoice $invNumber generated$emailSuffix."
            } else {
                "Commercial invoice $invNumber recorded$emailSuffix (PDF preview failed)."
            }
            _uiState.update { it.copy(feedbackMessage = statusMsg) }
        }
    }

    fun printPickingList(reservation: Storefront_reservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try { warehouseGateway.getItemById(r.inventory_item_id) } catch (_: Exception) { null }
                } else null
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.item_title,
                    price = r.agreed_price,
                    storageLocation = whItem?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified",
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }.sortedBy { it.storageLocation ?: "ZZZ" }

            val totalPostage = relatedReservations.sumOf { it.postage_amount }
            val orderRef = reservation.payment_reference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
                ?: resolveOrderReference(reservation)
            val isPaid = reservation.status.uppercase() in listOf("PAID_SOLD", "PAID", "DISPATCHED")
            val deliveryMethod = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""").find(reservation.notes ?: "")?.groupValues?.get(1)?.trim()

            val orderData = buildOrderSlipData(
                reservation = reservation,
                relatedReservations = relatedReservations,
                lineItems = lineItems,
                totalPostage = totalPostage,
                orderRef = orderRef,
                isPaid = isPaid,
                deliveryMethod = deliveryMethod,
            )

            if (documentPrinter != null) {
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
                val ok = documentPrinter.printPickingListPdf(orderData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Picking list for '$orderRef' sent to printer '$docPrinterSetting'."
                    } else {
                        "Picking list PDF generated & opened for order '$orderRef'."
                    }
                    _uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    _uiState.update { it.copy(feedbackMessage = "Could not print or open picking list PDF.") }
                }
            } else {
                _uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun printBatchPickingList() {
        scope.launch {
            val groups = _uiState.value.filteredReservationGroups
            if (groups.isEmpty()) {
                _uiState.update { it.copy(feedbackMessage = "No orders match the current filter to generate a batch picking list.") }
                return@launch
            }

            val ordersData = groups.map { grp ->
                val res = grp.primaryReservation
                val lineItems = grp.items.map { r ->
                    val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                        try { warehouseGateway.getItemById(r.inventory_item_id) } catch (_: Exception) { null }
                    } else null
                    OrderSlipLineItem(
                        sku = r.sku,
                        title = r.item_title,
                        price = r.agreed_price,
                        storageLocation = whItem?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified",
                        conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                        orderRef = grp.orderRef,
                        buyerName = grp.buyerName,
                    )
                }.sortedBy { it.storageLocation ?: "ZZZ" }

                val isPaid = res.status.uppercase() in listOf("PAID_SOLD", "PAID", "DISPATCHED")
                val deliveryMethod = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""").find(res.notes ?: "")?.groupValues?.get(1)?.trim()

                buildOrderSlipData(
                    reservation = res,
                    relatedReservations = grp.items,
                    lineItems = lineItems,
                    totalPostage = grp.items.sumOf { it.postage_amount },
                    orderRef = grp.orderRef,
                    isPaid = isPaid,
                    deliveryMethod = deliveryMethod,
                )
            }

            val totalItems = ordersData.sumOf { it.effectiveLineItems.size }
            if (documentPrinter != null) {
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
                val ok = documentPrinter.printBatchPickingListPdf(ordersData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Batch picking list for ${ordersData.size} orders ($totalItems items) sent to printer '$docPrinterSetting'."
                    } else {
                        "Batch picking list PDF generated & opened for ${ordersData.size} orders ($totalItems items)."
                    }
                    _uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    _uiState.update { it.copy(feedbackMessage = "Could not print or open batch picking list PDF.") }
                }
            } else {
                _uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun printShippingLabel(reservation: Storefront_reservation) {
        scope.launch {
            if (reservation.buyer_postal_address.isNullOrBlank()) {
                _uiState.update { it.copy(feedbackMessage = "No delivery address on record for this order.") }
                return@launch
            }
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.item_title,
                    price = r.agreed_price,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postage_amount }
            val orderRef = reservation.payment_reference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
                ?: resolveOrderReference(reservation)
            val isPaid = reservation.status.uppercase() in listOf("PAID_SOLD", "PAID", "DISPATCHED")
            val deliveryMethod = Regex("""Shipping:\s*([^(\n.]+?)(?:\s*\([£$€]|\.)""").find(reservation.notes ?: "")?.groupValues?.get(1)?.trim()

            val orderData = buildOrderSlipData(
                reservation = reservation,
                relatedReservations = relatedReservations,
                lineItems = lineItems,
                totalPostage = totalPostage,
                orderRef = orderRef,
                isPaid = isPaid,
                deliveryMethod = deliveryMethod,
            )

            if (documentPrinter != null) {
                val labelPrinterSetting = repository.getSetting("printer_label")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
                val ok = documentPrinter.printShippingLabel(orderData, labelPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !labelPrinterSetting.isNullOrBlank() && labelPrinterSetting != "PDF_VIEWER") {
                        "Shipping label sent to printer '$labelPrinterSetting'."
                    } else {
                        "Shipping label PDF generated & opened successfully."
                    }
                    _uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    _uiState.update { it.copy(feedbackMessage = "Could not print or open shipping label PDF.") }
                }
            } else {
                _uiState.update { it.copy(feedbackMessage = "Label printer not configured on this platform.") }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun applyReservationGroupFilter(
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

    private fun applyInquiryFilter(
        items: List<Storefront_inquiry>,
        filter: String,
        searchQuery: String,
        reservations: List<Storefront_reservation> = _uiState.value.reservations,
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

    private fun applyReservationFilter(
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

    private fun buildOrderSlipData(
        reservation: Storefront_reservation,
        relatedReservations: List<Storefront_reservation>,
        lineItems: List<OrderSlipLineItem>,
        totalPostage: Double,
        orderRef: String,
        isPaid: Boolean,
        deliveryMethod: String?,
    ): OrderSlipData {
        val returnEnabled = repository.getSetting("shipping_label_return_enabled")?.toBooleanStrictOrNull() ?: true
        val returnName = repository.getSetting("shipping_label_return_name")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("storefront_name") ?: "Sample Coin Shop"
        val returnAddress = repository.getSetting("shipping_label_return_address")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("seller_postal_address") ?: "Sample Coin Shop\nUnited Kingdom"
        val labelFooterNote = repository.getSetting("shipping_label_footer_note") ?: "FRAGILE — PLEASE DO NOT BEND"
        val printOrderRef = repository.getSetting("shipping_label_print_order_ref")?.toBooleanStrictOrNull() ?: true

        val slipHeader = repository.getSetting("packing_slip_header")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("storefront_name") ?: "Sample Coin Shop"
        val slipTagline = repository.getSetting("packing_slip_tagline")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("storefront_tagline") ?: "Affordable Coins and More"
        val slipInstructions = repository.getSetting("packing_slip_instructions")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("seller_payment_instructions")
            ?: "Cheques and postal orders payable to S. Seller. Please quote order reference."
        val slipFooterNote = repository.getSetting("packing_slip_footer_note")
            ?: "Thank you for collecting with us! 14-day no-quibble return privilege on original holders."
        val remittanceHoldsOnly = repository.getSetting("packing_slip_remittance_holds_only")?.toBooleanStrictOrNull() ?: true
        val showTaxOnSlip = repository.getSetting("packing_slip_show_tax")?.toBooleanStrictOrNull() ?: false

        return OrderSlipData(
            storeName = slipHeader,
            storeTagline = slipTagline,
            sellerPostalAddress = returnAddress,
            sellerPaymentInstructions = slipInstructions,
            packingSlipFooterNote = slipFooterNote,
            returnAddressEnabled = returnEnabled,
            shippingLabelFooterNote = labelFooterNote,
            shippingLabelPrintOrderRef = printOrderRef,
            packingSlipRemittanceForHoldsOnly = remittanceHoldsOnly,
            showTaxOnSlip = showTaxOnSlip,
            reservationId = reservation.reservation_id,
            date = reservation.reserved_at.take(10),
            sku = reservation.sku,
            specimenTitle = reservation.item_title,
            agreedPrice = lineItems.sumOf { it.price },
            postageAmount = totalPostage,
            currency = reservation.currency,
            buyerName = reservation.buyer_name,
            buyerEmail = reservation.buyer_email,
            buyerPostalAddress = reservation.buyer_postal_address,
            paymentMethod = reservation.payment_method,
            paymentReference = reservation.payment_reference,
            holdExpiresAt = reservation.hold_expires_at.take(10),
            lineItems = lineItems,
            orderRef = orderRef,
            isPaid = isPaid,
            deliveryMethod = deliveryMethod,
        )
    }

    fun buildEnquiryMailtoUrl(
        recipientEmail: String,
        senderName: String,
        sku: String?,
        itemTitle: String?,
    ): String {
        val storeName = repository.getSetting("storefront_name") ?: "Sample Coin Shop"
        val rawSubjectTpl = repository.getSetting("template_email_enquiry_subject") ?: "Re: [{sku}] {itemTitle}"
        val rawBodyTpl = repository.getSetting("template_email_enquiry_body")
            ?: "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}"

        val resolvedSku = sku ?: "General"
        val resolvedTitle = itemTitle ?: "Storefront Enquiry"
        val resolvedSubject = rawSubjectTpl
            .replace("{sku}", resolvedSku)
            .replace("{itemTitle}", resolvedTitle)
            .replace("{customerName}", senderName)
            .replace("{storeName}", storeName)
        val resolvedBody = rawBodyTpl
            .replace("{sku}", resolvedSku)
            .replace("{itemTitle}", resolvedTitle)
            .replace("{customerName}", senderName)
            .replace("{storeName}", storeName)

        val encSub = try {
            java.net.URLEncoder.encode(resolvedSubject, "UTF-8").replace("+", "%20")
        } catch (_: Exception) {
            "Enquiry"
        }
        val encBody = try {
            java.net.URLEncoder.encode(resolvedBody, "UTF-8").replace("+", "%20")
        } catch (_: Exception) {
            ""
        }
        return "mailto:$recipientEmail?subject=$encSub&body=$encBody"
    }

    private fun resolveInquiryDisplayRef(inquiry: Storefront_inquiry): String {
        inquiry.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val itemId = inquiry.inventory_item_id?.takeIf { it.isNotBlank() } ?: return "item"
        val listing = repository.getListing(itemId)
        return listing?.sku?.takeIf { it.isNotBlank() }
            ?: listing?.toDerivedDescription(json)
            ?: "item"
    }
}
