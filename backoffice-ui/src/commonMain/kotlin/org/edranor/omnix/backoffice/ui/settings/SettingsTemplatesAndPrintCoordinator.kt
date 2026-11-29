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

package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.updateStorefrontConfigSnapshot
import org.edranor.omnix.backoffice.ui.printing.DocumentPrintRouter

internal class SettingsTemplatesAndPrintCoordinator(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter?,
    private val capabilities: ClientCapabilities,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PrintersAndTemplatesState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
) {
    private val printRouter = DocumentPrintRouter(
        engine = engine,
        documentPrinter = documentPrinter,
        capabilities = capabilities,
    )

    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
        printTarget: PrintTarget = state.value.printTarget,
    ) {
        scope.launch {
            val effectiveTarget = PrintTarget.resolveEffective(
                savedSetting = printTarget.settingValue,
                isRemoteEngine = capabilities.isRemoteEngine,
                daemonPrinters = state.value.daemonPrinters,
            )
            engine.setSetting(BackofficeSettingKeys.PRINTER_DOCUMENT, documentPrinter)
            engine.setSetting(BackofficeSettingKeys.PRINTER_LABEL, labelPrinter)
            engine.setSetting(BackofficeSettingKeys.PRINTER_INVOICE, invoicePrinter)
            engine.setSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE, outputMode)
            engine.setSetting(BackofficeSettingKeys.PRINT_TARGET, effectiveTarget.settingValue)
            state.update {
                it.copy(
                    documentPrinter = documentPrinter,
                    labelPrinter = labelPrinter,
                    printerInvoice = invoicePrinter,
                    printOutputMode = outputMode,
                    printTarget = effectiveTarget,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Printer configuration saved successfully.",
                isError = false,
            )
        }
    }

    fun saveInvoiceSettings(params: SaveInvoiceSettingsParams) {
        val dueDays = params.dueDaysText.toIntOrNull() ?: 7
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.INVOICE_PREFIX, params.prefix.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, dueDays.toString())
            engine.setSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER, params.vatNumber.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_BANK_NAME, params.bankName.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME, params.accountName.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE, params.sortCode.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER, params.accountNumber.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN, params.iban.trim())
            engine.setSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE, params.footerNote.trim())

            state.update {
                it.copy(
                    invoicePrefix = params.prefix.trim(),
                    invoiceDueDays = dueDays,
                    invoiceVatNumber = params.vatNumber.trim(),
                    invoiceBankName = params.bankName.trim(),
                    invoiceBankAccountName = params.accountName.trim(),
                    invoiceBankSortCode = params.sortCode.trim(),
                    invoiceBankAccountNumber = params.accountNumber.trim(),
                    invoiceBankIban = params.iban.trim(),
                    invoiceFooterNote = params.footerNote.trim(),
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Customer invoicing options successfully saved.",
                isError = false,
            )
        }
    }

    fun testPrintInvoice(
        printerNameOverride: String? = null,
        outputModeOverride: String? = null,
        printTargetOverride: PrintTarget? = null,
    ) {
        scope.launch {
            state.update { it.copy(isTestingPrinter = true) }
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
            val printerSetting = printerNameOverride?.takeIf { it.isNotBlank() }
                ?: current.printerInvoice.takeIf { it != "SYSTEM_DEFAULT" }
                ?: current.documentPrinter
            val isDirect = (outputModeOverride ?: current.printOutputMode).equals("DIRECT", ignoreCase = true)
            val outcome = printRouter.printInvoice(
                orderData = sampleData,
                printerName = printerSetting,
                directPrint = isDirect,
                printTargetOverride = printTargetOverride,
            )
            state.update { it.copy(isTestingPrinter = false) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (outcome.ok) {
                    if (outcome.target == PrintTarget.DAEMON_HOST) {
                        "Sample commercial invoice spooled on BackOffice Host Service."
                    } else {
                        "Sample commercial invoice generated & opened."
                    }
                } else {
                    "Could not generate sample invoice PDF."
                },
                isError = !outcome.ok,
            )
        }
    }

    fun testPrint(
        printerName: String,
        isLabel: Boolean,
        outputModeOverride: String? = null,
        printTargetOverride: PrintTarget? = null,
    ) {
        scope.launch {
            state.update { it.copy(isTestingPrinter = true) }
            val isDirect = (outputModeOverride ?: state.value.printOutputMode).equals("DIRECT", ignoreCase = true)
            val outcome = printRouter.printTestPage(
                printerName = printerName,
                labelMode = isLabel,
                directPrint = isDirect,
                printTargetOverride = printTargetOverride,
            )
            state.update { it.copy(isTestingPrinter = false) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (outcome.ok) {
                    val hostSuffix = if (outcome.target == PrintTarget.DAEMON_HOST) " on BackOffice Host Service" else ""
                    "Test ${if (isLabel) "label" else "document"} pattern successfully generated for '$printerName'$hostSuffix."
                } else {
                    "Could not generate or send test print to '$printerName'."
                },
                isError = !outcome.ok,
            )
        }
    }

    fun saveTemplateSettings(
        params: SaveTemplateSettingsParams,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, params.shippingLabelReturnEnabled.toString())
            engine.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME, params.shippingLabelReturnName.trim())
            engine.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS, params.shippingLabelReturnAddress.trim())
            engine.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE, params.shippingLabelFooterNote.trim())
            engine.setSetting(BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, params.shippingLabelPrintOrderRef.toString())

            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER, params.packingSlipHeader.trim())
            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_TAGLINE, params.packingSlipTagline.trim())
            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS, params.packingSlipInstructions.trim())
            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE, params.packingSlipFooterNote.trim())
            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, params.packingSlipRemittanceForHoldsOnly.toString())
            engine.setSetting(BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, params.packingSlipShowTax.toString())

            if (params.shippingLabelReturnAddress.isNotBlank()) {
                engine.setSetting(BackofficeSettingKeys.SELLER_POSTAL_ADDRESS, params.shippingLabelReturnAddress.trim())
            }
            if (params.packingSlipInstructions.isNotBlank()) {
                engine.setSetting(BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS, params.packingSlipInstructions.trim())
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
            engine.saveEmailTemplatesConfig(templates)
            val localUpdated = engine.updateStorefrontConfigSnapshot { current ->
                current.copy(emailTemplates = templates)
            }

            val sfUrl = connectivityState.value.storefrontUrl
            val sfToken = connectivityState.value.storefrontToken
            var remoteWarning: String? = null
            if (sfUrl.isNotBlank() && sfToken.isNotBlank()) {
                try {
                    val payloadToPush = if (engine.isStorefrontConfigDirty()) {
                        localUpdated
                    } else {
                        val cfgRes = engine.getStorefrontConfig(sfUrl, sfToken)
                        if (cfgRes.isSuccess) {
                            cfgRes.getOrThrow().copy(emailTemplates = templates)
                        } else {
                            remoteWarning = cfgRes.exceptionOrNull()?.message
                            null
                        }
                    }
                    if (payloadToPush != null) {
                        val updRes = engine.updateStorefrontConfig(sfUrl, sfToken, payloadToPush)
                        if (updRes.isSuccess) {
                            engine.saveStorefrontConfigSnapshot(updRes.getOrThrow())
                            engine.setStorefrontConfigDirty(false)
                        } else {
                            engine.setStorefrontConfigDirty(true)
                            remoteWarning = updRes.exceptionOrNull()?.message
                        }
                    } else {
                        engine.setStorefrontConfigDirty(true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    engine.setStorefrontConfigDirty(true)
                    remoteWarning = e.message
                }
            } else {
                engine.setStorefrontConfigDirty(true)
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
            val outcome = printRouter.printOrderSlip(sampleData, printerSetting, isDirect)
            if (!outcome.ok) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Could not generate or print sample packing slip.",
                    isError = true,
                )
            } else if (outcome.target == PrintTarget.DAEMON_HOST) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Sample packing slip spooled on BackOffice Host Service.",
                    isError = false,
                )
            }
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
            val outcome = printRouter.printShippingLabel(sampleData, printerSetting, isDirect)
            if (!outcome.ok) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Could not generate or print sample shipping label.",
                    isError = true,
                )
            } else if (outcome.target == PrintTarget.DAEMON_HOST) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Sample shipping label spooled on BackOffice Host Service.",
                    isError = false,
                )
            }
        }
    }
}
