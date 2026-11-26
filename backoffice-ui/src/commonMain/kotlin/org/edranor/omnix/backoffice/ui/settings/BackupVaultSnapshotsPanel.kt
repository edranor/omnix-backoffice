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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun StorefrontVaultCard(
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    onOpenRestoreDialog: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Zero-Knowledge Storefront Vault (Daily Encrypted Off-Site Upload)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Encrypts backoffice.db locally as .omnixbak before transfer so your Storefront VPS stores opaque ciphertext only—never seeing your passphrase or private ledger.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.storefrontVaultEnabled,
                onCheckedChange = { viewModel.setStorefrontVaultEnabled(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
            )
        }

        val remoteVault = state.storefrontVaultRemoteStatus
        val vaultCaption = buildString {
            append(
                state.storefrontVaultLastUploadedEpochMs?.let {
                    "Last uploaded: ${formatBackupEpoch(it)}"
                } ?: "Not uploaded yet",
            )
            if (remoteVault != null && remoteVault.available) {
                append(" • Remote Vault: ${remoteVault.snapshotCount} snapshot(s) (${remoteVault.sizeBytes / 1024} KB)")
            }
        }
        Text(
            text = vaultCaption,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { viewModel.uploadToStorefrontVaultNow() },
                enabled = !state.isUploadingToVault && !state.isRestoringFromVault,
            ) {
                if (state.isUploadingToVault) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                } else {
                    Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Upload to Vault Now", fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = onOpenRestoreDialog,
                enabled = !state.isUploadingToVault && !state.isRestoringFromVault && !state.isRestoringDatabase,
            ) {
                Icon(Icons.Outlined.CloudDone, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Restore from Storefront Vault...", fontSize = 12.sp)
            }
        }
    }
}

@Composable
internal fun BackupActionsAndRecentSnapshots(
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities = viewModel.capabilities,
    onOpenRebuildDialog: () -> Unit,
) {
    val canManageDaemonBackups = capabilities.supportsDaemonHostPathPicking
    val canSaveDirectBackup = capabilities.supportsDirectFileSave && canManageDaemonBackups && filePicker != null
    val canRestoreFromPickedFile = canManageDaemonBackups && filePicker != null
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = {
                val defaultExt = if (state.isBackupEncryptionConfigured) "omnixbak" else "db"
                val exts = if (state.isBackupEncryptionConfigured) listOf("omnixbak", "db") else listOf("db", "omnixbak")
                val dest = filePicker?.pickSaveFile(
                    title = "Export Verified BackOffice Backup",
                    suggestedFileName = "backoffice-backup.$defaultExt",
                    allowedExtensions = exts,
                    initialPath = state.autoBackupDirPath.ifBlank { null },
                )
                if (!dest.isNullOrBlank()) {
                    val encryptFile = dest.endsWith(".omnixbak", ignoreCase = true)
                    viewModel.exportDatabaseBackup(
                        destinationPath = dest,
                        encrypt = encryptFile,
                        includeWarehouseDatabases = false,
                    )
                }
            },
            enabled = canSaveDirectBackup && !state.isBackingUpDatabase && !state.isRestoringDatabase,
            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
        ) {
            if (state.isBackingUpDatabase) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
            } else {
                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Export Backup...")
        }

        Button(
            onClick = {
                val defaultExt = if (state.isBackupEncryptionConfigured) "omnixbak" else "zip"
                val exts = if (state.isBackupEncryptionConfigured) listOf("omnixbak", "zip") else listOf("zip", "omnixbak")
                val dest = filePicker?.pickSaveFile(
                    title = "Full Backup",
                    suggestedFileName = "omnix-full-backup.$defaultExt",
                    allowedExtensions = exts,
                    initialPath = state.autoBackupDirPath.ifBlank { null },
                )
                if (!dest.isNullOrBlank()) {
                    val encryptFile = dest.endsWith(".omnixbak", ignoreCase = true)
                    viewModel.exportDatabaseBackup(
                        destinationPath = dest,
                        encrypt = encryptFile,
                        includeWarehouseDatabases = true,
                    )
                }
            },
            enabled = canSaveDirectBackup && !state.isBackingUpDatabase && !state.isRestoringDatabase,
            colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.SuccessDark),
        ) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Full Backup")
        }

        OutlinedButton(
            onClick = { viewModel.createQuickLocalSnapshot() },
            enabled = canManageDaemonBackups && !state.isBackingUpDatabase && !state.isRestoringDatabase,
        ) {
            Icon(Icons.Outlined.Storage, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Quick Snapshot")
        }

        OutlinedButton(
            onClick = {
                val src = filePicker?.pickBackupFile(
                    title = "Select BackOffice Backup (.omnixbak, .db, .zip)",
                    initialPath = state.autoBackupDirPath.ifBlank { null },
                )
                if (!src.isNullOrBlank()) {
                    viewModel.prepareRestoreBackup(src)
                }
            },
            enabled = canRestoreFromPickedFile && !state.isBackingUpDatabase && !state.isRestoringDatabase && !state.isInspectingRestoreBackup,
        ) {
            if (state.isRestoringDatabase || state.isInspectingRestoreBackup) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Restore Backup...")
        }

        OutlinedButton(
            onClick = onOpenRebuildDialog,
            enabled = !state.isRebuildingStorefront && !state.isRestoringDatabase,
        ) {
            if (state.isRebuildingStorefront) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Rebuild Storefront from Master")
        }
    }

    if (state.localBackups.isNotEmpty()) {
        Spacer(modifier = Modifier.height(12.dp))
        val retentionSummary = if (state.autoBackupEnabled) {
            "auto-backup every ${state.autoBackupIntervalHours}h, retaining up to ${state.autoBackupMaxRetained}"
        } else {
            "automatic backups paused"
        }
        Text(
            text = "Recent Automatic & Local Snapshots ($retentionSummary)",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            state.localBackups.take(6).forEach { backup ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = backup.fileName,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        val encLabel = if (backup.isEncrypted) "Encrypted (.omnixbak)" else "SQLite"
                        val suiteLabel = if (backup.bundleType == "FULL_SUITE") " • Complete Suite" else ""
                        Text(
                            text = "${if (backup.isAutomatic) "Scheduled Auto" else "Manual / Safety"} • $encLabel$suiteLabel • ${backup.sizeBytes / 1024} KB",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.prepareRestoreBackup(backup.path) },
                        enabled = !state.isRestoringDatabase && !state.isBackingUpDatabase && !state.isInspectingRestoreBackup,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Restore", fontSize = 11.sp)
                    }
                }
            }
        }
    }
}
