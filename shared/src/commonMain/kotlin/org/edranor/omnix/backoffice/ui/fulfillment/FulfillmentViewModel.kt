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
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.OcfDocument
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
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
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val _uiState = MutableStateFlow(FulfillmentUiState())
    val uiState: StateFlow<FulfillmentUiState> = _uiState.asStateFlow()

    @Volatile
    private var cachedArchivePath: String? = null
    @Volatile
    private var cachedArchiveLastModified: Long = -1L
    @Volatile
    private var cachedArchiveDoc: OcfDocument? = null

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
    ): List<Storefront_reservation> {
        val sfUrl = repository.getSetting("storefront_url")
        if (sfUrl.isNullOrBlank() || sfUrl.contains("127.0.0.1") || sfUrl.contains("localhost")) {
            return localReservations
        }
        val existingRefs = localReservations.mapNotNull {
            it.payment_reference?.trim()?.removePrefix("REF-")?.uppercase()?.takeIf { r -> r.isNotBlank() }
        }.toMutableSet()

        val result = localReservations.toMutableList()
        for (ord in mirroredOrders) {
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

        val archivePath = repository.getSetting("ocf_import_path")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("drupal_archive_orders_path")?.takeIf { it.isNotBlank() }
        val archiveFile = archivePath?.let { File(it) }
        if (archiveFile != null && archiveFile.exists() && archiveFile.isFile) {
            try {
                val lastMod = archiveFile.lastModified()
                val archive = if (cachedArchivePath == archiveFile.absolutePath && cachedArchiveLastModified == lastMod && cachedArchiveDoc != null) {
                    cachedArchiveDoc!!
                } else {
                    OcfArchiveParser.parse(archiveFile.readText()).also { parsed ->
                        cachedArchivePath = archiveFile.absolutePath
                        cachedArchiveLastModified = lastMod
                        cachedArchiveDoc = parsed
                    }
                }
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
