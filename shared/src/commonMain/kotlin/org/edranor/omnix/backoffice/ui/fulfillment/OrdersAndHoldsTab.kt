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
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Warning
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
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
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
                listOf("ACTIVE", "NEEDS_DISPATCH", ReservationStatus.PENDING_PAYMENT.name, "DISPATCHED", "EXPIRED_RELEASED", "ALL").forEach { filter ->
                    val count = when (filter) {
                        "ALL" -> state.reservationGroups.size
                        "ACTIVE" -> state.actionableOrdersCount
                        "NEEDS_DISPATCH" -> state.needsDispatchCount
                        ReservationStatus.PENDING_PAYMENT.name -> state.pendingHoldsCount
                        "DISPATCHED" -> state.reservationGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && it.isDispatched }
                        else -> state.reservationGroups.count { it.status.equals(filter, ignoreCase = true) }
                    }
                    val chipLabel = when (filter) {
                        "ACTIVE" -> "ACTIVE"
                        "NEEDS_DISPATCH" -> "NEEDS DISPATCH"
                        ReservationStatus.PENDING_PAYMENT.name -> "ON HOLD"
                        "DISPATCHED" -> "DISPATCHED"
                        "EXPIRED_RELEASED" -> "RELEASED"
                        "ALL" -> "ALL"
                        else -> filter
                    }
                    FilterChip(
                        label = "$chipLabel ($count)",
                        isSelected = state.reservationFilter.equals(filter, ignoreCase = true),
                        hasAlert = filter in listOf("NEEDS_DISPATCH", ReservationStatus.PENDING_PAYMENT.name) && count > 0,
                        onClick = { viewModel.setReservationFilter(filter) },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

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
                        text = if (state.reservationFilter.equals("ACTIVE", ignoreCase = true) || state.reservationFilter.equals(ReservationStatus.PENDING_PAYMENT.name, ignoreCase = true)) {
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
                )
            }
        }
    }
}

@Composable
private fun ReservationsTable(
    reservationGroups: List<ReservationOrderGroup>,
    shippingRateOptions: List<ShippingRateOption>,
    onMarkSold: (Storefront_reservation) -> Unit,
    onMarkDispatched: (Storefront_reservation, String?, String?) -> Unit,
    onExtendHold: (Storefront_reservation) -> Unit,
    onReleaseHold: (Storefront_reservation) -> Unit,
    onReleaseSingleItem: (Storefront_reservation) -> Unit,
    onPrintPickingList: (Storefront_reservation) -> Unit,
    onPrintOrderSlip: (Storefront_reservation) -> Unit,
    onIssueInvoice: (Storefront_reservation) -> Unit,
    onPrintShippingLabel: (Storefront_reservation) -> Unit,
    onUpdatePostage: (Storefront_reservation, Double) -> Unit,
    dispatchingReservationId: String? = null,
    onUndoDispatch: (Storefront_reservation) -> Unit = {},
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
            val res = group.primaryReservation
            val isExpanded = expandedGroupKey == group.groupKey
            val sym = if (group.currency == "GBP") "£" else if (group.currency == "EUR") "€" else "$"

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expandedGroupKey = if (isExpanded) null else group.groupKey }
                    .background(if (isExpanded) OmnixNavy.copy(alpha = 0.04f) else Color.Transparent),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.paddingMedium, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Ref / SKU
                    Column(modifier = Modifier.weight(1.1f).padding(end = 8.dp)) {
                        if (group.isBasketOrder) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(OmnixNavy)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "BASKET (${group.itemCount} ITEMS)",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Ref: ${group.orderRef}",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = res.sku,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = OmnixNavy,
                            )
                            Text(
                                text = "Ref: ${group.orderRef}",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Order / Item(s)
                    Column(modifier = Modifier.weight(2.6f).padding(end = 24.dp)) {
                        if (group.isBasketOrder) {
                            Text(
                                text = "Direct Basket Order — ${group.itemCount} Items",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OmnixNavy,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = res.item_title,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!res.notes.isNullOrBlank()) {
                                Text(
                                    text = "Notes: ${res.notes}",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Buyer & Contact
                    Column(modifier = Modifier.weight(1.8f).padding(end = 12.dp)) {
                        Text(
                            text = group.buyerName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val contactSub = group.buyerEmail?.takeIf { it.isNotBlank() }
                            ?: group.buyerPostalAddress?.replace('\n', ' ')?.takeIf { it.isNotBlank() }
                        if (contactSub != null) {
                            Text(
                                text = contactSub,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    // Amount
                    Column(modifier = Modifier.weight(0.95f).padding(end = 8.dp)) {
                        Text(
                            text = "$sym%.2f".format(group.totalAmount),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        Text(
                            text = "$sym%.2f + $sym%.2f P&P".format(group.itemsSubtotal, group.postageAmount),
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                        Text(
                            text = group.paymentMethod.replace('_', ' '),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                    }

                    // Order Date (and Hold Expires if pending payment)
                    val isPendingPayment = group.status.uppercase() == ReservationStatus.PENDING_PAYMENT.name
                    val orderDateText = group.reservedAt.take(10).ifBlank { "—" }
                    Column(modifier = Modifier.weight(0.95f).padding(end = 8.dp)) {
                        Text(
                            text = orderDateText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (isPendingPayment && group.holdExpiresAt.isNotBlank()) {
                            Text(
                                text = "Exp: ${group.holdExpiresAt.take(10)}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = OmnixColors.Error,
                            )
                        }
                    }

                    // Status
                    Box(modifier = Modifier.weight(0.9f).padding(end = 8.dp)) {
                        StatusBadge(group.status)
                    }

                    // Actions (Primary stage CTA + consolidated Print dropdown + Expand chevron)
                    Row(
                        modifier = Modifier.weight(1.7f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (group.typedStatus == ReservationStatus.PENDING_PAYMENT) {
                            Button(
                                onClick = { onMarkSold(res) },
                                colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Success),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Outlined.Paid, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Mark Paid", fontSize = 11.sp)
                            }
                        } else if (group.typedStatus == ReservationStatus.PAID_SOLD && !group.isDispatched) {
                            val isDispatching = dispatchingReservationId == res.reservation_id
                            Button(
                                onClick = { onMarkDispatched(res, null, null) },
                                enabled = !isDispatching,
                                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                if (isDispatching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Dispatching...", fontSize = 11.sp)
                                } else {
                                    Icon(Icons.Outlined.LocalShipping, contentDescription = null, modifier = Modifier.size(13.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Dispatch", fontSize = 11.sp)
                                }
                            }
                        } else if (group.typedStatus == ReservationStatus.PAID_SOLD && group.isDispatched) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF1565C0).copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = "DISPATCHED",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF1565C0),
                                )
                            }
                        }

                        OrderPrintMenuButton(
                            onPrintPickingList = { onPrintPickingList(res) },
                            onPrintOrderSlip = { onPrintOrderSlip(res) },
                            onIssueInvoice = { onIssueInvoice(res) },
                            onPrintShippingLabel = { onPrintShippingLabel(res) },
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        Icon(
                            imageVector = if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (isExpanded) "Collapse" else "Expand",
                            tint = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                // Expanded Drawer with detailed address, notes, postage zone selector, hold/dispatch management, basket items, and timestamps
                if (isExpanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(horizontal = Dimens.paddingMedium, vertical = 8.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SelectionContainer {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        group.buyerPostalAddress?.takeIf { it.isNotBlank() }?.let { postalAddress ->
                                            Text(
                                                text = "Postal Address: ${postalAddress.replace("\n", ", ")}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        if (!group.buyerEmail.isNullOrBlank()) {
                                            Text(
                                                text = "Email: ${group.buyerEmail}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.outline,
                                            )
                                        }
                                        if (!group.notes.isNullOrBlank()) {
                                            Text(
                                                text = "Order Notes: ${group.notes}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        val dateLabel = if (group.status.uppercase() == ReservationStatus.PENDING_PAYMENT.name) "Hold Placed" else "Order Date"
                                        Text(
                                            text = "$dateLabel: ${group.reservedAt.take(19).replace('T', ' ')}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                        if (group.status.uppercase() == ReservationStatus.PENDING_PAYMENT.name) {
                                            Text(
                                                text = "Hold Expires: ${group.holdExpiresAt.take(19).replace('T', ' ')}",
                                                fontSize = 10.sp,
                                                color = OmnixColors.Error,
                                            )
                                        } else {
                                            Text(
                                                text = "Payment Status: Paid / Order Finalized",
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.outline,
                                            )
                                        }
                                    }
                                }
                            }
                            if (group.status == ReservationStatus.PENDING_PAYMENT.name) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "Postage Rate:",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = OmnixNavy,
                                        )
                                        val rateChoices = shippingRateOptions.map {
                                            "${it.label} (£%.2f)".format(it.amount) to it.amount
                                        } + ("Free (£0.00)" to 0.0)
                                        rateChoices.forEach { (label, rate) ->
                                            val isCurrentRate = kotlin.math.abs(group.postageAmount - rate) < 0.005
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(if (isCurrentRate) OmnixNavy else MaterialTheme.colorScheme.surface)
                                                    .clickable { onUpdatePostage(res, rate) }
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                            ) {
                                                Text(
                                                    text = label,
                                                    fontSize = 10.sp,
                                                    fontWeight = if (isCurrentRate) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isCurrentRate) Color.White else MaterialTheme.colorScheme.onSurface,
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = { onIssueInvoice(res) },
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(13.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Issue Invoice", fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { onExtendHold(res) },
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Icon(Icons.Outlined.HourglassTop, contentDescription = null, modifier = Modifier.size(13.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Extend Hold (+7d)", fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { onReleaseHold(res) },
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Release Hold", fontSize = 11.sp, color = OmnixColors.Error)
                                        }
                                    }
                                }
                            } else if (group.typedStatus == ReservationStatus.PAID_SOLD) {
                                var trackingInput by remember(group.groupKey, group.trackingNumber) {
                                    mutableStateOf(group.trackingNumber ?: "")
                                }
                                var carrierInput by remember(group.groupKey, group.trackingCarrier) {
                                    mutableStateOf(group.trackingCarrier ?: "Royal Mail")
                                }
                                val isDispatched = group.isDispatched
                                val isUndoing = dispatchingReservationId == res.reservation_id
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = "Dispatch & Tracking:",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = OmnixNavy,
                                        )
                                        OutlinedTextField(
                                            value = carrierInput,
                                            onValueChange = { carrierInput = it },
                                            placeholder = { Text("Carrier", fontSize = 11.sp) },
                                            singleLine = true,
                                            modifier = Modifier.width(130.dp),
                                            shape = RoundedCornerShape(6.dp),
                                        )
                                        OutlinedTextField(
                                            value = trackingInput,
                                            onValueChange = { trackingInput = it },
                                            placeholder = { Text("Tracking Number (optional)", fontSize = 11.sp) },
                                            singleLine = true,
                                            modifier = Modifier.width(220.dp),
                                            shape = RoundedCornerShape(6.dp),
                                        )
                                        Button(
                                            onClick = { onMarkDispatched(res, trackingInput, carrierInput) },
                                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        ) {
                                            Text(if (isDispatched) "Update Tracking" else "Confirm Dispatch", fontSize = 11.sp)
                                        }
                                    }

                                    if (isDispatched) {
                                        OutlinedButton(
                                            onClick = { onUndoDispatch(res) },
                                            enabled = !isUndoing,
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        ) {
                                            if (isUndoing) {
                                                CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 1.5.dp)
                                            } else {
                                                Text("Undo Dispatch", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }

                            if (group.isBasketOrder) {
                                Spacer(modifier = Modifier.height(8.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Basket Line Items (${group.itemCount} items — Subtotal $sym%.2f):".format(group.itemsSubtotal),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = OmnixNavy,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    group.items.forEachIndexed { idx, lineItem ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = "${idx + 1}.",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.outline,
                                                    modifier = Modifier.width(24.dp),
                                                )
                                                Text(
                                                    text = lineItem.sku,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = OmnixNavy,
                                                    modifier = Modifier.width(96.dp),
                                                )
                                                Text(
                                                    text = lineItem.item_title,
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = "$sym%.2f".format(lineItem.agreed_price),
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = OmnixNavy,
                                                )
                                                if (lineItem.status == ReservationStatus.PENDING_PAYMENT.name) {
                                                    OutlinedButton(
                                                        onClick = { onReleaseSingleItem(lineItem) },
                                                        shape = RoundedCornerShape(4.dp),
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                                        modifier = Modifier.height(22.dp),
                                                    ) {
                                                        Text("Remove Item", fontSize = 9.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
            }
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
                leadingIcon = { Icon(Icons.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(16.dp)) },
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


