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

package org.edranor.omnix.backoffice.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontHealthMetricsDto
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.storefront.domain.SyncProgressState
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
fun HealthIndicatorBar(
    isDaemonRunning: Boolean,
    daemonPort: Int,
    isWarehouseConnected: Boolean,
    isStorefrontConnected: Boolean,
    databaseName: String = "omnix.db",
    syncProgress: SyncProgressState? = null,
    storefrontHealth: HealthResponse? = null,
    backupHealth: BackupHealthSummary? = null,
    onNavigateToFulfillment: (() -> Unit)? = null,
    onNavigateToInquiries: (() -> Unit)? = null,
    onNavigateToCustomers: (() -> Unit)? = null,
    onNavigateToSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var pulseExpanded by remember { mutableStateOf(false) }
    val metrics = storefrontHealth?.metrics
    val isDegraded = isStorefrontConnected && (
        storefrontHealth?.healthStatus == "degraded" ||
            metrics?.integrity?.overallStatus == "degraded"
        )
    val hasParityDrift = isStorefrontConnected && (
        metrics?.backofficeSync?.status == "drift_detected" ||
            metrics?.backofficeSync?.status == "sync_error"
        )

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
    ) {
        Column {
            if (pulseExpanded && isStorefrontConnected && metrics != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                StorefrontPulseDrawer(
                    metrics = metrics,
                    version = storefrontHealth.version ?: "1.0.0",
                    onClose = { pulseExpanded = false },
                    onNavigateToFulfillment = onNavigateToFulfillment,
                    onNavigateToInquiries = onNavigateToInquiries,
                    onNavigateToCustomers = onNavigateToCustomers,
                    onNavigateToSettings = onNavigateToSettings,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.paddingMedium, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = "Local Service: :$daemonPort",
                        active = isDaemonRunning,
                    )

                    StatusPill(
                        text = "Omnix DB ($databaseName): ${if (isWarehouseConnected) "Connected" else "Disconnected"}",
                        active = isWarehouseConnected,
                    )

                    val storefrontLabel = when {
                        !isStorefrontConnected -> "Storefront Cloud: Offline"
                        isDegraded -> "Storefront Cloud: Degraded (Email/Config)"
                        metrics != null -> "Storefront Cloud: Online (${metrics.catalog.activeCount} listed) ▾"
                        else -> "Storefront Cloud: Online"
                    }

                    StatusPill(
                        text = storefrontLabel,
                        active = isStorefrontConnected,
                        warning = isDegraded || hasParityDrift,
                        onClick = if (isStorefrontConnected && metrics != null) {
                            { pulseExpanded = !pulseExpanded }
                        } else null,
                    )

                    backupHealth?.let { bh ->
                        val isGreen = bh.offPcStatus == "GREEN"
                        val backupLabel = when (bh.offPcStatus) {
                            "GREEN" -> "Off-PC Backup: Protected"
                            "DISCONNECTED" -> "Off-PC Backup: Drive Unplugged"
                            else -> "Off-PC Backup: Local Only"
                        }
                        StatusPill(
                            text = backupLabel,
                            active = true,
                            warning = !isGreen,
                            onClick = onNavigateToSettings,
                        )
                    }

                    // Tier 1 Ambient High-Signal Badges (only shown when non-zero)
                    if (isStorefrontConnected && metrics != null) {
                        if (metrics.backofficeSync?.status == "drift_detected") {
                            val driftBadgeText = metrics.backofficeSync.driftSummary
                                ?.takeIf { it.isNotBlank() }
                                ?.let { "⚠️ Parity Drift: $it" }
                                ?: "⚠️ Parity Drift"
                            AmbientActionBadge(
                                text = driftBadgeText,
                                bgColor = OmnixColors.ErrorContainer,
                                borderColor = OmnixColors.ErrorBorder,
                                textColor = OmnixColors.Error,
                                onClick = { pulseExpanded = true },
                            )
                        }
                        if (metrics.shopFloor.activeCheckoutLocks > 0) {
                            AmbientActionBadge(
                                text = "🔒 ${metrics.shopFloor.activeCheckoutLocks} in checkout",
                                bgColor = OmnixColors.WarningContainerSoft,
                                borderColor = OmnixColors.WarningBorder,
                                textColor = OmnixColors.Warning,
                                onClick = { pulseExpanded = true },
                            )
                        }
                        if (metrics.actionQueue.ordersReadyToDispatch > 0) {
                            AmbientActionBadge(
                                text = "📦 ${metrics.actionQueue.ordersReadyToDispatch} to dispatch",
                                bgColor = OmnixColors.SuccessContainer,
                                borderColor = OmnixColors.SuccessBorder,
                                textColor = OmnixColors.SuccessDark,
                                onClick = onNavigateToFulfillment ?: { pulseExpanded = true },
                            )
                        }
                        if (metrics.actionQueue.unreadInquiries > 0) {
                            AmbientActionBadge(
                                text = "✉️ ${metrics.actionQueue.unreadInquiries} enquiry",
                                bgColor = OmnixColors.PurpleContainer,
                                borderColor = OmnixColors.PurpleBorder,
                                textColor = OmnixColors.PurpleAccent,
                                onClick = onNavigateToInquiries ?: { pulseExpanded = true },
                            )
                        }
                        if (metrics.actionQueue.pendingInvoiceRequests > 0) {
                            AmbientActionBadge(
                                text = "🧾 ${metrics.actionQueue.pendingInvoiceRequests} invoice req",
                                bgColor = OmnixColors.InfoContainerStrong,
                                borderColor = OmnixColors.InfoBorder,
                                textColor = OmnixNavy,
                                onClick = onNavigateToCustomers ?: { pulseExpanded = true },
                            )
                        }
                    }

                    if (syncProgress != null) {
                        if (syncProgress.isSyncing) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(OmnixNavy.copy(alpha = 0.1f))
                                    .border(1.dp, OmnixNavy.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(10.dp),
                                    strokeWidth = 1.5.dp,
                                    color = OmnixNavy,
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                val statusText = if (syncProgress.totalItems > 0) {
                                    "Syncing (${syncProgress.currentItem}/${syncProgress.totalItems})"
                                } else {
                                    "Syncing..."
                                }
                                Text(
                                    text = statusText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OmnixNavy,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else if (syncProgress.lastSyncedAt != null && isStorefrontConnected) {
                            StatusPill(
                                text = "Sync ${syncProgress.lastSyncedAt}: ${syncProgress.lastSummary ?: "Up to date"}",
                                active = !syncProgress.isError,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorefrontPulseDrawer(
    metrics: StorefrontHealthMetricsDto,
    version: String,
    onClose: () -> Unit,
    onNavigateToFulfillment: (() -> Unit)?,
    onNavigateToInquiries: (() -> Unit)?,
    onNavigateToCustomers: (() -> Unit)?,
    onNavigateToSettings: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(OmnixColors.SurfaceCanvas)
            .padding(horizontal = Dimens.paddingLarge, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    active = true,
                    warning = metrics.integrity.overallStatus == "degraded" ||
                        metrics.backofficeSync?.status == "drift_detected" ||
                        metrics.backofficeSync?.status == "sync_error",
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Storefront Live Pulse",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
            }
            Text(
                text = "Close ✕",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = OmnixNavy,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onClose() }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card 1: Action Queue
            PulseSectionCard(
                title = "1. ACTION QUEUE",
                modifier = Modifier.weight(1f),
            ) {
                PulseMetricRow(
                    label = "📦 Ready to Dispatch",
                    value = "${metrics.actionQueue.ordersReadyToDispatch}",
                    highlight = metrics.actionQueue.ordersReadyToDispatch > 0,
                    onClick = onNavigateToFulfillment,
                )
                PulseMetricRow(
                    label = "⏳ Awaiting Payment",
                    value = "${metrics.actionQueue.ordersAwaitingPayment}",
                    highlight = metrics.actionQueue.ordersAwaitingPayment > 0,
                    onClick = onNavigateToFulfillment,
                )
                PulseMetricRow(
                    label = "✉️ Unread Enquiries",
                    value = "${metrics.actionQueue.unreadInquiries}",
                    highlight = metrics.actionQueue.unreadInquiries > 0,
                    onClick = onNavigateToInquiries,
                )
                PulseMetricRow(
                    label = "🧾 Invoice Requests",
                    value = "${metrics.actionQueue.pendingInvoiceRequests}",
                    highlight = metrics.actionQueue.pendingInvoiceRequests > 0,
                    onClick = onNavigateToCustomers,
                )
            }

            // Card 2: Catalog & Shop Floor
            PulseSectionCard(
                title = "2. CATALOG & SHOP FLOOR",
                modifier = Modifier.weight(1f),
            ) {
                PulseMetricRow(
                    label = "🏷️ Active Listings",
                    value = "${metrics.catalog.activeCount} (£${metrics.catalog.activeCatalogValue.toInt()})",
                )
                PulseMetricRow(
                    label = "🔒 In Buyer Checkout",
                    value = "${metrics.shopFloor.activeCheckoutLocks}",
                    highlight = metrics.shopFloor.activeCheckoutLocks > 0,
                )
                PulseMetricRow(
                    label = "🤝 Sold (Last 30 Days)",
                    value = "${metrics.shopFloor.soldLast30Days}",
                )
                PulseMetricRow(
                    label = "👥 Verified Users",
                    value = "${metrics.shopFloor.verifiedCollectors} (${metrics.shopFloor.activeCollectorSessions} active)",
                )
            }

            // Card 3: System Integrity
            PulseSectionCard(
                title = "3. SYSTEM INTEGRITY",
                modifier = Modifier.weight(1f),
            ) {
                val paymentStatus = if (metrics.integrity.payments.anyMethodEnabled) "✅ Ready" else "⚠️ None Enabled"
                val emailStatus = when (metrics.integrity.email.status) {
                    "error" -> "🔴 Error (${metrics.integrity.email.failedCount})"
                    "ok" -> "✅ OK"
                    else -> "⚪ Unconfigured"
                }
                PulseMetricRow(
                    label = "💳 Payment Gateways",
                    value = paymentStatus,
                    isWarning = !metrics.integrity.payments.anyMethodEnabled,
                )
                PulseMetricRow(
                    label = "📧 Email Delivery",
                    value = emailStatus,
                    isWarning = metrics.integrity.email.status == "error",
                )
                PulseMetricRow(
                    label = "🖼️ Listings Missing Image",
                    value = "${metrics.integrity.listingsMissingImages}",
                    isWarning = metrics.integrity.listingsMissingImages > 0,
                )
                PulseMetricRow(
                    label = "💾 Storefront Storage",
                    value = "${metrics.integrity.storage.totalStorageMb} MB (${metrics.integrity.storage.imageCount} imgs)",
                )
            }

            metrics.backofficeSync?.let { sync ->
                PulseSectionCard(
                    title = "4. MASTER PARITY",
                    modifier = Modifier.weight(1f),
                ) {
                    val syncStatusLabel = when (sync.status) {
                        "in_sync" -> "✅ In Sync"
                        "pending_sync" -> "⏳ Pending Sync"
                        "drift_detected" -> "🔴 Parity Drift"
                        "sync_error" -> "🔴 Sync Error"
                        "offline" -> "⚪ Offline"
                        else -> "⚪ Unsynced"
                    }
                    val sf = sync.storefrontCounts
                    val bo = sync.backofficeCounts
                    PulseMetricRow(
                        label = "🔄 Sync Status",
                        value = syncStatusLabel,
                        highlight = sync.status == "pending_sync",
                        isWarning = sync.status == "drift_detected" || sync.status == "sync_error",
                        onClick = onNavigateToSettings,
                    )
                    PulseMetricRow(
                        label = "🏷️ Active Listings",
                        value = "SF ${sf.activeListings} / BO ${bo?.activeListings ?: "—"}",
                        isWarning = bo != null && sf.activeListings != bo.activeListings,
                    )
                    PulseMetricRow(
                        label = "🤝 Reserved / Sold",
                        value = "SF ${sf.reservedListings}/${sf.soldListings} · BO ${bo?.reservedListings ?: "—"}/${bo?.soldListings ?: "—"}",
                        isWarning = bo != null && (sf.reservedListings != bo.reservedListings || sf.soldListings != bo.soldListings),
                    )
                    PulseMetricRow(
                        label = "🧾 Orders / Collectors",
                        value = "SF ${sf.ordersCount}/${sf.customersCount} · BO ${bo?.ordersCount ?: "—"}/${bo?.customersCount ?: "—"}",
                        isWarning = bo != null && (sf.ordersCount != bo.ordersCount || sf.customersCount != bo.customersCount),
                        onClick = onNavigateToCustomers,
                    )
                    if (sync.offPcBackupStatus != null || sync.localBackupStatus != null) {
                        val offPcLabel = when (sync.offPcBackupStatus) {
                            "GREEN" -> "✅ Encrypted"
                            "DISCONNECTED" -> "⚠️ Drive Unplugged"
                            else -> "⚠️ Local Only"
                        }
                        PulseMetricRow(
                            label = "🛡️ Off-PC Backup",
                            value = offPcLabel,
                            highlight = sync.offPcBackupStatus != "GREEN",
                            onClick = onNavigateToSettings,
                        )
                    }
                }
            }
        }

        val syncMetrics = metrics.backofficeSync
        if (syncMetrics != null && (!syncMetrics.driftSummary.isNullOrBlank() || !syncMetrics.lastError.isNullOrBlank())) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(OmnixColors.ErrorContainer)
                    .border(1.dp, OmnixColors.ErrorBorder, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (!syncMetrics.driftSummary.isNullOrBlank()) "⚠️ Parity Drift Detected: " else "🔴 Sync Error: ",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixColors.Error,
                )
                Text(
                    text = syncMetrics.driftSummary?.takeIf { it.isNotBlank() } ?: syncMetrics.lastError.orEmpty(),
                    fontSize = 11.sp,
                    color = OmnixColors.ErrorDark,
                )
            }
        }

        if (metrics.topZeroSearches.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White)
                    .border(1.dp, OmnixColors.SurfaceBorderSubtle, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "🔍 User Searches with 0 Results: ",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = metrics.topZeroSearches.joinToString("  •  ") { "\"${it.query}\" (${it.count}x)" },
                    fontSize = 11.sp,
                    color = OmnixColors.SlateMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PulseSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .border(1.dp, OmnixColors.SurfaceBorderSubtle, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = OmnixColors.SlateMuted,
        )
        Spacer(modifier = Modifier.height(2.dp))
        content()
    }
}

@Composable
private fun PulseMetricRow(
    label: String,
    value: String,
    highlight: Boolean = false,
    isWarning: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = OmnixColors.SlateDark,
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = if (highlight || isWarning) FontWeight.Bold else FontWeight.SemiBold,
            color = when {
                isWarning -> OmnixColors.Error
                highlight -> OmnixColors.Warning
                else -> OmnixNavy
            },
        )
    }
}

@Composable
private fun AmbientActionBadge(
    text: String,
    bgColor: Color,
    borderColor: Color,
    textColor: Color,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    active: Boolean,
    warning: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val bgColor = when {
        !active -> OmnixColors.ErrorContainer
        warning -> OmnixColors.WarningContainerSoft
        else -> OmnixColors.SuccessContainer
    }
    val borderCol = when {
        !active -> OmnixColors.ErrorBorder
        warning -> OmnixColors.WarningBorder
        else -> OmnixColors.SuccessBorder
    }
    val textCol = when {
        !active -> OmnixColors.ErrorDark
        warning -> OmnixColors.Warning
        else -> OmnixColors.SuccessDark
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(
                width = 1.dp,
                color = borderCol,
                shape = RoundedCornerShape(12.dp),
            )
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(active = active, warning = warning)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = textCol,
        )
    }
}

@Composable
private fun StatusDot(active: Boolean, warning: Boolean = false) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(
                when {
                    !active -> OmnixColors.Error
                    warning -> OmnixColors.WarningAccent
                    else -> OmnixColors.Success
                },
            ),
    )
}
