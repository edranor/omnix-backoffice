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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import org.edranor.omnix.backoffice.ui.components.OmnixDialogDefaults
import org.edranor.omnix.backoffice.ui.components.OmnixDialogSurface
import org.edranor.omnix.backoffice.ui.components.omnixDialogSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginHook
import org.edranor.omnix.backoffice.plugins.BackofficePluginRuntime
import org.edranor.omnix.backoffice.plugins.PluginCapability
import org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun BackofficePluginsSection(
    state: PoliciesAndPluginsState,
    viewModel: SettingsViewModel,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    if (showAddDialog) {
        AddCustomPluginDialog(
            isSaving = state.isSavingBackofficePlugin,
            onDismiss = { showAddDialog = false },
            onAdd = { descriptor ->
                viewModel.registerCustomBackofficePlugin(descriptor)
                showAddDialog = false
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "BackOffice Plugins", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Text(
                text = "Built-in and local script exporters.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { showAddDialog = true }, enabled = !state.isSavingBackofficePlugin) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Add Plugin")
            }
            OutlinedButton(onClick = { viewModel.loadBackofficePlugins() }, enabled = !state.isLoadingBackofficePlugins) {
                if (state.isLoadingBackofficePlugins) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("Refresh")
            }
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    DefaultReportExportDirCard(
        savedDir = state.defaultReportExportDir,
        onSave = { viewModel.saveDefaultReportExportDir(it) },
    )

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    if (state.backofficePlugins.isEmpty()) {
        Text(
            text = "No BackOffice plugins registered.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.backofficePlugins.forEach { plugin ->
                BackofficePluginCard(
                    plugin = plugin,
                    isSaving = state.isSavingBackofficePlugin,
                    onToggleEnabled = { enabled -> viewModel.setBackofficePluginEnabled(plugin.id, enabled) },
                    onSaveConfig = { cfg -> viewModel.updateBackofficePluginConfiguration(plugin.id, cfg) },
                    onRemoveCustom = if (!plugin.isBundled && plugin.runtime == BackofficePluginRuntime.LOCAL_PLUGIN) {
                        { viewModel.removeCustomBackofficePlugin(plugin.id) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun DefaultReportExportDirCard(
    savedDir: String,
    onSave: (String) -> Unit,
) {
    var dirText by remember(savedDir) { mutableStateOf(savedDir) }
    val hasChanges = dirText.trim() != savedDir.trim()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = dirText,
                onValueChange = { dirText = it },
                label = { Text("Default Report Export Folder") },
                placeholder = { Text("~/Documents/Omnix/Reports") },
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(
                onClick = { onSave(dirText) },
                enabled = hasChanges,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Save")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackofficePluginCard(
    plugin: BackofficePluginDescriptor,
    isSaving: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onSaveConfig: (JsonObject) -> Unit,
    onRemoveCustom: (() -> Unit)? = null,
) {
    var showDialog by remember(plugin.id) { mutableStateOf(false) }
    if (showDialog) {
        BackofficePluginDialog(
            plugin = plugin,
            isSaving = isSaving,
            onDismiss = { showDialog = false },
            onSave = { cfg ->
                onSaveConfig(cfg)
                showDialog = false
            },
            onRemove = onRemoveCustom?.let { remove ->
                {
                    remove()
                    showDialog = false
                }
            },
        )
    }
    val cardAlpha = if (plugin.isEnabled) 0.35f else 0.18f
    val titleColor = if (plugin.isEnabled) OmnixNavy else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = cardAlpha)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = plugin.name,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PluginBadge(
                        label = if (plugin.runtime == BackofficePluginRuntime.BUILT_IN) "Built-in" else "Local",
                        bg = OmnixNavy.copy(alpha = 0.10f),
                        fg = OmnixNavy,
                    )
                    PluginBadge(
                        label = hookLabel(plugin.hook),
                        bg = MaterialTheme.colorScheme.surface,
                        fg = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (PluginCapability.READ_CUSTOMER_PII in plugin.capabilities) {
                        PluginBadge(
                            label = "PII",
                            bg = OmnixColors.WarningContainer,
                            fg = OmnixColors.WarningDark,
                        )
                    }
                    if (PluginCapability.WRITE_ORDER_METADATA in plugin.capabilities) {
                        PluginBadge(
                            label = "Writes Orders",
                            bg = OmnixColors.WarningContainer,
                            fg = OmnixColors.WarningDark,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val hasOptions = plugin.configSchema.isNotEmpty()
                OutlinedButton(
                    onClick = { showDialog = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Icon(
                        if (hasOptions) Icons.Outlined.Tune else Icons.Outlined.Info,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(if (hasOptions) "Configure" else "Details", fontSize = 12.sp)
                }
                Switch(
                    checked = plugin.isEnabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !isSaving,
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackofficePluginDialog(
    plugin: BackofficePluginDescriptor,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (JsonObject) -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val schema = plugin.configSchema
    val hasOptions = schema.isNotEmpty()
    val textValues = remember(schema, plugin.config) {
        mutableStateMapOf<String, String>().apply {
            schema.filter { it.type != "boolean" }.forEach { field ->
                put(field.key, initialTextValue(plugin.config[field.key] ?: field.defaultValue, field.type))
            }
        }
    }
    val boolValues = remember(schema, plugin.config) {
        mutableStateMapOf<String, Boolean>().apply {
            schema.filter { it.type == "boolean" }.forEach { field ->
                val raw = plugin.config[field.key] ?: field.defaultValue
                put(field.key, (raw as? JsonPrimitive)?.booleanOrNull ?: false)
            }
        }
    }
    val hasValidationErrors = hasOptions && validateSchemaConfigFields(schema, textValues).isNotEmpty()

    val runtimeSummary = if (plugin.runtime == BackofficePluginRuntime.BUILT_IN) {
        "Built-in"
    } else {
        val script = plugin.files.firstOrNull()?.let { " · $it" }.orEmpty()
        "Local (${plugin.executable ?: "custom"})$script"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = OmnixDialogDefaults.dialogProperties,
    ) {
        OmnixDialogSurface(
            modifier = Modifier.omnixDialogSize(maxWidth = 500.dp, maxHeight = 640.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(text = plugin.name, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = OmnixNavy)
                    Text(
                        text = "${plugin.id}  ·  v${plugin.version}  ·  $runtimeSummary",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                HorizontalDivider()

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (plugin.description.isNotBlank()) {
                        Text(
                            text = plugin.description,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (plugin.capabilities.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Access:",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                plugin.capabilities.forEach { cap ->
                                    val isSensitive = cap == PluginCapability.READ_CUSTOMER_PII ||
                                        cap == PluginCapability.WRITE_ORDER_METADATA
                                    PluginBadge(
                                        label = capabilityDetailLabel(cap),
                                        bg = if (isSensitive) OmnixColors.WarningContainer else OmnixColors.SuccessContainer,
                                        fg = if (isSensitive) OmnixColors.WarningDark else OmnixColors.SuccessDark,
                                    )
                                }
                            }
                        }
                    }

                    if (hasOptions) {
                        HorizontalDivider()
                        PluginSchemaFieldsColumn(
                            schema = schema,
                            textValues = textValues,
                            boolValues = boolValues,
                            showFieldDescriptions = true,
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRemove != null) {
                        TextButton(onClick = onRemove, enabled = !isSaving) {
                            Icon(Icons.Outlined.Delete, contentDescription = null, tint = OmnixColors.Error, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Remove", color = OmnixColors.Error)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (hasOptions) {
                            TextButton(onClick = onDismiss, enabled = !isSaving) {
                                Text("Cancel")
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onSave(buildSchemaConfigJson(schema, textValues, boolValues)) },
                                enabled = !isSaving && !hasValidationErrors,
                                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                            ) {
                                if (isSaving) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                } else {
                                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save")
                            }
                        } else {
                            TextButton(onClick = onDismiss) {
                                Text("Close")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable schema-driven field list backed by [PluginConfigFieldSchema].
 */
@Composable
internal fun PluginSchemaFieldsColumn(
    schema: List<PluginConfigFieldSchema>,
    textValues: MutableMap<String, String>,
    boolValues: MutableMap<String, Boolean>,
    showFieldDescriptions: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        schema.forEach { field ->
            if (field.type == "boolean") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(field.label, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        if (showFieldDescriptions) {
                            field.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Switch(
                        checked = boolValues[field.key] ?: false,
                        onCheckedChange = { boolValues[field.key] = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                    )
                }
            } else {
                val fieldError = validateSchemaField(field, textValues[field.key].orEmpty())
                val helper = fieldError ?: if (showFieldDescriptions) field.description?.takeIf { it.isNotBlank() } else null
                OutlinedTextField(
                    value = textValues[field.key].orEmpty(),
                    onValueChange = { textValues[field.key] = it },
                    label = { Text(field.label) },
                    isError = fieldError != null,
                    supportingText = helper?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
        }
    }
}

@Composable
private fun PluginBadge(label: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text = label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

private fun initialTextValue(element: JsonElement?, type: String): String = when {
    element == null -> ""
    type == "string_array" && element is JsonArray ->
        element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ")
    element is JsonPrimitive -> element.contentOrNull.orEmpty()
    else -> element.toString()
}

internal fun validateSchemaField(field: PluginConfigFieldSchema, rawValue: String): String? {
    val trimmed = rawValue.trim()
    if (field.required && trimmed.isEmpty()) {
        return "${field.label} is required."
    }
    if (field.type == "number" && trimmed.isNotEmpty() && trimmed.toDoubleOrNull() == null) {
        return "${field.label} must be a valid number."
    }
    return null
}

internal fun validateSchemaConfigFields(
    schema: List<PluginConfigFieldSchema>,
    textValues: Map<String, String>,
): Map<String, String> = buildMap {
    schema.filter { it.type != "boolean" }.forEach { field ->
        validateSchemaField(field, textValues[field.key].orEmpty())?.let { put(field.key, it) }
    }
}

private fun buildSchemaConfigJson(
    schema: List<PluginConfigFieldSchema>,
    textValues: Map<String, String>,
    boolValues: Map<String, Boolean>,
): JsonObject = buildJsonObject {
    schema.forEach { field ->
        when (field.type) {
            "boolean" -> put(field.key, JsonPrimitive(boolValues[field.key] ?: false))
            "number" -> {
                val parsed = textValues[field.key]?.trim()?.toDoubleOrNull()
                    ?: (field.defaultValue as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                    ?: 0.0
                put(field.key, JsonPrimitive(parsed))
            }
            "string_array" -> {
                val items = textValues[field.key].orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                put(field.key, JsonArray(items.map { JsonPrimitive(it) }))
            }
            else -> put(field.key, JsonPrimitive(textValues[field.key].orEmpty()))
        }
    }
}

private fun hookLabel(hook: BackofficePluginHook): String = when (hook) {
    BackofficePluginHook.REPORT_EXPORTER -> "Report"
    BackofficePluginHook.FULFILLMENT_EXPORTER -> "Fulfillment"
    BackofficePluginHook.DATA_EXPORTER -> "Export"
    BackofficePluginHook.MANUAL -> "Manual"
    BackofficePluginHook.ON_ORDER_CREATED -> "Order Created"
    BackofficePluginHook.ON_ORDER_PAID -> "Order Paid"
    BackofficePluginHook.ON_ORDER_DISPATCHED -> "Dispatched"
    BackofficePluginHook.ON_REPORT_COMPLETED -> "Report Done"
    BackofficePluginHook.ON_BACKUP_COMPLETED -> "Backup Done"
    BackofficePluginHook.ON_SYNC_COMPLETED -> "Sync Done"
}

private fun capabilityDetailLabel(capability: PluginCapability): String = when (capability) {
    PluginCapability.READ_SALES_LEDGER -> "Sales Ledger"
    PluginCapability.READ_COST_BASIS -> "Cost Basis"
    PluginCapability.READ_CUSTOMER_PII -> "Customer PII"
    PluginCapability.READ_LISTINGS -> "Catalog Listings"
    PluginCapability.WRITE_ORDER_METADATA -> "Write Order Metadata"
}
