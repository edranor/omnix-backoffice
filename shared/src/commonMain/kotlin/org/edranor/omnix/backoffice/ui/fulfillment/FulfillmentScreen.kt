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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Paid
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.StatusBadge

@Composable
fun FulfillmentScreen(
    viewModel: FulfillmentViewModel,
) {
    val state by viewModel.uiState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(Dimens.paddingLarge),
    ) {
        // Header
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
                    text = "Buyer enquiries, payment reservations, and dispatch slips.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.loadData() }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", tint = OmnixNavy)
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Feedback Banner
        if (state.feedbackMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OmnixNavy.copy(alpha = 0.1f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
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

        // Tabs
        TabRow(
            selectedTabIndex = state.selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = OmnixNavy,
        ) {
            Tab(
                selected = state.selectedTab == 0,
                onClick = { viewModel.selectTab(0) },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Inbox, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Buyer Enquiries Inbox (${state.inquiries.size})", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = state.selectedTab == 1,
                onClick = { viewModel.selectTab(1) },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.HourglassTop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Specimen Holds & Reservations (${state.reservations.size})", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Tab Content
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = OmnixNavy)
            }
        } else if (state.selectedTab == 0) {
            InquiriesInboxTab(
                state = state,
                viewModel = viewModel,
            )
        } else {
            ReservationsTab(
                state = state,
                viewModel = viewModel,
            )
        }
    }

    // Reservation Modal
    if (state.showHoldDialog) {
        val inquiry = state.holdDialogInquiry
        val item = state.holdDialogItemSummary
        val itemId = inquiry?.inventory_item_id ?: item?.inventoryItemId ?: "UNKNOWN"
        val itemTitle = inquiry?.item_title ?: item?.title ?: "Specimen Hold"
        val sku = inquiry?.sku ?: item?.sku ?: ""
        val price = item?.askingPrice ?: 0.0

        ReservationHoldDialog(
            inventoryItemId = itemId,
            itemTitle = itemTitle,
            sku = sku,
            initialPrice = price,
            sourceInquiry = inquiry,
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

@Composable
private fun InquiriesInboxTab(
    state: FulfillmentUiState,
    viewModel: FulfillmentViewModel,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Filters & Search Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = { Text("Search buyer, specimen, or message...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                modifier = Modifier.width(360.dp).height(50.dp),
                singleLine = true,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "UNREAD", "REPLIED", "RESERVED", "CLOSED").forEach { filter ->
                    val isSelected = state.inquiryFilter.equals(filter, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { viewModel.setInquiryFilter(filter) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = filter,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Split Master-Detail Layout
        Row(modifier = Modifier.fillMaxSize()) {
            // Left Master List
            Card(
                modifier = Modifier.width(380.dp).fillMaxHeight(),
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
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.selectInquiry(inquiry) }
                                    .background(if (isSelected) OmnixNavy.copy(alpha = 0.08f) else Color.Transparent)
                                    .padding(Dimens.paddingMedium),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = inquiry.sender_name,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = OmnixNavy,
                                    )
                                    StatusBadge(inquiry.status)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = inquiry.item_title ?: inquiry.sku ?: "General Enquiry",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = inquiry.message,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = inquiry.received_at.take(19).replace('T', ' '),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                )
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
                            fontSize = 14.sp,
                        )
                    }
                } else {
                    InquiryDetailPanel(
                        inquiry = selected,
                        itemSummary = state.selectedInquiryItem,
                        onSaveNotes = { notes -> viewModel.saveInquiryNotes(selected.inquiry_id, notes) },
                        onUpdateStatus = { status -> viewModel.updateInquiryStatus(selected.inquiry_id, status) },
                        onConvertToReservation = { viewModel.openReservationDialogForInquiry(selected) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InquiryDetailPanel(
    inquiry: Storefront_inquiry,
    itemSummary: org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?,
    onSaveNotes: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onConvertToReservation: () -> Unit,
) {
    var notesText by remember(inquiry.inquiry_id) { mutableStateOf(inquiry.seller_reply_notes ?: "") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge)
            .verticalScroll(rememberScrollState()),
    ) {
        // Specimen Info Header Card
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(OmnixNavy.copy(alpha = 0.05f))
                .border(1.dp, OmnixNavy.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                .padding(Dimens.paddingMedium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(OmnixNavy),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Sell, contentDescription = null, tint = Color.White)
                }
                Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = inquiry.sku ?: itemSummary?.sku ?: "SKU PENDING",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        if (itemSummary?.askingPrice != null) {
                            Text(
                                text = "Price: £%.2f".format(itemSummary.askingPrice),
                                fontWeight = FontWeight.Bold,
                                color = OmnixNavy,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    Text(
                        text = inquiry.item_title ?: itemSummary?.title ?: "Specimen Enquiry",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    // Storage Location Indicator
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = OmnixNavy,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Storage Location: ${itemSummary?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified"}",
                            fontSize = 12.sp,
                            color = OmnixNavy,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Sender & Message
        Card(
            shape = RoundedCornerShape(8.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
        ) {
            Column(modifier = Modifier.padding(Dimens.paddingMedium)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(text = inquiry.sender_name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (!inquiry.sender_email.isNullOrBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.outline)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = inquiry.sender_email, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                    StatusBadge(inquiry.status)
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = inquiry.message,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Internal Notes
        Text(text = "Internal Notes & Dispatch Directives", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = notesText,
            onValueChange = { notesText = it },
            placeholder = { Text("Write private seller notes or buyer agreements here...") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 4,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            OutlinedButton(onClick = { onSaveNotes(notesText) }) {
                Text("Save Notes")
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingLarge))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Action Buttons Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onUpdateStatus("REPLIED") }) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Mark Replied")
                }
                OutlinedButton(onClick = { onUpdateStatus("CLOSED") }) {
                    Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Close")
                }
            }

            Button(
                onClick = onConvertToReservation,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Icon(Icons.Outlined.HourglassTop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Reserve")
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
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = { Text("Search reservation ref, buyer, or SKU...") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                modifier = Modifier.width(360.dp).height(50.dp),
                singleLine = true,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "PENDING_PAYMENT", "PAID_SOLD", "EXPIRED_RELEASED").forEach { filter ->
                    val isSelected = state.reservationFilter.equals(filter, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { viewModel.setReservationFilter(filter) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = filter.replace('_', ' '),
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Reservations List
        Card(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            if (state.filteredReservations.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No active specimen reservations.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(Dimens.paddingMedium)) {
                    items(state.filteredReservations) { res ->
                        ReservationCard(
                            reservation = res,
                            onMarkSold = { viewModel.markReservationSold(res) },
                            onExtendHold = { viewModel.extendHold(res, 7) },
                            onReleaseHold = { viewModel.releaseHold(res) },
                            onPrintOrderSlip = { viewModel.printOrderSlip(res) },
                        )
                        Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReservationCard(
    reservation: Storefront_reservation,
    onMarkSold: () -> Unit,
    onExtendHold: () -> Unit,
    onReleaseHold: () -> Unit,
    onPrintOrderSlip: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(Dimens.paddingMedium)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = reservation.sku,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "• Ref: ${reservation.reservation_id}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                StatusBadge(reservation.status)
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = reservation.item_title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Details Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(text = "Buyer: ${reservation.buyer_name}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    if (!reservation.buyer_email.isNullOrBlank()) {
                        Text(text = "Email: ${reservation.buyer_email}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                    }
                    if (!reservation.buyer_postal_address.isNullOrBlank()) {
                        Text(
                            text = "Address: ${reservation.buyer_postal_address.replace("\n", ", ")}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    val sym = if (reservation.currency == "GBP") "£" else if (reservation.currency == "EUR") "€" else "$"
                    Text(
                        text = "$sym%.2f".format(reservation.agreed_price + reservation.postage_amount),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Method: ${reservation.payment_method.replace('_', ' ')}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Text(
                        text = "Hold Expires: ${reservation.hold_expires_at.take(10)}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (reservation.status == "PENDING_PAYMENT") Color(0xFFC62828) else MaterialTheme.colorScheme.outline,
                    )
                }
            }

            if (!reservation.notes.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Notes: ${reservation.notes}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            // Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Print Slip Button
                OutlinedButton(onClick = onPrintOrderSlip) {
                    Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Print Order Slip / Invoice")
                }

                if (reservation.status == "PENDING_PAYMENT") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onExtendHold) {
                            Text("Extend Hold (+7d)")
                        }
                        OutlinedButton(onClick = onReleaseHold) {
                            Text("Release Hold")
                        }
                        Button(
                            onClick = onMarkSold,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                        ) {
                            Icon(Icons.Outlined.Paid, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Payment Cleared -> Mark SOLD")
                        }
                    }
                }
            }
        }
    }
}
