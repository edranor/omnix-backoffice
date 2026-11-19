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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.CloudUpload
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
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix

@Composable
internal fun ConnectivitySettingsTab(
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
            BackupAndVaultSection(
                state = state,
                viewModel = viewModel,
                filePicker = filePicker,
                urlText = urlText,
                tokenText = tokenText,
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
