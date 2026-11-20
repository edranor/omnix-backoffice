package org.edranor.omnix.backoffice.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun PrintersHardwareTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    var docPrinter by remember(state.documentPrinter) { mutableStateOf(state.documentPrinter) }
    var lblPrinter by remember(state.labelPrinter) { mutableStateOf(state.labelPrinter) }
    var invPrinter by remember(state.printerInvoice) { mutableStateOf(state.printerInvoice) }
    var outputMode by remember(state.printOutputMode) { mutableStateOf(state.printOutputMode) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "Printer Routing & Hardware Configuration",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = "Configure dedicated printers for delivery notes, customer invoices, remittance order slips, and thermal parcel/cabinet labels.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Printer Options list: detected system printers + standard fallbacks
            val printerOptions = remember(state.availablePrinters) {
                val detected = state.availablePrinters.filter { it.isNotBlank() }
                val defaults = listOf("SYSTEM_DEFAULT", "PDF_VIEWER")
                defaults + detected.filterNot { it in defaults }
            }

            // 1. Output Mode Selection
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Print Output Destination", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Choose whether slips and delivery notes open directly in an external viewer or spool automatically to the physical printer.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "VIEWER" },
                        ) {
                            RadioButton(
                                selected = outputMode == "VIEWER",
                                onClick = { outputMode = "VIEWER" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Preview in Default PDF App (e.g. Evince / Acrobat)", fontSize = 13.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "DIRECT" },
                        ) {
                            RadioButton(
                                selected = outputMode == "DIRECT",
                                onClick = { outputMode = "DIRECT" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Direct to Physical Printer (CUPS / Spooler)", fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 2. Document & Delivery Note Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Document & Delivery Note Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for Order Packing Slips, Remittance Advice, Dispatch Notes, and Stock Audit Reports.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(docPrinter, isLabel = false) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Document Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = docPrinter,
                        options = printerOptions,
                        onSelected = { docPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Customer Commercial Invoice Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Customer Invoice Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Dedicated A4 printer for formal Commercial Invoices with payment remittance details.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrintInvoice() },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Invoice Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = invPrinter,
                        options = printerOptions,
                        onSelected = { invPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4. Label Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Thermal Label Printer (Shipping & Item Labels)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for 4x6\" Postal Mailing Labels, 2x2 Coin / Item Flip Tags, and Storage Bin Barcodes.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(lblPrinter, isLabel = true) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Label Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = lblPrinter,
                        options = printerOptions,
                        onSelected = { lblPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Save Button
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        viewModel.savePrinterSettings(
                            documentPrinter = docPrinter,
                            labelPrinter = lblPrinter,
                            invoicePrinter = invPrinter,
                            outputMode = outputMode,
                        )
                    },
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Printer Settings")
                }
            }
        }
    }
}

@Composable
internal fun PrinterDropdownSelector(
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    val displayLabel = when (selected) {
        "SYSTEM_DEFAULT" -> "System Default Printer"
        "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
        else -> selected
    }

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(0.55f),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayLabel,
                    fontSize = 13.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Medium,
                )
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                val optLabel = when (option) {
                    "SYSTEM_DEFAULT" -> "System Default Printer"
                    "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
                    else -> option
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optLabel,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
internal fun TemplatesLayoutTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    var templateSubTab by remember { mutableStateOf(0) } // 0: Shipping Label, 1: Packing Slip, 2: Invoices, 3: Emails
    var emailTypeIndex by remember { mutableStateOf(0) } // 0: Dispatched, 1: Invoice, 2: Payment, 3: Enquiry

    var returnEnabled by remember(state.shippingLabelReturnEnabled) { mutableStateOf(state.shippingLabelReturnEnabled) }
    var returnName by remember(state.shippingLabelReturnName) { mutableStateOf(state.shippingLabelReturnName) }
    var returnAddress by remember(state.shippingLabelReturnAddress) { mutableStateOf(state.shippingLabelReturnAddress) }
    var labelFooterNote by remember(state.shippingLabelFooterNote) { mutableStateOf(state.shippingLabelFooterNote) }
    var printOrderRef by remember(state.shippingLabelPrintOrderRef) { mutableStateOf(state.shippingLabelPrintOrderRef) }

    var slipHeader by remember(state.packingSlipHeader) { mutableStateOf(state.packingSlipHeader) }
    var slipTagline by remember(state.packingSlipTagline) { mutableStateOf(state.packingSlipTagline) }
    var slipInstructions by remember(state.packingSlipInstructions) { mutableStateOf(state.packingSlipInstructions) }
    var slipFooterNote by remember(state.packingSlipFooterNote) { mutableStateOf(state.packingSlipFooterNote) }
    var remitHoldsOnly by remember(state.packingSlipRemittanceForHoldsOnly) { mutableStateOf(state.packingSlipRemittanceForHoldsOnly) }
    var showTaxOnSlip by remember(state.packingSlipShowTax) { mutableStateOf(state.packingSlipShowTax) }

    var invPrefix by remember(state.invoicePrefix) { mutableStateOf(state.invoicePrefix) }
    var invDueDays by remember(state.invoiceDueDays) { mutableStateOf(state.invoiceDueDays.toString()) }
    var invVatNumber by remember(state.invoiceVatNumber) { mutableStateOf(state.invoiceVatNumber) }
    var invBankName by remember(state.invoiceBankName) { mutableStateOf(state.invoiceBankName) }
    var invAccName by remember(state.invoiceBankAccountName) { mutableStateOf(state.invoiceBankAccountName) }
    var invSortCode by remember(state.invoiceBankSortCode) { mutableStateOf(state.invoiceBankSortCode) }
    var invAccNum by remember(state.invoiceBankAccountNumber) { mutableStateOf(state.invoiceBankAccountNumber) }
    var invIban by remember(state.invoiceBankIban) { mutableStateOf(state.invoiceBankIban) }
    var invFooterNote by remember(state.invoiceFooterNote) { mutableStateOf(state.invoiceFooterNote) }

    var emDispSub by remember(state.emailDispatchedSubject) { mutableStateOf(state.emailDispatchedSubject) }
    var emDispBody by remember(state.emailDispatchedBody) { mutableStateOf(state.emailDispatchedBody) }
    var emInvSub by remember(state.emailInvoiceSubject) { mutableStateOf(state.emailInvoiceSubject) }
    var emInvBody by remember(state.emailInvoiceBody) { mutableStateOf(state.emailInvoiceBody) }
    var emPaySub by remember(state.emailPaymentSubject) { mutableStateOf(state.emailPaymentSubject) }
    var emPayBody by remember(state.emailPaymentBody) { mutableStateOf(state.emailPaymentBody) }
    var emEnqSub by remember(state.emailEnquirySubject) { mutableStateOf(state.emailEnquirySubject) }
    var emEnqBody by remember(state.emailEnquiryBody) { mutableStateOf(state.emailEnquiryBody) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Document, Label, Invoice & Email Templates",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Customise your 4\"×6\" thermal shipping labels, A4 order packing slips, commercial invoices, and buyer transactional email notifications.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            viewModel.resetTemplatesToDefaults {
                                val defaultEmails = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.EMAIL_TEMPLATES
                                returnEnabled = true
                                returnName = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
                                returnAddress = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.RETURN_ADDRESS
                                labelFooterNote = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE
                                printOrderRef = true
                                slipHeader = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME
                                slipTagline = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_TAGLINE
                                slipInstructions = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_INSTRUCTIONS
                                slipFooterNote = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_FOOTER_NOTE
                                remitHoldsOnly = true
                                showTaxOnSlip = false
                                invPrefix = "INV-"
                                invDueDays = "7"
                                invVatNumber = ""
                                invBankName = ""
                                invAccName = ""
                                invSortCode = ""
                                invAccNum = ""
                                invIban = ""
                                invFooterNote = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.INVOICE_FOOTER_NOTE
                                emDispSub = defaultEmails.dispatchedSubject
                                emDispBody = defaultEmails.dispatchedBody
                                emInvSub = defaultEmails.invoiceSubject
                                emInvBody = defaultEmails.invoiceBody
                                emPaySub = defaultEmails.paymentSubject
                                emPayBody = defaultEmails.paymentBody
                                emEnqSub = defaultEmails.enquiryReplySubject
                                emEnqBody = defaultEmails.enquiryReplyBody
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reset to Defaults", fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            viewModel.saveTemplateSettings(
                                shippingLabelReturnEnabled = returnEnabled,
                                shippingLabelReturnName = returnName,
                                shippingLabelReturnAddress = returnAddress,
                                shippingLabelFooterNote = labelFooterNote,
                                shippingLabelPrintOrderRef = printOrderRef,
                                packingSlipHeader = slipHeader,
                                packingSlipTagline = slipTagline,
                                packingSlipInstructions = slipInstructions,
                                packingSlipFooterNote = slipFooterNote,
                                packingSlipRemittanceForHoldsOnly = remitHoldsOnly,
                                packingSlipShowTax = showTaxOnSlip,
                                emailDispatchedSubject = emDispSub,
                                emailDispatchedBody = emDispBody,
                                emailInvoiceSubject = emInvSub,
                                emailInvoiceBody = emInvBody,
                                emailPaymentSubject = emPaySub,
                                emailPaymentBody = emPayBody,
                                emailEnquirySubject = emEnqSub,
                                emailEnquiryBody = emEnqBody,
                            )
                            viewModel.saveInvoiceSettings(
                                prefix = invPrefix,
                                dueDays = invDueDays.toIntOrNull() ?: 7,
                                vatNumber = invVatNumber,
                                bankName = invBankName,
                                accountName = invAccName,
                                sortCode = invSortCode,
                                accountNumber = invAccNum,
                                iban = invIban,
                                footerNote = invFooterNote,
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save All Templates", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Sub-Navigation Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(4.dp),
            ) {
                listOf(
                    Pair("4\" × 6\" Shipping Label", Icons.Outlined.LocalShipping),
                    Pair("A4 Packing Slip & Receipt", Icons.Outlined.Description),
                    Pair("Commercial Invoices", Icons.Outlined.ReceiptLong),
                    Pair("Transactional & Reply Emails", Icons.Outlined.Email),
                ).forEachIndexed { idx, pair ->
                    val isSel = templateSubTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSel) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { templateSubTab = idx }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                pair.second,
                                contentDescription = null,
                                tint = if (isSel) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = pair.first,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 13.sp,
                                color = if (isSel) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Sub-Panel Content
            when (templateSubTab) {
                0 -> {
                    // 4" x 6" Thermal Label Editor
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Return Address Banner", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                            Text("Prints small 'If undelivered, return to:' banner at top of label", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = returnEnabled,
                                            onCheckedChange = { returnEnabled = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }

                                    if (returnEnabled) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        OutlinedTextField(
                                            value = returnName,
                                            onValueChange = { returnName = it },
                                            label = { Text("Sender / Store Business Name") },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedTextField(
                                            value = returnAddress,
                                            onValueChange = { returnAddress = it },
                                            label = { Text("Sender Return Postal Address (Multi-line)") },
                                            modifier = Modifier.fillMaxWidth(),
                                            minLines = 3,
                                            maxLines = 4,
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Label Footer Directives", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = labelFooterNote,
                                        onValueChange = { labelFooterNote = it },
                                        label = { Text("Parcel Handling Advisory Note") },
                                        placeholder = { Text("e.g. FRAGILE — PLEASE DO NOT BEND") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Order Reference & Items Bar", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Prints ORDER REF (ORD-...) and line item count at base", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = printOrderRef,
                                            onCheckedChange = { printOrderRef = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            OutlinedButton(
                                onClick = { viewModel.printSampleShippingLabel() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Print Test Label with Current Settings")
                            }
                        }

                        // Right: Live Visual Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live 4\" × 6\" Label Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    if (returnEnabled) {
                                        Text("If undelivered, return to: ${returnName.ifBlank { org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME }}", fontSize = 9.sp, color = Color.DarkGray, fontWeight = FontWeight.Medium)
                                        val retLines = returnAddress.lines().filter { it.isNotBlank() }
                                        Text(retLines.joinToString(", ").take(45), fontSize = 8.sp, color = Color.Gray)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        HorizontalDivider(color = Color.LightGray)
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF0F4FA))
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    ) {
                                        Text("Royal Mail 1st Class (UK only)", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text("DELIVER TO:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_NAME, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                                    Text(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_ADDRESS_LINE_1, fontSize = 12.sp, color = Color.Black)
                                    Text(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_ADDRESS_LINE_2, fontSize = 12.sp, color = Color.Black)
                                    Text(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_POSTCODE, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                                    Text(org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_COUNTRY, fontSize = 12.sp, color = Color.Black)

                                    Spacer(modifier = Modifier.height(18.dp))

                                    if (labelFooterNote.isNotBlank()) {
                                        Text(labelFooterNote, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = OmnixNavy)
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }

                                    if (printOrderRef) {
                                        HorizontalDivider(thickness = 1.5.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("ORDER REF: ORD-2026-0272", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Color.Black)
                                        Text("Date: 2026-11-08   |   Items: 10", fontSize = 9.sp, color = Color.DarkGray)
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // A4 Packing Slip & Receipt Editor
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Store Branding & Header", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipHeader,
                                        onValueChange = { slipHeader = it },
                                        label = { Text("Document Header Store Name") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipTagline,
                                        onValueChange = { slipTagline = it },
                                        label = { Text("Store Tagline / Subtitle") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Payment Advice & Remittance Advice", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipInstructions,
                                        onValueChange = { slipInstructions = it },
                                        label = { Text("Payment Instructions for Postal Cheques & Orders") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 4,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    OutlinedTextField(
                                        value = slipFooterNote,
                                        onValueChange = { slipFooterNote = it },
                                        label = { Text("Returns Policy & Inspection Notice") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 3,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Tear-Off Remittance Advice Rule", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Only print tear-off slip for unpaid postal holds (omit for paid orders)", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = remitHoldsOnly,
                                            onCheckedChange = { remitHoldsOnly = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Show Tax / VAT Line on Packing Slip", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Omitted by default for collector sales; enable only if required", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = showTaxOnSlip,
                                            onCheckedChange = { showTaxOnSlip = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            OutlinedButton(
                                onClick = { viewModel.printSamplePackingSlip() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Print Test Packing Slip with Current Settings")
                            }
                        }

                        // Right: Live Visual Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live A4 Packing Slip Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(slipHeader.ifBlank { org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                                    if (slipTagline.isNotBlank()) {
                                        Text(slipTagline, fontSize = 10.sp, color = Color.Gray)
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider()
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text("INVOICE / DISPATCH TO:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                            Text("Arthur Pendelton", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            Text("42 High Street, Winchester", fontSize = 10.sp)
                                            Text("SO23 9BL, United Kingdom", fontSize = 10.sp)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("ORDER REF: ORD-2026-0001", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                            Text("Date: 2026-11-08", fontSize = 10.sp, color = Color.DarkGray)
                                            Text("Status: PAID (PayPal)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32))
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF8FAFD))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Text("DISPATCH & FULFILLMENT INFORMATION:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                                            Text("Payment received via PayPal. Dispatched via Royal Mail 1st Class.", fontSize = 9.sp, color = Color.DarkGray)
                                            Text(slipFooterNote, fontSize = 9.sp, color = Color.DarkGray)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Thank you for your order with ${slipHeader.ifBlank { org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME }}!", fontWeight = FontWeight.Bold, fontSize = 10.sp, color = OmnixNavy)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Commercial Invoices Configuration & Preview
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Invoice Numbering & Payment Terms", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invPrefix,
                                            onValueChange = { invPrefix = it },
                                            label = { Text("Invoice Prefix") },
                                            placeholder = { Text("INV-") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invDueDays,
                                            onValueChange = { invDueDays = it.filter { ch -> ch.isDigit() } },
                                            label = { Text("Payment Due (Days)") },
                                            placeholder = { Text("7") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = invVatNumber,
                                        onValueChange = { invVatNumber = it },
                                        label = { Text("VAT / Tax Registration Number (Optional)") },
                                        placeholder = { Text("e.g. GB 123 4567 89 or leave blank") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Bank Transfer & Remittance Details", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Text(
                                        "Printed in a prominent remittance box on customer invoices for BACS / wire payments.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invBankName,
                                            onValueChange = { invBankName = it },
                                            label = { Text("Bank Name") },
                                            placeholder = { Text("e.g. Barclays Bank UK") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invAccName,
                                            onValueChange = { invAccName = it },
                                            label = { Text("Account Beneficiary Name") },
                                            placeholder = { Text("e.g. Your Store Name Ltd") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invSortCode,
                                            onValueChange = { invSortCode = it },
                                            label = { Text("Sort Code") },
                                            placeholder = { Text("20-00-00") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invAccNum,
                                            onValueChange = { invAccNum = it },
                                            label = { Text("Account Number") },
                                            placeholder = { Text("12345678") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = invIban,
                                        onValueChange = { invIban = it },
                                        label = { Text("IBAN / BIC / Swift Code (Optional for Overseas)") },
                                        placeholder = { Text("e.g. GB29 BARC 2000 0012 3456 78") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Invoice Terms & Footer Policy", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = invFooterNote,
                                        onValueChange = { invFooterNote = it },
                                        label = { Text("Invoice Footer / Payment Terms Notice") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 4,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { viewModel.testPrintInvoice() },
                                    modifier = Modifier.weight(1f),
                                    enabled = !state.isTestingPrinter,
                                ) {
                                    Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Preview Sample Invoice PDF")
                                }
                                Button(
                                    onClick = {
                                        viewModel.saveInvoiceSettings(
                                            prefix = invPrefix,
                                            dueDays = invDueDays.toIntOrNull() ?: 7,
                                            vatNumber = invVatNumber,
                                            bankName = invBankName,
                                            accountName = invAccName,
                                            sortCode = invSortCode,
                                            accountNumber = invAccNum,
                                            iban = invIban,
                                            footerNote = invFooterNote,
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                                ) {
                                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save Invoice Settings")
                                }
                            }
                        }

                        // Right: Live Visual Invoice Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live A4 Commercial Invoice Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text(slipHeader.ifBlank { org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                                            if (slipTagline.isNotBlank()) {
                                                Text(slipTagline, fontSize = 10.sp, color = Color.Gray)
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("COMMERCIAL INVOICE", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = OmnixNavy)
                                            Text("Invoice No: ${invPrefix.ifBlank { "INV-" }}SAMPLE-1001", fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
                                            Text("Date: 2026-11-12", fontSize = 9.sp, color = Color.DarkGray)
                                            val dueText = "Due in ${invDueDays.ifBlank { "7" }} days"
                                            Text("Terms: $dueText", fontSize = 9.sp, color = Color(0xFFC62828), fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider()
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text("INVOICE TO (BUYER):", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                            Text("Arthur Pendelton", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            Text("10 Downing Street, London", fontSize = 10.sp)
                                            Text("SW1A 2AA, United Kingdom", fontSize = 10.sp)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            if (invVatNumber.isNotBlank()) {
                                                Text("VAT Reg: $invVatNumber", fontSize = 9.sp, color = Color.DarkGray)
                                            }
                                            Text("Payment: Direct Bank Transfer / BACS", fontSize = 9.sp, color = Color.DarkGray)
                                            Text("Status: UNPAID", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFC62828))
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Line items preview
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF1F5F9))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("1887 Victoria Double Florin Roman I", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                                Text("£150.00", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Postage & Packing (Royal Mail Tracked)", fontSize = 9.sp, color = Color.Gray)
                                                Text("£4.50", fontSize = 9.sp, color = Color.Gray)
                                            }
                                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("TOTAL DUE:", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = OmnixNavy)
                                                Text("£154.50", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = OmnixNavy)
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Remittance box preview
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFEFF6FF))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Text("REMITTANCE & BANK DETAILS FOR PAYMENT:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                                            if (invBankName.isNotBlank()) Text("Bank: $invBankName", fontSize = 9.sp)
                                            if (invAccName.isNotBlank()) Text("Account Name: $invAccName", fontSize = 9.sp)
                                            if (invSortCode.isNotBlank()) Text("Sort Code: $invSortCode", fontSize = 9.sp)
                                            if (invAccNum.isNotBlank()) Text("Account No: $invAccNum", fontSize = 9.sp)
                                            if (invIban.isNotBlank()) Text("IBAN: $invIban", fontSize = 9.sp)
                                            Text("Payment Reference: ${invPrefix.ifBlank { "INV-" }}SAMPLE-1001", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                                        }
                                    }

                                    if (invFooterNote.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(invFooterNote, fontSize = 9.sp, color = Color.DarkGray)
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Transactional & Reply Emails Editor
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(3.dp),
                        ) {
                            listOf(
                                "Order Dispatched",
                                "Invoice / Hold Placed",
                                "Payment Confirmed",
                                "Enquiry Quick Reply",
                            ).forEachIndexed { idx, label ->
                                val isSel = emailTypeIndex == idx
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isSel) OmnixNavy else Color.Transparent)
                                        .clickable { emailTypeIndex = idx }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Placeholder pills
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Available Dynamic Placeholders:", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(
                                        "{customerName}",
                                        "{orderNumber}",
                                        "{storeName}",
                                        "{shippingMethod}",
                                        "{trackingInfo}",
                                        "{totalAmount}",
                                        "{taxAmount}",
                                        "{taxLabel}",
                                        "{paymentMethod}",
                                        "{shippingAddress}",
                                        "{itemCount}",
                                        "{sku}",
                                        "{itemTitle}",
                                    ).forEach { tag ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(tag, fontSize = 10.sp, color = OmnixNavy, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        val curSubject = when (emailTypeIndex) {
                            0 -> emDispSub
                            1 -> emInvSub
                            2 -> emPaySub
                            else -> emEnqSub
                        }
                        val curBody = when (emailTypeIndex) {
                            0 -> emDispBody
                            1 -> emInvBody
                            2 -> emPayBody
                            else -> emEnqBody
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            // Left: Editors
                            Column(modifier = Modifier.weight(1.1f)) {
                                OutlinedTextField(
                                    value = curSubject,
                                    onValueChange = { updated ->
                                        when (emailTypeIndex) {
                                            0 -> emDispSub = updated
                                            1 -> emInvSub = updated
                                            2 -> emPaySub = updated
                                            else -> emEnqSub = updated
                                        }
                                    },
                                    label = { Text("Email Subject Line") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                OutlinedTextField(
                                    value = curBody,
                                    onValueChange = { updated ->
                                        when (emailTypeIndex) {
                                            0 -> emDispBody = updated
                                            1 -> emInvBody = updated
                                            2 -> emPayBody = updated
                                            else -> emEnqBody = updated
                                        }
                                    },
                                    label = { Text("Email Message Body") },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 8,
                                    maxLines = 12,
                                )
                            }

                            // Right: Simulated Rendered Preview
                            Column(modifier = Modifier.weight(0.9f)) {
                                Text("Rendered Email Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                Spacer(modifier = Modifier.height(8.dp))

                                val sampleStore = slipHeader.ifBlank { org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME }
                                val previewSubject = curSubject
                                    .replace("{storeName}", sampleStore)
                                    .replace("{orderNumber}", "ORD-2026-0272")
                                    .replace("{customerName}", org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_NAME)
                                    .replace("{sku}", "COIN-17060")
                                    .replace("{itemTitle}", "Czech 1991 Slovak Fed Rep 1 Koruna")

                                val previewBody = curBody
                                    .replace("{storeName}", sampleStore)
                                    .replace("{orderNumber}", "ORD-2026-0272")
                                    .replace("{customerName}", org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_NAME)
                                    .replace("{shippingMethod}", "Royal Mail 1st Class (UK only)")
                                    .replace("{trackingInfo}", "\nTracking Reference: RM123456789GB\n")
                                    .replace("{totalAmount}", "3.95")
                                    .replace("{paymentMethod}", "PayPal")
                                    .replace("{shippingAddress}", "${org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_NAME}\n${org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SAMPLE_BUYER_ADDRESS}")
                                    .replace("{itemCount}", "10")
                                    .replace("{sku}", "COIN-17060")
                                    .replace("{itemTitle}", "Czech 1991 Slovak Fed Rep 1 Koruna")

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Subject: $previewSubject", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = OmnixNavy)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        HorizontalDivider()
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = previewBody,
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp,
                                            color = Color(0xFF212121),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
