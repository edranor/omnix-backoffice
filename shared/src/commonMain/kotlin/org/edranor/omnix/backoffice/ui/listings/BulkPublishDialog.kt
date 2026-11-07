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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.storefront.domain.JurisdictionPolicy
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

@Composable
fun BulkPublishDialog(
    itemsToPublish: List<WarehouseItemSummary>,
    minEbayItemValue: Double = ChannelPolicy.DEFAULT_MIN_EBAY_VALUE,
    isPublishing: Boolean,
    onConfirmPublish: (channel: String, skipZeroPrice: Boolean, routeBelowThresholdToDirect: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedChannel by remember { mutableStateOf("COUNTRY_DEFAULT") }
    val unpricedItems = remember(itemsToPublish) {
        itemsToPublish.filter { (it.askingPrice ?: it.purchasePrice ?: 0.0) <= 0.0 }
    }
    val belowThresholdItems = remember(itemsToPublish, minEbayItemValue) {
        itemsToPublish.filter {
            val price = it.askingPrice ?: it.purchasePrice ?: 0.0
            minEbayItemValue > 0.0 && price > 0.0 && price + 0.0001 < minEbayItemValue
        }
    }
    var skipUnpriced by remember { mutableStateOf(true) }
    var allowUnpricedPublish by remember { mutableStateOf(false) }
    var routeBelowThresholdToDirect by remember { mutableStateOf(true) }

    val eligibleItems = remember(itemsToPublish, skipUnpriced) {
        if (skipUnpriced) itemsToPublish.filter { (it.askingPrice ?: it.purchasePrice ?: 0.0) > 0.0 }
        else itemsToPublish
    }
    val canProceed = eligibleItems.isNotEmpty() && (!unpricedItems.isNotEmpty() || skipUnpriced || allowUnpricedPublish)

    Dialog(onDismissRequest = { if (!isPublishing) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.width(620.dp),
        ) {
            Column(
                modifier = Modifier.padding(Dimens.paddingLarge),
            ) {
                Text(
                    text = "Publish Items (${itemsToPublish.size} selected)",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Assign sequential SKUs and publish listings to the selected sales channel.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Target Channel Selector
                Text(
                    text = "Sales Channel",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall)) {
                    listOf(
                        "COUNTRY_DEFAULT" to "Country Default (Omnix)",
                        "EBAY" to "eBay",
                        "DIRECT" to "Direct Storefront",
                    ).forEach { (code, label) ->
                        val isSelected = selectedChannel == code
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(enabled = !isPublishing) { selectedChannel = code }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Items list preview
                Text(
                    text = "Items Review",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(Dimens.paddingSmall),
                ) {
                    LazyColumn {
                        items(itemsToPublish) { item ->
                            val itemPrice = item.askingPrice ?: item.purchasePrice ?: 0.0
                            val explicitParam = when {
                                selectedChannel == "COUNTRY_DEFAULT" -> null
                                selectedChannel == "EBAY" &&
                                    routeBelowThresholdToDirect &&
                                    minEbayItemValue > 0.0 &&
                                    itemPrice > 0.0 &&
                                    itemPrice + 0.0001 < minEbayItemValue -> "DIRECT"
                                else -> selectedChannel
                            }
                            val channelRes = ChannelPolicy.resolveForItem(
                                item = item,
                                minEbayItemValue = minEbayItemValue,
                                explicitOverrideParam = explicitParam,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = "${item.categoryCode ?: "ITEM"} • ${item.countryName ?: "Unknown"} • Price: £$itemPrice",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (channelRes.isMarketplaceRestricted && selectedChannel == "EBAY") {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Outlined.Warning,
                                                contentDescription = null,
                                                tint = Color(0xFFE65100),
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Text(
                                                text = "OFAC -> DIRECT",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFE65100),
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(
                                                    when {
                                                        channelRes.isBelowEbayThresholdWarning -> Color(0xFFFFF3E0)
                                                        channelRes.effectiveChannel == "EBAY" -> OmnixNavy.copy(alpha = 0.12f)
                                                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                                    }
                                                )
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = channelRes.displayBadgeLabel,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = when {
                                                    channelRes.isBelowEbayThresholdWarning -> Color(0xFFE65100)
                                                    channelRes.effectiveChannel == "EBAY" -> OmnixNavy
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                        }
                    }
                }

                if (selectedChannel == "EBAY" && belowThresholdItems.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFFFF3E0))
                            .padding(Dimens.paddingSmall),
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Warning, contentDescription = null, tint = Color(0xFFE65100), modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${belowThresholdItems.size} selected items are priced below the £%.2f eBay threshold".format(minEbayItemValue),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE65100),
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = routeBelowThresholdToDirect,
                                    onCheckedChange = { routeBelowThresholdToDirect = it },
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Route items below £%.2f to Direct Storefront (Recommended)".format(minEbayItemValue),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                if (unpricedItems.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFFFF3E0))
                            .padding(Dimens.paddingSmall),
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Warning, contentDescription = null, tint = Color(0xFFE65100), modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${unpricedItems.size} of ${itemsToPublish.size} selected items have no asking price (£0.00)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFE65100),
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = skipUnpriced,
                                    onCheckedChange = { skipUnpriced = it },
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Skip unpriced (£0.00) items (Recommended)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            if (!skipUnpriced) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = allowUnpricedPublish,
                                        onCheckedChange = { allowUnpricedPublish = it },
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "I explicitly acknowledge publishing £0.00 items",
                                        fontSize = 11.sp,
                                        color = Color(0xFFC62828),
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !isPublishing,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Cancel")
                    }

                    Button(
                        onClick = { onConfirmPublish(selectedChannel, skipUnpriced, routeBelowThresholdToDirect) },
                        enabled = !isPublishing && canProceed,
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        if (isPublishing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Publishing...")
                        } else {
                            val buttonText = if (skipUnpriced && unpricedItems.isNotEmpty()) {
                                "Publish ${eligibleItems.size} Priced Items (${unpricedItems.size} skipped)"
                            } else {
                                "Publish All (${eligibleItems.size})"
                            }
                            Text(buttonText)
                        }
                    }
                }
            }
        }
    }
}
