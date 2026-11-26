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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.theme.OmnixColors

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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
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
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField
import org.edranor.omnix.backoffice.ui.components.StatusBadge
import org.edranor.omnix.backoffice.warehouse.hasFixableValidationIssues
import org.edranor.omnix.backoffice.warehouse.validationIssues


@Composable
internal fun ExceptionsTable(
    items: List<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary>,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onRetryPublish: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onDismissToOwned: (String) -> Unit,
    onInspect: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onEditInOmnix: ((org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit)? = null,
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
                    tint = OmnixColors.Success,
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
            ExceptionItemRow(
                item = item,
                isSelected = selectedIds.contains(item.inventoryItemId),
                onToggleSelect = onToggleSelect,
                onRetryPublish = onRetryPublish,
                onDismissToOwned = onDismissToOwned,
                onInspect = onInspect,
                onEditInOmnix = onEditInOmnix,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    }
}

@Composable
private fun ExceptionItemRow(
    item: org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary,
    isSelected: Boolean,
    onToggleSelect: (String) -> Unit,
    onRetryPublish: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onDismissToOwned: (String) -> Unit,
    onInspect: (org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit,
    onEditInOmnix: ((org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary) -> Unit)? = null,
) {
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

        val issues = item.validationIssues()
        val sellerNotes = item.sellerNotes?.takeIf { it.isNotBlank() }
        val issueText = when {
            issues.isNotEmpty() -> issues.joinToString(" • ")
            sellerNotes != null -> sellerNotes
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
                tint = OmnixColors.Warning,
                modifier = Modifier.size(14.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = issueText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = OmnixColors.Warning,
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
                color = OmnixColors.Warning,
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
                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixColors.Error)
                Spacer(modifier = Modifier.width(3.dp))
                Text("Remove", fontSize = 11.sp, color = OmnixColors.Error)
            }

            if (onEditInOmnix != null) {
                IconButton(
                    onClick = { onEditInOmnix(item) },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = "Edit in Omnix",
                        tint = OmnixNavy,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun HistoricalTable(
    listings: List<BackofficeListing>,
    emptyMessage: String = "No active or historical listings found.",
    itemDescriptions: Map<String, String> = emptyMap(),
    itemPrices: Map<String, Double> = emptyMap(),
    orderRefByItemId: Map<String, String> = emptyMap(),
    onVisibleListingsChanged: (List<BackofficeListing>) -> Unit = {},
    onMarkSold: (BackofficeListing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (BackofficeListing) -> Unit = {},
    onEndListing: (BackofficeListing) -> Unit = {},
    onNavigateToOrder: (String) -> Unit = {},
    onEditInOmnix: ((BackofficeListing) -> Unit)? = null,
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
    val visibleListings = remember(listings, visibleLimit) { listings.take(visibleLimit) }

    LaunchedEffect(visibleListings) {
        onVisibleListingsChanged(visibleListings)
    }
    LaunchedEffect(listState, listings.size, visibleLimit) {
        if (visibleLimit >= listings.size) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisibleIndex ->
                if (lastVisibleIndex >= visibleLimit - 10 && visibleLimit < listings.size) {
                    visibleLimit = minOf(listings.size, visibleLimit + ListingsViewModel.HISTORICAL_PAGE_SIZE)
                }
            }
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            HistoricalTableHeaderRow()
            HorizontalDivider()
        }

        items(items = visibleListings, key = { "${it.inventoryItemId}_${it.storefrontListingId}" }) { listing ->
            HistoricalListingRow(
                listing = listing,
                derivedDesc = itemDescriptions[listing.inventoryItemId],
                fallbackPrice = itemPrices[listing.inventoryItemId],
                orderRef = orderRefByItemId[listing.inventoryItemId],
                onMarkSold = onMarkSold,
                onMarkReserved = onMarkReserved,
                onRelease = onRelease,
                onRelist = onRelist,
                onEndListing = onEndListing,
                onNavigateToOrder = onNavigateToOrder,
                onEditInOmnix = onEditInOmnix,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }

        if (visibleLimit < listings.size) {
            item(key = "pagination_footer") {
                HistoricalTablePaginationFooter(
                    visibleCount = visibleListings.size,
                    totalCount = listings.size,
                    onLoadMore = { visibleLimit = minOf(listings.size, visibleLimit + ListingsViewModel.HISTORICAL_PAGE_SIZE) },
                    onShowAll = { visibleLimit = listings.size },
                )
            }
        }
    }
}

@Composable
private fun HistoricalTableHeaderRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = Dimens.paddingMedium, vertical = Dimens.paddingSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("SKU", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text("Title", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(3.4f).padding(end = 20.dp))
        Text("Price", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.0f))
        Text("Status", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.9f))
        Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2.0f))
    }
}

@Composable
private fun HistoricalListingRow(
    listing: BackofficeListing,
    derivedDesc: String?,
    fallbackPrice: Double?,
    orderRef: String?,
    onMarkSold: (BackofficeListing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (BackofficeListing) -> Unit,
    onEndListing: (BackofficeListing) -> Unit,
    onNavigateToOrder: (String) -> Unit,
    onEditInOmnix: ((BackofficeListing) -> Unit)? = null,
) {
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

        Column(modifier = Modifier.weight(3.4f).padding(end = 20.dp)) {
            val overrideTitle = remember(listing.listingTitleOverride) {
                listing.listingTitleOverride?.takeIf { it.isNotBlank() }?.let {
                    org.edranor.omnix.backoffice.storefront.domain.formatNumismaticTitle(it)
                }
            }
            Text(text = derivedDesc ?: overrideTitle ?: "Item Listing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (overrideTitle == null && derivedDesc == null && !listing.sku.isNullOrBlank()) {
                Text(text = "SKU: ${listing.sku}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        val p = listing.askingPrice?.takeIf { it > 0.0 } ?: fallbackPrice ?: 0.0
        Text(
            text = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoneyCompact(p, listing.currency),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1.0f),
        )

        Box(modifier = Modifier.weight(0.9f)) {
            StatusBadge(status = listing.listingStatus)
        }

        HistoricalListingRowActions(
            listing = listing,
            orderRef = orderRef,
            onMarkSold = onMarkSold,
            onMarkReserved = onMarkReserved,
            onRelease = onRelease,
            onRelist = onRelist,
            onEndListing = onEndListing,
            onNavigateToOrder = onNavigateToOrder,
            onEditInOmnix = onEditInOmnix,
            modifier = Modifier.weight(2.1f),
        )
    }
}

@Composable
private fun HistoricalListingRowActions(
    listing: BackofficeListing,
    orderRef: String?,
    onMarkSold: (BackofficeListing) -> Unit,
    onMarkReserved: (String) -> Unit,
    onRelease: (String) -> Unit,
    onRelist: (BackofficeListing) -> Unit,
    onEndListing: (BackofficeListing) -> Unit,
    onNavigateToOrder: (String) -> Unit,
    onEditInOmnix: ((BackofficeListing) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (listing.listingStatus) {
            BackofficeListingStatus.ACTIVE.name -> {
                OutlinedButton(onClick = { onMarkReserved(listing.inventoryItemId) }, shape = RoundedCornerShape(6.dp)) {
                    Icon(Icons.Outlined.HourglassBottom, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("Hold", fontSize = 11.sp)
                }
                Button(
                    onClick = { onMarkSold(listing) },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Success),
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
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixColors.Error)
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Delist", fontSize = 11.sp, color = OmnixColors.Error)
                }
            }
            BackofficeListingStatus.RESERVED.name -> {
                if (orderRef != null) {
                    OutlinedButton(
                        onClick = { onNavigateToOrder(orderRef) },
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixNavy)
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(orderRef, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                    }
                }
                Button(
                    onClick = { onMarkSold(listing) },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Success),
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Paid -> SOLD", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { onRelease(listing.inventoryItemId) },
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Release", fontSize = 11.sp)
                }
            }
            BackofficeListingStatus.SOLD.name -> {
                val targetOrderRef = orderRef ?: listing.sku
                OutlinedButton(
                    onClick = { onNavigateToOrder(targetOrderRef) },
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixNavy)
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
        if (onEditInOmnix != null) {
            IconButton(
                onClick = { onEditInOmnix(listing) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = "Edit in Omnix",
                    tint = OmnixNavy,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun HistoricalTablePaginationFooter(
    visibleCount: Int,
    totalCount: Int,
    onLoadMore: () -> Unit,
    onShowAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.paddingMedium, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Showing $visibleCount of $totalCount items (scroll to load more)",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onLoadMore,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text("Load ${ListingsViewModel.HISTORICAL_PAGE_SIZE} More", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = onShowAll,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text("Show All ($totalCount)", fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun FilterChip(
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
