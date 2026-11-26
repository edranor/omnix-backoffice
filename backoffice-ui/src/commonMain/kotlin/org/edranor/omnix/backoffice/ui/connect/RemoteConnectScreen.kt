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

package org.edranor.omnix.backoffice.ui.connect

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.QrCodeScanner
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
import omnix_backoffice.backoffice_ui.generated.resources.Res
import omnix_backoffice.backoffice_ui.generated.resources.omnix_logo
import org.edranor.omnix.backoffice.storefront.domain.BackofficeDaemonPairingPayload
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.jetbrains.compose.resources.painterResource

@Composable
fun RemoteConnectScreen(
    controller: RemoteConnectController,
    onConnected: (BackofficeDaemonPairingPayload) -> Unit,
    savedConnections: List<BackofficeDaemonPairingPayload> = emptyList(),
    onRemoveSavedConnection: ((BackofficeDaemonPairingPayload) -> Unit)? = null,
    onRequestQrScan: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by controller.uiState.collectAsState()
    var showToken by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Dimens.paddingLarge, vertical = Dimens.paddingLarge),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingLarge),
        ) {
            ConnectScreenHeader()

            PairingQuickImportCard(
                pairingInput = state.pairingInput,
                onPairingInputChange = controller::updatePairingInput,
                onApplyPairingInput = { controller.applyPairingInput() },
                onRequestQrScan = onRequestQrScan,
            )

            ManualDaemonConnectionCard(
                state = state,
                showToken = showToken,
                onToggleShowToken = { showToken = !showToken },
                onUrlChange = controller::updateDaemonUrl,
                onTokenChange = controller::updateBearerToken,
                onLabelChange = controller::updateLabel,
                onTestConnection = controller::testConnection,
                onConnect = { controller.connect(onConnected) },
            )

            if (savedConnections.isNotEmpty()) {
                SavedDaemonsCard(
                    savedConnections = savedConnections,
                    onSelect = controller::selectSavedConnection,
                    onRemove = onRemoveSavedConnection,
                )
            }
        }
    }
}

@Composable
private fun ConnectScreenHeader() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
    ) {
        Image(
            painter = painterResource(Res.drawable.omnix_logo),
            contentDescription = "Omnix BackOffice",
            modifier = Modifier.size(44.dp),
        )
        Column {
            Text(
                text = "Connect to Omnix BackOffice",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = "Pair with a BackOffice daemon running on your PC, Mac, or NAS over LAN or Tailscale.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PairingQuickImportCard(
    pairingInput: String,
    onPairingInputChange: (String) -> Unit,
    onApplyPairingInput: () -> Unit,
    onRequestQrScan: (() -> Unit)?,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.paddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
        ) {
            Text(
                text = "Quick Pair (QR Code or Pairing Link)",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = "On your BackOffice host, open Settings -> Connectivity -> Daemon & Local API -> Pair Client (QR).",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (onRequestQrScan != null) {
                Button(
                    onClick = onRequestQrScan,
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.minTouchTarget),
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Scan Pairing QR Code")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall),
            ) {
                OutlinedTextField(
                    value = pairingInput,
                    onValueChange = onPairingInputChange,
                    label = { Text("Paste Pairing Link (omnixbackoffice://pair?...)") },
                    leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = onApplyPairingInput,
                    enabled = pairingInput.isNotBlank(),
                    modifier = Modifier.heightIn(min = Dimens.minTouchTarget),
                ) {
                    Text("Import")
                }
            }
        }
    }
}

@Composable
private fun ManualDaemonConnectionCard(
    state: RemoteConnectUiState,
    showToken: Boolean,
    onToggleShowToken: () -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onLabelChange: (String) -> Unit,
    onTestConnection: () -> Unit,
    onConnect: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(Dimens.paddingMedium),
            verticalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
        ) {
            Text(
                text = "Daemon Connection Details",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )

            OutlinedTextField(
                value = state.daemonUrl,
                onValueChange = onUrlChange,
                label = { Text("Daemon URL") },
                placeholder = { Text("http://192.168.1.50:8090") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = state.bearerToken,
                onValueChange = onTokenChange,
                label = { Text("Local BackOffice API Bearer Token") },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = onToggleShowToken) {
                        Icon(
                            imageVector = if (showToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (showToken) "Hide token" else "Show token",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = state.label,
                onValueChange = onLabelChange,
                label = { Text("Connection Label (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            state.statusMessage?.let { msg ->
                ConnectProbeStatusBanner(
                    status = state.probeStatus,
                    message = msg,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onTestConnection,
                    enabled = !state.isProbing && state.daemonUrl.isNotBlank() && state.bearerToken.isNotBlank(),
                    modifier = Modifier.weight(1f).heightIn(min = Dimens.minTouchTarget),
                ) {
                    if (state.isProbing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test Connection")
                }

                Button(
                    onClick = onConnect,
                    enabled = !state.isProbing && state.daemonUrl.isNotBlank() && state.bearerToken.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    modifier = Modifier.weight(1f).heightIn(min = Dimens.minTouchTarget),
                ) {
                    Text(if (state.isProbing) "Connecting…" else "Connect")
                }
            }
        }
    }
}

@Composable
private fun ConnectProbeStatusBanner(
    status: RemoteConnectProbeStatus,
    message: String,
) {
    val bgColor = when (status) {
        RemoteConnectProbeStatus.CONNECTED -> OmnixColors.SuccessContainer
        RemoteConnectProbeStatus.ERROR -> OmnixColors.ErrorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val accentColor = when (status) {
        RemoteConnectProbeStatus.CONNECTED -> OmnixColors.SuccessDark
        RemoteConnectProbeStatus.ERROR -> OmnixColors.Error
        else -> OmnixNavy
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val icon = when (status) {
            RemoteConnectProbeStatus.CONNECTED -> Icons.Outlined.CheckCircle
            RemoteConnectProbeStatus.ERROR -> Icons.Outlined.Error
            else -> Icons.Outlined.CloudSync
        }
        Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
        Text(
            text = message,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = accentColor,
        )
    }
}

@Composable
private fun SavedDaemonsCard(
    savedConnections: List<BackofficeDaemonPairingPayload>,
    onSelect: (BackofficeDaemonPairingPayload) -> Unit,
    onRemove: ((BackofficeDaemonPairingPayload) -> Unit)?,
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(Dimens.paddingMedium)) {
            Text(
                text = "Recent Daemons",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
            savedConnections.forEachIndexed { idx, entry ->
                if (idx > 0) HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Dimens.minTouchTarget)
                        .clickable { onSelect(entry) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = entry.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = OmnixNavy)
                        Text(text = entry.baseUrl, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (onRemove != null) {
                        IconButton(onClick = { onRemove(entry) }) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Remove saved daemon",
                                tint = Color.Gray,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
