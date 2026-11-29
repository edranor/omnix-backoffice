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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsStorefrontVaultCoordinator(
    private val engine: BackofficeEngine,
    private val backupController: DatabaseBackupController? = null,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupAndVaultState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
) {
    fun setStorefrontVaultEnabled(enabled: Boolean) {
        scope.launch {
            executeSetStorefrontVaultEnabled(enabled)
        }
    }

    suspend fun executeSetStorefrontVaultEnabled(enabled: Boolean) {
        val encCfg = engine.loadBackupEncryptionConfig()
        if (enabled && encCfg == null) {
            state.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.EnableStorefrontVault,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Zero-Knowledge Storefront Vault requires client-side backup encryption. Set up your Recovery Passphrase first.",
                isError = true,
            )
            return
        }
        engine.setStorefrontVaultEnabled(enabled)
        val health = engine.computeDetailedBackupHealth()
        state.update {
            it.copy(
                storefrontVaultEnabled = enabled,
                backupHealth = health,
            )
        }
        feedbackState.value = SettingsFeedbackState(
            feedbackMessage = if (enabled) {
                "Zero-Knowledge Storefront Vault enabled (encrypted client-side before upload)."
            } else {
                "Zero-Knowledge Storefront Vault uploads paused."
            },
            isError = false,
        )
    }

    fun uploadToStorefrontVaultNow() {
        scope.launch {
            val url = (engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl).trim()
            val token = (engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: connectivityState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Configure Storefront URL and Storefront API Key before uploading to Storefront Vault.",
                    isError = true,
                )
                return@launch
            }
            val encCfg = engine.loadBackupEncryptionConfig()
            if (encCfg == null) {
                state.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Storefront Vault unconditionally requires client-side encryption. Set up your Recovery Passphrase first.",
                    isError = true,
                )
                return@launch
            }

            state.update { it.copy(isUploadingToVault = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Encrypting backoffice.db on BackOffice host (.omnixbak) and uploading to Storefront Vault...",
                isError = false,
            )

            val upRes = engine.uploadBackupToStorefrontVault(baseUrl = url, token = token)
            if (upRes.isSuccess) {
                val uploaded = upRes.getOrThrow()
                val health = engine.computeDetailedBackupHealth()
                state.update {
                    it.copy(
                        isUploadingToVault = false,
                        storefrontVaultLastUploadedEpochMs = uploaded.uploadedAtEpochMs,
                        storefrontVaultRemoteStatus = uploaded.remoteStatus ?: it.storefrontVaultRemoteStatus,
                        backupHealth = health,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Encrypted backup uploaded to Storefront Vault (${uploaded.sizeBytes / 1024} KB • Key ${uploaded.keyFingerprint}).",
                    isError = false,
                )
            } else {
                state.update { it.copy(isUploadingToVault = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Storefront Vault upload failed: ${upRes.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun restoreFromStorefrontVault(
        url: String = connectivityState.value.storefrontUrl,
        token: String = connectivityState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) {
        val cleanUrl = url.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || passphrase.isEmpty()) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Storefront URL, Storefront API Key, and Recovery Passphrase are all required to restore from Vault.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isRestoringFromVault = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Downloading encrypted archive from Storefront Vault and restoring on BackOffice host...",
                isError = false,
            )
            val restoreRes = engine.restoreFromStorefrontVault(
                baseUrl = cleanUrl,
                token = cleanToken,
                passphrase = passphrase,
            )
            if (restoreRes.isSuccess) {
                val stats = restoreRes.getOrThrow()
                val activeCfg = engine.loadBackupEncryptionConfig()
                if (activeCfg != null) {
                    backupController?.setEncryptionConfig(activeCfg)
                }
                val backups = runCatchingNonFatal("StorefrontVault", "List daemon backups after vault restore", emptyList()) {
                    engine.listDaemonBackups()
                }
                val health = engine.computeDetailedBackupHealth()
                val custCount = runCatchingNonFatal("StorefrontVault", "Count restored customers", stats.customerCount) {
                    engine.countStorefrontCustomers()
                }
                val ordCount = runCatchingNonFatal("StorefrontVault", "Count restored orders", stats.orderCount) {
                    engine.countStorefrontOrders()
                }
                val assetCount = runCatchingNonFatal("StorefrontVault", "Count restored CMS assets", stats.assetCount) {
                    engine.countCmsAssets()
                }
                val hasCfg = runCatchingNonFatal("StorefrontVault", "Check restored config snapshot", false) {
                    engine.getStorefrontConfigSnapshot() != null
                }
                executeLoadSettings(true)
                state.update {
                    it.copy(
                        isRestoringFromVault = false,
                        localBackups = backups,
                        backupHealth = health,
                        isBackupEncryptionConfigured = activeCfg != null,
                        backupKeyFingerprint = activeCfg?.keyFingerprint,
                        mirroredCustomerCount = custCount,
                        mirroredOrderCount = ordCount,
                        mirroredCmsAssetCount = assetCount,
                        hasStorefrontConfigSnapshot = hasCfg,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Restored from Storefront Vault! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).",
                    isError = false,
                )
                onRestored?.invoke()
            } else {
                state.update { it.copy(isRestoringFromVault = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Storefront Vault restore failed: ${restoreRes.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) {
        scope.launch {
            val url = (engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl).trim()
            val token = (engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: connectivityState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Configure Storefront URL and Storefront API Key before rebuilding Storefront.",
                    isError = true,
                )
                return@launch
            }

            state.update { it.copy(isRebuildingStorefront = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Rebuilding remote Storefront from BackOffice master database...",
                isError = false,
            )

            val res = engine.restoreStorefrontFromLocalMaster(url, token)
            if (res.isSuccess) {
                val s = res.getOrThrow()
                val warnNote = if (s.warnings.isNotEmpty()) {
                    " Warnings: ${s.warnings.joinToString("; ")}"
                } else ""
                state.update { it.copy(isRebuildingStorefront = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = buildString {
                        append("Storefront rebuild complete: ")
                        append(if (s.configRestored) "CMS config restored, " else "")
                        append("${s.cmsAssetsUploaded} CMS image(s) uploaded, ")
                        append("${s.pluginsRestored} plugin(s) restored, ")
                        append("${s.listingsQueued} listing(s) pushed, ")
                        append("${s.customersRestored} customer(s) (${s.addressesRestored} addresses), ")
                        append("${s.ordersRestored} order(s).$warnNote")
                    },
                    isError = s.warnings.isNotEmpty(),
                )
                onRebuilt?.invoke()
            } else {
                state.update { it.copy(isRebuildingStorefront = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Storefront rebuild failed: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }
}
