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

package org.edranor.omnix.backoffice.ui.reports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.platform.copyTextToClipboard
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixBlue
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField
import org.edranor.omnix.backoffice.ui.components.KpiCard

@Composable
fun ReportsScreen(
    viewModel: ReportsViewModel? = null,
    filePicker: PlatformFilePicker? = null,
    capabilities: ClientCapabilities = ClientCapabilities(supportsDirectFileSave = filePicker != null),
) {
    val state by viewModel?.uiState?.collectAsState() ?: remember { mutableStateOf(ReportsUiState()) }
    val sym = state.currencySymbol
    var breakdownExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(Dimens.paddingLarge),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ReportsHeaderBar(
            description = state.selectedTemplate.description,
            isLoading = state.isLoading,
            hasRows = state.filteredLineItems.isNotEmpty(),
            reportPlugins = state.reportPlugins,
            onRefresh = { viewModel?.refreshReports() },
            onPrint = { viewModel?.printReportSummary() },
            onExportCsv = { triggerCsvExport(viewModel, filePicker, capabilities) },
            onExportViaPlugin = { plugin -> triggerPluginExport(viewModel, plugin, filePicker, capabilities) },
        )
        if (!state.feedbackMessage.isNullOrBlank()) {
            ReportsFeedbackBanner(
                message = state.feedbackMessage ?: "",
                isError = state.isError,
                exportPath = state.lastExportPath,
                onDismiss = { viewModel?.clearFeedback() },
            )
        }
        ReportsFilterBar(state = state, viewModel = viewModel)
        ReportsKpiRow(state = state, sym = sym)
        if (state.channelBreakdown.isNotEmpty() || state.categoryBreakdown.isNotEmpty()) {
            CollapsibleBreakdownSection(
                state = state,
                sym = sym,
                expanded = breakdownExpanded,
                onToggleExpanded = { breakdownExpanded = !breakdownExpanded },
            )
        }
        ReportsLedgerTable(
            state = state,
            sym = sym,
            viewModel = viewModel,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

private fun triggerCsvExport(
    viewModel: ReportsViewModel?,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities,
) {
    if (viewModel == null) return
    if (capabilities.supportsDirectFileSave && filePicker != null) {
        val chosenPath = filePicker.pickSaveFile(
            title = "Export Sales Report CSV",
            suggestedFileName = viewModel.suggestedCsvFileName(),
            allowedExtensions = listOf("csv"),
        )
        if (!chosenPath.isNullOrBlank()) {
            viewModel.exportCsvToFile(chosenPath)
        }
    } else {
        viewModel.exportCsvToFile()
    }
}

private fun triggerPluginExport(
    viewModel: ReportsViewModel?,
    plugin: org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor,
    filePicker: PlatformFilePicker?,
    capabilities: ClientCapabilities,
) {
    if (viewModel == null) return
    val ext = plugin.outputExtension?.trimStart('.')?.takeIf { it.isNotBlank() }
    if (capabilities.supportsDirectFileSave && filePicker != null && ext != null) {
        val chosenPath = filePicker.pickSaveFile(
            title = "Export via ${plugin.name}",
            suggestedFileName = "omnix_report_${plugin.id.replace(':', '_')}.$ext",
            allowedExtensions = listOf(ext),
        )
        if (!chosenPath.isNullOrBlank()) {
            viewModel.exportViaPlugin(plugin, chosenPath)
        }
    } else {
        viewModel.exportViaPlugin(plugin)
    }
}

@Composable
private fun ReportsCustomDateRangeBar(
    startDate: String,
    endDate: String,
    onRangeChange: (String, String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Custom Range (ISO):",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = OmnixNavy,
        )
        OutlinedTextField(
            value = startDate,
            onValueChange = { onRangeChange(it, endDate) },
            label = { Text("From (YYYY-MM-DD)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.width(175.dp),
        )
        OutlinedTextField(
            value = endDate,
            onValueChange = { onRangeChange(startDate, it) },
            label = { Text("To (YYYY-MM-DD)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.width(175.dp),
        )
    }
}

@Composable
private fun ReportsHeaderBar(
    description: String,
    isLoading: Boolean,
    hasRows: Boolean,
    reportPlugins: List<org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor>,
    onRefresh: () -> Unit,
    onPrint: () -> Unit,
    onExportCsv: () -> Unit,
    onExportViaPlugin: (org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor) -> Unit,
) {
    var pluginsMenuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Sales Reports & Profit Ledger",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = description,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onRefresh, enabled = !isLoading) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = OmnixNavy,
                    )
                } else {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isLoading) "Refreshing..." else "Refresh", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onPrint, enabled = hasRows && !isLoading) {
                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Print / View HTML", fontSize = 12.sp)
            }
            if (reportPlugins.isNotEmpty()) {
                Box {
                    OutlinedButton(
                        onClick = { pluginsMenuExpanded = true },
                        enabled = hasRows && !isLoading,
                    ) {
                        Icon(Icons.Outlined.Extension, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Plugins", fontSize = 12.sp)
                        Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = pluginsMenuExpanded,
                        onDismissRequest = { pluginsMenuExpanded = false },
                    ) {
                        reportPlugins.forEach { plugin ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(plugin.name, fontSize = 12.sp) },
                                onClick = {
                                    pluginsMenuExpanded = false
                                    onExportViaPlugin(plugin)
                                },
                            )
                        }
                    }
                }
            }
            Button(
                onClick = onExportCsv,
                enabled = hasRows && !isLoading,
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
            ) {
                Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Export CSV", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ReportsFeedbackBanner(
    message: String,
    isError: Boolean,
    exportPath: String?,
    onDismiss: () -> Unit,
) {
    var copiedPath by remember(exportPath, message) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) OmnixColors.ErrorContainerSoft else OmnixColors.SuccessContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                fontSize = 12.sp,
                color = if (isError) OmnixColors.ErrorDark else OmnixColors.SuccessDark,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (!isError && !exportPath.isNullOrBlank()) {
                Text(
                    text = if (copiedPath) "Copied" else "Copy Path",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixBlue,
                    modifier = Modifier
                        .clickable {
                            copyTextToClipboard(exportPath)
                            copiedPath = true
                        }
                        .padding(start = 12.dp),
                )
            }
            Text(
                text = "Dismiss",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
                modifier = Modifier.clickable(onClick = onDismiss).padding(start = 12.dp),
            )
        }
    }
}

@Composable
private fun ReportsFilterBar(
    state: ReportsUiState,
    viewModel: ReportsViewModel?,
) {
    var columnsMenuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReportsTemplateDropdown(
                    selectedTemplate = state.selectedTemplate,
                    hasCustomizedColumns = state.hasCustomizedColumns,
                    onSelectTemplate = { viewModel?.selectTemplate(it) },
                )

                ReportsPeriodDropdown(
                    selectedPreset = state.datePreset,
                    onSelectPreset = { viewModel?.selectDatePreset(it) },
                )

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("ALL", "DIRECT", "OFFLINE").forEach { ch ->
                        val isSel = state.channelFilter.equals(ch, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (isSel) OmnixNavy else Color.Transparent)
                                .clickable { viewModel?.selectChannelFilter(ch) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = ch,
                                fontSize = 11.sp,
                                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (state.availableCurrencies.size > 1) {
                    val activeCurrency = state.selectedCurrency ?: state.summary.currency
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.availableCurrencies.forEach { curr ->
                            val isSel = activeCurrency.equals(curr, ignoreCase = true)
                            val currSym = org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor(curr)
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isSel) OmnixBlue else Color.Transparent)
                                    .clickable { viewModel?.selectCurrency(curr) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    text = "$currSym $curr",
                                    fontSize = 11.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                Box {
                    OutlinedButton(onClick = { columnsMenuExpanded = true }) {
                        Icon(Icons.Outlined.ViewColumn, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Columns (${state.visibleColumns.size})", fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = columnsMenuExpanded,
                        onDismissRequest = { columnsMenuExpanded = false },
                    ) {
                        ReportColumn.entries.forEach { col ->
                            val isChecked = col in state.visibleColumns
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (isChecked) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                                        contentDescription = null,
                                        tint = if (isChecked) OmnixNavy else Color.Gray,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                text = { Text(col.header, fontSize = 13.sp) },
                                onClick = { viewModel?.toggleColumn(col) },
                            )
                        }
                    }
                }
            }

            CompactSearchField(
                value = state.searchQuery,
                onValueChange = { viewModel?.updateSearchQuery(it) },
                placeholder = "Search order, SKU, title...",
                modifier = Modifier.width(220.dp),
            )
        }
        if (state.datePreset == ReportDatePreset.CUSTOM) {
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            ReportsCustomDateRangeBar(
                startDate = state.customStartDate,
                endDate = state.customEndDate,
                onRangeChange = { start, end -> viewModel?.updateCustomDateRange(start, end) },
            )
        }
        if (state.allLineItems.isNotEmpty() || state.hasActiveFilters) {
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ReportsFilterStatusStrip(
                shownCount = state.filteredLineItems.size,
                totalCount = state.allLineItems.size,
                hasActiveFilters = state.hasActiveFilters,
                onResetFilters = { viewModel?.resetFilters() },
            )
        }
    }
}

@Composable
private fun ReportsTemplateDropdown(
    selectedTemplate: ReportTemplateId,
    hasCustomizedColumns: Boolean,
    onSelectTemplate: (ReportTemplateId) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val modifiedSuffix = if (hasCustomizedColumns) " (Custom)" else ""

    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Icon(Icons.Outlined.Assessment, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Template: ${selectedTemplate.shortTitle}$modifiedSuffix",
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(390.dp),
        ) {
            ReportTemplateId.entries.forEachIndexed { idx, tpl ->
                val isSelected = tpl == selectedTemplate
                DropdownMenuItem(
                    modifier = Modifier.background(
                        if (isSelected) OmnixBlue.copy(alpha = 0.08f) else Color.Transparent,
                    ),
                    leadingIcon = {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = OmnixBlue,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Spacer(modifier = Modifier.size(18.dp))
                        }
                    },
                    text = {
                        Column(
                            modifier = Modifier.padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tpl.title,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    color = if (isSelected) OmnixNavy else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Text(
                                    text = tpl.badgeLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = OmnixNavy,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(OmnixColors.SurfaceMuted)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            Text(
                                text = tpl.description,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = {
                        onSelectTemplate(tpl)
                        expanded = false
                    },
                )
                if (idx < ReportTemplateId.entries.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                }
            }
        }
    }
}

@Composable
private fun ReportsPeriodDropdown(
    selectedPreset: ReportDatePreset,
    onSelectPreset: (ReportDatePreset) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Period: ${selectedPreset.label}", fontSize = 12.sp)
            Spacer(modifier = Modifier.width(2.dp))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(230.dp),
        ) {
            ReportDatePreset.entries.forEach { preset ->
                val isSelected = preset == selectedPreset
                DropdownMenuItem(
                    modifier = Modifier.background(
                        if (isSelected) OmnixBlue.copy(alpha = 0.08f) else Color.Transparent,
                    ),
                    leadingIcon = {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "Selected",
                                tint = OmnixBlue,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Spacer(modifier = Modifier.size(16.dp))
                        }
                    },
                    text = {
                        Text(
                            text = preset.label,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) OmnixNavy else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    onClick = {
                        onSelectPreset(preset)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun ReportsFilterStatusStrip(
    shownCount: Int,
    totalCount: Int,
    hasActiveFilters: Boolean,
    onResetFilters: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Showing $shownCount of $totalCount sold item(s)",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hasActiveFilters) {
            Text(
                text = "Reset filters",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = OmnixBlue,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onResetFilters)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun ReportsKpiRow(
    state: ReportsUiState,
    sym: String,
) {
    val sum = state.summary
    val hasExtraTaxCards = state.isTaxVisible || state.isMarginVatVisible
    if (!hasExtraTaxCards) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NetSalesKpiCard(sum, sym, Modifier.weight(1f))
            CogsKpiCard(sum, sym, Modifier.weight(1f))
            GrossProfitKpiCard(sum, sym, Modifier.weight(1f))
            PostageKpiCard(sum, sym, Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NetSalesKpiCard(sum, sym, Modifier.weight(1f))
                CogsKpiCard(sum, sym, Modifier.weight(1f))
                GrossProfitKpiCard(sum, sym, Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PostageKpiCard(sum, sym, Modifier.weight(1f))
                if (state.isTaxVisible) {
                    KpiCard(
                        title = "Tax / VAT Collected",
                        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalTax)}",
                        subtitle = "Opt-in Tax Column",
                        icon = Icons.Outlined.Assessment,
                        iconTint = OmnixColors.PurpleAccent,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (state.isMarginVatVisible) {
                    KpiCard(
                        title = "Margin Scheme VAT",
                        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalMarginSchemeVat)}",
                        subtitle = "1/6 of Positive Margin",
                        icon = Icons.Outlined.Assessment,
                        iconTint = OmnixColors.Warning,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun NetSalesKpiCard(sum: SalesReportSummary, sym: String, modifier: Modifier) {
    KpiCard(
        title = "Net Item Sales",
        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalNetSales)}",
        subtitle = "${sum.orderCount} Orders • ${sum.itemsSoldCount} Items",
        icon = Icons.AutoMirrored.Outlined.ReceiptLong,
        iconTint = OmnixBlue,
        modifier = modifier,
    )
}

@Composable
private fun CogsKpiCard(sum: SalesReportSummary, sym: String, modifier: Modifier) {
    KpiCard(
        title = "Cost of Goods (COGS)",
        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalCogs)}",
        subtitle = "Warehouse Acquisition Cost",
        warning = if (sum.missingCostCount > 0) "${sum.missingCostCount} item(s) missing cost basis" else null,
        icon = Icons.Outlined.AccountBalanceWallet,
        iconTint = if (sum.missingCostCount > 0) OmnixColors.Warning else OmnixColors.Slate,
        modifier = modifier,
    )
}

@Composable
private fun GrossProfitKpiCard(sum: SalesReportSummary, sym: String, modifier: Modifier) {
    KpiCard(
        title = "Gross Profit",
        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalGrossProfit)}",
        subtitle = "Margin: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(sum.grossMarginPercent, decimals = 1)}",
        icon = Icons.AutoMirrored.Outlined.TrendingUp,
        iconTint = if (sum.totalGrossProfit >= 0.0) OmnixColors.Success else OmnixColors.Error,
        modifier = modifier,
    )
}

@Composable
private fun PostageKpiCard(sum: SalesReportSummary, sym: String, modifier: Modifier) {
    KpiCard(
        title = "Postage Collected",
        value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalPostage)}",
        subtitle = "Avg Order: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.averageOrderValue)}",
        icon = Icons.Outlined.LocalShipping,
        iconTint = OmnixColors.TealDark,
        modifier = modifier,
    )
}

@Composable
private fun CollapsibleBreakdownSection(
    state: ReportsUiState,
    sym: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
) {
    var selectedTab by remember { mutableStateOf(ReportBreakdownTab.COUNTRY) }
    val topCountry = state.countryBreakdown.firstOrNull()
    val topValueBand = state.valueBandBreakdown.maxByOrNull { it.itemCount }
    val summaryPreview = buildString {
        if (topCountry != null) {
            append("Top country: ${topCountry.countryName} (${topCountry.itemCount} • ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(topCountry.itemSharePercent, decimals = 0)})")
        }
        if (topValueBand != null) {
            if (isNotEmpty()) append("  •  ")
            append("Most popular value: ${topValueBand.formatLabel(sym)} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(topValueBand.itemSharePercent, decimals = 0)})")
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(OmnixColors.SurfaceMuted.copy(alpha = 0.7f))
                .clickable(onClick = onToggleExpanded)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Sales Popularity & Breakdown",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
                if (!expanded && summaryPreview.isNotBlank()) {
                    Text(
                        text = summaryPreview,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (expanded) "Hide" else "Show",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OmnixNavy,
                )
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = OmnixNavy,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (expanded) {
            Spacer(modifier = Modifier.height(8.dp))
            ReportsAnalyticsPanel(
                state = state,
                sym = sym,
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it },
            )
        }
    }
}

@Composable
private fun ReportsAnalyticsPanel(
    state: ReportsUiState,
    sym: String,
    selectedTab: ReportBreakdownTab,
    onSelectTab: (ReportBreakdownTab) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ReportBreakdownTab.entries.forEach { tab ->
                    val isSel = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isSel) OmnixNavy else Color.Transparent)
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            when (selectedTab) {
                ReportBreakdownTab.COUNTRY -> {
                    val rows = state.countryBreakdown
                    rows.take(6).forEach { row ->
                        AnalyticsBarRow(
                            label = row.countryName,
                            countSummary = "${row.itemCount} item(s) (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(row.itemSharePercent, decimals = 0)})",
                            shareFraction = (row.itemSharePercent / 100.0).toFloat(),
                            metricsText = "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.netSales)} • Avg: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.averagePrice)} • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.grossProfit)}",
                            isProfitPositive = row.grossProfit >= 0.0,
                        )
                    }
                    if (rows.size > 6) {
                        Text("+${rows.size - 6} more country(ies)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ReportBreakdownTab.CATEGORY -> {
                    val rows = state.categoryBreakdown
                    rows.take(6).forEach { row ->
                        AnalyticsBarRow(
                            label = row.categoryName,
                            countSummary = "${row.itemCount} item(s) (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(row.itemSharePercent, decimals = 0)})",
                            shareFraction = (row.itemSharePercent / 100.0).toFloat(),
                            metricsText = "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.netSales)} • Avg: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.averagePrice)} • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.grossProfit)}",
                            isProfitPositive = row.grossProfit >= 0.0,
                        )
                    }
                    if (rows.size > 6) {
                        Text("+${rows.size - 6} more category(ies)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ReportBreakdownTab.VALUE_BAND -> {
                    state.valueBandBreakdown.forEach { row ->
                        AnalyticsBarRow(
                            label = row.formatLabel(sym),
                            countSummary = "${row.itemCount} item(s) (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(row.itemSharePercent, decimals = 0)})",
                            shareFraction = (row.itemSharePercent / 100.0).toFloat(),
                            metricsText = "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.netSales)} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(row.revenueSharePercent, decimals = 0)} rev) • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.grossProfit)}",
                            isProfitPositive = row.grossProfit >= 0.0,
                        )
                    }
                }
                ReportBreakdownTab.MONTHLY -> {
                    val rows = state.monthlyBreakdown
                    val maxMonthSales = rows.maxOfOrNull { it.netSales }?.coerceAtLeast(1.0) ?: 1.0
                    rows.take(6).forEach { row ->
                        AnalyticsBarRow(
                            label = row.monthKey,
                            countSummary = "${row.itemCount} item(s)",
                            shareFraction = (row.netSales / maxMonthSales).toFloat(),
                            metricsText = "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.netSales)} • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.grossProfit)}",
                            isProfitPositive = row.grossProfit >= 0.0,
                        )
                    }
                    if (rows.size > 6) {
                        Text("+${rows.size - 6} earlier month(s)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                ReportBreakdownTab.CHANNEL -> {
                    state.channelBreakdown.take(6).forEach { row ->
                        AnalyticsBarRow(
                            label = row.channel,
                            countSummary = "${row.orderCount} ord / ${row.itemCount} item(s)",
                            shareFraction = (row.sharePercent / 100.0).toFloat(),
                            metricsText = "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.netSales)} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(row.sharePercent, decimals = 0)}) • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(row.grossProfit)}",
                            isProfitPositive = row.grossProfit >= 0.0,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsBarRow(
    label: String,
    countSummary: String,
    shareFraction: Float,
    metricsText: String,
    isProfitPositive: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = OmnixNavy,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(135.dp),
        )
        Text(
            text = countSummary,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.width(125.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(OmnixColors.SurfaceMuted),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(shareFraction.coerceIn(0.03f, 1f))
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (isProfitPositive) OmnixBlue.copy(alpha = 0.65f) else OmnixColors.Error.copy(alpha = 0.65f)),
            )
        }
        Text(
            text = metricsText,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = OmnixNavy,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(290.dp),
        )
    }
}

@Composable
private fun ReportsLedgerTable(
    state: ReportsUiState,
    sym: String,
    viewModel: ReportsViewModel?,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        val horizScroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.weight(1f).fillMaxWidth().horizontalScroll(horizScroll)) {
                ReportsLedgerHeaderRow(
                    columns = state.visibleColumns,
                    sortColumn = state.sortColumn,
                    sortDirection = state.sortDirection,
                    onSortClick = { col -> viewModel?.toggleSort(col) },
                )
                HorizontalDivider()

                if (state.filteredLineItems.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = when {
                                    state.isLoading -> "Loading sales report data..."
                                    state.allLineItems.isEmpty() -> "No completed sales recorded yet."
                                    else -> "No completed sales match your current filter criteria."
                                },
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!state.isLoading && state.hasActiveFilters) {
                                OutlinedButton(onClick = { viewModel?.resetFilters() }) {
                                    Text("Reset Filters", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        itemsIndexed(
                            items = state.filteredLineItems,
                            key = { index, item -> "${index}_${item.orderId}_${item.inventoryItemId}_${item.sku}" },
                        ) { index, item ->
                            val rowBg = if (index % 2 == 1) OmnixColors.SurfaceMuted.copy(alpha = 0.35f) else Color.Transparent
                            Row(
                                modifier = Modifier
                                    .background(rowBg)
                                    .padding(horizontal = 14.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                state.visibleColumns.forEach { col ->
                                    val isMissingCost = col == ReportColumn.PURCHASE_COST && item.purchaseCost == null
                                    val cellText = viewModel?.formatCellValue(item, col, sym) ?: ""
                                    val textColor = when {
                                        isMissingCost -> OmnixColors.Warning
                                        col == ReportColumn.GROSS_PROFIT -> if (item.grossProfit >= 0.0) OmnixColors.SuccessDark else OmnixColors.Error
                                        col == ReportColumn.ORDER_NUMBER || col == ReportColumn.SKU -> OmnixNavy
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                    val weight = when {
                                        isMissingCost -> FontWeight.SemiBold
                                        col == ReportColumn.ORDER_NUMBER || col == ReportColumn.SKU || col == ReportColumn.SALE_PRICE || col == ReportColumn.GROSS_PROFIT -> FontWeight.SemiBold
                                        else -> FontWeight.Normal
                                    }
                                    Text(
                                        text = cellText,
                                        fontSize = 12.sp,
                                        fontWeight = weight,
                                        color = textColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = if (col.isNumeric) TextAlign.End else TextAlign.Start,
                                        modifier = Modifier.width(columnWidth(col)).padding(horizontal = 6.dp),
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        }
                    }

                    HorizontalDivider(color = OmnixNavy.copy(alpha = 0.25f))
                    ReportsLedgerTotalsRow(
                        columns = state.visibleColumns,
                        summary = state.summary,
                        sym = sym,
                    )
                }
            }

            if (horizScroll.maxValue > 0) {
                HorizontalScrollProgressTrack(
                    scrollValue = horizScroll.value,
                    maxValue = horizScroll.maxValue,
                )
            }
        }
    }
}

@Composable
private fun ReportsLedgerHeaderRow(
    columns: List<ReportColumn>,
    sortColumn: ReportColumn,
    sortDirection: SortDirection,
    onSortClick: (ReportColumn) -> Unit,
) {
    Row(
        modifier = Modifier
            .background(OmnixColors.SurfaceMuted)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        columns.forEach { col ->
            val isSorted = col == sortColumn
            val arrow = if (isSorted) {
                if (sortDirection == SortDirection.DESC) " ▼" else " ▲"
            } else {
                ""
            }
            Text(
                text = "${col.header}$arrow",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSorted) OmnixBlue else OmnixNavy,
                textAlign = if (col.isNumeric) TextAlign.End else TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .width(columnWidth(col))
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onSortClick(col) }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun ReportsLedgerTotalsRow(
    columns: List<ReportColumn>,
    summary: SalesReportSummary,
    sym: String,
) {
    val labelCol = columns.firstOrNull { !it.isNumeric } ?: columns.firstOrNull()
    Row(
        modifier = Modifier
            .background(OmnixColors.SurfaceMuted)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        columns.forEach { col ->
            val text = when {
                col == labelCol -> "Totals (${summary.itemsSoldCount} items)"
                col == ReportColumn.SALE_PRICE -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalNetSales)}"
                col == ReportColumn.PURCHASE_COST -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalCogs)}"
                col == ReportColumn.GROSS_PROFIT -> {
                    val p = summary.totalGrossProfit
                    val absStr = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(kotlin.math.abs(p))
                    if (p < 0.0 && absStr != "0.00") "-$sym$absStr" else "$sym$absStr"
                }
                col == ReportColumn.MARGIN_PERCENT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(summary.grossMarginPercent, decimals = 1)
                col == ReportColumn.POSTAGE -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalPostage)}"
                col == ReportColumn.TAX_AMOUNT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalTax)}"
                col == ReportColumn.MARGIN_VAT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalMarginSchemeVat)}"
                col == ReportColumn.TOTAL_AMOUNT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(summary.totalGrossRevenue)}"
                else -> ""
            }
            val color = when (col) {
                ReportColumn.GROSS_PROFIT -> if (summary.totalGrossProfit >= 0.0) OmnixColors.SuccessDark else OmnixColors.Error
                else -> OmnixNavy
            }
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (col.isNumeric) TextAlign.End else TextAlign.Start,
                modifier = Modifier.width(columnWidth(col)).padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun HorizontalScrollProgressTrack(
    scrollValue: Int,
    maxValue: Int,
) {
    val fraction = (scrollValue.toFloat() / maxValue.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OmnixColors.SurfaceMuted.copy(alpha = 0.6f))
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Scroll columns →",
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth((0.25f + 0.75f * fraction).coerceIn(0.25f, 1f))
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(OmnixNavy.copy(alpha = 0.45f)),
            )
        }
    }
}

private fun columnWidth(col: ReportColumn) = when (col) {
    ReportColumn.DATE -> 96.dp
    ReportColumn.ORDER_NUMBER -> 125.dp
    ReportColumn.CUSTOMER -> 145.dp
    ReportColumn.CHANNEL -> 90.dp
    ReportColumn.CATEGORY -> 95.dp
    ReportColumn.COUNTRY -> 110.dp
    ReportColumn.SKU -> 105.dp
    ReportColumn.ITEM_TITLE -> 240.dp
    ReportColumn.SALE_PRICE -> 95.dp
    ReportColumn.PURCHASE_COST -> 95.dp
    ReportColumn.GROSS_PROFIT -> 100.dp
    ReportColumn.MARGIN_PERCENT -> 85.dp
    ReportColumn.POSTAGE -> 85.dp
    ReportColumn.TAX_AMOUNT -> 90.dp
    ReportColumn.MARGIN_VAT -> 115.dp
    ReportColumn.TOTAL_AMOUNT -> 110.dp
}
