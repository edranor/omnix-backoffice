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

package org.edranor.omnix.backoffice.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Paid
import androidx.compose.material.icons.outlined.Queue
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.HealthIndicatorBar
import org.edranor.omnix.backoffice.ui.components.KpiCard
import org.edranor.omnix.backoffice.ui.components.StatusBadge

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateToListings: () -> Unit = {},
    onNavigateToExceptions: () -> Unit = onNavigateToListings,
    onNavigateToFulfillment: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge),
    ) {
        // Title and Actions Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Dashboard",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Inventory and storefront overview",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                }

                OutlinedButton(
                    onClick = { viewModel.refresh() },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh")
                }

                Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                Button(
                    onClick = { viewModel.triggerSyncNow() },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Sync Now")
                }
            }
        }

        if (!state.statusMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
            Text(
                text = state.statusMessage!!,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingLarge))

        // KPI Cards Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
        ) {
            KpiCard(
                title = "Exceptions",
                value = "${state.exceptionsCount}",
                subtitle = if (state.exceptionsCount == 0) "No policy issues" else "Failed validation",
                icon = Icons.Outlined.Warning,
                iconTint = if (state.exceptionsCount > 0) Color(0xFFE65100) else Color(0xFF2E7D32),
                warning = if (state.exceptionsCount > 0) "${state.exceptionsCount} need review" else null,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToExceptions,
            )

            KpiCard(
                title = "Active Listings",
                value = "${state.activeCount}",
                subtitle = "Value: £${state.activeTotalValue.toInt()}",
                icon = Icons.Outlined.Sell,
                iconTint = Color(0xFF2E7D32),
                modifier = Modifier.weight(1f),
                onClick = onNavigateToListings,
            )

            KpiCard(
                title = "Reservations",
                value = "${state.pendingReservationsCount}",
                subtitle = "Payment holds",
                icon = Icons.Outlined.HourglassEmpty,
                iconTint = Color(0xFFF57C00),
                warning = if (state.expiringReservationsCount > 0) "${state.expiringReservationsCount} expiring soon" else null,
                modifier = Modifier.weight(1f),
                onClick = onNavigateToFulfillment,
            )

            KpiCard(
                title = "Buyer Enquiries",
                value = "${state.unreadInquiriesCount}",
                subtitle = "Unread messages",
                icon = Icons.Outlined.Mail,
                iconTint = Color(0xFF7B1FA2),
                modifier = Modifier.weight(1f),
                onClick = onNavigateToFulfillment,
            )

            KpiCard(
                title = "Recent Sales",
                value = "${state.recentSalesCount}",
                subtitle = "Revenue: £${state.recentSalesRevenue.toInt()}",
                icon = Icons.Outlined.Paid,
                iconTint = Color(0xFF00796B),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingExtraLarge))

        // Recent Activity Stream Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = Dimens.cardElevation),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(Dimens.paddingMedium),
            ) {
                Text(
                    text = "Recent Activity",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (state.recentEvents.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "No recent synchronization events logged.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.recentEvents) { event ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = Dimens.spacingSmall),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StatusBadge(status = event.event_type)
                                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                                    Column {
                                        Text(
                                            text = event.summary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        if (!event.inventory_item_id.isNullOrBlank()) {
                                            Text(
                                                text = "Item ID: ${event.inventory_item_id}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = event.timestamp.take(19).replace('T', ' '),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}
