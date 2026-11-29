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

package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.theme.OmnixColors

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Sync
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun SyncCheckSection(
    viewModel: SettingsViewModel,
) {
    val state by viewModel.driftAndArchiveState.collectAsState()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.auditIssues.isNotEmpty()) "Sync Check (${state.auditIssues.size})" else "Sync Check",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Compare live Storefront listings against your Omnix database to detect price drift, unlinked items, and hold conflicts.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { viewModel.reconcileCatalog() },
                enabled = !state.isAuditing,
            ) {
                Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Reconcile Catalog")
            }

            Button(
                onClick = { viewModel.runDriftAudit() },
                enabled = !state.isAuditing,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                if (state.isAuditing) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(Icons.Outlined.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text("Run Sync Check")
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        if (state.auditIssues.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = OmnixColors.Success, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (state.isAuditing) "Comparing Storefront with local database..." else "No discrepancies detected. Catalog is synchronized.",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.auditIssues.forEach { issue ->
                    AuditIssueCard(
                        issue = issue,
                        onResolve = { action -> viewModel.resolveAuditIssue(issue, action) },
                        onEditInOmnix = if (!issue.inventoryItemId.isNullOrBlank() || !issue.sku.isNullOrBlank()) {
                            { viewModel.openItemInOmnix(issue.inventoryItemId, issue.sku) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun AuditIssueCard(
    issue: AuditIssue,
    onResolve: (action: String) -> Unit,
    onEditInOmnix: (() -> Unit)? = null,
) {
    val (badgeBg, badgeText, _) = when (issue.issueType) {
        AuditIssueType.ORPHAN_LISTING -> Triple(OmnixColors.ErrorContainer, OmnixColors.Error, OmnixColors.Error)
        AuditIssueType.PRICE_DRIFT -> Triple(OmnixColors.WarningContainerSoft, OmnixColors.WarningAmber, OmnixColors.WarningAmber)
        AuditIssueType.GHOST_HOLD -> Triple(OmnixColors.DeepPurpleContainer, OmnixColors.DeepPurple, OmnixColors.DeepPurple)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeBg)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = issue.issueType.name.replace('_', ' '),
                            color = badgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = issue.sku?.takeIf { it.isNotBlank() } ?: issue.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }

                Text(
                    text = "Status: ${issue.remoteStatus}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(text = issue.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = issue.description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            // Resolution Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onEditInOmnix != null) {
                    OutlinedButton(onClick = onEditInOmnix) {
                        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Edit in Omnix")
                    }
                }
                when (issue.issueType) {
                    AuditIssueType.PRICE_DRIFT -> {
                        Button(
                            onClick = { onResolve("RE_SYNC_PRICE") },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Re-sync Remote Price")
                        }
                    }
                    AuditIssueType.ORPHAN_LISTING -> {
                        OutlinedButton(
                            onClick = { onResolve("FORCE_TAKEDOWN") },
                        ) {
                            Text("Force Take-down")
                        }
                    }
                    AuditIssueType.GHOST_HOLD -> {
                        Button(
                            onClick = { onResolve("RELEASE_GHOST_HOLD") },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text("Release Ghost Hold")
                        }
                    }
                }
            }
        }
    }
}
