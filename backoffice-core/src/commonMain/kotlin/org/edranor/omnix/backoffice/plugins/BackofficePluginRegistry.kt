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

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

@Serializable
internal data class PersistedBackofficePluginState(
    val isEnabled: Boolean? = null,
    val config: JsonObject? = null,
)

/**
 * In-process registry and executor for BackOffice plugins (starting with `BUILT_IN` plugins).
 * Persists enablement and validated JSON config in `backoffice_settings`.
 */
class BackofficePluginRegistry(
    private val repository: BackofficeRepository,
    builtInPlugins: List<BuiltInBackofficePlugin> = defaultBuiltInPlugins(),
    private val json: Json = BackofficeJson.Default,
) {
    private val builtInsById: Map<String, BuiltInBackofficePlugin> =
        builtInPlugins.associateBy { it.descriptor.id }

    fun getPlugins(): List<BackofficePluginDescriptor> {
        val overrides = loadOverrides()
        return builtInsById.values.map { plugin ->
            mergeDescriptor(plugin, overrides[plugin.descriptor.id])
        }
    }

    fun savePluginConfig(update: BackofficePluginConfigUpdate): Result<BackofficePluginDescriptor> {
        val plugin = builtInsById[update.pluginId]
            ?: return Result.failure(IllegalArgumentException("Plugin '${update.pluginId}' is not registered."))

        val overrides = loadOverrides().toMutableMap()
        val existing = overrides[update.pluginId]

        val rawConfig = update.config
        val nextConfig = if (rawConfig != null) {
            plugin.validateConfig(rawConfig).getOrElse { return Result.failure(it) }
        } else {
            existing?.config ?: plugin.descriptor.config
        }
        val nextEnabled = update.isEnabled ?: existing?.isEnabled ?: plugin.descriptor.isEnabled

        val nextState = PersistedBackofficePluginState(
            isEnabled = nextEnabled,
            config = nextConfig,
        )
        overrides[update.pluginId] = nextState
        saveOverrides(overrides)
        return Result.success(mergeDescriptor(plugin, nextState))
    }

    fun registerCustomPlugin(descriptor: BackofficePluginDescriptor): Result<BackofficePluginDescriptor> =
        Result.failure(UnsupportedOperationException("Custom LOCAL_PLUGIN registration is not enabled yet."))

    fun removeCustomPlugin(pluginId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Custom LOCAL_PLUGIN removal is not enabled yet."))

    suspend fun executePlugin(request: BackofficePluginExecutionRequest): Result<BackofficePluginResponse> {
        val plugin = builtInsById[request.pluginId]
            ?: return Result.failure(IllegalArgumentException("Plugin '${request.pluginId}' is not registered."))

        val descriptor = mergeDescriptor(plugin, loadOverrides()[request.pluginId])
        if (!descriptor.isEnabled) {
            return Result.failure(IllegalStateException("Plugin '${descriptor.name}' is currently disabled."))
        }
        if (descriptor.hook != request.hook) {
            return Result.failure(
                IllegalArgumentException(
                    "Plugin '${descriptor.id}' handles hook ${descriptor.hook}, not ${request.hook}.",
                ),
            )
        }

        val storeName = repository.getSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME)?.takeIf { it.isNotBlank() }
            ?: "Omnix BackOffice"
        val currency = request.parameters["currency"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: "GBP"

        val payload = buildJsonObject {
            request.parameters["columns"]?.let { put("columns", it) }
            request.parameters["lineItems"]?.let { put("lineItems", it) }
        }

        val pluginRequest = BackofficePluginRequest(
            protocolVersion = BackofficePluginProtocol.CURRENT_VERSION,
            pluginId = descriptor.id,
            hook = request.hook,
            config = descriptor.config,
            parameters = request.parameters - setOf("columns", "lineItems"),
            storeName = storeName,
            currency = currency,
            outputPath = request.outputPath,
            payload = payload,
        )

        return Result.success(plugin.execute(pluginRequest))
    }

    private fun mergeDescriptor(
        plugin: BuiltInBackofficePlugin,
        override: PersistedBackofficePluginState?,
    ): BackofficePluginDescriptor {
        val base = plugin.descriptor
        if (override == null) return base
        val normalizedConfig = override.config?.let { raw ->
            plugin.validateConfig(raw).getOrDefault(base.config)
        } ?: base.config
        return base.copy(
            isEnabled = override.isEnabled ?: base.isEnabled,
            config = normalizedConfig,
        )
    }

    private fun loadOverrides(): Map<String, PersistedBackofficePluginState> {
        val raw = repository.getSetting(BackofficeSettingKeys.BACKOFFICE_PLUGINS_CONFIG_JSON)
            ?.takeIf { it.isNotBlank() } ?: return emptyMap()
        return runCatchingNonFatal(
            tag = "BackofficePluginRegistry",
            context = "Failed to decode persisted BackOffice plugin configuration",
            fallback = emptyMap(),
        ) {
            json.decodeFromString(OVERRIDES_SERIALIZER, raw)
        }
    }

    private fun saveOverrides(overrides: Map<String, PersistedBackofficePluginState>) {
        val encoded = json.encodeToString(OVERRIDES_SERIALIZER, overrides)
        repository.setSetting(BackofficeSettingKeys.BACKOFFICE_PLUGINS_CONFIG_JSON, encoded)
    }

    companion object {
        private val OVERRIDES_SERIALIZER = MapSerializer(
            String.serializer(),
            PersistedBackofficePluginState.serializer(),
        )

        fun defaultBuiltInPlugins(): List<BuiltInBackofficePlugin> = listOf(
            SalesLedgerCsvReportPlugin(),
        )
    }
}
