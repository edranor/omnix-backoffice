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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalBackofficePluginEndToEndTest {

    private lateinit var tempPluginsDir: File
    private lateinit var repository: BackofficeRepository
    private lateinit var runtime: JvmLocalBackofficePluginRuntime
    private lateinit var registry: BackofficePluginRegistry

    @Before
    fun setUp() {
        tempPluginsDir = Files.createTempDirectory("omnix-local-plugin-e2e-").toFile()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        runtime = JvmLocalBackofficePluginRuntime(pluginsDir = tempPluginsDir)
        registry = BackofficePluginRegistry(
            repository = repository,
            localPluginRuntime = runtime,
        )
    }

    @After
    fun tearDown() {
        tempPluginsDir.deleteRecursively()
    }

    @Test
    fun `bundled Python Margin VAT plugin extracts, enforces opt-in, and executes end-to-end`() = runTest {
        val plugins = registry.getPlugins()
        val pyPlugin = plugins.firstOrNull { it.id == "report:sample-margin-vat-py" }
        assertNotNull(pyPlugin, "Expected bundled sample Python plugin in manifest")
        assertEquals(BackofficePluginRuntime.LOCAL_PLUGIN, pyPlugin.runtime)
        assertEquals(BackofficePluginHook.REPORT_EXPORTER, pyPlugin.hook)
        assertFalse(pyPlugin.isEnabled, "Bundled LOCAL_PLUGIN must be disabled by default (opt-in)")
        assertFalse(PluginCapability.READ_CUSTOMER_PII in pyPlugin.capabilities)

        // Executing while disabled must fail
        val disabledResult = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = pyPlugin.id,
                hook = BackofficePluginHook.REPORT_EXPORTER,
            ),
        )
        assertTrue(disabledResult.isFailure)
        assertTrue(disabledResult.exceptionOrNull()?.message?.contains("disabled") == true)

        // Enable with custom 19% VAT rate
        val enabled = registry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = pyPlugin.id,
                isEnabled = true,
                config = buildJsonObject { put("vatRatePercent", 19.0) },
            ),
        ).getOrThrow()
        assertTrue(enabled.isEnabled)

        val response = registry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = pyPlugin.id,
                hook = BackofficePluginHook.REPORT_EXPORTER,
                parameters = mapOf(
                    "currency" to JsonPrimitive("EUR"),
                    "dateSlug" to JsonPrimitive("2026-11-28"),
                    "lineItems" to buildJsonArray {
                        add(
                            buildJsonObject {
                                put("date", "2026-11-20")
                                put("orderNumber", "ORD-501")
                                put("sku", "COIN-501")
                                put("itemTitle", "=HYPERLINK(\"http://evil\"), 1901 Mark")
                                put("customerName", "Secret Buyer")
                                put("customerEmail", "secret@example.com")
                                put("purchaseCost", 100.0)
                                put("salePrice", 219.0)
                            },
                        )
                    },
                ),
            ),
        ).getOrThrow()

        assertTrue(response.success, "Expected Python plugin success, got error: ${response.errorMessage}")
        assertEquals(BackofficePluginActions.WRITE_FILE, response.action)
        assertEquals("omnix_margin_vat_eur_2026-11-28.csv", response.suggestedFileName)
        assertEquals("text/csv", response.mimeType)
        assertTrue(File(tempPluginsDir, "sample_margin_vat_report.py").exists())

        val csv = assertNotNull(response.outputContentText)
        assertTrue(csv.contains("Margin VAT (19.0%)"))
        // Positive margin = 219 - 100 = 119.00; inclusive 19% VAT = 119 * 19 / 119 = 19.00
        assertTrue(csv.contains("100.00,219.00,119.00,19.00"), "Unexpected CSV content:\n$csv")
        assertTrue(csv.contains("\"'=HYPERLINK"), "Expected formula-injection neutralization:\n$csv")
        assertFalse(csv.contains("Secret Buyer"))
        assertFalse(csv.contains("secret@example.com"))
        assertEquals(8, response.previewColumns?.size)
        assertEquals(1, response.previewRows?.size)
    }

    @Test
    fun `capability filter strips customer PII and cost basis when not granted`() {
        val rawPayload = buildJsonObject {
            put(
                "lineItems",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("sku", "COIN-1")
                            put("salePrice", 50.0)
                            put("purchaseCost", 20.0)
                            put("grossProfit", 30.0)
                            put("customerName", "Alice")
                            put("customerEmail", "alice@example.com")
                        },
                    )
                },
            )
        }

        val ledgerOnly = registry.filterPayloadByCapabilities(
            rawPayload,
            setOf(PluginCapability.READ_SALES_LEDGER),
        )
        val item = ledgerOnly["lineItems"]!!.jsonArray.single().jsonObject
        assertEquals("COIN-1", item["sku"]?.toString()?.trim('"'))
        assertFalse("purchaseCost" in item)
        assertFalse("grossProfit" in item)
        assertFalse("customerName" in item)
        assertFalse("customerEmail" in item)

        val noLedger = registry.filterPayloadByCapabilities(rawPayload, emptySet())
        assertFalse("lineItems" in noLedger)
    }

    @Test
    fun `bundled Python plugin executes cleanly when pluginsDir path contains spaces`() = runTest {
        val spacedDir = File(tempPluginsDir, "Application Support/Omnix BackOffice/plugins")
        val spacedRuntime = JvmLocalBackofficePluginRuntime(pluginsDir = spacedDir)
        val spacedRegistry = BackofficePluginRegistry(
            repository = repository,
            localPluginRuntime = spacedRuntime,
        )
        spacedRegistry.savePluginConfig(
            BackofficePluginConfigUpdate(
                pluginId = "report:sample-margin-vat-py",
                isEnabled = true,
            ),
        ).getOrThrow()

        val response = spacedRegistry.executePlugin(
            BackofficePluginExecutionRequest(
                pluginId = "report:sample-margin-vat-py",
                hook = BackofficePluginHook.REPORT_EXPORTER,
                parameters = mapOf(
                    "lineItems" to buildJsonArray {
                        add(
                            buildJsonObject {
                                put("date", "2026-11-28")
                                put("orderNumber", "ORD-SPACE")
                                put("sku", "COIN-SP1")
                                put("itemTitle", "Spaced Path Test Coin")
                                put("purchaseCost", 10.0)
                                put("salePrice", 22.0)
                            },
                        )
                    },
                ),
            ),
        ).getOrThrow()

        assertTrue(response.success, "Expected success with spaces in path, got: ${response.errorMessage}")
        assertTrue(response.outputContentText?.contains("10.00,22.00,12.00,2.00") == true)
    }
}
