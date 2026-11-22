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
                            .background(OmnixColors.WarningContainerSoft)
                            .border(1.dp, OmnixColors.WarningBorder, RoundedCornerShape(8.dp))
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
                    .background(if (state.isError) OmnixColors.ErrorContainer else OmnixNavy.copy(alpha = 0.1f))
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
                text = "${customer.orderCount} order(s) • ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(customer.totalSpentGbp)}",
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
                SmallBadge("BLOCKED", OmnixColors.Error, OmnixColors.ErrorContainer)
            } else if (customer.status.equals("LEGACY_UNCLAIMED", ignoreCase = true)) {
                SmallBadge("UNCLAIMED", OmnixColors.Warning, OmnixColors.WarningContainer)
            } else if (customer.emailVerified) {
                SmallBadge("VERIFIED", OmnixColors.Success, OmnixColors.SuccessContainer)
            } else {
                SmallBadge("UNVERIFIED", OmnixColors.NeutralMuted, OmnixColors.NeutralPillBg)
            }

            if (customer.invoiceApproved) {
                SmallBadge("INVOICE APPROVED", OmnixNavy, OmnixNavy.copy(alpha = 0.1f))
            } else if (customer.invoiceRequested) {
                SmallBadge("INVOICE REQUESTED", OmnixColors.Warning, OmnixColors.WarningContainer)
            }
        }
    }
}

