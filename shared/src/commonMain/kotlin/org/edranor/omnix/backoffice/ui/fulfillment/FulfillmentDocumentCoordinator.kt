package org.edranor.omnix.backoffice.ui.fulfillment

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
    fun printOrderSlip(reservation: Storefront_reservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try {
                        warehouseGateway.getItemById(r.inventory_item_id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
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
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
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
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try {
                        warehouseGateway.getItemById(r.inventory_item_id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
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
            var emailWarning: String? = null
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
            val lineItems = relatedReservations.map { r ->
                val whItem = if (warehouseGateway.isAvailable() && r.inventory_item_id.isNotBlank()) {
                    try {
                        warehouseGateway.getItemById(r.inventory_item_id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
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
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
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
                val docPrinterSetting = repository.getSetting("printer_document")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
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
                val labelPrinterSetting = repository.getSetting("printer_label")
                val isDirect = repository.getSetting("print_output_mode")?.uppercase() == "DIRECT"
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

    fun resolveInquiryDisplayRef(inquiry: Storefront_inquiry): String {
        inquiry.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val itemId = inquiry.inventory_item_id?.takeIf { it.isNotBlank() } ?: return "item"
        val listing = repository.getListing(itemId)
        return listing?.sku?.takeIf { it.isNotBlank() }
            ?: listing?.toDerivedDescription(json)
            ?: "item"
    }
}
