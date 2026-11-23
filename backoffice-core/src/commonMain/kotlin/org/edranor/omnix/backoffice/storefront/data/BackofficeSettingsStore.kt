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
import org.edranor.omnix.backoffice.platform.BackofficeSecretVault
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Focused store for typed BackOffice settings, encrypted secret settings, email templates,
 * shipping rate options, and backup encryption configuration.
 */
internal class BackofficeSettingsStore(
    private val db: BackofficeDatabase,
    private val json: Json,
    private val withWriteLock: (() -> Unit) -> Unit,
    private val transaction: (() -> Unit) -> Unit,
) {
    private val queries = db.backofficeDatabaseQueries

    fun migratePlaintextSecretSettings() {
        db.transaction {
            for (secretKey in BackofficeSecretVault.SECRET_SETTING_KEYS) {
                val stored = queries.getSetting(secretKey).executeAsOneOrNull() ?: continue
                if (stored.isEmpty()) continue
                if (!stored.startsWith("enc:bo1:")) {
                    val encrypted = BackofficeSecretVault.encryptSettingValue(db, secretKey, stored)
                    queries.setSetting(secretKey, encrypted)
                } else {
                    val res = BackofficeSecretVault.decryptSettingValue(db, secretKey, stored)
                    if (res != null && res.needsRewrap && res.plaintext.isNotEmpty()) {
                        queries.setSetting(secretKey, BackofficeSecretVault.encryptSettingValue(db, secretKey, res.plaintext))
                    }
                }
            }
        }
    }

    fun readDecryptedSetting(key: String): String? {
        val stored = queries.getSetting(key).executeAsOneOrNull() ?: return null
        if (!BackofficeSecretVault.isSecretSettingKey(key)) return stored
        val res = BackofficeSecretVault.decryptSettingValue(db, key, stored) ?: return null
        if (res.needsRewrap && res.plaintext.isNotEmpty()) {
            withWriteLock {
                try {
                    queries.setSetting(key, BackofficeSecretVault.encryptSettingValue(db, key, res.plaintext))
                } catch (e: Exception) {
                    BackofficeLogger.warn("BackofficeRepository", "Failed to rewrap secret setting '$key': ${e.message}", e)
                }
            }
        }
        return res.plaintext
    }

    fun getRawSetting(key: String): String? = readDecryptedSetting(key)?.trim()

    fun getSetting(key: String): String? {
        val stored = readDecryptedSetting(key) ?: return null
        if (key == BackofficeSettingKeys.SMTP_PASS || key.endsWith("_json")) {
            return stored
        }
        val raw = stored.trim()
        if (key in setOf(BackofficeSettingKeys.STOREFRONT_TOKEN, BackofficeSettingKeys.PULSE_API_KEY, BackofficeSettingKeys.LOCAL_IPC_TOKEN)) {
            return raw
        }
        return if (raw.length >= 2 && ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith("\"") && raw.endsWith("\"")))) {
            raw.substring(1, raw.length - 1).trim()
        } else {
            raw
        }
    }

    fun getStringSetting(key: String, default: String = ""): String =
        getSetting(key)?.takeIf { it.isNotBlank() } ?: default

    fun getIntSetting(key: String, default: Int): Int =
        getSetting(key)?.trim('\'', '"', ' ')?.toIntOrNull() ?: default

    fun getDoubleSetting(key: String, default: Double): Double =
        getSetting(key)?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: default

    fun getBooleanSetting(key: String, default: Boolean): Boolean =
        getSetting(key)?.trim('\'', '"', ' ')?.lowercase()?.toBooleanStrictOrNull() ?: default

    fun setSetting(key: String, value: String) {
        withWriteLock {
            val storedValue = if (BackofficeSecretVault.isSecretSettingKey(key) && value.isNotEmpty()) {
                BackofficeSecretVault.encryptSettingValue(db, key, value)
            } else {
                value
            }
            queries.setSetting(key, storedValue)
        }
    }

    fun getMinimumBundleValue(): Double =
        getDoubleSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, 5.00).coerceAtLeast(0.0)

    fun setMinimumBundleValue(value: Double) {
        setSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, value.coerceAtLeast(0.0).toString())
    }

    fun loadEmailTemplatesConfig(): EmailTemplatesConfig {
        val defaults = MerchantDefaults.EMAIL_TEMPLATES
        return EmailTemplatesConfig(
            dispatchedSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_SUBJECT) ?: defaults.dispatchedSubject,
            dispatchedBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_BODY) ?: defaults.dispatchedBody,
            invoiceSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_SUBJECT) ?: defaults.invoiceSubject,
            invoiceBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_BODY) ?: defaults.invoiceBody,
            paymentSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_SUBJECT) ?: defaults.paymentSubject,
            paymentBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_BODY) ?: defaults.paymentBody,
            enquiryReplySubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_SUBJECT) ?: defaults.enquiryReplySubject,
            enquiryReplyBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_BODY) ?: defaults.enquiryReplyBody,
        )
    }

    fun saveEmailTemplatesConfig(templates: EmailTemplatesConfig) {
        transaction {
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_SUBJECT, templates.dispatchedSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_BODY, templates.dispatchedBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_SUBJECT, templates.invoiceSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_BODY, templates.invoiceBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_SUBJECT, templates.paymentSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_BODY, templates.paymentBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_SUBJECT, templates.enquiryReplySubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_BODY, templates.enquiryReplyBody)
        }
    }

    fun isDaemonPaused(): Boolean =
        getBooleanSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, false)

    fun isDaemonServiceActive(): Boolean = !isDaemonPaused()

    fun getShippingRateOptions(): List<ShippingRateOption> {
        val raw = getSetting(BackofficeSettingKeys.SHIPPING_RATE_OPTIONS_JSON)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatchingNonFatal("BackofficeRepository", "Decode shipping_rate_options_json", emptyList()) {
                json.decodeFromString(ListSerializer(ShippingRateOption.serializer()), raw)
            }
            if (parsed.isNotEmpty()) return parsed
        }
        return ShippingRateConfig.defaultShippingRateOptions()
    }

    fun setShippingRateOptions(options: List<ShippingRateOption>) {
        val encoded = json.encodeToString(ListSerializer(ShippingRateOption.serializer()), options)
        setSetting(BackofficeSettingKeys.SHIPPING_RATE_OPTIONS_JSON, encoded)
    }

    fun loadBackupEncryptionConfig(): BackupEncryptionConfig? {
        val pub = getSetting(BackofficeSettingKeys.BACKUP_PUBLIC_KEY)?.takeIf { it.isNotBlank() } ?: return null
        val wrapped = getSetting(BackofficeSettingKeys.BACKUP_PRIVKEY_WRAPPED)?.takeIf { it.isNotBlank() } ?: return null
        val salt = getSetting(BackofficeSettingKeys.BACKUP_KDF_SALT)?.takeIf { it.isNotBlank() } ?: return null
        val iterations = getSetting(BackofficeSettingKeys.BACKUP_KDF_ITERATIONS)?.toIntOrNull()?.coerceAtLeast(100_000) ?: 600_000
        val fingerprint = getSetting(BackofficeSettingKeys.BACKUP_KEY_FINGERPRINT)?.takeIf { it.isNotBlank() } ?: "UNKNOWN"
        val encryptLocal = getSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL)?.toBooleanStrictOrNull() ?: false
        return BackupEncryptionConfig(
            publicKeyBase64 = pub,
            wrappedPrivateKeyBase64 = wrapped,
            kdfSaltBase64 = salt,
            kdfIterations = iterations,
            keyFingerprint = fingerprint,
            encryptLocalSnapshots = encryptLocal,
        )
    }

    fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) {
        transaction {
            queries.setSetting(BackofficeSettingKeys.BACKUP_PUBLIC_KEY, config.publicKeyBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_PRIVKEY_WRAPPED, config.wrappedPrivateKeyBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_KDF_SALT, config.kdfSaltBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_KDF_ITERATIONS, config.kdfIterations.toString())
            queries.setSetting(BackofficeSettingKeys.BACKUP_KEY_FINGERPRINT, config.keyFingerprint)
            queries.setSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL, config.encryptLocalSnapshots.toString())
        }
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL, enabled.toString())
    }

    fun isBackupIncludeWarehouseEnabled(): Boolean =
        getSetting(BackofficeSettingKeys.BACKUP_INCLUDE_WAREHOUSE_DB)?.toBooleanStrictOrNull() ?: false

    fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.BACKUP_INCLUDE_WAREHOUSE_DB, enabled.toString())
    }

    fun isStorefrontVaultEnabled(): Boolean =
        getSetting(BackofficeSettingKeys.STOREFRONT_VAULT_ENABLED)?.toBooleanStrictOrNull() ?: false

    fun setStorefrontVaultEnabled(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.STOREFRONT_VAULT_ENABLED, enabled.toString())
    }

    fun getLastExternalEncryptedBackupEpochMs(): Long? =
        getSetting(BackofficeSettingKeys.LAST_OFFPC_ENCRYPTED_BACKUP_MS)?.toLongOrNull()?.takeIf { it > 0L }

    fun recordExternalEncryptedBackupEpochMs(epochMs: Long = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()) {
        setSetting(BackofficeSettingKeys.LAST_OFFPC_ENCRYPTED_BACKUP_MS, epochMs.toString())
    }

    fun getVaultLastUploadedEpochMs(): Long? =
        getSetting(BackofficeSettingKeys.STOREFRONT_VAULT_LAST_UPLOADED_MS)?.toLongOrNull()?.takeIf { it > 0L }

    fun recordVaultLastUploadedEpochMs(epochMs: Long = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()) {
        setSetting(BackofficeSettingKeys.STOREFRONT_VAULT_LAST_UPLOADED_MS, epochMs.toString())
    }
}
