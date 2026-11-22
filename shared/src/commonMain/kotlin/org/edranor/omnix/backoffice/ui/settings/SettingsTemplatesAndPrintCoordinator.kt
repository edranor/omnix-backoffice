package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem

internal class SettingsTemplatesAndPrintCoordinator(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter?,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PrintersAndTemplatesState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
) {
    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
    ) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.PRINTER_DOCUMENT, documentPrinter)
            repository.setSetting(BackofficeSettingKeys.PRINTER_LABEL, labelPrinter)
            repository.setSetting(BackofficeSettingKeys.PRINTER_INVOICE, invoicePrinter)
            repository.setSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE, outputMode)
            state.update {
                it.copy(
                    documentPrinter = documentPrinter,
                    labelPrinter = labelPrinter,
                    printerInvoice = invoicePrinter,
                    printOutputMode = outputMode,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Printer configuration saved successfully.",
                isError = false,
            )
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
            repository.setSetting(BackofficeSettingKeys.INVOICE_PREFIX, prefix.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, dueDays.toString())
            repository.setSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER, vatNumber.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_BANK_NAME, bankName.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME, accountName.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE, sortCode.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER, accountNumber.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN, iban.trim())
            repository.setSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE, footerNote.trim())

            state.update {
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
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Customer invoicing options successfully saved.",
                isError = false,
            )
        }
    }

    fun testPrintInvoice() {
        scope.launch {
            val current = state.value
            val sampleItems = listOf(
                OrderSlipLineItem(sku = "SAMPLE-INV-1", title = "1887 Victoria Double Florin Roman I", price = 85.00),
                OrderSlipLineItem(sku = "SAMPLE-INV-2", title = "1902 Edward VII Crown VF", price = 65.00),
            )
            val bankDetails = buildString {
                val bName = current.invoiceBankName.takeIf { it.isNotBlank() } ?: "Sample Bank UK"
                val accName = current.invoiceBankAccountName.takeIf { it.isNotBlank() } ?: MerchantDefaults.STORE_NAME
                val sort = current.invoiceBankSortCode.takeIf { it.isNotBlank() } ?: "00-00-00"
                val acc = current.invoiceBankAccountNumber.takeIf { it.isNotBlank() } ?: "00000000"
                append("Bank: $bName  |  Account Name: $accName\n")
                append("Sort Code: $sort  |  Account Number: $acc")
                val iban = current.invoiceBankIban
                if (iban.isNotBlank()) append("  |  IBAN: $iban")
            }
            val todayIso = org.edranor.omnix.backoffice.platform.PlatformTime.currentLocalDateIso()
            val dueIso = org.edranor.omnix.backoffice.platform.PlatformTime.addDaysToLocalDateIso(todayIso, current.invoiceDueDays.toLong())
            val sampleData = OrderSlipData(
                storeName = current.packingSlipHeader.ifBlank { MerchantDefaults.STORE_NAME },
                storeTagline = current.packingSlipTagline,
                sellerPostalAddress = current.shippingLabelReturnAddress,
                reservationId = "sample_inv_001",
                date = todayIso,
                sku = "SAMPLE-INV-1",
                specimenTitle = "1887 Victoria Double Florin Roman I",
                agreedPrice = 150.0,
                postageAmount = 4.50,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerPostalAddress = "10 Downing Street\nLondon\nSW1A 2AA",
                paymentMethod = "INVOICE",
                paymentReference = "SAMPLE-1001",
                holdExpiresAt = dueIso,
                lineItems = sampleItems,
                orderRef = "SAMPLE-1001",
                isPaid = false,
                isInvoice = true,
                invoiceNumber = "${current.invoicePrefix}SAMPLE-1001",
                invoiceDate = todayIso,
                invoiceDueDate = dueIso,
                vatRegistrationNumber = current.invoiceVatNumber.ifBlank { null },
                bankDetails = bankDetails,
                invoiceFooterNote = current.invoiceFooterNote,
            )
            val printerSetting = current.printerInvoice.takeIf { it != "SYSTEM_DEFAULT" }
                ?: current.documentPrinter
            val isDirect = current.printOutputMode == "DIRECT"
            val ok = documentPrinter?.printInvoicePdf(sampleData, printerSetting, isDirect) ?: false
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (ok) "Sample commercial invoice generated & opened." else "Could not generate sample invoice PDF.",
                isError = !ok,
            )
        }
    }

    fun testPrint(printerName: String, isLabel: Boolean) {
        scope.launch {
            state.update { it.copy(isTestingPrinter = true) }
            val ok = documentPrinter?.printTestPage(printerName = printerName, labelMode = isLabel) ?: false
            state.update { it.copy(isTestingPrinter = false) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (ok) {
                    "Test ${if (isLabel) "label" else "document"} pattern successfully generated for '$printerName'."
                } else {
                    "Could not generate or send test print to '$printerName'."
                },
                isError = !ok,
            )
        }
    }

    fun saveTemplateSettings(
        params: SaveTemplateSettingsParams,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, params.shippingLabelReturnEnabled.toString())
            repository.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME, params.shippingLabelReturnName.trim())
            repository.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS, params.shippingLabelReturnAddress.trim())
            repository.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE, params.shippingLabelFooterNote.trim())
            repository.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, params.shippingLabelPrintOrderRef.toString())

            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER, params.packingSlipHeader.trim())
            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_TAGLINE, params.packingSlipTagline.trim())
            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS, params.packingSlipInstructions.trim())
            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE, params.packingSlipFooterNote.trim())
            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, params.packingSlipRemittanceForHoldsOnly.toString())
            repository.setSetting(BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, params.packingSlipShowTax.toString())

            if (params.shippingLabelReturnAddress.isNotBlank()) {
                repository.setSetting(BackofficeSettingKeys.SELLER_POSTAL_ADDRESS, params.shippingLabelReturnAddress.trim())
            }
            if (params.packingSlipInstructions.isNotBlank()) {
                repository.setSetting(BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS, params.packingSlipInstructions.trim())
            }

            val templates = EmailTemplatesConfig(
                dispatchedSubject = params.emailDispatchedSubject.trim(),
                dispatchedBody = params.emailDispatchedBody,
                invoiceSubject = params.emailInvoiceSubject.trim(),
                invoiceBody = params.emailInvoiceBody,
                paymentSubject = params.emailPaymentSubject.trim(),
                paymentBody = params.emailPaymentBody,
                enquiryReplySubject = params.emailEnquirySubject.trim(),
                enquiryReplyBody = params.emailEnquiryBody,
            )
            repository.saveEmailTemplatesConfig(templates)
            val localUpdated = repository.updateStorefrontConfigSnapshot { current ->
                current.copy(emailTemplates = templates)
            }

            val sfUrl = connectivityState.value.storefrontUrl
            val sfToken = connectivityState.value.storefrontToken
            var remoteWarning: String? = null
            if (sfUrl.isNotBlank() && sfToken.isNotBlank()) {
                try {
                    val payloadToPush = if (repository.isStorefrontConfigDirty()) {
                        localUpdated
                    } else {
                        val cfgRes = apiClient.getStorefrontConfig(sfUrl, sfToken)
                        if (cfgRes.isSuccess) {
                            cfgRes.getOrThrow().copy(emailTemplates = templates)
                        } else {
                            remoteWarning = cfgRes.exceptionOrNull()?.message
                            null
                        }
                    }
                    if (payloadToPush != null) {
                        val updRes = apiClient.updateStorefrontConfig(sfUrl, sfToken, payloadToPush)
                        if (updRes.isSuccess) {
                            repository.saveStorefrontConfigSnapshot(updRes.getOrNull() ?: payloadToPush)
                            repository.setStorefrontConfigDirty(false)
                        } else {
                            repository.setStorefrontConfigDirty(true)
                            remoteWarning = updRes.exceptionOrNull()?.message
                        }
                    } else {
                        repository.setStorefrontConfigDirty(true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    repository.setStorefrontConfigDirty(true)
                    remoteWarning = e.message
                }
            } else {
                repository.setStorefrontConfigDirty(true)
            }

            val warnSuffix = remoteWarning?.takeIf { it.isNotBlank() }?.let { " (Storefront sync warning: $it)" }.orEmpty()
            state.update {
                it.copy(
                    shippingLabelReturnEnabled = params.shippingLabelReturnEnabled,
                    shippingLabelReturnName = params.shippingLabelReturnName.trim(),
                    shippingLabelReturnAddress = params.shippingLabelReturnAddress.trim(),
                    shippingLabelFooterNote = params.shippingLabelFooterNote.trim(),
                    shippingLabelPrintOrderRef = params.shippingLabelPrintOrderRef,
                    packingSlipHeader = params.packingSlipHeader.trim(),
                    packingSlipTagline = params.packingSlipTagline.trim(),
                    packingSlipInstructions = params.packingSlipInstructions.trim(),
                    packingSlipFooterNote = params.packingSlipFooterNote.trim(),
                    packingSlipRemittanceForHoldsOnly = params.packingSlipRemittanceForHoldsOnly,
                    packingSlipShowTax = params.packingSlipShowTax,
                    emailDispatchedSubject = params.emailDispatchedSubject.trim(),
                    emailDispatchedBody = params.emailDispatchedBody,
                    emailInvoiceSubject = params.emailInvoiceSubject.trim(),
                    emailInvoiceBody = params.emailInvoiceBody,
                    emailPaymentSubject = params.emailPaymentSubject.trim(),
                    emailPaymentBody = params.emailPaymentBody,
                    emailEnquirySubject = params.emailEnquirySubject.trim(),
                    emailEnquiryBody = params.emailEnquiryBody,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Templates saved and updated successfully.$warnSuffix",
                isError = false,
            )
            onSaved?.invoke()
        }
    }

    @Deprecated("Use saveTemplateSettings(SaveTemplateSettingsParams, onSaved) instead.")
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
    ) = saveTemplateSettings(
        params = SaveTemplateSettingsParams(
            shippingLabelReturnEnabled = shippingLabelReturnEnabled,
            shippingLabelReturnName = shippingLabelReturnName,
            shippingLabelReturnAddress = shippingLabelReturnAddress,
            shippingLabelFooterNote = shippingLabelFooterNote,
            shippingLabelPrintOrderRef = shippingLabelPrintOrderRef,
            packingSlipHeader = packingSlipHeader,
            packingSlipTagline = packingSlipTagline,
            packingSlipInstructions = packingSlipInstructions,
            packingSlipFooterNote = packingSlipFooterNote,
            packingSlipRemittanceForHoldsOnly = packingSlipRemittanceForHoldsOnly,
            packingSlipShowTax = packingSlipShowTax,
            emailDispatchedSubject = emailDispatchedSubject,
            emailDispatchedBody = emailDispatchedBody,
            emailInvoiceSubject = emailInvoiceSubject,
            emailInvoiceBody = emailInvoiceBody,
            emailPaymentSubject = emailPaymentSubject,
            emailPaymentBody = emailPaymentBody,
            emailEnquirySubject = emailEnquirySubject,
            emailEnquiryBody = emailEnquiryBody,
        ),
        onSaved = onSaved,
    )

    fun resetTemplatesToDefaults(onReset: (() -> Unit)? = null) {
        val defaultEmails = MerchantDefaults.EMAIL_TEMPLATES
        saveTemplateSettings(
            SaveTemplateSettingsParams(
                shippingLabelReturnEnabled = true,
                shippingLabelReturnName = MerchantDefaults.STORE_NAME,
                shippingLabelReturnAddress = MerchantDefaults.RETURN_ADDRESS,
                shippingLabelFooterNote = MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE,
                shippingLabelPrintOrderRef = true,
                packingSlipHeader = MerchantDefaults.STORE_NAME,
                packingSlipTagline = MerchantDefaults.STORE_TAGLINE,
                packingSlipInstructions = MerchantDefaults.PACKING_SLIP_INSTRUCTIONS,
                packingSlipFooterNote = MerchantDefaults.PACKING_SLIP_FOOTER_NOTE,
                packingSlipRemittanceForHoldsOnly = true,
                packingSlipShowTax = false,
                emailDispatchedSubject = defaultEmails.dispatchedSubject,
                emailDispatchedBody = defaultEmails.dispatchedBody,
                emailInvoiceSubject = defaultEmails.invoiceSubject,
                emailInvoiceBody = defaultEmails.invoiceBody,
                emailPaymentSubject = defaultEmails.paymentSubject,
                emailPaymentBody = defaultEmails.paymentBody,
                emailEnquirySubject = defaultEmails.enquiryReplySubject,
                emailEnquiryBody = defaultEmails.enquiryReplyBody,
            ),
            onSaved = onReset,
        )
    }

    fun printSamplePackingSlip() {
        scope.launch {
            val current = state.value
            val sampleData = OrderSlipData(
                storeName = current.packingSlipHeader,
                storeTagline = current.packingSlipTagline,
                sellerPostalAddress = current.shippingLabelReturnAddress,
                sellerPaymentInstructions = current.packingSlipInstructions,
                packingSlipFooterNote = current.packingSlipFooterNote,
                returnAddressEnabled = current.shippingLabelReturnEnabled,
                shippingLabelFooterNote = current.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = current.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = current.packingSlipRemittanceForHoldsOnly,
                showTaxOnSlip = current.packingSlipShowTax,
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
            val printerSetting = current.documentPrinter
            val isDirect = current.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printDocumentPdf(sampleData, printerSetting, isDirect)
        }
    }

    fun printSampleShippingLabel() {
        scope.launch {
            val current = state.value
            val sampleData = OrderSlipData(
                storeName = current.shippingLabelReturnName,
                storeTagline = current.packingSlipTagline,
                sellerPostalAddress = current.shippingLabelReturnAddress,
                sellerPaymentInstructions = current.packingSlipInstructions,
                packingSlipFooterNote = current.packingSlipFooterNote,
                returnAddressEnabled = current.shippingLabelReturnEnabled,
                shippingLabelFooterNote = current.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = current.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = current.packingSlipRemittanceForHoldsOnly,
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
            val printerSetting = current.labelPrinter
            val isDirect = current.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printShippingLabel(sampleData, printerSetting, isDirect)
        }
    }
}
