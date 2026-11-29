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
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.util.QrCodeCanvas
import org.edranor.omnix.backoffice.util.generateQrCodeMatrix


@Composable
internal fun OcfImportExportSection(
    viewModel: SettingsViewModel,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities = viewModel.capabilities,
    onResetComplete: (() -> Unit)?,
) {
    val state by viewModel.driftAndArchiveState.collectAsState()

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
            label = { Text(if (capabilities.isRemoteEngine) "Export Destination (.zip or Folder)" else "Export Destination Folder") },
            placeholder = { Text(if (capabilities.isRemoteEngine) "/path/to/omnix_shop_export.zip" else "/path/to/shop-export", fontSize = 12.sp) },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )

        if (filePicker != null && (capabilities.supportsDaemonHostPathPicking || capabilities.supportsDirectFileSave)) {
            OutlinedButton(
                onClick = {
                    val chosen = if (capabilities.isRemoteEngine) {
                        filePicker.pickSaveFile(
                            title = "Save Open Shop Export (.zip)",
                            suggestedFileName = "omnix_shop_export.zip",
                            allowedExtensions = listOf("zip"),
                            initialPath = null,
                        )
                    } else {
                        filePicker.pickDirectory(
                            title = "Choose Open Shop Export Folder",
                            initialPath = state.shopExportPath.ifBlank { null },
                        )
                    }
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
            modifier = Modifier.clickable(enabled = !state.isExportingShopData && !capabilities.isRemoteEngine) {
                viewModel.setShopExportCreateZip(!state.shopExportCreateZip)
            },
        ) {
            Checkbox(
                checked = if (capabilities.isRemoteEngine) true else state.shopExportCreateZip,
                onCheckedChange = { viewModel.setShopExportCreateZip(it) },
                enabled = !state.isExportingShopData && !capabilities.isRemoteEngine,
            )
            Text(
                text = if (capabilities.isRemoteEngine) "Create .zip archive (remote transfer)" else "Create .zip archive",
                fontSize = 12.sp,
            )
        }
    }
}
