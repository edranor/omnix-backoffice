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

import org.edranor.omnix.backoffice.theme.OmnixColors

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent
import org.edranor.omnix.backoffice.storefront.domain.StorefrontHealthMetricsDto
import org.edranor.omnix.backoffice.storefront.domain.formatActivityEventSummary
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.HealthIndicatorBar
import org.edranor.omnix.backoffice.ui.components.KpiCard
import org.edranor.omnix.backoffice.ui.components.StatusBadge

internal enum class EventSortColumn {
    TIMESTAMP,
    EVENT_TYPE,
    DETAILS,
}

internal fun formatEventTimestamp(event: BackofficeSyncEvent): String {
    val raw = if (
        event.timestamp.isBlank() ||
        event.timestamp.equals("CURRENT_TIMESTAMP", ignoreCase = true)
    ) {
        event.processedAt
    } else {
        event.timestamp
    }
    return raw.removeSuffix("Z").replace('T', ' ').take(19).ifBlank { "—" }
}

internal fun sortDashboardEvents(
    events: List<BackofficeSyncEvent>,
    itemDescriptions: Map<String, String>,
    sortColumn: EventSortColumn,
    sortDescending: Boolean,
): List<BackofficeSyncEvent> {
    val indexed = events.withIndex().toList()
    val comparator: Comparator<IndexedValue<BackofficeSyncEvent>> = when (sortColumn) {
        EventSortColumn.TIMESTAMP -> compareBy<IndexedValue<BackofficeSyncEvent>> { formatEventTimestamp(it.value) }
            .thenByDescending { it.index }
        EventSortColumn.EVENT_TYPE -> compareBy<IndexedValue<BackofficeSyncEvent>> { it.value.eventType.lowercase() }
            .thenByDescending { formatEventTimestamp(it.value) }
            .thenBy { it.index }
        EventSortColumn.DETAILS -> compareBy<IndexedValue<BackofficeSyncEvent>> {
            val itemDesc = it.value.inventoryItemId?.let { id -> itemDescriptions[id] } ?: ""
            "${it.value.summary} $itemDesc".lowercase()
        }
            .thenByDescending { formatEventTimestamp(it.value) }
            .thenBy { it.index }
    }
    val effectiveComparator = if (sortDescending) comparator.reversed() else comparator
    return indexed.sortedWith(effectiveComparator).map { it.value }
}

@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateToListings: () -> Unit = {},
    onNavigateToExceptions: () -> Unit = onNavigateToListings,
    onNavigateToFulfillment: () -> Unit = {},
    onNavigateToInquiries: () -> Unit = onNavigateToFulfillment,
    onNavigateToRecentSales: () -> Unit = onNavigateToListings,
    onNavigateToSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val syncProgress by viewModel.syncProgress.collectAsState()
    var sortColumn by remember { mutableStateOf(EventSortColumn.TIMESTAMP) }
    var sortDescending by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    var previousEventIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val sortedEvents = remember(state.recentEvents, state.itemDescriptions, sortColumn, sortDescending) {
        sortDashboardEvents(
            events = state.recentEvents,
            itemDescriptions = state.itemDescriptions,
            sortColumn = sortColumn,
            sortDescending = sortDescending,
        )
    }

    androidx.compose.runtime.LaunchedEffect(sortedEvents) {
        val currentIds = sortedEvents.mapTo(mutableSetOf()) { it.eventId }
        val addedCount = currentIds.count { it !in previousEventIds }
        val wasFirstLoad = previousEventIds.isEmpty()
        previousEventIds = currentIds

        if (!wasFirstLoad && addedCount > 0 && !listState.isScrollInProgress) {
            if (listState.firstVisibleItemIndex <= addedCount && listState.firstVisibleItemScrollOffset == 0) {
                listState.scrollToItem(0)
            }
        }
    }

    fun toggleSort(column: EventSortColumn) {
        if (sortColumn == column) {
            sortDescending = !sortDescending
        } else {
            sortColumn = column
            sortDescending = (column == EventSortColumn.TIMESTAMP)
        }
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge),
    ) {
        DashboardHeader(
            isLoading = state.isLoading,
            isSyncing = syncProgress.isSyncing,
            onRefresh = { viewModel.refresh() },
            onTriggerSyncNow = { viewModel.triggerSyncNow() },
        )

        Spacer(modifier = Modifier.height(Dimens.spacingLarge))

        DashboardKpiRow(
            state = state,
            onNavigateToExceptions = onNavigateToExceptions,
            onNavigateToListings = onNavigateToListings,
            onNavigateToFulfillment = onNavigateToFulfillment,
            onNavigateToInquiries = onNavigateToInquiries,
            onNavigateToRecentSales = onNavigateToRecentSales,
        )

        if (state.showOnboardingChecklist) {
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
            FirstRunSetupChecklistCard(
                isWarehouseConnected = state.isWarehouseConnected,
                isStorefrontConnected = state.isStorefrontConnected,
                isOffPcBackupReady = state.isOffPcBackupReady,
                completedCount = state.completedSetupStepsCount,
                onNavigateToSettings = onNavigateToSettings,
                onDismiss = { viewModel.dismissOnboardingChecklist() },
            )
        } else {
            state.backupHealth?.takeIf { it.offPcStatus != "GREEN" }?.let { bh ->
                Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                OffPcBackupWarningBanner(
                    statusDetail = bh.offPcStatusDetail,
                    onNavigateToSettings = onNavigateToSettings,
                )
            }
        }

        val pulseMetrics = state.storefrontHealth?.metrics
        if (state.isStorefrontConnected && pulseMetrics != null) {
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
            StorefrontPulseBanner(metrics = pulseMetrics)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
        } else {
            Spacer(modifier = Modifier.height(Dimens.spacingExtraLarge))
        }

        RecentActivityCard(
            totalEventCount = state.recentEvents.size,
            sortedEvents = sortedEvents,
            itemDescriptions = state.itemDescriptions,
            sortColumn = sortColumn,
            sortDescending = sortDescending,
            listState = listState,
            onToggleSort = ::toggleSort,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Composable
private fun DashboardHeader(
    isLoading: Boolean,
    isSyncing: Boolean,
    onRefresh: () -> Unit,
    onTriggerSyncNow: () -> Unit,
) {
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
            if (isLoading && !isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(Dimens.spacingMedium))
            }

            OutlinedButton(
                onClick = onRefresh,
                shape = RoundedCornerShape(8.dp),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Refresh")
            }

            Spacer(modifier = Modifier.width(Dimens.spacingSmall))

            Button(
                onClick = onTriggerSyncNow,
                enabled = !isSyncing,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                shape = RoundedCornerShape(8.dp),
            ) {
                if (isSyncing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isSyncing) "Syncing..." else "Sync Now")
            }
        }
    }
}

@Composable
private fun DashboardKpiRow(
    state: DashboardUiState,
    onNavigateToExceptions: () -> Unit,
    onNavigateToListings: () -> Unit,
    onNavigateToFulfillment: () -> Unit,
    onNavigateToInquiries: () -> Unit,
    onNavigateToRecentSales: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
    ) {
        KpiCard(
            title = "Exceptions",
            value = "${state.exceptionsCount}",
            subtitle = if (state.exceptionsCount == 0) "No policy issues" else "Failed validation",
            icon = Icons.Outlined.Warning,
            iconTint = if (state.exceptionsCount > 0) OmnixColors.Warning else OmnixColors.Success,
            warning = if (state.exceptionsCount > 0) "${state.exceptionsCount} need review" else null,
            modifier = Modifier.weight(1f),
            onClick = onNavigateToExceptions,
        )

        KpiCard(
            title = "Active Listings",
            value = "${state.activeCount}",
            subtitle = "Value: £${state.activeTotalValue.toInt()}",
            icon = Icons.Outlined.Sell,
            iconTint = OmnixColors.Success,
            modifier = Modifier.weight(1f),
            onClick = onNavigateToListings,
        )

        val ordersWarning = when {
            state.needsDispatchCount > 0 && state.pendingHoldsCount > 0 ->
                "${state.needsDispatchCount} to dispatch · ${state.pendingHoldsCount} on hold"
            state.needsDispatchCount > 0 ->
                "${state.needsDispatchCount} need dispatch"
            state.pendingHoldsCount > 0 ->
                "${state.pendingHoldsCount} awaiting payment"
            state.expiringReservationsCount > 0 ->
                "${state.expiringReservationsCount} expiring soon"
            else -> null
        }

        KpiCard(
            title = "Orders & Holds",
            value = "${state.pendingReservationsCount}",
            subtitle = "Active holds / orders",
            icon = Icons.Outlined.HourglassEmpty,
            iconTint = OmnixColors.WarningAccent,
            warning = ordersWarning,
            modifier = Modifier.weight(1f),
            onClick = onNavigateToFulfillment,
        )

        KpiCard(
            title = "Buyer Enquiries",
            value = "${state.unreadInquiriesCount}",
            subtitle = "Unread messages",
            icon = Icons.Outlined.Mail,
            iconTint = OmnixColors.PurpleText,
            warning = if (state.unreadInquiriesCount > 0) "${state.unreadInquiriesCount} unread" else null,
            modifier = Modifier.weight(1f),
            onClick = onNavigateToInquiries,
        )

        val cents = (kotlin.math.round(state.recentSalesRevenue * 100.0)).toLong()
        val whole = cents / 100
        val rem = kotlin.math.abs(cents % 100)
        val remStr = if (rem < 10) "0$rem" else "$rem"
        val revenueSubtitle = "Revenue: £$whole.$remStr"

        val recentSalesValue = if (state.recentSalesOrdersCount > 0 || state.recentSalesItemsCount > 0) {
            "Orders: ${state.recentSalesOrdersCount}\nItems: ${state.recentSalesItemsCount}"
        } else {
            "${state.recentSalesCount}"
        }

        KpiCard(
            title = state.recentSalesCardTitle,
            value = recentSalesValue,
            subtitle = revenueSubtitle,
            icon = Icons.Outlined.Paid,
            iconTint = OmnixColors.TealAccent,
            modifier = Modifier.weight(1f),
            onClick = onNavigateToRecentSales,
        )
    }
}

@Composable
private fun OffPcBackupWarningBanner(
    statusDetail: String,
    onNavigateToSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(OmnixColors.WarningContainerSoft)
            .border(1.dp, OmnixColors.WarningBorder, RoundedCornerShape(8.dp))
            .clickable { onNavigateToSettings() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Warning,
                contentDescription = null,
                tint = OmnixColors.Warning,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Off-PC Disaster Backup: ",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixColors.Warning,
            )
            Text(
                text = statusDetail.ifBlank {
                    "Auto-backups are currently only on this drive. Configure an encrypted off-PC target in Settings."
                },
                fontSize = 12.sp,
                color = OmnixColors.WarningDark,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "Configure →",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = OmnixNavy,
        )
    }
}
