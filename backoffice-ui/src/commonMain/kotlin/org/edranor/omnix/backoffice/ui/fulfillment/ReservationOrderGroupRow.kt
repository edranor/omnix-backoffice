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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Paid
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.StatusBadge
import org.edranor.omnix.backoffice.util.CurrencyFormatter

@Composable
internal fun ReservationOrderGroupRow(
    group: ReservationOrderGroup,
    isExpanded: Boolean,
    shippingRateOptions: List<ShippingRateOption>,
    dispatchingReservationId: String?,
    onToggleExpand: () -> Unit,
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
    onUndoDispatch: (BackofficeReservation) -> Unit,
    onRefundOrder: (BackofficeReservation, String?, Boolean) -> Unit = { _, _, _ -> },
    onAddItemsToOrder: (ReservationOrderGroup) -> Unit = {},
) {
    val res = group.primaryReservation
    val sym = CurrencyFormatter.symbolFor(group.currency)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
            .background(if (isExpanded) OmnixNavy.copy(alpha = 0.04f) else Color.Transparent),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.paddingMedium, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReservationOrderSummaryCells(group = group, res = res, sym = sym)
            ReservationOrderRowActions(
                group = group,
                res = res,
                isExpanded = isExpanded,
                dispatchingReservationId = dispatchingReservationId,
                onMarkSold = onMarkSold,
                onMarkDispatched = onMarkDispatched,
                onPrintPickingList = onPrintPickingList,
                onPrintOrderSlip = onPrintOrderSlip,
                onIssueInvoice = onIssueInvoice,
                onPrintShippingLabel = onPrintShippingLabel,
                modifier = Modifier.weight(1.7f),
            )
        }

        if (isExpanded) {
            ReservationOrderExpandedDrawer(
                group = group,
                sym = sym,
                shippingRateOptions = shippingRateOptions,
                dispatchingReservationId = dispatchingReservationId,
                onMarkDispatched = onMarkDispatched,
                onExtendHold = onExtendHold,
                onReleaseHold = onReleaseHold,
                onReleaseSingleItem = onReleaseSingleItem,
                onIssueInvoice = onIssueInvoice,
                onUpdatePostage = onUpdatePostage,
                onUndoDispatch = onUndoDispatch,
                onRefundOrder = onRefundOrder,
                onAddItemsToOrder = onAddItemsToOrder,
            )
        }

        HorizontalDivider()
    }
}

@Composable
private fun RowScope.ReservationOrderSummaryCells(
    group: ReservationOrderGroup,
    res: BackofficeReservation,
    sym: String,
) {
    Column(modifier = Modifier.weight(1.1f).padding(end = 8.dp)) {
        if (group.isBasketOrder) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(OmnixNavy)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text("BASKET (${group.itemCount} ITEMS)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Spacer(modifier = Modifier.height(2.dp))
        } else {
            Text(text = res.sku, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
        }
        Text(
            text = "Ref: ${group.orderRef}",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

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
                text = res.itemTitle,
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

    Column(modifier = Modifier.weight(0.95f).padding(end = 8.dp)) {
        Text(
            text = "$sym${CurrencyFormatter.formatDecimal(group.totalAmount)}",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = OmnixNavy,
        )
        Text(
            text = "$sym${CurrencyFormatter.formatDecimal(group.itemsSubtotal)} + $sym${CurrencyFormatter.formatDecimal(group.postageAmount)} P&P",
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

    val isPendingPayment = group.status.uppercase() == ReservationStatus.PENDING_PAYMENT.name
    val isExpiredHold = group.isHoldExpired()
    val orderDateText = group.reservedAt.take(10).ifBlank { "—" }
    Column(modifier = Modifier.weight(0.95f).padding(end = 8.dp)) {
        Text(text = orderDateText, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        if (isPendingPayment && group.holdExpiresAt.isNotBlank()) {
            Text(
                text = if (isExpiredHold) "OVERDUE (${group.holdExpiresAt.take(10)})" else "Exp: ${group.holdExpiresAt.take(10)}",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixColors.Error,
            )
        }
    }

    Box(modifier = Modifier.weight(0.9f).padding(end = 8.dp)) {
        StatusBadge(group.status)
    }
}

@Composable
private fun ReservationOrderRowActions(
    group: ReservationOrderGroup,
    res: BackofficeReservation,
    isExpanded: Boolean,
    dispatchingReservationId: String?,
    onMarkSold: (BackofficeReservation) -> Unit,
    onMarkDispatched: (BackofficeReservation, String?, String?) -> Unit,
    onPrintPickingList: (BackofficeReservation) -> Unit,
    onPrintOrderSlip: (BackofficeReservation) -> Unit,
    onIssueInvoice: (BackofficeReservation) -> Unit,
    onPrintShippingLabel: (BackofficeReservation) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (group.typedStatus == ReservationStatus.PENDING_PAYMENT) {
            val isMarkingPaid = dispatchingReservationId == res.reservationId
            Button(
                onClick = { onMarkSold(res) },
                enabled = !isMarkingPaid,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Success),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                if (isMarkingPaid) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Marking Paid...", fontSize = 11.sp)
                } else {
                    Icon(Icons.Outlined.Paid, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Mark Paid", fontSize = 11.sp)
                }
            }
        } else if (group.typedStatus == ReservationStatus.PAID_SOLD && !group.isDispatched) {
            val isDispatching = dispatchingReservationId == res.reservationId
            Button(
                onClick = { onMarkDispatched(res, null, null) },
                enabled = !isDispatching,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                if (isDispatching) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Color.White)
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
                    .background(OmnixColors.Info.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(text = "DISPATCHED", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = OmnixColors.Info)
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

@Composable
private fun ReservationOrderExpandedDrawer(
    group: ReservationOrderGroup,
    sym: String,
    shippingRateOptions: List<ShippingRateOption>,
    dispatchingReservationId: String?,
    onMarkDispatched: (BackofficeReservation, String?, String?) -> Unit,
    onExtendHold: (BackofficeReservation) -> Unit,
    onReleaseHold: (BackofficeReservation) -> Unit,
    onReleaseSingleItem: (BackofficeReservation) -> Unit,
    onIssueInvoice: (BackofficeReservation) -> Unit,
    onUpdatePostage: (BackofficeReservation, Double) -> Unit,
    onUndoDispatch: (BackofficeReservation) -> Unit,
    onRefundOrder: (BackofficeReservation, String?, Boolean) -> Unit = { _, _, _ -> },
    onAddItemsToOrder: (ReservationOrderGroup) -> Unit = {},
) {
    val res = group.primaryReservation
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = Dimens.paddingMedium, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ReservationOrderMetadataBanner(group = group)
            if (group.status == ReservationStatus.PENDING_PAYMENT.name) {
                Spacer(modifier = Modifier.height(6.dp))
                ReservationPendingPaymentControls(
                    group = group,
                    res = res,
                    shippingRateOptions = shippingRateOptions,
                    onUpdatePostage = onUpdatePostage,
                    onAddItemsToOrder = onAddItemsToOrder,
                    onIssueInvoice = onIssueInvoice,
                    onExtendHold = onExtendHold,
                    onReleaseHold = onReleaseHold,
                )
            } else if (group.typedStatus == ReservationStatus.PAID_SOLD) {
                Spacer(modifier = Modifier.height(6.dp))
                ReservationPaidDispatchControls(
                    group = group,
                    res = res,
                    sym = sym,
                    dispatchingReservationId = dispatchingReservationId,
                    onMarkDispatched = onMarkDispatched,
                    onUndoDispatch = onUndoDispatch,
                    onRefundOrder = onRefundOrder,
                )
            }
            if (group.isBasketOrder) {
                ReservationBasketLineItemsSection(
                    group = group,
                    sym = sym,
                    onReleaseSingleItem = onReleaseSingleItem,
                )
            }
        }
    }
}

@Composable
private fun ReservationOrderMetadataBanner(group: ReservationOrderGroup) {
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
                    Text(text = "Email: ${group.buyerEmail}", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                }
                if (!group.notes.isNullOrBlank()) {
                    Text(text = "Order Notes: ${group.notes}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                } else if (group.typedStatus == ReservationStatus.CANCELLED) {
                    Text(
                        text = "Order Status: Refunded / Cancelled",
                        fontSize = 10.sp,
                        color = OmnixColors.Error,
                    )
                } else if (group.typedStatus == ReservationStatus.EXPIRED_RELEASED) {
                    Text(
                        text = "Hold Status: Released",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline,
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
}

@Composable
private fun ReservationPendingPaymentControls(
    group: ReservationOrderGroup,
    res: BackofficeReservation,
    shippingRateOptions: List<ShippingRateOption>,
    onUpdatePostage: (BackofficeReservation, Double) -> Unit,
    onAddItemsToOrder: (ReservationOrderGroup) -> Unit,
    onIssueInvoice: (BackofficeReservation) -> Unit,
    onExtendHold: (BackofficeReservation) -> Unit,
    onReleaseHold: (BackofficeReservation) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = "Postage Rate:", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
            val rateChoices = shippingRateOptions.map {
                "${it.label} (${CurrencyFormatter.formatMoney(it.amount, group.currency)})" to it.amount
            } + ("Free (${CurrencyFormatter.formatMoney(0.0, group.currency)})" to 0.0)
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
                onClick = { onAddItemsToOrder(group) },
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(13.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add Item", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = { onIssueInvoice(res) },
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(13.dp))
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
}

@Composable
private fun ReservationPaidDispatchControls(
    group: ReservationOrderGroup,
    res: BackofficeReservation,
    sym: String,
    dispatchingReservationId: String?,
    onMarkDispatched: (BackofficeReservation, String?, String?) -> Unit,
    onUndoDispatch: (BackofficeReservation) -> Unit,
    onRefundOrder: (BackofficeReservation, String?, Boolean) -> Unit,
) {
    var trackingInput by remember(group.groupKey, group.trackingNumber) {
        mutableStateOf(group.trackingNumber ?: "")
    }
    var carrierInput by remember(group.groupKey, group.trackingCarrier) {
        mutableStateOf(group.trackingCarrier ?: "Royal Mail")
    }
    var showRefundDialog by remember(group.groupKey) { mutableStateOf(false) }
    val isDispatched = group.isDispatched
    val isBusy = dispatchingReservationId == res.reservationId
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "Dispatch & Tracking:", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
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
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                if (isBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isDispatched) "Updating..." else "Dispatching...", fontSize = 11.sp)
                } else {
                    Text(if (isDispatched) "Update Tracking" else "Confirm Dispatch", fontSize = 11.sp)
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isDispatched) {
                OutlinedButton(
                    onClick = { onUndoDispatch(res) },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(10.dp), strokeWidth = 1.5.dp)
                    } else {
                        Text("Undo Dispatch", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            OutlinedButton(
                onClick = { showRefundDialog = true },
                enabled = !isBusy,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp), tint = OmnixColors.Error)
                Spacer(modifier = Modifier.width(4.dp))
                Text("Refund / Cancel", fontSize = 11.sp, color = OmnixColors.Error)
            }
        }
    }

    if (showRefundDialog) {
        RefundOrderDialog(
            group = group,
            sym = sym,
            onConfirm = { reason, relist ->
                showRefundDialog = false
                onRefundOrder(res, reason, relist)
            },
            onDismiss = { showRefundDialog = false },
        )
    }
}

@Composable
private fun RefundOrderDialog(
    group: ReservationOrderGroup,
    sym: String,
    onConfirm: (reason: String?, relistItems: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var reasonText by remember { mutableStateOf("") }
    var relistItems by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Refund / Cancel Order ${group.orderRef}",
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Buyer: ${group.buyerName} • ${group.itemCount} item${if (group.itemCount == 1) "" else "s"} • $sym${CurrencyFormatter.formatDecimal(group.totalAmount)}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "This marks the order Cancelled/Refunded in BackOffice and Storefront, and removes it from Sales & VAT reports. Remember to issue any PayPal, Stripe, or bank refund in your payment provider.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Reason (optional)", fontSize = 12.sp) },
                    placeholder = { Text("e.g. Buyer return, cancelled before dispatch", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { relistItems = !relistItems },
                ) {
                    Checkbox(
                        checked = relistItems,
                        onCheckedChange = { relistItems = it },
                    )
                    Column {
                        Text(
                            text = "Relist item(s) as Active for sale",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (relistItems) {
                                "Restores item(s) to For Sale in Omnix and Active on Storefront."
                            } else {
                                "Marks item(s) as Ended/Owned instead of relisting (e.g. damaged or lost)."
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(reasonText.trim().takeIf { it.isNotBlank() }, relistItems) },
                colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Error),
            ) {
                Text("Confirm Refund & Cancel")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Keep Order")
            }
        },
    )
}

@Composable
private fun ReservationBasketLineItemsSection(
    group: ReservationOrderGroup,
    sym: String,
    onReleaseSingleItem: (BackofficeReservation) -> Unit,
) {
    Spacer(modifier = Modifier.height(8.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = "Basket Line Items (${group.itemCount} items — Subtotal $sym${CurrencyFormatter.formatDecimal(group.itemsSubtotal)}):",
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
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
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
                        text = lineItem.itemTitle,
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
                        text = "$sym${CurrencyFormatter.formatDecimal(lineItem.agreedPrice)}",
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
