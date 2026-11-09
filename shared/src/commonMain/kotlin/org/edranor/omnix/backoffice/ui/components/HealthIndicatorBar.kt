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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.SyncProgressState
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
fun HealthIndicatorBar(
    isDaemonRunning: Boolean,
    daemonPort: Int,
    isWarehouseConnected: Boolean,
    isStorefrontConnected: Boolean,
    isEbayConfigured: Boolean,
    databaseName: String = "omnix.db",
    syncProgress: SyncProgressState? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
    ) {
        Column {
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

                    StatusPill(
                        text = "Storefront Cloud: ${if (isStorefrontConnected) "Online" else "Offline"}",
                        active = isStorefrontConnected,
                    )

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

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Adapters: ",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AdapterChip(name = "Direct", active = isStorefrontConnected)
                    Spacer(modifier = Modifier.width(4.dp))
                    AdapterChip(name = "eBay", active = isEbayConfigured)
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    active: Boolean,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Color(0xFFE8F5E9) else Color(0xFFFFEBEE))
            .border(
                width = 1.dp,
                color = if (active) Color(0xFFA5D6A7) else Color(0xFFEF9A9A),
                shape = RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(active = active)
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) Color(0xFF1B5E20) else Color(0xFFB71C1C),
        )
    }
}

@Composable
private fun StatusDot(active: Boolean) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xFF2E7D32) else Color(0xFFC62828)),
    )
}

@Composable
private fun AdapterChip(name: String, active: Boolean) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (active) Color(0xFFE8F5E9) else Color(0xFFEEEEEE))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = name,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color(0xFF1B5E20) else Color(0xFF757575),
        )
    }
}
