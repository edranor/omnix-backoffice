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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun BackupEncryptionSetupDialog(
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities = viewModel.capabilities,
) {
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

    AlertDialog(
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
                        color = if (phraseValid) OmnixColors.SuccessDark else OmnixColors.Error,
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
                                val canPickSavePath = capabilities.supportsDirectFileSave && filePicker != null
                                val pdfDest = if (canPickSavePath) {
                                    filePicker.pickSaveFile(
                                        title = "Save Emergency Recovery Sheet (PDF)",
                                        suggestedFileName = "omnix-emergency-recovery-sheet.pdf",
                                        allowedExtensions = listOf("pdf"),
                                        initialPath = if (capabilities.supportsDaemonHostPathPicking) state.autoBackupDirPath.ifBlank { null } else null,
                                    )
                                } else {
                                    null
                                }
                                if (!canPickSavePath || !pdfDest.isNullOrBlank()) {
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

@Composable
internal fun UnencryptedExportWarningDialog(
    warning: UnencryptedExportWarningState,
    viewModel: SettingsViewModel,
) {
    val targetLabel = if (warning.topology == BackupStorageTopology.CLOUD_SYNCED_FOLDER) {
        "a cloud-synced folder"
    } else {
        "a removable or external drive"
    }
    AlertDialog(
        onDismissRequest = { viewModel.dismissUnencryptedExportWarning() },
        icon = {
            Icon(Icons.Outlined.Warning, contentDescription = null, tint = OmnixColors.Warning, modifier = Modifier.size(28.dp))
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

@Composable
internal fun PendingRestoreInspectionDialog(
    inspection: PendingRestoreInspection,
    isRestoringDatabase: Boolean,
    viewModel: SettingsViewModel,
    onDatabaseRestored: (() -> Unit)?,
) {
    var restorePassphrase by remember(inspection.backupPath) { mutableStateOf("") }
    var showRestorePhrase by remember { mutableStateOf(false) }
    var restoreWarehouseChecked by remember(inspection.backupPath) {
        mutableStateOf(inspection.validation.bundleType == "FULL_SUITE")
    }
    val valRes = inspection.validation

    AlertDialog(
        onDismissRequest = {
            if (!isRestoringDatabase) viewModel.dismissPendingRestore()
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
                        isDaemonHostedSnapshot = inspection.isDaemonHostedSnapshot,
                        onRestored = onDatabaseRestored,
                    )
                },
                enabled = (!valRes.requiresPassphrase || restorePassphrase.isNotEmpty()) && !isRestoringDatabase,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Text("Verify & Restore")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = { viewModel.dismissPendingRestore() },
                enabled = !isRestoringDatabase,
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun StorefrontVaultRestoreDialog(
    urlText: String,
    tokenText: String,
    isRestoringFromVault: Boolean,
    viewModel: SettingsViewModel,
    onDatabaseRestored: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var vaultUrl by remember(urlText) { mutableStateOf(urlText) }
    var vaultToken by remember(tokenText) { mutableStateOf(tokenText) }
    var vaultPassphrase by remember { mutableStateOf("") }
    var showVaultPhrase by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {
            if (!isRestoringFromVault) onDismiss()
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
                    onDismiss()
                    viewModel.restoreFromStorefrontVault(
                        url = vaultUrl,
                        token = vaultToken,
                        passphrase = vaultPassphrase,
                        onRestored = onDatabaseRestored,
                    )
                },
                enabled = vaultUrl.isNotBlank() && vaultToken.isNotBlank() && vaultPassphrase.isNotEmpty() && !isRestoringFromVault,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Text("Download & Restore")
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !isRestoringFromVault,
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun RebuildStorefrontDialog(
    targetStorefrontUrl: String,
    state: BackupAndVaultState,
    viewModel: SettingsViewModel,
    onDatabaseRestored: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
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
                    text = "Push your complete local BackOffice master copy onto the connected Storefront ($targetStorefrontUrl):",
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
                    onDismiss()
                    viewModel.rebuildStorefrontFromLocalMaster(onRebuilt = onDatabaseRestored)
                },
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Text("Rebuild Storefront")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
