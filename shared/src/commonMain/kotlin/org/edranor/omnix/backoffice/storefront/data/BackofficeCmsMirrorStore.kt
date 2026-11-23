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

package org.edranor.omnix.backoffice.storefront.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_cms_asset
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Focused store for Storefront CMS config snapshots, plugin state snapshots, and binary CMS assets.
 */
internal class BackofficeCmsMirrorStore(
    db: BackofficeDatabase,
    private val json: Json,
    private val settingsStore: BackofficeSettingsStore,
    private val withWriteLock: (() -> Unit) -> Unit,
) {
    private val queries = db.backofficeDatabaseQueries

    fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {
        val encoded = json.encodeToString(StorefrontConfigPayload.serializer(), payload)
        settingsStore.setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, encoded)
    }

    fun hasStorefrontConfigSnapshot(): Boolean {
        return runCatchingNonFatal("BackofficeRepository", "Check storefront_config_json presence", false) {
            !queries.getSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON).executeAsOneOrNull().isNullOrBlank()
        }
    }

    fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? {
        val raw = settingsStore.getRawSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON)
        if (raw.isNullOrBlank()) return null
        return runCatchingNonFatal("BackofficeRepository", "Decode storefront_config_json snapshot", null) {
            json.decodeFromString(StorefrontConfigPayload.serializer(), raw)
        }
    }

    fun buildBaselineConfigSnapshot(): StorefrontConfigPayload =
        StorefrontConfigPayload(
            branding = StorefrontBranding(
                storeName = settingsStore.getStringSetting(BackofficeSettingKeys.STOREFRONT_NAME, MerchantDefaults.STORE_NAME),
                tagline = settingsStore.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE) ?: MerchantDefaults.STORE_TAGLINE,
                publicUrl = settingsStore.getSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL)?.ifBlank { null },
                logoImageHash = settingsStore.getSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH)?.ifBlank { null },
                heroBannerImageHash = settingsStore.getSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH)?.ifBlank { null },
                themePreset = settingsStore.getStringSetting(BackofficeSettingKeys.STOREFRONT_THEME, "OMNIX_CLASSIC"),
                accentColorHex = settingsStore.getStringSetting(BackofficeSettingKeys.STOREFRONT_ACCENT, "#041E49"),
            ),
            contactPage = StorefrontContactPage(),
            termsPage = StorefrontTermsPage(),
            shippingRates = ShippingRateConfig(
                options = settingsStore.getShippingRateOptions(),
                ukRate = settingsStore.getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_UK, 1.25),
                europeRate = settingsStore.getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE, 4.00),
                restOfWorldRate = settingsStore.getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW, 6.00),
                minimumBundleValue = settingsStore.getMinimumBundleValue(),
            ),
            emailTemplates = settingsStore.loadEmailTemplatesConfig(),
        )

    fun savePluginsSnapshot(plugins: List<PluginStateDto>) {
        val encoded = json.encodeToString(ListSerializer(PluginStateDto.serializer()), plugins)
        settingsStore.setSetting(BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON, encoded)
    }

    fun getPluginsSnapshot(): List<PluginStateDto> {
        val raw = settingsStore.getRawSetting(BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatchingNonFatal("BackofficeRepository", "Decode storefront_plugins_json snapshot", emptyList()) {
            json.decodeFromString(ListSerializer(PluginStateDto.serializer()), raw)
        }
    }

    fun isStorefrontConfigDirty(): Boolean =
        settingsStore.getBooleanSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_DIRTY, false)

    fun setStorefrontConfigDirty(dirty: Boolean) {
        settingsStore.setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_DIRTY, if (dirty) "true" else "false")
    }

    fun saveCmsAsset(
        hash: String,
        contentType: String = "image/jpeg",
        data: ByteArray,
        updatedAt: Long = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis(),
    ) {
        withWriteLock {
            queries.upsertStorefrontCmsAsset(
                hash = hash,
                content_type = contentType,
                data = data,
                updated_at = updatedAt,
            )
        }
    }

    fun getCmsAsset(hash: String): Storefront_cms_asset? =
        queries.getStorefrontCmsAsset(hash).executeAsOneOrNull()

    fun getCmsAssetBytes(hash: String): ByteArray? =
        queries.getStorefrontCmsAsset(hash).executeAsOneOrNull()?.data_

    fun listCmsAssets(): List<Storefront_cms_asset> =
        queries.listStorefrontCmsAssets().executeAsList()

    fun listCmsAssetHashes(): List<String> =
        queries.listStorefrontCmsAssetHashes().executeAsList()

    fun countCmsAssets(): Long =
        queries.countStorefrontCmsAssets().executeAsOne()
}
