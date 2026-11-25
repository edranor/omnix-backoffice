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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Error
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import org.edranor.omnix.backoffice.platform.copyTextToClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix

@Composable
internal fun ApiKeyRow(
    value: String,
    onValueChange: (String) -> Unit,
    readOnly: Boolean,
    label: String,
    placeholder: String?,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    showDescription: String,
    hideDescription: String,
    copyDescription: String,
    onCopy: () -> Unit,
    rotateButtonLabel: String,
    isRotating: Boolean,
    rotateEnabled: Boolean,
    onRotateClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(0.92f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            readOnly = readOnly,
            label = { Text(label) },
            placeholder = placeholder?.let { p -> { Text(p, fontSize = 12.sp) } },
            visualTransformation = if (isRevealed) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onToggleReveal) {
                        Icon(
                            imageVector = if (isRevealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (isRevealed) hideDescription else showDescription,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(onClick = onCopy, enabled = value.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = copyDescription,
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
            onClick = onRotateClick,
            enabled = rotateEnabled,
            modifier = Modifier.height(54.dp),
        ) {
            if (isRotating) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Regenerating...")
            } else {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(rotateButtonLabel)
            }
        }
    }
}

@Composable
internal fun KeyManagementFeedbackBanner(
    message: String,
    isError: Boolean,
    hasPulseKey: Boolean,
    onShowPairingQr: () -> Unit,
    onDismiss: () -> Unit,
) {
    Spacer(modifier = Modifier.height(Dimens.spacingSmall))
    val msgBg = if (isError) OmnixColors.ErrorContainer else OmnixColors.SuccessContainer
    val msgAccent = if (isError) OmnixColors.Error else OmnixColors.SuccessDark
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
            imageVector = if (isError) Icons.Outlined.Error else Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = msgAccent,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = message,
            color = msgAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (!isError && hasPulseKey && message.contains("Pulse", ignoreCase = true)) {
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onShowPairingQr,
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
        IconButton(onClick = onDismiss, modifier = Modifier.size(22.dp)) {
            Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = msgAccent, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
internal fun ConfirmKeyRotationDialog(
    title: String,
    body: String,
    confirmLabel: String,
    isRotating: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isRotating) onDismiss() },
        title = { Text(title, fontWeight = FontWeight.Bold, color = OmnixNavy) },
        text = { Text(text = body, fontSize = 13.sp) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
internal fun PulsePairingModalDialog(
    urlText: String,
    pulseApiKey: String,
    storeTitle: String,
    onDismiss: () -> Unit,
) {
    val hasPulseKey = pulseApiKey.isNotBlank()
    val pairingPayload = remember(urlText, pulseApiKey, storeTitle) {
        if (hasPulseKey) {
            buildPulsePairingUri(
                name = storeTitle.ifBlank { "Omnix Storefront" },
                url = urlText.trim(),
                token = pulseApiKey.trim(),
            )
        } else {
            ""
        }
    }
    val qrMatrix = remember(pairingPayload) {
        if (pairingPayload.isNotBlank()) generateQrCodeMatrix(pairingPayload, 0) else null
    }
    var copiedPairingLink by remember(pairingPayload) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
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
                            .background(OmnixColors.NeutralPillBg, RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Connect to Storefront first to provision a dedicated read-only Pulse API key.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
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
                        QrCodeCanvas(matrix = qrMatrix, modifier = Modifier.size(220.dp))
                    }
                } else {
                    Box(
                        modifier = Modifier.size(220.dp).background(OmnixColors.NeutralPillBg, RoundedCornerShape(12.dp)),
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
                        copyTextToClipboard(pairingPayload)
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
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Text("Close")
            }
        },
    )
}

@Composable
internal fun StorefrontResetDangerSection(
    isResetting: Boolean,
    onOpenResetDialog: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(OmnixColors.ErrorContainer.copy(alpha = 0.55f))
            .border(BorderStroke(1.dp, OmnixColors.ErrorDark.copy(alpha = 0.25f)), RoundedCornerShape(8.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Error,
                    contentDescription = null,
                    tint = OmnixColors.ErrorDark,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Danger Zone — Storefront & BackOffice Reset",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = OmnixColors.ErrorDark,
                    )
                    if (!expanded) {
                        Text(
                            text = "Collapsed by default. Click to reveal destructive reset controls.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Collapse Danger Zone" else "Expand Danger Zone",
                tint = OmnixColors.ErrorDark,
                modifier = Modifier.size(20.dp),
            )
        }

        if (expanded) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Delist All & Reset Storefront Tracking",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = OmnixColors.ErrorDark,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Purges all listings on Storefront, clears BackOffice listing/hold records, and unlocks the connected Omnix database so it can be replaced or deleted cleanly.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.width(16.dp))

                OutlinedButton(onClick = onOpenResetDialog, enabled = !isResetting) {
                    Text("Reset Storefront...", color = OmnixColors.ErrorDark)
                }
            }
        }
    }
}

@Composable
internal fun StorefrontResetConfirmDialog(
    isResetting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (flushOrders: Boolean, flushCustomers: Boolean, createSafetyBackup: Boolean) -> Unit,
) {
    var confirmResetText by remember { mutableStateOf("") }
    var flushOrdersOnReset by remember { mutableStateOf(false) }
    var flushCustomersOnReset by remember { mutableStateOf(false) }
    var createSafetyBackupOnReset by remember { mutableStateOf(true) }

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

    AlertDialog(
        onDismissRequest = { if (!isResetting) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Outlined.Error,
                contentDescription = null,
                tint = OmnixColors.ErrorDark,
                modifier = Modifier.size(32.dp),
            )
        },
        title = {
            Text(
                text = "Reset Storefront & Purge Data",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = OmnixColors.ErrorDark,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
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

                ResetOptionCheckboxRow(
                    checked = createSafetyBackupOnReset,
                    label = "Create pre-reset safety backup before purging (recommended)",
                    onToggle = { createSafetyBackupOnReset = it },
                )
                ResetOptionCheckboxRow(
                    checked = flushOrdersOnReset,
                    label = "Also flush Storefront orders & sales history",
                    onToggle = { flushOrdersOnReset = it },
                )
                ResetOptionCheckboxRow(
                    checked = flushCustomersOnReset,
                    label = "Also flush registered Storefront customers",
                    onToggle = { flushCustomersOnReset = it },
                )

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
                onClick = { onConfirm(flushOrdersOnReset, flushCustomersOnReset, createSafetyBackupOnReset) },
                enabled = isConfirmationValid && !isResetting,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixColors.Error),
            ) {
                Text("Confirm Reset & Unlock")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, enabled = !isResetting) {
                Text("Cancel")
            }
        },
    )
}

@Composable
internal fun ResetOptionCheckboxRow(
    checked: Boolean,
    label: String,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable { onToggle(!checked) }
            .padding(vertical = 4.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onToggle)
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (checked) OmnixColors.ErrorDark else MaterialTheme.colorScheme.onSurface,
        )
    }
}
