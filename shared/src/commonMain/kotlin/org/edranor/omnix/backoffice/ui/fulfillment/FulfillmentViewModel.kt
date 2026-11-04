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
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import kotlin.random.Random

data class FulfillmentUiState(
    val selectedTab: Int = 0, // 0 = Inquiries Inbox, 1 = Specimen Holds
    val inquiries: List<Storefront_inquiry> = emptyList(),
    val filteredInquiries: List<Storefront_inquiry> = emptyList(),
    val selectedInquiry: Storefront_inquiry? = null,
    val selectedInquiryItem: WarehouseItemSummary? = null,
    val inquiryFilter: String = "ALL",
    val reservations: List<Storefront_reservation> = emptyList(),
    val filteredReservations: List<Storefront_reservation> = emptyList(),
    val reservationFilter: String = "ALL",
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val feedbackMessage: String? = null,
    val showHoldDialog: Boolean = false,
    val holdDialogInquiry: Storefront_inquiry? = null,
    val holdDialogItemSummary: WarehouseItemSummary? = null,
)

class FulfillmentViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val json = Json { ignoreUnknownKeys = true }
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
            current.copy(
                searchQuery = query,
                filteredInquiries = applyInquiryFilter(current.inquiries, current.inquiryFilter, query),
                filteredReservations = applyReservationFilter(current.reservations, current.reservationFilter, query),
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
            )
        }
    }

    fun loadData() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val inquiries = repository.getAllInquiries()
            val reservations = repository.getAllReservations()

            _uiState.update { current ->
                val currentSelInquiry = current.selectedInquiry
                val selectedInquiry = if (currentSelInquiry != null) {
                    inquiries.find { it.inquiry_id == currentSelInquiry.inquiry_id } ?: inquiries.firstOrNull()
                } else {
                    inquiries.firstOrNull()
                }

                current.copy(
                    inquiries = inquiries,
                    filteredInquiries = applyInquiryFilter(inquiries, current.inquiryFilter, current.searchQuery),
                    reservations = reservations,
                    filteredReservations = applyReservationFilter(reservations, current.reservationFilter, current.searchQuery),
                    selectedInquiry = selectedInquiry,
                    isLoading = false,
                )
            }

            _uiState.value.selectedInquiry?.let { loadItemDetailsForInquiry(it) }
        }
    }

    fun selectInquiry(inquiry: Storefront_inquiry) {
        _uiState.update { it.copy(selectedInquiry = inquiry) }
        loadItemDetailsForInquiry(inquiry)
    }

    private fun loadItemDetailsForInquiry(inquiry: Storefront_inquiry) {
        val itemId = inquiry.inventory_item_id
        if (itemId.isNullOrBlank()) {
            _uiState.update { it.copy(selectedInquiryItem = null) }
            return
        }
        scope.launch {
            val itemSummary = warehouseGateway.getItemById(itemId)
            _uiState.update { it.copy(selectedInquiryItem = itemSummary) }
        }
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
        scope.launch {
            val itemSummary = if (!inquiry.inventory_item_id.isNullOrBlank()) {
                warehouseGateway.getItemById(inquiry.inventory_item_id)
            } else null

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
            val nowStr = "2026-11-04T12:00:00Z" // Current working timestamp standard
            val expireStr = "2026-11-${(4 + holdDurationDays).toString().padStart(2, '0')}T12:00:00Z"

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
                    sellerReplyNotes = currentInq?.seller_reply_notes ?: "Converted to reservation $resId",
                )
            }

            closeReservationDialog()
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Reservation $resId confirmed. Specimen placed on hold.") }
        }
    }

    fun markReservationSold(reservation: Storefront_reservation) {
        scope.launch {
            val nowStr = "2026-11-04T12:00:00Z"

            // 1. Mark sold in warehouse gateway
            warehouseGateway.markItemSold(
                inventoryItemId = reservation.inventory_item_id,
                soldPrice = reservation.agreed_price,
                soldDate = nowStr,
                soldTo = reservation.buyer_name,
            )

            // 2. Mark sold in repository reservation
            repository.updateReservationStatus(
                reservationId = reservation.reservation_id,
                status = "PAID_SOLD",
                completedAt = nowStr,
                notes = (reservation.notes ?: "") + " [Payment Cleared - Specimen Sold]",
            )

            // 3. Mark listing sold
            repository.updateListingStatus(reservation.inventory_item_id, "SOLD", lastSyncedAt = nowStr)

            // 4. Update remote Storefront listing to SOLD
            val listing = repository.getListing(reservation.inventory_item_id)
            val remoteId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() } ?: reservation.inventory_item_id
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
                        inventoryItemId = reservation.inventory_item_id,
                        targetChannel = listing?.target_channel ?: "DIRECT",
                        pricing = ListingPricing(askingPrice = reservation.agreed_price, currency = reservation.currency),
                        item = ListingItemDetails(title = reservation.item_title, sku = reservation.sku),
                        sku = reservation.sku,
                        storefrontListingId = remoteId,
                        status = "SOLD",
                    )).copy(status = "SOLD")
                    apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
                } catch (_: Exception) {
                }
            }

            loadData()
            _uiState.update { it.copy(feedbackMessage = "Payment cleared! Specimen marked as SOLD.") }
        }
    }

    fun extendHold(reservation: Storefront_reservation, daysToAdd: Int = 7) {
        scope.launch {
            val currentExp = reservation.hold_expires_at
            val extendedExp = try {
                val dayPart = currentExp.substring(8, 10).toInt()
                currentExp.substring(0, 8) + (dayPart + daysToAdd).toString().padStart(2, '0') + currentExp.substring(10)
            } catch (_: Exception) {
                "2026-11-25T12:00:00Z"
            }

            repository.extendReservationHold(reservation.reservation_id, extendedExp)
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Hold for ${reservation.sku} extended by $daysToAdd days.") }
        }
    }

    fun releaseHold(reservation: Storefront_reservation) {
        scope.launch {
            val nowStr = "2026-11-04T12:00:00Z"

            // 1. Mark reservation expired/released
            repository.updateReservationStatus(
                reservationId = reservation.reservation_id,
                status = "EXPIRED_RELEASED",
                completedAt = nowStr,
                notes = (reservation.notes ?: "") + " [Hold Released / Item Restored]",
            )

            // 2. Re-activate listing and warehouse item
            repository.updateListingStatus(reservation.inventory_item_id, "ACTIVE", lastSyncedAt = nowStr)
            warehouseGateway.markItemActive(reservation.inventory_item_id)

            // 3. Update remote Storefront listing back to ACTIVE
            val listing = repository.getListing(reservation.inventory_item_id)
            val remoteId = listing?.storefront_listing_id?.takeIf { it.isNotBlank() } ?: reservation.inventory_item_id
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
                        inventoryItemId = reservation.inventory_item_id,
                        targetChannel = listing?.target_channel ?: "DIRECT",
                        pricing = ListingPricing(askingPrice = reservation.agreed_price, currency = reservation.currency),
                        item = ListingItemDetails(title = reservation.item_title, sku = reservation.sku),
                        sku = reservation.sku,
                        storefrontListingId = remoteId,
                        status = "ACTIVE",
                    )).copy(status = "ACTIVE")
                    apiClient.updateListing(sfUrl, sfToken, remoteId, payload)
                } catch (_: Exception) {
                }
            }

            loadData()
            _uiState.update { it.copy(feedbackMessage = "Hold released. Specimen restored to AVAILABLE status.") }
        }
    }

    fun printOrderSlip(reservation: Storefront_reservation) {
        scope.launch {
            val orderData = OrderSlipData(
                storeName = repository.getSetting("storefront_name") ?: "Omnix Collectibles",
                storeTagline = repository.getSetting("storefront_tagline") ?: "Curated Rare Collectibles & Ephemera",
                sellerPostalAddress = repository.getSetting("seller_postal_address") ?: "PO Box 42\nLondon, UK",
                sellerPaymentInstructions = repository.getSetting("seller_payment_instructions")
                    ?: "Please make cheques payable to 'Omnix Ltd' quoting reservation ref.",
                reservationId = reservation.reservation_id,
                date = reservation.reserved_at.take(10),
                sku = reservation.sku,
                specimenTitle = reservation.item_title,
                agreedPrice = reservation.agreed_price,
                postageAmount = reservation.postage_amount,
                currency = reservation.currency,
                buyerName = reservation.buyer_name,
                buyerEmail = reservation.buyer_email,
                buyerPostalAddress = reservation.buyer_postal_address,
                paymentMethod = reservation.payment_method,
                paymentReference = reservation.payment_reference,
                holdExpiresAt = reservation.hold_expires_at.take(10),
            )

            if (documentPrinter != null) {
                val ok = documentPrinter.generateOrderSlipPdf(orderData)
                if (ok) {
                    _uiState.update { it.copy(feedbackMessage = "Order slip PDF generated & opened successfully.") }
                } else {
                    _uiState.update { it.copy(feedbackMessage = "Could not launch PDF viewer.") }
                }
            } else {
                _uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun applyInquiryFilter(
        items: List<Storefront_inquiry>,
        filter: String,
        searchQuery: String,
    ): List<Storefront_inquiry> {
        return items.filter { inq ->
            val matchesFilter = when (filter.uppercase()) {
                "ALL" -> true
                "RESERVED", "CONVERTED" -> inq.status.uppercase() in listOf("CONVERTED", "CONVERTED_TO_HOLD", "RESERVED")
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
            val matchesFilter = when (filter.uppercase()) {
                "ALL" -> true
                else -> res.status.uppercase() == filter.uppercase()
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                res.buyer_name.contains(searchQuery, ignoreCase = true) ||
                    res.item_title.contains(searchQuery, ignoreCase = true) ||
                    res.sku.contains(searchQuery, ignoreCase = true) ||
                    res.reservation_id.contains(searchQuery, ignoreCase = true)
            }
            matchesFilter && matchesSearch
        }
    }
}
