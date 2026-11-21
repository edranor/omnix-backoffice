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

import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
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
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import java.io.File
import kotlin.random.Random

class FulfillmentViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter? = null,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : java.io.Closeable {
    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )
    internal val orderAggregator = UnifiedOrderAggregator(repository)
    private val _uiState = MutableStateFlow(FulfillmentUiState())
    val uiState: StateFlow<FulfillmentUiState> = _uiState.asStateFlow()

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
                    try {
                        val config = apiClient.getStorefrontConfig(sfUrl, sfToken).getOrNull()
                        if (config != null) {
                            repository.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, config.branding.storeName)
                            repository.setSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE, config.branding.tagline)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                val polled = orchestrator?.pollSyncUpdates(sfUrl, sfToken)?.getOrDefault(0) ?: 0
                val isLoopback = sfUrl.contains("127.0.0.1") || sfUrl.contains("localhost")
                var remoteOrdersUpdated = false
                if (!isLoopback) {
                    val ordersRes = if (orchestrator != null) {
                        orchestrator.refreshOrders(sfUrl, sfToken)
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
        if (inquiry != null && inquiry.status.uppercase() in listOf("CONVERTED_TO_HOLD", "RESERVED", "CONVERTED")) {
            return true
        }
        val itemId = inquiry?.inventory_item_id?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }
        val hasActiveReservation = reservations.any { res ->
            res.status.uppercase() in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") && (
                (inquiry != null && res.source_inquiry_id == inquiry.inquiry_id) ||
                    (itemId != null && res.inventory_item_id == itemId) ||
                    (sku != null && res.sku.equals(sku, ignoreCase = true))
                )
        }
        if (hasActiveReservation) return true
        if (itemSummary != null) {
            if (itemSummary.status.uppercase() in listOf("RESERVED", "SOLD") ||
                itemSummary.storefrontStatus?.uppercase() in listOf("RESERVED", "SOLD")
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
        if (inquiry != null && inquiry.status.uppercase() in listOf("CONVERTED_TO_HOLD", "RESERVED", "CONVERTED")) {
            return true
        }

        val itemId = inquiry?.inventory_item_id?.takeIf { it.isNotBlank() }
            ?: itemSummary?.inventoryItemId?.takeIf { it.isNotBlank() }
        val sku = inquiry?.sku?.takeIf { it.isNotBlank() }
            ?: itemSummary?.sku?.takeIf { it.isNotBlank() }

        // 2. Active reservations in BackOffice
        val hasActiveReservation = reservations.any { res ->
            res.status.uppercase() in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") && (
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
                status = ReservationStatus.PENDING_PAYMENT.name,
                reservedAt = nowStr,
                holdExpiresAt = expireStr,
                notes = notes,
                sourceInquiryId = effectiveSourceInquiryId,
            )

            // Synchronize RESERVED status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            var remoteWarning: String? = null
            lifecycleCoordinator.transitionToReserved(
                inventoryItemId = inventoryItemId,
                timestamp = nowStr,
                fallbackSku = sku,
                fallbackTitle = itemTitle,
                agreedPrice = agreedPrice,
                currency = listing?.currency ?: "GBP",
                onRemoteWarning = { remoteWarning = it },
            )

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
            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update { it.copy(feedbackMessage = "Hold confirmed for $buyerName ($resolvedSku).$warnSuffix") }
        }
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
            val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)

            val remoteWarnings = mutableListOf<String>()
            for (item in groupItems) {
                // 1. Mark sold in repository reservation
                repository.updateReservationStatus(
                    reservationId = item.reservation_id,
                    status = "PAID_SOLD",
                    completedAt = nowStr,
                    notes = (item.notes ?: "") + " [Payment Cleared - Item Sold]",
                )

                // 2. Synchronize SOLD status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
                val listing = lifecycleCoordinator.transitionToSold(
                    inventoryItemId = item.inventory_item_id,
                    soldPrice = item.agreed_price,
                    soldDate = nowStr,
                    soldTo = item.buyer_name,
                    fallbackSku = item.sku,
                    fallbackTitle = item.item_title,
                    currency = item.currency,
                    baseUrlOverride = sfUrl,
                    tokenOverride = sfToken,
                    onRemoteWarning = { remoteWarnings += it },
                )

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
                    val ordRes = apiClient.updateOrder(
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

            loadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            val msg = if (groupItems.size > 1) {
                "Payment cleared! All ${groupItems.size} items in order marked as SOLD.$warnSuffix"
            } else {
                "Payment cleared! Item marked as SOLD.$warnSuffix"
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
                val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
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
                    repository.updateReservationDispatch(
                        reservationId = item.reservation_id,
                        status = "PAID_SOLD",
                        completedAt = item.completed_at ?: nowStr,
                        dispatchedAt = nowStr,
                        trackingNumber = cleanTracking,
                        trackingCarrier = cleanCarrier,
                        notes = updatedNotes,
                    )
                }

                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
                var remoteWarning: String? = null
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val ordRes = apiClient.updateOrder(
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
                }

                loadData()
                val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Order $orderRef marked as Dispatched${if (cleanTracking != null) " ($cleanTracking)" else ""}.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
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
                val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")

                for (item in groupItems) {
                    val cleanedNotes = stripDispatchedNotesMarker(item.notes)
                    repository.updateReservationDispatch(
                        reservationId = item.reservation_id,
                        status = "PAID_SOLD",
                        completedAt = item.completed_at,
                        dispatchedAt = null,
                        trackingNumber = null,
                        trackingCarrier = null,
                        notes = cleanedNotes,
                    )
                }

                var remoteWarning: String? = null
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val ordRes = apiClient.updateOrder(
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
                }

                loadData()
                val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
                _uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Dispatch status undone for order $orderRef. Status restored to Paid.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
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
            val remoteWarnings = releaseReservationsInternal(groupItems).toMutableList()
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                try {
                    val ordRes = apiClient.updateOrder(
                        baseUrl = sfUrl,
                        token = sfToken,
                        request = UpdateStorefrontOrderRequest(
                            orderNumber = orderRef,
                            status = "CANCELLED",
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
            loadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            val msg = if (groupItems.size > 1) {
                "Order hold released. All ${groupItems.size} items restored to AVAILABLE status.$warnSuffix"
            } else {
                "Hold released. Item restored to AVAILABLE status.$warnSuffix"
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
            val remoteWarnings = releaseReservationsInternal(listOf(reservation))
            loadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            _uiState.update {
                it.copy(feedbackMessage = "Released ${reservation.sku} from order. Item restored to AVAILABLE status.$warnSuffix")
            }
        }
    }

    private suspend fun releaseReservationsInternal(itemsToRelease: List<Storefront_reservation>): List<String> {
        val nowStr = BackofficeRepository.currentIsoTimestamp()
        val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
        val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
        val remoteWarnings = mutableListOf<String>()

        for (item in itemsToRelease) {
            // 1. Mark reservation expired/released
            repository.updateReservationStatus(
                reservationId = item.reservation_id,
                status = "EXPIRED_RELEASED",
                completedAt = nowStr,
                notes = (item.notes ?: "") + " [Hold Released / Item Restored]",
            )

            // 2. Synchronize ACTIVE status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            val listing = lifecycleCoordinator.transitionToActive(
                inventoryItemId = item.inventory_item_id,
                timestamp = nowStr,
                fallbackSku = item.sku,
                fallbackTitle = item.item_title,
                fallbackPrice = item.agreed_price,
                currency = item.currency,
                baseUrlOverride = sfUrl,
                tokenOverride = sfToken,
                onRemoteWarning = { remoteWarnings += it },
            )

            repository.logSyncEvent(
                eventId = "evt_rel_${item.reservation_id}",
                timestamp = nowStr,
                eventType = "HOLD_RELEASED",
                inventoryItemId = item.inventory_item_id,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Released hold (${item.sku}); restored to Active listing.",
            )
        }
        return remoteWarnings
    }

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
