package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.theme.OmnixColors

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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun TemplatesLayoutTab(
    viewModel: SettingsViewModel,
) {
    val state by viewModel.printersAndTemplatesState.collectAsState()
    var templateSubTab by remember { mutableStateOf(0) } // 0: Shipping Label, 1: Packing Slip, 2: Invoices, 3: Emails
    var emailTypeIndex by remember { mutableStateOf(0) } // 0: Dispatched, 1: Invoice, 2: Payment, 3: Enquiry

    var templateDraft by remember(state) { mutableStateOf(state.toTemplateDraft()) }
    var invoiceDraft by remember(state) { mutableStateOf(state.toInvoiceDraft()) }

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
                                val defaultEmails = MerchantDefaults.EMAIL_TEMPLATES
                                templateDraft = SaveTemplateSettingsParams(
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
                                )
                                invoiceDraft = SaveInvoiceSettingsParams(
                                    footerNote = MerchantDefaults.INVOICE_FOOTER_NOTE,
                                )
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reset to Defaults", fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            viewModel.saveTemplateSettings(templateDraft)
                            viewModel.saveInvoiceSettings(
                                prefix = invoiceDraft.prefix,
                                dueDays = invoiceDraft.dueDaysText.toIntOrNull() ?: 7,
                                vatNumber = invoiceDraft.vatNumber,
                                bankName = invoiceDraft.bankName,
                                accountName = invoiceDraft.accountName,
                                sortCode = invoiceDraft.sortCode,
                                accountNumber = invoiceDraft.accountNumber,
                                iban = invoiceDraft.iban,
                                footerNote = invoiceDraft.footerNote,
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
                    Pair("Commercial Invoices", Icons.AutoMirrored.Outlined.ReceiptLong),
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

            when (templateSubTab) {
                0 -> ShippingLabelTemplatePanel(
                    returnEnabled = templateDraft.shippingLabelReturnEnabled,
                    onReturnEnabledChange = { templateDraft = templateDraft.copy(shippingLabelReturnEnabled = it) },
                    returnName = templateDraft.shippingLabelReturnName,
                    onReturnNameChange = { templateDraft = templateDraft.copy(shippingLabelReturnName = it) },
                    returnAddress = templateDraft.shippingLabelReturnAddress,
                    onReturnAddressChange = { templateDraft = templateDraft.copy(shippingLabelReturnAddress = it) },
                    labelFooterNote = templateDraft.shippingLabelFooterNote,
                    onLabelFooterNoteChange = { templateDraft = templateDraft.copy(shippingLabelFooterNote = it) },
                    printOrderRef = templateDraft.shippingLabelPrintOrderRef,
                    onPrintOrderRefChange = { templateDraft = templateDraft.copy(shippingLabelPrintOrderRef = it) },
                    onPrintSample = { viewModel.printSampleShippingLabel() },
                )
                1 -> PackingSlipTemplatePanel(
                    slipHeader = templateDraft.packingSlipHeader,
                    onSlipHeaderChange = { templateDraft = templateDraft.copy(packingSlipHeader = it) },
                    slipTagline = templateDraft.packingSlipTagline,
                    onSlipTaglineChange = { templateDraft = templateDraft.copy(packingSlipTagline = it) },
                    slipInstructions = templateDraft.packingSlipInstructions,
                    onSlipInstructionsChange = { templateDraft = templateDraft.copy(packingSlipInstructions = it) },
                    slipFooterNote = templateDraft.packingSlipFooterNote,
                    onSlipFooterNoteChange = { templateDraft = templateDraft.copy(packingSlipFooterNote = it) },
                    remitHoldsOnly = templateDraft.packingSlipRemittanceForHoldsOnly,
                    onRemitHoldsOnlyChange = { templateDraft = templateDraft.copy(packingSlipRemittanceForHoldsOnly = it) },
                    showTaxOnSlip = templateDraft.packingSlipShowTax,
                    onShowTaxOnSlipChange = { templateDraft = templateDraft.copy(packingSlipShowTax = it) },
                    onPrintSample = { viewModel.printSamplePackingSlip() },
                )
                2 -> CommercialInvoiceTemplatePanel(
                    slipHeader = templateDraft.packingSlipHeader,
                    slipTagline = templateDraft.packingSlipTagline,
                    draft = invoiceDraft,
                    onDraftChange = { invoiceDraft = it },
                    isTestingPrinter = state.isTestingPrinter,
                    onPreviewInvoice = { viewModel.testPrintInvoice() },
                    onSaveInvoiceSettings = {
                        viewModel.saveInvoiceSettings(
                            prefix = invoiceDraft.prefix,
                            dueDays = invoiceDraft.dueDaysText.toIntOrNull() ?: 7,
                            vatNumber = invoiceDraft.vatNumber,
                            bankName = invoiceDraft.bankName,
                            accountName = invoiceDraft.accountName,
                            sortCode = invoiceDraft.sortCode,
                            accountNumber = invoiceDraft.accountNumber,
                            iban = invoiceDraft.iban,
                            footerNote = invoiceDraft.footerNote,
                        )
                    },
                )
                else -> EmailTemplatesPanel(
                    emailTypeIndex = emailTypeIndex,
                    onEmailTypeIndexChange = { emailTypeIndex = it },
                    draft = templateDraft,
                    onDraftChange = { templateDraft = it },
                )
            }
        }
    }
}

@Composable
private fun ShippingLabelTemplatePanel(
    returnEnabled: Boolean,
    onReturnEnabledChange: (Boolean) -> Unit,
    returnName: String,
    onReturnNameChange: (String) -> Unit,
    returnAddress: String,
    onReturnAddressChange: (String) -> Unit,
    labelFooterNote: String,
    onLabelFooterNoteChange: (String) -> Unit,
    printOrderRef: Boolean,
    onPrintOrderRefChange: (Boolean) -> Unit,
    onPrintSample: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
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
                            onCheckedChange = onReturnEnabledChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                        )
                    }

                    if (returnEnabled) {
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = returnName,
                            onValueChange = onReturnNameChange,
                            label = { Text("Sender / Store Business Name") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = returnAddress,
                            onValueChange = onReturnAddressChange,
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
                        onValueChange = onLabelFooterNoteChange,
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
                            onCheckedChange = onPrintOrderRefChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedButton(
                onClick = onPrintSample,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Print Test Label with Current Settings")
            }
        }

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
                        Text("If undelivered, return to: ${returnName.ifBlank { MerchantDefaults.STORE_NAME }}", fontSize = 9.sp, color = Color.DarkGray, fontWeight = FontWeight.Medium)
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
                            .background(OmnixColors.SurfaceMuted)
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                    ) {
                        Text("Royal Mail 1st Class (UK only)", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text("DELIVER TO:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(MerchantDefaults.SAMPLE_BUYER_NAME, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                    Text(MerchantDefaults.SAMPLE_BUYER_ADDRESS_LINE_1, fontSize = 12.sp, color = Color.Black)
                    Text(MerchantDefaults.SAMPLE_BUYER_ADDRESS_LINE_2, fontSize = 12.sp, color = Color.Black)
                    Text(MerchantDefaults.SAMPLE_BUYER_POSTCODE, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                    Text(MerchantDefaults.SAMPLE_BUYER_COUNTRY, fontSize = 12.sp, color = Color.Black)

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

@Composable
private fun PackingSlipTemplatePanel(
    slipHeader: String,
    onSlipHeaderChange: (String) -> Unit,
    slipTagline: String,
    onSlipTaglineChange: (String) -> Unit,
    slipInstructions: String,
    onSlipInstructionsChange: (String) -> Unit,
    slipFooterNote: String,
    onSlipFooterNoteChange: (String) -> Unit,
    remitHoldsOnly: Boolean,
    onRemitHoldsOnlyChange: (Boolean) -> Unit,
    showTaxOnSlip: Boolean,
    onShowTaxOnSlipChange: (Boolean) -> Unit,
    onPrintSample: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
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
                        onValueChange = onSlipHeaderChange,
                        label = { Text("Document Header Store Name") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = slipTagline,
                        onValueChange = onSlipTaglineChange,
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
                        onValueChange = onSlipInstructionsChange,
                        label = { Text("Payment Instructions for Postal Cheques & Orders") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = slipFooterNote,
                        onValueChange = onSlipFooterNoteChange,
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
                            onCheckedChange = onRemitHoldsOnlyChange,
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
                            onCheckedChange = onShowTaxOnSlipChange,
                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedButton(
                onClick = onPrintSample,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Print Test Packing Slip with Current Settings")
            }
        }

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
                    Text(slipHeader.ifBlank { MerchantDefaults.STORE_NAME }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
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
                            Text("Status: PAID (PayPal)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = OmnixColors.Success)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(OmnixColors.SurfaceBackground)
                            .padding(8.dp),
                    ) {
                        Column {
                            Text("DISPATCH & FULFILLMENT INFORMATION:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                            Text("Payment received via PayPal. Dispatched via Royal Mail 1st Class.", fontSize = 9.sp, color = Color.DarkGray)
                            Text(slipFooterNote, fontSize = 9.sp, color = Color.DarkGray)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Thank you for your order with ${slipHeader.ifBlank { MerchantDefaults.STORE_NAME }}!", fontWeight = FontWeight.Bold, fontSize = 10.sp, color = OmnixNavy)
                }
            }
        }
    }
}
