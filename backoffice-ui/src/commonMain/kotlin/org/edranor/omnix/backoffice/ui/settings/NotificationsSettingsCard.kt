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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun NotificationsAndAlertsSection(
    state: ConnectivitySettingsState,
    onSave: (desktopEnabled: Boolean, emailEnabled: Boolean, emailRecipient: String, emailScope: String) -> Unit,
) {
    var desktopEnabled by remember(state.desktopNotificationsEnabled) {
        mutableStateOf(state.desktopNotificationsEnabled)
    }
    var emailEnabled by remember(state.emailAlertsEnabled) {
        mutableStateOf(state.emailAlertsEnabled)
    }
    var emailRecipient by remember(state.emailAlertsRecipient) {
        mutableStateOf(state.emailAlertsRecipient)
    }
    var emailScope by remember(state.emailAlertsScope) {
        mutableStateOf(state.emailAlertsScope)
    }

    val hasChanges = desktopEnabled != state.desktopNotificationsEnabled ||
        emailEnabled != state.emailAlertsEnabled ||
        emailRecipient.trim() != state.emailAlertsRecipient.trim() ||
        emailScope != state.emailAlertsScope

    Text(text = "Notifications & Email Alerts", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Control desktop popups and optional SMTP email alerts for orders, enquiries, and backup/sync warnings (applies to both GUI and headless daemon modes).",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "Desktop Notifications", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Show system tray popups or Linux desktop toasts when new orders, enquiries, or warnings arrive.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = desktopEnabled,
            onCheckedChange = {
                desktopEnabled = it
                onSave(it, state.emailAlertsEnabled, state.emailAlertsRecipient, state.emailAlertsScope)
            },
            colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
        )
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Email Alerts (SMTP)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Send alert emails directly using the SMTP server configured in Storefront → Email. Ideal for headless servers or when desktop notifications are disabled.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = emailEnabled,
                onCheckedChange = { emailEnabled = it },
                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
            )
        }

        if (emailEnabled) {
            OutlinedTextField(
                value = emailRecipient,
                onValueChange = { emailRecipient = it },
                label = { Text("Alert Recipient Email (optional)", fontSize = 12.sp) },
                placeholder = { Text("Defaults to Storefront SMTP sender address", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "Send emails for:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                AlertScopePill(
                    label = "All Alerts (Orders, Enquiries & Warnings)",
                    selected = emailScope == "ALL",
                    onClick = { emailScope = "ALL" },
                )
                AlertScopePill(
                    label = "Warnings & Errors Only",
                    selected = emailScope == "WARNINGS_ONLY",
                    onClick = { emailScope = "WARNINGS_ONLY" },
                )
            }

            Text(
                text = "Repeated warnings (such as an unplugged backup drive) are automatically rate-limited to once per 24 hours. Use Storefront → Email to configure and test your SMTP server.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (hasChanges) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = { onSave(desktopEnabled, emailEnabled, emailRecipient, emailScope) },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Notification Settings", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun AlertScopePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) OmnixNavy else MaterialTheme.colorScheme.surface)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }
}
