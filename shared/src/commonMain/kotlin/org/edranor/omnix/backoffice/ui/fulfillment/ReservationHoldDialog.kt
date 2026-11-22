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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
fun ReservationHoldDialog(
    inventoryItemId: String,
    itemTitle: String,
    sku: String,
    initialPrice: Double,
    itemDescription: String? = null,
    sourceInquiry: Storefront_inquiry? = null,
    shippingRateOptions: List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions(),
    onConfirmReservation: (
        holdDurationDays: Int,
        agreedPrice: Double,
        postageAmount: Double,
        paymentMethod: String,
        buyerName: String,
        buyerEmail: String?,
        buyerPostalAddress: String?,
        notes: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    var holdPeriodDays by remember { mutableStateOf(14) }
    var customDaysText by remember { mutableStateOf("") }
    var isCustomDays by remember { mutableStateOf(false) }

    val defaultPostage = shippingRateOptions.firstOrNull()?.amount ?: 1.25
    var agreedPriceText by remember { mutableStateOf(if (initialPrice > 0.0) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(initialPrice) else "0.00") }
    var postageText by remember { mutableStateOf(org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(defaultPostage)) }
    var selectedPaymentMethod by remember { mutableStateOf("CHEQUE") }

    var buyerName by remember { mutableStateOf(sourceInquiry?.sender_name ?: "") }
    var buyerEmail by remember { mutableStateOf(sourceInquiry?.sender_email ?: "") }
    var buyerPostalAddress by remember { mutableStateOf("") }
    var reservationNotes by remember {
        mutableStateOf(
            if (sourceInquiry != null) {
                "Hold from enquiry by ${sourceInquiry.sender_name}"
            } else {
                ""
            },
        )
    }

    var errorMessage by remember { mutableStateOf<String?>(null) }

    val effectiveDays = if (isCustomDays) {
        customDaysText.toIntOrNull() ?: 14
    } else {
        holdPeriodDays
    }

    val totalPayable = (agreedPriceText.toDoubleOrNull() ?: 0.0) + (postageText.toDoubleOrNull() ?: 0.0)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.width(640.dp),
        ) {
            Column(
                modifier = Modifier
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "Place Item on Hold",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Place item on hold for postal payment, cheque, or bank remittance.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Item Summary Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(12.dp),
                ) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = sku.ifBlank { "SKU PENDING" },
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = OmnixNavy,
                            )
                            if (initialPrice > 0.0) {
                                Text(
                                    text = "Asking: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(initialPrice)}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = OmnixNavy,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = itemTitle,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                        )
                        if (!itemDescription.isNullOrBlank() && itemDescription != itemTitle) {
                            Text(
                                text = itemDescription,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Hold Duration Options
                Text(
                    text = "Hold Expiration Duration",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(7, 14, 30).forEach { days ->
                        val isSelected = !isCustomDays && holdPeriodDays == days
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    isCustomDays = false
                                    holdPeriodDays = days
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = "$days Days",
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }

                    // Custom Days
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCustomDays) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { isCustomDays = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "Custom",
                            color = if (isCustomDays) Color.White else MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = if (isCustomDays) FontWeight.Bold else FontWeight.Normal,
                        )
                    }

                    if (isCustomDays) {
                        OutlinedTextField(
                            value = customDaysText,
                            onValueChange = { customDaysText = it },
                            label = { Text("Days") },
                            modifier = Modifier.width(90.dp).height(50.dp),
                            singleLine = true,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Agreed Price, Postage & Live Total Row
                Text(
                    text = "Postage Rate Presets",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val allPresets = shippingRateOptions.map {
                        "${it.label} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(it.amount)})" to
                            org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(it.amount)
                    } +
                        ("Free (£0.00)" to "0.00")
                    allPresets.chunked(2).forEach { rowPresets ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowPresets.forEach { (label, rateStr) ->
                                val isSelected = postageText.toDoubleOrNull() == rateStr.toDoubleOrNull()
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable { postageText = rateStr }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingSmall))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = agreedPriceText,
                        onValueChange = { agreedPriceText = it },
                        label = { Text("Agreed Price (£)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = postageText,
                        onValueChange = { postageText = it },
                        label = { Text("Postage (£)") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(OmnixNavy.copy(alpha = 0.08f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "Total Payable",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(totalPayable),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = OmnixNavy,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Payment Method Selector
                Text(
                    text = "Expected Payment Method",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        "CHEQUE" to "Cheque",
                        "POSTAL_ORDER" to "Postal Order",
                        "PAYPAL_INVOICE" to "PayPal",
                        "BACS" to "BACS Transfer",
                    ).forEach { (code, label) ->
                        val isSelected = selectedPaymentMethod == code
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { selectedPaymentMethod = code }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Buyer Information (2-Column Name + Email)
                Text(
                    text = "Buyer Contact & Delivery Address",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                ) {
                    OutlinedTextField(
                        value = buyerName,
                        onValueChange = { buyerName = it },
                        label = { Text("Buyer Name *") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = buyerEmail,
                        onValueChange = { buyerEmail = it },
                        label = { Text("Buyer Email") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = buyerPostalAddress,
                    onValueChange = { buyerPostalAddress = it },
                    label = { Text("Buyer Postal Address (for order slip & shipping)") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2,
                )

                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = reservationNotes,
                    onValueChange = { reservationNotes = it },
                    label = { Text("Internal Hold Notes") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2,
                )

                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = errorMessage ?: "",
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.spacingLarge))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                    Button(
                        onClick = {
                            if (buyerName.isBlank()) {
                                errorMessage = "Buyer Name is required."
                                return@Button
                            }
                            val price = agreedPriceText.toDoubleOrNull()
                            if (price == null || price < 0.0) {
                                errorMessage = "Please enter a valid agreed price."
                                return@Button
                            }
                            val postage = postageText.toDoubleOrNull() ?: 0.0

                            errorMessage = null
                            onConfirmReservation(
                                effectiveDays,
                                price,
                                postage,
                                selectedPaymentMethod,
                                buyerName.trim(),
                                buyerEmail.trim().ifBlank { null },
                                buyerPostalAddress.trim().ifBlank { null },
                                reservationNotes.trim().ifBlank { null },
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    ) {
                        Text("Confirm Hold")
                    }
                }
            }
        }
    }
}
