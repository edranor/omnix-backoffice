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
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import kotlin.random.Random

class FulfillmentViewModel(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter? = null,
    private val ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    val capabilities: ClientCapabilities = ClientCapabilities(
        isRemoteEngine = false,
        supportsLocalPrinters = documentPrinter != null,
        supportsAirPrint = false,
        supportsLocalOmnixDesktop = true,
        supportsDirectFileSave = true,
    ),
) : BackofficeCloseable {

    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val json = BackofficeJson.Default
    private val _uiState = MutableStateFlow(FulfillmentUiState())
    val uiState: StateFlow<FulfillmentUiState> = _uiState.asStateFlow()

    internal val reservationCoordinator = FulfillmentReservationCoordinator(
        engine = engine,
        json = json,
        uiState = _uiState,
        scope = scope,
        onCloseReservationDialog = ::closeReservationDialog,
        onReloadData = ::loadData,
    )

    internal val documentCoordinator = FulfillmentDocumentCoordinator(
        engine = engine,
        documentPrinter = documentPrinter,
        capabilities = capabilities,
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
            val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                if (engine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME).isNullOrBlank()) {
                    org.edranor.omnix.backoffice.util.runCatchingNonFatal("FulfillmentViewModel", "Failed to preload storefront config during refresh", Unit) {
                        val config = engine.getStorefrontConfig(sfUrl, sfToken)
                            .getOrWarn("FulfillmentViewModel", "Failed to preload storefront config")
                        if (config != null) {
                            engine.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, config.branding.storeName)
                            engine.setSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE, config.branding.tagline)
                        }
                    }
                }
                val polled = engine.pollSyncUpdates(sfUrl, sfToken).getOrDefault(0)
                val isLoopback = sfUrl.contains("127.0.0.1") || sfUrl.contains("localhost")
                var remoteOrdersUpdated = false
                if (!isLoopback) {
                    remoteOrdersUpdated = engine.refreshRemoteOrders(sfUrl, sfToken).isSuccess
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
            val inquiries = engine.getAllInquiries()
            val mergedReservations = engine.getMergedReservationsWithMirrorAndArchive()
            val reservationGroups = buildReservationGroups(mergedReservations)
            val shippingOptions = engine.getShippingRateOptions()

            val currentSnapshot = _uiState.value
            val currentSelInquiry = currentSnapshot.selectedInquiry
            val selectedInquiry = if (currentSelInquiry != null) {
                inquiries.find { it.inquiryId == currentSelInquiry.inquiryId } ?: inquiries.firstOrNull()
            } else {
                inquiries.firstOrNull()
            }
            val selectedInquiryReserved = checkIsItemReserved(selectedInquiry, currentSnapshot.selectedInquiryItem, mergedReservations)

            _uiState.update { current ->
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
                    isSelectedInquiryReserved = selectedInquiryReserved,
                    isLoading = false,
                )
            }

            _uiState.value.selectedInquiry?.let { loadItemDetailsForInquiry(it) }
        }
    }

    fun selectInquiry(inquiry: BackofficeInquiry) {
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
        inquiry: BackofficeInquiry?,
        itemSummary: WarehouseItemSummary?,
        reservations: List<BackofficeReservation>,
    ): Boolean {
        if (inquiry == null && itemSummary == null) return false
        if (inquiry != null && InquiryStatus.fromRaw(inquiry.status)?.isConvertedOrReserved == true) {
            return true
        }
        val itemId = inquiry?.inventoryItemId?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }
        val hasActiveReservation = reservations.any { res ->
            ReservationStatus.fromRaw(res.status)?.isActiveOrPaid == true && (
                (inquiry != null && res.sourceInquiryId == inquiry.inquiryId) ||
                    (itemId != null && res.inventoryItemId == itemId) ||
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

    private fun loadItemDetailsForInquiry(inquiry: BackofficeInquiry) {
        scope.launch {
            val itemId = inquiry.inventoryItemId
            val sku = inquiry.sku
            val itemSummary = if (!itemId.isNullOrBlank()) {
                engine.getWarehouseItemById(itemId)
            } else if (!sku.isNullOrBlank()) {
                val listing = engine.getListingBySku(sku)
                if (listing != null) engine.getWarehouseItemById(listing.inventoryItemId) else null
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

    suspend fun checkIsItemReserved(
        inquiry: BackofficeInquiry?,
        itemSummary: WarehouseItemSummary? = _uiState.value.selectedInquiryItem,
        reservations: List<BackofficeReservation> = _uiState.value.reservations,
    ): Boolean {
        if (inquiry == null && itemSummary == null) return false

        // 1. Inquiry status
        if (inquiry != null && InquiryStatus.fromRaw(inquiry.status)?.isConvertedOrReserved == true) {
            return true
        }

        val itemId = inquiry?.inventoryItemId?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }

        // 2. Active reservations in BackOffice
        val hasActiveReservation = reservations.any { res ->
            ReservationStatus.fromRaw(res.status)?.isActiveOrPaid == true && (
                (inquiry != null && res.sourceInquiryId == inquiry.inquiryId) ||
                    (itemId != null && res.inventoryItemId == itemId) ||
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
            engine.getListing(itemId)
        } else if (sku != null) {
            engine.getListingBySku(sku)
        } else null

        val listingStatus = BackofficeListingStatus.fromRaw(listing?.listingStatus)
        if (listingStatus == BackofficeListingStatus.RESERVED || listingStatus == BackofficeListingStatus.SOLD) {
            return true
        }

        return false
    }

    fun saveInquiryNotes(inquiryId: String, notes: String) {
        scope.launch {
            val inquiry = engine.getInquiry(inquiryId) ?: return@launch
            engine.updateInquiryStatus(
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
            val inquiry = engine.getInquiry(inquiryId) ?: return@launch
            engine.updateInquiryStatus(
                inquiryId = inquiryId,
                status = newStatus,
                sellerReplyNotes = inquiry.sellerReplyNotes,
            )
            loadData()
            _uiState.update { it.copy(feedbackMessage = "Enquiry status updated to $newStatus.") }
        }
    }

    fun openReservationDialogForInquiry(inquiry: BackofficeInquiry) {
        scope.launch {
            if (checkIsItemReserved(inquiry)) {
                val displayRef = documentCoordinator.resolveInquiryDisplayRef(inquiry)
                _uiState.update { it.copy(feedbackMessage = "Item $displayRef is already on hold.") }
                return@launch
            }
            val itemId = inquiry.inventoryItemId
            val sku = inquiry.sku
            val itemSummary = if (!itemId.isNullOrBlank()) {
                engine.getWarehouseItemById(itemId)
            } else if (!sku.isNullOrBlank()) {
                val listing = engine.getListingBySku(sku)
                if (listing != null) engine.getWarehouseItemById(listing.inventoryItemId) else null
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

    private suspend fun loadAvailableOrderCandidates(
        excludeInventoryItemIds: Set<String> = emptySet(),
    ): List<ManualOrderItemCandidate> {
        val activeReservedIds = engine.getAllReservations()
            .filter { ReservationStatus.fromRaw(it.status)?.isActiveOrPaid == true }
            .map { it.inventoryItemId }
            .toSet()
        val effectiveExclusions = excludeInventoryItemIds + activeReservedIds
        val candidatesById = LinkedHashMap<String, ManualOrderItemCandidate>()
        val activeListings = engine.getAllListings().filter {
            BackofficeListingStatus.fromRaw(it.listingStatus) == BackofficeListingStatus.ACTIVE
        }
        for (listing in activeListings) {
            if (listing.inventoryItemId in effectiveExclusions) continue
            val title = listing.listingTitleOverride?.takeIf { it.isNotBlank() }
                ?: listing.toDerivedDescription(json)?.takeIf { it.isNotBlank() }
                ?: listing.sku
            candidatesById[listing.inventoryItemId] = ManualOrderItemCandidate(
                inventoryItemId = listing.inventoryItemId,
                sku = listing.sku,
                title = title,
                askingPrice = listing.askingPrice ?: 0.0,
                currency = listing.currency.ifBlank { "GBP" },
            )
        }
        if (engine.isWarehouseAvailable()) {
            val warehouseItems = engine.getWarehouseItemsForSale()
            for (wh in warehouseItems) {
                if (wh.inventoryItemId in effectiveExclusions) continue
                val whStatus = WarehouseItemStatus.fromRaw(wh.status)
                if (whStatus == WarehouseItemStatus.RESERVED || whStatus == WarehouseItemStatus.SOLD) continue
                if (candidatesById.containsKey(wh.inventoryItemId)) continue
                candidatesById[wh.inventoryItemId] = ManualOrderItemCandidate(
                    inventoryItemId = wh.inventoryItemId,
                    sku = wh.sku?.trim().orEmpty(),
                    title = wh.toDerivedDescription().ifBlank { wh.title },
                    askingPrice = wh.askingPrice ?: 0.0,
                    currency = "GBP",
                )
            }
        }
        return candidatesById.values.sortedBy { it.sku.uppercase() }
    }

    fun openManualOrderDialog() {
        scope.launch {
            val sortedCandidates = loadAvailableOrderCandidates()
            _uiState.update {
                it.copy(
                    showManualOrderDialog = true,
                    manualOrderCandidates = sortedCandidates,
                )
            }
        }
    }

    fun closeManualOrderDialog() {
        _uiState.update { it.copy(showManualOrderDialog = false) }
    }

    fun openAddItemsToOrderDialog(group: ReservationOrderGroup) {
        scope.launch {
            val existingIds = group.items.map { it.inventoryItemId }.toSet()
            val sortedCandidates = loadAvailableOrderCandidates(excludeInventoryItemIds = existingIds)
            _uiState.update {
                it.copy(
                    addItemsOrderGroup = group,
                    manualOrderCandidates = sortedCandidates,
                )
            }
        }
    }

    fun closeAddItemsToOrderDialog() {
        _uiState.update { it.copy(addItemsOrderGroup = null) }
    }

    fun addItemsToOrder(group: ReservationOrderGroup, items: List<ManualOrderLineRequest>) =
        reservationCoordinator.addItemsToOrder(group, items, onCloseDialog = ::closeAddItemsToOrderDialog)

    fun createManualOrder(request: CreateManualOrderRequest) =
        reservationCoordinator.createManualOrder(request, onCloseDialog = ::closeManualOrderDialog)

    fun createReservation(request: CreateReservationRequest) =
        reservationCoordinator.createReservation(request)

    private suspend fun getRelatedOrderReservations(reservation: BackofficeReservation): List<BackofficeReservation> {
        return reservationCoordinator.getRelatedOrderReservations(reservation)
    }

    fun markReservationSold(reservation: BackofficeReservation) =
        reservationCoordinator.markReservationSold(reservation)

    fun markOrderDispatched(
        reservation: BackofficeReservation,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
    ) = reservationCoordinator.markOrderDispatched(
        reservation = reservation,
        trackingNumber = trackingNumber,
        trackingCarrier = trackingCarrier,
    )

    fun undoOrderDispatched(reservation: BackofficeReservation) =
        reservationCoordinator.undoOrderDispatched(reservation)

    fun refundOrCancelPaidOrder(
        reservation: BackofficeReservation,
        reason: String?,
        relistItems: Boolean,
    ) = reservationCoordinator.refundOrCancelPaidOrder(reservation, reason, relistItems)

    fun extendHold(reservation: BackofficeReservation, daysToAdd: Int = 7) =
        reservationCoordinator.extendHold(reservation, daysToAdd)

    fun updateReservationPostage(reservation: BackofficeReservation, postageAmount: Double) =
        reservationCoordinator.updateReservationPostage(reservation, postageAmount)

    fun releaseHold(reservation: BackofficeReservation) =
        reservationCoordinator.releaseHold(reservation)

    fun releaseAllExpiredHolds() =
        reservationCoordinator.releaseAllExpiredHolds()

    fun releaseSingleItemHold(reservation: BackofficeReservation) =
        reservationCoordinator.releaseSingleItemHold(reservation)

    fun printOrderSlip(reservation: BackofficeReservation) =
        documentCoordinator.printOrderSlip(reservation)

    fun issueInvoice(
        reservation: BackofficeReservation,
        sendEmailToBuyer: Boolean = true,
        openPdf: Boolean = true,
    ) = documentCoordinator.issueInvoice(reservation, sendEmailToBuyer, openPdf)

    fun printPickingList(reservation: BackofficeReservation) =
        documentCoordinator.printPickingList(reservation)

    fun printBatchPickingList() =
        documentCoordinator.printBatchPickingList()

    fun printShippingLabel(reservation: BackofficeReservation) =
        documentCoordinator.printShippingLabel(reservation)

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    suspend fun getWarehouseImageBytes(hash: String): ByteArray? =
        engine.getWarehouseImageBytes(hash)

    suspend fun buildEnquiryMailtoUrl(
        recipientEmail: String,
        senderName: String,
        sku: String?,
        itemTitle: String?,
    ): String {
        return documentCoordinator.buildEnquiryMailtoUrl(recipientEmail, senderName, sku, itemTitle)
    }

    fun openItemInOmnix(
        inventoryItemId: String? = null,
        referenceItemId: String? = null,
        sku: String? = null,
    ) {
        scope.launch(ioDispatcher) {
            val res = engine.openItemInOmnix(
                inventoryItemId = inventoryItemId,
                referenceItemId = referenceItemId,
                sku = sku,
                edit = true,
            )
            val msg = if (res.isSuccess) {
                val label = res.getOrThrow().title?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "item"
                "Opened $label in Omnix Desktop."
            } else {
                res.exceptionOrNull()?.message ?: "Failed to open item in Omnix Desktop."
            }
            _uiState.update { it.copy(feedbackMessage = msg) }
        }
    }
}
