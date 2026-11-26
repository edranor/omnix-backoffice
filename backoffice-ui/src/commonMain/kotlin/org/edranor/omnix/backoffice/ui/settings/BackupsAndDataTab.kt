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

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun SettingsSubTabBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.paddingLarge, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(
                        BorderStroke(
                            1.dp,
                            if (selected) OmnixNavy else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        RoundedCornerShape(8.dp),
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
    HorizontalDivider()
}

@Composable
internal fun StickySettingsSaveBar(
    buttonLabel: String,
    hasUnsavedChanges: Boolean,
    onSave: () -> Unit,
) {
    HorizontalDivider()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = Dimens.paddingLarge, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasUnsavedChanges) {
            Text(
                text = "You have unsaved changes",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = OmnixColors.Warning,
            )
        } else {
            Spacer(modifier = Modifier.width(1.dp))
        }

        Button(
            onClick = onSave,
            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
        ) {
            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(buttonLabel)
        }
    }
}

@Composable
internal fun BackupsAndDataTab(
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker? = null,
    capabilities: ClientCapabilities = viewModel.capabilities,
    onResetComplete: (() -> Unit)? = null,
    onDatabaseRestored: (() -> Unit)? = null,
) {
    val connectivityState by viewModel.connectivityState.collectAsState()
    val backupState by viewModel.backupVaultState.collectAsState()
    var selectedSubTab by remember { mutableStateOf(0) }
    var dbPathText by remember(connectivityState.warehouseDbPath) { mutableStateOf(connectivityState.warehouseDbPath) }
    var autoBackupEnabled by remember(backupState.autoBackupEnabled) { mutableStateOf(backupState.autoBackupEnabled) }
    var autoBackupDirText by remember(backupState.customAutoBackupDir) { mutableStateOf(backupState.customAutoBackupDir) }
    var autoBackupIntervalHours by remember(backupState.autoBackupIntervalHours) { mutableStateOf(backupState.autoBackupIntervalHours) }
    var autoBackupMaxRetained by remember(backupState.autoBackupMaxRetained) { mutableStateOf(backupState.autoBackupMaxRetained) }
    var showResetDialog by remember { mutableStateOf(false) }

    val hasUnsavedDbChanges = dbPathText != connectivityState.warehouseDbPath
    val hasUnsavedBackupChanges = autoBackupEnabled != backupState.autoBackupEnabled ||
        autoBackupDirText != backupState.customAutoBackupDir ||
        autoBackupIntervalHours != backupState.autoBackupIntervalHours ||
        autoBackupMaxRetained != backupState.autoBackupMaxRetained

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubTabBar(
                tabs = listOf("Omnix Database", "Backups & Vault", "Import, Export & Reset"),
                selectedIndex = selectedSubTab,
                onSelect = { selectedSubTab = it },
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (selectedSubTab) {
                    0 -> {
                        WarehouseDatabaseSection(
                            state = connectivityState,
                            dbPathText = dbPathText,
                            filePicker = filePicker,
                            capabilities = capabilities,
                            onDbPathChange = { dbPathText = it },
                            onDbPathPicked = {
                                dbPathText = it
                                viewModel.validateAndSetDbPath(it, onChanged = onResetComplete)
                            },
                        )

                        Spacer(modifier = Modifier.height(Dimens.spacingLarge))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                        SyncCheckSection(viewModel = viewModel)
                    }
                    1 -> BackupAndVaultSection(
                        viewModel = viewModel,
                        filePicker = filePicker,
                        capabilities = capabilities,
                        urlText = connectivityState.storefrontUrl,
                        tokenText = connectivityState.storefrontToken,
                        autoBackupEnabled = autoBackupEnabled,
                        onAutoBackupEnabledChange = { autoBackupEnabled = it },
                        autoBackupDirText = autoBackupDirText,
                        onAutoBackupDirTextChange = { autoBackupDirText = it },
                        autoBackupIntervalHours = autoBackupIntervalHours,
                        onAutoBackupIntervalHoursChange = { autoBackupIntervalHours = it },
                        autoBackupMaxRetained = autoBackupMaxRetained,
                        onAutoBackupMaxRetainedChange = { autoBackupMaxRetained = it },
                        onDatabaseRestored = onDatabaseRestored,
                    )
                    else -> {
                        OcfImportExportSection(
                            viewModel = viewModel,
                            filePicker = filePicker,
                            capabilities = capabilities,
                            onResetComplete = onResetComplete,
                        )

                        Spacer(modifier = Modifier.height(Dimens.spacingLarge))
                        HorizontalDivider()
                        Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                        StorefrontResetDangerSection(
                            isResetting = connectivityState.isResettingStorefront,
                            onOpenResetDialog = { showResetDialog = true },
                        )
                    }
                }
            }

            if (selectedSubTab == 0) {
                StickySettingsSaveBar(
                    buttonLabel = "Save Database Path",
                    hasUnsavedChanges = hasUnsavedDbChanges,
                    onSave = {
                        viewModel.saveConnectivitySettings(
                            SaveConnectivitySettingsParams(
                                url = connectivityState.storefrontUrl,
                                token = connectivityState.storefrontToken,
                                intervalSeconds = connectivityState.syncIntervalSeconds,
                                dbPath = dbPathText,
                            ),
                            onSaved = onResetComplete,
                        )
                    },
                )
            } else if (selectedSubTab == 1) {
                StickySettingsSaveBar(
                    buttonLabel = "Save Backup Settings",
                    hasUnsavedChanges = hasUnsavedBackupChanges,
                    onSave = {
                        viewModel.saveConnectivitySettings(
                            SaveConnectivitySettingsParams(
                                url = connectivityState.storefrontUrl,
                                token = connectivityState.storefrontToken,
                                intervalSeconds = connectivityState.syncIntervalSeconds,
                                dbPath = connectivityState.warehouseDbPath,
                                autoBackupEnabled = autoBackupEnabled,
                                customAutoBackupDir = autoBackupDirText,
                                autoBackupIntervalHours = autoBackupIntervalHours,
                                autoBackupMaxRetained = autoBackupMaxRetained,
                            ),
                            onSaved = onResetComplete,
                        )
                    },
                )
            }
        }
    }

    if (showResetDialog) {
        StorefrontResetConfirmDialog(
            isResetting = connectivityState.isResettingStorefront,
            onDismiss = { showResetDialog = false },
            onConfirm = { flushOrders, flushCustomers, createSafetyBackup ->
                showResetDialog = false
                viewModel.resetStorefrontAndBackoffice(
                    flushOrders = flushOrders,
                    flushCustomers = flushCustomers,
                    createSafetyBackup = createSafetyBackup,
                    onResetComplete = onResetComplete,
                )
            },
        )
    }
}
