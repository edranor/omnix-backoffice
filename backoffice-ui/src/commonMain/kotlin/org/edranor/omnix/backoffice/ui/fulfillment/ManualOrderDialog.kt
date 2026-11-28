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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize
import org.edranor.omnix.backoffice.util.CurrencyFormatter

private val MANUAL_PAYMENT_METHODS = listOf(
    "OTHER" to "Cash / Fair / Card",
    "BACS" to "Bank Transfer",
    "CHEQUE" to "Cheque",
    "POSTAL_ORDER" to "Postal Order",
    "PAYPAL_INVOICE" to "PayPal",
)

@Composable
internal fun ManualOrderDialog(
    candidates: List<ManualOrderItemCandidate>,
    shippingRateOptions: List<ShippingRateOption>,
    onConfirm: (CreateManualOrderRequest) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val selectedLines = remember { mutableStateMapOf<String, ManualOrderItemCandidate>() }
    val priceOverrides = remember { mutableStateMapOf<String, String>() }

    var markPaidImmediately by remember { mutableStateOf(true) }
    var markDispatchedImmediately by remember { mutableStateOf(true) }
    var holdDaysText by remember { mutableStateOf("14") }
    var paymentMethod by remember { mutableStateOf("OTHER") }
    var postageText by remember { mutableStateOf("0.00") }
    var buyerName by remember { mutableStateOf("") }
    var buyerEmail by remember { mutableStateOf("") }
    var buyerAddress by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val filteredCandidates = remember(candidates, searchQuery, selectedLines.size) {
        val q = searchQuery.trim()
        candidates.filter { item ->
            !selectedLines.containsKey(item.inventoryItemId) && (
                q.isBlank() ||
                    item.sku.contains(q, ignoreCase = true) ||
                    item.title.contains(q, ignoreCase = true)
                )
        }.take(40)
    }

    val orderCurrency = selectedLines.values.firstOrNull()?.currency?.ifBlank { "GBP" } ?: "GBP"
    val orderCurrencySymbol = CurrencyFormatter.symbolFor(orderCurrency)
    val subtotal = selectedLines.values.sumOf { item ->
        priceOverrides[item.inventoryItemId]?.toDoubleOrNull() ?: item.askingPrice
    }
    val postage = postageText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val total = subtotal + postage

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(modifier = Modifier.omnixDialogSize(maxWidth = 740.dp, maxHeight = 800.dp)) {
            Column(
                modifier = Modifier
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "New Manual / Fair Order",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Record an in-person, coin fair, phone, or email sale (single or multi-item). Automatically updates Omnix, Storefront, and Sales Reports.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                ManualOrderItemPickerSection(
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    filteredCandidates = filteredCandidates,
                    selectedLines = selectedLines.values.toList(),
                    priceOverrides = priceOverrides,
                    onAddItem = { item ->
                        selectedLines[item.inventoryItemId] = item
                        priceOverrides[item.inventoryItemId] = CurrencyFormatter.formatDecimal(item.askingPrice)
                    },
                    onRemoveItem = { id ->
                        selectedLines.remove(id)
                        priceOverrides.remove(id)
                    },
                    onPriceChange = { id, text -> priceOverrides[id] = text },
                )

                HorizontalDivider()

                ManualOrderModeAndPaymentSection(
                    markPaidImmediately = markPaidImmediately,
                    onMarkPaidChange = { markPaidImmediately = it },
                    markDispatchedImmediately = markDispatchedImmediately,
                    onMarkDispatchedChange = { markDispatchedImmediately = it },
                    holdDaysText = holdDaysText,
                    onHoldDaysChange = { holdDaysText = it },
                    paymentMethod = paymentMethod,
                    onPaymentMethodChange = { paymentMethod = it },
                    shippingRateOptions = shippingRateOptions,
                    currencySymbol = orderCurrencySymbol,
                    postageText = postageText,
                    onPostageChange = { postageText = it },
                )

                HorizontalDivider()

                ManualOrderBuyerFieldsSection(
                    buyerName = buyerName,
                    onBuyerNameChange = { buyerName = it },
                    buyerEmail = buyerEmail,
                    onBuyerEmailChange = { buyerEmail = it },
                    buyerAddress = buyerAddress,
                    onBuyerAddressChange = { buyerAddress = it },
                    notes = notes,
                    onNotesChange = { notes = it },
                )

                errorMessage?.let { err ->
                    Text(text = err, fontSize = 12.sp, color = OmnixColors.Error, fontWeight = FontWeight.SemiBold)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Order Total: ${CurrencyFormatter.formatMoney(total, orderCurrency)}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        Text(
                            text = "${selectedLines.size} item${if (selectedLines.size == 1) "" else "s"} • Subtotal ${CurrencyFormatter.formatMoney(subtotal, orderCurrency)} + Postage ${CurrencyFormatter.formatMoney(postage, orderCurrency)}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                        Button(
                            onClick = {
                                if (selectedLines.isEmpty()) {
                                    errorMessage = "Add at least one item to the order."
                                    return@Button
                                }
                                if (buyerName.isBlank()) {
                                    errorMessage = "Buyer Name is required (e.g. 'Walk-in Buyer' or collector name)."
                                    return@Button
                                }
                                val lines = selectedLines.values.map { item ->
                                    val parsed = priceOverrides[item.inventoryItemId]?.toDoubleOrNull()
                                    if (parsed == null || parsed < 0.0) {
                                        errorMessage = "Enter a valid price for ${item.sku}."
                                        return@Button
                                    }
                                    ManualOrderLineRequest(
                                        inventoryItemId = item.inventoryItemId,
                                        sku = item.sku,
                                        itemTitle = item.title,
                                        agreedPrice = parsed,
                                        currency = item.currency,
                                    )
                                }
                                errorMessage = null
                                onConfirm(
                                    CreateManualOrderRequest(
                                        items = lines,
                                        buyerName = buyerName.trim(),
                                        buyerEmail = buyerEmail.trim().takeIf { it.isNotBlank() },
                                        buyerPostalAddress = buyerAddress.trim().takeIf { it.isNotBlank() },
                                        paymentMethod = paymentMethod,
                                        postageAmount = postage,
                                        markPaidImmediately = markPaidImmediately,
                                        markDispatchedImmediately = markPaidImmediately && markDispatchedImmediately,
                                        holdDurationDays = holdDaysText.toIntOrNull()?.coerceIn(1, 90) ?: 14,
                                        notes = notes.trim().takeIf { it.isNotBlank() },
                                    ),
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text(if (markPaidImmediately) "Create Paid Order" else "Create Hold Order")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddItemsToOrderDialog(
    group: ReservationOrderGroup,
    candidates: List<ManualOrderItemCandidate>,
    onConfirm: (List<ManualOrderLineRequest>) -> Unit,
    onDismiss: () -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val selectedLines = remember { mutableStateMapOf<String, ManualOrderItemCandidate>() }
    val priceOverrides = remember { mutableStateMapOf<String, String>() }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    val filteredCandidates = remember(candidates, searchQuery, selectedLines.size) {
        val q = searchQuery.trim()
        candidates.filter { item ->
            !selectedLines.containsKey(item.inventoryItemId) && (
                q.isBlank() ||
                    item.sku.contains(q, ignoreCase = true) ||
                    item.title.contains(q, ignoreCase = true)
                )
        }.take(40)
    }

    val addedSubtotal = selectedLines.values.sumOf { item ->
        priceOverrides[item.inventoryItemId]?.toDoubleOrNull() ?: item.askingPrice
    }
    val newTotal = group.totalAmount + addedSubtotal

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(modifier = Modifier.omnixDialogSize(maxWidth = 680.dp, maxHeight = 700.dp)) {
            Column(
                modifier = Modifier
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Add Items to Order ${group.orderRef}",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Buyer: ${group.buyerName} • Current order: ${group.itemCount} item${if (group.itemCount == 1) "" else "s"} (${CurrencyFormatter.formatMoney(group.totalAmount, group.currency)} incl. P&P). Added items will be reserved under this order.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                ManualOrderItemPickerSection(
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    filteredCandidates = filteredCandidates,
                    selectedLines = selectedLines.values.toList(),
                    priceOverrides = priceOverrides,
                    onAddItem = { item ->
                        selectedLines[item.inventoryItemId] = item
                        priceOverrides[item.inventoryItemId] = CurrencyFormatter.formatDecimal(item.askingPrice)
                    },
                    onRemoveItem = { id ->
                        selectedLines.remove(id)
                        priceOverrides.remove(id)
                    },
                    onPriceChange = { id, text -> priceOverrides[id] = text },
                    sectionTitle = "Select Items to Add",
                )

                errorMessage?.let { err ->
                    Text(text = err, fontSize = 12.sp, color = OmnixColors.Error, fontWeight = FontWeight.SemiBold)
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "New Order Total: ${CurrencyFormatter.formatMoney(newTotal, group.currency)}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        Text(
                            text = "+${selectedLines.size} item${if (selectedLines.size == 1) "" else "s"} (${CurrencyFormatter.formatMoney(addedSubtotal, group.currency)})",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                        Button(
                            enabled = !isSubmitting,
                            onClick = {
                                if (selectedLines.isEmpty()) {
                                    errorMessage = "Select at least one item to add."
                                    return@Button
                                }
                                val lines = selectedLines.values.map { item ->
                                    val parsed = priceOverrides[item.inventoryItemId]?.toDoubleOrNull()
                                    if (parsed == null || !parsed.isFinite() || parsed < 0.0) {
                                        val label = item.sku.ifBlank { item.title }
                                        errorMessage = "Enter a valid price for $label."
                                        return@Button
                                    }
                                    ManualOrderLineRequest(
                                        inventoryItemId = item.inventoryItemId,
                                        sku = item.sku,
                                        itemTitle = item.title,
                                        agreedPrice = parsed,
                                        currency = item.currency.ifBlank { group.currency },
                                    )
                                }
                                errorMessage = null
                                isSubmitting = true
                                onConfirm(lines)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text(if (isSubmitting) "Adding..." else "Add to Order")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ManualOrderItemPickerSection(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    filteredCandidates: List<ManualOrderItemCandidate>,
    selectedLines: List<ManualOrderItemCandidate>,
    priceOverrides: Map<String, String>,
    onAddItem: (ManualOrderItemCandidate) -> Unit,
    onRemoveItem: (String) -> Unit,
    onPriceChange: (String, String) -> Unit,
    sectionTitle: String = "1. Select Items",
) {
    Text(sectionTitle, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchChange,
        placeholder = { Text("Search available stock by SKU or title...", fontSize = 12.sp) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    if (filteredCandidates.isEmpty()) {
        Text(
            text = "No matching available items found.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 140.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
        ) {
            LazyColumn {
                items(filteredCandidates, key = { it.inventoryItemId }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAddItem(item) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.sku.ifBlank { "Unlisted" }, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = OmnixNavy, modifier = Modifier.width(96.dp))
                            Text(item.title, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(CurrencyFormatter.formatMoney(item.askingPrice, item.currency), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Outlined.Add, contentDescription = "Add", tint = OmnixNavy, modifier = Modifier.size(16.dp))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }

    if (selectedLines.isNotEmpty()) {
        Text("Selected Items (${selectedLines.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            selectedLines.forEach { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(OmnixNavy.copy(alpha = 0.05f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(item.sku.ifBlank { "Unlisted" }, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = OmnixNavy, modifier = Modifier.width(90.dp))
                    Text(item.title, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        value = priceOverrides[item.inventoryItemId] ?: CurrencyFormatter.formatDecimal(item.askingPrice),
                        onValueChange = { onPriceChange(item.inventoryItemId, it) },
                        label = { Text("Price", fontSize = 10.sp) },
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                    IconButton(onClick = { onRemoveItem(item.inventoryItemId) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Remove", tint = OmnixColors.Error, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualOrderModeAndPaymentSection(
    markPaidImmediately: Boolean,
    onMarkPaidChange: (Boolean) -> Unit,
    markDispatchedImmediately: Boolean,
    onMarkDispatchedChange: (Boolean) -> Unit,
    holdDaysText: String,
    onHoldDaysChange: (String) -> Unit,
    paymentMethod: String,
    onPaymentMethodChange: (String) -> Unit,
    shippingRateOptions: List<ShippingRateOption>,
    currencySymbol: String,
    postageText: String,
    onPostageChange: (String) -> Unit,
) {
    Text("2. Payment & Fulfillment", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ModePill("Paid Now (Fair / Direct)", selected = markPaidImmediately) { onMarkPaidChange(true) }
        ModePill("Hold (Awaiting Payment)", selected = !markPaidImmediately) { onMarkPaidChange(false) }
        if (markPaidImmediately) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable { onMarkDispatchedChange(!markDispatchedImmediately) },
            ) {
                Checkbox(checked = markDispatchedImmediately, onCheckedChange = onMarkDispatchedChange)
                Text("Handed over in person (Dispatched)", fontSize = 11.sp)
            }
        } else {
            OutlinedTextField(
                value = holdDaysText,
                onValueChange = onHoldDaysChange,
                label = { Text("Hold Days", fontSize = 10.sp) },
                singleLine = true,
                modifier = Modifier.width(96.dp),
            )
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Method:", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        MANUAL_PAYMENT_METHODS.forEach { (code, label) ->
            ModePill(label = label, selected = paymentMethod == code) { onPaymentMethodChange(code) }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = postageText,
            onValueChange = onPostageChange,
            label = { Text("Postage ($currencySymbol)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.width(120.dp),
        )
        ModePill("Free / Collection (${currencySymbol}0.00)", selected = (postageText.toDoubleOrNull() ?: 0.0) == 0.0) {
            onPostageChange("0.00")
        }
        shippingRateOptions.take(2).forEach { opt ->
            val formatted = CurrencyFormatter.formatDecimal(opt.amount)
            ModePill("${opt.label} ($currencySymbol$formatted)", selected = postageText == formatted) {
                onPostageChange(formatted)
            }
        }
    }
}

@Composable
private fun ManualOrderBuyerFieldsSection(
    buyerName: String,
    onBuyerNameChange: (String) -> Unit,
    buyerEmail: String,
    onBuyerEmailChange: (String) -> Unit,
    buyerAddress: String,
    onBuyerAddressChange: (String) -> Unit,
    notes: String,
    onNotesChange: (String) -> Unit,
) {
    Text("3. Buyer Details", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = buyerName,
            onValueChange = onBuyerNameChange,
            label = { Text("Buyer Name *", fontSize = 11.sp) },
            placeholder = { Text("e.g. John Smith or Walk-in Buyer", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = buyerEmail,
            onValueChange = onBuyerEmailChange,
            label = { Text("Email (optional)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = buyerAddress,
            onValueChange = onBuyerAddressChange,
            label = { Text("Postal Address (optional)", fontSize = 11.sp) },
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = notes,
            onValueChange = onNotesChange,
            label = { Text("Order Notes (optional)", fontSize = 11.sp) },
            placeholder = { Text("e.g. London Coin Fair, cash paid", fontSize = 11.sp) },
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}
