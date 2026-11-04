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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

@Composable
fun InventoryDetailsDialog(
    item: WarehouseItemSummary,
    onPublish: (WarehouseItemSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    val scrollState = rememberScrollState()

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .width(680.dp)
                .heightIn(max = 680.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge),
            ) {
                // Header with title and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Inventory2,
                                contentDescription = null,
                                tint = OmnixNavy,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                            Text(
                                text = "Omnix Warehouse Record",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OmnixNavy,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = item.title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }

                // Badges row
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall), verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(label = item.status, containerColor = OmnixNavy.copy(alpha = 0.1f), contentColor = OmnixNavy)
                    if (item.categoryName != null) {
                        StatusBadge(label = item.categoryName, containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (item.countryName != null) {
                        StatusBadge(label = item.countryName, containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val ch = item.targetChannel ?: "EBAY"
                    StatusBadge(
                        label = "Channel: ${if (ch == "EBAY") "eBay" else "Direct"}",
                        containerColor = if (ch == "EBAY") OmnixNavy.copy(alpha = 0.15f) else Color(0xFFE8F5E9),
                        contentColor = if (ch == "EBAY") OmnixNavy else Color(0xFF2E7D32),
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingMedium))

                // Scrollable details body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                ) {
                    // 1. Item Specifications (Category-Agnostic)
                    val specTitle = if (!item.categoryName.isNullOrBlank()) "${item.categoryName} Specifications" else "Item Specifications"
                    DetailSection(title = specTitle) {
                        if (!item.countryName.isNullOrBlank() || !item.countryCode.isNullOrBlank()) {
                            DetailRow("Country / Origin", item.countryName ?: item.countryCode ?: "—")
                        }
                        if (!item.categoryName.isNullOrBlank() || !item.categoryCode.isNullOrBlank()) {
                            DetailRow("Category", item.categoryName ?: item.categoryCode ?: "—")
                        }
                        if (item.issueYear != null) {
                            DetailRow("Year / Period", item.issueYear.toString())
                        }
                        if (!item.faceValue.isNullOrBlank() || !item.faceValueInscription.isNullOrBlank()) {
                            DetailRow("Face Value / Denomination", item.faceValue ?: item.faceValueInscription ?: "—")
                        }
                        if (!item.section.isNullOrBlank()) {
                            DetailRow("Section / Series", item.section)
                        }
                        if (!item.set.isNullOrBlank()) {
                            DetailRow("Set", item.set)
                        }
                        if (!item.theme.isNullOrBlank()) {
                            DetailRow("Theme / Subject", item.theme)
                        }
                        if (!item.additionalText.isNullOrBlank()) {
                            DetailRow("Additional Description", item.additionalText)
                        }
                    }

                    // 2. Condition & Grading
                    DetailSection(title = "Condition & Grading") {
                        val gradeCode = item.conditionCode ?: item.details["Grade"] ?: "—"
                        DetailRow("Grade Code", gradeCode)
                        if (!item.conditionName.isNullOrBlank()) {
                            DetailRow("Grade Description", item.conditionName)
                        }
                        if (!item.certificationService.isNullOrBlank() || !item.certificationNumber.isNullOrBlank()) {
                            val cert = listOfNotNull(item.certificationService, item.certificationGrade, item.certificationNumber?.let { "#$it" }).joinToString(" ")
                            DetailRow("Third-Party Certification", cert)
                        }
                    }

                    // 3. Inventory & Valuation
                    DetailSection(title = "Valuation & Acquisition") {
                        DetailRow("Asking Price", item.askingPrice?.let { "£$it" } ?: "Not set")
                        if (item.purchasePrice != null) {
                            DetailRow("Purchase Cost", "£${item.purchasePrice}")
                        }
                        if (!item.acquisitionDate.isNullOrBlank()) {
                            DetailRow("Acquisition Date", item.acquisitionDate.take(10))
                        }
                        if (!item.acquiredFrom.isNullOrBlank()) {
                            DetailRow("Acquired From", item.acquiredFrom)
                        }
                        if (!item.storageLocation.isNullOrBlank()) {
                            DetailRow("Storage Location", item.storageLocation)
                        }
                    }

                    // 4. Extended Details & Catalog Metadata
                    val filteredDetails = item.details.filterKeys {
                        it !in setOf("sold_price", "buyer_email", "Grade", "Status", "Price", "Images")
                    }
                    if (filteredDetails.isNotEmpty()) {
                        val attrTitle = if (!item.categoryName.isNullOrBlank()) "${item.categoryName} Attributes" else "Catalog Attributes"
                        DetailSection(title = attrTitle) {
                            filteredDetails.forEach { (key, value) ->
                                DetailRow(key, value)
                            }
                        }
                    }

                    // 5. Notes & Provenance
                    val notes = item.sellerNotes ?: item.details["Notes"]
                    if (!notes.isNullOrBlank()) {
                        DetailSection(title = "Provenance & Notes") {
                            Text(
                                text = notes,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(Dimens.paddingSmall),
                            )
                        }
                    }

                    // 6. Database Tracing Identifiers
                    DetailSection(title = "Omnix Database Identifiers") {
                        DetailRow("Inventory Item ID", item.inventoryItemId)
                        if (!item.referenceItemId.isNullOrBlank()) {
                            DetailRow("Reference Item ID", item.referenceItemId)
                        }
                        if (!item.sku.isNullOrBlank()) {
                            DetailRow("Assigned SKU", item.sku)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingMedium))

                // Bottom actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Close")
                    }

                    Button(
                        onClick = {
                            onDismiss()
                            onPublish(item)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Icon(Icons.Outlined.Publish, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                        Text("Publish to ${if ((item.targetChannel ?: "EBAY") == "EBAY") "eBay" else "Direct"}")
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor,
        )
    }
}

@Composable
private fun DetailSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(Dimens.paddingSmall),
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = OmnixNavy,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        content()
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1.4f),
        )
    }
}
