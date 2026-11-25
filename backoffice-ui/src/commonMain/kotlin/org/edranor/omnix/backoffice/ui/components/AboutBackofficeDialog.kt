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

package org.edranor.omnix.backoffice.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import omnix_backoffice.backoffice_ui.generated.resources.Res
import omnix_backoffice.backoffice_ui.generated.resources.omnix_logo
import org.edranor.omnix.backoffice.BackofficeAppInfo
import org.jetbrains.compose.resources.painterResource

/**
 * Dialog presenting application version and third-party software credits,
 * styled to match the Omnix Desktop About dialog.
 *
 * @param onDismiss Callback invoked when the user dismisses the dialog.
 */
@Composable
fun AboutBackofficeDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painter = painterResource(Res.drawable.omnix_logo),
                contentDescription = "Omnix Logo",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp),
            )
        },
        title = { Text("About ${BackofficeAppInfo.APP_NAME}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = BackofficeAppInfo.APP_NAME,
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Version ${BackofficeAppInfo.APP_VERSION}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Database Schema v${BackofficeAppInfo.SCHEMA_VERSION}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = buildString {
                        append("\nOpen Source & Third-Party Software:\n")
                        append(BackofficeAppInfo.THIRD_PARTY_CREDITS.joinToString("\n") { "• $it" })
                    },
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "\nFor more information, please see README.md and docs/USER_GUIDE.md.",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("OK")
            }
        },
    )
}
