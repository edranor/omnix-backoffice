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

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import kotlin.random.Random

class FulfillmentViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter? = null,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {
    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val json = BackofficeJson.Default
    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )
    internal val orderAggregator = UnifiedOrderAggregator(repository)
    private val _uiState = MutableStateFlow(FulfillmentUiState())
    val uiState: StateFlow<FulfillmentUiState> = _uiState.asStateFlow()

    internal val reservationCoordinator = FulfillmentReservationCoordinator(
        repository = repository,
        apiClient = apiClient,
        lifecycleCoordinator = lifecycleCoordinator,
        json = json,
        uiState = _uiState,
        scope = scope,
        onCloseReservationDialog = ::closeReservationDialog,
        onReloadData = ::loadData,
    )

    internal val documentCoordinator = FulfillmentDocumentCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        documentPrinter = documentPrinter,
        json = json,
        scope = scope,
        uiState = _uiState,
        getRelatedOrderReservations = ::getRelatedOrderReservations,
        loadData = ::loadData,
    )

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
                filteredInquiries = applyInquiryFilter(current.inquiries, current.inquiryFilter, query, current.reservations),
                filteredReservations = filteredRes,
                filteredReservationGroups = applyReservationGroupFilter(current.reservationGroups, current.reservationFilter, query),
            )
        }
    }

    fun setInquiryFilter(filter: String) {
        _uiState.update { current ->
            current.copy(
                inquiryFilter = filter,
                filteredInquiries = applyInquiryFilter(current.inquiries, filter, current.searchQuery, current.reservations),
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
        scope.launch {
            val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                if (repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME).isNullOrBlank()) {
                    org.edranor.omnix.backoffice.util.runCatchingNonFatal("FulfillmentViewModel", "Failed to preload storefront config during refresh", Unit) {
                        val config = apiClient.getStorefrontConfig(sfUrl, sfToken)
                            .getOrWarn("FulfillmentViewModel", "Failed to preload storefront config")
                        if (config != null) {
                            repository.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, config.branding.storeName)
                            repository.setSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE, config.branding.tagline)
                        }
                    }
                }
                val polled = orchestrator?.eventProcessor?.pollSyncUpdates(sfUrl, sfToken)?.getOrDefault(0) ?: 0
                val isLoopback = sfUrl.contains("127.0.0.1") || sfUrl.contains("localhost")
                var remoteOrdersUpdated = false
                if (!isLoopback) {
                    val ordersRes = if (orchestrator != null) {
                        orchestrator.masterMirrorService.refreshOrders(sfUrl, sfToken)
                    } else {
                        apiClient.getOrders(sfUrl, sfToken).also { r ->
                            if (r.isSuccess) {
                                repository.upsertStorefrontOrders(r.getOrThrow())
                            }
                        }
                    }
                    remoteOrdersUpdated = ordersRes.isSuccess
                }
                if (polled > 0 || remoteOrdersUpdated) {
                    loadData()
                }
            }
        }
    }

    fun loadData() {
        scope.launch {
            if (_uiState.value.reservations.isEmpty() && _uiState.value.inquiries.isEmpty()) {
                _uiState.update { it.copy(isLoading = true) }
            }
            val inquiries = repository.getAllInquiries()
            val localReservations = repository.getAllReservations()
            val mergedReservations = mergeRemoteAndArchiveReservations(
                localReservations = localReservations,
                mirroredOrders = repository.getAllStorefrontOrders(),
            )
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
                    current.reservationFilter.equals(ReservationFilterKey.ACTIVE.name, ignoreCase = true)
                ) {
                    ReservationFilterKey.ALL.name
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

    private fun mergeRemoteAndArchiveReservations(
        localReservations: List<Storefront_reservation>,
        mirroredOrders: List<StorefrontOrderDto>,
    ): List<Storefront_reservation> = orderAggregator.mergeReservationsWithMirrorAndArchive(
        localReservations = localReservations,
        mirroredOrders = mirroredOrders,
    )

    fun selectInquiry(inquiry: Storefront_inquiry) {
        val initialReserved = checkIsItemReservedInMemory(inquiry, null, _uiState.value.reservations)
        _uiState.update {
            it.copy(
                selectedInquiry = inquiry,
                isSelectedInquiryReserved = initialReserved,
            )
        }
        loadItemDetailsForInquiry(inquiry)
    }

    private fun checkIsItemReservedInMemory(
        inquiry: Storefront_inquiry?,
        itemSummary: WarehouseItemSummary?,
        reservations: List<Storefront_reservation>,
    ): Boolean {
        if (inquiry == null && itemSummary == null) return false
        if (inquiry != null && InquiryStatus.fromRaw(inquiry.status)?.isConvertedOrReserved == true) {
            return true
        }
        val itemId = inquiry?.inventory_item_id?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }
        val hasActiveReservation = reservations.any { res ->
            ReservationStatus.fromRaw(res.status)?.isActiveOrPaid == true && (
                (inquiry != null && res.source_inquiry_id == inquiry.inquiry_id) ||
                    (itemId != null && res.inventory_item_id == itemId) ||
                    (sku != null && res.sku.equals(sku, ignoreCase = true))
                )
        }
        if (hasActiveReservation) return true
        if (itemSummary != null) {
            val whStatus = WarehouseItemStatus.fromRaw(itemSummary.status)
            val sfStatus = BackofficeListingStatus.fromRaw(itemSummary.storefrontStatus)
            if (whStatus == WarehouseItemStatus.RESERVED ||
                whStatus == WarehouseItemStatus.SOLD ||
                sfStatus == BackofficeListingStatus.RESERVED ||
                sfStatus == BackofficeListingStatus.SOLD
            ) {
                return true
            }
        }
        return false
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
        if (inquiry != null && InquiryStatus.fromRaw(inquiry.status)?.isConvertedOrReserved == true) {
            return true
        }

        val itemId = inquiry?.inventory_item_id?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }

        // 2. Active reservations in BackOffice
        val hasActiveReservation = reservations.any { res ->
            ReservationStatus.fromRaw(res.status)?.isActiveOrPaid == true && (
                (inquiry != null && res.source_inquiry_id == inquiry.inquiry_id) ||
                    (itemId != null && res.inventory_item_id == itemId) ||
                    (sku != null && res.sku.equals(sku, ignoreCase = true))
                )
        }
        if (hasActiveReservation) return true

        // 3. Warehouse status
        if (itemSummary != null) {
            val whStatus = WarehouseItemStatus.fromRaw(itemSummary.status)
            val sfStatus = BackofficeListingStatus.fromRaw(itemSummary.storefrontStatus)
            if (whStatus == WarehouseItemStatus.RESERVED ||
                whStatus == WarehouseItemStatus.SOLD ||
                sfStatus == BackofficeListingStatus.RESERVED ||
                sfStatus == BackofficeListingStatus.SOLD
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

        val listingStatus = BackofficeListingStatus.fromRaw(listing?.listing_status)
        if (listingStatus == BackofficeListingStatus.RESERVED || listingStatus == BackofficeListingStatus.SOLD) {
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
            val displayRef = documentCoordinator.resolveInquiryDisplayRef(inquiry)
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
                    ?: documentCoordinator.resolveInquiryDisplayRef(inquiry)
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

    fun createReservation(request: CreateReservationRequest) =
        reservationCoordinator.createReservation(request)

    private fun getRelatedOrderReservations(reservation: Storefront_reservation): List<Storefront_reservation> =
        reservationCoordinator.getRelatedOrderReservations(reservation)

    fun markReservationSold(reservation: Storefront_reservation) =
        reservationCoordinator.markReservationSold(reservation)

    fun markOrderDispatched(
        reservation: Storefront_reservation,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
    ) = reservationCoordinator.markOrderDispatched(
        reservation = reservation,
        trackingNumber = trackingNumber,
        trackingCarrier = trackingCarrier,
    )

    fun undoOrderDispatched(reservation: Storefront_reservation) =
        reservationCoordinator.undoOrderDispatched(reservation)

    fun extendHold(reservation: Storefront_reservation, daysToAdd: Int = 7) =
        reservationCoordinator.extendHold(reservation, daysToAdd)

    fun updateReservationPostage(reservation: Storefront_reservation, postageAmount: Double) =
        reservationCoordinator.updateReservationPostage(reservation, postageAmount)

    fun releaseHold(reservation: Storefront_reservation) =
        reservationCoordinator.releaseHold(reservation)

    fun releaseSingleItemHold(reservation: Storefront_reservation) =
        reservationCoordinator.releaseSingleItemHold(reservation)

    fun printOrderSlip(reservation: Storefront_reservation) =
        documentCoordinator.printOrderSlip(reservation)

    fun issueInvoice(
        reservation: Storefront_reservation,
        sendEmailToBuyer: Boolean = true,
        openPdf: Boolean = true,
    ) = documentCoordinator.issueInvoice(reservation, sendEmailToBuyer, openPdf)

    fun printPickingList(reservation: Storefront_reservation) =
        documentCoordinator.printPickingList(reservation)

    fun printBatchPickingList() =
        documentCoordinator.printBatchPickingList()

    fun printShippingLabel(reservation: Storefront_reservation) =
        documentCoordinator.printShippingLabel(reservation)

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun buildEnquiryMailtoUrl(
        recipientEmail: String,
        senderName: String,
        sku: String?,
        itemTitle: String?,
    ): String = documentCoordinator.buildEnquiryMailtoUrl(recipientEmail, senderName, sku, itemTitle)
}
