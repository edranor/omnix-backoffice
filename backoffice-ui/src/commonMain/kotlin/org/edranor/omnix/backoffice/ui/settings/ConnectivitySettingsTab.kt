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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import org.edranor.omnix.backoffice.platform.copyTextToClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix

@Composable
internal fun ConnectivitySettingsTab(
    viewModel: SettingsViewModel,
    onResetComplete: (() -> Unit)? = null,
) {
    val state by viewModel.connectivityState.collectAsState()
    var selectedSubTab by remember { mutableStateOf(0) }
    var urlText by remember(state.storefrontUrl) { mutableStateOf(state.storefrontUrl) }
    var tokenText by remember(state.storefrontToken) { mutableStateOf(state.storefrontToken) }
    var intervalSec by remember(state.syncIntervalSeconds) { mutableStateOf(state.syncIntervalSeconds) }
    var showPulsePairingModal by remember { mutableStateOf(false) }
    var showStorefrontToken by remember { mutableStateOf(false) }
    var showPulseApiKey by remember { mutableStateOf(false) }

    val hasUnsavedChanges = urlText != state.storefrontUrl ||
        tokenText != state.storefrontToken ||
        intervalSec != state.syncIntervalSeconds

    LaunchedEffect(state.storefrontKeyRotationCount) {
        if (state.storefrontKeyRotationCount > 0) showStorefrontToken = true
    }
    LaunchedEffect(state.pulseKeyRotationCount) {
        if (state.pulseKeyRotationCount > 0) showPulseApiKey = true
    }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            SettingsSubTabBar(
                tabs = listOf("Storefront & Pulse", "Daemon & Local API"),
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
                if (selectedSubTab == 0) {
                    StorefrontCloudSyncSection(
                        state = state,
                        viewModel = viewModel,
                        urlText = urlText,
                        onUrlChange = { urlText = it },
                        tokenText = tokenText,
                        onTokenChange = { tokenText = it },
                        intervalSec = intervalSec,
                        onIntervalChange = { intervalSec = it },
                        showStorefrontToken = showStorefrontToken,
                        onToggleStorefrontToken = { showStorefrontToken = !showStorefrontToken },
                        showPulseApiKey = showPulseApiKey,
                        onTogglePulseApiKey = { showPulseApiKey = !showPulseApiKey },
                        onOpenPulsePairing = {
                            if (state.pulseApiKey.isBlank()) {
                                viewModel.ensurePulseApiKey(urlText, tokenText)
                            }
                            showPulsePairingModal = true
                        },
                    )
                } else {
                    DaemonAndAutostartSection(
                        state = state,
                        onToggleDaemon = { viewModel.toggleDaemon(it, onChanged = onResetComplete) },
                        onToggleAutostart = { viewModel.toggleAutostart(it) },
                    )
                    SectionDividerSpacer()
                    NotificationsAndAlertsSection(
                        state = state,
                        onSave = { desktop, email, recipient, scope ->
                            viewModel.saveNotificationSettings(desktop, email, recipient, scope)
                        },
                    )
                }
            }

            if (selectedSubTab == 0) {
                StickySettingsSaveBar(
                    buttonLabel = "Save Connectivity",
                    hasUnsavedChanges = hasUnsavedChanges,
                    onSave = {
                        viewModel.saveConnectivitySettings(
                            SaveConnectivitySettingsParams(
                                url = urlText,
                                token = tokenText,
                                intervalSeconds = intervalSec,
                                dbPath = state.warehouseDbPath,
                            ),
                            onSaved = onResetComplete,
                        )
                    },
                )
            }
        }
    }

    if (showPulsePairingModal) {
        val storeTitle = viewModel.printersAndTemplatesState.collectAsState().value.packingSlipHeader
        PulsePairingModalDialog(
            urlText = urlText,
            pulseApiKey = state.pulseApiKey,
            storeTitle = storeTitle,
            onDismiss = { showPulsePairingModal = false },
        )
    }
}

@Composable
private fun SectionDividerSpacer() {
    Spacer(modifier = Modifier.height(Dimens.spacingLarge))
    HorizontalDivider()
    Spacer(modifier = Modifier.height(Dimens.spacingLarge))
}

@Composable
private fun DaemonAndAutostartSection(
    state: ConnectivitySettingsState,
    onToggleDaemon: (Boolean) -> Unit,
    onToggleAutostart: (Boolean) -> Unit,
) {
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
                        .background(if (state.isDaemonRunning) OmnixColors.Success else Color.Gray),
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
            onCheckedChange = onToggleDaemon,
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
                text = when {
                    state.isAutostartSupported ->
                        "Installs desktop/registry launcher entry for seamless background startup."
                    state.isRemoteEngine ->
                        "Autostart is managed on the remote BackOffice host."
                    else ->
                        "Autostart is not supported on this platform/configuration."
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Switch(
            checked = state.isAutostartEnabled,
            onCheckedChange = onToggleAutostart,
            enabled = state.isAutostartSupported,
            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
        )
    }

    if (state.localIpcToken.isNotBlank()) LocalIpcTokenCard(state.localIpcToken)
}

@Composable
internal fun WarehouseDatabaseSection(
    state: ConnectivitySettingsState,
    dbPathText: String,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities = ClientCapabilities(isRemoteEngine = state.isRemoteEngine),
    onDbPathChange: (String) -> Unit,
    onDbPathPicked: (String) -> Unit = onDbPathChange,
) {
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
            onValueChange = onDbPathChange,
            label = { Text("Omnix Database File(s) or Folder Path") },
            leadingIcon = { Icon(Icons.Outlined.Storage, contentDescription = null) },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )

        if (filePicker != null && capabilities.supportsDaemonHostPathPicking) {
            Spacer(modifier = Modifier.width(Dimens.spacingSmall))
            OutlinedButton(
                onClick = { filePicker.pickDatabaseFile("Select Omnix Database", dbPathText)?.let(onDbPathPicked) },
                modifier = Modifier.height(54.dp),
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Pick File")
            }

            Spacer(modifier = Modifier.width(Dimens.spacingSmall))
            OutlinedButton(
                onClick = { filePicker.pickDatabaseFolder("Select Omnix Databases Folder", dbPathText)?.let(onDbPathPicked) },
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
                .background(if (state.isWarehouseConnected) OmnixColors.SuccessContainer else OmnixColors.ErrorContainer)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(
                text = if (state.isWarehouseConnected) "CONNECTED" else "UNAVAILABLE",
                color = if (state.isWarehouseConnected) OmnixColors.Success else OmnixColors.Error,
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
}

@Composable
private fun StorefrontCloudSyncSection(
    state: ConnectivitySettingsState,
    viewModel: SettingsViewModel,
    urlText: String,
    onUrlChange: (String) -> Unit,
    tokenText: String,
    onTokenChange: (String) -> Unit,
    intervalSec: Int,
    onIntervalChange: (Int) -> Unit,
    showStorefrontToken: Boolean,
    onToggleStorefrontToken: () -> Unit,
    showPulseApiKey: Boolean,
    onTogglePulseApiKey: () -> Unit,
    onOpenPulsePairing: () -> Unit,
) {
    var showRegenerateStorefrontDialog by remember { mutableStateOf(false) }
    var showRegeneratePulseDialog by remember { mutableStateOf(false) }

    Text(text = "Storefront Cloud Synchronization", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    OutlinedTextField(
        value = urlText,
        onValueChange = onUrlChange,
        label = { Text("Storefront Cloud Base URL (e.g. https://my-store.example.com)") },
        modifier = Modifier.fillMaxWidth(0.8f),
        singleLine = true,
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    StorefrontApiKeysSection(
        state = state,
        urlText = urlText,
        tokenText = tokenText,
        showStorefrontToken = showStorefrontToken,
        showPulseApiKey = showPulseApiKey,
        actions = StorefrontApiKeyActions(
            onTokenChange = onTokenChange,
            onToggleStorefrontToken = onToggleStorefrontToken,
            onTogglePulseApiKey = onTogglePulseApiKey,
            onRequestRotateStorefront = { showRegenerateStorefrontDialog = true },
            onRequestRotatePulse = { showRegeneratePulseDialog = true },
            onAutoRotateDaysChange = { viewModel.updateStorefrontKeyAutoRotateDays(it) },
            onOpenPulsePairing = onOpenPulsePairing,
            onDismissKeyFeedback = { viewModel.dismissKeyManagementFeedback() },
        ),
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    StorefrontPollingFrequencyRow(intervalSec = intervalSec, onIntervalChange = onIntervalChange)

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    StorefrontConnectionActionsRow(
        state = state,
        urlText = urlText,
        tokenText = tokenText,
        onTestConnection = { viewModel.testStorefrontConnection(urlText, tokenText) },
        onOpenPulsePairing = onOpenPulsePairing,
    )

    if (showRegenerateStorefrontDialog) {
        ConfirmKeyRotationDialog(
            title = "Regenerate Storefront API Key?",
            body = "This will generate a new 256-bit Storefront API Key, store it encrypted (AES-256-GCM) in the Storefront database, and automatically update this BackOffice configuration.\n\nThe previous key will stop working immediately. Any other BackOffice installations connected to this Storefront must be updated with the new key.",
            confirmLabel = "Regenerate Storefront Key",
            isRotating = state.isRotatingStorefrontKey,
            onDismiss = { showRegenerateStorefrontDialog = false },
            onConfirm = {
                showRegenerateStorefrontDialog = false
                viewModel.regenerateStorefrontApiKey(urlText, tokenText)
            },
        )
    }

    if (showRegeneratePulseDialog) {
        ConfirmKeyRotationDialog(
            title = "Regenerate Omnix Pulse API Key?",
            body = "This will generate a new scoped read-only API key for Omnix Pulse and store it encrypted (AES-256-GCM) in the Storefront database.\n\nAll currently paired Omnix Pulse mobile apps will lose access immediately and will need to be re-paired using the updated QR code.",
            confirmLabel = "Regenerate Pulse Key",
            isRotating = state.isRotatingPulseKey,
            onDismiss = { showRegeneratePulseDialog = false },
            onConfirm = {
                showRegeneratePulseDialog = false
                viewModel.regeneratePulseApiKey(urlText, tokenText)
            },
        )
    }
}

private data class StorefrontApiKeyActions(
    val onTokenChange: (String) -> Unit,
    val onToggleStorefrontToken: () -> Unit,
    val onTogglePulseApiKey: () -> Unit,
    val onRequestRotateStorefront: () -> Unit,
    val onRequestRotatePulse: () -> Unit,
    val onAutoRotateDaysChange: (Int) -> Unit,
    val onOpenPulsePairing: () -> Unit,
    val onDismissKeyFeedback: () -> Unit,
)

@Composable
private fun StorefrontApiKeysSection(
    state: ConnectivitySettingsState,
    urlText: String,
    tokenText: String,
    showStorefrontToken: Boolean,
    showPulseApiKey: Boolean,
    actions: StorefrontApiKeyActions,
) {
    ApiKeyRow(
        value = tokenText,
        onValueChange = actions.onTokenChange,
        readOnly = false,
        label = "Storefront API Key",
        placeholder = null,
        isRevealed = showStorefrontToken,
        onToggleReveal = actions.onToggleStorefrontToken,
        showDescription = "Show Storefront API Key",
        hideDescription = "Hide Storefront API Key",
        copyDescription = "Copy Storefront API Key",
        onCopy = { copyTextToClipboard(tokenText.trim()) },
        rotateButtonLabel = "Regenerate Key...",
        isRotating = state.isRotatingStorefrontKey,
        rotateEnabled = urlText.isNotBlank() && tokenText.isNotBlank() && !state.isRotatingStorefrontKey,
        onRotateClick = actions.onRequestRotateStorefront,
    )

    if (urlText.isNotBlank() && tokenText.isNotBlank()) {
        Spacer(modifier = Modifier.height(4.dp))
        val storefrontFingerprint = formatKeyFingerprint(tokenText)
        val storefrontPrefix = if (storefrontFingerprint != null) "Key ID: $storefrontFingerprint — " else ""
        val storefrontSourceCaption = when (state.storefrontKeySource) {
            "database" -> "Active key stored encrypted in Storefront database (AES-256-GCM)"
            "default_dev" -> "Using Storefront default development fallback — regenerate for production"
            else -> "Using Storefront .env fallback"
        }
        val rotatedDateSuffix = state.storefrontKeyRotatedAt
            ?.trim()
            ?.take(10)
            ?.takeIf { it.isNotBlank() }
            ?.let { " · Last rotated: $it" }
            ?: ""
        Text(
            text = "$storefrontPrefix$storefrontSourceCaption$rotatedDateSuffix",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(10.dp))
        Text(text = "Automatic Storefront Key Rotation", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Off", 30 to "30 Days", 90 to "90 Days", 180 to "180 Days").forEach { (days, label) ->
                val isSelected = state.storefrontKeyAutoRotateDays == days
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { actions.onAutoRotateDaysChange(days) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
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
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "When enabled, BackOffice rotates the Storefront API key on schedule with a 5-minute grace window so in-flight requests do not fail.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    ApiKeyRow(
        value = state.pulseApiKey,
        onValueChange = {},
        readOnly = true,
        label = "Omnix Pulse App API Key (Read-Only)",
        placeholder = "Connect to Storefront to load or generate Pulse API key",
        isRevealed = showPulseApiKey,
        onToggleReveal = actions.onTogglePulseApiKey,
        showDescription = "Show Pulse API Key",
        hideDescription = "Hide Pulse API Key",
        copyDescription = "Copy Pulse API Key",
        onCopy = { copyTextToClipboard(state.pulseApiKey.trim()) },
        rotateButtonLabel = "Regenerate Pulse Key...",
        isRotating = state.isRotatingPulseKey,
        rotateEnabled = urlText.isNotBlank() && tokenText.isNotBlank() && !state.isRotatingPulseKey,
        onRotateClick = actions.onRequestRotatePulse,
    )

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
        KeyManagementFeedbackBanner(
            message = keyMsg,
            isError = state.isKeyManagementError,
            hasPulseKey = state.pulseApiKey.isNotBlank(),
            onShowPairingQr = actions.onOpenPulsePairing,
            onDismiss = actions.onDismissKeyFeedback,
        )
    }
}

@Composable
private fun StorefrontPollingFrequencyRow(
    intervalSec: Int,
    onIntervalChange: (Int) -> Unit,
) {
    Text(text = "Background Polling Frequency", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    Spacer(modifier = Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(15 to "15s (Real-Time)", 30 to "30s (Default)", 60 to "1 Minute", 300 to "5 Minutes").forEach { (sec, label) ->
            val isSelected = intervalSec == sec
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { onIntervalChange(sec) }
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

@Composable
private fun StorefrontConnectionActionsRow(
    state: ConnectivitySettingsState,
    urlText: String,
    tokenText: String,
    onTestConnection: () -> Unit,
    onOpenPulsePairing: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium)) {
        OutlinedButton(onClick = onTestConnection, enabled = state.connectionStatus != "TESTING") {
            if (state.connectionStatus == "TESTING") {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text("Test Storefront Connection")
        }
        OutlinedButton(
            onClick = onOpenPulsePairing,
            enabled = urlText.isNotBlank() && (tokenText.isNotBlank() || state.pulseApiKey.isNotBlank()),
        ) {
            Icon(Icons.Outlined.QrCode, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Pair Omnix Pulse App")
        }
        if (state.connectionStatus == "ONLINE") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = OmnixColors.Success, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Online & Authenticated", color = OmnixColors.Success, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        } else if (state.connectionStatus == "ERROR") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Error, contentDescription = null, tint = OmnixColors.Error, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(state.connectionError ?: "Connection Failed", color = OmnixColors.Error, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}
