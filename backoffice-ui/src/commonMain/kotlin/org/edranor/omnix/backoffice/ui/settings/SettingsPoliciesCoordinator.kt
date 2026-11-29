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

package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.updateStorefrontConfigSnapshot
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsPoliciesCoordinator(
    private val engine: BackofficeEngine,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PoliciesAndPluginsState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
) {
    fun loadPlugins() {
        scope.launch {
            val cached = runCatchingNonFatal("SettingsPolicies", "Load cached plugins snapshot", emptyList()) {
                engine.getPluginsSnapshot()
            }
            if (cached.isNotEmpty()) {
                state.update { it.copy(plugins = cached) }
            }
            val url = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isNotBlank() && token.isNotBlank()) {
                state.update { it.copy(isLoadingPlugins = true) }
                val pluginsRes = engine.getRemotePlugins(url, token)
                val remotePlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to load plugins")
                if (remotePlugins != null) {
                    engine.savePluginsSnapshot(remotePlugins)
                }
                state.update {
                    it.copy(
                        isLoadingPlugins = false,
                        plugins = remotePlugins ?: it.plugins,
                    )
                }
            }
        }
    }

    fun activatePlugin(pluginId: String) {
        scope.launch {
            val url = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            state.update { it.copy(isSavingPlugin = true) }
            val res = engine.updateRemotePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    isEnabled = true,
                    isDefault = true,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = engine.getRemotePlugins(url, token)
                val updatedPlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to refresh plugins after activation")
                if (updatedPlugins != null) {
                    engine.savePluginsSnapshot(updatedPlugins)
                }
                state.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = updatedPlugins ?: it.plugins,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Active plugin switched to ${res.getOrThrow().name}.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingPlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to switch plugin: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun updatePluginConfiguration(
        pluginId: String,
        config: JsonObject,
    ) {
        scope.launch {
            val url = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            state.update { it.copy(isSavingPlugin = true) }
            val res = engine.updateRemotePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    config = config,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = engine.getRemotePlugins(url, token)
                val updatedPlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to refresh plugins after config save")
                if (updatedPlugins != null) {
                    engine.savePluginsSnapshot(updatedPlugins)
                }
                state.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = updatedPlugins ?: it.plugins,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Saved configuration for ${res.getOrThrow().name}.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingPlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to save plugin configuration: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun loadBackofficePlugins() {
        scope.launch {
            state.update { it.copy(isLoadingBackofficePlugins = true) }
            val loaded = runCatchingNonFatal("SettingsPolicies", "Load BackOffice plugins", emptyList()) {
                engine.getBackofficePlugins()
            }
            val exportDir = engine.getSetting(BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR).orEmpty()
            state.update {
                it.copy(
                    isLoadingBackofficePlugins = false,
                    backofficePlugins = loaded,
                    defaultReportExportDir = exportDir,
                )
            }
        }
    }

    fun setBackofficePluginEnabled(pluginId: String, enabled: Boolean) {
        scope.launch {
            state.update { it.copy(isSavingBackofficePlugin = true) }
            val res = engine.saveBackofficePluginConfig(
                BackofficePluginConfigUpdate(pluginId = pluginId, isEnabled = enabled),
            )
            if (res.isSuccess) {
                val updated = res.getOrThrow()
                val refreshed = runCatchingNonFatal("SettingsPolicies", "Refresh BackOffice plugins", emptyList()) {
                    engine.getBackofficePlugins()
                }
                state.update {
                    it.copy(
                        isSavingBackofficePlugin = false,
                        backofficePlugins = refreshed.ifEmpty { it.backofficePlugins },
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "${updated.name} ${if (enabled) "enabled" else "disabled"}.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingBackofficePlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to update plugin: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun updateBackofficePluginConfiguration(pluginId: String, config: JsonObject) {
        scope.launch {
            state.update { it.copy(isSavingBackofficePlugin = true) }
            val res = engine.saveBackofficePluginConfig(
                BackofficePluginConfigUpdate(pluginId = pluginId, config = config),
            )
            if (res.isSuccess) {
                val updated = res.getOrThrow()
                val refreshed = runCatchingNonFatal("SettingsPolicies", "Refresh BackOffice plugins after save", emptyList()) {
                    engine.getBackofficePlugins()
                }
                state.update {
                    it.copy(
                        isSavingBackofficePlugin = false,
                        backofficePlugins = refreshed.ifEmpty { it.backofficePlugins },
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Saved configuration for ${updated.name}.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingBackofficePlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to save plugin configuration: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun saveDefaultReportExportDir(directory: String) {
        scope.launch {
            val clean = directory.trim()
            engine.setSetting(BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR, clean)
            state.update { it.copy(defaultReportExportDir = clean) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (clean.isBlank()) {
                    "Default report export folder reset to ~/Documents/Omnix/Reports."
                } else {
                    "Default report export folder saved: $clean"
                },
                isError = false,
            )
        }
    }

    fun registerCustomBackofficePlugin(descriptor: BackofficePluginDescriptor) {
        scope.launch {
            state.update { it.copy(isSavingBackofficePlugin = true) }
            val res = engine.registerCustomBackofficePlugin(descriptor)
            if (res.isSuccess) {
                val created = res.getOrThrow()
                val refreshed = runCatchingNonFatal("SettingsPolicies", "Refresh BackOffice plugins after register", emptyList()) {
                    engine.getBackofficePlugins()
                }
                state.update {
                    it.copy(
                        isSavingBackofficePlugin = false,
                        backofficePlugins = refreshed.ifEmpty { it.backofficePlugins },
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Added custom plugin '${created.name}'.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingBackofficePlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to add custom plugin: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun removeCustomBackofficePlugin(pluginId: String) {
        scope.launch {
            state.update { it.copy(isSavingBackofficePlugin = true) }
            val res = engine.removeCustomBackofficePlugin(pluginId)
            if (res.isSuccess) {
                val refreshed = runCatchingNonFatal("SettingsPolicies", "Refresh BackOffice plugins after remove", emptyList()) {
                    engine.getBackofficePlugins()
                }
                state.update {
                    it.copy(
                        isSavingBackofficePlugin = false,
                        backofficePlugins = refreshed,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Removed custom plugin '$pluginId'.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isSavingBackofficePlugin = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to remove custom plugin: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun toggleAllowZeroPriceItems(allow: Boolean) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, allow.toString())
            state.update { it.copy(allowZeroPriceItems = allow) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (allow) "Zero-price listings permitted." else "Zero-price listings prohibited.",
                isError = false,
            )
        }
    }

    fun setShowSoldListingsTab(enabled: Boolean) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, enabled.toString())
            state.update { it.copy(showSoldListingsTab = enabled) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (enabled) "Sold & Archive tab enabled in Listings Manager." else "Sold & Archive tab hidden in Listings Manager.",
                isError = false,
            )
        }
    }

    fun setListingsArchiveWindow(window: String) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, window)
            val label = when (window) {
                "30" -> "30 Days"
                "60" -> "60 Days"
                "90" -> "90 Days"
                "365" -> "1 Year"
                else -> "All Time"
            }
            state.update { it.copy(listingsArchiveWindow = window) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Archive retention window set to $label.",
                isError = false,
            )
        }
    }

    fun updateThresholdSettings(minBundleValue: Double) {
        scope.launch {
            val cleanBundle = minBundleValue.coerceAtLeast(0.0)
            engine.setSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, cleanBundle.toString())
            state.update { it.copy(minimumBundleValue = cleanBundle) }
        }
    }

    suspend fun syncMinimumBundleValueToStorefront(
        url: String,
        token: String,
        cleanBundle: Double,
    ) {
        val localUpdated = engine.updateStorefrontConfigSnapshot { cfg ->
            val currentShipping = cfg.shippingRates ?: ShippingRateConfig()
            cfg.copy(shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle))
        }
        if (url.isBlank() || token.isBlank()) {
            engine.setStorefrontConfigDirty(true)
            return
        }
        val payloadToPush = if (engine.isStorefrontConfigDirty()) {
            localUpdated
        } else {
            val remote = engine.getStorefrontConfig(url, token)
                .getOrWarn("SettingsPolicies", "Failed to fetch remote storefront config before bundle sync")
            if (remote != null) {
                val currentShipping = remote.shippingRates ?: ShippingRateConfig()
                remote.copy(shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle))
            } else {
                localUpdated
            }
        }
        val updRes = engine.updateStorefrontConfig(url, token, payloadToPush)
        if (updRes.isSuccess) {
            engine.saveStorefrontConfigSnapshot(updRes.getOrThrow())
            engine.setStorefrontConfigDirty(false)
        } else {
            engine.setStorefrontConfigDirty(true)
        }
    }

    fun savePublishingPolicies(
        minimumBundleValue: Double,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            engine.setMinimumBundleValue(cleanBundle)
            state.update { it.copy(minimumBundleValue = cleanBundle) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Storefront policies saved successfully.",
                isError = false,
            )
            val url = connectivityState.value.storefrontUrl.trim()
            val token = connectivityState.value.storefrontToken.trim()
            syncMinimumBundleValueToStorefront(url, token, cleanBundle)
            onSaved?.invoke()
        }
    }
}
