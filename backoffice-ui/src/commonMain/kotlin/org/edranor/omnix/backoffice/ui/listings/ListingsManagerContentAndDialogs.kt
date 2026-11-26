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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.hasFixableValidationIssues
import org.edranor.omnix.backoffice.warehouse.validationIssues

@Composable
internal fun ListingsTabContentCard(
    state: ListingsUiState,
    modifier: Modifier = Modifier,
    onToggleSelect: (String) -> Unit,
    onRetryPublish: (WarehouseItemSummary) -> Unit,
    onDismissToOwned: (String) -> Unit,
    onInspect: (WarehouseItemSummary) -> Unit,
    onVisibleListingsChanged: (List<BackofficeListing>) -> Unit,
    onMarkSold: (BackofficeListing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (BackofficeListing) -> Unit,
    onEndListing: (BackofficeListing) -> Unit,
    onNavigateToOrder: (orderRef: String) -> Unit,
    onEditExceptionInOmnix: ((WarehouseItemSummary) -> Unit)? = null,
    onEditListingInOmnix: ((BackofficeListing) -> Unit)? = null,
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
                    onEditInOmnix = onEditExceptionInOmnix,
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
                    onEditInOmnix = onEditListingInOmnix,
                )
            }
        }
    }
}

@Composable
internal fun ListingsManagerDialogs(
    state: ListingsUiState,
    viewModel: ListingsViewModel,
    inspectingItem: WarehouseItemSummary?,
    onUpdateInspectingItem: (WarehouseItemSummary?) -> Unit,
    fixingItem: WarehouseItemSummary?,
    onUpdateFixingItem: (WarehouseItemSummary?) -> Unit,
    itemToSell: BackofficeListing?,
    sellPriceInput: String,
    onSellPriceInputChange: (String) -> Unit,
    onDismissSell: () -> Unit,
    itemToRelist: BackofficeListing?,
    onDismissRelist: () -> Unit,
    itemToDelist: BackofficeListing?,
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
            onEditInOmnix = { toEdit ->
                viewModel.openItemInOmnix(
                    inventoryItemId = toEdit.inventoryItemId,
                    referenceItemId = toEdit.referenceItemId,
                    sku = toEdit.sku,
                )
            },
            onDismiss = { onUpdateInspectingItem(null) },
        )
    }

    fixingItem?.let { item ->
        ValidationFixDialog(
            item = item,
            availableCountries = state.availableCountries,
            onLoadImageBytes = { hash -> viewModel.getImageBytes(hash) },
            onEditInOmnix = {
                viewModel.openItemInOmnix(
                    inventoryItemId = item.inventoryItemId,
                    referenceItemId = item.referenceItemId,
                    sku = item.sku,
                )
            },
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
        val desc = state.itemDescriptions[listing.inventoryItemId] ?: listing.listingTitleOverride
        ConfirmSaleDialog(
            listing = listing,
            description = desc,
            priceInput = sellPriceInput,
            onPriceInputChange = onSellPriceInputChange,
            onConfirm = { confirmedPrice ->
                viewModel.markSold(listing.inventoryItemId, confirmedPrice)
                onDismissSell()
            },
            onDismiss = onDismissSell,
        )
    }

    itemToRelist?.let { listing ->
        val desc = state.itemDescriptions[listing.inventoryItemId] ?: listing.listingTitleOverride
        val price = listing.askingPrice?.takeIf { it > 0.0 }
            ?: state.itemPrices[listing.inventoryItemId]
            ?: 0.0
        ConfirmRelistDialog(
            listing = listing,
            description = desc,
            effectivePrice = price,
            onConfirm = {
                viewModel.relistItem(listing.inventoryItemId)
                onDismissRelist()
            },
            onDismiss = onDismissRelist,
        )
    }

    itemToDelist?.let { listing ->
        val desc = state.itemDescriptions[listing.inventoryItemId] ?: listing.listingTitleOverride
        ConfirmDelistDialog(
            listing = listing,
            description = desc,
            onConfirm = {
                viewModel.endListing(listing.inventoryItemId)
                onDismissDelist()
            },
            onDismiss = onDismissDelist,
        )
    }
}

@Composable
internal fun TabButton(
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
