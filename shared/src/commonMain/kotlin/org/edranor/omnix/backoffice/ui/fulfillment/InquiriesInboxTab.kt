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
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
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


internal fun isInquiryOnHold(
    inquiry: Storefront_inquiry,
    reservations: List<Storefront_reservation>,
): Boolean {
    return inquiry.status.uppercase() in listOf("CONVERTED", "CONVERTED_TO_HOLD", "RESERVED") ||
        reservations.any { res ->
            res.status.uppercase() in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") && (
                res.source_inquiry_id == inquiry.inquiry_id ||
                    (!inquiry.inventory_item_id.isNullOrBlank() && res.inventory_item_id == inquiry.inventory_item_id) ||
                    (!inquiry.sku.isNullOrBlank() && res.sku.equals(inquiry.sku, ignoreCase = true))
                )
        }
}

@Composable
internal fun InquiriesInboxTab(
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
                        res.status.uppercase() in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") && (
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


