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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema
import org.edranor.omnix.backoffice.util.CurrencyFormatter

/**
 * Built-in `REPORT_EXPORTER` plugin that renders the filtered Sales & Profit Ledger as an
 * RFC 4180 CSV with spreadsheet formula-injection protection.
 */
class SalesLedgerCsvReportPlugin : BuiltInBackofficePlugin {

    override val descriptor: BackofficePluginDescriptor = BackofficePluginDescriptor(
        id = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
        name = "Sales & Profit Ledger (CSV)",
        description = "Built-in CSV exporter for the filtered sales and profit ledger with spreadsheet formula-injection protection.",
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
        outputExtension = ".csv",
        outputMimeType = "text/csv",
        configSchema = listOf(
            PluginConfigFieldSchema(
                key = CONFIG_DELIMITER,
                label = "Field Delimiter",
                type = "string",
                description = "CSV column separator: ',' (comma), ';' (semicolon), or '\\t' (tab).",
                required = false,
                defaultValue = JsonPrimitive(","),
            ),
            PluginConfigFieldSchema(
                key = CONFIG_INCLUDE_BOM,
                label = "Include UTF-8 BOM (Excel)",
                type = "boolean",
                description = "Prepends a UTF-8 byte-order mark so Microsoft Excel opens Unicode characters cleanly.",
                required = false,
                defaultValue = JsonPrimitive(false),
            ),
        ),
        config = buildJsonObject {
            put(CONFIG_DELIMITER, ",")
            put(CONFIG_INCLUDE_BOM, false)
        },
    )

    override fun validateConfig(raw: JsonObject): Result<JsonObject> {
        val rawDelimiter = raw[CONFIG_DELIMITER]?.jsonPrimitive?.contentOrNull ?: ","
        val normalizedDelimiter = when (rawDelimiter) {
            ",", ";", "\t" -> rawDelimiter
            "\\t" -> "\t"
            else -> return Result.failure(
                IllegalArgumentException("Unsupported CSV delimiter '$rawDelimiter'. Allowed values: ',', ';', or '\\t'."),
            )
        }
        val includeBom = raw[CONFIG_INCLUDE_BOM]?.jsonPrimitive?.booleanOrNull ?: false
        return Result.success(
            buildJsonObject {
                put(CONFIG_DELIMITER, normalizedDelimiter)
                put(CONFIG_INCLUDE_BOM, includeBom)
            },
        )
    }

    override suspend fun execute(request: BackofficePluginRequest): BackofficePluginResponse {
        val validatedConfig = validateConfig(request.config).getOrElse { err ->
            return BackofficePluginResponse(
                success = false,
                errorMessage = err.message ?: "Invalid CSV plugin configuration.",
            )
        }
        val delimiter = validatedConfig[CONFIG_DELIMITER]?.jsonPrimitive?.contentOrNull ?: ","
        val includeBom = validatedConfig[CONFIG_INCLUDE_BOM]?.jsonPrimitive?.booleanOrNull ?: false

        val payloadObj = request.payload as? JsonObject ?: JsonObject(emptyMap())
        val columns = extractColumns(payloadObj, request)
        val lineItems = extractLineItems(payloadObj, request)

        val sb = StringBuilder()
        if (includeBom) {
            sb.append('\uFEFF')
        }
        sb.appendLine(columns.joinToString(delimiter) { col -> escapeCsv(columnHeader(col), delimiter) })

        for (item in lineItems) {
            val rowStr = columns.joinToString(delimiter) { col ->
                escapeCsv(formatCell(item, col), delimiter)
            }
            sb.appendLine(rowStr)
        }

        val templateSlug = request.parameters["templateSlug"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "sales_ledger"
        val dateSlug = request.parameters["dateSlug"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() } ?: "export"
        val suggestedName = request.parameters["suggestedFileName"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: "omnix_sales_report_${templateSlug}_$dateSlug.csv"

        return BackofficePluginResponse(
            success = true,
            action = BackofficePluginActions.WRITE_FILE,
            displayMessage = "Exported ${lineItems.size} rows.",
            outputContentText = sb.toString(),
            suggestedFileName = suggestedName,
            mimeType = "text/csv",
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

    private fun columnHeader(columnKey: String): String = COLUMN_HEADERS[columnKey] ?: columnKey

    private fun formatCell(item: JsonObject, columnKey: String): String = when (columnKey) {
        "DATE" -> item.str("date")
        "ORDER_NUMBER" -> item.str("orderNumber")
        "CUSTOMER" -> item.str("customerName")
        "CHANNEL" -> item.str("channel")
        "CATEGORY" -> item.str("categoryName")
        "COUNTRY" -> item.str("countryName")
        "SKU" -> item.str("sku")
        "ITEM_TITLE" -> item.str("itemTitle")
        "SALE_PRICE" -> CurrencyFormatter.formatDecimal(item.dbl("salePrice"))
        "PURCHASE_COST" -> CurrencyFormatter.formatDecimal(item.optDbl("purchaseCost") ?: 0.0)
        "GROSS_PROFIT" -> {
            val explicit = item.optDbl("grossProfit")
            val value = explicit ?: (item.dbl("salePrice") - (item.optDbl("purchaseCost") ?: 0.0))
            CurrencyFormatter.formatDecimal(value)
        }
        "MARGIN_PERCENT" -> {
            val explicit = item.optDbl("marginPercent")
            val value = explicit ?: run {
                val sale = item.dbl("salePrice")
                val profit = sale - (item.optDbl("purchaseCost") ?: 0.0)
                if (sale > 0.0) (profit / sale) * 100.0 else 0.0
            }
            CurrencyFormatter.formatDecimal(value, decimals = 1)
        }
        "POSTAGE" -> CurrencyFormatter.formatDecimal(item.dbl("allocatedPostage"))
        "TAX_AMOUNT" -> CurrencyFormatter.formatDecimal(item.dbl("allocatedTax"))
        "MARGIN_VAT" -> {
            val explicit = item.optDbl("marginSchemeVat")
            val value = explicit ?: run {
                val cost = item.optDbl("purchaseCost")
                val profit = item.dbl("salePrice") - (cost ?: 0.0)
                if (cost != null && profit > 0.0) profit / 6.0 else 0.0
            }
            CurrencyFormatter.formatDecimal(value)
        }
        "TOTAL_AMOUNT" -> {
            val explicit = item.optDbl("totalCollected")
            val value = explicit ?: (item.dbl("salePrice") + item.dbl("allocatedPostage") + item.dbl("allocatedTax"))
            CurrencyFormatter.formatDecimal(value)
        }
        else -> item.str(columnKey)
    }

    private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull ?: ""

    private fun JsonObject.optDbl(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

    private fun JsonObject.dbl(key: String): Double = optDbl(key) ?: 0.0

    private fun escapeCsv(raw: String, delimiter: String): String {
        val safe = if (
            raw.isNotEmpty() &&
            raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') &&
            raw.trim().toDoubleOrNull() == null
        ) {
            "'$raw"
        } else {
            raw
        }
        return if (safe.contains(delimiter) || safe.contains('"') || safe.contains('\n') || safe.contains('\r')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    companion object {
        const val CONFIG_DELIMITER: String = "delimiter"
        const val CONFIG_INCLUDE_BOM: String = "includeBom"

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
