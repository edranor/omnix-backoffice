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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun BackupAndVaultSection(
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities = viewModel.capabilities,
    urlText: String,
    tokenText: String,
    autoBackupEnabled: Boolean,
    onAutoBackupEnabledChange: (Boolean) -> Unit,
    autoBackupDirText: String,
    onAutoBackupDirTextChange: (String) -> Unit,
    autoBackupIntervalHours: Int,
    onAutoBackupIntervalHoursChange: (Int) -> Unit,
    autoBackupMaxRetained: Int,
    onAutoBackupMaxRetainedChange: (Int) -> Unit,
    onDatabaseRestored: (() -> Unit)?,
) {
    val state by viewModel.backupVaultState.collectAsState()
    var showRebuildStorefrontDialog by remember { mutableStateOf(false) }
    var showVaultRestoreDialog by remember { mutableStateOf(false) }

    Text(
        text = "Backups & Disaster Recovery",
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = OmnixNavy,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Back up your listings, mirrored Storefront data, and settings locally or to an encrypted off-site vault.",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = buildString {
            append("Mirrored: ${state.mirroredCustomerCount} customers")
            append(" • ${state.mirroredOrderCount} orders")
            append(" • ${state.mirroredCmsAssetCount} CMS images")
            append(" • Config: ${if (state.hasStorefrontConfigSnapshot) "Ready" else "Pending"}")
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = OmnixNavy,
    )
    if (state.databasePath.isNotBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "DB: ${state.databasePath}",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    BackupHealthStatusCards(state = state)

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    BackupEncryptionCard(
        state = state,
        viewModel = viewModel,
        filePicker = filePicker,
        capabilities = capabilities,
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    AutoBackupConfigurationCard(
        state = state,
        viewModel = viewModel,
        filePicker = filePicker,
        capabilities = capabilities,
        autoBackupEnabled = autoBackupEnabled,
        onAutoBackupEnabledChange = onAutoBackupEnabledChange,
        autoBackupDirText = autoBackupDirText,
        onAutoBackupDirTextChange = onAutoBackupDirTextChange,
        autoBackupIntervalHours = autoBackupIntervalHours,
        onAutoBackupIntervalHoursChange = onAutoBackupIntervalHoursChange,
        autoBackupMaxRetained = autoBackupMaxRetained,
        onAutoBackupMaxRetainedChange = onAutoBackupMaxRetainedChange,
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    StorefrontVaultCard(
        state = state,
        viewModel = viewModel,
        onOpenRestoreDialog = { showVaultRestoreDialog = true },
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    BackupActionsAndRecentSnapshots(
        state = state,
        viewModel = viewModel,
        filePicker = filePicker,
        capabilities = capabilities,
        onOpenRebuildDialog = { showRebuildStorefrontDialog = true },
    )

    if (state.showEncryptionSetupPrompt) {
        BackupEncryptionSetupDialog(
            state = state,
            viewModel = viewModel,
            filePicker = filePicker,
            capabilities = capabilities,
        )
    }

    state.pendingUnencryptedExportWarning?.let { warning ->
        UnencryptedExportWarningDialog(warning = warning, viewModel = viewModel)
    }

    state.pendingRestoreInspection?.let { inspection ->
        PendingRestoreInspectionDialog(
            inspection = inspection,
            isRestoringDatabase = state.isRestoringDatabase,
            viewModel = viewModel,
            onDatabaseRestored = onDatabaseRestored,
        )
    }

    if (showVaultRestoreDialog) {
        StorefrontVaultRestoreDialog(
            urlText = urlText,
            tokenText = tokenText,
            isRestoringFromVault = state.isRestoringFromVault,
            viewModel = viewModel,
            onDatabaseRestored = onDatabaseRestored,
            onDismiss = { showVaultRestoreDialog = false },
        )
    }

    if (showRebuildStorefrontDialog) {
        val targetUrl = urlText.ifBlank { viewModel.connectivityState.value.storefrontUrl }
        RebuildStorefrontDialog(
            targetStorefrontUrl = targetUrl,
            state = state,
            viewModel = viewModel,
            onDatabaseRestored = onDatabaseRestored,
            onDismiss = { showRebuildStorefrontDialog = false },
        )
    }
}

@Composable
private fun BackupHealthStatusCards(state: BackupAndVaultState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val localOk = state.backupHealth.localSnapshotStatus == "OK"
        val localBg = when (state.backupHealth.localSnapshotStatus) {
            "OK" -> OmnixColors.SuccessContainer
            "STALE" -> OmnixColors.WarningContainerSoft
            else -> OmnixColors.ErrorContainer
        }
        val localAccent = when (state.backupHealth.localSnapshotStatus) {
            "OK" -> OmnixColors.SuccessDark
            "STALE" -> OmnixColors.Warning
            else -> OmnixColors.Error
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(localBg)
                .border(1.dp, localAccent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (localOk) Icons.Outlined.CheckCircle else Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = localAccent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Local Snapshots · ${state.backupHealth.localSnapshotStatus}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = localAccent,
                )
            }
            Text(
                text = state.backupHealth.localLastBackupAtEpochMs?.let {
                    "Last: ${formatBackupEpoch(it)}"
                } ?: "No snapshot yet.",
                fontSize = 11.sp,
                color = localAccent,
            )
            Text(
                text = if (state.encryptLocalSnapshots && state.isBackupEncryptionConfigured) {
                    "Encrypted (.omnixbak)"
                } else {
                    "SQLite (.db · owner-only)"
                },
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val offPcGreen = state.backupHealth.offPcStatus == "GREEN"
        val offPcBg = if (offPcGreen) OmnixColors.SuccessContainer else OmnixColors.WarningContainerSoft
        val offPcAccent = if (offPcGreen) OmnixColors.SuccessDark else OmnixColors.Warning
        val offPcLabel = when (state.backupHealth.offPcStatus) {
            "GREEN" -> "Protected"
            "DISCONNECTED" -> "Drive Disconnected"
            else -> "Local Only"
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(offPcBg)
                .border(1.dp, offPcAccent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (offPcGreen) Icons.Outlined.Lock else Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = offPcAccent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Off-PC Backup · $offPcLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = offPcAccent,
                )
            }
            Text(
                text = state.backupHealth.offPcStatusDetail.ifBlank {
                    "Configure a cloud folder, USB drive, or Storefront Vault."
                },
                fontSize = 11.sp,
                color = offPcAccent,
            )
            state.backupHealth.offPcLastBackupAtEpochMs?.let { ts ->
                Text(
                    text = "Last copy: ${formatBackupEpoch(ts)}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BackupEncryptionCard(
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = if (state.isBackupEncryptionConfigured) OmnixColors.SuccessDark else OmnixNavy,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isBackupEncryptionConfigured) {
                            "Encryption · Enabled (Key ${state.backupKeyFingerprint ?: "Active"})"
                        } else {
                            "Encryption · Not Configured"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (state.isBackupEncryptionConfigured) OmnixColors.SuccessDark else OmnixNavy,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Backups encrypt automatically (.omnixbak); restores require your Recovery Passphrase.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.openEncryptionSetupPrompt() },
                    enabled = !state.isSettingUpEncryption,
                ) {
                    Icon(Icons.Outlined.Security, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (state.isBackupEncryptionConfigured) "Rotate Key..." else "Set Up Encryption...",
                        fontSize = 12.sp,
                    )
                }

                OutlinedButton(
                    onClick = {
                        val canPickSavePath = capabilities.supportsDirectFileSave && filePicker != null
                        val pdfPath = if (canPickSavePath) {
                            filePicker.pickSaveFile(
                                title = "Save Emergency Recovery Sheet (PDF)",
                                suggestedFileName = "omnix-emergency-recovery-sheet.pdf",
                                allowedExtensions = listOf("pdf"),
                                initialPath = if (capabilities.supportsDaemonHostPathPicking) state.autoBackupDirPath.ifBlank { null } else null,
                            )
                        } else {
                            null
                        }
                        if (!canPickSavePath || !pdfPath.isNullOrBlank()) {
                            viewModel.generateEmergencyRecoverySheet(
                                outputPath = pdfPath,
                                passphraseToPrint = null,
                            )
                        }
                    },
                    enabled = state.isBackupEncryptionConfigured && !state.isGeneratingRecoverySheet,
                ) {
                    Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Recovery PDF", fontSize = 12.sp)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Encrypt local snapshots (.omnixbak instead of .db)",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Switch(
                checked = state.encryptLocalSnapshots,
                onCheckedChange = { viewModel.setEncryptLocalSnapshots(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
            )
        }
    }
}

@Composable
private fun AutoBackupConfigurationCard(
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities,
    autoBackupEnabled: Boolean,
    onAutoBackupEnabledChange: (Boolean) -> Unit,
    autoBackupDirText: String,
    onAutoBackupDirTextChange: (String) -> Unit,
    autoBackupIntervalHours: Int,
    onAutoBackupIntervalHoursChange: (Int) -> Unit,
    autoBackupMaxRetained: Int,
    onAutoBackupMaxRetainedChange: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Automatic Scheduled Backups",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Creates WAL-safe verified SQLite backups automatically on startup and during background daemon sync. Setting any custom off-site folder requires encryption.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = autoBackupEnabled,
                onCheckedChange = { enabled ->
                    onAutoBackupEnabledChange(enabled)
                    viewModel.saveAutoBackupSettings(
                        enabled = enabled,
                        customDirectory = autoBackupDirText,
                        intervalHours = autoBackupIntervalHours,
                        maxRetained = autoBackupMaxRetained,
                    )
                },
                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = autoBackupDirText,
                onValueChange = onAutoBackupDirTextChange,
                label = { Text("Auto-Backup Destination Folder (blank uses default)") },
                placeholder = {
                    if (state.defaultAutoBackupDirPath.isNotBlank()) {
                        Text(state.defaultAutoBackupDirPath, fontSize = 12.sp)
                    }
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )

            if (filePicker != null && capabilities.supportsDaemonHostPathPicking) {
                OutlinedButton(
                    onClick = {
                        val initial = autoBackupDirText.trim()
                            .ifBlank { state.autoBackupDirPath.ifBlank { null } }
                        val picked = filePicker.pickDirectory(
                            title = "Select Auto-Backup Folder",
                            initialPath = initial,
                        )
                        if (!picked.isNullOrBlank()) {
                            onAutoBackupDirTextChange(picked)
                            viewModel.saveAutoBackupSettings(
                                enabled = autoBackupEnabled,
                                customDirectory = picked,
                                intervalHours = autoBackupIntervalHours,
                                maxRetained = autoBackupMaxRetained,
                            )
                        }
                    },
                    modifier = Modifier.height(54.dp),
                ) {
                    Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pick Folder")
                }
            }

            if (autoBackupDirText.trim() != state.customAutoBackupDir) {
                Button(
                    onClick = {
                        val cleaned = autoBackupDirText.trim()
                        onAutoBackupDirTextChange(cleaned)
                        viewModel.saveAutoBackupSettings(
                            enabled = autoBackupEnabled,
                            customDirectory = cleaned,
                            intervalHours = autoBackupIntervalHours,
                            maxRetained = autoBackupMaxRetained,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    modifier = Modifier.height(54.dp),
                ) {
                    Text("Apply Folder")
                }
            }

            if (autoBackupDirText.isNotBlank() || state.customAutoBackupDir.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        onAutoBackupDirTextChange("")
                        viewModel.saveAutoBackupSettings(
                            enabled = autoBackupEnabled,
                            customDirectory = "",
                            intervalHours = autoBackupIntervalHours,
                            maxRetained = autoBackupMaxRetained,
                        )
                    },
                    modifier = Modifier.height(54.dp),
                ) {
                    Text("Reset Default")
                }
            }
        }

        AutoBackupOptionRow(
            label = "Backup Frequency",
            options = listOf(
                6 to "Every 6 Hours",
                12 to "Every 12 Hours",
                24 to "Daily (Default)",
                168 to "Weekly",
            ),
            selected = autoBackupIntervalHours,
            enabled = autoBackupEnabled,
            onSelect = { hours ->
                onAutoBackupIntervalHoursChange(hours)
                viewModel.saveAutoBackupSettings(
                    enabled = autoBackupEnabled,
                    customDirectory = autoBackupDirText,
                    intervalHours = hours,
                    maxRetained = autoBackupMaxRetained,
                )
            },
        )

        AutoBackupOptionRow(
            label = "Auto-Backup Retention",
            options = listOf(
                7 to "Keep 7",
                14 to "Keep 14 (Default)",
                30 to "Keep 30",
                60 to "Keep 60",
            ),
            selected = autoBackupMaxRetained,
            enabled = autoBackupEnabled,
            onSelect = { retained ->
                onAutoBackupMaxRetainedChange(retained)
                viewModel.saveAutoBackupSettings(
                    enabled = autoBackupEnabled,
                    customDirectory = autoBackupDirText,
                    intervalHours = autoBackupIntervalHours,
                    maxRetained = retained,
                )
            },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.setIncludeWarehouseInAutoBackups(!state.includeWarehouseInAutoBackups) },
        ) {
            Checkbox(
                checked = state.includeWarehouseInAutoBackups,
                onCheckedChange = { viewModel.setIncludeWarehouseInAutoBackups(it) },
            )
            Text(
                text = "Include Omnix collection database(s) in off-PC backups (Complete Suite .omnixbak)",
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
internal fun <T> AutoBackupOptionRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = OmnixNavy)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, text) ->
                val isSelected = selected == value
                val bg = if (isSelected) {
                    if (enabled) OmnixNavy else OmnixNavy.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.surface
                }
                val fg = if (isSelected) {
                    Color.White
                } else if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(bg)
                        .clickable { onSelect(value) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = text,
                        color = fg,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

internal fun formatBackupEpoch(epochMs: Long): String =
    org.edranor.omnix.backoffice.platform.PlatformTime.formatEpochMillisLocalDateTime(epochMs)
