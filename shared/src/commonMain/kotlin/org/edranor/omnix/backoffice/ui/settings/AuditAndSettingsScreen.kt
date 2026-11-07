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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.domain.EbayAdapterConfig
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
fun AuditAndSettingsScreen(
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker? = null,
    onEbayConfigSaved: (() -> Unit)? = null,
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
                    text = "Configure local Omnix database connections, storefront sync, sales channel adapters, and check for price drift.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    viewModel.loadSettings()
                    onEbayConfigSaved?.invoke()
                }) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Reload", tint = OmnixNavy)
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Feedback Banner
        if (state.feedbackMessage != null) {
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
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.feedbackMessage ?: "",
                        color = if (state.isError) Color(0xFFC62828) else OmnixNavy,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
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
                        Text("Service & Connectivity", fontWeight = FontWeight.SemiBold)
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
                        Text("Sales Channels (eBay)", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.SyncProblem, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Remote Drift & Orphan Auditor (${state.auditIssues.size})", fontWeight = FontWeight.SemiBold)
                    }
                },
            )
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Content
        when (selectedTab) {
            0 -> ConnectivitySettingsTab(state, viewModel, filePicker, onEbayConfigSaved)
            1 -> SalesChannelsTab(state, viewModel, onEbayConfigSaved)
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
) {
    var urlText by remember(state.storefrontUrl) { mutableStateOf(state.storefrontUrl) }
    var tokenText by remember(state.storefrontToken) { mutableStateOf(state.storefrontToken) }
    var dbPathText by remember(state.warehouseDbPath) { mutableStateOf(state.warehouseDbPath) }
    var intervalSec by remember(state.syncIntervalSeconds) { mutableStateOf(state.syncIntervalSeconds) }
    var minEbayValueText by remember(state.minEbayItemValue) { mutableStateOf("%.2f".format(state.minEbayItemValue)) }
    var minBundleValueText by remember(state.minimumBundleValue) { mutableStateOf("%.2f".format(state.minimumBundleValue)) }
    var confirmReset by remember { mutableStateOf(false) }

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

            OutlinedTextField(
                value = tokenText,
                onValueChange = { tokenText = it },
                label = { Text("Sync API Bearer Token") },
                modifier = Modifier.fillMaxWidth(0.8f),
                singleLine = true,
            )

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
                    onClick = { viewModel.testStorefrontConnection() },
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

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 4: Publishing & Validation Policies
            Text(text = "Publishing & Marketplace Policies", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Configure marketplace safeguard rules and validation criteria before items are published.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Allow Zero-Price (£0.00) / Free Listings", fontWeight = FontWeight.Bold, fontSize = 14.sp)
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

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = minEbayValueText,
                    onValueChange = { minEbayValueText = it },
                    label = { Text("Minimum eBay Item Value (£)") },
                    supportingText = {
                        Text("Items priced below this value route to Direct Storefront instead of eBay.")
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = minBundleValueText,
                    onValueChange = { minBundleValueText = it },
                    label = { Text("Minimum Basket / Order Value (£)") },
                    supportingText = {
                        Text("Minimum subtotal required for Storefront direct purchase / basket holds.")
                    },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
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

                if (!confirmReset) {
                    OutlinedButton(
                        onClick = { confirmReset = true },
                        enabled = !state.isResettingStorefront,
                    ) {
                        Text("Reset Storefront...", color = Color(0xFFB71C1C))
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { confirmReset = false }) {
                            Text("Cancel")
                        }
                        Button(
                            onClick = {
                                confirmReset = false
                                viewModel.resetStorefrontAndBackoffice(onResetComplete = onResetComplete)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                        ) {
                            Text("Confirm Purge & Unlock")
                        }
                    }
                }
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
                            minEbayItemValue = minEbayValueText.toDoubleOrNull() ?: state.minEbayItemValue,
                            minimumBundleValue = minBundleValueText.toDoubleOrNull() ?: state.minimumBundleValue,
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
private fun SalesChannelsTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onEbayConfigSaved: (() -> Unit)? = null,
) {
    var enabled by remember(state.ebayConfig.enabled) { mutableStateOf(state.ebayConfig.enabled) }
    var environment by remember(state.ebayConfig.environment) { mutableStateOf(state.ebayConfig.environment) }
    var marketplaceId by remember(state.ebayConfig.marketplaceId) { mutableStateOf(state.ebayConfig.marketplaceId) }
    var clientId by remember(state.ebayConfig.clientId) { mutableStateOf(state.ebayConfig.clientId) }
    var devId by remember(state.ebayConfig.devId) { mutableStateOf(state.ebayConfig.devId) }
    var clientSecret by remember(state.ebayConfig.clientSecret) { mutableStateOf(state.ebayConfig.clientSecret) }
    var ruName by remember(state.ebayConfig.ruName) { mutableStateOf(state.ebayConfig.ruName) }
    var refreshToken by remember(state.ebayConfig.refreshToken) { mutableStateOf(state.ebayConfig.refreshToken) }
    var merchantLocationKey by remember(state.ebayConfig.merchantLocationKey) { mutableStateOf(state.ebayConfig.merchantLocationKey) }
    var fulfillmentPolicyId by remember(state.ebayConfig.fulfillmentPolicyId) { mutableStateOf(state.ebayConfig.fulfillmentPolicyId) }
    var paymentPolicyId by remember(state.ebayConfig.paymentPolicyId) { mutableStateOf(state.ebayConfig.paymentPolicyId) }
    var returnPolicyId by remember(state.ebayConfig.returnPolicyId) { mutableStateOf(state.ebayConfig.returnPolicyId) }

    var showSecrets by remember { mutableStateOf(false) }

    fun currentConfigSnapshot(): EbayAdapterConfig = EbayAdapterConfig(
        enabled = enabled,
        environment = environment,
        marketplaceId = marketplaceId,
        clientId = clientId,
        devId = devId,
        clientSecret = clientSecret,
        ruName = ruName,
        refreshToken = refreshToken,
        merchantLocationKey = merchantLocationKey,
        fulfillmentPolicyId = fulfillmentPolicyId,
        paymentPolicyId = paymentPolicyId,
        returnPolicyId = returnPolicyId,
    )

    val ebayRemoteCap = state.adapterCapabilities.firstOrNull { it.adapterId.equals("ebay", ignoreCase = true) }
    val hasLocalEbayCreds = clientId.isNotBlank() && refreshToken.isNotBlank()
    val isEbayReady = enabled && hasLocalEbayCreds && (ebayRemoteCap?.isConfigured ?: true)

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
                        text = "Storefront hosts the sales channel adapters (Direct, eBay) and exposes their live readiness via GET /api/v1/adapters/capabilities.",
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
                val visibleCapabilities = state.adapterCapabilities.filterNot {
                    it.adapterId.equals("colnect", ignoreCase = true)
                }
                val displayAdapters = if (visibleCapabilities.isNotEmpty()) {
                    visibleCapabilities.map { cap ->
                        val isEbay = cap.adapterId.equals("ebay", ignoreCase = true)
                        val effectiveActive = if (isEbay) isEbayReady else cap.isConfigured
                        val statusLabel = when {
                            isEbay && !enabled -> "Disabled"
                            effectiveActive -> "Configured (${cap.supportedCurrencies.joinToString("/")})"
                            else -> "Not Configured"
                        }
                        Triple(cap.displayName.ifBlank { cap.adapterId }, effectiveActive, statusLabel)
                    }
                } else {
                    listOf(
                        Triple("Direct Storefront", true, "Configured (GBP)"),
                        Triple(
                            "eBay ($environment)",
                            isEbayReady,
                            if (!enabled) "Disabled" else if (isEbayReady) "Configured (GBP)" else "Not Configured",
                        ),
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

            // Section 2: eBay Channel Mode & Environment
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enable eBay Sales Channel Adapter",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "When enabled and configured, Storefront can publish, revise, and withdraw listings on eBay and poll eBay orders.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        enabled = it
                        viewModel.toggleEbayEnabled(it, onEbayConfigSaved)
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "eBay API Environment", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "SANDBOX" to "Sandbox (api.sandbox.ebay.com)",
                            "PRODUCTION" to "Production (api.ebay.com)",
                        ).forEach { (envCode, label) ->
                            val isSelected = environment.equals(envCode, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { environment = envCode }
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
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Target Marketplace", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "EBAY_GB" to "EBAY_GB (UK £)",
                            "EBAY_US" to "EBAY_US (US $)",
                            "EBAY_DE" to "EBAY_DE (DE €)",
                            "EBAY_AU" to "EBAY_AU (AU $)",
                        ).forEach { (mktCode, label) ->
                            val isSelected = marketplaceId.equals(mktCode, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { marketplaceId = mktCode }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 3: Developer Keyset & OAuth Credentials
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "eBay Developer Keyset & OAuth 2.0 Credentials",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Enter the Application Keys and User Refresh Token from developer.ebay.com for the selected environment ($environment).",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedButton(onClick = { showSecrets = !showSecrets }) {
                    Icon(
                        imageVector = if (showSecrets) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (showSecrets) "Hide Secrets" else "Show Secrets")
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = clientId,
                    onValueChange = { clientId = it },
                    label = { Text("App ID (Client ID)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = devId,
                    onValueChange = { devId = it },
                    label = { Text("Dev ID") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = clientSecret,
                    onValueChange = { clientSecret = it },
                    label = { Text("Cert ID (Client Secret)") },
                    visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = ruName,
                    onValueChange = { ruName = it },
                    label = { Text("OAuth Redirect URL Name (RuName)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = refreshToken,
                onValueChange = { refreshToken = it },
                label = { Text("OAuth User Refresh Token (v^1.1#i^1#...)") },
                visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 4: Business Policies & Dispatch Location
            Text(
                text = "eBay Business Policies & Dispatch Location",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Required by the eBay Inventory API when creating offers on $marketplaceId.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = fulfillmentPolicyId,
                    onValueChange = { fulfillmentPolicyId = it },
                    label = { Text("Postage / Fulfillment Policy ID") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = paymentPolicyId,
                    onValueChange = { paymentPolicyId = it },
                    label = { Text("Payment Policy ID") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = returnPolicyId,
                    onValueChange = { returnPolicyId = it },
                    label = { Text("Return Policy ID") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )

                OutlinedTextField(
                    value = merchantLocationKey,
                    onValueChange = { merchantLocationKey = it },
                    label = { Text("Merchant Location Key (e.g. DEFAULT_UK)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Verification & Save Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = { viewModel.verifyEbayConnection(currentConfigSnapshot()) },
                        enabled = state.ebayVerifyStatus != "VERIFYING",
                    ) {
                        if (state.ebayVerifyStatus == "VERIFYING") {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        } else {
                            Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Verify eBay Connection")
                    }

                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))

                    when (state.ebayVerifyStatus) {
                        "VERIFIED" -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = state.ebayVerifyMessage ?: "eBay Connection Verified",
                                    color = Color(0xFF2E7D32),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        "ERROR" -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Error, contentDescription = null, tint = Color(0xFFC62828), modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = state.ebayVerifyMessage ?: "Verification Failed",
                                    color = Color(0xFFC62828),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        viewModel.saveEbayConfig(
                            config = currentConfigSnapshot(),
                            onSaved = onEbayConfigSaved,
                        )
                    },
                    enabled = !state.isSavingEbay,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    if (state.isSavingEbay) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text("Save & Push to Storefront")
                }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Remote Drift & Orphan Listing Auditor",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Cross-references live Storefront cloud listings against your Omnix database to detect price drift, orphan items, and ghost holds.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        Text("Run Audit Scan")
                    }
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
                            text = if (state.isAuditing) "Scanning storefront cloud database..." else "No integrity or drift issues detected. Catalog is fully synchronized.",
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
                        text = issue.sku ?: issue.storefrontListingId,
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
