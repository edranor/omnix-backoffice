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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SalesLedgerCsvReportPluginTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var registry: BackofficePluginRegistry

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        registry = BackofficePluginRegistry(repository)
    }

    @Test
    fun `default built-in CSV plugin formats rows and neutralizes spreadsheet formulas`() = runTest {
        val plugins = registry.getPlugins()
        assertEquals(2, plugins.size)
        val csvPlugin = plugins.first { it.id == BackofficeBuiltInPluginIds.SALES_LEDGER_CSV }
        assertEquals(BackofficePluginRuntime.BUILT_IN, csvPlugin.runtime)
        assertEquals(BackofficePluginHook.REPORT_EXPORTER, csvPlugin.hook)
        assertTrue(csvPlugin.isEnabled)

        val response = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                hook = BackofficePluginHook.REPORT_EXPORTER,
                parameters = mapOf(
                    "templateSlug" to JsonPrimitive("collector_sales_profit"),
                    "dateSlug" to JsonPrimitive("2026-11-28"),
                    "columns" to JsonArray(
                        listOf("DATE", "SKU", "ITEM_TITLE", "SALE_PRICE", "PURCHASE_COST", "GROSS_PROFIT")
                            .map { JsonPrimitive(it) },
                    ),
                    "lineItems" to buildJsonArray {
                        add(
                            buildJsonObject {
                                put("date", "2026-11-20")
                                put("sku", "COIN-10001")
                                put("itemTitle", "=CMD('calc'), Silver Crown")
                                put("salePrice", 120.0)
                                put("purchaseCost", 80.0)
                            },
                        )
                    },
                ),
            ),
        ).getOrThrow()

        assertTrue(response.success)
        assertEquals(BackofficePluginActions.WRITE_FILE, response.action)
        assertEquals("omnix_sales_report_collector_sales_profit_2026-11-28.csv", response.suggestedFileName)
        assertEquals("text/csv", response.mimeType)

        val csv = assertNotNull(response.outputContentText)
        val lines = csv.lines().filter { it.isNotBlank() }
        assertEquals("Date,SKU,Item Title,Sale Price,Cost Price,Gross Profit", lines[0])
        assertEquals("2026-11-20,COIN-10001,\"'=CMD('calc'), Silver Crown\",120.00,80.00,40.00", lines[1])
    }

    @Test
    fun `persisted config supports semicolon delimiter, UTF-8 BOM, and validation`() = runTest {
        val invalid = registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                config = buildJsonObject { put(SalesLedgerCsvReportPlugin.CONFIG_DELIMITER, "|") },
            ),
        )
        assertTrue(invalid.isFailure)

        val updated = registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                config = buildJsonObject {
                    put(SalesLedgerCsvReportPlugin.CONFIG_DELIMITER, ";")
                    put(SalesLedgerCsvReportPlugin.CONFIG_INCLUDE_BOM, true)
                },
            ),
        ).getOrThrow()
        assertEquals(";", updated.config[SalesLedgerCsvReportPlugin.CONFIG_DELIMITER]?.toString()?.trim('"'))

        val response = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                hook = BackofficePluginHook.REPORT_EXPORTER,
                parameters = mapOf(
                    "columns" to JsonArray(listOf(JsonPrimitive("SKU"), JsonPrimitive("SALE_PRICE"))),
                    "lineItems" to buildJsonArray {
                        add(
                            buildJsonObject {
                                put("sku", "NOTE-002")
                                put("salePrice", 300.0)
                            },
                        )
                    },
                ),
            ),
        ).getOrThrow()

        val csv = assertNotNull(response.outputContentText)
        assertTrue(csv.startsWith("\uFEFFSKU;Sale Price"))
        assertTrue(csv.contains("NOTE-002;300.00"))
    }

    @Test
    fun `disabled plugin or mismatched hook returns failure`() = runTest {
        val wrongHook = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                hook = BackofficePluginHook.FULFILLMENT_EXPORTER,
            ),
        )
        assertTrue(wrongHook.isFailure)

        val disabled = registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                isEnabled = false,
            ),
        ).getOrThrow()
        assertFalse(disabled.isEnabled)

        val execDisabled = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                hook = BackofficePluginHook.REPORT_EXPORTER,
            ),
        )
        assertTrue(execDisabled.isFailure)
        assertTrue(execDisabled.exceptionOrNull()?.message?.contains("disabled") == true)
    }

    @Test
    fun `built-in Printable HTML plugin renders configured accent, KPIs, and footer note`() = runTest {
        val invalidHex = registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_HTML,
                config = buildJsonObject { put(SalesLedgerHtmlReportPlugin.CONFIG_ACCENT_COLOR, "navy") },
            ),
        )
        assertTrue(invalidHex.isFailure)

        registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_HTML,
                config = buildJsonObject {
                    put(SalesLedgerHtmlReportPlugin.CONFIG_SHOW_KPI_CARDS, false)
                    put(SalesLedgerHtmlReportPlugin.CONFIG_ACCENT_COLOR, "#1B5E20")
                    put(SalesLedgerHtmlReportPlugin.CONFIG_FOOTER_NOTE, "Prepared for Annual Self-Assessment")
                },
            ),
        ).getOrThrow()

        val response = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = BackofficeBuiltInPluginIds.SALES_LEDGER_HTML,
                hook = BackofficePluginHook.REPORT_EXPORTER,
                parameters = mapOf(
                    "templateSlug" to JsonPrimitive("collector_sales_profit"),
                    "templateTitle" to JsonPrimitive("Collector Sales & Profit (No VAT)"),
                    "dateSlug" to JsonPrimitive("2026-11-28"),
                    "columns" to JsonArray(listOf(JsonPrimitive("SKU"), JsonPrimitive("ITEM_TITLE"), JsonPrimitive("SALE_PRICE"))),
                    "lineItems" to buildJsonArray {
                        add(
                            buildJsonObject {
                                put("orderNumber", "ORD-99")
                                put("sku", "COIN-99")
                                put("itemTitle", "1893 Crown <VF>")
                                put("salePrice", 150.0)
                            },
                        )
                    },
                ),
            ),
        ).getOrThrow()

        assertTrue(response.success)
        assertEquals("text/html", response.mimeType)
        assertEquals("omnix_sales_report_collector_sales_profit_2026-11-28.html", response.suggestedFileName)
        val html = assertNotNull(response.outputContentText)
        assertTrue(html.contains("#1B5E20"))
        assertTrue(html.contains("Prepared for Annual Self-Assessment"))
        assertTrue(html.contains("1893 Crown &lt;VF&gt;"))
        assertFalse(html.contains("<div class=\"kpis\">"), "Expected KPI cards hidden when showKpiCards=false")
    }
}
