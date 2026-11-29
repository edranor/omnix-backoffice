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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginHook
import org.edranor.omnix.backoffice.plugins.BackofficePluginRuntime
import org.edranor.omnix.backoffice.plugins.PluginCapability
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize

private val ACTIVE_CUSTOM_PLUGIN_HOOKS: List<BackofficePluginHook> = listOf(
    BackofficePluginHook.REPORT_EXPORTER,
    BackofficePluginHook.ON_ORDER_CREATED,
    BackofficePluginHook.ON_ORDER_PAID,
    BackofficePluginHook.ON_ORDER_DISPATCHED,
    BackofficePluginHook.ON_REPORT_COMPLETED,
    BackofficePluginHook.ON_BACKUP_COMPLETED,
    BackofficePluginHook.ON_SYNC_COMPLETED,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddCustomPluginDialog(
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onAdd: (BackofficePluginDescriptor) -> Unit,
) {
    var pluginId by remember { mutableStateOf("custom:") }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var executable by remember { mutableStateOf("python3") }
    var arguments by remember { mutableStateOf("{plugin_dir}/my_plugin.py") }
    var selectedHook by remember { mutableStateOf(BackofficePluginHook.REPORT_EXPORTER) }
    var hookMenuExpanded by remember { mutableStateOf(false) }
    val selectedCapabilities = remember {
        mutableStateListOf(PluginCapability.READ_SALES_LEDGER)
    }

    val trimmedId = pluginId.trim().lowercase()
    val idFormatValid = CUSTOM_PLUGIN_ID_REGEX.matches(trimmedId) && !trimmedId.endsWith(":")
    val idError = if (trimmedId.isNotEmpty() && trimmedId != "custom:" && !idFormatValid) {
        "Use lowercase letters, digits, ':', '.', '_', or '-'."
    } else {
        null
    }
    val isValid = idFormatValid && name.isNotBlank() && executable.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(
            modifier = Modifier.omnixDialogSize(maxWidth = 520.dp, maxHeight = 680.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                    Text(text = "Add Custom Local Plugin", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = OmnixNavy)
                    Text(
                        text = "Registers an external script invoked via JSON stdin/stdout.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = pluginId,
                            onValueChange = { pluginId = it.lowercase() },
                            label = { Text("Plugin ID") },
                            placeholder = { Text("custom:xero-csv") },
                            isError = idError != null,
                            supportingText = idError?.let { err -> { Text(err) } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text("Display Name") },
                            placeholder = { Text("Xero Sales CSV") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description (optional)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = executable,
                            onValueChange = { executable = it },
                            label = { Text("Executable") },
                            placeholder = { Text("python3") },
                            modifier = Modifier.width(150.dp),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = arguments,
                            onValueChange = { arguments = it },
                            label = { Text("Arguments") },
                            placeholder = { Text("{plugin_dir}/script.py") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Trigger Hook", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                        Box {
                            OutlinedButton(onClick = { hookMenuExpanded = true }) {
                                Text(selectedHook.name.replace('_', ' '), fontSize = 12.sp)
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            DropdownMenu(
                                expanded = hookMenuExpanded,
                                onDismissRequest = { hookMenuExpanded = false },
                            ) {
                                val availableHooks = if (selectedHook in ACTIVE_CUSTOM_PLUGIN_HOOKS) {
                                    ACTIVE_CUSTOM_PLUGIN_HOOKS
                                } else {
                                    ACTIVE_CUSTOM_PLUGIN_HOOKS + selectedHook
                                }
                                availableHooks.forEach { hook ->
                                    DropdownMenuItem(
                                        text = { Text(hook.name.replace('_', ' '), fontSize = 12.sp) },
                                        onClick = {
                                            selectedHook = hook
                                            hookMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Data Capabilities", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = OmnixNavy)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PluginCapability.entries.forEach { cap ->
                                val checked = cap in selectedCapabilities
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            if (isChecked && cap !in selectedCapabilities) {
                                                selectedCapabilities.add(cap)
                                            } else if (!isChecked) {
                                                selectedCapabilities.remove(cap)
                                            }
                                        },
                                    )
                                    Text(cap.name.removePrefix("READ_").replace('_', ' '), fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !isSaving) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onAdd(
                                BackofficePluginDescriptor(
                                    id = pluginId.trim().lowercase(),
                                    name = name.trim(),
                                    description = description.trim(),
                                    runtime = BackofficePluginRuntime.LOCAL_PLUGIN,
                                    hook = selectedHook,
                                    capabilities = selectedCapabilities.toSet(),
                                    isEnabled = false,
                                    isBundled = false,
                                    executable = executable.trim(),
                                    arguments = arguments.trim(),
                                ),
                            )
                        },
                        enabled = !isSaving && isValid,
                        colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add Plugin")
                    }
                }
            }
        }
    }
}

private val CUSTOM_PLUGIN_ID_REGEX = Regex("""^[a-z0-9][a-z0-9:._-]{1,63}$""")
