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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.ChannelBadge
import org.edranor.omnix.backoffice.ui.components.StatusBadge

@Composable
fun ListingsManagerScreen(
    viewModel: ListingsViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    var inspectingItem by remember { mutableStateOf<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?>(null) }
    var zeroPriceItem by remember { mutableStateOf<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge),
    ) {
        // Workspace Header with Tab Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Listings",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Manage inventory items, SKUs, and sales channel listings",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Tab Buttons
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(4.dp),
            ) {
                TabButton(
                    title = "Active Listings",
                    count = state.historicalListings.size,
                    isSelected = state.currentTab == ListingsTab.ACTIVE_HISTORICAL,
                    onClick = { viewModel.setTab(ListingsTab.ACTIVE_HISTORICAL) },
                )
                Spacer(modifier = Modifier.width(4.dp))
                TabButton(
                    title = "Exceptions",
                    count = state.exceptionItems.size,
                    isSelected = state.currentTab == ListingsTab.EXCEPTIONS,
                    hasAlert = state.exceptionItems.isNotEmpty(),
                    onClick = { viewModel.setTab(ListingsTab.EXCEPTIONS) },
                )
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Search and Filter Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = { Text("Search by title, SKU, or ID...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.width(360.dp),
            )

            // Status filter chips for Active & Historical tab
            if (state.currentTab == ListingsTab.ACTIVE_HISTORICAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ALL", "ACTIVE", "RESERVED", "SOLD", "ENDED", "ERROR").forEach { status ->
                        val isSelected = state.statusFilter == status
                        FilterChip(
                            label = status,
                            isSelected = isSelected,
                            onClick = { viewModel.setStatusFilter(status) },
                        )
                    }
                }
            } else {
                // Batch Action controls for Exceptions tab
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.selectedItemIds.isNotEmpty()) {
                        Text(
                            text = "${state.selectedItemIds.size} selected",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OmnixNavy,
                        )
                        Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                        Button(
                            onClick = { viewModel.dismissSelectedToOwned() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Dismiss to Owned (${state.selectedItemIds.size})")
                        }
                        Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                        OutlinedButton(
                            onClick = { viewModel.clearSelection() },
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Clear")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { viewModel.selectAllExceptions() },
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Select All Exceptions")
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Content Area Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = Dimens.cardElevation),
        ) {
            if (state.currentTab == ListingsTab.EXCEPTIONS) {
                ExceptionsTable(
                    items = state.exceptionItems.filter {
                        if (state.searchQuery.isBlank()) true else {
                            it.title.contains(state.searchQuery, ignoreCase = true) ||
                                (it.categoryCode ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                it.inventoryItemId.contains(state.searchQuery, ignoreCase = true)
                        }
                    },
                    selectedIds = state.selectedItemIds,
                    onToggleSelect = { viewModel.toggleItemSelection(it) },
                    onRetryPublish = { item ->
                        val price = item.askingPrice ?: item.purchasePrice ?: 0.0
                        if (price <= 0.0) {
                            zeroPriceItem = item
                        } else {
                            viewModel.retryPublish(item)
                        }
                    },
                    onDismissToOwned = { id -> viewModel.dismissToOwned(id) },
                    onInspect = { inspectingItem = it },
                )
            } else {
                HistoricalTable(
                    listings = state.historicalListings.filter {
                        val matchesSearch = if (state.searchQuery.isBlank()) true else {
                            (it.listing_title_override ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                it.sku.contains(state.searchQuery, ignoreCase = true) ||
                                it.inventory_item_id.contains(state.searchQuery, ignoreCase = true)
                        }
                        val matchesStatus = state.statusFilter == "ALL" || it.listing_status.equals(state.statusFilter, ignoreCase = true)
                        matchesSearch && matchesStatus
                    },
                    onMarkSold = { id, price -> viewModel.markSold(id, price) },
                    onMarkReserved = { id -> viewModel.markReserved(id) },
                    onEndListing = { id -> viewModel.endListing(id) },
                )
            }
        }
    }

    if (state.isBulkDialogOpen) {
        val selectedItems = state.exceptionItems.filter { state.selectedItemIds.contains(it.inventoryItemId) }
        BulkPublishDialog(
            itemsToPublish = selectedItems,
            isPublishing = state.isLoading,
            onConfirmPublish = { channel, skipZeroPrice -> viewModel.bulkPublish(channel, skipZeroPrice) },
            onDismiss = { viewModel.setBulkDialogOpen(false) },
        )
    }

    inspectingItem?.let { item ->
        InventoryDetailsDialog(
            item = item,
            onPublish = { toPub ->
                val price = toPub.askingPrice ?: toPub.purchasePrice ?: 0.0
                if (price <= 0.0) {
                    zeroPriceItem = toPub
                } else {
                    viewModel.retryPublish(toPub, newPrice = price, channel = toPub.targetChannel ?: "EBAY")
                }
            },
            onDismiss = { inspectingItem = null },
        )
    }

    zeroPriceItem?.let { item ->
        ZeroPriceWarningDialog(
            item = item,
            onConfirmPublish = { newPrice ->
                viewModel.retryPublish(item, newPrice = newPrice, channel = item.targetChannel ?: "EBAY")
                zeroPriceItem = null
            },
            onDismiss = { zeroPriceItem = null },
        )
    }
}

@Composable
private fun ExceptionsTable(
    items: List<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary>,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onRetryPublish: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onDismissToOwned: (String) -> Unit,
    onInspect: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
) {
    if (items.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(Dimens.paddingLarge),
            ) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF2E7D32),
                    modifier = Modifier.size(48.dp),
                )
                Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                Text(
                    text = "No Validation Exceptions",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "All staged inventory items have passed validation checks and policies.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = Dimens.paddingMedium, vertical = Dimens.paddingSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(modifier = Modifier.width(36.dp))
                Text("Item Description", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(3.2f))
                Text("Issue", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.8f))
                Text("Price", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.9f))
                Text("Channel", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.7f))
                Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2.0f))
            }
            HorizontalDivider()
        }

        items(items) { item ->
            val isSelected = selectedIds.contains(item.inventoryItemId)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.paddingMedium, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect(item.inventoryItemId) },
                    modifier = Modifier.size(36.dp),
                )

                Row(
                    modifier = Modifier
                        .weight(3.2f)
                        .clickable { onInspect(item) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val gradeCode = item.conditionCode?.takeIf { it.isNotBlank() } ?: item.details["Grade"]?.takeIf { it.isNotBlank() }
                    val addText = item.additionalText?.takeIf { it.isNotBlank() } ?: item.section?.takeIf { it.isNotBlank() }
                    val itemDescription = formatItemDescription(item.title, addText, item.issueYear, gradeCode)

                    Text(
                        text = itemDescription,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        Icons.Outlined.Visibility,
                        contentDescription = "View Details",
                        tint = OmnixNavy.copy(alpha = 0.65f),
                        modifier = Modifier.size(15.dp),
                    )
                }

                val issueText = when {
                    item.images.isEmpty() -> "Missing Image(s)"
                    item.askingPrice == null || item.askingPrice <= 0.0 -> "£0.00 Asking Price"
                    !item.sellerNotes.isNullOrBlank() -> item.sellerNotes
                    else -> "Validation Failed"
                }
                Row(
                    modifier = Modifier.weight(1.8f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Warning,
                        contentDescription = null,
                        tint = Color(0xFFE65100),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = issueText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFE65100),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val asking = item.askingPrice ?: item.purchasePrice
                if (asking != null && asking > 0.0) {
                    Text(
                        text = "£${asking}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(0.9f),
                    )
                } else {
                    Text(
                        text = "£0.00",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE65100),
                        modifier = Modifier.weight(0.9f),
                    )
                }

                val channel = item.targetChannel ?: "EBAY"
                Box(modifier = Modifier.weight(0.7f)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (channel == "EBAY") OmnixNavy.copy(alpha = 0.12f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = if (channel == "EBAY") "eBay" else "Direct",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (channel == "EBAY") OmnixNavy else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Row(
                    modifier = Modifier.weight(2.0f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { onRetryPublish(item) },
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("Fix Price & Retry", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = { onDismissToOwned(item.inventoryItemId) },
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color(0xFFC62828))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Dismiss", fontSize = 11.sp, color = Color(0xFFC62828))
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun HistoricalTable(
    listings: List<org.edranor.omnix.backoffice.database.Storefront_listing>,
    onMarkSold: (String, Double?) -> Unit,
    onMarkReserved: (String) -> Unit,
    onEndListing: (String) -> Unit,
) {
    if (listings.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No active or historical listings found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = Dimens.paddingMedium, vertical = Dimens.paddingSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("SKU", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Title", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2f))
                Text("Channel", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Asking Price", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Status", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.8f))
            }
            HorizontalDivider()
        }

        items(listings) { listing ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.paddingMedium, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = listing.sku,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                    modifier = Modifier.weight(1f),
                )

                Column(modifier = Modifier.weight(2f)) {
                    Text(
                        text = listing.listing_title_override ?: "Specimen Listing",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Item ID: ${listing.inventory_item_id}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    ChannelBadge(channel = listing.target_channel)
                }

                Text(
                    text = "£${listing.asking_price ?: 0.0}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )

                Box(modifier = Modifier.weight(1f)) {
                    StatusBadge(status = listing.listing_status)
                }

                Row(
                    modifier = Modifier.weight(1.8f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (listing.listing_status == "ACTIVE") {
                        OutlinedButton(
                            onClick = { onMarkReserved(listing.inventory_item_id) },
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Icon(Icons.Outlined.HourglassBottom, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Hold", fontSize = 11.sp)
                        }

                        Button(
                            onClick = { onMarkSold(listing.inventory_item_id, listing.asking_price) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Sold", fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = { onEndListing(listing.inventory_item_id) },
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.Red)
                        }
                    } else if (listing.listing_status == "RESERVED") {
                        Button(
                            onClick = { onMarkSold(listing.inventory_item_id, listing.asking_price) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text("Paid -> SOLD", fontSize = 11.sp)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun TabButton(
    title: String,
    count: Int,
    isSelected: Boolean,
    hasAlert: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isSelected) OmnixNavy else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (hasAlert && !isSelected) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = Color(0xFFE65100),
                    modifier = Modifier.size(13.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
            }
            Text(
                text = "$title ($count)",
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = when {
                    isSelected -> Color.White
                    hasAlert -> Color(0xFFE65100)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun FilterChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .border(
                1.dp,
                if (isSelected) OmnixNavy else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(16.dp),
            )
            .background(if (isSelected) OmnixNavy.copy(alpha = 0.1f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
            color = if (isSelected) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun formatItemDescription(
    title: String,
    additionalText: String? = null,
    issueYear: Long? = null,
    gradeCode: String? = null,
): String {
    val cleanAddText = additionalText?.trim()?.takeIf { it.isNotBlank() }
    val formattedAddText = if (cleanAddText != null) "[$cleanAddText]" else null
    val formattedGrade = gradeCode?.trim()?.takeIf { it.isNotBlank() }?.let { "Grade:$it" }

    var baseTitle = title.trim()
    if (cleanAddText != null) {
        if (baseTitle.endsWith(" - $cleanAddText")) {
            baseTitle = baseTitle.removeSuffix(" - $cleanAddText").trim()
        } else if (baseTitle.endsWith(" [$cleanAddText]")) {
            baseTitle = baseTitle.removeSuffix(" [$cleanAddText]").trim()
        } else if (baseTitle.endsWith(" $cleanAddText")) {
            baseTitle = baseTitle.removeSuffix(" $cleanAddText").trim()
        }
    }

    val extraParts = listOfNotNull(formattedAddText, formattedGrade)
    val extraStr = if (extraParts.isNotEmpty()) extraParts.joinToString(" ") else null

    if (issueYear != null) {
        val yStr = issueYear.toString()
        if (baseTitle.contains(yStr)) {
            return if (extraStr != null) {
                baseTitle.replaceFirst(yStr, "$yStr $extraStr")
            } else {
                baseTitle
            }
        } else {
            return if (extraStr != null) {
                "$baseTitle $yStr $extraStr"
            } else {
                "$baseTitle $yStr"
            }
        }
    }

    return if (extraStr != null) "$baseTitle $extraStr" else baseTitle
}
