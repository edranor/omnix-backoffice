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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField
import org.edranor.omnix.backoffice.ui.components.StatusBadge
import org.edranor.omnix.backoffice.warehouse.hasFixableValidationIssues
import org.edranor.omnix.backoffice.warehouse.validationIssues


@Composable
fun ListingsManagerScreen(
    viewModel: ListingsViewModel,
    onNavigateToOrder: (orderRef: String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    var inspectingItem by remember { mutableStateOf<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?>(null) }
    var fixingItem by remember { mutableStateOf<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?>(null) }
    var itemToSell by remember { mutableStateOf<org.edranor.omnix.backoffice.database.Storefront_listing?>(null) }
    var sellPriceInput by remember { mutableStateOf("") }
    var itemToRelist by remember { mutableStateOf<org.edranor.omnix.backoffice.database.Storefront_listing?>(null) }
    var itemToDelist by remember { mutableStateOf<org.edranor.omnix.backoffice.database.Storefront_listing?>(null) }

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

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.loadData() }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Listings", tint = OmnixNavy)
                }
                Spacer(modifier = Modifier.width(6.dp))

                // Tab Buttons
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(4.dp),
                ) {
                    TabButton(
                        title = "Active Listings",
                        count = state.activeListings.size,
                        isSelected = state.currentTab == ListingsTab.ACTIVE,
                        onClick = { viewModel.setTab(ListingsTab.ACTIVE) },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    TabButton(
                        title = "Sold & Archive",
                        count = state.soldArchiveListings.size,
                        isSelected = state.currentTab == ListingsTab.SOLD_ARCHIVE,
                        onClick = { viewModel.setTab(ListingsTab.SOLD_ARCHIVE) },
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
        }

        if (!state.statusMessage.isNullOrBlank()) {
            androidx.compose.runtime.LaunchedEffect(state.statusMessage) {
                kotlinx.coroutines.delay(4500L)
                viewModel.dismissStatusMessage()
            }
            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.statusMessage.orEmpty(),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    IconButton(
                        onClick = { viewModel.dismissStatusMessage() },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Dismiss",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Search and Filter Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = "Search by title, SKU, or ID...",
                modifier = Modifier.width(340.dp),
            )

            // Status filter chips
            when (state.currentTab) {
                ListingsTab.ACTIVE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("ALL", BackofficeListingStatus.ACTIVE.name, BackofficeListingStatus.RESERVED.name).forEach { status ->
                            val isSelected = state.statusFilter == status
                            FilterChip(
                                label = if (status == BackofficeListingStatus.RESERVED.name) "ON HOLD" else status,
                                isSelected = isSelected,
                                onClick = { viewModel.setStatusFilter(status) },
                            )
                        }
                    }
                }
                ListingsTab.SOLD_ARCHIVE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("ALL", BackofficeListingStatus.SOLD.name, BackofficeListingStatus.ENDED.name).forEach { status ->
                            val isSelected = state.statusFilter == status
                            FilterChip(
                                label = status,
                                isSelected = isSelected,
                                onClick = { viewModel.setStatusFilter(status) },
                            )
                        }
                        var windowMenuExpanded by remember { mutableStateOf(false) }
                        val windowLabel = when (state.archiveWindow) {
                            "30" -> "Last 30 Days"
                            "60" -> "Last 60 Days"
                            "90" -> "Last 90 Days"
                            "365" -> "Last 1 Year"
                            else -> "All Time"
                        }
                        Box {
                            OutlinedButton(
                                onClick = { windowMenuExpanded = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp),
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Icon(Icons.Outlined.DateRange, contentDescription = null, modifier = Modifier.size(14.dp), tint = OmnixNavy)
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Window: $windowLabel",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = OmnixNavy,
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp), tint = OmnixNavy)
                            }
                            DropdownMenu(
                                expanded = windowMenuExpanded,
                                onDismissRequest = { windowMenuExpanded = false },
                            ) {
                                val options = listOf(
                                    "30" to "Last 30 Days",
                                    "60" to "Last 60 Days",
                                    "90" to "Last 90 Days",
                                    "365" to "Last 1 Year",
                                    "ALL" to "All Time",
                                )
                                options.forEach { (code, label) ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = label,
                                                fontWeight = if (state.archiveWindow == code) FontWeight.Bold else FontWeight.Normal,
                                                color = if (state.archiveWindow == code) OmnixNavy else Color.Unspecified,
                                                fontSize = 12.sp,
                                            )
                                        },
                                        onClick = {
                                            viewModel.setArchiveWindow(code)
                                            windowMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                ListingsTab.EXCEPTIONS -> {
                // Batch Action controls for Exceptions tab
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.selectedItemIds.isNotEmpty()) {
                        Text(
                            text = "${state.selectedItemIds.size} selected",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OmnixNavy,
                        )
                        Button(
                            onClick = { viewModel.dismissSelectedToOwned() },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Error),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove from Sale (${state.selectedItemIds.size})")
                        }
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
                    OutlinedButton(
                        onClick = { viewModel.clearSystemNotes(null) },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Clear System Notes")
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
            when (state.currentTab) {
                ListingsTab.EXCEPTIONS -> {
                    val filteredExceptions = remember(state.exceptionItems, state.searchQuery) {
                        state.exceptionItems.filter {
                            if (state.searchQuery.isBlank()) true else {
                                val issuesText = it.validationIssues().joinToString(" ")
                                it.title.contains(state.searchQuery, ignoreCase = true) ||
                                    (it.categoryCode ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    (it.sku ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    it.inventoryItemId.contains(state.searchQuery, ignoreCase = true) ||
                                    issuesText.contains(state.searchQuery, ignoreCase = true)
                            }
                        }
                    }
                    ExceptionsTable(
                        items = filteredExceptions,
                        selectedIds = state.selectedItemIds,
                        onToggleSelect = { viewModel.toggleItemSelection(it) },
                        onRetryPublish = { item ->
                            if (item.hasFixableValidationIssues()) {
                                fixingItem = item
                            } else {
                                viewModel.retryPublish(item)
                            }
                        },
                        onDismissToOwned = { id -> viewModel.dismissToOwned(id) },
                        onInspect = { inspectingItem = it },
                    )
                }
                ListingsTab.SOLD_ARCHIVE -> {
                    val listingsToShow = remember(
                        state.soldArchiveListings,
                        state.searchQuery,
                        state.statusFilter,
                        state.itemDescriptions,
                        state.orderRefByItemId,
                    ) {
                        state.soldArchiveListings.filter {
                            val matchesSearch = if (state.searchQuery.isBlank()) true else {
                                (it.listing_title_override ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    it.sku.contains(state.searchQuery, ignoreCase = true) ||
                                    it.inventory_item_id.contains(state.searchQuery, ignoreCase = true) ||
                                    (state.itemDescriptions[it.inventory_item_id] ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    (state.orderRefByItemId[it.inventory_item_id] ?: "").contains(state.searchQuery, ignoreCase = true)
                            }
                            val matchesStatus = when (state.statusFilter) {
                                "ALL" -> true
                                else -> it.listing_status.equals(state.statusFilter, ignoreCase = true)
                            }
                            matchesSearch && matchesStatus
                        }
                    }
                    HistoricalTable(
                        listings = listingsToShow,
                        emptyMessage = "No sold or archived listings found within the archive window.",
                        itemDescriptions = state.itemDescriptions,
                        itemPrices = state.itemPrices,
                        orderRefByItemId = state.orderRefByItemId,
                        onVisibleListingsChanged = { visible -> viewModel.ensureListingsEnriched(visible) },
                        onMarkSold = { listing ->
                            val p = listing.asking_price?.takeIf { it > 0.0 }
                                ?: state.itemPrices[listing.inventory_item_id]
                                ?: 0.0
                            sellPriceInput = if (p > 0.0) {
                                if (p % 1.0 == 0.0) p.toInt().toString() else org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(p)
                            } else ""
                            itemToSell = listing
                        },
                        onMarkReserved = { id -> viewModel.markReserved(id) },
                        onRelease = { id -> viewModel.unreserveItem(id) },
                        onRelist = { listing -> itemToRelist = listing },
                        onEndListing = { listing -> itemToDelist = listing },
                        onNavigateToOrder = onNavigateToOrder,
                    )
                }
                ListingsTab.ACTIVE -> {
                    val listingsToShow = remember(
                        state.activeListings,
                        state.searchQuery,
                        state.statusFilter,
                        state.itemDescriptions,
                        state.orderRefByItemId,
                    ) {
                        state.activeListings.filter {
                            val matchesSearch = if (state.searchQuery.isBlank()) true else {
                                (it.listing_title_override ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    it.sku.contains(state.searchQuery, ignoreCase = true) ||
                                    it.inventory_item_id.contains(state.searchQuery, ignoreCase = true) ||
                                    (state.itemDescriptions[it.inventory_item_id] ?: "").contains(state.searchQuery, ignoreCase = true) ||
                                    (state.orderRefByItemId[it.inventory_item_id] ?: "").contains(state.searchQuery, ignoreCase = true)
                            }
                            val matchesStatus = when (state.statusFilter) {
                                "ALL" -> true
                                else -> it.listing_status.equals(state.statusFilter, ignoreCase = true)
                            }
                            matchesSearch && matchesStatus
                        }
                    }
                    HistoricalTable(
                        listings = listingsToShow,
                        emptyMessage = "No active listings found.",
                        itemDescriptions = state.itemDescriptions,
                        itemPrices = state.itemPrices,
                        orderRefByItemId = state.orderRefByItemId,
                        onVisibleListingsChanged = { visible -> viewModel.ensureListingsEnriched(visible) },
                        onMarkSold = { listing ->
                            val p = listing.asking_price?.takeIf { it > 0.0 }
                                ?: state.itemPrices[listing.inventory_item_id]
                                ?: 0.0
                            sellPriceInput = if (p > 0.0) {
                                if (p % 1.0 == 0.0) p.toInt().toString() else org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(p)
                            } else ""
                            itemToSell = listing
                        },
                        onMarkReserved = { id -> viewModel.markReserved(id) },
                        onRelease = { id -> viewModel.unreserveItem(id) },
                        onRelist = { listing -> itemToRelist = listing },
                        onEndListing = { listing -> itemToDelist = listing },
                        onNavigateToOrder = onNavigateToOrder,
                    )
                }
            }
        }
    }

    if (state.isBulkDialogOpen) {
        val selectedItems = state.exceptionItems.filter { state.selectedItemIds.contains(it.inventoryItemId) }
        BulkPublishDialog(
            itemsToPublish = selectedItems,
            isPublishing = state.isLoading,
            onConfirmPublish = { skipZeroPrice ->
                viewModel.bulkPublish(skipZeroPrice)
            },
            onDismiss = { viewModel.setBulkDialogOpen(false) },
        )
    }

    inspectingItem?.let { item ->
        InventoryDetailsDialog(
            item = item,
            onLoadImageBytes = { hash -> viewModel.getImageBytes(hash) },
            onClearSystemNotes = {
                viewModel.clearSystemNotes(item.inventoryItemId)
                inspectingItem = item.copy(sellerNotes = null)
            },
            onPublish = { toPub ->
                if (toPub.hasFixableValidationIssues()) {
                    fixingItem = toPub
                } else {
                    val price = toPub.askingPrice ?: toPub.purchasePrice ?: 0.0
                    viewModel.retryPublish(toPub, newPrice = price)
                }
            },
            onDismiss = { inspectingItem = null },
        )
    }

    fixingItem?.let { item ->
        ValidationFixDialog(
            item = item,
            availableCountries = state.availableCountries,
            onLoadImageBytes = { hash -> viewModel.getImageBytes(hash) },
            onSaveFixes = { fix, publishAfterFix ->
                viewModel.applyValidationFixes(
                    item = item,
                    fix = fix,
                    publishAfterFix = publishAfterFix,
                )
                fixingItem = null
            },
            onDismiss = { fixingItem = null },
        )
    }

    itemToSell?.let { listing ->
        val desc = state.itemDescriptions[listing.inventory_item_id] ?: listing.listing_title_override
        ConfirmSaleDialog(
            listing = listing,
            description = desc,
            priceInput = sellPriceInput,
            onPriceInputChange = { sellPriceInput = it },
            onConfirm = { confirmedPrice ->
                viewModel.markSold(listing.inventory_item_id, confirmedPrice)
                itemToSell = null
            },
            onDismiss = { itemToSell = null },
        )
    }

    itemToRelist?.let { listing ->
        val desc = state.itemDescriptions[listing.inventory_item_id] ?: listing.listing_title_override
        val price = listing.asking_price?.takeIf { it > 0.0 }
            ?: state.itemPrices[listing.inventory_item_id]
            ?: 0.0
        ConfirmRelistDialog(
            listing = listing,
            description = desc,
            effectivePrice = price,
            onConfirm = {
                viewModel.relistItem(listing.inventory_item_id)
                itemToRelist = null
            },
            onDismiss = { itemToRelist = null },
        )
    }

    itemToDelist?.let { listing ->
        val desc = state.itemDescriptions[listing.inventory_item_id] ?: listing.listing_title_override
        ConfirmDelistDialog(
            listing = listing,
            description = desc,
            onConfirm = {
                viewModel.endListing(listing.inventory_item_id)
                itemToDelist = null
            },
            onDismiss = { itemToDelist = null },
        )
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
                    tint = OmnixColors.Warning,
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
                    hasAlert -> OmnixColors.Warning
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

