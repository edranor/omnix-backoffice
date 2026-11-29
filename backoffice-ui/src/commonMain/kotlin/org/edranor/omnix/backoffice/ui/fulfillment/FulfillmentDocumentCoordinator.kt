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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.ui.printing.DocumentPrintRouter

internal class FulfillmentDocumentCoordinator(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter?,
    private val capabilities: ClientCapabilities = ClientCapabilities(
        isRemoteEngine = false,
        supportsLocalPrinters = documentPrinter != null,
        supportsAirPrint = false,
        supportsLocalOmnixDesktop = true,
        supportsDirectFileSave = true,
    ),
    private val json: Json,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<FulfillmentUiState>,
    private val getRelatedOrderReservations: suspend (BackofficeReservation) -> List<BackofficeReservation>,
    private val loadData: () -> Unit,
) {
    private val printRouter = DocumentPrintRouter(
        engine = engine,
        documentPrinter = documentPrinter,
        capabilities = capabilities,
    )
    private suspend fun batchLoadWarehouseItems(
        reservations: List<BackofficeReservation>,
    ): Map<String, org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> {
        val itemIds = reservations.map { it.inventoryItemId }.filter { it.isNotBlank() }.distinct()
        if (itemIds.isEmpty() || !engine.isWarehouseAvailable()) return emptyMap()
        return org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "FulfillmentDocuments",
            "Failed to batch-load ${itemIds.size} warehouse item(s) for document generation",
            emptyMap(),
        ) {
            engine.getWarehouseItemsByIds(itemIds)
        }
    }

    fun printOrderSlip(reservation: BackofficeReservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventoryItemId]
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.itemTitle,
                    price = r.agreedPrice,
                    storageLocation = whItem?.storageLocation,
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postageAmount }
            val orderRef = reservation.paymentReference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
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

            val docPrinterSetting = engine.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
            val isDirect = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
            val outcome = printRouter.printOrderSlip(orderData, docPrinterSetting, isDirect)
            val msg = when {
                outcome.printerUnavailable -> "Document printer not configured on this platform."
                outcome.ok && outcome.target == PrintTarget.DAEMON_HOST ->
                    "Order slip spooled on BackOffice Host Service."
                outcome.ok && isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER" ->
                    "Order slip sent to printer '$docPrinterSetting'."
                outcome.ok ->
                    "Order slip PDF generated & opened successfully."
                else -> "Could not print or open order slip PDF."
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun issueInvoice(
        reservation: BackofficeReservation,
        sendEmailToBuyer: Boolean = true,
        openPdf: Boolean = true,
    ) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventoryItemId]
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.itemTitle,
                    price = r.agreedPrice,
                    storageLocation = whItem?.storageLocation,
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postageAmount }
            val orderRef = reservation.paymentReference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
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

            val invoicePrefix = engine.getSetting(BackofficeSettingKeys.INVOICE_PREFIX) ?: "INV-"
            val dueDays = engine.getSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS)?.toIntOrNull() ?: 7
            val vatNumber = engine.getSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER)?.takeIf { it.isNotBlank() }
            val bankName = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_NAME) ?: ""
            val accountName = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME) ?: ""
            val sortCode = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE) ?: ""
            val accountNumber = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER) ?: ""
            val iban = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN) ?: ""
            val footerNote = engine.getSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE)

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
            var spooledOnHost = false
            if (openPdf) {
                val invoicePrinterSetting = engine.getSetting(BackofficeSettingKeys.PRINTER_INVOICE).takeIf { !it.isNullOrBlank() && it != "SYSTEM_DEFAULT" }
                    ?: engine.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
                val isDirect = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
                val invoiceOutcome = printRouter.printInvoice(invoiceOrderData, invoicePrinterSetting, isDirect)
                printedOk = invoiceOutcome.ok
                spooledOnHost = invoiceOutcome.target == PrintTarget.DAEMON_HOST
            }

            var emailNotified = false
            var emailWarning: String? = null
            if (sendEmailToBuyer) {
                val cleanOrderRef = orderRef.removePrefix("REF-")
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && cleanOrderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val resp = engine.updateRemoteOrder(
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
                    engine.updateReservationStatus(
                        reservationId = res.reservationId,
                        status = res.status,
                        completedAt = res.completedAt,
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
            val statusMsg = when {
                printedOk && spooledOnHost ->
                    "Commercial invoice $invNumber spooled on BackOffice Host Service$emailSuffix."
                printedOk ->
                    "Commercial invoice $invNumber generated$emailSuffix."
                else ->
                    "Commercial invoice $invNumber recorded$emailSuffix (PDF preview failed)."
            }
            uiState.update { it.copy(feedbackMessage = statusMsg) }
        }
    }

    fun printPickingList(reservation: BackofficeReservation) {
        scope.launch {
            val relatedReservations = getRelatedOrderReservations(reservation)
            val whById = batchLoadWarehouseItems(relatedReservations)
            val lineItems = relatedReservations.map { r ->
                val whItem = whById[r.inventoryItemId]
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.itemTitle,
                    price = r.agreedPrice,
                    storageLocation = whItem?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified",
                    conditionGrade = whItem?.conditionCode ?: whItem?.conditionName,
                )
            }.sortedBy { it.storageLocation ?: "ZZZ" }

            val totalPostage = relatedReservations.sumOf { it.postageAmount }
            val orderRef = reservation.paymentReference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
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

            val docPrinterSetting = engine.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
            val isDirect = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
            val outcome = printRouter.printPickingList(orderData, docPrinterSetting, isDirect)
            val msg = when {
                outcome.printerUnavailable -> "Document printer not configured on this platform."
                outcome.ok && outcome.target == PrintTarget.DAEMON_HOST ->
                    "Picking list for '$orderRef' spooled on BackOffice Host Service."
                outcome.ok && isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER" ->
                    "Picking list for '$orderRef' sent to printer '$docPrinterSetting'."
                outcome.ok ->
                    "Picking list PDF generated & opened for order '$orderRef'."
                else -> "Could not print or open picking list PDF."
            }
            uiState.update { it.copy(feedbackMessage = msg) }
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
                    val whItem = whById[r.inventoryItemId]
                    OrderSlipLineItem(
                        sku = r.sku,
                        title = r.itemTitle,
                        price = r.agreedPrice,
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
                    totalPostage = grp.items.sumOf { it.postageAmount },
                    orderRef = grp.orderRef,
                    isPaid = isPaid,
                    deliveryMethod = deliveryMethod,
                )
            }

            val totalItems = ordersData.sumOf { it.effectiveLineItems.size }
            val docPrinterSetting = engine.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT)
            val isDirect = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
            val outcome = printRouter.printBatchPickingList(ordersData, docPrinterSetting, isDirect)
            val msg = when {
                outcome.printerUnavailable -> "Document printer not configured on this platform."
                outcome.ok && outcome.target == PrintTarget.DAEMON_HOST ->
                    "Batch picking list for ${ordersData.size} orders ($totalItems items) spooled on BackOffice Host Service."
                outcome.ok && isDirect && !docPrinterSetting.isNullOrBlank() && docPrinterSetting != "PDF_VIEWER" ->
                    "Batch picking list for ${ordersData.size} orders ($totalItems items) sent to printer '$docPrinterSetting'."
                outcome.ok ->
                    "Batch picking list PDF generated & opened for ${ordersData.size} orders ($totalItems items)."
                else -> "Could not print or open batch picking list PDF."
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun printShippingLabel(reservation: BackofficeReservation) {
        scope.launch {
            if (reservation.buyerPostalAddress.isNullOrBlank()) {
                uiState.update { it.copy(feedbackMessage = "No delivery address on record for this order.") }
                return@launch
            }
            val relatedReservations = getRelatedOrderReservations(reservation)
            val lineItems = relatedReservations.map { r ->
                OrderSlipLineItem(
                    sku = r.sku,
                    title = r.itemTitle,
                    price = r.agreedPrice,
                )
            }
            val totalPostage = relatedReservations.sumOf { it.postageAmount }
            val orderRef = reservation.paymentReference?.trim()?.takeIf { it.isNotBlank() }?.removePrefix("REF-")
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

            val labelPrinterSetting = engine.getSetting(BackofficeSettingKeys.PRINTER_LABEL)
            val isDirect = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE)?.uppercase() == "DIRECT"
            val outcome = printRouter.printShippingLabel(orderData, labelPrinterSetting, isDirect)
            val msg = when {
                outcome.printerUnavailable -> "Label printer not configured on this platform."
                outcome.ok && outcome.target == PrintTarget.DAEMON_HOST ->
                    "Shipping label spooled on BackOffice Host Service."
                outcome.ok && isDirect && !labelPrinterSetting.isNullOrBlank() && labelPrinterSetting != "PDF_VIEWER" ->
                    "Shipping label sent to printer '$labelPrinterSetting'."
                outcome.ok ->
                    "Shipping label PDF generated & opened successfully."
                else -> "Could not print or open shipping label PDF."
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    suspend fun buildOrderSlipData(
        reservation: BackofficeReservation,
        relatedReservations: List<BackofficeReservation>,
        lineItems: List<OrderSlipLineItem>,
        totalPostage: Double,
        orderRef: String,
        isPaid: Boolean,
        deliveryMethod: String?,
    ): OrderSlipData {
        val returnEnabled = engine.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, true)
        val returnName = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val returnAddress = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SELLER_POSTAL_ADDRESS)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.RETURN_ADDRESS
        val labelFooterNote = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE
        val printOrderRef = engine.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, true)

        val slipHeader = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val slipTagline = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_TAGLINE)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_TAGLINE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_TAGLINE
        val slipInstructions = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_INSTRUCTIONS
        val slipFooterNote = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_FOOTER_NOTE
        val remittanceHoldsOnly = engine.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, true)
        val showTaxOnSlip = engine.getBooleanSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, false)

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
            reservationId = reservation.reservationId,
            date = reservation.reservedAt.take(10),
            sku = reservation.sku,
            specimenTitle = reservation.itemTitle,
            agreedPrice = lineItems.sumOf { it.price },
            postageAmount = totalPostage,
            currency = reservation.currency,
            buyerName = reservation.buyerName,
            buyerEmail = reservation.buyerEmail,
            buyerPostalAddress = reservation.buyerPostalAddress,
            paymentMethod = reservation.paymentMethod,
            paymentReference = reservation.paymentReference,
            holdExpiresAt = reservation.holdExpiresAt.take(10),
            lineItems = lineItems,
            orderRef = orderRef,
            isPaid = isPaid,
            deliveryMethod = deliveryMethod,
        )
    }

    suspend fun buildEnquiryMailtoUrl(
        recipientEmail: String,
        senderName: String,
        sku: String?,
        itemTitle: String?,
    ): String {
        val storeName = engine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
            ?: org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
        val emailTemplates = engine.loadEmailTemplatesConfig()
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
            if (e is kotlinx.coroutines.CancellationException) throw e
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FulfillmentDocuments", "Failed to URL-encode email subject: ${e.message ?: e::class.simpleName}", e)
            "Enquiry"
        }
        val encBody = try {
            org.edranor.omnix.backoffice.platform.PlatformUrl.encodeQueryComponent(resolvedBody).replace("+", "%20")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FulfillmentDocuments", "Failed to URL-encode email body: ${e.message ?: e::class.simpleName}", e)
            ""
        }
        return "mailto:$recipientEmail?subject=$encSub&body=$encBody"
    }

    suspend fun resolveInquiryDisplayRef(inquiry: BackofficeInquiry): String {
        inquiry.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val itemId = inquiry.inventoryItemId?.takeIf { it.isNotBlank() } ?: return "item"
        val listing = engine.getListing(itemId)
        return listing?.sku?.takeIf { it.isNotBlank() }
            ?: listing?.toDerivedDescription(json)
            ?: "item"
    }
}
