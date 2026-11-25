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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent
import org.edranor.omnix.backoffice.storefront.domain.StorefrontHealthMetricsDto
import org.edranor.omnix.backoffice.storefront.domain.formatActivityEventSummary
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.StatusBadge

@Composable
internal fun RecentActivityCard(
    totalEventCount: Int,
    sortedEvents: List<BackofficeSyncEvent>,
    itemDescriptions: Map<String, String>,
    sortColumn: EventSortColumn,
    sortDescending: Boolean,
    listState: LazyListState,
    onToggleSort: (EventSortColumn) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = Dimens.cardElevation),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingMedium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Recent Activity",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Event Log ($totalEventCount)",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (totalEventCount == 0) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No recent activity events logged.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(horizontal = Dimens.paddingSmall, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SortableHeaderCell(
                        title = "Date & Time",
                        isActive = sortColumn == EventSortColumn.TIMESTAMP,
                        isDescending = sortDescending,
                        onClick = { onToggleSort(EventSortColumn.TIMESTAMP) },
                        modifier = Modifier.width(148.dp),
                    )
                    SortableHeaderCell(
                        title = "Event",
                        isActive = sortColumn == EventSortColumn.EVENT_TYPE,
                        isDescending = sortDescending,
                        onClick = { onToggleSort(EventSortColumn.EVENT_TYPE) },
                        modifier = Modifier.width(136.dp),
                    )
                    SortableHeaderCell(
                        title = "Details",
                        isActive = sortColumn == EventSortColumn.DETAILS,
                        isDescending = sortDescending,
                        onClick = { onToggleSort(EventSortColumn.DETAILS) },
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(sortedEvents, key = { it.eventId }) { event ->
                        val formattedTimestamp = formatEventTimestamp(event)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Dimens.paddingSmall, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formattedTimestamp,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(148.dp),
                            )

                            Box(modifier = Modifier.width(136.dp)) {
                                StatusBadge(status = event.eventType)
                            }

                            Text(
                                text = formatActivityEventSummary(
                                    summary = event.summary,
                                    inventoryItemId = event.inventoryItemId,
                                    itemDescription = event.inventoryItemId?.let { itemDescriptions[it] },
                                ),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SortableHeaderCell(
    title: String,
    isActive: Boolean,
    isDescending: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val arrow = if (isActive) {
        if (isDescending) " ↓" else " ↑"
    } else {
        " ↕"
    }
    Box(
        modifier = modifier
            .clickable { onClick() }
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = "$title$arrow",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isActive) OmnixNavy else OmnixNavy.copy(alpha = 0.65f),
        )
    }
}

@Composable
internal fun StorefrontPulseBanner(
    metrics: StorefrontHealthMetricsDto,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.paddingMedium, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "STOREFRONT PULSE",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )

                    PulseChip(
                        label = "In Checkout",
                        value = "${metrics.shopFloor.activeCheckoutLocks}",
                        isAlert = metrics.shopFloor.activeCheckoutLocks > 0,
                    )

                    PulseChip(
                        label = "Verified Users",
                        value = "${metrics.shopFloor.verifiedCollectors} (${metrics.shopFloor.activeCollectorSessions} active)",
                    )

                    PulseChip(
                        label = "Invoice Requests",
                        value = "${metrics.actionQueue.pendingInvoiceRequests}",
                        isAlert = metrics.actionQueue.pendingInvoiceRequests > 0,
                    )

                    PulseChip(
                        label = "Missing Images",
                        value = "${metrics.integrity.listingsMissingImages}",
                        isWarning = metrics.integrity.listingsMissingImages > 0,
                    )

                    val emailOk = metrics.integrity.email.status != "error"
                    PulseChip(
                        label = "Email",
                        value = if (emailOk) "OK" else "Error (${metrics.integrity.email.failedCount})",
                        isWarning = !emailOk,
                    )

                    metrics.backofficeSync?.let { sync ->
                        val parityLabel = when (sync.status) {
                            "in_sync" -> "In Sync"
                            "pending_sync" -> "Pending"
                            "drift_detected" -> "Drift"
                            "sync_error" -> "Sync Error"
                            "offline" -> "Offline"
                            else -> "Unsynced"
                        }
                        PulseChip(
                            label = "Parity",
                            value = parityLabel,
                            isAlert = sync.status == "pending_sync" || sync.status == "offline" || sync.status == "never_synced",
                            isWarning = sync.status == "drift_detected" || sync.status == "sync_error",
                        )
                        sync.offPcBackupStatus?.let { offPc ->
                            PulseChip(
                                label = "Off-PC Backup",
                                value = if (offPc == "GREEN") "Encrypted" else if (offPc == "DISCONNECTED") "Unplugged" else "Local Only",
                                isAlert = offPc != "GREEN",
                            )
                        }
                    }

                    PulseChip(
                        label = "Storage",
                        value = "${metrics.integrity.storage.totalStorageMb} MB",
                    )
                }
            }

            val sync = metrics.backofficeSync
            if (sync != null && (sync.status == "drift_detected" || (!sync.parityOk && !sync.driftSummary.isNullOrBlank()))) {
                val sf = sync.storefrontCounts
                val bo = sync.backofficeCounts
                val countsText = if (bo != null) {
                    "  •  Orders/Collectors: SF ${sf.ordersCount}/${sf.customersCount} vs BO ${bo.ordersCount}/${bo.customersCount}  •  Listings (A/R/S): SF ${sf.activeListings}/${sf.reservedListings}/${sf.soldListings} vs BO ${bo.activeListings}/${bo.reservedListings}/${bo.soldListings}"
                } else {
                    ""
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(OmnixColors.ErrorContainer, RoundedCornerShape(6.dp))
                        .border(1.dp, OmnixColors.ErrorBorder, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Parity Drift Detected: ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixColors.Error,
                    )
                    Text(
                        text = (sync.driftSummary?.takeIf { it.isNotBlank() } ?: "Entity count mismatch") + countsText,
                        fontSize = 11.sp,
                        color = OmnixColors.ErrorDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (metrics.topZeroSearches.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "0-Result User Searches: ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = metrics.topZeroSearches.joinToString("  •  ") { "\"${it.query}\" (${it.count}x)" },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun PulseChip(
    label: String,
    value: String,
    isAlert: Boolean = false,
    isWarning: Boolean = false,
) {
    val bgColor = when {
        isWarning -> OmnixColors.ErrorContainer
        isAlert -> OmnixColors.WarningContainerSoft
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    }
    val valueColor = when {
        isWarning -> OmnixColors.Error
        isAlert -> OmnixColors.Warning
        else -> OmnixNavy
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label: ",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
    }
}

@Composable
internal fun FirstRunSetupChecklistCard(
    isWarehouseConnected: Boolean,
    isStorefrontConnected: Boolean,
    isOffPcBackupReady: Boolean,
    completedCount: Int,
    onNavigateToSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = Dimens.cardElevation),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Getting Started — $completedCount of 3 Complete",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Complete these setup steps in Settings to start publishing and protecting your shop.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Dismiss", fontSize = 11.sp)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SetupChecklistStepTile(
                    stepNumber = "1",
                    title = "Connect Omnix Database",
                    subtitle = if (isWarehouseConnected) "Warehouse connected" else "Settings → Data & Backups",
                    completed = isWarehouseConnected,
                    onClick = onNavigateToSettings,
                    modifier = Modifier.weight(1f),
                )
                SetupChecklistStepTile(
                    stepNumber = "2",
                    title = "Connect Storefront",
                    subtitle = if (isStorefrontConnected) "Storefront online" else "Settings → Connectivity",
                    completed = isStorefrontConnected,
                    onClick = onNavigateToSettings,
                    modifier = Modifier.weight(1f),
                )
                SetupChecklistStepTile(
                    stepNumber = "3",
                    title = "Set Up Off-PC Backup",
                    subtitle = if (isOffPcBackupReady) "Encrypted backup active" else "Settings → Data & Backups",
                    completed = isOffPcBackupReady,
                    onClick = onNavigateToSettings,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SetupChecklistStepTile(
    stepNumber: String,
    title: String,
    subtitle: String,
    completed: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (completed) {
        OmnixColors.Success.copy(alpha = 0.08f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val borderColor = if (completed) {
        OmnixColors.Success.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = if (completed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (completed) OmnixColors.Success else OmnixNavy,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$stepNumber. $title",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (completed) OmnixColors.Success else OmnixNavy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
