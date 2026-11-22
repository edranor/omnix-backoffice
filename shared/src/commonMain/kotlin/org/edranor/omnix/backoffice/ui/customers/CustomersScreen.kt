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

package org.edranor.omnix.backoffice.ui.customers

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VerifiedUser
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.formatNumismaticTitle
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField

@Composable
fun CustomersScreen(
    viewModel: CustomersViewModel,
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
                    text = "Storefront Customers",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Manage verified customer accounts, saved delivery addresses, Pay by Invoice approvals, and account access.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.pendingInvoiceApprovalCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFFFF8E1))
                            .border(1.dp, Color(0xFFFFE082), RoundedCornerShape(8.dp))
                            .clickable { viewModel.setFilter("INVOICE_REQUESTED") }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = "${state.pendingInvoiceApprovalCount} Invoice Approval Request(s)",
                            color = OmnixColors.Warning,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        )
                    }
                }

                OutlinedButton(
                    onClick = { viewModel.loadCustomers() },
                    enabled = !state.isLoading,
                ) {
                    if (state.isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh", modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh", fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Feedback Banner
        if (state.feedbackMessage != null) {
            if (!state.isError) {
                androidx.compose.runtime.LaunchedEffect(state.feedbackMessage) {
                    kotlinx.coroutines.delay(4500L)
                    viewModel.dismissFeedback()
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.isError) Color(0xFFFFEBEE) else OmnixNavy.copy(alpha = 0.1f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.feedbackMessage ?: "",
                        color = if (state.isError) OmnixColors.Error else OmnixNavy,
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

        // Filter Bar & Search
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSearchField(
                value = state.searchQuery,
                onValueChange = { viewModel.setSearchQuery(it) },
                placeholder = "Search name, email, postcode...",
                modifier = Modifier.width(340.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val allCount = state.customers.size
                val reqCount = state.customers.count { it.invoiceRequested && !it.invoiceApproved && it.status != "BLOCKED" }
                val appCount = state.customers.count { it.invoiceApproved }
                val blkCount = state.customers.count { it.status.equals("BLOCKED", ignoreCase = true) }

                listOf(
                    "ALL" to "ALL ($allCount)",
                    "INVOICE_REQUESTED" to "INVOICE REQUESTED ($reqCount)",
                    "INVOICE_APPROVED" to "INVOICE APPROVED ($appCount)",
                    "BLOCKED" to "BLOCKED ($blkCount)",
                ).forEach { (key, label) ->
                    val isSelected = state.selectedFilter.equals(key, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { viewModel.setFilter(key) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Master-Detail Content
        Row(modifier = Modifier.fillMaxSize()) {
            // Left Pane: Customer List (weight 0.42f)
            Card(
                modifier = Modifier.weight(0.42f).fillMaxHeight(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                if (state.filteredCustomers.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (state.customers.isEmpty()) {
                                "No registered customers found on Storefront yet."
                            } else {
                                "No customers match the current filter."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.filteredCustomers, key = { it.id }) { customer ->
                            val isSelected = state.selectedCustomer?.id == customer.id
                            CustomerListRow(
                                customer = customer,
                                isSelected = isSelected,
                                onClick = { viewModel.selectCustomer(customer) },
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(Dimens.spacingMedium))

            // Right Pane: Selected Customer Detail (weight 0.58f)
            Card(
                modifier = Modifier.weight(0.58f).fillMaxHeight(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                val selected = state.selectedCustomer
                if (selected == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Select a customer to view account details and manage permissions.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    CustomerDetailPane(
                        customer = selected,
                        customerOrders = state.selectedCustomerOrders,
                        onSetInvoiceApproval = { approved -> viewModel.setInvoiceApproval(selected, approved) },
                        onSetBlocked = { blocked -> viewModel.setCustomerBlocked(selected, blocked) },
                        onSaveNotes = { notes -> viewModel.saveCustomerNotes(selected, notes) },
                        onResetPassword = { newPassword -> viewModel.resetCustomerPassword(selected, newPassword) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomerListRow(
    customer: StorefrontCustomerDto,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val isBlocked = customer.status.equals("BLOCKED", ignoreCase = true)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) OmnixNavy.copy(alpha = 0.08f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = customer.fullName,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = if (isBlocked) OmnixColors.Error else OmnixNavy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${customer.orderCount} order(s) • £%.2f".format(customer.totalSpentGbp),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = customer.email,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isBlocked) {
                SmallBadge("BLOCKED", OmnixColors.Error, Color(0xFFFFEBEE))
            } else if (customer.status.equals("LEGACY_UNCLAIMED", ignoreCase = true)) {
                SmallBadge("UNCLAIMED", OmnixColors.Warning, Color(0xFFFFF3E0))
            } else if (customer.emailVerified) {
                SmallBadge("VERIFIED", OmnixColors.Success, Color(0xFFE8F5E9))
            } else {
                SmallBadge("UNVERIFIED", Color(0xFF757575), Color(0xFFEEEEEE))
            }

            if (customer.invoiceApproved) {
                SmallBadge("INVOICE APPROVED", OmnixNavy, OmnixNavy.copy(alpha = 0.1f))
            } else if (customer.invoiceRequested) {
                SmallBadge("INVOICE REQUESTED", OmnixColors.Warning, Color(0xFFFFF3E0))
            }
        }
    }
}

@Composable
private fun CustomerDetailPane(
    customer: StorefrontCustomerDto,
    customerOrders: List<StorefrontOrderDto>,
    onSetInvoiceApproval: (Boolean) -> Unit,
    onSetBlocked: (Boolean) -> Unit,
    onSaveNotes: (String) -> Unit,
    onResetPassword: (String) -> Unit = {},
) {
    val isBlocked = customer.status.equals("BLOCKED", ignoreCase = true)
    var notesInput by remember(customer.id, customer.notes) { mutableStateOf(customer.notes ?: "") }
    var showPasswordReset by remember(customer.id) { mutableStateOf(false) }
    var newPasswordInput by remember(customer.id) { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge)
            .verticalScroll(rememberScrollState()),
    ) {
        // Top Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Outlined.Person, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(22.dp))
                        Text(
                            text = customer.fullName,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = customer.email + (customer.phone?.takeIf { it.isNotBlank() }?.let { "  •  Tel: $it" } ?: ""),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Registered: ${customer.createdAt.take(19).replace('T', ' ')}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = {
                        showPasswordReset = !showPasswordReset
                        if (showPasswordReset && newPasswordInput.isBlank()) {
                            val rand = (1000..9999).random()
                            newPasswordInput = "Coins-$rand!"
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LockReset,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset Password", fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = { onSetBlocked(!isBlocked) },
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = if (isBlocked) OmnixColors.Success else OmnixColors.Error,
                    ),
                ) {
                    Icon(
                        imageVector = if (isBlocked) Icons.Outlined.CheckCircle else Icons.Outlined.Block,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isBlocked) "Unblock Account" else "Block Account", fontSize = 12.sp)
                }
            }
        }

        if (showPasswordReset) {
            Spacer(modifier = Modifier.height(12.dp))
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OmnixNavy.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = OmnixNavy.copy(alpha = 0.05f)),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Outlined.LockReset, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Reset Storefront Password for ${customer.fullName}",
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = OmnixNavy,
                            )
                        }
                        IconButton(onClick = { showPasswordReset = false }, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(15.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Set a temporary password (minimum 8 characters) to share with ${customer.email}.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newPasswordInput,
                            onValueChange = { newPasswordInput = it },
                            label = { Text("New / Temporary Password", fontSize = 12.sp) },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = {
                                val rand = (1000..9999).random()
                                newPasswordInput = "Coins-$rand!"
                            },
                        ) {
                            Text("Generate", fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                onResetPassword(newPasswordInput)
                                showPasswordReset = false
                            },
                            enabled = newPasswordInput.trim().length >= 8,
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text("Set Password", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Summary Stats Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatPill(
                label = "Email Status",
                value = if (customer.emailVerified) "Verified" else "Pending Code",
                valueColor = if (customer.emailVerified) OmnixColors.Success else OmnixColors.Warning,
                modifier = Modifier.weight(1f),
            )
            StatPill(
                label = "Orders Placed",
                value = "${customer.orderCount} (£%.2f)".format(customer.totalSpentGbp),
                valueColor = OmnixNavy,
                modifier = Modifier.weight(1f),
            )
            StatPill(
                label = "Abandoned Checkouts",
                value = customer.abandonedLockCount.toString(),
                valueColor = if (customer.abandonedLockCount >= 3) OmnixColors.Error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Pay by Invoice Approval Card
        val highlightRequest = customer.invoiceRequested && !customer.invoiceApproved
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = if (highlightRequest) Color(0xFFFFB74D) else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(10.dp),
                ),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (highlightRequest) Color(0xFFFFF8E1) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            Icons.Outlined.VerifiedUser,
                            contentDescription = null,
                            tint = if (highlightRequest) OmnixColors.Warning else OmnixNavy,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Pay by Invoice Privilege (Bank Transfer / Cheque / Postal Order)",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = if (highlightRequest) OmnixColors.Warning else OmnixNavy,
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when {
                            customer.invoiceApproved -> "Approved (${customer.invoiceApprovedAt?.take(10) ?: "active"}). Customer can place 14-day invoice holds at checkout."
                            customer.invoiceRequested -> "Customer has requested approval to Pay by Invoice (${customer.invoiceRequestedAt?.take(16)?.replace('T', ' ') ?: "pending"})."
                            else -> "Standard online-only checkout (PayPal / Stripe). Toggle to grant Pay by Invoice privilege."
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                if (highlightRequest) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { onSetInvoiceApproval(false) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = OmnixColors.Error),
                            border = androidx.compose.foundation.BorderStroke(1.dp, OmnixColors.Error.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text("Deny", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = { onSetInvoiceApproval(true) },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Success),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text("Approve Request", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Switch(
                        checked = customer.invoiceApproved,
                        onCheckedChange = { onSetInvoiceApproval(it) },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Saved Delivery Addresses
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.Home, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(18.dp))
            Text(
                text = "Saved Delivery Addresses (${customer.addresses.size})",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = OmnixNavy,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        if (customer.addresses.isEmpty()) {
            Text(
                text = "No saved delivery addresses yet.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                customer.addresses.forEach { addr ->
                    SelectionContainer {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${addr.label} — ${addr.recipientName}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = OmnixNavy,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (addr.isDefault) {
                                            SmallBadge("DEFAULT", OmnixNavy, OmnixNavy.copy(alpha = 0.1f))
                                        }
                                        SmallBadge(addr.countryCode, Color(0xFF37474F), Color(0xFFECEFF1))
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                val formattedLines = listOfNotNull(
                                    addr.line1,
                                    addr.line2?.takeIf { it.isNotBlank() },
                                    listOfNotNull(addr.city, addr.county?.takeIf { it.isNotBlank() }, addr.postcode).joinToString(", "),
                                    addr.countryName,
                                ).joinToString("\n")
                                Text(
                                    text = formattedLines,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        // Customer Order History (Live + Imported/Archived Orders)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(18.dp))
            Text(
                text = "Order History (${customerOrders.size})",
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = OmnixNavy,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))

        if (customerOrders.isEmpty()) {
            Text(
                text = "No orders recorded for this customer yet.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.outline,
            )
        } else {
            var expandedOrderId by remember(customer.id) { mutableStateOf<String?>(null) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                customerOrders.forEach { ord ->
                    val isExp = expandedOrderId == ord.id
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .clickable { expandedOrderId = if (isExp) null else ord.id },
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isExp) OmnixNavy.copy(alpha = 0.04f) else MaterialTheme.colorScheme.surface,
                        ),
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = ord.orderNumber,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = OmnixNavy,
                                    )
                                    Text(
                                        text = ord.createdAt.take(10),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    SmallBadge(
                                        text = ord.status,
                                        textColor = if (ord.status in listOf("PAID", "DISPATCHED")) OmnixColors.Success else OmnixColors.Warning,
                                        bgColor = if (ord.status in listOf("PAID", "DISPATCHED")) Color(0xFFE8F5E9) else Color(0xFFFFF3E0),
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "${ord.items.size} item(s) • £%.2f".format(ord.totalAmount),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = OmnixNavy,
                                    )
                                    Icon(
                                        imageVector = if (isExp) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            if (isExp && ord.items.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    ord.items.forEach { li ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = (li.sku?.let { "[$it] " } ?: "") + formatNumismaticTitle(li.title),
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "£%.2f".format(li.price),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = OmnixNavy,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(12.dp))

        // Internal Seller Notes
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Internal Seller Notes",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = OmnixNavy,
            )
            OutlinedButton(
                onClick = { onSaveNotes(notesInput) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(28.dp),
            ) {
                Text("Save Notes", fontSize = 11.sp)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = notesInput,
            onValueChange = { notesInput = it },
            placeholder = { Text("Add private seller notes regarding this customer...", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth().height(90.dp),
            maxLines = 4,
            shape = RoundedCornerShape(8.dp),
        )
    }
}

@Composable
private fun StatPill(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.outline,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
    }
}

@Composable
private fun SmallBadge(
    text: String,
    textColor: Color,
    bgColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
        )
    }
}
