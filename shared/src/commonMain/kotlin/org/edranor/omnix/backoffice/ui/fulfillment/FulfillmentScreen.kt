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
                    .background(OmnixColors.Warning.copy(alpha = 0.08f))
                    .border(1.dp, OmnixColors.Warning.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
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
                            tint = OmnixColors.Warning,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Action Required (${state.totalActionableCount}):",
                            color = OmnixColors.Warning,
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
                                isActive = state.selectedTab == 1 && state.reservationFilter.equals(ReservationStatus.PENDING_PAYMENT.name, ignoreCase = true),
                                onClick = {
                                    viewModel.selectTab(1)
                                    viewModel.setReservationFilter(ReservationStatus.PENDING_PAYMENT.name)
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
                    CreateReservationRequest(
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
                    ),
                )
            },
            onDismiss = { viewModel.closeReservationDialog() },
        )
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
                        .background(OmnixColors.Warning)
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
            .background(if (isActive) OmnixColors.Warning else OmnixColors.Warning.copy(alpha = 0.14f))
            .border(1.dp, OmnixColors.Warning.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isActive) Color.White else OmnixColors.Warning,
        )
    }
}

@Composable
internal fun FilterChip(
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
                    hasAlert -> OmnixColors.Warning.copy(alpha = 0.12f)
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
            )
            .let { mod ->
                if (hasAlert && !isSelected) {
                    mod.border(1.dp, OmnixColors.Warning.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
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
                hasAlert -> OmnixColors.Warning
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

