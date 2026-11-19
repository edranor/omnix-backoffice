package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem

internal class SettingsTemplatesAndPrintCoordinator(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter?,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<SettingsUiState>,
) {
    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
    ) {
        scope.launch {
            repository.setSetting("printer_document", documentPrinter)
            repository.setSetting("printer_label", labelPrinter)
            repository.setSetting("printer_invoice", invoicePrinter)
            repository.setSetting("print_output_mode", outputMode)
            uiState.update {
                it.copy(
                    documentPrinter = documentPrinter,
                    labelPrinter = labelPrinter,
                    printerInvoice = invoicePrinter,
                    printOutputMode = outputMode,
                    feedbackMessage = "Printer configuration saved successfully.",
                    isError = false,
                )
            }
        }
    }

    fun saveInvoiceSettings(
        prefix: String,
        dueDays: Int,
        vatNumber: String,
        bankName: String,
        accountName: String,
        sortCode: String,
        accountNumber: String,
        iban: String,
        footerNote: String,
    ) {
        scope.launch {
            repository.setSetting("invoice_prefix", prefix.trim())
            repository.setSetting("invoice_due_days", dueDays.toString())
            repository.setSetting("invoice_vat_number", vatNumber.trim())
            repository.setSetting("invoice_bank_name", bankName.trim())
            repository.setSetting("invoice_bank_account_name", accountName.trim())
            repository.setSetting("invoice_bank_sort_code", sortCode.trim())
            repository.setSetting("invoice_bank_account_number", accountNumber.trim())
            repository.setSetting("invoice_bank_iban", iban.trim())
            repository.setSetting("invoice_footer_note", footerNote.trim())

            uiState.update {
                it.copy(
                    invoicePrefix = prefix.trim(),
                    invoiceDueDays = dueDays,
                    invoiceVatNumber = vatNumber.trim(),
                    invoiceBankName = bankName.trim(),
                    invoiceBankAccountName = accountName.trim(),
                    invoiceBankSortCode = sortCode.trim(),
                    invoiceBankAccountNumber = accountNumber.trim(),
                    invoiceBankIban = iban.trim(),
                    invoiceFooterNote = footerNote.trim(),
                    feedbackMessage = "Customer invoicing options successfully saved.",
                    isError = false,
                )
            }
        }
    }

    fun testPrintInvoice() {
        scope.launch {
            val sampleItems = listOf(
                OrderSlipLineItem(sku = "SAMPLE-INV-1", title = "1887 Victoria Double Florin Roman I", price = 85.00),
                OrderSlipLineItem(sku = "SAMPLE-INV-2", title = "1902 Edward VII Crown VF", price = 65.00),
            )
            val bankDetails = buildString {
                val bName = uiState.value.invoiceBankName.takeIf { it.isNotBlank() } ?: "Barclays Bank UK"
                val accName = uiState.value.invoiceBankAccountName.takeIf { it.isNotBlank() } ?: "Sample Coin Shop"
                val sort = uiState.value.invoiceBankSortCode.takeIf { it.isNotBlank() } ?: "20-00-00"
                val acc = uiState.value.invoiceBankAccountNumber.takeIf { it.isNotBlank() } ?: "12345678"
                append("Bank: $bName  |  Account Name: $accName\n")
                append("Sort Code: $sort  |  Account Number: $acc")
                val iban = uiState.value.invoiceBankIban
                if (iban.isNotBlank()) append("  |  IBAN: $iban")
            }
            val sampleData = OrderSlipData(
                storeName = uiState.value.packingSlipHeader.ifBlank { "Sample Coin Shop" },
                storeTagline = uiState.value.packingSlipTagline,
                sellerPostalAddress = uiState.value.shippingLabelReturnAddress,
                reservationId = "sample_inv_001",
                date = java.time.LocalDate.now().toString(),
                sku = "SAMPLE-INV-1",
                specimenTitle = "1887 Victoria Double Florin Roman I",
                agreedPrice = 150.0,
                postageAmount = 4.50,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerPostalAddress = "10 Downing Street\nLondon\nSW1A 2AA",
                paymentMethod = "INVOICE",
                paymentReference = "SAMPLE-1001",
                holdExpiresAt = java.time.LocalDate.now().plusDays(uiState.value.invoiceDueDays.toLong()).toString(),
                lineItems = sampleItems,
                orderRef = "SAMPLE-1001",
                isPaid = false,
                isInvoice = true,
                invoiceNumber = "${uiState.value.invoicePrefix}SAMPLE-1001",
                invoiceDate = java.time.LocalDate.now().toString(),
                invoiceDueDate = java.time.LocalDate.now().plusDays(uiState.value.invoiceDueDays.toLong()).toString(),
                vatRegistrationNumber = uiState.value.invoiceVatNumber.ifBlank { null },
                bankDetails = bankDetails,
                invoiceFooterNote = uiState.value.invoiceFooterNote,
            )
            val printerSetting = uiState.value.printerInvoice.takeIf { it != "SYSTEM_DEFAULT" }
                ?: uiState.value.documentPrinter
            val isDirect = uiState.value.printOutputMode == "DIRECT"
            val ok = documentPrinter?.printInvoicePdf(sampleData, printerSetting, isDirect) ?: false
            uiState.update {
                it.copy(
                    feedbackMessage = if (ok) "Sample commercial invoice generated & opened." else "Could not generate sample invoice PDF.",
                    isError = !ok,
                )
            }
        }
    }

    fun testPrint(printerName: String, isLabel: Boolean) {
        scope.launch {
            uiState.update { it.copy(isTestingPrinter = true) }
            val ok = documentPrinter?.printTestPage(printerName = printerName, labelMode = isLabel) ?: false
            uiState.update {
                it.copy(
                    isTestingPrinter = false,
                    feedbackMessage = if (ok) {
                        "Test ${if (isLabel) "label" else "document"} pattern successfully generated for '$printerName'."
                    } else {
                        "Could not generate or send test print to '$printerName'."
                    },
                    isError = !ok,
                )
            }
        }
    }

    fun saveTemplateSettings(
        shippingLabelReturnEnabled: Boolean,
        shippingLabelReturnName: String,
        shippingLabelReturnAddress: String,
        shippingLabelFooterNote: String,
        shippingLabelPrintOrderRef: Boolean,
        packingSlipHeader: String,
        packingSlipTagline: String,
        packingSlipInstructions: String,
        packingSlipFooterNote: String,
        packingSlipRemittanceForHoldsOnly: Boolean,
        packingSlipShowTax: Boolean = false,
        emailDispatchedSubject: String,
        emailDispatchedBody: String,
        emailInvoiceSubject: String,
        emailInvoiceBody: String,
        emailPaymentSubject: String,
        emailPaymentBody: String,
        emailEnquirySubject: String,
        emailEnquiryBody: String,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            repository.setSetting("shipping_label_return_enabled", shippingLabelReturnEnabled.toString())
            repository.setSetting("shipping_label_return_name", shippingLabelReturnName.trim())
            repository.setSetting("shipping_label_return_address", shippingLabelReturnAddress.trim())
            repository.setSetting("shipping_label_footer_note", shippingLabelFooterNote.trim())
            repository.setSetting("shipping_label_print_order_ref", shippingLabelPrintOrderRef.toString())

            repository.setSetting("packing_slip_header", packingSlipHeader.trim())
            repository.setSetting("packing_slip_tagline", packingSlipTagline.trim())
            repository.setSetting("packing_slip_instructions", packingSlipInstructions.trim())
            repository.setSetting("packing_slip_footer_note", packingSlipFooterNote.trim())
            repository.setSetting("packing_slip_remittance_holds_only", packingSlipRemittanceForHoldsOnly.toString())
            repository.setSetting("packing_slip_show_tax", packingSlipShowTax.toString())

            if (shippingLabelReturnAddress.isNotBlank()) {
                repository.setSetting("seller_postal_address", shippingLabelReturnAddress.trim())
            }
            if (packingSlipInstructions.isNotBlank()) {
                repository.setSetting("seller_payment_instructions", packingSlipInstructions.trim())
            }

            repository.setSetting("template_email_dispatched_subject", emailDispatchedSubject.trim())
            repository.setSetting("template_email_dispatched_body", emailDispatchedBody)
            repository.setSetting("template_email_invoice_subject", emailInvoiceSubject.trim())
            repository.setSetting("template_email_invoice_body", emailInvoiceBody)
            repository.setSetting("template_email_payment_subject", emailPaymentSubject.trim())
            repository.setSetting("template_email_payment_body", emailPaymentBody)
            repository.setSetting("template_email_enquiry_subject", emailEnquirySubject.trim())
            repository.setSetting("template_email_enquiry_body", emailEnquiryBody)

            val sfUrl = uiState.value.storefrontUrl
            val sfToken = uiState.value.storefrontToken
            var remoteWarning: String? = null
            if (sfUrl.isNotBlank() && sfToken.isNotBlank()) {
                try {
                    val cfgRes = apiClient.getStorefrontConfig(sfUrl, sfToken)
                    if (cfgRes.isSuccess) {
                        val current = cfgRes.getOrThrow()
                        val updated = current.copy(
                            emailTemplates = EmailTemplatesConfig(
                                dispatchedSubject = emailDispatchedSubject.trim(),
                                dispatchedBody = emailDispatchedBody,
                                invoiceSubject = emailInvoiceSubject.trim(),
                                invoiceBody = emailInvoiceBody,
                                paymentSubject = emailPaymentSubject.trim(),
                                paymentBody = emailPaymentBody,
                                enquiryReplySubject = emailEnquirySubject.trim(),
                                enquiryReplyBody = emailEnquiryBody,
                            ),
                        )
                        val updRes = apiClient.updateStorefrontConfig(sfUrl, sfToken, updated)
                        if (updRes.isFailure) {
                            remoteWarning = updRes.exceptionOrNull()?.message
                        }
                    } else {
                        remoteWarning = cfgRes.exceptionOrNull()?.message
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    remoteWarning = e.message
                }
            }

            val warnSuffix = remoteWarning?.takeIf { it.isNotBlank() }?.let { " (Storefront sync warning: $it)" }.orEmpty()
            uiState.update {
                it.copy(
                    shippingLabelReturnEnabled = shippingLabelReturnEnabled,
                    shippingLabelReturnName = shippingLabelReturnName.trim(),
                    shippingLabelReturnAddress = shippingLabelReturnAddress.trim(),
                    shippingLabelFooterNote = shippingLabelFooterNote.trim(),
                    shippingLabelPrintOrderRef = shippingLabelPrintOrderRef,
                    packingSlipHeader = packingSlipHeader.trim(),
                    packingSlipTagline = packingSlipTagline.trim(),
                    packingSlipInstructions = packingSlipInstructions.trim(),
                    packingSlipFooterNote = packingSlipFooterNote.trim(),
                    packingSlipRemittanceForHoldsOnly = packingSlipRemittanceForHoldsOnly,
                    packingSlipShowTax = packingSlipShowTax,
                    emailDispatchedSubject = emailDispatchedSubject.trim(),
                    emailDispatchedBody = emailDispatchedBody,
                    emailInvoiceSubject = emailInvoiceSubject.trim(),
                    emailInvoiceBody = emailInvoiceBody,
                    emailPaymentSubject = emailPaymentSubject.trim(),
                    emailPaymentBody = emailPaymentBody,
                    emailEnquirySubject = emailEnquirySubject.trim(),
                    emailEnquiryBody = emailEnquiryBody,
                    feedbackMessage = "Templates saved and updated successfully.$warnSuffix",
                    isError = false,
                )
            }
            onSaved?.invoke()
        }
    }

    fun resetTemplatesToDefaults(onReset: (() -> Unit)? = null) {
        saveTemplateSettings(
            shippingLabelReturnEnabled = true,
            shippingLabelReturnName = "Sample Coin Shop",
            shippingLabelReturnAddress = "14 Sample Street, Sample Lane\nExample Town, Suffolk, EX1 1AA\nUnited Kingdom",
            shippingLabelFooterNote = "FRAGILE — PLEASE DO NOT BEND",
            shippingLabelPrintOrderRef = true,
            packingSlipHeader = "Sample Coin Shop",
            packingSlipTagline = "Affordable Coins and More",
            packingSlipInstructions = "Cheques and postal orders should be made payable to S. Seller. Please quote order reference on the reverse.",
            packingSlipFooterNote = "Thank you for collecting with us! 14-day no-quibble return privilege on original holders.",
            packingSlipRemittanceForHoldsOnly = true,
            packingSlipShowTax = false,
            emailDispatchedSubject = "{storeName} — Order {orderNumber} Dispatched",
            emailDispatchedBody = "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!",
            emailInvoiceSubject = "{storeName} — Invoice Order Received ({orderNumber})",
            emailInvoiceBody = "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}",
            emailPaymentSubject = "{storeName} — Payment Confirmed for Order {orderNumber}",
            emailPaymentBody = "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}",
            emailEnquirySubject = "Re: [{sku}] {itemTitle}",
            emailEnquiryBody = "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}",
            onSaved = onReset,
        )
    }

    fun printSamplePackingSlip() {
        scope.launch {
            val sampleData = OrderSlipData(
                storeName = uiState.value.packingSlipHeader,
                storeTagline = uiState.value.packingSlipTagline,
                sellerPostalAddress = uiState.value.shippingLabelReturnAddress,
                sellerPaymentInstructions = uiState.value.packingSlipInstructions,
                packingSlipFooterNote = uiState.value.packingSlipFooterNote,
                returnAddressEnabled = uiState.value.shippingLabelReturnEnabled,
                shippingLabelFooterNote = uiState.value.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = uiState.value.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = uiState.value.packingSlipRemittanceForHoldsOnly,
                showTaxOnSlip = uiState.value.packingSlipShowTax,
                reservationId = "res_sample_001",
                date = "2026-11-08",
                sku = "COIN-1001",
                specimenTitle = "Great Britain 1902 Edward VII Crown",
                agreedPrice = 45.00,
                postageAmount = 2.95,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerEmail = "arthur.pendelton@example.co.uk",
                buyerPostalAddress = "Arthur Pendelton\n42 High Street\nWinchester, Hampshire\nSO23 9BL\nUnited Kingdom",
                paymentMethod = "CHEQUE",
                paymentReference = "ORD-2026-0001",
                holdExpiresAt = "2026-11-22",
                lineItems = listOf(
                    OrderSlipLineItem("COIN-1001", "Great Britain 1902 Edward VII Crown", 45.00),
                    OrderSlipLineItem("COIN-1045", "Canada 1967 Centennial Silver Dollar (Goose)", 18.50),
                ),
                orderRef = "ORD-2026-0001",
                isPaid = false,
                deliveryMethod = "Royal Mail Signed For (UK only)",
            )
            val printerSetting = uiState.value.documentPrinter
            val isDirect = uiState.value.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printDocumentPdf(sampleData, printerSetting, isDirect)
        }
    }

    fun printSampleShippingLabel() {
        scope.launch {
            val sampleData = OrderSlipData(
                storeName = uiState.value.shippingLabelReturnName,
                storeTagline = uiState.value.packingSlipTagline,
                sellerPostalAddress = uiState.value.shippingLabelReturnAddress,
                sellerPaymentInstructions = uiState.value.packingSlipInstructions,
                packingSlipFooterNote = uiState.value.packingSlipFooterNote,
                returnAddressEnabled = uiState.value.shippingLabelReturnEnabled,
                shippingLabelFooterNote = uiState.value.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = uiState.value.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = uiState.value.packingSlipRemittanceForHoldsOnly,
                reservationId = "res_sample_001",
                date = "2026-11-08",
                sku = "COIN-1001",
                specimenTitle = "Great Britain 1902 Edward VII Crown",
                agreedPrice = 45.00,
                postageAmount = 2.95,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerEmail = "arthur.pendelton@example.co.uk",
                buyerPostalAddress = "Arthur Pendelton\n42 High Street\nWinchester, Hampshire\nSO23 9BL\nUnited Kingdom",
                paymentMethod = "PAYPAL",
                paymentReference = "ORD-2026-0001",
                holdExpiresAt = "2026-11-22",
                lineItems = listOf(
                    OrderSlipLineItem("COIN-1001", "Great Britain 1902 Edward VII Crown", 45.00),
                    OrderSlipLineItem("COIN-1045", "Canada 1967 Centennial Silver Dollar (Goose)", 18.50),
                ),
                orderRef = "ORD-2026-0001",
                isPaid = true,
                deliveryMethod = "Royal Mail 1st Class (UK only)",
            )
            val printerSetting = uiState.value.labelPrinter
            val isDirect = uiState.value.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printShippingLabel(sampleData, printerSetting, isDirect)
        }
    }
}
