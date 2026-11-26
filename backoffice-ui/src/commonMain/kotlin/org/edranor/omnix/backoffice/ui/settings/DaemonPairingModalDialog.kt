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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.platform.copyTextToClipboard
import org.edranor.omnix.backoffice.platform.suggestLocalLanHost
import org.edranor.omnix.backoffice.storefront.domain.BackofficePairingCodec
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix

@Composable
internal fun DaemonPairingModalDialog(
    localIpcToken: String,
    defaultPort: Int = 8090,
    defaultName: String = BackofficePairingCodec.DEFAULT_NAME,
    onDismiss: () -> Unit,
) {
    val initialUrl = remember(defaultPort) {
        val host = suggestLocalLanHost() ?: "127.0.0.1"
        "http://$host:$defaultPort"
    }
    var daemonUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var daemonName by remember(defaultName) { mutableStateOf(defaultName.ifBlank { BackofficePairingCodec.DEFAULT_NAME }) }
    var copiedLink by remember(daemonUrl, daemonName, localIpcToken) { mutableStateOf(false) }

    val normalizedUrlResult = remember(daemonUrl) { BackofficePairingCodec.normalizeDaemonUrl(daemonUrl) }
    val validUrl = normalizedUrlResult.getOrElse { "" }
    val isLoopback = validUrl.isNotBlank() && BackofficePairingCodec.isLoopbackUrl(validUrl)
    val pairingUri = remember(validUrl, localIpcToken, daemonName) {
        if (validUrl.isNotBlank() && localIpcToken.isNotBlank()) {
            BackofficePairingCodec.buildPairingUri(
                baseUrl = validUrl,
                token = localIpcToken,
                name = daemonName,
            )
        } else {
            ""
        }
    }
    val qrMatrix = remember(pairingUri) {
        if (pairingUri.isNotBlank()) generateQrCodeMatrix(pairingUri, 0) else null
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(
            modifier = Modifier.omnixDialogSize(maxWidth = 560.dp, maxHeight = 760.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.QrCode, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Pair Remote BackOffice Client",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                }

                Text(
                    text = "Scan this QR code from Omnix BackOffice on iPad, or copy the pairing link into a remote desktop client's Connect screen.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = daemonUrl,
                    onValueChange = { daemonUrl = it },
                    label = { Text("Reachable Daemon URL") },
                    placeholder = { Text("http://192.168.1.50:$defaultPort") },
                    singleLine = true,
                    isError = normalizedUrlResult.isFailure,
                    supportingText = normalizedUrlResult.exceptionOrNull()?.message?.let { err ->
                        { Text(err, color = OmnixColors.Error, fontSize = 11.sp) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = daemonName,
                    onValueChange = { daemonName = it },
                    label = { Text("Connection Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (isLoopback) {
                    LoopbackPairingWarningBanner()
                }

                DaemonPairingQrPreview(qrMatrix = qrMatrix, hasValidPayload = pairingUri.isNotBlank())

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            copyTextToClipboard(pairingUri)
                            copiedLink = true
                        },
                        enabled = pairingUri.isNotBlank(),
                        modifier = Modifier.heightIn(min = Dimens.buttonMinHeight),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (copiedLink) "Copied Pairing Link" else "Copy Pairing Link", fontSize = 12.sp)
                    }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        modifier = Modifier.heightIn(min = Dimens.buttonMinHeight),
                    ) {
                        Text("Close")
                    }
                }
            }
        }
    }
}

@Composable
private fun LoopbackPairingWarningBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(OmnixColors.WarningContainer)
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Warning,
            contentDescription = null,
            tint = OmnixColors.Warning,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "This URL points to a loopback address and cannot be reached from an iPad on your LAN. Replace it with this host's LAN IP or Tailscale hostname, and run the daemon with --api-host 0.0.0.0.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DaemonPairingQrPreview(
    qrMatrix: Array<BooleanArray>?,
    hasValidPayload: Boolean,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        if (hasValidPayload && qrMatrix != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .border(1.dp, Color.LightGray, RoundedCornerShape(12.dp))
                    .padding(14.dp),
            ) {
                QrCodeCanvas(matrix = qrMatrix, modifier = Modifier.size(220.dp))
            }
        } else {
            Box(
                modifier = Modifier
                    .size(220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(OmnixColors.NeutralPillBg)
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (!hasValidPayload) {
                        "Enter a valid http:// or https:// daemon URL to generate a pairing QR code."
                    } else {
                        "Unable to generate QR code on this platform."
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
