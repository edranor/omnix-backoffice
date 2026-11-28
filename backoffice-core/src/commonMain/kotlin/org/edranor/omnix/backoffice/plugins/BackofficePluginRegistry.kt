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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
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
 * Registry and executor for `BUILT_IN`, bundled `LOCAL_PLUGIN`, and user-defined custom
 * `LOCAL_PLUGIN` BackOffice plugins. Persists enablement, config overrides, and custom
 * descriptors in `backoffice_settings`, and enforces capability-based payload filtering
 * before invoking external scripts.
 */
class BackofficePluginRegistry(
    private val repository: BackofficeRepository,
    builtInPlugins: List<BuiltInBackofficePlugin> = defaultBuiltInPlugins(),
    private val localPluginRuntime: LocalPluginExecutionRuntime? = null,
    private val json: Json = BackofficeJson.Default,
) {
    private val builtInsById: Map<String, BuiltInBackofficePlugin> =
        builtInPlugins.associateBy { it.descriptor.id }

    private val bundledLocalsById: Map<String, BackofficePluginDescriptor> by lazy {
        localPluginRuntime?.loadBundledDescriptors()
            ?.filter { it.runtime == BackofficePluginRuntime.LOCAL_PLUGIN && it.id !in builtInsById }
            ?.associateBy { it.id }
            ?: emptyMap()
    }

    fun getPlugins(): List<BackofficePluginDescriptor> {
        val overrides = loadOverrides()
        val builtIns = builtInsById.values.map { plugin ->
            mergeBuiltInDescriptor(plugin, overrides[plugin.descriptor.id])
        }
        val bundledLocals = bundledLocalsById.values.map { descriptor ->
            mergeLocalDescriptor(descriptor, overrides[descriptor.id])
        }
        val customLocals = loadCustomPlugins()
            .filter { it.id !in builtInsById && it.id !in bundledLocalsById }
            .map { descriptor -> mergeLocalDescriptor(descriptor, overrides[descriptor.id]) }
        return builtIns + bundledLocals + customLocals
    }

    fun savePluginConfig(update: BackofficePluginConfigUpdate): Result<BackofficePluginDescriptor> {
        val overrides = loadOverrides().toMutableMap()
        val existing = overrides[update.pluginId]
        val rawConfig = update.config

        val builtIn = builtInsById[update.pluginId]
        if (builtIn != null) {
            val nextConfig = if (rawConfig != null) {
                builtIn.validateConfig(rawConfig).getOrElse { return Result.failure(it) }
            } else {
                existing?.config ?: builtIn.descriptor.config
            }
            val nextEnabled = update.isEnabled ?: existing?.isEnabled ?: builtIn.descriptor.isEnabled
            val nextState = PersistedBackofficePluginState(isEnabled = nextEnabled, config = nextConfig)
            overrides[update.pluginId] = nextState
            saveOverrides(overrides)
            return Result.success(mergeBuiltInDescriptor(builtIn, nextState))
        }

        val localDescriptor = bundledLocalsById[update.pluginId]
            ?: loadCustomPlugins().firstOrNull { it.id == update.pluginId }
            ?: return Result.failure(IllegalArgumentException("Plugin '${update.pluginId}' is not registered."))

        val nextConfig = rawConfig ?: existing?.config ?: localDescriptor.config
        val nextEnabled = update.isEnabled ?: existing?.isEnabled ?: localDescriptor.isEnabled
        val nextState = PersistedBackofficePluginState(isEnabled = nextEnabled, config = nextConfig)
        overrides[update.pluginId] = nextState
        saveOverrides(overrides)
        return Result.success(mergeLocalDescriptor(localDescriptor, nextState))
    }

    fun registerCustomPlugin(descriptor: BackofficePluginDescriptor): Result<BackofficePluginDescriptor> {
        val cleanId = descriptor.id.trim().lowercase()
        if (!PLUGIN_ID_REGEX.matches(cleanId)) {
            return Result.failure(
                IllegalArgumentException(
                    "Invalid plugin ID '${descriptor.id}'. Use lowercase letters, digits, ':', '.', '_', or '-' (2-64 chars).",
                ),
            )
        }
        if (cleanId in builtInsById || cleanId in bundledLocalsById) {
            return Result.failure(
                IllegalArgumentException("Cannot overwrite built-in or bundled plugin '$cleanId'."),
            )
        }
        val cleanName = descriptor.name.trim()
        if (cleanName.isEmpty()) {
            return Result.failure(IllegalArgumentException("Plugin name is required."))
        }
        val cleanExecutable = descriptor.executable?.trim().orEmpty()
        if (cleanExecutable.isEmpty()) {
            return Result.failure(IllegalArgumentException("Plugin executable (e.g. 'python3') is required."))
        }

        val normalized = descriptor.copy(
            id = cleanId,
            name = cleanName,
            description = descriptor.description.trim(),
            runtime = BackofficePluginRuntime.LOCAL_PLUGIN,
            isBundled = false,
            executable = cleanExecutable,
            arguments = descriptor.arguments.trim(),
            files = emptyList(),
        )

        val current = loadCustomPlugins().filterNot { it.id == cleanId } + normalized
        saveCustomPlugins(current)

        val overrides = loadOverrides().toMutableMap()
        overrides[cleanId] = PersistedBackofficePluginState(
            isEnabled = normalized.isEnabled,
            config = normalized.config,
        )
        saveOverrides(overrides)
        return Result.success(normalized)
    }

    fun removeCustomPlugin(pluginId: String): Result<Unit> {
        val cleanId = pluginId.trim().lowercase()
        if (cleanId in builtInsById || cleanId in bundledLocalsById) {
            return Result.failure(
                IllegalArgumentException("Cannot remove built-in or bundled plugin '$cleanId'."),
            )
        }
        val existing = loadCustomPlugins()
        if (existing.none { it.id == cleanId }) {
            return Result.failure(IllegalArgumentException("Custom plugin '$cleanId' is not registered."))
        }
        saveCustomPlugins(existing.filterNot { it.id == cleanId })

        val overrides = loadOverrides().toMutableMap()
        if (overrides.remove(cleanId) != null) {
            saveOverrides(overrides)
        }
        return Result.success(Unit)
    }

    suspend fun executePlugin(request: BackofficePluginExecutionRequest): Result<BackofficePluginResponse> {
        val overrides = loadOverrides()
        val builtIn = builtInsById[request.pluginId]
        val localDescriptor = if (builtIn == null) {
            bundledLocalsById[request.pluginId]
                ?: loadCustomPlugins().firstOrNull { it.id == request.pluginId }
        } else {
            null
        }

        val descriptor = when {
            builtIn != null -> mergeBuiltInDescriptor(builtIn, overrides[request.pluginId])
            localDescriptor != null -> mergeLocalDescriptor(localDescriptor, overrides[request.pluginId])
            else -> return Result.failure(IllegalArgumentException("Plugin '${request.pluginId}' is not registered."))
        }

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

        val rawPayload = buildJsonObject {
            request.parameters["columns"]?.let { put("columns", it) }
            request.parameters["lineItems"]?.let { put("lineItems", it) }
            request.parameters["event"]?.let { put("event", it) }
        }
        val filteredPayload = filterPayloadByCapabilities(rawPayload, descriptor.capabilities)

        val pluginRequest = BackofficePluginRequest(
            protocolVersion = BackofficePluginProtocol.CURRENT_VERSION,
            pluginId = descriptor.id,
            hook = request.hook,
            config = descriptor.config,
            parameters = request.parameters - setOf("columns", "lineItems", "event"),
            storeName = storeName,
            currency = currency,
            outputPath = request.outputPath,
            payload = filteredPayload,
        )

        val rawResult = if (builtIn != null) {
            Result.success(builtIn.execute(pluginRequest))
        } else {
            val runtime = localPluginRuntime
                ?: return Result.failure(
                    UnsupportedOperationException("Local plugin execution runtime is not configured on this host."),
                )
            runtime.executeLocalPlugin(descriptor, pluginRequest)
        }

        return rawResult.map { response ->
            if (PluginCapability.WRITE_ORDER_METADATA !in descriptor.capabilities) {
                response.copy(trackingUpdates = null, orderNotes = null)
            } else {
                response
            }
        }
    }

    internal fun filterPayloadByCapabilities(
        payload: JsonObject,
        capabilities: Set<PluginCapability>,
    ): JsonObject = buildJsonObject {
        payload["columns"]?.let { put("columns", it) }
        payload["event"]?.let { put("event", it) }
        val items = payload["lineItems"] as? JsonArray
        if (items != null && PluginCapability.READ_SALES_LEDGER in capabilities) {
            val allowCost = PluginCapability.READ_COST_BASIS in capabilities
            val allowPii = PluginCapability.READ_CUSTOMER_PII in capabilities
            put(
                "lineItems",
                buildJsonArray {
                    for (el in items) {
                        val obj = el as? JsonObject ?: continue
                        add(
                            buildJsonObject {
                                for ((k, v) in obj) {
                                    if (!allowCost && k in COST_BASIS_FIELDS) continue
                                    if (!allowPii && k in CUSTOMER_PII_FIELDS) continue
                                    put(k, v)
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    private fun mergeBuiltInDescriptor(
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

    private fun mergeLocalDescriptor(
        base: BackofficePluginDescriptor,
        override: PersistedBackofficePluginState?,
    ): BackofficePluginDescriptor {
        if (override == null) return base
        return base.copy(
            isEnabled = override.isEnabled ?: base.isEnabled,
            config = override.config ?: base.config,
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

    private fun loadCustomPlugins(): List<BackofficePluginDescriptor> {
        val raw = repository.getSetting(BackofficeSettingKeys.BACKOFFICE_CUSTOM_PLUGINS_JSON)
            ?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatchingNonFatal(
            tag = "BackofficePluginRegistry",
            context = "Failed to decode persisted custom BackOffice plugins",
            fallback = emptyList(),
        ) {
            json.decodeFromString(CUSTOM_PLUGINS_SERIALIZER, raw)
        }
    }

    private fun saveCustomPlugins(plugins: List<BackofficePluginDescriptor>) {
        val encoded = json.encodeToString(CUSTOM_PLUGINS_SERIALIZER, plugins)
        repository.setSetting(BackofficeSettingKeys.BACKOFFICE_CUSTOM_PLUGINS_JSON, encoded)
    }

    companion object {
        private val PLUGIN_ID_REGEX = Regex("""^[a-z0-9][a-z0-9:._-]{1,63}$""")

        private val OVERRIDES_SERIALIZER = MapSerializer(
            String.serializer(),
            PersistedBackofficePluginState.serializer(),
        )

        private val CUSTOM_PLUGINS_SERIALIZER = ListSerializer(BackofficePluginDescriptor.serializer())

        private val COST_BASIS_FIELDS = setOf(
            "purchaseCost",
            "grossProfit",
            "marginPercent",
            "marginSchemeVat",
        )

        private val CUSTOMER_PII_FIELDS = setOf(
            "customerName",
            "customerEmail",
            "shippingAddress",
            "buyerName",
            "buyerEmail",
            "buyerPostalAddress",
        )

        fun defaultBuiltInPlugins(): List<BuiltInBackofficePlugin> = listOf(
            SalesLedgerCsvReportPlugin(),
            SalesLedgerHtmlReportPlugin(),
        )
    }
}
