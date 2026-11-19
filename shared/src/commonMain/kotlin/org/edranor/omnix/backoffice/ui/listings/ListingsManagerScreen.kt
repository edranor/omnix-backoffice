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
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.storefront.domain.ThresholdDriftEvaluation
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.ChannelBadge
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
                            text = state.statusMessage!!,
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
                        listOf("ALL", "ACTIVE", "RESERVED").forEach { status ->
                            val isSelected = state.statusFilter == status
                            FilterChip(
                                label = if (status == "RESERVED") "ON HOLD" else status,
                                isSelected = isSelected,
                                onClick = { viewModel.setStatusFilter(status) },
                            )
                        }
                        if (state.thresholdDriftByItemId.isNotEmpty() || state.statusFilter == "THRESHOLD_DRIFT") {
                            FilterChip(
                                label = "CHANNEL MISMATCH (${state.thresholdDriftByItemId.size})",
                                isSelected = state.statusFilter == "THRESHOLD_DRIFT",
                                onClick = { viewModel.setStatusFilter("THRESHOLD_DRIFT") },
                            )
                        }
                    }
                }
                ListingsTab.SOLD_ARCHIVE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("ALL", "SOLD", "ENDED").forEach { status ->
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
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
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
                        minEbayItemValue = state.minEbayItemValue,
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
                        thresholdDriftByItemId = state.thresholdDriftByItemId,
                        onVisibleListingsChanged = { visible -> viewModel.ensureListingsEnriched(visible) },
                        onMarkSold = { listing ->
                            val p = listing.asking_price?.takeIf { it > 0.0 }
                                ?: state.itemPrices[listing.inventory_item_id]
                                ?: 0.0
                            sellPriceInput = if (p > 0.0) {
                                if (p % 1.0 == 0.0) p.toInt().toString() else "%.2f".format(p)
                            } else ""
                            itemToSell = listing
                        },
                        onMarkReserved = { id -> viewModel.markReserved(id) },
                        onRelease = { id -> viewModel.unreserveItem(id) },
                        onRelist = { listing -> itemToRelist = listing },
                        onEndListing = { listing -> itemToDelist = listing },
                        onMigrateChannel = { id, ch -> viewModel.migrateListingChannel(id, ch) },
                        onKeepChannel = { id -> viewModel.keepListingCurrentChannel(id) },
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
                        state.thresholdDriftByItemId,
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
                                "THRESHOLD_DRIFT" -> state.thresholdDriftByItemId.containsKey(it.inventory_item_id)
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
                        thresholdDriftByItemId = state.thresholdDriftByItemId,
                        onVisibleListingsChanged = { visible -> viewModel.ensureListingsEnriched(visible) },
                        onMarkSold = { listing ->
                            val p = listing.asking_price?.takeIf { it > 0.0 }
                                ?: state.itemPrices[listing.inventory_item_id]
                                ?: 0.0
                            sellPriceInput = if (p > 0.0) {
                                if (p % 1.0 == 0.0) p.toInt().toString() else "%.2f".format(p)
                            } else ""
                            itemToSell = listing
                        },
                        onMarkReserved = { id -> viewModel.markReserved(id) },
                        onRelease = { id -> viewModel.unreserveItem(id) },
                        onRelist = { listing -> itemToRelist = listing },
                        onEndListing = { listing -> itemToDelist = listing },
                        onMigrateChannel = { id, ch -> viewModel.migrateListingChannel(id, ch) },
                        onKeepChannel = { id -> viewModel.keepListingCurrentChannel(id) },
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
            minEbayItemValue = state.minEbayItemValue,
            isPublishing = state.isLoading,
            onConfirmPublish = { channel, skipZeroPrice, routeBelowThresholdToDirect ->
                viewModel.bulkPublish(channel, skipZeroPrice, routeBelowThresholdToDirect)
            },
            onDismiss = { viewModel.setBulkDialogOpen(false) },
        )
    }

    inspectingItem?.let { item ->
        InventoryDetailsDialog(
            item = item,
            minEbayItemValue = state.minEbayItemValue,
            onLoadImageBytes = { hash -> viewModel.getImageBytes(hash) },
            onChannelOverrideChange = { newOverride ->
                viewModel.setItemChannelOverride(item.inventoryItemId, newOverride)
                inspectingItem = item.copy(channelOverride = newOverride)
            },
            onClearSystemNotes = {
                viewModel.clearSystemNotes(item.inventoryItemId)
                inspectingItem = item.copy(sellerNotes = null)
            },
            onPublish = { toPub ->
                if (toPub.hasFixableValidationIssues()) {
                    fixingItem = toPub
                } else {
                    val price = toPub.askingPrice ?: toPub.purchasePrice ?: 0.0
                    viewModel.retryPublish(toPub, newPrice = price, channel = toPub.channelOverride)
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
                    channel = item.channelOverride,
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
private fun ExceptionsTable(
    items: List<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary>,
    minEbayItemValue: Double = ChannelPolicy.DEFAULT_MIN_EBAY_VALUE,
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
                Text(
                    "Item Description",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(3.4f).padding(end = 24.dp),
                )
                Text(
                    "Issue",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(2.4f).padding(end = 12.dp),
                )
                Text("Price", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.9f))
                Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2.0f))
            }
            HorizontalDivider()
        }

        items(items, key = { it.inventoryItemId }) { item ->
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
                        .weight(3.4f)
                        .padding(end = 24.dp)
                        .clickable { onInspect(item) },
                    verticalAlignment = Alignment.Top,
                ) {
                    val itemDescription = item.toDerivedDescription()

                    Text(
                        text = itemDescription,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        Icons.Outlined.Visibility,
                        contentDescription = "View Details",
                        tint = OmnixNavy.copy(alpha = 0.65f),
                        modifier = Modifier.padding(top = 2.dp).size(15.dp),
                    )
                }

                val channelRes = ChannelPolicy.resolveForItem(item, minEbayItemValue = minEbayItemValue)
                val issues = item.validationIssues() + listOfNotNull(channelRes.warningMessage)
                val issueText = when {
                    issues.isNotEmpty() -> issues.joinToString(" • ")
                    !item.sellerNotes.isNullOrBlank() -> item.sellerNotes
                    else -> "Validation Failed"
                }
                Row(
                    modifier = Modifier
                        .weight(2.4f)
                        .padding(end = 12.dp),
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
                        maxLines = 2,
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
                        val hasFixable = item.hasFixableValidationIssues()
                        val btnText = when {
                            hasFixable && item.images.isEmpty() -> "Fix Issues"
                            hasFixable -> "Fix & Retry"
                            else -> "Retry Publish"
                        }
                        Text(btnText, fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = { onDismissToOwned(item.inventoryItemId) },
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color(0xFFC62828))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Remove", fontSize = 11.sp, color = Color(0xFFC62828))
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
    emptyMessage: String = "No active or historical listings found.",
    itemDescriptions: Map<String, String> = emptyMap(),
    itemPrices: Map<String, Double> = emptyMap(),
    orderRefByItemId: Map<String, String> = emptyMap(),
    thresholdDriftByItemId: Map<String, ThresholdDriftEvaluation> = emptyMap(),
    onVisibleListingsChanged: (List<org.edranor.omnix.backoffice.database.Storefront_listing>) -> Unit = {},
    onMarkSold: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit = {},
    onEndListing: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit = {},
    onMigrateChannel: (String, String) -> Unit = { _, _ -> },
    onKeepChannel: (String) -> Unit = {},
    onNavigateToOrder: (String) -> Unit = {},
) {
    if (listings.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(emptyMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val listState = rememberLazyListState()
    var visibleLimit by remember(listings) {
        mutableStateOf(minOf(ListingsViewModel.HISTORICAL_PAGE_SIZE, listings.size))
    }
    val visibleListings = remember(listings, visibleLimit) {
        listings.take(visibleLimit)
    }

    LaunchedEffect(visibleListings) {
        onVisibleListingsChanged(visibleListings)
    }

    LaunchedEffect(listState, listings.size, visibleLimit) {
        if (visibleLimit >= listings.size) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }.collect { lastVisibleIndex ->
            if (lastVisibleIndex >= visibleLimit - 10 && visibleLimit < listings.size) {
                visibleLimit = minOf(listings.size, visibleLimit + ListingsViewModel.HISTORICAL_PAGE_SIZE)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = Dimens.paddingMedium, vertical = Dimens.paddingSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("SKU", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(
                    "Title",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(3.4f).padding(end = 20.dp),
                )
                Text("Price", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.0f))
                Text("Status", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.9f))
                Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2.0f))
            }
            HorizontalDivider()
        }

        items(
            items = visibleListings,
            key = { "${it.inventory_item_id}_${it.storefront_listing_id}" },
        ) { listing ->
            val drift = thresholdDriftByItemId[listing.inventory_item_id]
            val orderRef = orderRefByItemId[listing.inventory_item_id]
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

                Column(
                    modifier = Modifier
                        .weight(3.4f)
                        .padding(end = 20.dp),
                ) {
                    val derivedDesc = itemDescriptions[listing.inventory_item_id]
                    val overrideTitle = remember(listing.listing_title_override) {
                        listing.listing_title_override?.takeIf { it.isNotBlank() }?.let {
                            org.edranor.omnix.backoffice.storefront.domain.formatNumismaticTitle(it)
                        }
                    }
                    val title = derivedDesc ?: overrideTitle ?: "Item Listing"
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (overrideTitle == null && derivedDesc == null && !listing.sku.isNullOrBlank()) {
                        Text(
                            text = "SKU: ${listing.sku}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (drift?.description != null) {
                        Text(
                            text = drift.description,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFE65100),
                        )
                    }
                }

                val p = listing.asking_price?.takeIf { it > 0.0 } ?: itemPrices[listing.inventory_item_id] ?: 0.0
                Text(
                    text = if (p % 1.0 == 0.0) "£${p.toInt()}" else "£%.2f".format(p),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1.0f),
                )

                Box(modifier = Modifier.weight(0.9f)) {
                    StatusBadge(status = listing.listing_status)
                }

                Row(
                    modifier = Modifier.weight(2.1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (drift != null) {
                        val recLabel = if (drift.recommendedChannel == "EBAY") "To eBay" else "To Direct"
                        Button(
                            onClick = { onMigrateChannel(listing.inventory_item_id, drift.recommendedChannel) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE65100)),
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text(recLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { onKeepChannel(listing.inventory_item_id) },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("Keep", fontSize = 10.sp)
                        }
                    }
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
                            onClick = { onMarkSold(listing) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Sell", fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = { onEndListing(listing) },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = Color(0xFFC62828))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Delist", fontSize = 11.sp, color = Color(0xFFC62828))
                        }
                    } else if (listing.listing_status == "RESERVED") {
                        if (orderRef != null) {
                            OutlinedButton(
                                onClick = { onNavigateToOrder(orderRef) },
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixNavy)
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(orderRef, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                            }
                        }
                        Button(
                            onClick = { onMarkSold(listing) },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Paid -> SOLD", fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = { onRelease(listing.inventory_item_id) },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Release", fontSize = 11.sp)
                        }
                    } else if (listing.listing_status == "SOLD") {
                        val targetOrderRef = orderRef ?: listing.sku
                        OutlinedButton(
                            onClick = { onNavigateToOrder(targetOrderRef) },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixNavy)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = if (orderRef != null) "Order: $orderRef" else "View Order",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OmnixNavy,
                            )
                        }
                        OutlinedButton(
                            onClick = { onRelist(listing) },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Relist", fontSize = 11.sp)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }

        if (visibleLimit < listings.size) {
            item(key = "pagination_footer") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.paddingMedium, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Showing ${visibleListings.size} of ${listings.size} items (scroll to load more)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                visibleLimit = minOf(listings.size, visibleLimit + ListingsViewModel.HISTORICAL_PAGE_SIZE)
                            },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Load ${ListingsViewModel.HISTORICAL_PAGE_SIZE} More", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { visibleLimit = listings.size },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Show All (${listings.size})", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmSaleDialog(
    listing: org.edranor.omnix.backoffice.database.Storefront_listing,
    description: String?,
    priceInput: String,
    onPriceInputChange: (String) -> Unit,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF2E7D32),
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Confirm Sale", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Are you sure you want to mark this item as SOLD? The active listing will be withdrawn, and warehouse inventory status will be updated to SOLD.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SKU:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                            Text(listing.sku, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!description.isNullOrBlank()) {
                            Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = onPriceInputChange,
                    label = { Text("Sold / Agreed Price (£)") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = priceInput.trim().replace("£", "").toDoubleOrNull() ?: listing.asking_price ?: 0.0
                    onConfirm(parsed)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Confirm Sell")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ConfirmDelistDialog(
    listing: org.edranor.omnix.backoffice.database.Storefront_listing,
    description: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = null,
                    tint = Color(0xFFC62828),
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Confirm Delist", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Are you sure you want to delist this item? This will unpublish the item from the storefront showcase and withdraw it from sale, returning it to Owned inventory in the warehouse.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SKU:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                            Text(listing.sku, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!description.isNullOrBlank()) {
                            Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Confirm Delist")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ConfirmRelistDialog(
    listing: org.edranor.omnix.backoffice.database.Storefront_listing,
    description: String?,
    effectivePrice: Double,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = OmnixNavy,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Confirm Relist", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Are you sure you want to relist this item? This will reverse the sale, restore the item to Active for-sale inventory in the warehouse, and reactivate the Storefront listing.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("SKU:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                            Text(listing.sku, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!description.isNullOrBlank()) {
                            Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Asking Price:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "£${if (effectivePrice % 1.0 == 0.0) effectivePrice.toInt() else "%.2f".format(effectivePrice)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                shape = RoundedCornerShape(8.dp),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Confirm Relist")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Cancel")
            }
        },
    )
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
): String = org.edranor.omnix.backoffice.storefront.domain.formatItemDescription(
    title = title,
    additionalText = additionalText,
    issueYear = issueYear,
    gradeCode = gradeCode,
)
