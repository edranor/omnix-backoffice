package org.edranor.omnix.backoffice.ui.settings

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
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun BackupAndVaultSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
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
    var showRebuildStorefrontDialog by remember { mutableStateOf(false) }
    var showVaultRestoreDialog by remember { mutableStateOf(false) }

    Text(
        text = "BackOffice Master Backup & Disaster Recovery",
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = OmnixNavy,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "BackOffice mirrors customers, password hashes, orders, CMS configuration, and CMS images alongside your listings. Local app-data rollback snapshots remain optional to encrypt, while automated off-site backups (custom folders, cloud-synced drives, USB/NAS, and Storefront Vault) always require client-side .omnixbak encryption.",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = buildString {
            append("Mirrored locally: ${state.mirroredCustomerCount} customer(s)")
            append(" • ${state.mirroredOrderCount} order(s)")
            append(" • ${state.mirroredCmsAssetCount} CMS image(s)")
            append(" • CMS Snapshot: ${if (state.hasStorefrontConfigSnapshot) "Ready" else "Not pulled yet"}")
        },
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = OmnixNavy,
    )
    if (state.databasePath.isNotBlank()) {
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = "Active DB: ${state.databasePath}  |  Auto-Backups: ${state.autoBackupDirPath}",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // Split Backup Health Status Cards (Local Rollback vs Off-PC Disaster Backup)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val localOk = state.backupHealth.localSnapshotStatus == "OK"
        val localBg = when (state.backupHealth.localSnapshotStatus) {
            "OK" -> Color(0xFFE8F5E9)
            "STALE" -> Color(0xFFFFF8E1)
            else -> Color(0xFFFFEBEE)
        }
        val localAccent = when (state.backupHealth.localSnapshotStatus) {
            "OK" -> Color(0xFF1B5E20)
            "STALE" -> Color(0xFFE65100)
            else -> Color(0xFFC62828)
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
                    text = "Local Rollback Snapshots: ${state.backupHealth.localSnapshotStatus}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = localAccent,
                )
            }
            Text(
                text = state.backupHealth.localLastBackupAtEpochMs?.let {
                    "Last snapshot: ${formatBackupEpoch(it)}"
                } ?: "No local rollback snapshot recorded yet.",
                fontSize = 11.sp,
                color = localAccent,
            )
            Text(
                text = if (state.encryptLocalSnapshots && state.isBackupEncryptionConfigured) {
                    "Format: Encrypted (.omnixbak)"
                } else {
                    "Format: Owner-only SQLite (.db · 0600 / User ACL)"
                },
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val offPcGreen = state.backupHealth.offPcStatus == "GREEN"
        val offPcBg = if (offPcGreen) Color(0xFFE8F5E9) else Color(0xFFFFF8E1)
        val offPcAccent = if (offPcGreen) Color(0xFF1B5E20) else Color(0xFFE65100)
        val offPcLabel = when (state.backupHealth.offPcStatus) {
            "GREEN" -> "Protected (Encrypted)"
            "DISCONNECTED" -> "Drive Disconnected (Local Fallback)"
            else -> "Local Only / Needs Off-PC Copy"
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
                    text = "Off-PC Disaster Backup: $offPcLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = offPcAccent,
                )
            }
            Text(
                text = state.backupHealth.offPcStatusDetail.ifBlank {
                    "Pick a cloud-synced folder, USB drive, or Storefront Vault (with encryption)."
                },
                fontSize = 11.sp,
                color = offPcAccent,
            )
            state.backupHealth.offPcLastBackupAtEpochMs?.let { ts ->
                Text(
                    text = "Last encrypted off-PC copy: ${formatBackupEpoch(ts)}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // Backup Encryption & Printable Recovery Sheet Card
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
                        tint = if (state.isBackupEncryptionConfigured) Color(0xFF1B5E20) else OmnixNavy,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isBackupEncryptionConfigured) {
                            "Backup Encryption: Enabled (.omnixbak • Key ID ${state.backupKeyFingerprint ?: "Active"})"
                        } else {
                            "Backup Encryption: Optional for Local Snapshots (Not Configured)"
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = if (state.isBackupEncryptionConfigured) Color(0xFF1B5E20) else OmnixNavy,
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Uses hybrid RSA-3072 + AES-256-GCM encryption: scheduled backups stay unattended using only your public key, while restores require your Recovery Passphrase.",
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
                        text = if (state.isBackupEncryptionConfigured) "Rotate Encryption Key..." else "Set Up Encryption...",
                        fontSize = 12.sp,
                    )
                }

                OutlinedButton(
                    onClick = {
                        val pdfPath = filePicker?.pickSaveFile(
                            title = "Save Emergency Recovery Sheet (PDF)",
                            suggestedFileName = "omnix-emergency-recovery-sheet.pdf",
                            allowedExtensions = listOf("pdf"),
                            initialPath = state.autoBackupDirPath.ifBlank { null },
                        )
                        if (filePicker == null || !pdfPath.isNullOrBlank()) {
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
                    Text("Print / Save Recovery Sheet (PDF)", fontSize = 12.sp)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Also encrypt default local app-data snapshots (.omnixbak instead of .db)",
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

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // Scheduled Auto-Backup Configuration Panel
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
                onValueChange = { onAutoBackupDirTextChange(it) },
                label = { Text("Auto-Backup Destination Folder (blank uses default)") },
                placeholder = {
                    if (state.defaultAutoBackupDirPath.isNotBlank()) {
                        Text(state.defaultAutoBackupDirPath, fontSize = 12.sp)
                    }
                },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )

            if (filePicker != null) {
                OutlinedButton(
                    onClick = {
                        val initial = autoBackupDirText.trim()
                            .ifBlank { state.autoBackupDirPath.ifBlank { null } }
                        val picked = filePicker.pickDatabaseFolder(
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

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // Zero-Knowledge Storefront Vault Card (Pillar 4)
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
                onClick = { showVaultRestoreDialog = true },
                enabled = !state.isUploadingToVault && !state.isRestoringFromVault && !state.isRestoringDatabase,
            ) {
                Icon(Icons.Outlined.CloudDone, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Restore from Storefront Vault...", fontSize = 12.sp)
            }
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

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
            enabled = !state.isBackingUpDatabase && !state.isRestoringDatabase,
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
                    title = "Create Fair / Complete Suite Backup",
                    suggestedFileName = "omnix-fair-complete-backup.$defaultExt",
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
            enabled = !state.isBackingUpDatabase && !state.isRestoringDatabase,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20)),
        ) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Create Fair / Complete Backup...")
        }

        OutlinedButton(
            onClick = { viewModel.createQuickLocalSnapshot() },
            enabled = !state.isBackingUpDatabase && !state.isRestoringDatabase,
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
            enabled = !state.isBackingUpDatabase && !state.isRestoringDatabase && !state.isInspectingRestoreBackup,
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
            onClick = { showRebuildStorefrontDialog = true },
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

    if (state.showEncryptionSetupPrompt) {
        var passphraseText by remember(state.showEncryptionSetupPrompt, state.suggestedRecoveryPassphrase) {
            mutableStateOf(state.suggestedRecoveryPassphrase)
        }
        var confirmPassphraseText by remember(state.showEncryptionSetupPrompt, state.suggestedRecoveryPassphrase) {
            mutableStateOf(state.suggestedRecoveryPassphrase)
        }
        var showPhrase by remember { mutableStateOf(false) }
        var encryptLocalChecked by remember(state.encryptLocalSnapshots) { mutableStateOf(state.encryptLocalSnapshots) }
        var printRecoverySheetChecked by remember { mutableStateOf(true) }

        val phraseValid = passphraseText.trim().length >= 8 && passphraseText.trim() == confirmPassphraseText.trim()

        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                if (!state.isSettingUpEncryption) viewModel.dismissEncryptionSetupPrompt()
            },
            title = {
                Text(
                    text = if (state.isBackupEncryptionConfigured) "Rotate Backup Encryption Key" else "Set Up Backup Encryption",
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val promptReason = when (state.pendingEncryptionAction) {
                        is PendingBackupEncryptionAction.SaveAutoBackup ->
                            "Automated off-site backups outside the private app-data folder require hybrid .omnixbak encryption."
                        is PendingBackupEncryptionAction.EnableStorefrontVault ->
                            "Zero-Knowledge Storefront Vault unconditionally requires client-side .omnixbak encryption."
                        is PendingBackupEncryptionAction.ExportEncryptedBackup ->
                            "Set a Recovery Passphrase to encrypt your archive as .omnixbak before copying it off-device."
                        null ->
                            "BackOffice encrypts backups unattended using your public key; only your Recovery Passphrase can decrypt and restore them."
                    }
                    Text(text = promptReason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    OutlinedTextField(
                        value = passphraseText,
                        onValueChange = { passphraseText = it },
                        label = { Text("Recovery Passphrase (min 8 chars)") },
                        visualTransformation = if (showPhrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPhrase = !showPhrase }) {
                                Icon(
                                    imageVector = if (showPhrase) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    OutlinedTextField(
                        value = confirmPassphraseText,
                        onValueChange = { confirmPassphraseText = it },
                        label = { Text("Confirm Recovery Passphrase") },
                        visualTransformation = if (showPhrase) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.suggestRecoveryPassphrase() },
                            enabled = !state.isSettingUpEncryption,
                        ) {
                            Text("Generate Passphrase", fontSize = 11.sp)
                        }
                        Text(
                            text = if (passphraseText.trim().length < 8) {
                                "Minimum 8 characters"
                            } else if (passphraseText.trim() != confirmPassphraseText.trim()) {
                                "Passphrases do not match"
                            } else {
                                "Ready"
                            },
                            fontSize = 11.sp,
                            color = if (phraseValid) Color(0xFF1B5E20) else Color(0xFFC62828),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { printRecoverySheetChecked = !printRecoverySheetChecked },
                    ) {
                        Checkbox(checked = printRecoverySheetChecked, onCheckedChange = { printRecoverySheetChecked = it })
                        Text("Print / Save Emergency Recovery Sheet (PDF) immediately", fontSize = 12.sp)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { encryptLocalChecked = !encryptLocalChecked },
                    ) {
                        Checkbox(checked = encryptLocalChecked, onCheckedChange = { encryptLocalChecked = it })
                        Text("Also encrypt default local app-data snapshots (.omnixbak)", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val chosenPhrase = passphraseText.trim()
                        val shouldPrint = printRecoverySheetChecked
                        viewModel.setupBackupEncryption(
                            passphrase = chosenPhrase,
                            encryptLocalSnapshots = encryptLocalChecked,
                            onConfigured = {
                                if (shouldPrint) {
                                    val pdfDest = filePicker?.pickSaveFile(
                                        title = "Save Emergency Recovery Sheet (PDF)",
                                        suggestedFileName = "omnix-emergency-recovery-sheet.pdf",
                                        allowedExtensions = listOf("pdf"),
                                        initialPath = state.autoBackupDirPath.ifBlank { null },
                                    )
                                    if (filePicker == null || !pdfDest.isNullOrBlank()) {
                                        viewModel.generateEmergencyRecoverySheet(
                                            outputPath = pdfDest,
                                            passphraseToPrint = chosenPhrase,
                                        )
                                    }
                                }
                            },
                        )
                    },
                    enabled = phraseValid && !state.isSettingUpEncryption,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    if (state.isSettingUpEncryption) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text("Enable Backup Encryption")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { viewModel.dismissEncryptionSetupPrompt() },
                    enabled = !state.isSettingUpEncryption,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    state.pendingUnencryptedExportWarning?.let { warning ->
        val targetLabel = if (warning.topology == BackupStorageTopology.CLOUD_SYNCED_FOLDER) {
            "a cloud-synced folder"
        } else {
            "a removable or external drive"
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewModel.dismissUnencryptedExportWarning() },
            icon = {
                Icon(Icons.Outlined.Warning, contentDescription = null, tint = Color(0xFFE65100), modifier = Modifier.size(28.dp))
            },
            title = {
                Text("Unencrypted Export to Off-Device Storage?", fontWeight = FontWeight.Bold, color = OmnixNavy)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "You are exporting an unencrypted backup to $targetLabel:\n${warning.destinationPath}",
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "Unencrypted backups contain collector home postal addresses, order histories, and live Storefront / Pulse API tokens. Encrypting as .omnixbak protects this data if the drive is lost or cloud access is compromised.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.proceedWithEncryptionFromExportWarning() },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Text("Set Up Encryption First")
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            viewModel.exportDatabaseBackup(
                                destinationPath = warning.destinationPath,
                                encrypt = false,
                                includeWarehouseDatabases = warning.includeWarehouseDatabases,
                                forceUnencrypted = true,
                            )
                        },
                    ) {
                        Text("Export Unencrypted Anyway")
                    }
                    OutlinedButton(onClick = { viewModel.dismissUnencryptedExportWarning() }) {
                        Text("Cancel")
                    }
                }
            },
        )
    }

    state.pendingRestoreInspection?.let { inspection ->
        var restorePassphrase by remember(inspection.backupPath) { mutableStateOf("") }
        var showRestorePhrase by remember { mutableStateOf(false) }
        var restoreWarehouseChecked by remember(inspection.backupPath) {
            mutableStateOf(inspection.validation.bundleType == "FULL_SUITE")
        }
        val valRes = inspection.validation

        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                if (!state.isRestoringDatabase) viewModel.dismissPendingRestore()
            },
            title = {
                Text(
                    text = "Confirm Live Database Restore",
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Restore BackOffice database contents from:\n${inspection.backupPath}",
                        fontSize = 13.sp,
                    )
                    Text(
                        text = valRes.message,
                        fontSize = 12.sp,
                        color = OmnixNavy,
                        fontWeight = FontWeight.Medium,
                    )
                    if (valRes.requiresPassphrase) {
                        OutlinedTextField(
                            value = restorePassphrase,
                            onValueChange = { restorePassphrase = it },
                            label = { Text("Recovery Passphrase") },
                            visualTransformation = if (showRestorePhrase) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showRestorePhrase = !showRestorePhrase }) {
                                    Icon(
                                        imageVector = if (showRestorePhrase) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }
                    if (valRes.bundleType == "FULL_SUITE" && valRes.warehouseDbNames.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { restoreWarehouseChecked = !restoreWarehouseChecked },
                        ) {
                            Checkbox(
                                checked = restoreWarehouseChecked,
                                onCheckedChange = { restoreWarehouseChecked = it },
                            )
                            Text(
                                text = "Also restore Omnix collection database(s): ${valRes.warehouseDbNames.joinToString(", ")}",
                                fontSize = 12.sp,
                            )
                        }
                    }
                    Text(
                        text = "An automatic pre-restore safety snapshot of your current live database will be saved first, and backup integrity will be verified before any rows are replaced.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val phraseArg = restorePassphrase.takeIf { valRes.requiresPassphrase }
                        val whArg = restoreWarehouseChecked
                        viewModel.restoreDatabaseFromBackup(
                            backupPath = inspection.backupPath,
                            passphrase = phraseArg,
                            restoreWarehouseDatabases = whArg,
                            onRestored = onDatabaseRestored,
                        )
                    },
                    enabled = (!valRes.requiresPassphrase || restorePassphrase.isNotEmpty()) && !state.isRestoringDatabase,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Text("Verify & Restore")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { viewModel.dismissPendingRestore() },
                    enabled = !state.isRestoringDatabase,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showVaultRestoreDialog) {
        var vaultUrl by remember(urlText) { mutableStateOf(urlText) }
        var vaultToken by remember(tokenText) { mutableStateOf(tokenText) }
        var vaultPassphrase by remember { mutableStateOf("") }
        var showVaultPhrase by remember { mutableStateOf(false) }

        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                if (!state.isRestoringFromVault) showVaultRestoreDialog = false
            },
            title = {
                Text("Restore from Zero-Knowledge Storefront Vault", fontWeight = FontWeight.Bold, color = OmnixNavy)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Download the latest encrypted .omnixbak snapshot from Storefront and decrypt it locally with your Recovery Passphrase.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = vaultUrl,
                        onValueChange = { vaultUrl = it },
                        label = { Text("Storefront URL") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = vaultToken,
                        onValueChange = { vaultToken = it },
                        label = { Text("Storefront API Key") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = vaultPassphrase,
                        onValueChange = { vaultPassphrase = it },
                        label = { Text("Recovery Passphrase") },
                        visualTransformation = if (showVaultPhrase) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showVaultPhrase = !showVaultPhrase }) {
                                Icon(
                                    imageVector = if (showVaultPhrase) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showVaultRestoreDialog = false
                        viewModel.restoreFromStorefrontVault(
                            url = vaultUrl,
                            token = vaultToken,
                            passphrase = vaultPassphrase,
                            onRestored = onDatabaseRestored,
                        )
                    },
                    enabled = vaultUrl.isNotBlank() && vaultToken.isNotBlank() && vaultPassphrase.isNotEmpty() && !state.isRestoringFromVault,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Text("Download & Restore")
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showVaultRestoreDialog = false },
                    enabled = !state.isRestoringFromVault,
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRebuildStorefrontDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRebuildStorefrontDialog = false },
            title = {
                Text(
                    text = "Rebuild Storefront from Local Master",
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Push your complete local BackOffice master copy onto the connected Storefront (${urlText.ifBlank { state.storefrontUrl }}):",
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "• CMS branding, Markdown pages, SMTP/payment settings & ${state.mirroredCmsAssetCount} CMS image(s)\n" +
                            "• Shipping & tax plugin configurations\n" +
                            "• Active & reserved catalog listings + warehouse photos\n" +
                            "• ${state.mirroredCustomerCount} customer account(s) (with login password hashes & saved addresses)\n" +
                            "• ${state.mirroredOrderCount} order(s) (with tax & line items)",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRebuildStorefrontDialog = false
                        viewModel.rebuildStorefrontFromLocalMaster(onRebuilt = onDatabaseRestored)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Text("Rebuild Storefront")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showRebuildStorefrontDialog = false }) {
                    Text("Cancel")
                }
            },
        )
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

internal fun formatBackupEpoch(epochMs: Long): String {
    return try {
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    } catch (_: Exception) {
        epochMs.toString()
    }
}
