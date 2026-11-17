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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.PulseQrPairingPayload
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix

@Composable
fun AuditAndSettingsScreen(
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker? = null,
    onDatabaseRestored: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(Dimens.paddingLarge),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Settings & Audit",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Text(
                    text = "Configure local Omnix database connections, storefront sync, sales channel adapters, templates, and check catalog sync.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    viewModel.loadSettings()
                }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Reload", tint = OmnixNavy)
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Feedback Banner
        if (state.feedbackMessage != null) {
            if (!state.isError) {
                androidx.compose.runtime.LaunchedEffect(state.feedbackMessage) {
                    kotlinx.coroutines.delay(4500L)
                    viewModel.dismissFeedback()
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (state.isError) Color(0xFFFFEBEE) else OmnixNavy.copy(alpha = 0.1f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = state.feedbackMessage ?: "",
                        color = if (state.isError) Color(0xFFC62828) else OmnixNavy,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    IconButton(
                        onClick = { viewModel.dismissFeedback() },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = OmnixNavy, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
        }

        // Tabs
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = OmnixNavy,
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connectivity", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Channels & Plugins", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Policy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Policies", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 3,
                onClick = { selectedTab = 3 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Printers", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 4,
                onClick = { selectedTab = 4 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Templates", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 5,
                onClick = { selectedTab = 5 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.SyncProblem, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Sync Check (${state.auditIssues.size})", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Content
        when (selectedTab) {
            0 -> ConnectivitySettingsTab(
                state = state,
                viewModel = viewModel,
                filePicker = filePicker,
                onResetComplete = onDatabaseRestored,
                onDatabaseRestored = onDatabaseRestored,
            )
            1 -> SalesChannelsTab(state, viewModel)
            2 -> PublishingPoliciesTab(state, viewModel)
            3 -> PrintersHardwareTab(state, viewModel)
            4 -> TemplatesLayoutTab(state, viewModel)
            else -> DriftAuditorTab(state, viewModel)
        }
    }
}

@Composable
private fun ConnectivitySettingsTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker? = null,
    onResetComplete: (() -> Unit)? = null,
    onDatabaseRestored: (() -> Unit)? = null,
) {
    var urlText by remember(state.storefrontUrl) { mutableStateOf(state.storefrontUrl) }
    var tokenText by remember(state.storefrontToken) { mutableStateOf(state.storefrontToken) }
    var dbPathText by remember(state.warehouseDbPath) { mutableStateOf(state.warehouseDbPath) }
    var intervalSec by remember(state.syncIntervalSeconds) { mutableStateOf(state.syncIntervalSeconds) }
    var autoBackupEnabled by remember(state.autoBackupEnabled) { mutableStateOf(state.autoBackupEnabled) }
    var autoBackupDirText by remember(state.customAutoBackupDir) { mutableStateOf(state.customAutoBackupDir) }
    var autoBackupIntervalHours by remember(state.autoBackupIntervalHours) { mutableStateOf(state.autoBackupIntervalHours) }
    var autoBackupMaxRetained by remember(state.autoBackupMaxRetained) { mutableStateOf(state.autoBackupMaxRetained) }
    var showResetDialog by remember { mutableStateOf(false) }
    var confirmResetText by remember { mutableStateOf("") }
    var flushOrdersOnReset by remember { mutableStateOf(false) }
    var flushCustomersOnReset by remember { mutableStateOf(false) }
    var showPulsePairingModal by remember { mutableStateOf(false) }
    var showStorefrontToken by remember { mutableStateOf(false) }
    var showPulseApiKey by remember { mutableStateOf(false) }
    var showRegenerateStorefrontDialog by remember { mutableStateOf(false) }
    var showRegeneratePulseDialog by remember { mutableStateOf(false) }
    var showRebuildStorefrontDialog by remember { mutableStateOf(false) }
    var showVaultRestoreDialog by remember { mutableStateOf(false) }
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current

    LaunchedEffect(state.storefrontKeyRotationCount) {
        if (state.storefrontKeyRotationCount > 0) {
            showStorefrontToken = true
        }
    }
    LaunchedEffect(state.pulseKeyRotationCount) {
        if (state.pulseKeyRotationCount > 0) {
            showPulseApiKey = true
        }
    }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingLarge)
                .verticalScroll(rememberScrollState()),
        ) {
            // Section 1: System Daemon & Autostart
            Text(text = "System Daemon & Autostart", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (state.isDaemonRunning) Color(0xFF2E7D32) else Color.Gray),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (state.isDaemonRunning) "Omnix Daemon Active (Listening on :8090)" else "Daemon Inactive",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Handles automated background sync cycles and single-instance GUI wakeup signals.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.isDaemonRunning,
                    onCheckedChange = { viewModel.toggleDaemon(it, onChanged = onResetComplete) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(text = "Start at Operating System Login", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (state.isAutostartSupported) {
                            "Installs desktop/registry launcher entry for seamless background startup."
                        } else {
                            "Autostart is not supported on this platform/configuration."
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.isAutostartEnabled,
                    onCheckedChange = { viewModel.toggleAutostart(it) },
                    enabled = state.isAutostartSupported,
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 2: Omnix Database (SQLite)
            Text(text = "Omnix Database", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Connect to your Omnix catalog and inventory databases. Point to a specific database (e.g. coins.db), a comma-separated list of files, or the Databases folder (e.g. ~/Documents/Omnix/Data/Databases) to include all category databases.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = dbPathText,
                    onValueChange = {
                        dbPathText = it
                        viewModel.validateAndSetDbPath(it, onChanged = onResetComplete)
                    },
                    label = { Text("Omnix Database File(s) or Folder Path") },
                    leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                if (filePicker != null) {
                    Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                    OutlinedButton(
                        onClick = {
                            val picked = filePicker.pickDatabaseFile("Select Omnix Database", dbPathText)
                            if (picked != null) {
                                dbPathText = picked
                                viewModel.validateAndSetDbPath(picked, onChanged = onResetComplete)
                            }
                        },
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pick File")
                    }

                    Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                    OutlinedButton(
                        onClick = {
                            val picked = filePicker.pickDatabaseFolder("Select Omnix Databases Folder", dbPathText)
                            if (picked != null) {
                                dbPathText = picked
                                viewModel.validateAndSetDbPath(picked, onChanged = onResetComplete)
                            }
                        },
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pick Folder")
                    }
                }

                Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (state.isWarehouseConnected) Color(0xFFE8F5E9) else Color(0xFFFFEBEE))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = if (state.isWarehouseConnected) "CONNECTED" else "UNAVAILABLE",
                        color = if (state.isWarehouseConnected) Color(0xFF2E7D32) else Color(0xFFC62828),
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                    )
                }
            }

            if (state.isWarehouseConnected && state.connectedDatabases.isNotEmpty()) {
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Connected database(s): ",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = state.connectedDatabases.joinToString(", "),
                        fontSize = 12.sp,
                        color = OmnixNavy,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 3: Storefront Cloud API Connectivity
            Text(text = "Storefront Cloud Synchronization", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = urlText,
                onValueChange = { urlText = it },
                label = { Text("Storefront Cloud Base URL (e.g. https://my-store.example.com)") },
                modifier = Modifier.fillMaxWidth(0.8f),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(0.92f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it },
                    label = { Text("Storefront API Key") },
                    visualTransformation = if (showStorefrontToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showStorefrontToken = !showStorefrontToken }) {
                                Icon(
                                    imageVector = if (showStorefrontToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showStorefrontToken) "Hide Storefront API Key" else "Show Storefront API Key",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(tokenText.trim()))
                                },
                                enabled = tokenText.isNotBlank(),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy Storefront API Key",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                OutlinedButton(
                    onClick = { showRegenerateStorefrontDialog = true },
                    enabled = urlText.isNotBlank() && tokenText.isNotBlank() && !state.isRotatingStorefrontKey,
                    modifier = Modifier.height(54.dp),
                ) {
                    if (state.isRotatingStorefrontKey) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Regenerating...")
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Regenerate Key...")
                    }
                }
            }

            if (urlText.isNotBlank() && tokenText.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                val storefrontFingerprint = formatKeyFingerprint(tokenText)
                val storefrontPrefix = if (storefrontFingerprint != null) "Key ID: $storefrontFingerprint — " else ""
                val storefrontSourceCaption = when (state.storefrontKeySource) {
                    "database" -> "Active key stored encrypted in Storefront database (AES-256-GCM)"
                    "default_dev" -> "Using Storefront default development fallback — regenerate for production"
                    else -> "Using Storefront .env fallback"
                }
                Text(
                    text = "$storefrontPrefix$storefrontSourceCaption",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(0.92f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.pulseApiKey,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Omnix Pulse App API Key (Read-Only)") },
                    placeholder = { Text("Connect to Storefront to load or generate Pulse API key", fontSize = 12.sp) },
                    visualTransformation = if (showPulseApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showPulseApiKey = !showPulseApiKey }) {
                                Icon(
                                    imageVector = if (showPulseApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = if (showPulseApiKey) "Hide Pulse API Key" else "Show Pulse API Key",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(state.pulseApiKey.trim()))
                                },
                                enabled = state.pulseApiKey.isNotBlank(),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy Pulse API Key",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                OutlinedButton(
                    onClick = { showRegeneratePulseDialog = true },
                    enabled = urlText.isNotBlank() && tokenText.isNotBlank() && !state.isRotatingPulseKey,
                    modifier = Modifier.height(54.dp),
                ) {
                    if (state.isRotatingPulseKey) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Regenerating...")
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Regenerate Pulse Key...")
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            val pulseFingerprint = formatKeyFingerprint(state.pulseApiKey)
            val pulsePrefix = if (pulseFingerprint != null) "Key ID: $pulseFingerprint — " else ""
            val pulseSourceCaption = when (state.pulseKeySource) {
                "database" -> "Active key stored encrypted in Storefront database (AES-256-GCM)"
                "env" -> "Using Storefront .env fallback (PULSE_API_KEY)"
                else -> "Not yet provisioned — connect to Storefront or click Pair / Regenerate"
            }
            Text(
                text = "${pulsePrefix}Scoped read-only key granting access only to live health telemetry (GET /api/v1/pulse/health). $pulseSourceCaption.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val keyMsg = state.keyManagementMessage
            if (keyMsg != null) {
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                val msgBg = if (state.isKeyManagementError) Color(0xFFFFEBEE) else Color(0xFFE8F5E9)
                val msgAccent = if (state.isKeyManagementError) Color(0xFFC62828) else Color(0xFF1B5E20)
                Row(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(msgBg)
                        .border(1.dp, msgAccent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (state.isKeyManagementError) Icons.Outlined.Error else Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = msgAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = keyMsg,
                        color = msgAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (!state.isKeyManagementError &&
                        state.pulseApiKey.isNotBlank() &&
                        keyMsg.contains("Pulse", ignoreCase = true)
                    ) {
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { showPulsePairingModal = true },
                            border = BorderStroke(1.dp, msgAccent.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = msgAccent),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Icon(Icons.Outlined.QrCode, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Show Pairing QR", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { viewModel.dismissKeyManagementFeedback() },
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = msgAccent, modifier = Modifier.size(15.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            // Interval Selector
            Text(text = "Background Polling Frequency", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15 to "15s (Real-Time)", 30 to "30s (Default)", 60 to "1 Minute", 300 to "5 Minutes").forEach { (sec, label) ->
                    val isSelected = intervalSec == sec
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { intervalSec = sec }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            // Test Connection Button Row
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { viewModel.testStorefrontConnection(urlText, tokenText) },
                    enabled = state.connectionStatus != "TESTING",
                ) {
                    if (state.connectionStatus == "TESTING") {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Test Storefront Connection")
                }

                Spacer(modifier = Modifier.width(Dimens.spacingMedium))

                OutlinedButton(
                    onClick = {
                        if (state.pulseApiKey.isBlank()) {
                            viewModel.ensurePulseApiKey(urlText, tokenText)
                        }
                        showPulsePairingModal = true
                    },
                    enabled = urlText.isNotBlank() && (tokenText.isNotBlank() || state.pulseApiKey.isNotBlank()),
                ) {
                    Icon(Icons.Outlined.QrCode, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pair Omnix Pulse App")
                }

                Spacer(modifier = Modifier.width(Dimens.spacingMedium))

                if (state.connectionStatus == "ONLINE") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Online & Authenticated", color = Color(0xFF2E7D32), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                } else if (state.connectionStatus == "ERROR") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Error, contentDescription = null, tint = Color(0xFFC62828), modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(state.connectionError ?: "Connection Failed", color = Color(0xFFC62828), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }

            if (showRegenerateStorefrontDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        if (!state.isRotatingStorefrontKey) showRegenerateStorefrontDialog = false
                    },
                    title = {
                        Text("Regenerate Storefront API Key?", fontWeight = FontWeight.Bold, color = OmnixNavy)
                    },
                    text = {
                        Text(
                            text = "This will generate a new 256-bit Storefront API Key, store it encrypted (AES-256-GCM) in the Storefront database, and automatically update this BackOffice configuration.\n\nThe previous key will stop working immediately. Any other BackOffice installations connected to this Storefront must be updated with the new key.",
                            fontSize = 13.sp,
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showRegenerateStorefrontDialog = false
                                viewModel.regenerateStorefrontApiKey(urlText, tokenText)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text("Regenerate Storefront Key")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { showRegenerateStorefrontDialog = false }) {
                            Text("Cancel")
                        }
                    },
                )
            }

            if (showRegeneratePulseDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        if (!state.isRotatingPulseKey) showRegeneratePulseDialog = false
                    },
                    title = {
                        Text("Regenerate Omnix Pulse API Key?", fontWeight = FontWeight.Bold, color = OmnixNavy)
                    },
                    text = {
                        Text(
                            text = "This will generate a new scoped read-only API key for Omnix Pulse and store it encrypted (AES-256-GCM) in the Storefront database.\n\nAll currently paired Omnix Pulse mobile apps will lose access immediately and will need to be re-paired using the updated QR code.",
                            fontSize = 13.sp,
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showRegeneratePulseDialog = false
                                viewModel.regeneratePulseApiKey(urlText, tokenText)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text("Regenerate Pulse Key")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(onClick = { showRegeneratePulseDialog = false }) {
                            Text("Cancel")
                        }
                    },
                )
            }

            if (showPulsePairingModal) {
                val hasPulseKey = state.pulseApiKey.isNotBlank()
                val pairingPayload = remember(urlText, state.pulseApiKey, state.packingSlipHeader) {
                    if (hasPulseKey) {
                        buildPulsePairingUri(
                            name = state.packingSlipHeader.ifBlank { "Omnix Storefront" },
                            url = urlText.trim(),
                            token = state.pulseApiKey.trim(),
                        )
                    } else {
                        ""
                    }
                }
                val qrMatrix = remember(pairingPayload) {
                    if (pairingPayload.isNotBlank()) generateQrCodeMatrix(pairingPayload, 0) else null
                }
                var copiedPairingLink by remember(pairingPayload) { mutableStateOf(false) }

                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showPulsePairingModal = false },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.QrCode, contentDescription = null, tint = OmnixNavy)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pair Omnix Pulse App", fontWeight = FontWeight.Bold)
                        }
                    },
                    text = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "1. Open Omnix Pulse on your phone and tap Pair -> Scan QR Code (or point your phone's Camera app directly at this QR code).",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "2. Omnix Pulse will automatically import the read-only Pulse API key and connect live telemetry.",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            if (!hasPulseKey) {
                                Box(
                                    modifier = Modifier
                                        .size(220.dp)
                                        .background(Color(0xFFEEEEEE), RoundedCornerShape(12.dp))
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "Connect to Storefront first to provision a dedicated read-only Pulse API key.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                }
                            } else if (qrMatrix != null) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color.White)
                                        .border(1.dp, Color.LightGray, RoundedCornerShape(12.dp))
                                        .padding(14.dp),
                                ) {
                                    QrCodeCanvas(
                                        matrix = qrMatrix,
                                        modifier = Modifier.size(220.dp),
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier.size(220.dp).background(Color(0xFFEEEEEE), RoundedCornerShape(12.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Unable to generate QR code", color = Color.Gray, fontSize = 12.sp)
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "Target: ${urlText.ifBlank { "Not configured" }}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = OmnixNavy,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(pairingPayload))
                                    copiedPairingLink = true
                                },
                                enabled = pairingPayload.isNotBlank(),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (copiedPairingLink) "Copied Pairing Link!" else "Copy Pairing Link", fontSize = 11.sp)
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { showPulsePairingModal = false },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            Text("Close")
                        }
                    },
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 3B: BackOffice Master Database Backup & Disaster Recovery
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
                            autoBackupEnabled = enabled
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
                        onValueChange = { autoBackupDirText = it },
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
                                    autoBackupDirText = picked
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
                                autoBackupDirText = cleaned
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
                                autoBackupDirText = ""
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
                        autoBackupIntervalHours = hours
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
                        autoBackupMaxRetained = retained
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

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 4A: External & Legacy Data Import (OCF)
            Text(text = "External & Legacy Data Import (OCF)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Import products, customers, delivery addresses, historical orders, and public CMS pages from an Omnix Common Format (omnix_common_v1 or omnix_catalog_v1) JSON file into the local BackOffice mirror and Storefront.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.ocfImportPath,
                    onValueChange = { viewModel.updateOcfImportPath(it) },
                    label = { Text("OCF JSON File Path") },
                    placeholder = { Text("/path/to/ocf_archive.json", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                if (filePicker != null) {
                    OutlinedButton(
                        onClick = {
                            val chosen = filePicker.pickJsonFile(
                                title = "Select Omnix Common Format (OCF) JSON",
                                initialPath = state.ocfImportPath.ifBlank { null },
                            )
                            if (!chosen.isNullOrBlank()) {
                                viewModel.updateOcfImportPath(chosen)
                            }
                        },
                        enabled = !state.isImportingArchive,
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Browse...")
                    }
                }

                OutlinedButton(
                    onClick = { viewModel.importOcfArchive(onImported = onResetComplete) },
                    enabled = !state.isImportingArchive,
                    modifier = Modifier.height(54.dp),
                ) {
                    if (state.isImportingArchive) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import OCF File")
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 4B: Open Shop Data Export (OCF & CSV)
            Text(text = "Open Shop Data Export (OCF & CSV)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Export your public shop catalog, customers, order history, and Markdown CMS pages to portable Omnix Common Format (ocf_shop_export.json) and Shopify/spreadsheet-compatible CSVs. Private secrets and cost prices are excluded.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = state.shopExportPath,
                    onValueChange = { viewModel.updateShopExportPath(it) },
                    label = { Text("Export Destination Folder") },
                    placeholder = { Text("/path/to/shop-export", fontSize = 12.sp) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                if (filePicker != null) {
                    OutlinedButton(
                        onClick = {
                            val chosen = filePicker.pickDirectory(
                                title = "Choose Open Shop Export Folder",
                                initialPath = state.shopExportPath.ifBlank { null },
                            )
                            if (!chosen.isNullOrBlank()) {
                                viewModel.updateShopExportPath(chosen)
                            }
                        },
                        enabled = !state.isExportingShopData,
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Browse...")
                    }
                }

                Button(
                    onClick = { viewModel.exportShopData() },
                    enabled = !state.isExportingShopData,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    modifier = Modifier.height(54.dp),
                ) {
                    if (state.isExportingShopData) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Export Shop Data")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(enabled = !state.isExportingShopData) {
                        viewModel.setShopExportIncludeImages(!state.shopExportIncludeImages)
                    },
                ) {
                    Checkbox(
                        checked = state.shopExportIncludeImages,
                        onCheckedChange = { viewModel.setShopExportIncludeImages(it) },
                        enabled = !state.isExportingShopData,
                    )
                    Text(text = "Include product & CMS images", fontSize = 12.sp)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable(enabled = !state.isExportingShopData) {
                        viewModel.setShopExportCreateZip(!state.shopExportCreateZip)
                    },
                ) {
                    Checkbox(
                        checked = state.shopExportCreateZip,
                        onCheckedChange = { viewModel.setShopExportCreateZip(it) },
                        enabled = !state.isExportingShopData,
                    )
                    Text(text = "Create .zip archive", fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 5: Clean Reset & Delist All Storefront Listings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFFFEBEE).copy(alpha = 0.55f))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Delist All & Reset Storefront Tracking",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFFB71C1C),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Purges all listings on Storefront, clears BackOffice listing/hold records, and unlocks the connected Omnix database so it can be replaced or deleted cleanly.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.width(16.dp))

                OutlinedButton(
                    onClick = {
                        confirmResetText = ""
                        showResetDialog = true
                    },
                    enabled = !state.isResettingStorefront,
                ) {
                    Text("Reset Storefront...", color = Color(0xFFB71C1C))
                }
            }

            if (showResetDialog) {
                val trimmed = confirmResetText.trim().uppercase()
                val isConfirmationValid = trimmed in setOf(
                    "CONFIRM",
                    "PURGE",
                    "RESET",
                    "PURGE & LOCK",
                    "PURGE AND LOCK",
                    "PURGE & UNLOCK",
                    "PURGE AND UNLOCK",
                )

                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        if (!state.isResettingStorefront) {
                            showResetDialog = false
                            confirmResetText = ""
                        }
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Error,
                            contentDescription = null,
                            tint = Color(0xFFB71C1C),
                            modifier = Modifier.size(32.dp),
                        )
                    },
                    title = {
                        Text(
                            text = "Reset Storefront & Purge Data",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = Color(0xFFB71C1C),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text(
                                text = "This action will withdraw all listings from Storefront, clear BackOffice tracking/hold records, and unlock the connected warehouse database so it can be replaced or modified cleanly.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            Text(
                                text = "Additional purge options:",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { flushOrdersOnReset = !flushOrdersOnReset }
                                    .padding(vertical = 4.dp),
                            ) {
                                Checkbox(
                                    checked = flushOrdersOnReset,
                                    onCheckedChange = { flushOrdersOnReset = it },
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Also flush Storefront orders & sales history",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (flushOrdersOnReset) Color(0xFFB71C1C) else MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { flushCustomersOnReset = !flushCustomersOnReset }
                                    .padding(vertical = 4.dp),
                            ) {
                                Checkbox(
                                    checked = flushCustomersOnReset,
                                    onCheckedChange = { flushCustomersOnReset = it },
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Also flush registered Storefront customers",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (flushCustomersOnReset) Color(0xFFB71C1C) else MaterialTheme.colorScheme.onSurface,
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = "Type \"CONFIRM\" or \"PURGE\" to continue:",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(6.dp))

                            OutlinedTextField(
                                value = confirmResetText,
                                onValueChange = { confirmResetText = it },
                                placeholder = { Text("CONFIRM", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val flushOrd = flushOrdersOnReset
                                val flushCust = flushCustomersOnReset
                                showResetDialog = false
                                confirmResetText = ""
                                viewModel.resetStorefrontAndBackoffice(
                                    flushOrders = flushOrd,
                                    flushCustomers = flushCust,
                                    onResetComplete = onResetComplete,
                                )
                            },
                            enabled = isConfirmationValid && !state.isResettingStorefront,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                        ) {
                            Text("Confirm Reset & Unlock")
                        }
                    },
                    dismissButton = {
                        OutlinedButton(
                            onClick = {
                                showResetDialog = false
                                confirmResetText = ""
                            },
                            enabled = !state.isResettingStorefront,
                        ) {
                            Text("Cancel")
                        }
                    },
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Save Button
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
                        viewModel.saveConnectivitySettings(
                            url = urlText,
                            token = tokenText,
                            intervalSeconds = intervalSec,
                            dbPath = dbPathText,
                            autoBackupEnabled = autoBackupEnabled,
                            customAutoBackupDir = autoBackupDirText,
                            autoBackupIntervalHours = autoBackupIntervalHours,
                            autoBackupMaxRetained = autoBackupMaxRetained,
                            onSaved = onResetComplete,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save Configuration")
                }
            }
        }
    }
}

@Composable
private fun PublishingPoliciesTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onPoliciesSaved: (() -> Unit)? = null,
) {
    var minBundleValueText by remember(state.minimumBundleValue) { mutableStateOf("%.2f".format(state.minimumBundleValue)) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingLarge)
                .verticalScroll(rememberScrollState()),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Storefront Publishing Policies",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Configure listing validation criteria, price safeguards, and order checkout constraints.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 1: Listing Safeguard Rules
            Text(text = "Listing Safeguard Rules", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Allow Zero-Price (£0.00) / Free Listings", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "When disabled (recommended), any item with a £0.00 asking price fails validation and transitions to FOR_SALE_INVALID status. When enabled, promotional and free items may be published.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.allowZeroPriceItems,
                    onCheckedChange = { viewModel.toggleAllowZeroPriceItems(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 2: Storefront Basket & Order Constraints
            Text(text = "Storefront Basket & Order Constraints", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = minBundleValueText,
                onValueChange = { minBundleValueText = it },
                label = { Text("Minimum Basket / Order Value (£)") },
                supportingText = {
                    Text("Minimum subtotal required for Storefront direct purchase / basket holds. Baskets below this amount cannot proceed to checkout.")
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 3: Listings Manager & Archive Preferences
            Text(text = "Listings Manager & Archive Preferences", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Show Sold & Archive Tab in Listings Manager", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "When disabled (default), Listings Manager strictly focuses on active, sellable stock. When enabled, a 'Sold & Archive' tab appears to browse historical sales and relist items.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.showSoldListingsTab,
                    onCheckedChange = { viewModel.setShowSoldListingsTab(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            if (state.showSoldListingsTab) {
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Archive Retention Window", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Limits which historical listings are loaded into the Sold & Archive tab to maintain snappy performance.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "30" to "30 Days",
                            "60" to "60 Days",
                            "90" to "90 Days",
                            "365" to "1 Year",
                            "ALL" to "All Time",
                        ).forEach { (key, label) ->
                            val isSel = state.listingsArchiveWindow == key
                            OutlinedButton(
                                onClick = { viewModel.setListingsArchiveWindow(key) },
                                shape = RoundedCornerShape(8.dp),
                                colors = if (isSel) {
                                    ButtonDefaults.outlinedButtonColors(
                                        containerColor = OmnixNavy,
                                        contentColor = Color.White,
                                    )
                                } else {
                                    ButtonDefaults.outlinedButtonColors()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(label, fontSize = 11.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Active Policies Summary Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OmnixNavy.copy(alpha = 0.05f))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Direct Sales Channel Architecture",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = OmnixNavy,
                    )
                }
                Text(
                    text = "Omnix operates exclusively on the Direct Storefront showcase channel, providing clean inventory presentation and direct customer inquiries without external marketplace friction.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Security, contentDescription = null, tint = Color(0xFF1565C0), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Jurisdiction & Sanctions Compliance",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = OmnixNavy,
                    )
                }
                Text(
                    text = "Items associated with restricted jurisdictions (e.g. Cuba, Iran, North Korea, Syria, Crimea) are automatically flagged and restricted in accordance with export control policies.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Save Policies Button
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
                        viewModel.savePublishingPolicies(
                            minimumBundleValue = minBundleValueText.toDoubleOrNull() ?: state.minimumBundleValue,
                            onSaved = onPoliciesSaved,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save Policies")
                }
            }
        }
    }
}

@Composable
private fun SalesChannelsTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingLarge)
                .verticalScroll(rememberScrollState()),
        ) {
            // Section 1: Storefront Adapter Capabilities Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Storefront Adapter Capabilities",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Storefront hosts the sales channel adapters and exposes their live readiness via GET /api/v1/adapters/capabilities.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedButton(
                    onClick = { viewModel.refreshAdapterCapabilities() },
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh Capabilities")
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val visibleCapabilities = state.adapterCapabilities.filter {
                    it.adapterId.equals("direct", ignoreCase = true)
                }
                val displayAdapters = if (visibleCapabilities.isNotEmpty()) {
                    visibleCapabilities.map { cap ->
                        Triple(
                            cap.displayName.ifBlank { cap.adapterId },
                            cap.isConfigured,
                            if (cap.isConfigured) "Configured (${cap.supportedCurrencies.joinToString("/")})" else "Not Configured",
                        )
                    }
                } else {
                    listOf(
                        Triple("Direct Storefront", true, "Configured (GBP)"),
                    )
                }

                displayAdapters.forEach { (name, active, statusLabel) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Color(0xFFE8F5E9) else Color(0xFFEEEEEE))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (active) Color(0xFF2E7D32) else Color(0xFF757575)),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) Color(0xFF1B5E20) else Color(0xFF616161),
                            )
                            Text(
                                text = statusLabel,
                                fontSize = 10.sp,
                                color = if (active) Color(0xFF2E7D32) else Color(0xFF757575),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 2: Storefront Plugins (Shipping & Tax)
            PluginsConfigurationSection(state = state, viewModel = viewModel)
        }
    }
}

@Composable
private fun PluginsConfigurationSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val shippingPlugins = state.plugins.filter { it.pluginType.equals("SHIPPING", ignoreCase = true) }
    val taxPlugins = state.plugins.filter { it.pluginType.equals("TAX", ignoreCase = true) }

    val activeShipping = shippingPlugins.firstOrNull { it.isEnabled } ?: shippingPlugins.firstOrNull()
    val activeTax = taxPlugins.firstOrNull { it.isEnabled } ?: taxPlugins.firstOrNull()

    var selectedShippingPluginId by remember(activeShipping?.pluginId) { mutableStateOf(activeShipping?.pluginId ?: "shipping:flat-rate") }
    var selectedTaxPluginId by remember(activeTax?.pluginId) { mutableStateOf(activeTax?.pluginId ?: "tax:noop") }

    // Tax Plugin Options State
    val curTaxPlugin = taxPlugins.find { it.pluginId == selectedTaxPluginId }
    val taxConfig = curTaxPlugin?.config
    var taxRateText by remember(selectedTaxPluginId, taxConfig) {
        val rate = taxConfig?.get("ratePercent")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content else "20.0"
        } ?: "20.0"
        mutableStateOf(rate)
    }
    var taxLabelText by remember(selectedTaxPluginId, taxConfig) {
        val lbl = taxConfig?.get("label")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content else "VAT (20%)"
        } ?: "VAT (20%)"
        mutableStateOf(lbl)
    }
    var taxCountriesText by remember(selectedTaxPluginId, taxConfig) {
        val countries = taxConfig?.get("applyToCountries")?.let {
            if (it is kotlinx.serialization.json.JsonArray) it.joinToString(", ") { el -> (el as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "" }
            else "GB"
        } ?: "GB"
        mutableStateOf(countries)
    }
    var taxShippingChecked by remember(selectedTaxPluginId, taxConfig) {
        val ts = taxConfig?.get("taxShipping")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content.toBooleanStrictOrNull() ?: false else false
        } ?: false
        mutableStateOf(ts)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Storefront Plugins (Shipping & Tax)",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Select active Node.js calculation plugins and configure their rules (stored in Storefront plugin_config).",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedButton(
            onClick = { viewModel.loadPlugins() },
            enabled = !state.isLoadingPlugins,
        ) {
            if (state.isLoadingPlugins) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(6.dp))
            } else {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text("Refresh Plugins")
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // 1. Shipping Plugin Selection Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Active Shipping Plugin", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Text("Calculates delivery options and postage charges for checkout and order fulfillment.", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                }

                PluginDropdownSelector(
                    selectedPluginId = selectedShippingPluginId,
                    plugins = if (shippingPlugins.isNotEmpty()) shippingPlugins else listOf(
                        PluginStateDto(pluginId = "shipping:flat-rate", pluginType = "SHIPPING", name = "Flat Rate Shipping (Default)", isEnabled = true),
                    ),
                    onSelected = { nextId ->
                        selectedShippingPluginId = nextId
                        viewModel.activatePlugin(nextId)
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val currentShipping = shippingPlugins.find { it.pluginId == selectedShippingPluginId }
            Text(
                text = currentShipping?.description?.ifBlank { "Flat rate postage tiers for UK, Europe, and Rest of World." } ?: "Flat rate postage tiers.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (selectedShippingPluginId == "shipping:flat-rate") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tip: Flat-rate postage tiers (Royal Mail 1st Class, Signed For, Europe, World) are managed in Storefront → Content Pages → Terms & Guarantee.",
                    fontSize = 11.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // 2. Tax Plugin Selection & Configuration Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Active Tax Plugin", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Text("Applies sales tax or VAT rules to items and invoices.", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                }

                PluginDropdownSelector(
                    selectedPluginId = selectedTaxPluginId,
                    plugins = if (taxPlugins.isNotEmpty()) taxPlugins else listOf(
                        PluginStateDto(pluginId = "tax:noop", pluginType = "TAX", name = "No Tax / Collector Exempt (Default)", isEnabled = true),
                        PluginStateDto(pluginId = "tax:fixed-rate", pluginType = "TAX", name = "Fixed Rate Tax / VAT", isEnabled = false),
                    ),
                    onSelected = { nextId ->
                        selectedTaxPluginId = nextId
                        viewModel.activatePlugin(nextId)
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (selectedTaxPluginId == "tax:noop") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFFE8F5E9))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Tax Exempt Mode Active: zero sales tax / VAT charged on orders. Slips and invoices strictly omit tax lines by default.",
                            fontSize = 12.sp,
                            color = Color(0xFF1B5E20),
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else if (selectedTaxPluginId == "tax:fixed-rate") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Fixed-Rate Tax / VAT Options", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = OmnixNavy)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = taxRateText,
                            onValueChange = { taxRateText = it },
                            label = { Text("Tax Rate (%)") },
                            modifier = Modifier.width(130.dp),
                            singleLine = true,
                        )

                        OutlinedTextField(
                            value = taxLabelText,
                            onValueChange = { taxLabelText = it },
                            label = { Text("Tax Line Description") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )

                        OutlinedTextField(
                            value = taxCountriesText,
                            onValueChange = { taxCountriesText = it },
                            label = { Text("Country Codes (e.g. GB)") },
                            supportingText = { Text("Empty applies to all") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = taxShippingChecked,
                                onCheckedChange = { taxShippingChecked = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Apply Tax to Postage / Shipping Fee", fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                val rateNum = taxRateText.toDoubleOrNull() ?: 20.0
                                val countriesList = taxCountriesText.split(',')
                                    .map { it.trim().uppercase() }
                                    .filter { it.isNotBlank() }
                                val jsonConfig = kotlinx.serialization.json.buildJsonObject {
                                    put("ratePercent", kotlinx.serialization.json.JsonPrimitive(rateNum))
                                    put("label", kotlinx.serialization.json.JsonPrimitive(taxLabelText.trim()))
                                    put("applyToCountries", kotlinx.serialization.json.JsonArray(countriesList.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                                    put("taxShipping", kotlinx.serialization.json.JsonPrimitive(taxShippingChecked))
                                }
                                viewModel.updatePluginConfiguration(selectedTaxPluginId, jsonConfig)
                            },
                            enabled = !state.isSavingPlugin,
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            if (state.isSavingPlugin) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(modifier = Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text("Save Tax Plugin Options")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDropdownSelector(
    selectedPluginId: String,
    plugins: List<PluginStateDto>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = plugins.find { it.pluginId == selectedPluginId } ?: plugins.firstOrNull()

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = current?.name ?: selectedPluginId,
                    fontSize = 12.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            plugins.forEach { plugin ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = plugin.name,
                                fontWeight = if (plugin.pluginId == selectedPluginId) FontWeight.Bold else FontWeight.Normal,
                                color = if (plugin.pluginId == selectedPluginId) OmnixNavy else Color.Unspecified,
                            )
                            if (plugin.description.isNotBlank()) {
                                Text(
                                    text = plugin.description,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelected(plugin.pluginId)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun DriftAuditorTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingLarge),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Sync Check",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Cross-references live Storefront listings against your Omnix database to detect price discrepancies, unlinked items, and reservation conflicts.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            if (state.auditIssues.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (state.isAuditing) "Comparing storefront with local database..." else "No discrepancies detected. Catalog is fully synchronized.",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.auditIssues) { issue ->
                        AuditIssueCard(
                            issue = issue,
                            onResolve = { action -> viewModel.resolveAuditIssue(issue, action) },
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditIssueCard(
    issue: AuditIssue,
    onResolve: (action: String) -> Unit,
) {
    val (badgeBg, badgeText, titleColor) = when (issue.issueType) {
        AuditIssueType.ORPHAN_LISTING -> Triple(Color(0xFFFFEBEE), Color(0xFFC62828), Color(0xFFC62828))
        AuditIssueType.PRICE_DRIFT -> Triple(Color(0xFFFFF8E1), Color(0xFFF57F17), Color(0xFFF57F17))
        AuditIssueType.GHOST_HOLD -> Triple(Color(0xFFEDE7F6), Color(0xFF512DA8), Color(0xFF512DA8))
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
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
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

@Composable
private fun PrintersHardwareTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    var docPrinter by remember(state.documentPrinter) { mutableStateOf(state.documentPrinter) }
    var lblPrinter by remember(state.labelPrinter) { mutableStateOf(state.labelPrinter) }
    var invPrinter by remember(state.printerInvoice) { mutableStateOf(state.printerInvoice) }
    var outputMode by remember(state.printOutputMode) { mutableStateOf(state.printOutputMode) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = "Printer Routing & Hardware Configuration",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = "Configure dedicated printers for delivery notes, customer invoices, remittance order slips, and thermal parcel/cabinet labels.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Printer Options list: detected system printers + standard fallbacks
            val printerOptions = remember(state.availablePrinters) {
                val detected = state.availablePrinters.filter { it.isNotBlank() }
                val defaults = listOf("SYSTEM_DEFAULT", "PDF_VIEWER")
                defaults + detected.filterNot { it in defaults }
            }

            // 1. Output Mode Selection
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Print Output Destination", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Choose whether slips and delivery notes open directly in an external viewer or spool automatically to the physical printer.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "VIEWER" },
                        ) {
                            RadioButton(
                                selected = outputMode == "VIEWER",
                                onClick = { outputMode = "VIEWER" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Preview in Default PDF App (e.g. Evince / Acrobat)", fontSize = 13.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "DIRECT" },
                        ) {
                            RadioButton(
                                selected = outputMode == "DIRECT",
                                onClick = { outputMode = "DIRECT" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Direct to Physical Printer (CUPS / Spooler)", fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 2. Document & Delivery Note Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Document & Delivery Note Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for Order Packing Slips, Remittance Advice, Dispatch Notes, and Stock Audit Reports.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(docPrinter, isLabel = false) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Document Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = docPrinter,
                        options = printerOptions,
                        onSelected = { docPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Customer Commercial Invoice Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Customer Invoice Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Dedicated A4 printer for formal Commercial Invoices with payment remittance details.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrintInvoice() },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Invoice Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = invPrinter,
                        options = printerOptions,
                        onSelected = { invPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4. Label Printer
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(8.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Thermal Label Printer (Shipping & Item Labels)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for 4x6\" Postal Mailing Labels, 2x2 Coin / Item Flip Tags, and Storage Bin Barcodes.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(lblPrinter, isLabel = true) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Label Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = lblPrinter,
                        options = printerOptions,
                        onSelected = { lblPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Save Button
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        viewModel.savePrinterSettings(
                            documentPrinter = docPrinter,
                            labelPrinter = lblPrinter,
                            invoicePrinter = invPrinter,
                            outputMode = outputMode,
                        )
                    },
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Printer Settings")
                }
            }
        }
    }
}

@Composable
private fun PrinterDropdownSelector(
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    val displayLabel = when (selected) {
        "SYSTEM_DEFAULT" -> "System Default Printer"
        "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
        else -> selected
    }

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(0.55f),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayLabel,
                    fontSize = 13.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Medium,
                )
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                val optLabel = when (option) {
                    "SYSTEM_DEFAULT" -> "System Default Printer"
                    "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
                    else -> option
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optLabel,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun TemplatesLayoutTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    var templateSubTab by remember { mutableStateOf(0) } // 0: Shipping Label, 1: Packing Slip, 2: Invoices, 3: Emails
    var emailTypeIndex by remember { mutableStateOf(0) } // 0: Dispatched, 1: Invoice, 2: Payment, 3: Enquiry

    var returnEnabled by remember(state.shippingLabelReturnEnabled) { mutableStateOf(state.shippingLabelReturnEnabled) }
    var returnName by remember(state.shippingLabelReturnName) { mutableStateOf(state.shippingLabelReturnName) }
    var returnAddress by remember(state.shippingLabelReturnAddress) { mutableStateOf(state.shippingLabelReturnAddress) }
    var labelFooterNote by remember(state.shippingLabelFooterNote) { mutableStateOf(state.shippingLabelFooterNote) }
    var printOrderRef by remember(state.shippingLabelPrintOrderRef) { mutableStateOf(state.shippingLabelPrintOrderRef) }

    var slipHeader by remember(state.packingSlipHeader) { mutableStateOf(state.packingSlipHeader) }
    var slipTagline by remember(state.packingSlipTagline) { mutableStateOf(state.packingSlipTagline) }
    var slipInstructions by remember(state.packingSlipInstructions) { mutableStateOf(state.packingSlipInstructions) }
    var slipFooterNote by remember(state.packingSlipFooterNote) { mutableStateOf(state.packingSlipFooterNote) }
    var remitHoldsOnly by remember(state.packingSlipRemittanceForHoldsOnly) { mutableStateOf(state.packingSlipRemittanceForHoldsOnly) }
    var showTaxOnSlip by remember(state.packingSlipShowTax) { mutableStateOf(state.packingSlipShowTax) }

    var invPrefix by remember(state.invoicePrefix) { mutableStateOf(state.invoicePrefix) }
    var invDueDays by remember(state.invoiceDueDays) { mutableStateOf(state.invoiceDueDays.toString()) }
    var invVatNumber by remember(state.invoiceVatNumber) { mutableStateOf(state.invoiceVatNumber) }
    var invBankName by remember(state.invoiceBankName) { mutableStateOf(state.invoiceBankName) }
    var invAccName by remember(state.invoiceBankAccountName) { mutableStateOf(state.invoiceBankAccountName) }
    var invSortCode by remember(state.invoiceBankSortCode) { mutableStateOf(state.invoiceBankSortCode) }
    var invAccNum by remember(state.invoiceBankAccountNumber) { mutableStateOf(state.invoiceBankAccountNumber) }
    var invIban by remember(state.invoiceBankIban) { mutableStateOf(state.invoiceBankIban) }
    var invFooterNote by remember(state.invoiceFooterNote) { mutableStateOf(state.invoiceFooterNote) }

    var emDispSub by remember(state.emailDispatchedSubject) { mutableStateOf(state.emailDispatchedSubject) }
    var emDispBody by remember(state.emailDispatchedBody) { mutableStateOf(state.emailDispatchedBody) }
    var emInvSub by remember(state.emailInvoiceSubject) { mutableStateOf(state.emailInvoiceSubject) }
    var emInvBody by remember(state.emailInvoiceBody) { mutableStateOf(state.emailInvoiceBody) }
    var emPaySub by remember(state.emailPaymentSubject) { mutableStateOf(state.emailPaymentSubject) }
    var emPayBody by remember(state.emailPaymentBody) { mutableStateOf(state.emailPaymentBody) }
    var emEnqSub by remember(state.emailEnquirySubject) { mutableStateOf(state.emailEnquirySubject) }
    var emEnqBody by remember(state.emailEnquiryBody) { mutableStateOf(state.emailEnquiryBody) }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // Header Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Document, Label, Invoice & Email Templates",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Customise your 4\"×6\" thermal shipping labels, A4 order packing slips, commercial invoices, and buyer transactional email notifications.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            viewModel.resetTemplatesToDefaults {
                                returnEnabled = true
                                returnName = "Sample Coin Shop"
                                returnAddress = "14 Sample Street, Sample Lane\nExample Town, Suffolk, EX1 1AA\nUnited Kingdom"
                                labelFooterNote = "FRAGILE — PLEASE DO NOT BEND"
                                printOrderRef = true
                                slipHeader = "Sample Coin Shop"
                                slipTagline = "Affordable Coins and More"
                                slipInstructions = "Cheques and postal orders should be made payable to S. Seller. Please quote order reference on the reverse."
                                slipFooterNote = "Thank you for collecting with us! 14-day no-quibble return privilege on original holders."
                                remitHoldsOnly = true
                                showTaxOnSlip = false
                                invPrefix = "INV-"
                                invDueDays = "7"
                                invVatNumber = ""
                                invBankName = "Barclays Bank UK"
                                invAccName = "Sample Coin Shop"
                                invSortCode = ""
                                invAccNum = ""
                                invIban = ""
                                invFooterNote = "Payment is due within 7 days of invoice date. Please quote invoice number as payment reference."
                                emDispSub = "{storeName} — Order {orderNumber} Dispatched"
                                emDispBody = "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!"
                                emInvSub = "{storeName} — Invoice Order Received ({orderNumber})"
                                emInvBody = "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}"
                                emPaySub = "{storeName} — Payment Confirmed for Order {orderNumber}"
                                emPayBody = "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}"
                                emEnqSub = "Re: [{sku}] {itemTitle}"
                                emEnqBody = "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}"
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Reset to Defaults", fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            viewModel.saveTemplateSettings(
                                shippingLabelReturnEnabled = returnEnabled,
                                shippingLabelReturnName = returnName,
                                shippingLabelReturnAddress = returnAddress,
                                shippingLabelFooterNote = labelFooterNote,
                                shippingLabelPrintOrderRef = printOrderRef,
                                packingSlipHeader = slipHeader,
                                packingSlipTagline = slipTagline,
                                packingSlipInstructions = slipInstructions,
                                packingSlipFooterNote = slipFooterNote,
                                packingSlipRemittanceForHoldsOnly = remitHoldsOnly,
                                packingSlipShowTax = showTaxOnSlip,
                                emailDispatchedSubject = emDispSub,
                                emailDispatchedBody = emDispBody,
                                emailInvoiceSubject = emInvSub,
                                emailInvoiceBody = emInvBody,
                                emailPaymentSubject = emPaySub,
                                emailPaymentBody = emPayBody,
                                emailEnquirySubject = emEnqSub,
                                emailEnquiryBody = emEnqBody,
                            )
                            viewModel.saveInvoiceSettings(
                                prefix = invPrefix,
                                dueDays = invDueDays.toIntOrNull() ?: 7,
                                vatNumber = invVatNumber,
                                bankName = invBankName,
                                accountName = invAccName,
                                sortCode = invSortCode,
                                accountNumber = invAccNum,
                                iban = invIban,
                                footerNote = invFooterNote,
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save All Templates", fontSize = 12.sp)
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Sub-Navigation Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .padding(4.dp),
            ) {
                listOf(
                    Pair("4\" × 6\" Shipping Label", Icons.Outlined.LocalShipping),
                    Pair("A4 Packing Slip & Receipt", Icons.Outlined.Description),
                    Pair("Commercial Invoices", Icons.Outlined.ReceiptLong),
                    Pair("Transactional & Reply Emails", Icons.Outlined.Email),
                ).forEachIndexed { idx, pair ->
                    val isSel = templateSubTab == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSel) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { templateSubTab = idx }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                pair.second,
                                contentDescription = null,
                                tint = if (isSel) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = pair.first,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 13.sp,
                                color = if (isSel) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Sub-Panel Content
            when (templateSubTab) {
                0 -> {
                    // 4" x 6" Thermal Label Editor
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Return Address Banner", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                            Text("Prints small 'If undelivered, return to:' banner at top of label", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = returnEnabled,
                                            onCheckedChange = { returnEnabled = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }

                                    if (returnEnabled) {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        OutlinedTextField(
                                            value = returnName,
                                            onValueChange = { returnName = it },
                                            label = { Text("Sender / Store Business Name") },
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedTextField(
                                            value = returnAddress,
                                            onValueChange = { returnAddress = it },
                                            label = { Text("Sender Return Postal Address (Multi-line)") },
                                            modifier = Modifier.fillMaxWidth(),
                                            minLines = 3,
                                            maxLines = 4,
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Label Footer Directives", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = labelFooterNote,
                                        onValueChange = { labelFooterNote = it },
                                        label = { Text("Parcel Handling Advisory Note") },
                                        placeholder = { Text("e.g. FRAGILE — PLEASE DO NOT BEND") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Order Reference & Items Bar", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Prints ORDER REF (ORD-...) and line item count at base", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = printOrderRef,
                                            onCheckedChange = { printOrderRef = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            OutlinedButton(
                                onClick = { viewModel.printSampleShippingLabel() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Print Test Label with Current Settings")
                            }
                        }

                        // Right: Live Visual Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live 4\" × 6\" Label Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    if (returnEnabled) {
                                        Text("If undelivered, return to: ${returnName.ifBlank { "Sample Coin Shop" }}", fontSize = 9.sp, color = Color.DarkGray, fontWeight = FontWeight.Medium)
                                        val retLines = returnAddress.lines().filter { it.isNotBlank() }
                                        Text(retLines.joinToString(", ").take(45), fontSize = 8.sp, color = Color.Gray)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        HorizontalDivider(color = Color.LightGray)
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF0F4FA))
                                            .padding(horizontal = 8.dp, vertical = 5.dp),
                                    ) {
                                        Text("Royal Mail 1st Class (UK only)", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text("DELIVER TO:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("Robert Scott", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                                    Text("14 Sample Street, Sample Lane", fontSize = 12.sp, color = Color.Black)
                                    Text("Example Town, Suffolk", fontSize = 12.sp, color = Color.Black)
                                    Text("EX1 1AA", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.Black)
                                    Text("United Kingdom", fontSize = 12.sp, color = Color.Black)

                                    Spacer(modifier = Modifier.height(18.dp))

                                    if (labelFooterNote.isNotBlank()) {
                                        Text(labelFooterNote, fontWeight = FontWeight.Bold, fontSize = 10.sp, color = OmnixNavy)
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }

                                    if (printOrderRef) {
                                        HorizontalDivider(thickness = 1.5.dp, color = Color.Black)
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("ORDER REF: ORD-2026-0272", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Color.Black)
                                        Text("Date: 2026-11-08   |   Items: 10", fontSize = 9.sp, color = Color.DarkGray)
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // A4 Packing Slip & Receipt Editor
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Store Branding & Header", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipHeader,
                                        onValueChange = { slipHeader = it },
                                        label = { Text("Document Header Store Name") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipTagline,
                                        onValueChange = { slipTagline = it },
                                        label = { Text("Store Tagline / Subtitle") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Payment Advice & Remittance Advice", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = slipInstructions,
                                        onValueChange = { slipInstructions = it },
                                        label = { Text("Payment Instructions for Postal Cheques & Orders") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 4,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    OutlinedTextField(
                                        value = slipFooterNote,
                                        onValueChange = { slipFooterNote = it },
                                        label = { Text("Returns Policy & Inspection Notice") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 3,
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Tear-Off Remittance Advice Rule", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Only print tear-off slip for unpaid postal holds (omit for paid orders)", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = remitHoldsOnly,
                                            onCheckedChange = { remitHoldsOnly = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column {
                                            Text("Show Tax / VAT Line on Packing Slip", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Omitted by default for collector sales; enable only if required", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                        Switch(
                                            checked = showTaxOnSlip,
                                            onCheckedChange = { showTaxOnSlip = it },
                                            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy, checkedTrackColor = OmnixNavy.copy(alpha = 0.5f)),
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            OutlinedButton(
                                onClick = { viewModel.printSamplePackingSlip() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Print Test Packing Slip with Current Settings")
                            }
                        }

                        // Right: Live Visual Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live A4 Packing Slip Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(slipHeader.ifBlank { "Sample Coin Shop" }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                                    if (slipTagline.isNotBlank()) {
                                        Text(slipTagline, fontSize = 10.sp, color = Color.Gray)
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider()
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text("INVOICE / DISPATCH TO:", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                            Text("Arthur Pendelton", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            Text("42 High Street, Winchester", fontSize = 10.sp)
                                            Text("SO23 9BL, United Kingdom", fontSize = 10.sp)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("ORDER REF: ORD-2026-0001", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                            Text("Date: 2026-11-08", fontSize = 10.sp, color = Color.DarkGray)
                                            Text("Status: PAID (PayPal)", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32))
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF8FAFD))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Text("DISPATCH & FULFILLMENT INFORMATION:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                                            Text("Payment received via PayPal. Dispatched via Royal Mail 1st Class.", fontSize = 9.sp, color = Color.DarkGray)
                                            Text(slipFooterNote, fontSize = 9.sp, color = Color.DarkGray)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text("Thank you for your order with ${slipHeader.ifBlank { "Sample Coin Shop" }}!", fontWeight = FontWeight.Bold, fontSize = 10.sp, color = OmnixNavy)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Commercial Invoices Configuration & Preview
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        // Left: Form Inputs
                        Column(modifier = Modifier.weight(1.1f)) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Invoice Numbering & Payment Terms", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invPrefix,
                                            onValueChange = { invPrefix = it },
                                            label = { Text("Invoice Prefix") },
                                            placeholder = { Text("INV-") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invDueDays,
                                            onValueChange = { invDueDays = it.filter { ch -> ch.isDigit() } },
                                            label = { Text("Payment Due (Days)") },
                                            placeholder = { Text("7") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedTextField(
                                        value = invVatNumber,
                                        onValueChange = { invVatNumber = it },
                                        label = { Text("VAT / Tax Registration Number (Optional)") },
                                        placeholder = { Text("e.g. GB 123 4567 89 or leave blank") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Bank Transfer & Remittance Details", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Text(
                                        "Printed in a prominent remittance box on customer invoices for BACS / wire payments.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invBankName,
                                            onValueChange = { invBankName = it },
                                            label = { Text("Bank Name") },
                                            placeholder = { Text("e.g. Barclays Bank UK") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invAccName,
                                            onValueChange = { invAccName = it },
                                            label = { Text("Account Beneficiary Name") },
                                            placeholder = { Text("e.g. Sample Coin Shop Ltd") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))

                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedTextField(
                                            value = invSortCode,
                                            onValueChange = { invSortCode = it },
                                            label = { Text("Sort Code") },
                                            placeholder = { Text("20-00-00") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = invAccNum,
                                            onValueChange = { invAccNum = it },
                                            label = { Text("Account Number") },
                                            placeholder = { Text("12345678") },
                                            modifier = Modifier.weight(1f),
                                            singleLine = true,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(10.dp))

                                    OutlinedTextField(
                                        value = invIban,
                                        onValueChange = { invIban = it },
                                        label = { Text("IBAN / BIC / Swift Code (Optional for Overseas)") },
                                        placeholder = { Text("e.g. GB29 BARC 2000 0012 3456 78") },
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Invoice Terms & Footer Policy", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = invFooterNote,
                                        onValueChange = { invFooterNote = it },
                                        label = { Text("Invoice Footer / Payment Terms Notice") },
                                        modifier = Modifier.fillMaxWidth(),
                                        minLines = 2,
                                        maxLines = 4,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { viewModel.testPrintInvoice() },
                                    modifier = Modifier.weight(1f),
                                    enabled = !state.isTestingPrinter,
                                ) {
                                    Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Preview Sample Invoice PDF")
                                }
                                Button(
                                    onClick = {
                                        viewModel.saveInvoiceSettings(
                                            prefix = invPrefix,
                                            dueDays = invDueDays.toIntOrNull() ?: 7,
                                            vatNumber = invVatNumber,
                                            bankName = invBankName,
                                            accountName = invAccName,
                                            sortCode = invSortCode,
                                            accountNumber = invAccNum,
                                            iban = invIban,
                                            footerNote = invFooterNote,
                                        )
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                                ) {
                                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save Invoice Settings")
                                }
                            }
                        }

                        // Right: Live Visual Invoice Preview
                        Column(modifier = Modifier.weight(0.9f)) {
                            Text("Live A4 Commercial Invoice Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text(slipHeader.ifBlank { "Sample Coin Shop" }, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                                            if (slipTagline.isNotBlank()) {
                                                Text(slipTagline, fontSize = 10.sp, color = Color.Gray)
                                            }
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("COMMERCIAL INVOICE", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = OmnixNavy)
                                            Text("Invoice No: ${invPrefix.ifBlank { "INV-" }}SAMPLE-1001", fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
                                            Text("Date: 2026-11-12", fontSize = 9.sp, color = Color.DarkGray)
                                            val dueText = "Due in ${invDueDays.ifBlank { "7" }} days"
                                            Text("Terms: $dueText", fontSize = 9.sp, color = Color(0xFFC62828), fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider()
                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Column {
                                            Text("INVOICE TO (BUYER):", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.Gray)
                                            Text("Arthur Pendelton", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                            Text("10 Downing Street, London", fontSize = 10.sp)
                                            Text("SW1A 2AA, United Kingdom", fontSize = 10.sp)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            if (invVatNumber.isNotBlank()) {
                                                Text("VAT Reg: $invVatNumber", fontSize = 9.sp, color = Color.DarkGray)
                                            }
                                            Text("Payment: Direct Bank Transfer / BACS", fontSize = 9.sp, color = Color.DarkGray)
                                            Text("Status: UNPAID", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFFC62828))
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Line items preview
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFF1F5F9))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("1887 Victoria Double Florin Roman I", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                                Text("£150.00", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            }
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("Postage & Packing (Royal Mail Tracked)", fontSize = 9.sp, color = Color.Gray)
                                                Text("£4.50", fontSize = 9.sp, color = Color.Gray)
                                            }
                                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text("TOTAL DUE:", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = OmnixNavy)
                                                Text("£154.50", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, color = OmnixNavy)
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Remittance box preview
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(Color(0xFFEFF6FF))
                                            .padding(8.dp),
                                    ) {
                                        Column {
                                            Text("REMITTANCE & BANK DETAILS FOR PAYMENT:", fontWeight = FontWeight.Bold, fontSize = 9.sp, color = OmnixNavy)
                                            if (invBankName.isNotBlank()) Text("Bank: $invBankName", fontSize = 9.sp)
                                            if (invAccName.isNotBlank()) Text("Account Name: $invAccName", fontSize = 9.sp)
                                            if (invSortCode.isNotBlank()) Text("Sort Code: $invSortCode", fontSize = 9.sp)
                                            if (invAccNum.isNotBlank()) Text("Account No: $invAccNum", fontSize = 9.sp)
                                            if (invIban.isNotBlank()) Text("IBAN: $invIban", fontSize = 9.sp)
                                            Text("Payment Reference: ${invPrefix.ifBlank { "INV-" }}SAMPLE-1001", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                                        }
                                    }

                                    if (invFooterNote.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(invFooterNote, fontSize = 9.sp, color = Color.DarkGray)
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    // Transactional & Reply Emails Editor
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(3.dp),
                        ) {
                            listOf(
                                "Order Dispatched",
                                "Invoice / Hold Placed",
                                "Payment Confirmed",
                                "Enquiry Quick Reply",
                            ).forEachIndexed { idx, label ->
                                val isSel = emailTypeIndex == idx
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (isSel) OmnixNavy else Color.Transparent)
                                        .clickable { emailTypeIndex = idx }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // Placeholder pills
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Available Dynamic Placeholders:", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = OmnixNavy)
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(
                                        "{customerName}",
                                        "{orderNumber}",
                                        "{storeName}",
                                        "{shippingMethod}",
                                        "{trackingInfo}",
                                        "{totalAmount}",
                                        "{taxAmount}",
                                        "{taxLabel}",
                                        "{paymentMethod}",
                                        "{shippingAddress}",
                                        "{itemCount}",
                                        "{sku}",
                                        "{itemTitle}",
                                    ).forEach { tag ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(tag, fontSize = 10.sp, color = OmnixNavy, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        val curSubject = when (emailTypeIndex) {
                            0 -> emDispSub
                            1 -> emInvSub
                            2 -> emPaySub
                            else -> emEnqSub
                        }
                        val curBody = when (emailTypeIndex) {
                            0 -> emDispBody
                            1 -> emInvBody
                            2 -> emPayBody
                            else -> emEnqBody
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            // Left: Editors
                            Column(modifier = Modifier.weight(1.1f)) {
                                OutlinedTextField(
                                    value = curSubject,
                                    onValueChange = { updated ->
                                        when (emailTypeIndex) {
                                            0 -> emDispSub = updated
                                            1 -> emInvSub = updated
                                            2 -> emPaySub = updated
                                            else -> emEnqSub = updated
                                        }
                                    },
                                    label = { Text("Email Subject Line") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                OutlinedTextField(
                                    value = curBody,
                                    onValueChange = { updated ->
                                        when (emailTypeIndex) {
                                            0 -> emDispBody = updated
                                            1 -> emInvBody = updated
                                            2 -> emPayBody = updated
                                            else -> emEnqBody = updated
                                        }
                                    },
                                    label = { Text("Email Message Body") },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 8,
                                    maxLines = 12,
                                )
                            }

                            // Right: Simulated Rendered Preview
                            Column(modifier = Modifier.weight(0.9f)) {
                                Text("Rendered Email Preview", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                                Spacer(modifier = Modifier.height(8.dp))

                                val sampleStore = slipHeader.ifBlank { "Sample Coin Shop" }
                                val previewSubject = curSubject
                                    .replace("{storeName}", sampleStore)
                                    .replace("{orderNumber}", "ORD-2026-0272")
                                    .replace("{customerName}", "Robert Scott")
                                    .replace("{sku}", "COIN-17060")
                                    .replace("{itemTitle}", "Czech 1991 Slovak Fed Rep 1 Koruna")

                                val previewBody = curBody
                                    .replace("{storeName}", sampleStore)
                                    .replace("{orderNumber}", "ORD-2026-0272")
                                    .replace("{customerName}", "Robert Scott")
                                    .replace("{shippingMethod}", "Royal Mail 1st Class (UK only)")
                                    .replace("{trackingInfo}", "\nTracking Reference: RM123456789GB\n")
                                    .replace("{totalAmount}", "3.95")
                                    .replace("{paymentMethod}", "PayPal")
                                    .replace("{shippingAddress}", "Robert Scott\n14 Sample Street, Sample Lane\nExample Town, EX1 1AA")
                                    .replace("{itemCount}", "10")
                                    .replace("{sku}", "COIN-17060")
                                    .replace("{itemTitle}", "Czech 1991 Slovak Fed Rep 1 Koruna")

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = CardDefaults.cardColors(containerColor = Color.White),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                                ) {
                                    Column(modifier = Modifier.padding(16.dp)) {
                                        Text("Subject: $previewSubject", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = OmnixNavy)
                                        Spacer(modifier = Modifier.height(6.dp))
                                        HorizontalDivider()
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Text(
                                            text = previewBody,
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp,
                                            color = Color(0xFF212121),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> AutoBackupOptionRow(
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

private fun formatBackupEpoch(epochMs: Long): String {
    return try {
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    } catch (_: Exception) {
        epochMs.toString()
    }
}

private fun formatKeyFingerprint(rawKey: String): String? {
    val trimmed = rawKey.trim()
    if (trimmed.length < 12) return null
    val prefix = when {
        trimmed.startsWith("omnix_sk_", ignoreCase = true) -> "omnix_sk_"
        trimmed.startsWith("omnix_pk_", ignoreCase = true) -> "omnix_pk_"
        else -> "${trimmed.take(4)}_"
    }
    return "${prefix}…${trimmed.takeLast(6)}"
}

internal fun buildPulsePairingUri(name: String, url: String, token: String): String {
    fun enc(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
    val cleanName = name.trim().ifBlank { "Omnix Storefront" }
    val cleanUrl = url.trim().removeSuffix("/")
    val cleanToken = token.trim()
    return "omnixpulse://pair?v=1&name=${enc(cleanName)}&url=${enc(cleanUrl)}&token=${enc(cleanToken)}"
}

