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


internal fun filterListingsForTab(
    listings: List<org.edranor.omnix.backoffice.database.Storefront_listing>,
    searchQuery: String,
    statusFilter: String,
    itemDescriptions: Map<String, String>,
    orderRefByItemId: Map<String, String>,
): List<org.edranor.omnix.backoffice.database.Storefront_listing> = listings.filter {
    val matchesSearch = if (searchQuery.isBlank()) true else {
        (it.listing_title_override ?: "").contains(searchQuery, ignoreCase = true) ||
            it.sku.contains(searchQuery, ignoreCase = true) ||
            it.inventory_item_id.contains(searchQuery, ignoreCase = true) ||
            (itemDescriptions[it.inventory_item_id] ?: "").contains(searchQuery, ignoreCase = true) ||
            (orderRefByItemId[it.inventory_item_id] ?: "").contains(searchQuery, ignoreCase = true)
    }
    val matchesStatus = when (statusFilter) {
        "ALL" -> true
        else -> it.listing_status.equals(statusFilter, ignoreCase = true)
    }
    matchesSearch && matchesStatus
}

internal fun formatSellPriceSeed(
    listing: org.edranor.omnix.backoffice.database.Storefront_listing,
    itemPrices: Map<String, Double>,
): String {
    val p = listing.asking_price?.takeIf { it > 0.0 }
        ?: itemPrices[listing.inventory_item_id]
        ?: 0.0
    return if (p > 0.0) {
        if (p % 1.0 == 0.0) p.toInt().toString() else org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(p)
    } else {
        ""
    }
}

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
        ListingsWorkspaceHeader(
            state = state,
            onRefresh = { viewModel.loadData() },
            onSelectTab = { viewModel.setTab(it) },
        )

        if (!state.statusMessage.isNullOrBlank()) {
            ListingsStatusBanner(
                statusMessage = state.statusMessage.orEmpty(),
                onDismiss = { viewModel.dismissStatusMessage() },
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        ListingsSearchAndFilterBar(
            state = state,
            onSearchQueryChange = { viewModel.setSearchQuery(it) },
            onStatusFilterChange = { viewModel.setStatusFilter(it) },
            onArchiveWindowChange = { viewModel.setArchiveWindow(it) },
            onDismissSelectedToOwned = { viewModel.dismissSelectedToOwned() },
            onClearSelection = { viewModel.clearSelection() },
            onSelectAllExceptions = { viewModel.selectAllExceptions() },
            onClearSystemNotes = { viewModel.clearSystemNotes(null) },
        )

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        ListingsTabContentCard(
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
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
            onVisibleListingsChanged = { visible -> viewModel.ensureListingsEnriched(visible) },
            onMarkSold = { listing ->
                sellPriceInput = formatSellPriceSeed(listing, state.itemPrices)
                itemToSell = listing
            },
            onMarkReserved = { id -> viewModel.markReserved(id) },
            onRelease = { id -> viewModel.unreserveItem(id) },
            onRelist = { listing -> itemToRelist = listing },
            onEndListing = { listing -> itemToDelist = listing },
            onNavigateToOrder = onNavigateToOrder,
        )
    }

    ListingsManagerDialogs(
        state = state,
        viewModel = viewModel,
        inspectingItem = inspectingItem,
        onUpdateInspectingItem = { inspectingItem = it },
        fixingItem = fixingItem,
        onUpdateFixingItem = { fixingItem = it },
        itemToSell = itemToSell,
        sellPriceInput = sellPriceInput,
        onSellPriceInputChange = { sellPriceInput = it },
        onDismissSell = { itemToSell = null },
        itemToRelist = itemToRelist,
        onDismissRelist = { itemToRelist = null },
        itemToDelist = itemToDelist,
        onDismissDelist = { itemToDelist = null },
    )
}

@Composable
private fun ListingsWorkspaceHeader(
    state: ListingsUiState,
    onRefresh: () -> Unit,
    onSelectTab: (ListingsTab) -> Unit,
) {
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
            IconButton(onClick = onRefresh) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Listings", tint = OmnixNavy)
            }
            Spacer(modifier = Modifier.width(6.dp))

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
                    onClick = { onSelectTab(ListingsTab.ACTIVE) },
                )
                Spacer(modifier = Modifier.width(4.dp))
                TabButton(
                    title = "Sold & Archive",
                    count = state.soldArchiveListings.size,
                    isSelected = state.currentTab == ListingsTab.SOLD_ARCHIVE,
                    onClick = { onSelectTab(ListingsTab.SOLD_ARCHIVE) },
                )
                Spacer(modifier = Modifier.width(4.dp))
                TabButton(
                    title = "Exceptions",
                    count = state.exceptionItems.size,
                    isSelected = state.currentTab == ListingsTab.EXCEPTIONS,
                    hasAlert = state.exceptionItems.isNotEmpty(),
                    onClick = { onSelectTab(ListingsTab.EXCEPTIONS) },
                )
            }
        }
    }
}

@Composable
private fun ListingsStatusBanner(
    statusMessage: String,
    onDismiss: () -> Unit,
) {
    androidx.compose.runtime.LaunchedEffect(statusMessage) {
        kotlinx.coroutines.delay(4500L)
        onDismiss()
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
                    text = statusMessage,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium,
                )
            }
            IconButton(
                onClick = onDismiss,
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

@Composable
private fun ListingsSearchAndFilterBar(
    state: ListingsUiState,
    onSearchQueryChange: (String) -> Unit,
    onStatusFilterChange: (String) -> Unit,
    onArchiveWindowChange: (String) -> Unit,
    onDismissSelectedToOwned: () -> Unit,
    onClearSelection: () -> Unit,
    onSelectAllExceptions: () -> Unit,
    onClearSystemNotes: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactSearchField(
            value = state.searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = "Search by title, SKU, or ID...",
            modifier = Modifier.width(340.dp),
        )

        when (state.currentTab) {
            ListingsTab.ACTIVE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("ALL", BackofficeListingStatus.ACTIVE.name, BackofficeListingStatus.RESERVED.name).forEach { status ->
                        FilterChip(
                            label = if (status == BackofficeListingStatus.RESERVED.name) "ON HOLD" else status,
                            isSelected = state.statusFilter == status,
                            onClick = { onStatusFilterChange(status) },
                        )
                    }
                }
            }
            ListingsTab.SOLD_ARCHIVE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("ALL", BackofficeListingStatus.SOLD.name, BackofficeListingStatus.ENDED.name).forEach { status ->
                        FilterChip(
                            label = status,
                            isSelected = state.statusFilter == status,
                            onClick = { onStatusFilterChange(status) },
                        )
                    }
                    ArchiveWindowDropdown(
                        archiveWindow = state.archiveWindow,
                        onArchiveWindowChange = onArchiveWindowChange,
                    )
                }
            }
            ListingsTab.EXCEPTIONS -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.selectedItemIds.isNotEmpty()) {
                        Text(
                            text = "${state.selectedItemIds.size} selected",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OmnixNavy,
                        )
                        Button(
                            onClick = onDismissSelectedToOwned,
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Error),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove from Sale (${state.selectedItemIds.size})")
                        }
                        OutlinedButton(
                            onClick = onClearSelection,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Clear")
                        }
                    } else {
                        OutlinedButton(
                            onClick = onSelectAllExceptions,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Select All Exceptions")
                        }
                    }
                    OutlinedButton(
                        onClick = onClearSystemNotes,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Clear System Notes")
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveWindowDropdown(
    archiveWindow: String,
    onArchiveWindowChange: (String) -> Unit,
) {
    var windowMenuExpanded by remember { mutableStateOf(false) }
    val windowLabel = when (archiveWindow) {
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
                            fontWeight = if (archiveWindow == code) FontWeight.Bold else FontWeight.Normal,
                            color = if (archiveWindow == code) OmnixNavy else Color.Unspecified,
                            fontSize = 12.sp,
                        )
                    },
                    onClick = {
                        onArchiveWindowChange(code)
                        windowMenuExpanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ListingsTabContentCard(
    state: ListingsUiState,
    modifier: Modifier = Modifier,
    onToggleSelect: (String) -> Unit,
    onRetryPublish: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onDismissToOwned: (String) -> Unit,
    onInspect: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onVisibleListingsChanged: (List<org.edranor.omnix.backoffice.database.Storefront_listing>) -> Unit,
    onMarkSold: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit,
    onEndListing: (org.edranor.omnix.backoffice.database.Storefront_listing) -> Unit,
    onNavigateToOrder: (orderRef: String) -> Unit,
) {
    Card(
        modifier = modifier,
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
                    onToggleSelect = onToggleSelect,
                    onRetryPublish = onRetryPublish,
                    onDismissToOwned = onDismissToOwned,
                    onInspect = onInspect,
                )
            }
            ListingsTab.SOLD_ARCHIVE, ListingsTab.ACTIVE -> {
                val isArchive = state.currentTab == ListingsTab.SOLD_ARCHIVE
                val sourceListings = if (isArchive) state.soldArchiveListings else state.activeListings
                val listingsToShow = remember(
                    sourceListings,
                    state.searchQuery,
                    state.statusFilter,
                    state.itemDescriptions,
                    state.orderRefByItemId,
                ) {
                    filterListingsForTab(
                        listings = sourceListings,
                        searchQuery = state.searchQuery,
                        statusFilter = state.statusFilter,
                        itemDescriptions = state.itemDescriptions,
                        orderRefByItemId = state.orderRefByItemId,
                    )
                }
                HistoricalTable(
                    listings = listingsToShow,
                    emptyMessage = if (isArchive) {
                        "No sold or archived listings found within the archive window."
                    } else {
                        "No active listings found."
                    },
                    itemDescriptions = state.itemDescriptions,
                    itemPrices = state.itemPrices,
                    orderRefByItemId = state.orderRefByItemId,
                    onVisibleListingsChanged = onVisibleListingsChanged,
                    onMarkSold = onMarkSold,
                    onMarkReserved = onMarkReserved,
                    onRelease = onRelease,
                    onRelist = onRelist,
                    onEndListing = onEndListing,
                    onNavigateToOrder = onNavigateToOrder,
                )
            }
        }
    }
}

@Composable
private fun ListingsManagerDialogs(
    state: ListingsUiState,
    viewModel: ListingsViewModel,
    inspectingItem: org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?,
    onUpdateInspectingItem: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?) -> Unit,
    fixingItem: org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?,
    onUpdateFixingItem: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?) -> Unit,
    itemToSell: org.edranor.omnix.backoffice.database.Storefront_listing?,
    sellPriceInput: String,
    onSellPriceInputChange: (String) -> Unit,
    onDismissSell: () -> Unit,
    itemToRelist: org.edranor.omnix.backoffice.database.Storefront_listing?,
    onDismissRelist: () -> Unit,
    itemToDelist: org.edranor.omnix.backoffice.database.Storefront_listing?,
    onDismissDelist: () -> Unit,
) {
    if (state.isBulkDialogOpen) {
        val selectedItems = state.exceptionItems.filter { state.selectedItemIds.contains(it.inventoryItemId) }
        BulkPublishDialog(
            itemsToPublish = selectedItems,
            isPublishing = state.isLoading,
            onConfirmPublish = { skipZeroPrice -> viewModel.bulkPublish(skipZeroPrice) },
            onDismiss = { viewModel.setBulkDialogOpen(false) },
        )
    }

    inspectingItem?.let { item ->
        InventoryDetailsDialog(
            item = item,
            onLoadImageBytes = { hash -> viewModel.getImageBytes(hash) },
            onClearSystemNotes = {
                viewModel.clearSystemNotes(item.inventoryItemId)
                onUpdateInspectingItem(item.copy(sellerNotes = null))
            },
            onPublish = { toPub ->
                if (toPub.hasFixableValidationIssues()) {
                    onUpdateFixingItem(toPub)
                } else {
                    val price = toPub.askingPrice ?: toPub.purchasePrice ?: 0.0
                    viewModel.retryPublish(toPub, newPrice = price)
                }
            },
            onDismiss = { onUpdateInspectingItem(null) },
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
                onUpdateFixingItem(null)
            },
            onDismiss = { onUpdateFixingItem(null) },
        )
    }

    itemToSell?.let { listing ->
        val desc = state.itemDescriptions[listing.inventory_item_id] ?: listing.listing_title_override
        ConfirmSaleDialog(
            listing = listing,
            description = desc,
            priceInput = sellPriceInput,
            onPriceInputChange = onSellPriceInputChange,
            onConfirm = { confirmedPrice ->
                viewModel.markSold(listing.inventory_item_id, confirmedPrice)
                onDismissSell()
            },
            onDismiss = onDismissSell,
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
                onDismissRelist()
            },
            onDismiss = onDismissRelist,
        )
    }

    itemToDelist?.let { listing ->
        val desc = state.itemDescriptions[listing.inventory_item_id] ?: listing.listing_title_override
        ConfirmDelistDialog(
            listing = listing,
            description = desc,
            onConfirm = {
                viewModel.endListing(listing.inventory_item_id)
                onDismissDelist()
            },
            onDismiss = onDismissDelist,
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

