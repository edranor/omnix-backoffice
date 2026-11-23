package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsPoliciesCoordinator(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PoliciesAndPluginsState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
) {
    fun loadPlugins() {
        scope.launch {
            val cached = runCatchingNonFatal("SettingsPolicies", "Load cached plugins snapshot", emptyList()) {
                repository.getPluginsSnapshot()
            }
            if (cached.isNotEmpty()) {
                state.update { it.copy(plugins = cached) }
            }
            val url = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isNotBlank() && token.isNotBlank()) {
                state.update { it.copy(isLoadingPlugins = true) }
                val pluginsRes = apiClient.getPlugins(url, token)
                val remotePlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to load plugins")
                if (remotePlugins != null) {
                    repository.savePluginsSnapshot(remotePlugins)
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
            val url = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            state.update { it.copy(isSavingPlugin = true) }
            val res = apiClient.updatePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    isEnabled = true,
                    isDefault = true,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = apiClient.getPlugins(url, token)
                val updatedPlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to refresh plugins after activation")
                if (updatedPlugins != null) {
                    repository.savePluginsSnapshot(updatedPlugins)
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
            val url = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            state.update { it.copy(isSavingPlugin = true) }
            val res = apiClient.updatePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    config = config,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = apiClient.getPlugins(url, token)
                val updatedPlugins = pluginsRes.getOrWarn("SettingsPolicies", "Failed to refresh plugins after config save")
                if (updatedPlugins != null) {
                    repository.savePluginsSnapshot(updatedPlugins)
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

    fun toggleAllowZeroPriceItems(allow: Boolean) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, allow.toString())
            state.update { it.copy(allowZeroPriceItems = allow) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (allow) "Zero-price listings permitted." else "Zero-price listings prohibited.",
                isError = false,
            )
        }
    }

    fun setShowSoldListingsTab(enabled: Boolean) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, enabled.toString())
            state.update { it.copy(showSoldListingsTab = enabled) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (enabled) "Sold & Archive tab enabled in Listings Manager." else "Sold & Archive tab hidden in Listings Manager.",
                isError = false,
            )
        }
    }

    fun setListingsArchiveWindow(window: String) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, window)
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
            repository.setSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, cleanBundle.toString())
            state.update { it.copy(minimumBundleValue = cleanBundle) }
        }
    }

    suspend fun syncMinimumBundleValueToStorefront(
        url: String,
        token: String,
        cleanBundle: Double,
    ) {
        val localUpdated = repository.updateStorefrontConfigSnapshot { cfg ->
            val currentShipping = cfg.shippingRates ?: ShippingRateConfig()
            cfg.copy(shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle))
        }
        if (url.isBlank() || token.isBlank()) {
            repository.setStorefrontConfigDirty(true)
            return
        }
        val payloadToPush = if (repository.isStorefrontConfigDirty()) {
            localUpdated
        } else {
            val remote = apiClient.getStorefrontConfig(url, token)
                .getOrWarn("SettingsPolicies", "Failed to fetch remote storefront config before bundle sync")
            if (remote != null) {
                val currentShipping = remote.shippingRates ?: ShippingRateConfig()
                remote.copy(shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle))
            } else {
                localUpdated
            }
        }
        val updRes = apiClient.updateStorefrontConfig(url, token, payloadToPush)
        if (updRes.isSuccess) {
            repository.saveStorefrontConfigSnapshot(updRes.getOrThrow())
            repository.setStorefrontConfigDirty(false)
        } else {
            repository.setStorefrontConfigDirty(true)
        }
    }

    fun savePublishingPolicies(
        minimumBundleValue: Double,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            repository.setMinimumBundleValue(cleanBundle)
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
