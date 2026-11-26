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

package org.edranor.omnix.backoffice.ui.listings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.PopupProperties
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import org.edranor.omnix.backoffice.warehouse.isCountryInError
import org.edranor.omnix.backoffice.warehouse.isDenominationInError
import org.edranor.omnix.backoffice.warehouse.isPriceInError
import org.edranor.omnix.backoffice.warehouse.isSpecialtySetOrLot
import org.edranor.omnix.backoffice.warehouse.isTitleInError
import org.edranor.omnix.backoffice.warehouse.isYearInError
import org.edranor.omnix.backoffice.warehouse.validationIssues
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
fun ZeroPriceWarningDialog(
    item: WarehouseItemSummary,
    onConfirmPublish: (price: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var priceInput by remember { mutableStateOf("") }
    var allowZeroPrice by remember { mutableStateOf(false) }

    val parsedPrice = priceInput.trim().toDoubleOrNull()
    val canProceed = (parsedPrice != null && parsedPrice > 0.0) || allowZeroPrice

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(modifier = Modifier.omnixDialogSize(maxWidth = 500.dp, maxHeight = 720.dp)) {
            Column(
                modifier = Modifier
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
            ) {
                // Warning Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OmnixColors.WarningContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = OmnixColors.Warning,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                    Column {
                        Text(
                            text = "Unpriced Item Safeguard",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        Text(
                            text = "Item currently has no asking price set (£0.00)",
                            fontSize = 11.sp,
                            color = OmnixColors.Warning,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                Text(
                    text = "You are about to publish \"${item.title}\" to the Direct Storefront. Publishing an item without an asking price can allow buyers to checkout for £0.00.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Price Input Field
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { priceInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Set Asking Price") },
                    prefix = { Text("£", fontWeight = FontWeight.Bold) },
                    placeholder = { Text("0.00") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(Dimens.spacingSmall))

                // Override checkbox
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = allowZeroPrice,
                        onCheckedChange = { allowZeroPrice = it },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "I explicitly intend to publish this item with £0.00 price",
                        fontSize = 11.sp,
                        color = if (allowZeroPrice) OmnixColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (allowZeroPrice) FontWeight.Bold else FontWeight.Normal,
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Cancel")
                    }

                    Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                    Button(
                        onClick = {
                            val finalPrice = parsedPrice?.takeIf { it > 0.0 } ?: 0.0
                            onConfirmPublish(finalPrice)
                        },
                        enabled = canProceed,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (allowZeroPrice && (parsedPrice == null || parsedPrice <= 0.0)) OmnixColors.Error else OmnixNavy
                        ),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            if (parsedPrice != null && parsedPrice > 0.0) "Set Price & Publish (£${parsedPrice})"
                            else "Publish with £0.00"
                        )
                    }
                }
            }
        }
    }
}
