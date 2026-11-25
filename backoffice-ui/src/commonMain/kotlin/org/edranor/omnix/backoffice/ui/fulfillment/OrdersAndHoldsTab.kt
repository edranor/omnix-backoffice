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
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Paid
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixBlue
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField
import org.edranor.omnix.backoffice.ui.components.StatusBadge
import org.edranor.omnix.backoffice.ui.listings.InventoryDetailsDialog
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary


@Composable
internal fun ReservationsTab(
    state: FulfillmentUiState,
    viewModel: FulfillmentViewModel,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Filter & Search
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactSearchField(
                    value = state.searchQuery,
                    onValueChange = { viewModel.setSearchQuery(it) },
                    placeholder = "Search order ref, buyer, or SKU...",
                    modifier = Modifier.width(260.dp),
                )

                Button(
                    onClick = { viewModel.openManualOrderDialog() },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Manual Order", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = { viewModel.printBatchPickingList() },
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Outlined.FormatListNumbered, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Batch Pick List", fontSize = 11.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val cancelledCount = state.reservationGroups.count { it.typedStatus == ReservationStatus.CANCELLED }
                val filters = buildList {
                    add(ReservationFilterKey.ACTIVE.name)
                    add(ReservationFilterKey.NEEDS_DISPATCH.name)
                    add(ReservationStatus.PENDING_PAYMENT.name)
                    add(ReservationFilterKey.DISPATCHED.name)
                    add(ReservationStatus.EXPIRED_RELEASED.name)
                    if (cancelledCount > 0 || state.reservationFilter.equals(ReservationStatus.CANCELLED.name, ignoreCase = true)) {
                        add(ReservationStatus.CANCELLED.name)
                    }
                    add(ReservationFilterKey.ALL.name)
                }
                filters.forEach { filter ->
                    val count = when (filter) {
                        ReservationFilterKey.ALL.name -> state.reservationGroups.size
                        ReservationFilterKey.ACTIVE.name -> state.actionableOrdersCount
                        ReservationFilterKey.NEEDS_DISPATCH.name -> state.needsDispatchCount
                        ReservationStatus.PENDING_PAYMENT.name -> state.pendingHoldsCount
                        ReservationFilterKey.DISPATCHED.name -> state.reservationGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && it.isDispatched }
                        ReservationStatus.CANCELLED.name -> cancelledCount
                        else -> state.reservationGroups.count { it.status.equals(filter, ignoreCase = true) }
                    }
                    val chipLabel = when (filter) {
                        ReservationFilterKey.ACTIVE.name -> ReservationFilterKey.ACTIVE.name
                        ReservationFilterKey.NEEDS_DISPATCH.name -> "NEEDS DISPATCH"
                        ReservationStatus.PENDING_PAYMENT.name -> "ON HOLD"
                        ReservationFilterKey.DISPATCHED.name -> ReservationFilterKey.DISPATCHED.name
                        ReservationStatus.EXPIRED_RELEASED.name -> "RELEASED"
                        ReservationStatus.CANCELLED.name -> "CANCELLED"
                        ReservationFilterKey.ALL.name -> ReservationFilterKey.ALL.name
                        else -> filter
                    }
                    FilterChip(
                        label = "$chipLabel ($count)",
                        isSelected = state.reservationFilter.equals(filter, ignoreCase = true),
                        hasAlert = filter in listOf(ReservationFilterKey.NEEDS_DISPATCH.name, ReservationStatus.PENDING_PAYMENT.name) && count > 0,
                        onClick = { viewModel.setReservationFilter(filter) },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        if (state.expiredHoldsCount > 0) {
            ExpiredHoldsBanner(
                expiredCount = state.expiredHoldsCount,
                onReleaseExpired = { viewModel.releaseAllExpiredHolds() },
            )
            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
        }

        // Reservations Table Card
        Card(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            if (state.filteredReservationGroups.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (state.reservationFilter.equals(ReservationFilterKey.ACTIVE.name, ignoreCase = true) || state.reservationFilter.equals(ReservationStatus.PENDING_PAYMENT.name, ignoreCase = true)) {
                            "No active orders or holds."
                        } else {
                            "No orders or holds match filter."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            } else {
                ReservationsTable(
                    reservationGroups = state.filteredReservationGroups,
                    shippingRateOptions = state.shippingRateOptions,
                    onMarkSold = { viewModel.markReservationSold(it) },
                    onMarkDispatched = { res, tracking, carrier -> viewModel.markOrderDispatched(res, tracking, carrier) },
                    onExtendHold = { viewModel.extendHold(it, 7) },
                    onReleaseHold = { viewModel.releaseHold(it) },
                    onReleaseSingleItem = { viewModel.releaseSingleItemHold(it) },
                    onPrintPickingList = { viewModel.printPickingList(it) },
                    onPrintOrderSlip = { viewModel.printOrderSlip(it) },
                    onIssueInvoice = { viewModel.issueInvoice(it) },
                    onPrintShippingLabel = { viewModel.printShippingLabel(it) },
                    onUpdatePostage = { res, rate -> viewModel.updateReservationPostage(res, rate) },
                    dispatchingReservationId = state.dispatchingReservationId,
                    onUndoDispatch = { viewModel.undoOrderDispatched(it) },
                    onRefundOrder = { res, reason, relist -> viewModel.refundOrCancelPaidOrder(res, reason, relist) },
                )
            }
        }
    }
}

@Composable
private fun ReservationsTable(
    reservationGroups: List<ReservationOrderGroup>,
    shippingRateOptions: List<ShippingRateOption>,
    onMarkSold: (BackofficeReservation) -> Unit,
    onMarkDispatched: (BackofficeReservation, String?, String?) -> Unit,
    onExtendHold: (BackofficeReservation) -> Unit,
    onReleaseHold: (BackofficeReservation) -> Unit,
    onReleaseSingleItem: (BackofficeReservation) -> Unit,
    onPrintPickingList: (BackofficeReservation) -> Unit,
    onPrintOrderSlip: (BackofficeReservation) -> Unit,
    onIssueInvoice: (BackofficeReservation) -> Unit,
    onPrintShippingLabel: (BackofficeReservation) -> Unit,
    onUpdatePostage: (BackofficeReservation, Double) -> Unit,
    dispatchingReservationId: String? = null,
    onUndoDispatch: (BackofficeReservation) -> Unit = {},
    onRefundOrder: (BackofficeReservation, String?, Boolean) -> Unit = { _, _, _ -> },
) {
    var expandedGroupKey by remember { mutableStateOf<String?>(null) }
    val pageSize = 50
    val listState = rememberLazyListState()
    var visibleLimit by remember(reservationGroups) {
        mutableStateOf(minOf(pageSize, reservationGroups.size))
    }
    val visibleGroups = remember(reservationGroups, visibleLimit) {
        reservationGroups.take(visibleLimit)
    }

    LaunchedEffect(listState, reservationGroups.size, visibleLimit) {
        if (visibleLimit >= reservationGroups.size) return@LaunchedEffect
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }.collect { lastVisibleIndex ->
            if (lastVisibleIndex >= visibleLimit - 10 && visibleLimit < reservationGroups.size) {
                visibleLimit = minOf(reservationGroups.size, visibleLimit + pageSize)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "orders_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = Dimens.paddingMedium, vertical = Dimens.paddingSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Ref / SKU", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.1f).padding(end = 8.dp))
                Text("Order / Item(s)", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(2.6f).padding(end = 24.dp))
                Text("Buyer & Contact", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.8f).padding(end = 12.dp))
                Text("Amount", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.95f).padding(end = 8.dp))
                Text("Order Date", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.95f).padding(end = 8.dp))
                Text("Status", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(0.9f).padding(end = 8.dp))
                Text("Actions", fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1.7f))
            }
            HorizontalDivider()
        }

        items(
            items = visibleGroups,
            key = { it.groupKey },
        ) { group ->
            val isExpanded = expandedGroupKey == group.groupKey
            ReservationOrderGroupRow(
                group = group,
                isExpanded = isExpanded,
                shippingRateOptions = shippingRateOptions,
                dispatchingReservationId = dispatchingReservationId,
                onToggleExpand = { expandedGroupKey = if (isExpanded) null else group.groupKey },
                onMarkSold = onMarkSold,
                onMarkDispatched = onMarkDispatched,
                onExtendHold = onExtendHold,
                onReleaseHold = onReleaseHold,
                onReleaseSingleItem = onReleaseSingleItem,
                onPrintPickingList = onPrintPickingList,
                onPrintOrderSlip = onPrintOrderSlip,
                onIssueInvoice = onIssueInvoice,
                onPrintShippingLabel = onPrintShippingLabel,
                onUpdatePostage = onUpdatePostage,
                onUndoDispatch = onUndoDispatch,
                onRefundOrder = onRefundOrder,
            )
        }

        if (visibleLimit < reservationGroups.size) {
            item(key = "orders_pagination_footer") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.paddingMedium, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Showing ${visibleGroups.size} of ${reservationGroups.size} orders (scroll to load more)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                visibleLimit = minOf(reservationGroups.size, visibleLimit + pageSize)
                            },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Load $pageSize More", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { visibleLimit = reservationGroups.size },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Show All (${reservationGroups.size})", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OrderPrintMenuButton(
    onPrintPickingList: () -> Unit,
    onPrintOrderSlip: () -> Unit,
    onIssueInvoice: () -> Unit,
    onPrintShippingLabel: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Print", fontSize = 11.sp)
            Spacer(modifier = Modifier.width(2.dp))
            Icon(Icons.Outlined.ExpandMore, contentDescription = null, modifier = Modifier.size(13.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Picking List", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Outlined.FormatListNumbered, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = {
                    expanded = false
                    onPrintPickingList()
                },
            )
            DropdownMenuItem(
                text = { Text("Packing Slip", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = {
                    expanded = false
                    onPrintOrderSlip()
                },
            )
            DropdownMenuItem(
                text = { Text("Invoice (PDF / Email)", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = {
                    expanded = false
                    onIssueInvoice()
                },
            )
            DropdownMenuItem(
                text = { Text("Shipping Label", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Outlined.LocalShipping, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = {
                    expanded = false
                    onPrintShippingLabel()
                },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Print Dispatch Pack (Slip + Label)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                leadingIcon = { Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp)) },
                onClick = {
                    expanded = false
                    onPrintOrderSlip()
                    onPrintShippingLabel()
                },
            )
        }
    }
}

@Composable
private fun ExpiredHoldsBanner(
    expiredCount: Int,
    onReleaseExpired: () -> Unit,
) {
    var showConfirmDialog by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(OmnixColors.Error.copy(alpha = 0.08f))
            .border(1.dp, OmnixColors.Error.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.HourglassBottom, contentDescription = null, tint = OmnixColors.Error, modifier = Modifier.size(16.dp))
            Text(
                text = if (expiredCount == 1) {
                    "1 customer hold has passed its expiry date."
                } else {
                    "$expiredCount customer holds have passed their expiry date."
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = OmnixColors.Error,
            )
        }
        OutlinedButton(
            onClick = { showConfirmDialog = true },
            shape = RoundedCornerShape(6.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Release Expired Holds ($expiredCount)",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixColors.Error,
            )
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Release Expired Holds?", fontWeight = FontWeight.Bold, color = OmnixNavy) },
            text = {
                Text(
                    text = "This will release $expiredCount overdue hold${if (expiredCount == 1) "" else "s"} and restore the reserved item(s) back to Active in Omnix and on Storefront. If a buyer's payment is still in transit, extend their hold instead.",
                    fontSize = 12.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onReleaseExpired()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Error),
                ) {
                    Text("Release Expired Holds")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}


