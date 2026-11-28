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

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.storefront.domain.BackofficePluginPort
import org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema
import org.edranor.omnix.backoffice.util.BackofficeJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackofficePluginContractTest {

    private val json = BackofficeJson.Default

    @Test
    fun `descriptor round-trips through JSON with capabilities and configSchema`() {
        val original = BackofficePluginDescriptor(
            id = "report:de-margin-vat-csv",
            name = "German Margin VAT (CSV)",
            description = "Exports sales ledger for Differenzbesteuerung.",
            version = "1.0.0",
            runtime = BackofficePluginRuntime.LOCAL_PLUGIN,
            hook = BackofficePluginHook.REPORT_EXPORTER,
            capabilities = setOf(PluginCapability.READ_SALES_LEDGER, PluginCapability.READ_COST_BASIS),
            isEnabled = true,
            isBundled = true,
            executable = "python3",
            arguments = "{plugin_dir}/de_margin_vat.py",
            outputExtension = ".csv",
            outputMimeType = "text/csv",
            files = listOf("de_margin_vat.py"),
            configSchema = listOf(
                PluginConfigFieldSchema(
                    key = "vatRatePercent",
                    label = "VAT Rate (%)",
                    type = "number",
                    required = true,
                    defaultValue = JsonPrimitive(19.0),
                ),
            ),
            config = buildJsonObject { put("vatRatePercent", 19.0) },
        )

        val encoded = json.encodeToString(BackofficePluginDescriptor.serializer(), original)
        val decoded = json.decodeFromString(BackofficePluginDescriptor.serializer(), encoded)

        assertEquals(original, decoded)
        assertTrue(decoded.isReportExporter)
        assertFalse(decoded.isFulfillmentExporter)
    }

    @Test
    fun `request and response wire envelopes round-trip cleanly`() {
        val req = BackofficePluginRequest(
            pluginId = "report:de-margin-vat-csv",
            hook = BackofficePluginHook.REPORT_EXPORTER,
            config = buildJsonObject { put("vatRatePercent", 19.0) },
            parameters = mapOf("datePreset" to JsonPrimitive("THIS_YEAR")),
            storeName = "Test Store",
            currency = "EUR",
            payload = buildJsonObject {
                put(
                    "lineItems",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("sku", "COIN-10001")
                                put("salePrice", 120.0)
                            },
                        )
                    },
                )
            },
        )
        val decodedReq = json.decodeFromString(
            BackofficePluginRequest.serializer(),
            json.encodeToString(BackofficePluginRequest.serializer(), req),
        )
        assertEquals(BackofficePluginProtocol.CURRENT_VERSION, decodedReq.protocolVersion)
        assertEquals(req, decodedReq)

        val res = BackofficePluginResponse(
            success = true,
            action = BackofficePluginActions.WRITE_FILE,
            displayMessage = "Exported 1 item.",
            outputContentText = "SKU,Sale\nCOIN-10001,120.00\n",
            suggestedFileName = "margin_vat_eur.csv",
            mimeType = "text/csv",
            previewColumns = listOf("SKU", "Sale"),
            previewRows = listOf(listOf("COIN-10001", "120.00")),
        )
        val decodedRes = json.decodeFromString(
            BackofficePluginResponse.serializer(),
            json.encodeToString(BackofficePluginResponse.serializer(), res),
        )
        assertEquals(res, decodedRes)
    }

    @Test
    fun `response accepts snake_case aliases from Python or shell plugins`() {
        val raw = """
            {
              "success": true,
              "action": "WRITE_FILE",
              "display_message": "Exported via Python",
              "output_content_text": "a,b\n1,2\n",
              "suggested_file_name": "out.csv",
              "mime_type": "text/csv"
            }
        """.trimIndent()
        val decoded = json.decodeFromString(BackofficePluginResponse.serializer(), raw)
        assertTrue(decoded.success)
        assertEquals(BackofficePluginActions.WRITE_FILE, decoded.action)
        assertEquals("Exported via Python", decoded.displayMessage)
        assertEquals("a,b\n1,2\n", decoded.outputContentText)
        assertEquals("out.csv", decoded.suggestedFileName)
        assertEquals("text/csv", decoded.mimeType)
    }

    @Test
    fun `BackofficePluginPort default methods return safe unconfigured results`() = runTest {
        val defaultPort = object : BackofficePluginPort {}
        assertEquals(emptyList(), defaultPort.getBackofficePlugins())
        assertTrue(defaultPort.saveBackofficePluginConfig(BackofficePluginConfigUpdate("report:test")).isFailure)
        assertTrue(
            defaultPort.registerCustomBackofficePlugin(
                BackofficePluginDescriptor(id = "report:custom", name = "Custom"),
            ).isFailure,
        )
        assertTrue(defaultPort.removeCustomBackofficePlugin("report:custom").isFailure)
        assertTrue(
            defaultPort.executeBackofficePlugin(
                BackofficePluginExecutionRequest(
                    pluginId = "report:custom",
                    hook = BackofficePluginHook.REPORT_EXPORTER,
                ),
            ).isFailure,
        )
    }
}
