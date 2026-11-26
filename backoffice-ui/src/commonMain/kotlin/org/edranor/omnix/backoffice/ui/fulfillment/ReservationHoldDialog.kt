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
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize

internal data class ValidatedReservationHoldForm(
    val agreedPrice: Double,
    val postageAmount: Double,
    val buyerName: String,
    val buyerEmail: String?,
    val buyerPostalAddress: String?,
    val notes: String?,
)

internal fun validateReservationHoldForm(
    buyerName: String,
    agreedPriceText: String,
    postageText: String,
    buyerEmail: String,
    buyerPostalAddress: String,
    reservationNotes: String,
): Pair<ValidatedReservationHoldForm?, String?> {
    if (buyerName.isBlank()) {
        return null to "Buyer Name is required."
    }
    val price = agreedPriceText.toDoubleOrNull()
    if (price == null || price < 0.0) {
        return null to "Please enter a valid agreed price."
    }
    val postage = postageText.toDoubleOrNull() ?: 0.0
    return ValidatedReservationHoldForm(
        agreedPrice = price,
        postageAmount = postage,
        buyerName = buyerName.trim(),
        buyerEmail = buyerEmail.trim().ifBlank { null },
        buyerPostalAddress = buyerPostalAddress.trim().ifBlank { null },
        notes = reservationNotes.trim().ifBlank { null },
    ) to null
}

@Composable
fun ReservationHoldDialog(
    inventoryItemId: String,
    itemTitle: String,
    sku: String,
    initialPrice: Double,
    itemDescription: String? = null,
    sourceInquiry: BackofficeInquiry? = null,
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

    var buyerName by remember { mutableStateOf(sourceInquiry?.senderName ?: "") }
    var buyerEmail by remember { mutableStateOf(sourceInquiry?.senderEmail ?: "") }
    var buyerPostalAddress by remember { mutableStateOf("") }
    var reservationNotes by remember {
        mutableStateOf(
            if (sourceInquiry != null) {
                "Hold from enquiry by ${sourceInquiry.senderName}"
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(modifier = Modifier.omnixDialogSize(maxWidth = 660.dp, maxHeight = 780.dp)) {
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

                ReservationItemSummaryBox(
                    sku = sku,
                    initialPrice = initialPrice,
                    itemTitle = itemTitle,
                    itemDescription = itemDescription,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                HoldDurationSelector(
                    holdPeriodDays = holdPeriodDays,
                    isCustomDays = isCustomDays,
                    customDaysText = customDaysText,
                    onSelectPresetDays = { days ->
                        isCustomDays = false
                        holdPeriodDays = days
                    },
                    onSelectCustom = { isCustomDays = true },
                    onCustomDaysChange = { customDaysText = it },
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                PostageAndPriceSection(
                    shippingRateOptions = shippingRateOptions,
                    agreedPriceText = agreedPriceText,
                    onAgreedPriceChange = { agreedPriceText = it },
                    postageText = postageText,
                    onPostageChange = { postageText = it },
                    totalPayable = totalPayable,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                PaymentMethodSelector(
                    selectedPaymentMethod = selectedPaymentMethod,
                    onSelectPaymentMethod = { selectedPaymentMethod = it },
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                BuyerContactAndNotesSection(
                    buyerName = buyerName,
                    onBuyerNameChange = { buyerName = it },
                    buyerEmail = buyerEmail,
                    onBuyerEmailChange = { buyerEmail = it },
                    buyerPostalAddress = buyerPostalAddress,
                    onBuyerPostalAddressChange = { buyerPostalAddress = it },
                    reservationNotes = reservationNotes,
                    onReservationNotesChange = { reservationNotes = it },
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
                            val (validated, error) = validateReservationHoldForm(
                                buyerName = buyerName,
                                agreedPriceText = agreedPriceText,
                                postageText = postageText,
                                buyerEmail = buyerEmail,
                                buyerPostalAddress = buyerPostalAddress,
                                reservationNotes = reservationNotes,
                            )
                            if (validated == null) {
                                errorMessage = error
                                return@Button
                            }
                            errorMessage = null
                            onConfirmReservation(
                                effectiveDays,
                                validated.agreedPrice,
                                validated.postageAmount,
                                selectedPaymentMethod,
                                validated.buyerName,
                                validated.buyerEmail,
                                validated.buyerPostalAddress,
                                validated.notes,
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

@Composable
private fun ReservationItemSummaryBox(
    sku: String,
    initialPrice: Double,
    itemTitle: String,
    itemDescription: String?,
) {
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
}

@Composable
private fun HoldDurationSelector(
    holdPeriodDays: Int,
    isCustomDays: Boolean,
    customDaysText: String,
    onSelectPresetDays: (Int) -> Unit,
    onSelectCustom: () -> Unit,
    onCustomDaysChange: (String) -> Unit,
) {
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
                    .clickable { onSelectPresetDays(days) }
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

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (isCustomDays) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                .clickable { onSelectCustom() }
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
                onValueChange = onCustomDaysChange,
                label = { Text("Days") },
                modifier = Modifier.width(90.dp).height(50.dp),
                singleLine = true,
            )
        }
    }
}

@Composable
private fun PostageAndPriceSection(
    shippingRateOptions: List<ShippingRateOption>,
    agreedPriceText: String,
    onAgreedPriceChange: (String) -> Unit,
    postageText: String,
    onPostageChange: (String) -> Unit,
    totalPayable: Double,
) {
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
        } + ("Free (£0.00)" to "0.00")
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
                            .clickable { onPostageChange(rateStr) }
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
            onValueChange = onAgreedPriceChange,
            label = { Text("Agreed Price (£)") },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )
        OutlinedTextField(
            value = postageText,
            onValueChange = onPostageChange,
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
}

@Composable
private fun PaymentMethodSelector(
    selectedPaymentMethod: String,
    onSelectPaymentMethod: (String) -> Unit,
) {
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
                    .clickable { onSelectPaymentMethod(code) }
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
}

@Composable
private fun BuyerContactAndNotesSection(
    buyerName: String,
    onBuyerNameChange: (String) -> Unit,
    buyerEmail: String,
    onBuyerEmailChange: (String) -> Unit,
    buyerPostalAddress: String,
    onBuyerPostalAddressChange: (String) -> Unit,
    reservationNotes: String,
    onReservationNotesChange: (String) -> Unit,
) {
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
            onValueChange = onBuyerNameChange,
            label = { Text("Buyer Name *") },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )
        OutlinedTextField(
            value = buyerEmail,
            onValueChange = onBuyerEmailChange,
            label = { Text("Buyer Email") },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = buyerPostalAddress,
        onValueChange = onBuyerPostalAddressChange,
        label = { Text("Buyer Postal Address (for order slip & shipping)") },
        modifier = Modifier.fillMaxWidth(),
        maxLines = 2,
    )

    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = reservationNotes,
        onValueChange = onReservationNotesChange,
        label = { Text("Internal Hold Notes") },
        modifier = Modifier.fillMaxWidth(),
        maxLines = 2,
    )
}
