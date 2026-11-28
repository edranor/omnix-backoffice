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

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import org.edranor.omnix.backoffice.storefront.domain.PluginConfigFieldSchema

/**
 * Protocol version and standard action identifiers for Omnix BackOffice plugins.
 * See `PLUGIN_CONTRACT.md` in the project root for the full specification.
 */
object BackofficePluginProtocol {
    const val CURRENT_VERSION: Int = 1
}

object BackofficeBuiltInPluginIds {
    const val SALES_LEDGER_CSV: String = "report:sales-ledger-csv"
    const val SALES_LEDGER_HTML: String = "report:sales-ledger-html"
}

object BackofficePluginActions {
    const val WRITE_FILE: String = "WRITE_FILE"
    const val DISPLAY_TABLE: String = "DISPLAY_TABLE"
    const val UPDATE_ORDER_METADATA: String = "UPDATE_ORDER_METADATA"
    const val NOOP: String = "NOOP"
}

/**
 * Lifecycle hooks and interactive trigger points for BackOffice plugins.
 * Aligned with Omnix Desktop's `ToolHook` enum.
 */
@Serializable
enum class BackofficePluginHook {
    /** Interactive exporter on the Reports screen (CSV, XLSX, accounting ledgers, PDF, etc.). */
    REPORT_EXPORTER,

    /** Interactive exporter on the Orders / Fulfillment screen (carrier CSVs, customs forms, etc.). */
    FULFILLMENT_EXPORTER,

    /** Interactive custom data/archive exporter. */
    DATA_EXPORTER,

    /** User-triggered toolbar/context action. */
    MANUAL,

    /** Asynchronous hook fired when a new order is recorded or pulled. */
    ON_ORDER_CREATED,

    /** Asynchronous hook fired when an order transitions to paid. */
    ON_ORDER_PAID,

    /** Asynchronous hook fired when an order is marked dispatched. */
    ON_ORDER_DISPATCHED,

    /** Asynchronous hook fired after a report export completes. */
    ON_REPORT_COMPLETED,

    /** Asynchronous hook fired after a local or off-PC backup completes. */
    ON_BACKUP_COMPLETED,

    /** Asynchronous hook fired after a Storefront sync cycle completes. */
    ON_SYNC_COMPLETED,
}

/**
 * Execution runtime classification for a BackOffice plugin.
 */
@Serializable
enum class BackofficePluginRuntime {
    /** In-process Kotlin plugin registered in `:backoffice-core`. */
    BUILT_IN,

    /** External executable or script invoked via JSON stdin/stdout IPC on the engine host. */
    LOCAL_PLUGIN,
}

/**
 * Explicit data-scoping capabilities declared by a plugin and enforced by the engine host.
 */
@Serializable
enum class PluginCapability {
    /** Anonymized sales ledger line items (SKU, title, category, country, prices, postage, tax). */
    READ_SALES_LEDGER,

    /** Acquisition cost basis, gross profit, margin %, and Margin Scheme VAT fields. */
    READ_COST_BASIS,

    /** Buyer names, emails, and postal shipping addresses. */
    READ_CUSTOMER_PII,

    /** BackOffice catalog listings and statuses. */
    READ_LISTINGS,

    /** Permission to return constrained order tracking numbers or internal notes. */
    WRITE_ORDER_METADATA,
}

/**
 * Unified metadata descriptor for both built-in and local/bundled BackOffice plugins.
 * Compatible with bundled `manifest.json` definitions and Storefront's `PluginConfigFieldSchema`.
 */
@Serializable
data class BackofficePluginDescriptor(
    val id: String,
    val name: String,
    val description: String = "",
    val version: String = "1.0.0",
    val runtime: BackofficePluginRuntime = BackofficePluginRuntime.LOCAL_PLUGIN,
    val hook: BackofficePluginHook = BackofficePluginHook.MANUAL,
    val capabilities: Set<PluginCapability> = emptySet(),
    val isEnabled: Boolean = false,
    val isBundled: Boolean = false,
    val executable: String? = null,
    val arguments: String = "",
    val outputExtension: String? = null,
    val outputMimeType: String? = null,
    val files: List<String> = emptyList(),
    val configSchema: List<PluginConfigFieldSchema> = emptyList(),
    val config: JsonObject = JsonObject(emptyMap()),
) {
    /** True if this plugin acts as a report format exporter (consistent with Omnix Desktop). */
    val isReportExporter: Boolean
        get() = hook == BackofficePluginHook.REPORT_EXPORTER

    /** True if this plugin acts as a fulfillment/carrier exporter. */
    val isFulfillmentExporter: Boolean
        get() = hook == BackofficePluginHook.FULFILLMENT_EXPORTER
}

/**
 * Request to toggle or update configuration for an installed BackOffice plugin.
 */
@Serializable
data class BackofficePluginConfigUpdate(
    val pluginId: String,
    val isEnabled: Boolean? = null,
    val config: JsonObject? = null,
)

/**
 * Client-to-engine request to invoke a BackOffice plugin over `BackofficeEngine` / RPC.
 */
@Serializable
data class BackofficePluginExecutionRequest(
    val pluginId: String,
    val hook: BackofficePluginHook,
    val parameters: Map<String, JsonElement> = emptyMap(),
    val selectedIds: List<String> = emptyList(),
    val outputPath: String? = null,
)

/**
 * JSON envelope written to a plugin's `stdin` (or passed to `BuiltInBackofficePlugin.execute`).
 */
@Serializable
data class BackofficePluginRequest(
    val protocolVersion: Int = BackofficePluginProtocol.CURRENT_VERSION,
    val pluginId: String,
    val hook: BackofficePluginHook,
    val config: JsonObject = JsonObject(emptyMap()),
    val parameters: Map<String, JsonElement> = emptyMap(),
    val storeName: String = "",
    val currency: String = "GBP",
    val outputPath: String? = null,
    val payload: JsonElement = JsonObject(emptyMap()),
)

/**
 * Structured JSON response returned on a plugin's `stdout` (or from `BuiltInBackofficePlugin.execute`).
 * Preserves Omnix Desktop's `PluginResponse` core fields (`success`, `action`, `displayMessage`, `errorMessage`)
 * and accepts snake_case aliases for ergonomic Python/shell plugin scripts.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BackofficePluginResponse(
    val success: Boolean = false,
    val action: String? = null,
    @JsonNames("display_message")
    val displayMessage: String? = null,
    @JsonNames("error_message")
    val errorMessage: String? = null,
    @JsonNames("output_file_path")
    val outputFilePath: String? = null,
    @JsonNames("output_content_text")
    val outputContentText: String? = null,
    @JsonNames("output_content_base64")
    val outputContentBase64: String? = null,
    @JsonNames("suggested_file_name")
    val suggestedFileName: String? = null,
    @JsonNames("mime_type")
    val mimeType: String? = null,
    @JsonNames("preview_columns")
    val previewColumns: List<String>? = null,
    @JsonNames("preview_rows")
    val previewRows: List<List<String>>? = null,
    @JsonNames("tracking_updates")
    val trackingUpdates: Map<String, String>? = null,
    @JsonNames("order_notes")
    val orderNotes: Map<String, String>? = null,
)
