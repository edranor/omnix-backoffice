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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixBlue
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.CompactSearchField
import org.edranor.omnix.backoffice.ui.components.KpiCard

@Composable
fun ReportsScreen(
    viewModel: ReportsViewModel? = null,
) {
    val state by viewModel?.uiState?.collectAsState() ?: remember { mutableStateOf(ReportsUiState()) }
    val sym = state.currencySymbol

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.paddingLarge),
    ) {
        ReportsHeaderBar(
            description = state.selectedTemplate.description,
            onRefresh = { viewModel?.refreshReports() },
            onPrint = { viewModel?.printReportSummary() },
            onExportCsv = { viewModel?.exportCsvToFile() },
        )

        if (!state.feedbackMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            ReportsFeedbackBanner(
                message = state.feedbackMessage ?: "",
                isError = state.isError,
                onDismiss = { viewModel?.clearFeedback() },
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        ReportsFilterBar(state = state, viewModel = viewModel)

        Spacer(modifier = Modifier.height(14.dp))

        ReportsKpiRow(state = state, sym = sym)

        Spacer(modifier = Modifier.height(14.dp))

        if (state.channelBreakdown.isNotEmpty() || state.categoryBreakdown.isNotEmpty()) {
            ReportsBreakdownStrip(state = state, sym = sym)
            Spacer(modifier = Modifier.height(14.dp))
        }

        ReportsLedgerTable(state = state, sym = sym, viewModel = viewModel)
    }
}

@Composable
private fun ReportsHeaderBar(
    description: String,
    onRefresh: () -> Unit,
    onPrint: () -> Unit,
    onExportCsv: () -> Unit,
) {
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
            OutlinedButton(onClick = onRefresh) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Refresh", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onPrint) {
                Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Print / View HTML", fontSize = 12.sp)
            }
            Button(
                onClick = onExportCsv,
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
    onDismiss: () -> Unit,
) {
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
    var templateMenuExpanded by remember { mutableStateOf(false) }
    var dateMenuExpanded by remember { mutableStateOf(false) }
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
                Box {
                    OutlinedButton(onClick = { templateMenuExpanded = true }) {
                        Icon(Icons.Outlined.Assessment, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Template: ${state.selectedTemplate.title}", fontSize = 12.sp)
                    }
                    DropdownMenu(
                        expanded = templateMenuExpanded,
                        onDismissRequest = { templateMenuExpanded = false },
                    ) {
                        ReportTemplateId.entries.forEach { tpl ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(tpl.title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(tpl.description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                },
                                onClick = {
                                    viewModel?.selectTemplate(tpl)
                                    templateMenuExpanded = false
                                },
                            )
                        }
                    }
                }

                Box {
                    OutlinedButton(onClick = { dateMenuExpanded = true }) {
                        Text("Period: ${state.datePreset.label}", fontSize = 12.sp)
                    }
                    DropdownMenu(
                        expanded = dateMenuExpanded,
                        onDismissRequest = { dateMenuExpanded = false },
                    ) {
                        ReportDatePreset.entries.forEach { preset ->
                            DropdownMenuItem(
                                text = { Text(preset.label, fontSize = 13.sp) },
                                onClick = {
                                    viewModel?.selectDatePreset(preset)
                                    dateMenuExpanded = false
                                },
                            )
                        }
                    }
                }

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
    }
}

@Composable
private fun ReportsKpiRow(
    state: ReportsUiState,
    sym: String,
) {
    val sum = state.summary
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KpiCard(
            title = "Net Item Sales",
            value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalNetSales)}",
            subtitle = "${sum.orderCount} Orders • ${sum.itemsSoldCount} Items",
            icon = Icons.AutoMirrored.Outlined.ReceiptLong,
            iconTint = OmnixBlue,
            modifier = Modifier.weight(1f),
        )
        KpiCard(
            title = "Cost of Goods (COGS)",
            value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalCogs)}",
            subtitle = "Warehouse Acquisition Cost",
            icon = Icons.Outlined.AccountBalanceWallet,
            iconTint = OmnixColors.Slate,
            modifier = Modifier.weight(1f),
        )
        KpiCard(
            title = "Gross Profit",
            value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalGrossProfit)}",
            subtitle = "Margin: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(sum.grossMarginPercent, decimals = 1)}",
            icon = Icons.AutoMirrored.Outlined.TrendingUp,
            iconTint = if (sum.totalGrossProfit >= 0.0) OmnixColors.Success else OmnixColors.Error,
            modifier = Modifier.weight(1f),
        )
        KpiCard(
            title = "Postage Collected",
            value = "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalPostage)}",
            subtitle = "Avg Order: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.averageOrderValue)}",
            icon = Icons.Outlined.LocalShipping,
            iconTint = OmnixColors.TealDark,
            modifier = Modifier.weight(1f),
        )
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

@Composable
private fun ReportsBreakdownStrip(
    state: ReportsUiState,
    sym: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Sales by Channel", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = OmnixNavy)
                Spacer(modifier = Modifier.height(6.dp))
                state.channelBreakdown.take(4).forEach { ch ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${ch.channel} (${ch.orderCount} ord / ${ch.itemCount} items)", fontSize = 12.sp)
                        Text(
                            "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(ch.netSales)} (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(ch.sharePercent, decimals = 0)})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OmnixNavy,
                        )
                    }
                }
            }
        }

        Card(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("Sales by Category", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = OmnixNavy)
                Spacer(modifier = Modifier.height(6.dp))
                state.categoryBreakdown.take(4).forEach { cat ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${cat.categoryName} (${cat.itemCount} items)", fontSize = 12.sp)
                        Text(
                            "Sales: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(cat.netSales)} • Profit: $sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(cat.grossProfit)}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = OmnixNavy,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportsLedgerTable(
    state: ReportsUiState,
    sym: String,
    viewModel: ReportsViewModel?,
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        val horizScroll = rememberScrollState()
        Column(modifier = Modifier.fillMaxSize().horizontalScroll(horizScroll)) {
            Row(
                modifier = Modifier
                    .background(OmnixColors.SurfaceMuted)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.visibleColumns.forEach { col ->
                    Text(
                        text = col.header,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                        textAlign = if (col.isNumeric) TextAlign.End else TextAlign.Start,
                        modifier = Modifier.width(columnWidth(col)).padding(horizontal = 6.dp),
                    )
                }
            }
            HorizontalDivider()

            if (state.filteredLineItems.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(36.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (state.isLoading) "Loading sales report data..." else "No completed sales match the current filter criteria.",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(
                        items = state.filteredLineItems,
                        key = { "${it.orderId}_${it.inventoryItemId}_${it.sku}" },
                    ) { item ->
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.visibleColumns.forEach { col ->
                                val cellText = viewModel?.formatCellValue(item, col, sym) ?: ""
                                val textColor = when (col) {
                                    ReportColumn.GROSS_PROFIT -> if (item.grossProfit >= 0.0) OmnixColors.SuccessDark else OmnixColors.Error
                                    ReportColumn.ORDER_NUMBER, ReportColumn.SKU -> OmnixNavy
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                val weight = when (col) {
                                    ReportColumn.ORDER_NUMBER, ReportColumn.SKU, ReportColumn.SALE_PRICE, ReportColumn.GROSS_PROFIT -> FontWeight.SemiBold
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
            }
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
