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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Print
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun CommercialInvoiceTemplatePanel(
    slipHeader: String,
    slipTagline: String,
    draft: SaveInvoiceSettingsParams,
    onDraftChange: (SaveInvoiceSettingsParams) -> Unit,
    isTestingPrinter: Boolean,
    onPreviewInvoice: () -> Unit,
    onSaveInvoiceSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(modifier = Modifier.weight(1.1f)) {
            InvoiceNumberingAndTermsCard(draft = draft, onDraftChange = onDraftChange)
            Spacer(modifier = Modifier.height(16.dp))
            InvoiceBankDetailsCard(draft = draft, onDraftChange = onDraftChange)
            Spacer(modifier = Modifier.height(16.dp))
            InvoiceFooterCard(draft = draft, onDraftChange = onDraftChange)
            Spacer(modifier = Modifier.height(16.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onPreviewInvoice,
                    modifier = Modifier.weight(1f),
                    enabled = !isTestingPrinter,
                ) {
                    Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Preview Sample Invoice PDF")
                }
                Button(
                    onClick = onSaveInvoiceSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Invoice Settings")
                }
            }
        }

        Column(modifier = Modifier.weight(0.9f)) {
            InvoiceLivePreviewCard(
                slipHeader = slipHeader,
                slipTagline = slipTagline,
                draft = draft,
            )
        }
    }
}

@Composable
private fun InvoiceNumberingAndTermsCard(
    draft: SaveInvoiceSettingsParams,
    onDraftChange: (SaveInvoiceSettingsParams) -> Unit,
) {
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
                    value = draft.prefix,
                    onValueChange = { onDraftChange(draft.copy(prefix = it)) },
                    label = { Text("Invoice Prefix") },
                    placeholder = { Text("INV-") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.dueDaysText,
                    onValueChange = { onDraftChange(draft.copy(dueDaysText = it.filter(Char::isDigit))) },
                    label = { Text("Payment Due (Days)") },
                    placeholder = { Text("7") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = draft.vatNumber,
                onValueChange = { onDraftChange(draft.copy(vatNumber = it)) },
                label = { Text("VAT / Tax Registration Number (Optional)") },
                placeholder = { Text("e.g. GB 123 4567 89 or leave blank") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

@Composable
private fun InvoiceBankDetailsCard(
    draft: SaveInvoiceSettingsParams,
    onDraftChange: (SaveInvoiceSettingsParams) -> Unit,
) {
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
                    value = draft.bankName,
                    onValueChange = { onDraftChange(draft.copy(bankName = it)) },
                    label = { Text("Bank Name") },
                    placeholder = { Text("e.g. Barclays Bank UK") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.accountName,
                    onValueChange = { onDraftChange(draft.copy(accountName = it)) },
                    label = { Text("Account Beneficiary Name") },
                    placeholder = { Text("e.g. Your Store Name Ltd") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = draft.sortCode,
                    onValueChange = { onDraftChange(draft.copy(sortCode = it)) },
                    label = { Text("Sort Code") },
                    placeholder = { Text("20-00-00") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.accountNumber,
                    onValueChange = { onDraftChange(draft.copy(accountNumber = it)) },
                    label = { Text("Account Number") },
                    placeholder = { Text("12345678") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = draft.iban,
                onValueChange = { onDraftChange(draft.copy(iban = it)) },
                label = { Text("IBAN / BIC / Swift Code (Optional for Overseas)") },
                placeholder = { Text("e.g. GB29 BARC 2000 0012 3456 78") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

@Composable
private fun InvoiceFooterCard(
    draft: SaveInvoiceSettingsParams,
    onDraftChange: (SaveInvoiceSettingsParams) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Invoice Terms & Footer Policy", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = draft.footerNote,
                onValueChange = { onDraftChange(draft.copy(footerNote = it)) },
                label = { Text("Invoice Footer / Payment Terms Notice") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4,
            )
        }
    }
}

@Composable
private fun InvoiceLivePreviewCard(
    slipHeader: String,
    slipTagline: String,
    draft: SaveInvoiceSettingsParams,
) {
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
                    Text(slipHeader.ifBlank { MerchantDefaults.STORE_NAME }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                    if (slipTagline.isNotBlank()) {
                        Text(slipTagline, fontSize = 10.sp, color = Color.Gray)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("COMMERCIAL INVOICE", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = OmnixNavy)
                    Text("Invoice No: ${draft.prefix.ifBlank { "INV-" }}SAMPLE-1001", fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
                    Text("Date: 2026-11-12", fontSize = 9.sp, color = Color.DarkGray)
                    val dueText = "Due in ${draft.dueDaysText.ifBlank { "7" }} days"
                    Text("Terms: $dueText", fontSize = 9.sp, color = OmnixColors.Error, fontWeight = FontWeight.SemiBold)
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
                    if (draft.vatNumber.isNotBlank()) {
                        Text("VAT Reg: ${draft.vatNumber}", fontSize = 9.sp, color = Color.DarkGray)
                    }
                    Text("Payment: Direct Bank Transfer / BACS", fontSize = 9.sp, color = Color.DarkGray)
                    Text("Status: UNPAID", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = OmnixColors.Error)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(OmnixColors.SurfaceSubtle)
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(OmnixColors.InfoContainer)
                    .padding(8.dp),
            ) {
                Column {
                    Text("REMITTANCE & BANK DETAILS FOR PAYMENT:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                    if (draft.bankName.isNotBlank()) Text("Bank: ${draft.bankName}", fontSize = 9.sp)
                    if (draft.accountName.isNotBlank()) Text("Account Name: ${draft.accountName}", fontSize = 9.sp)
                    if (draft.sortCode.isNotBlank()) Text("Sort Code: ${draft.sortCode}", fontSize = 9.sp)
                    if (draft.accountNumber.isNotBlank()) Text("Account No: ${draft.accountNumber}", fontSize = 9.sp)
                    if (draft.iban.isNotBlank()) Text("IBAN: ${draft.iban}", fontSize = 9.sp)
                    Text("Payment Reference: ${draft.prefix.ifBlank { "INV-" }}SAMPLE-1001", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                }
            }

            if (draft.footerNote.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(draft.footerNote, fontSize = 9.sp, color = Color.DarkGray)
            }
        }
    }
}

@Composable
internal fun EmailTemplatesPanel(
    emailTypeIndex: Int,
    onEmailTypeIndexChange: (Int) -> Unit,
    draft: SaveTemplateSettingsParams,
    onDraftChange: (SaveTemplateSettingsParams) -> Unit,
) {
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
                        .clickable { onEmailTypeIndexChange(idx) }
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
                        "{customerName}", "{orderNumber}", "{storeName}", "{shippingMethod}",
                        "{trackingInfo}", "{totalAmount}", "{taxAmount}", "{taxLabel}",
                        "{paymentMethod}", "{shippingAddress}", "{itemCount}", "{sku}", "{itemTitle}",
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
            0 -> draft.emailDispatchedSubject
            1 -> draft.emailInvoiceSubject
            2 -> draft.emailPaymentSubject
            else -> draft.emailEnquirySubject
        }
        val curBody = when (emailTypeIndex) {
            0 -> draft.emailDispatchedBody
            1 -> draft.emailInvoiceBody
            2 -> draft.emailPaymentBody
            else -> draft.emailEnquiryBody
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                OutlinedTextField(
                    value = curSubject,
                    onValueChange = { updated ->
                        onDraftChange(
                            when (emailTypeIndex) {
                                0 -> draft.copy(emailDispatchedSubject = updated)
                                1 -> draft.copy(emailInvoiceSubject = updated)
                                2 -> draft.copy(emailPaymentSubject = updated)
                                else -> draft.copy(emailEnquirySubject = updated)
                            },
                        )
                    },
                    label = { Text("Email Subject Line") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = curBody,
                    onValueChange = { updated ->
                        onDraftChange(
                            when (emailTypeIndex) {
                                0 -> draft.copy(emailDispatchedBody = updated)
                                1 -> draft.copy(emailInvoiceBody = updated)
                                2 -> draft.copy(emailPaymentBody = updated)
                                else -> draft.copy(emailEnquiryBody = updated)
                            },
                        )
                    },
                    label = { Text("Email Message Body") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 8,
                    maxLines = 12,
                )
            }

            Column(modifier = Modifier.weight(0.9f)) {
                Text("Rendered Email Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                Spacer(modifier = Modifier.height(8.dp))

                val sampleStore = draft.packingSlipHeader.ifBlank { MerchantDefaults.STORE_NAME }
                val previewSubject = curSubject
                    .replace("{storeName}", sampleStore)
                    .replace("{orderNumber}", "ORD-2026-0272")
                    .replace("{customerName}", MerchantDefaults.SAMPLE_BUYER_NAME)
                    .replace("{sku}", "COIN-17060")
                    .replace("{itemTitle}", "Czech 1991 Slovak Fed Rep 1 Koruna")

                val previewBody = curBody
                    .replace("{storeName}", sampleStore)
                    .replace("{orderNumber}", "ORD-2026-0272")
                    .replace("{customerName}", MerchantDefaults.SAMPLE_BUYER_NAME)
                    .replace("{shippingMethod}", "Royal Mail 1st Class (UK only)")
                    .replace("{trackingInfo}", "\nTracking Reference: RM123456789GB\n")
                    .replace("{totalAmount}", "3.95")
                    .replace("{paymentMethod}", "PayPal")
                    .replace("{shippingAddress}", "${MerchantDefaults.SAMPLE_BUYER_NAME}\n${MerchantDefaults.SAMPLE_BUYER_ADDRESS}")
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
                            color = OmnixColors.InkDark,
                        )
                    }
                }
            }
        }
    }
}
