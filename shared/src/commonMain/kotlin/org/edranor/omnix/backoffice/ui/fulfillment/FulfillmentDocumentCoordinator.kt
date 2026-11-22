package org.edranor.omnix.backoffice.ui.fulfillment

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class FulfillmentDocumentCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter?,
    private val json: Json,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<FulfillmentUiState>,
    private val getRelatedOrderReservations: (Storefront_reservation) -> List<Storefront_reservation>,
    private val loadData: () -> Unit,
) {
    private suspend fun batchLoadWarehouseItems(
        reservations: List<Storefront_reservation>,
    ): Map<String, org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> {
        val itemIds = reservations.map { it.inventory_item_id }.filter { it.isNotBlank() }.distinct()
        if (itemIds.isEmpty() || !warehouseGateway.isAvailable()) return emptyMap()
        return org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "FulfillmentDocuments",
            "Failed to batch-load ${itemIds.size} warehouse item(s) for document generation",
            emptyMap(),
        ) {
            warehouseGateway.getItemsByIds(itemIds)
        }
    }

    fun printOrderSlip(reservation: Storefront_reservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventory_item_id]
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
            val isPaid = reservation.reservationStatus == org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD
            val deliveryMethod = reservation.resolvedDeliveryMethod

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
                val docPrinterSetting = repository.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
                val isDirect = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                val ok = documentPrinter.printDocumentPdf(orderData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Order slip sent to printer '$docPrinterSetting'."
                    } else {
                        "Order slip PDF generated & opened successfully."
                    }
                    uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    uiState.update { it.copy(feedbackMessage = "Could not print or open order slip PDF.") }
                }
            } else {
                uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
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
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventory_item_id]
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
            val isPaid = reservation.reservationStatus == org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD
            val deliveryMethod = reservation.resolvedDeliveryMethod

            val baseOrderData = buildOrderSlipData(
                reservation = reservation,
                relatedReservations = relatedReservations,
                lineItems = lineItems,
                totalPostage = totalPostage,
                orderRef = orderRef,
                isPaid = isPaid,
                deliveryMethod = deliveryMethod,
            )

            val invoicePrefix = repository.getSetting(BackofficeSettingKeys.INVOICE_PREFIX) ?: "INV-"
            val dueDays = repository.getSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS)?.toIntOrNull() ?: 7
            val vatNumber = repository.getSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER)?.takeIf { it.isNotBlank() }
            val bankName = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_NAME) ?: ""
            val accountName = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME) ?: ""
            val sortCode = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE) ?: ""
            val accountNumber = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER) ?: ""
            val iban = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN) ?: ""
            val footerNote = repository.getSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE)

            val bankDetails = buildString {
                if (bankName.isNotBlank()) append("Bank: $bankName\n")
                if (accountName.isNotBlank()) append("Account Name: $accountName\n")
                if (sortCode.isNotBlank()) append("Sort Code: $sortCode\n")
                if (accountNumber.isNotBlank()) append("Account No: $accountNumber\n")
                if (iban.isNotBlank()) append("IBAN: $iban\n")
            }.trim().ifBlank { null }

            val invNumber = if (orderRef.startsWith(invoicePrefix)) orderRef else "$invoicePrefix$orderRef"
            val invDate = org.edranor.omnix.backoffice.platform.PlatformTime.currentLocalDateIso()
            val invDueDate = org.edranor.omnix.backoffice.platform.PlatformTime.addDaysToLocalDateIso(invDate, dueDays.toLong())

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
                    val invoicePrinterSetting = repository.getSetting(BackofficeSettingKeys.PRINTER_INVOICE).takeIf { !it.isNullOrBlank() && it != "SYSTEM_DEFAULT" }
                        ?: repository.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
                    val isDirect = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                    printedOk = documentPrinter.printInvoicePdf(invoiceOrderData, invoicePrinterSetting, isDirect)
                } else {
                    printedOk = false
                }
            }

            var emailNotified = false
            var emailWarning: String? = null
            if (sendEmailToBuyer) {
                val cleanOrderRef = orderRef.removePrefix("REF-")
                val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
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
                        if (resp.isFailure) {
                            emailWarning = resp.exceptionOrNull()?.message
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        emailWarning = e.message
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

            val emailSuffix = when {
                emailNotified -> " & emailed to buyer"
                emailWarning != null -> " (Storefront email notification warning: $emailWarning)"
                else -> ""
            }
            val statusMsg = if (printedOk) {
                "Commercial invoice $invNumber generated$emailSuffix."
            } else {
                "Commercial invoice $invNumber recorded$emailSuffix (PDF preview failed)."
            }
            uiState.update { it.copy(feedbackMessage = statusMsg) }
        }
    }

    fun printPickingList(reservation: Storefront_reservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventory_item_id]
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
            val isPaid = reservation.reservationStatus == org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD
            val deliveryMethod = reservation.resolvedDeliveryMethod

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
                val docPrinterSetting = repository.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
                val isDirect = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                val ok = documentPrinter.printPickingListPdf(orderData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Picking list for '$orderRef' sent to printer '$docPrinterSetting'."
                    } else {
                        "Picking list PDF generated & opened for order '$orderRef'."
                    }
                    uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    uiState.update { it.copy(feedbackMessage = "Could not print or open picking list PDF.") }
                }
            } else {
                uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun printBatchPickingList() {
        scope.launch {
            val groups = uiState.value.filteredReservationGroups
            if (groups.isEmpty()) {
                uiState.update { it.copy(feedbackMessage = "No orders match the current filter to generate a batch picking list.") }
                return@launch
            }

            val whById = batchLoadWarehouseItems(groups.flatMap { it.items })
            val ordersData = groups.map { grp ->
                val res = grp.primaryReservation
                val lineItems = grp.items.map { r ->
                    val whItem = whById[r.inventory_item_id]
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

                val isPaid = res.reservationStatus == org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD
                val deliveryMethod = grp.deliveryMethod ?: res.resolvedDeliveryMethod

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
                val docPrinterSetting = repository.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
                val isDirect = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                val ok = documentPrinter.printBatchPickingListPdf(ordersData, docPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER") {
                        "Batch picking list for ${ordersData.size} orders ($totalItems items) sent to printer '$docPrinterSetting'."
                    } else {
                        "Batch picking list PDF generated & opened for ${ordersData.size} orders ($totalItems items)."
                    }
                    uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    uiState.update { it.copy(feedbackMessage = "Could not print or open batch picking list PDF.") }
                }
            } else {
                uiState.update { it.copy(feedbackMessage = "Document printer not configured on this platform.") }
            }
        }
    }

    fun printShippingLabel(reservation: Storefront_reservation) {
        scope.launch {
            if (reservation.buyer_postal_address.isNullOrBlank()) {
                uiState.update { it.copy(feedbackMessage = "No delivery address on record for this order.") }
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
            val isPaid = reservation.reservationStatus == org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD
            val deliveryMethod = reservation.resolvedDeliveryMethod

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
                val labelPrinterSetting = repository.getSetting(BackofficeSettingKeys.PRINTER_LABEL)
                val isDirect = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                val ok = documentPrinter.printShippingLabel(orderData, labelPrinterSetting, isDirect)
                if (ok) {
                    val msg = if (isDirect && !labelPrinterSetting.isNullOrBlank() && labelPrinterSetting != "PDF_VIEWER") {
                        "Shipping label sent to printer '$labelPrinterSetting'."
                    } else {
                        "Shipping label PDF generated & opened successfully."
                    }
                    uiState.update { it.copy(feedbackMessage = msg) }
                } else {
                    uiState.update { it.copy(feedbackMessage = "Could not print or open shipping label PDF.") }
                }
            } else {
                uiState.update { it.copy(feedbackMessage = "Label printer not configured on this platform.") }
            }
        }
    }

    fun buildOrderSlipData(
        reservation: Storefront_reservation,
        relatedReservations: List<Storefront_reservation>,
        lineItems: List<OrderSlipLineItem>,
        totalPostage: Double,
        orderRef: String,
        isPaid: Boolean,
        deliveryMethod: String?,
    ): OrderSlipData {
        val returnEnabled = repository.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, true)
        val returnName = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val returnAddress = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SELLER_POSTAL_ADDRESS)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.RETURN_ADDRESS
        val labelFooterNote = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE
        val printOrderRef = repository.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, true)

        val slipHeader = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val slipTagline = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_TAGLINE)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_TAGLINE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_TAGLINE
        val slipInstructions = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_INSTRUCTIONS
        val slipFooterNote = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_FOOTER_NOTE
        val remittanceHoldsOnly = repository.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, true)
        val showTaxOnSlip = repository.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, false)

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
        val storeName = repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val emailTemplates = repository.loadEmailTemplatesConfig()
        val rawSubjectTpl = emailTemplates.enquiryReplySubject
        val rawBodyTpl = emailTemplates.enquiryReplyBody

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
            org.edranor.omnix.backoffice.platform.PlatformUrl.encodeQueryComponent(resolvedSubject).replace("+", "%20")
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FulfillmentDocuments", "Failed to URL-encode email subject: ${e.message ?: e::class.simpleName}", e)
            "Enquiry"
        }
        val encBody = try {
            org.edranor.omnix.backoffice.platform.PlatformUrl.encodeQueryComponent(resolvedBody).replace("+", "%20")
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FulfillmentDocuments", "Failed to URL-encode email body: ${e.message ?: e::class.simpleName}", e)
            ""
        }
        return "mailto:$recipientEmail?subject=$encSub&body=$encBody"
    }

    fun resolveInquiryDisplayRef(inquiry: Storefront_inquiry): String {
        inquiry.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val itemId = inquiry.inventory_item_id?.takeIf { it.isNotBlank() } ?: return "item"
        val listing = repository.getListing(itemId)
        return listing?.sku?.takeIf { it.isNotBlank() }
            ?: listing?.toDerivedDescription(json)
            ?: "item"
    }
}
