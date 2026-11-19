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
import java.net.URLEncoder

@Composable
fun FulfillmentScreen(
    viewModel: FulfillmentViewModel,
) {
    val state by viewModel.uiState.collectAsState()
    var inspectingItem by remember { mutableStateOf<WarehouseItemSummary?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(Dimens.paddingLarge),
    ) {
        // Header with Tab Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Enquiries & Orders",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Buyer enquiries, customer holds, and dispatch slips.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                // Compact Header Tabs
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(4.dp),
                ) {
                    TabButton(
                        title = "Buyer Enquiries",
                        count = state.inquiries.size,
                        alertCount = state.unreadInquiriesCount,
                        isSelected = state.selectedTab == 0,
                        onClick = { viewModel.selectTab(0) },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    TabButton(
                        title = "Orders & Holds",
                        count = state.reservationGroups.size,
                        alertCount = state.actionableOrdersCount,
                        isSelected = state.selectedTab == 1,
                        onClick = {
                            viewModel.selectTab(1)
                            if (state.actionableOrdersCount == 0 && state.reservationFilter.equals("ACTIVE", ignoreCase = true)) {
                                viewModel.setReservationFilter("ALL")
                            }
                        },
                    )
                }

                Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                IconButton(
                    onClick = { viewModel.syncAndLoad() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Refresh",
                        tint = OmnixNavy,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Action Required Alert Banner (explains the Orders nav badge count clearly)
        if (state.totalActionableCount > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFE65100).copy(alpha = 0.08f))
                    .border(1.dp, Color(0xFFE65100).copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = "Action Required",
                            tint = Color(0xFFE65100),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Action Required (${state.totalActionableCount}):",
                            color = Color(0xFFE65100),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.unreadInquiriesCount > 0) {
                            val label = if (state.unreadInquiriesCount == 1) {
                                "1 Unread Enquiry"
                            } else {
                                "${state.unreadInquiriesCount} Unread Enquiries"
                            }
                            ActionAlertPill(
                                label = label,
                                isActive = state.selectedTab == 0 && state.inquiryFilter.equals("UNREAD", ignoreCase = true),
                                onClick = {
                                    viewModel.selectTab(0)
                                    viewModel.setInquiryFilter("UNREAD")
                                },
                            )
                        }
                        if (state.needsDispatchCount > 0) {
                            val label = if (state.needsDispatchCount == 1) {
                                "1 Order Needs Dispatch"
                            } else {
                                "${state.needsDispatchCount} Orders Need Dispatch"
                            }
                            ActionAlertPill(
                                label = label,
                                isActive = state.selectedTab == 1 && state.reservationFilter.equals("NEEDS_DISPATCH", ignoreCase = true),
                                onClick = {
                                    viewModel.selectTab(1)
                                    viewModel.setReservationFilter("NEEDS_DISPATCH")
                                },
                            )
                        }
                        if (state.pendingHoldsCount > 0) {
                            val label = if (state.pendingHoldsCount == 1) {
                                "1 Customer Hold Awaiting Payment"
                            } else {
                                "${state.pendingHoldsCount} Customer Holds Awaiting Payment"
                            }
                            ActionAlertPill(
                                label = label,
                                isActive = state.selectedTab == 1 && state.reservationFilter.equals("PENDING_PAYMENT", ignoreCase = true),
                                onClick = {
                                    viewModel.selectTab(1)
                                    viewModel.setReservationFilter("PENDING_PAYMENT")
                                },
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
        }

        // Feedback Banner
        if (state.feedbackMessage != null) {
            androidx.compose.runtime.LaunchedEffect(state.feedbackMessage) {
                kotlinx.coroutines.delay(4500L)
                viewModel.dismissFeedback()
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OmnixNavy.copy(alpha = 0.1f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.feedbackMessage ?: "",
                        color = OmnixNavy,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                    IconButton(
                        onClick = { viewModel.dismissFeedback() },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = OmnixNavy, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
        }

        // Tab Content
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = OmnixNavy)
            }
        } else if (state.selectedTab == 0) {
            InquiriesInboxTab(
                state = state,
                viewModel = viewModel,
                onInspectItem = { inspectingItem = it },
            )
        } else {
            ReservationsTab(
                state = state,
                viewModel = viewModel,
            )
        }
    }

    // Item Inspection Modal
    inspectingItem?.let { item ->
        InventoryDetailsDialog(
            item = item,
            onPublish = null,
            onDismiss = { inspectingItem = null },
        )
    }

    // Place Item on Hold Modal
    if (state.showHoldDialog) {
        val inquiry = state.holdDialogInquiry
        val item = state.holdDialogItemSummary
        val itemId = inquiry?.inventory_item_id ?: item?.inventoryItemId ?: "UNKNOWN"
        val itemTitle = inquiry?.item_title ?: item?.title ?: "Item Hold"
        val sku = inquiry?.sku ?: item?.sku ?: ""
        val price = item?.askingPrice ?: 0.0
        val derivedDesc = item?.toDerivedDescription()

        ReservationHoldDialog(
            inventoryItemId = itemId,
            itemTitle = itemTitle,
            sku = sku,
            initialPrice = price,
            itemDescription = derivedDesc,
            sourceInquiry = inquiry,
            shippingRateOptions = state.shippingRateOptions,
            onConfirmReservation = { days, agreedPrice, postage, method, name, email, addr, notes ->
                viewModel.createReservation(
                    inventoryItemId = itemId,
                    itemTitle = itemTitle,
                    sku = sku,
                    agreedPrice = agreedPrice,
                    postageAmount = postage,
                    paymentMethod = method,
                    holdDurationDays = days,
                    buyerName = name,
                    buyerEmail = email,
                    buyerPostalAddress = addr,
                    notes = notes,
                    sourceInquiryId = inquiry?.inquiry_id,
                )
            },
            onDismiss = { viewModel.closeReservationDialog() },
        )
    }
}

private fun isInquiryOnHold(
    inquiry: Storefront_inquiry,
    reservations: List<Storefront_reservation>,
): Boolean {
    return inquiry.status.uppercase() in listOf("CONVERTED", "CONVERTED_TO_HOLD", "RESERVED") ||
        reservations.any { res ->
            res.status.uppercase() in listOf("PENDING_PAYMENT", "PAID_SOLD") && (
                res.source_inquiry_id == inquiry.inquiry_id ||
                    (!inquiry.inventory_item_id.isNullOrBlank() && res.inventory_item_id == inquiry.inventory_item_id) ||
                    (!inquiry.sku.isNullOrBlank() && res.sku.equals(inquiry.sku, ignoreCase = true))
                )
        }
}

@Composable
private fun InquiriesInboxTab(
    state: FulfillmentUiState,
    viewModel: FulfillmentViewModel,
    onInspectItem: (WarehouseItemSummary) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Filters & Search Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = "Search buyer, item, or message...",
                modifier = Modifier.width(320.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL", "UNREAD", "REPLIED", "RESERVED", "CLOSED").forEach { filter ->
                    val count = when (filter) {
                        "ALL" -> state.inquiries.size
                        "UNREAD" -> state.unreadInquiriesCount
                        "RESERVED" -> state.inquiries.count { isInquiryOnHold(it, state.reservations) }
                        else -> state.inquiries.count { it.status.equals(filter, ignoreCase = true) }
                    }
                    val displayLabel = if (filter == "RESERVED") "ON HOLD" else filter
                    FilterChip(
                        label = "$displayLabel ($count)",
                        isSelected = state.inquiryFilter.equals(filter, ignoreCase = true),
                        hasAlert = filter == "UNREAD" && count > 0,
                        onClick = { viewModel.setInquiryFilter(filter) },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Split Master-Detail Layout
        Row(modifier = Modifier.fillMaxSize()) {
            // Left Master List (High Density)
            Card(
                modifier = Modifier.width(340.dp).fillMaxHeight(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                if (state.filteredInquiries.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No enquiries match filter.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.filteredInquiries) { inquiry ->
                            val isSelected = state.selectedInquiry?.inquiry_id == inquiry.inquiry_id
                            val isThisInqReserved = isInquiryOnHold(inquiry, state.reservations)
                            val isUnread = inquiry.status.equals("UNREAD", ignoreCase = true) && !isThisInqReserved

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .clickable { viewModel.selectInquiry(inquiry) }
                                    .background(
                                        when {
                                            isSelected -> OmnixNavy.copy(alpha = 0.08f)
                                            isUnread -> OmnixBlue.copy(alpha = 0.04f)
                                            else -> Color.Transparent
                                        },
                                    ),
                            ) {
                                // Unread / Selected Left Accent Bar
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .background(
                                            when {
                                                isSelected -> OmnixNavy
                                                isUnread -> OmnixBlue
                                                else -> Color.Transparent
                                            },
                                        ),
                                )

                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = inquiry.sender_name,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = OmnixNavy,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        StatusBadge(
                                            if (isThisInqReserved && inquiry.status.uppercase() in listOf("UNREAD", "READ")) {
                                                "RESERVED"
                                            } else {
                                                inquiry.status
                                            },
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = inquiry.item_title ?: inquiry.sku ?: "General Enquiry",
                                            fontSize = 12.sp,
                                            fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = inquiry.received_at.take(10),
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = inquiry.message,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(Dimens.spacingMedium))

            // Right Detail Panel
            Card(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                val selected = state.selectedInquiry
                if (selected == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Select an enquiry from the list to review details.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    val activeHold = state.reservations.firstOrNull { res ->
                        res.status.uppercase() in listOf("PENDING_PAYMENT", "PAID_SOLD") && (
                            res.source_inquiry_id == selected.inquiry_id ||
                                (!selected.inventory_item_id.isNullOrBlank() && res.inventory_item_id == selected.inventory_item_id) ||
                                (!selected.sku.isNullOrBlank() && res.sku.equals(selected.sku, ignoreCase = true))
                            )
                    }

                    InquiryDetailPanel(
                        inquiry = selected,
                        itemSummary = state.selectedInquiryItem,
                        isReserved = state.isSelectedInquiryReserved,
                        activeHold = activeHold,
                        onSaveNotes = { notes -> viewModel.saveInquiryNotes(selected.inquiry_id, notes) },
                        onUpdateStatus = { status -> viewModel.updateInquiryStatus(selected.inquiry_id, status) },
                        onConvertToReservation = { viewModel.openReservationDialogForInquiry(selected) },
                        onInspectItem = { state.selectedInquiryItem?.let(onInspectItem) },
                        onViewHoldInTab = {
                            val searchKey = activeHold?.reservation_id ?: selected.sku ?: selected.inventory_item_id ?: ""
                            viewModel.setReservationFilter("ALL")
                            viewModel.setSearchQuery(searchKey)
                            viewModel.selectTab(1)
                        },
                        onReleaseHold = { activeHold?.let { viewModel.releaseHold(it) } },
                        onPrintPickingList = { activeHold?.let { viewModel.printPickingList(it) } },
                        onPrintOrderSlip = { activeHold?.let { viewModel.printOrderSlip(it) } },
                        onIssueInvoice = { activeHold?.let { viewModel.issueInvoice(it) } },
                        onPrintShippingLabel = { activeHold?.let { viewModel.printShippingLabel(it) } },
                        onBuildMailtoUrl = { email, name, sku, title -> viewModel.buildEnquiryMailtoUrl(email, name, sku, title) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InquiryDetailPanel(
    inquiry: Storefront_inquiry,
    itemSummary: WarehouseItemSummary?,
    isReserved: Boolean = false,
    activeHold: Storefront_reservation? = null,
    onSaveNotes: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onConvertToReservation: () -> Unit,
    onInspectItem: () -> Unit = {},
    onViewHoldInTab: () -> Unit = {},
    onReleaseHold: () -> Unit = {},
    onPrintPickingList: (() -> Unit)? = null,
    onPrintOrderSlip: (() -> Unit)? = null,
    onIssueInvoice: (() -> Unit)? = null,
    onPrintShippingLabel: (() -> Unit)? = null,
    onBuildMailtoUrl: ((String, String, String?, String?) -> String)? = null,
) {
    var notesText by remember(inquiry.inquiry_id) { mutableStateOf(inquiry.seller_reply_notes ?: "") }
    val uriHandler = LocalUriHandler.current
    val derivedDescription = remember(itemSummary) { itemSummary?.toDerivedDescription() }
    val primaryTitle = inquiry.item_title ?: itemSummary?.title ?: derivedDescription ?: "Item Enquiry"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.paddingMedium),
    ) {
        // 1. Pinned Top Item Info Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(OmnixNavy.copy(alpha = 0.05f))
                .border(1.dp, OmnixNavy.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                .let { mod -> if (itemSummary != null) mod.clickable { onInspectItem() } else mod }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(OmnixNavy),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Sell, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = inquiry.sku ?: itemSummary?.sku ?: "SKU PENDING",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = OmnixNavy,
                            )
                            if (isReserved) {
                                Spacer(modifier = Modifier.width(6.dp))
                                StatusBadge("RESERVED")
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (itemSummary?.askingPrice != null) {
                                Text(
                                    text = "Price: £%.2f".format(itemSummary.askingPrice),
                                    fontWeight = FontWeight.Bold,
                                    color = OmnixNavy,
                                    fontSize = 13.sp,
                                )
                            }
                            if (itemSummary != null) {
                                OutlinedButton(
                                    onClick = onInspectItem,
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Icon(Icons.Outlined.Info, contentDescription = "Inspect Item", modifier = Modifier.size(12.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Inspect", fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    Text(
                        text = primaryTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!derivedDescription.isNullOrBlank() && derivedDescription != primaryTitle) {
                        Text(
                            text = derivedDescription,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = OmnixNavy,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Storage: ${itemSummary?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified"}",
                                fontSize = 11.sp,
                                color = OmnixNavy,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (activeHold != null) {
                            Text(
                                text = "Held for ${activeHold.buyer_name} (Expires ${activeHold.hold_expires_at.take(10)})",
                                fontSize = 11.sp,
                                color = Color(0xFFE65100),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 2. Flex Buyer & Message Card (Fills available height and scrolls internally)
        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SelectionContainer(modifier = Modifier.weight(1f, fill = false)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = inquiry.sender_name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            if (!inquiry.sender_email.isNullOrBlank()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "<${inquiry.sender_email}>",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!inquiry.sender_email.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    val mailto = onBuildMailtoUrl?.invoke(
                                        inquiry.sender_email,
                                        inquiry.sender_name,
                                        inquiry.sku ?: itemSummary?.sku,
                                        primaryTitle,
                                    ) ?: "mailto:${inquiry.sender_email}"
                                    runCatching {
                                        uriHandler.openUri(mailto)
                                    }
                                },
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(24.dp),
                            ) {
                                Icon(Icons.Outlined.Email, contentDescription = "Reply via Email", modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Reply via Email", fontSize = 10.sp)
                            }
                        }
                        Text(
                            text = inquiry.received_at.take(19).replace('T', ' '),
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        StatusBadge(inquiry.status)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            text = inquiry.message,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3. Pinned Bottom Internal Notes + Action Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "Internal Notes & Dispatch Directives", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            OutlinedButton(
                onClick = { onSaveNotes(notesText) },
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(26.dp),
            ) {
                Text("Save Notes", fontSize = 11.sp)
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        OutlinedTextField(
            value = notesText,
            onValueChange = { notesText = it },
            placeholder = { Text("Private seller notes or buyer agreements...", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp, max = 72.dp),
            maxLines = 2,
            shape = RoundedCornerShape(6.dp),
        )

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(8.dp))

        // Action Buttons Row (Pinned at Bottom)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { onUpdateStatus("REPLIED") },
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Mark Replied", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { onUpdateStatus("CLOSED") },
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Close", fontSize = 11.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isReserved) {
                    if (activeHold != null && activeHold.status == "PENDING_PAYMENT") {
                        OutlinedButton(
                            onClick = onReleaseHold,
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Release Hold", fontSize = 11.sp)
                        }
                    }
                    if (onPrintPickingList != null || onPrintOrderSlip != null || onIssueInvoice != null || onPrintShippingLabel != null) {
                        OrderPrintMenuButton(
                            onPrintPickingList = { onPrintPickingList?.invoke() },
                            onPrintOrderSlip = { onPrintOrderSlip?.invoke() },
                            onIssueInvoice = { onIssueInvoice?.invoke() },
                            onPrintShippingLabel = { onPrintShippingLabel?.invoke() },
                        )
                    }
                    OutlinedButton(
                        onClick = onViewHoldInTab,
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("View Hold", fontSize = 11.sp)
                    }
                }

                Button(
                    onClick = onConvertToReservation,
                    enabled = !isReserved,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OmnixNavy,
                        disabledContainerColor = Color(0xFFE65100).copy(alpha = 0.15f),
                        disabledContentColor = Color(0xFFE65100),
                    ),
                ) {
                    Icon(
                        if (isReserved) Icons.Outlined.HourglassBottom else Icons.Outlined.HourglassTop,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isReserved) "On Hold" else "Hold", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun ReservationsTab(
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
                listOf("ACTIVE", "NEEDS_DISPATCH", "PENDING_PAYMENT", "DISPATCHED", "EXPIRED_RELEASED", "ALL").forEach { filter ->
                    val count = when (filter) {
                        "ALL" -> state.reservationGroups.size
                        "ACTIVE" -> state.actionableOrdersCount
                        "NEEDS_DISPATCH" -> state.needsDispatchCount
                        "PENDING_PAYMENT" -> state.pendingHoldsCount
                        "DISPATCHED" -> state.reservationGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && it.isDispatched }
                        else -> state.reservationGroups.count { it.status.equals(filter, ignoreCase = true) }
                    }
                    val chipLabel = when (filter) {
                        "ACTIVE" -> "ACTIVE"
                        "NEEDS_DISPATCH" -> "NEEDS DISPATCH"
                        "PENDING_PAYMENT" -> "ON HOLD"
                        "DISPATCHED" -> "DISPATCHED"
                        "EXPIRED_RELEASED" -> "RELEASED"
                        "ALL" -> "ALL"
                        else -> filter
                    }
                    FilterChip(
                        label = "$chipLabel ($count)",
                        isSelected = state.reservationFilter.equals(filter, ignoreCase = true),
                        hasAlert = filter in listOf("NEEDS_DISPATCH", "PENDING_PAYMENT") && count > 0,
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
                        text = if (state.reservationFilter.equals("ACTIVE", ignoreCase = true) || state.reservationFilter.equals("PENDING_PAYMENT", ignoreCase = true)) {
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
                    val isPendingPayment = group.status.uppercase() == "PENDING_PAYMENT"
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
                                color = Color(0xFFC62828),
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
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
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
                                        if (!group.buyerPostalAddress.isNullOrBlank()) {
                                            Text(
                                                text = "Postal Address: ${group.buyerPostalAddress!!.replace("\n", ", ")}",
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
                                        val dateLabel = if (group.status.uppercase() == "PENDING_PAYMENT") "Hold Placed" else "Order Date"
                                        Text(
                                            text = "$dateLabel: ${group.reservedAt.take(19).replace('T', ' ')}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.outline,
                                        )
                                        if (group.status.uppercase() == "PENDING_PAYMENT") {
                                            Text(
                                                text = "Hold Expires: ${group.holdExpiresAt.take(19).replace('T', ' ')}",
                                                fontSize = 10.sp,
                                                color = Color(0xFFC62828),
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
                            if (group.status == "PENDING_PAYMENT") {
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
                                            Text("Release Hold", fontSize = 11.sp, color = Color(0xFFC62828))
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
                                                if (lineItem.status == "PENDING_PAYMENT") {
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
private fun OrderPrintMenuButton(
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

@Composable
private fun TabButton(
    title: String,
    count: Int,
    alertCount: Int = 0,
    isSelected: Boolean,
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
            Text(
                text = if (alertCount > 0) title else "$title ($count)",
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (alertCount > 0) {
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFE65100))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "$alertCount",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionAlertPill(
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (isActive) Color(0xFFE65100) else Color(0xFFE65100).copy(alpha = 0.14f))
            .border(1.dp, Color(0xFFE65100).copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isActive) Color.White else Color(0xFFE65100),
        )
    }
}

@Composable
private fun FilterChip(
    label: String,
    isSelected: Boolean,
    hasAlert: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    isSelected -> OmnixNavy
                    hasAlert -> Color(0xFFE65100).copy(alpha = 0.12f)
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .let { mod ->
                if (hasAlert && !isSelected) {
                    mod.border(1.dp, Color(0xFFE65100).copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                } else {
                    mod
                }
            }
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (isSelected || hasAlert) FontWeight.Bold else FontWeight.Normal,
            color = when {
                isSelected -> Color.White
                hasAlert -> Color(0xFFE65100)
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}
