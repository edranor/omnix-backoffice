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

package org.edranor.omnix.backoffice.plugins

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema
import org.edranor.omnix.backoffice.util.CurrencyFormatter
import kotlin.math.abs

/**
 * Built-in `REPORT_EXPORTER` plugin that renders a printable, self-contained HTML
 * Sales & Profit Ledger report with configurable KPI summary cards, accent colour,
 * and optional footer note.
 */
class SalesLedgerHtmlReportPlugin : BuiltInBackofficePlugin {

    override val descriptor: BackofficePluginDescriptor = BackofficePluginDescriptor(
        id = BackofficeBuiltInPluginIds.SALES_LEDGER_HTML,
        name = "Printable Sales Report (HTML)",
        description = "Built-in printable HTML sales and profit ledger report with optional KPI summary cards, custom accent colour, and footer note.",
        version = "1.0.0",
        runtime = BackofficePluginRuntime.BUILT_IN,
        hook = BackofficePluginHook.REPORT_EXPORTER,
        capabilities = setOf(
            PluginCapability.READ_SALES_LEDGER,
            PluginCapability.READ_COST_BASIS,
            PluginCapability.READ_CUSTOMER_PII,
        ),
        isEnabled = true,
        isBundled = true,
        outputExtension = ".html",
        outputMimeType = "text/html",
        configSchema = listOf(
            PluginConfigFieldSchema(
                key = CONFIG_SHOW_KPI_CARDS,
                label = "Show KPI Summary Cards",
                type = "boolean",
                description = "Displays Net Sales, COGS, Gross Profit, and Postage KPI cards above the ledger table.",
                required = false,
                defaultValue = JsonPrimitive(true),
            ),
            PluginConfigFieldSchema(
                key = CONFIG_ACCENT_COLOR,
                label = "Header Accent Colour (Hex)",
                type = "string",
                description = "Hex colour used for report headings and table headers (e.g. #041E49).",
                required = false,
                defaultValue = JsonPrimitive(DEFAULT_ACCENT_HEX),
            ),
            PluginConfigFieldSchema(
                key = CONFIG_FOOTER_NOTE,
                label = "Report Footer Note",
                type = "string",
                description = "Optional note printed at the bottom of the report.",
                required = false,
                defaultValue = JsonPrimitive(""),
            ),
        ),
        config = buildJsonObject {
            put(CONFIG_SHOW_KPI_CARDS, true)
            put(CONFIG_ACCENT_COLOR, DEFAULT_ACCENT_HEX)
            put(CONFIG_FOOTER_NOTE, "")
        },
    )

    override fun validateConfig(raw: JsonObject): Result<JsonObject> {
        val showKpi = raw[CONFIG_SHOW_KPI_CARDS]?.jsonPrimitive?.booleanOrNull ?: true
        val rawAccent = raw[CONFIG_ACCENT_COLOR]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_ACCENT_HEX
        if (!HEX_COLOR_REGEX.matches(rawAccent)) {
            return Result.failure(
                IllegalArgumentException("Invalid hex colour '$rawAccent'. Use #RRGGBB (e.g. #041E49)."),
            )
        }
        val footerNote = raw[CONFIG_FOOTER_NOTE]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return Result.success(
            buildJsonObject {
                put(CONFIG_SHOW_KPI_CARDS, showKpi)
                put(CONFIG_ACCENT_COLOR, rawAccent.uppercase())
                put(CONFIG_FOOTER_NOTE, footerNote)
            },
        )
    }

    override suspend fun execute(request: BackofficePluginRequest): BackofficePluginResponse {
        val cfg = validateConfig(request.config).getOrElse { err ->
            return BackofficePluginResponse(
                success = false,
                errorMessage = err.message ?: "Invalid HTML report plugin configuration.",
            )
        }
        val showKpiCards = cfg[CONFIG_SHOW_KPI_CARDS]?.jsonPrimitive?.booleanOrNull ?: true
        val accentHex = cfg[CONFIG_ACCENT_COLOR]?.jsonPrimitive?.contentOrNull ?: DEFAULT_ACCENT_HEX
        val footerNote = cfg[CONFIG_FOOTER_NOTE]?.jsonPrimitive?.contentOrNull.orEmpty()

        val payloadObj = request.payload as? JsonObject ?: JsonObject(emptyMap())
        val columns = extractColumns(payloadObj, request)
        val lineItems = extractLineItems(payloadObj, request)

        val currency = request.currency.ifBlank { "GBP" }
        val sym = CurrencyFormatter.symbolFor(currency)
        val safeSym = escapeHtml(sym)
        val safeStoreName = escapeHtml(request.storeName.ifBlank { "Omnix BackOffice" })
        val templateTitle = request.parameters["templateTitle"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "Sales & Profit Ledger"
        val periodLabel = request.parameters["periodLabel"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "All Time"
        val channelFilter = request.parameters["channelFilter"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "ALL"

        val distinctOrders = lineItems.map { it.str("orderNumber") }.filter { it.isNotBlank() }.distinct().size
        val totalNetSales = lineItems.sumOf { it.dbl("salePrice") }
        val totalCogs = lineItems.sumOf { it.optDbl("purchaseCost") ?: 0.0 }
        val totalGrossProfit = totalNetSales - totalCogs
        val grossMarginPct = if (totalNetSales > 0.0) (totalGrossProfit / totalNetSales) * 100.0 else 0.0
        val totalPostage = lineItems.sumOf { it.dbl("allocatedPostage") }
        val totalTax = lineItems.sumOf { it.dbl("allocatedTax") }
        val totalMarginVat = lineItems.sumOf { computeMarginVat(it) }

        val headersHtml = columns.joinToString("\n") { col ->
            val alignClass = if (col in NUMERIC_COLUMNS) " class=\"num\"" else ""
            "<th$alignClass>${escapeHtml(COLUMN_HEADERS[col] ?: col)}</th>"
        }
        val rowsHtml = lineItems.joinToString("\n") { item ->
            val cells = columns.joinToString("") { col ->
                val alignClass = if (col in NUMERIC_COLUMNS) " class=\"num\"" else ""
                "<td$alignClass>${escapeHtml(formatDisplayCell(item, col, sym))}</td>"
            }
            "<tr>$cells</tr>"
        }

        val kpiSectionHtml = if (showKpiCards) {
            val taxKpi = if ("TAX_AMOUNT" in columns) {
                """<div class="kpi"><div class="kpi-label">Tax / VAT</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalTax)}</div></div>"""
            } else ""
            val marginVatKpi = if ("MARGIN_VAT" in columns) {
                """<div class="kpi"><div class="kpi-label">Margin Scheme VAT (1/6)</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalMarginVat)}</div></div>"""
            } else ""
            """
            <div class="kpis">
                <div class="kpi"><div class="kpi-label">Net Item Sales</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalNetSales)}</div></div>
                <div class="kpi"><div class="kpi-label">Purchase Cost (COGS)</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalCogs)}</div></div>
                <div class="kpi"><div class="kpi-label">Gross Profit (${CurrencyFormatter.formatPercent(grossMarginPct, decimals = 1)})</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalGrossProfit)}</div></div>
                <div class="kpi"><div class="kpi-label">Postage Collected</div><div class="kpi-val">$safeSym${CurrencyFormatter.formatDecimal(totalPostage)}</div></div>
                $taxKpi
                $marginVatKpi
            </div>
            """.trimIndent()
        } else {
            ""
        }

        val footerHtml = if (footerNote.isNotBlank()) {
            """<div class="footer">${escapeHtml(footerNote)}</div>"""
        } else {
            ""
        }

        val html = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <title>${escapeHtml(templateTitle)} - $safeStoreName</title>
                <style>
                    body { font-family: 'Helvetica Neue', Arial, sans-serif; color: #1a1a1a; margin: 24px; }
                    h1 { color: $accentHex; margin: 0 0 4px 0; font-size: 22px; }
                    .meta { color: #555; font-size: 13px; margin-bottom: 20px; }
                    .kpis { display: flex; gap: 16px; margin-bottom: 24px; flex-wrap: wrap; }
                    .kpi { border: 1px solid #d0d7de; border-radius: 6px; padding: 12px 16px; min-width: 130px; background: #f8fafd; }
                    .kpi-label { font-size: 11px; color: #555; text-transform: uppercase; font-weight: bold; }
                    .kpi-val { font-size: 18px; font-weight: bold; color: $accentHex; margin-top: 4px; }
                    table { width: 100%; border-collapse: collapse; font-size: 12px; }
                    th { background: $accentHex; color: #fff; text-align: left; padding: 8px 10px; }
                    td { padding: 8px 10px; border-bottom: 1px solid #e5e7eb; }
                    .num { text-align: right; }
                    .footer { margin-top: 20px; font-size: 11px; color: #666; border-top: 1px solid #e5e7eb; padding-top: 10px; }
                </style>
            </head>
            <body>
                <h1>$safeStoreName — ${escapeHtml(templateTitle)}</h1>
                <div class="meta">Period: ${escapeHtml(periodLabel)} | Channel: ${escapeHtml(channelFilter)} | Currency: ${escapeHtml(currency)} | Orders: $distinctOrders | Items Sold: ${lineItems.size}</div>
                $kpiSectionHtml
                <table>
                    <thead>
                        <tr>$headersHtml</tr>
                    </thead>
                    <tbody>
                        $rowsHtml
                    </tbody>
                </table>
                $footerHtml
            </body>
            </html>
        """.trimIndent()

        val templateSlug = request.parameters["templateSlug"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "sales_ledger"
        val dateSlug = request.parameters["dateSlug"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "export"
        val suggestedName = request.parameters["suggestedFileName"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "omnix_sales_report_${templateSlug}_$dateSlug.html"

        return BackofficePluginResponse(
            success = true,
            action = BackofficePluginActions.WRITE_FILE,
            displayMessage = "Generated HTML report (${lineItems.size} rows).",
            outputContentText = html,
            suggestedFileName = suggestedName,
            mimeType = "text/html",
        )
    }

    private fun extractColumns(payload: JsonObject, request: BackofficePluginRequest): List<String> {
        val array = (payload["columns"] as? JsonArray) ?: (request.parameters["columns"] as? JsonArray)
        val parsed = array?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.uppercase() }
            ?.filter { it.isNotEmpty() }
        return if (!parsed.isNullOrEmpty()) parsed else DEFAULT_COLUMNS
    }

    private fun extractLineItems(payload: JsonObject, request: BackofficePluginRequest): List<JsonObject> {
        val array = (payload["lineItems"] as? JsonArray) ?: (request.parameters["lineItems"] as? JsonArray)
        return array?.mapNotNull { it as? JsonObject } ?: emptyList()
    }

    private fun computeMarginVat(item: JsonObject): Double {
        val explicit = item.optDbl("marginSchemeVat")
        if (explicit != null) return explicit
        val cost = item.optDbl("purchaseCost")
        val profit = item.dbl("salePrice") - (cost ?: 0.0)
        return if (cost != null && profit > 0.0) profit / 6.0 else 0.0
    }

    private fun formatDisplayCell(item: JsonObject, col: String, sym: String): String = when (col) {
        "DATE" -> item.str("date")
        "ORDER_NUMBER" -> item.str("orderNumber")
        "CUSTOMER" -> item.str("customerName")
        "CHANNEL" -> item.str("channel")
        "CATEGORY" -> item.str("categoryName")
        "COUNTRY" -> item.str("countryName")
        "SKU" -> item.str("sku")
        "ITEM_TITLE" -> item.str("itemTitle")
        "SALE_PRICE" -> "$sym${CurrencyFormatter.formatDecimal(item.dbl("salePrice"))}"
        "PURCHASE_COST" -> item.optDbl("purchaseCost")?.let { "$sym${CurrencyFormatter.formatDecimal(it)}" } ?: "—"
        "GROSS_PROFIT" -> {
            val p = item.optDbl("grossProfit") ?: (item.dbl("salePrice") - (item.optDbl("purchaseCost") ?: 0.0))
            val absStr = CurrencyFormatter.formatDecimal(abs(p))
            if (p < 0.0 && absStr != "0.00") "-$sym$absStr" else "$sym$absStr"
        }
        "MARGIN_PERCENT" -> {
            val pct = item.optDbl("marginPercent") ?: run {
                val sale = item.dbl("salePrice")
                val profit = sale - (item.optDbl("purchaseCost") ?: 0.0)
                if (sale > 0.0) (profit / sale) * 100.0 else 0.0
            }
            CurrencyFormatter.formatPercent(pct, decimals = 1)
        }
        "POSTAGE" -> "$sym${CurrencyFormatter.formatDecimal(item.dbl("allocatedPostage"))}"
        "TAX_AMOUNT" -> "$sym${CurrencyFormatter.formatDecimal(item.dbl("allocatedTax"))}"
        "MARGIN_VAT" -> "$sym${CurrencyFormatter.formatDecimal(computeMarginVat(item))}"
        "TOTAL_AMOUNT" -> {
            val total = item.optDbl("totalCollected")
                ?: (item.dbl("salePrice") + item.dbl("allocatedPostage") + item.dbl("allocatedTax"))
            "$sym${CurrencyFormatter.formatDecimal(total)}"
        }
        else -> item.str(col)
    }

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject.optDbl(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.dbl(key: String): Double = optDbl(key) ?: 0.0

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    companion object {
        const val CONFIG_SHOW_KPI_CARDS: String = "showKpiCards"
        const val CONFIG_ACCENT_COLOR: String = "accentColor"
        const val CONFIG_FOOTER_NOTE: String = "footerNote"
        const val DEFAULT_ACCENT_HEX: String = "#041E49"

        private val HEX_COLOR_REGEX = Regex("""^#[0-9A-Fa-f]{6}$""")

        private val NUMERIC_COLUMNS = setOf(
            "SALE_PRICE",
            "PURCHASE_COST",
            "GROSS_PROFIT",
            "MARGIN_PERCENT",
            "POSTAGE",
            "TAX_AMOUNT",
            "MARGIN_VAT",
            "TOTAL_AMOUNT",
        )

        private val DEFAULT_COLUMNS = listOf(
            "DATE",
            "ORDER_NUMBER",
            "CUSTOMER",
            "CHANNEL",
            "CATEGORY",
            "SKU",
            "ITEM_TITLE",
            "SALE_PRICE",
            "PURCHASE_COST",
            "GROSS_PROFIT",
            "MARGIN_PERCENT",
            "POSTAGE",
        )

        private val COLUMN_HEADERS = mapOf(
            "DATE" to "Date",
            "ORDER_NUMBER" to "Order #",
            "CUSTOMER" to "Customer",
            "CHANNEL" to "Channel",
            "CATEGORY" to "Category",
            "COUNTRY" to "Country",
            "SKU" to "SKU",
            "ITEM_TITLE" to "Item Title",
            "SALE_PRICE" to "Sale Price",
            "PURCHASE_COST" to "Cost Price",
            "GROSS_PROFIT" to "Gross Profit",
            "MARGIN_PERCENT" to "Margin %",
            "POSTAGE" to "Postage",
            "TAX_AMOUNT" to "Tax / VAT",
            "MARGIN_VAT" to "Margin VAT (1/6)",
            "TOTAL_AMOUNT" to "Total Collected",
        )
    }
}
