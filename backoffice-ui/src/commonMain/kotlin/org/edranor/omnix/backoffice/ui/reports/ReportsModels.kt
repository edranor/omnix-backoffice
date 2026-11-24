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

enum class ReportDatePreset(val label: String) {
    LAST_30_DAYS("Last 30 Days"),
    LAST_90_DAYS("Last 90 Days"),
    THIS_YEAR("This Year (YTD)"),
    LAST_YEAR("Previous Year"),
    UK_TAX_YEAR_CURRENT("UK Tax Year (Current)"),
    UK_TAX_YEAR_PREVIOUS("UK Tax Year (Previous)"),
    CUSTOM("Custom Range"),
    ALL_TIME("All Time"),
}

enum class SortDirection {
    ASC,
    DESC,
}

enum class ReportColumn(val header: String, val isNumeric: Boolean = false) {
    DATE("Date"),
    ORDER_NUMBER("Order #"),
    CUSTOMER("Customer"),
    CHANNEL("Channel"),
    CATEGORY("Category"),
    COUNTRY("Country"),
    SKU("SKU"),
    ITEM_TITLE("Item Title"),
    SALE_PRICE("Sale Price", isNumeric = true),
    PURCHASE_COST("Cost Price", isNumeric = true),
    GROSS_PROFIT("Gross Profit", isNumeric = true),
    MARGIN_PERCENT("Margin %", isNumeric = true),
    POSTAGE("Postage", isNumeric = true),
    TAX_AMOUNT("Tax / VAT", isNumeric = true),
    MARGIN_VAT("Margin VAT (1/6)", isNumeric = true),
    TOTAL_AMOUNT("Total Collected", isNumeric = true),
}

enum class ReportTemplateId(
    val title: String,
    val shortTitle: String,
    val badgeLabel: String,
    val description: String,
    val defaultColumns: List<ReportColumn>,
) {
    COLLECTOR_SALES_PROFIT(
        title = "Collector Sales & Profit (No VAT)",
        shortTitle = "Collector P&L",
        badgeLabel = "No VAT • 12 cols",
        description = "Default collector report: tracks sale price, warehouse acquisition cost, gross profit, margin %, and postage. Strictly omits VAT/tax.",
        defaultColumns = listOf(
            ReportColumn.DATE,
            ReportColumn.ORDER_NUMBER,
            ReportColumn.CUSTOMER,
            ReportColumn.CHANNEL,
            ReportColumn.CATEGORY,
            ReportColumn.SKU,
            ReportColumn.ITEM_TITLE,
            ReportColumn.SALE_PRICE,
            ReportColumn.PURCHASE_COST,
            ReportColumn.GROSS_PROFIT,
            ReportColumn.MARGIN_PERCENT,
            ReportColumn.POSTAGE,
        ),
    ),
    ANNUAL_ACCOUNTS(
        title = "Annual Income & Expense Summary (No VAT)",
        shortTitle = "Annual Accounts",
        badgeLabel = "No VAT • 11 cols",
        description = "Clean accounting ledger for standard income self-assessment: sale price, cost of goods, gross profit, postage, and total collected. Omits VAT.",
        defaultColumns = listOf(
            ReportColumn.DATE,
            ReportColumn.ORDER_NUMBER,
            ReportColumn.CUSTOMER,
            ReportColumn.CHANNEL,
            ReportColumn.SKU,
            ReportColumn.ITEM_TITLE,
            ReportColumn.SALE_PRICE,
            ReportColumn.PURCHASE_COST,
            ReportColumn.GROSS_PROFIT,
            ReportColumn.POSTAGE,
            ReportColumn.TOTAL_AMOUNT,
        ),
    ),
    MARGIN_SCHEME_VAT(
        title = "UK/EU VAT Margin Scheme Ledger (Dealer)",
        shortTitle = "VAT Margin Scheme",
        badgeLabel = "Margin VAT • 9 cols",
        description = "Optional preset for VAT-registered dealers using the Second-Hand Margin Scheme (calculates 1/6 VAT on positive item profit margins).",
        defaultColumns = listOf(
            ReportColumn.DATE,
            ReportColumn.ORDER_NUMBER,
            ReportColumn.SKU,
            ReportColumn.ITEM_TITLE,
            ReportColumn.PURCHASE_COST,
            ReportColumn.SALE_PRICE,
            ReportColumn.GROSS_PROFIT,
            ReportColumn.MARGIN_VAT,
            ReportColumn.POSTAGE,
        ),
    ),
    COLLECTION_PERFORMANCE(
        title = "Collection Performance & Margin (Analysis)",
        shortTitle = "Performance & Margin",
        badgeLabel = "Analysis • 9 cols",
        description = "Focused 1-of-1 specimen analysis: country, category, SKU, cost basis, sale price, gross profit, and margin % without order/postage clutter.",
        defaultColumns = listOf(
            ReportColumn.DATE,
            ReportColumn.COUNTRY,
            ReportColumn.CATEGORY,
            ReportColumn.SKU,
            ReportColumn.ITEM_TITLE,
            ReportColumn.PURCHASE_COST,
            ReportColumn.SALE_PRICE,
            ReportColumn.GROSS_PROFIT,
            ReportColumn.MARGIN_PERCENT,
        ),
    ),
}

enum class ReportBreakdownTab(val label: String) {
    COUNTRY("By Country"),
    CATEGORY("By Category"),
    VALUE_BAND("By Value"),
    MONTHLY("By Month"),
    CHANNEL("By Channel"),
}

data class SalesReportLineItem(
    val orderId: String,
    val orderNumber: String,
    val date: String,
    val customerName: String,
    val customerEmail: String,
    val channel: String,
    val paymentMethod: String,
    val status: String,
    val inventoryItemId: String,
    val sku: String,
    val itemTitle: String,
    val categoryName: String = "Coins",
    val countryName: String = "Various",
    val salePrice: Double,
    val purchaseCost: Double? = null,
    val allocatedPostage: Double = 0.0,
    val allocatedTax: Double = 0.0,
    val taxLabel: String? = null,
    val currency: String = "GBP",
) {
    val effectiveCost: Double get() = purchaseCost ?: 0.0
    val grossProfit: Double get() = salePrice - effectiveCost
    val marginPercent: Double get() = if (salePrice > 0.0) (grossProfit / salePrice) * 100.0 else 0.0
    val marginSchemeVat: Double get() = if (purchaseCost != null && grossProfit > 0.0) grossProfit / 6.0 else 0.0
    val totalCollected: Double get() = salePrice + allocatedPostage + allocatedTax
}

data class SalesReportSummary(
    val orderCount: Int = 0,
    val itemsSoldCount: Int = 0,
    val totalNetSales: Double = 0.0,
    val totalCogs: Double = 0.0,
    val totalGrossProfit: Double = 0.0,
    val grossMarginPercent: Double = 0.0,
    val totalPostage: Double = 0.0,
    val totalTax: Double = 0.0,
    val totalMarginSchemeVat: Double = 0.0,
    val totalGrossRevenue: Double = 0.0,
    val averageOrderValue: Double = 0.0,
    val missingCostCount: Int = 0,
    val currency: String = "GBP",
)

data class ChannelBreakdownRow(
    val channel: String,
    val orderCount: Int,
    val itemCount: Int,
    val netSales: Double,
    val grossProfit: Double,
    val sharePercent: Double,
)

data class CategoryBreakdownRow(
    val categoryName: String,
    val itemCount: Int,
    val netSales: Double,
    val cogs: Double,
    val grossProfit: Double,
    val itemSharePercent: Double = 0.0,
    val averagePrice: Double = 0.0,
)

data class CountryBreakdownRow(
    val countryName: String,
    val itemCount: Int,
    val itemSharePercent: Double,
    val netSales: Double,
    val averagePrice: Double,
    val grossProfit: Double,
)

data class ValueBandBreakdownRow(
    val bandId: String,
    val itemCount: Int,
    val itemSharePercent: Double,
    val netSales: Double,
    val revenueSharePercent: Double,
    val grossProfit: Double,
) {
    fun formatLabel(sym: String): String = when (bandId) {
        "UNDER_25" -> "Under ${sym}25"
        "25_TO_99" -> "${sym}25–${sym}99"
        "100_TO_249" -> "${sym}100–${sym}249"
        "250_TO_499" -> "${sym}250–${sym}499"
        else -> "${sym}500+"
    }
}

data class MonthlyBreakdownRow(
    val monthKey: String,
    val itemCount: Int,
    val netSales: Double,
    val grossProfit: Double,
    val revenueSharePercent: Double,
)
