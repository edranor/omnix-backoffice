package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.computeCurrentBackupHealth
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class SettingsStorefrontVaultCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val backupController: DatabaseBackupController?,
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
        val encCfg = repository.loadBackupEncryptionConfig()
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
        repository.setStorefrontVaultEnabled(enabled)
        val health = computeCurrentBackupHealth(repository, backupController)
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
        val controller = backupController ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
        scope.launch {
            val url = (repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl).trim()
            val token = (repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: connectivityState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Configure Storefront URL and Storefront API Key before uploading to Storefront Vault.",
                    isError = true,
                )
                return@launch
            }
            val encCfg = repository.loadBackupEncryptionConfig()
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
            controller.setEncryptionConfig(encCfg)

            state.update { it.copy(isUploadingToVault = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Encrypting backoffice.db locally (.omnixbak) and uploading to Storefront Vault...",
                isError = false,
            )

            val tempVaultPath = PlatformFiles.createTempFile("omnix-vault-manual-", ".omnixbak")
            try {
                val snapRes = controller.createBackup(
                    destinationPath = tempVaultPath,
                    encrypt = true,
                    includeWarehouseDatabases = false,
                )
                if (snapRes.isFailure) {
                    state.update { it.copy(isUploadingToVault = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Failed to encrypt backup for Vault: ${snapRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                    return@launch
                }
                val bytes = PlatformFiles.readBytes(tempVaultPath)
                val sha = sha256Hex(bytes)
                val upRes = apiClient.uploadVaultBackup(
                    baseUrl = url,
                    token = token,
                    encryptedBytes = bytes,
                    sha256Hex = sha,
                    keyFingerprint = encCfg.keyFingerprint,
                )
                if (upRes.isSuccess) {
                    val nowMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
                    repository.recordVaultLastUploadedEpochMs(nowMs)
                    repository.recordExternalEncryptedBackupEpochMs(nowMs)
                    val remoteStatus = apiClient.getVaultStatus(url, token)
                        .getOrWarn("SettingsStorefrontVault", "Failed to refresh vault status after upload")
                    val health = computeCurrentBackupHealth(repository, backupController)
                    state.update {
                        it.copy(
                            isUploadingToVault = false,
                            storefrontVaultLastUploadedEpochMs = nowMs,
                            storefrontVaultRemoteStatus = remoteStatus ?: it.storefrontVaultRemoteStatus,
                            backupHealth = health,
                        )
                    }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Encrypted backup uploaded to Storefront Vault (${bytes.size / 1024} KB • Key ${encCfg.keyFingerprint}).",
                        isError = false,
                    )
                } else {
                    state.update { it.copy(isUploadingToVault = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Storefront Vault upload failed: ${upRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            } finally {
                PlatformFiles.deleteIfExists(tempVaultPath)
            }
        }
    }

    fun restoreFromStorefrontVault(
        url: String = connectivityState.value.storefrontUrl,
        token: String = connectivityState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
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
                feedbackMessage = "Downloading encrypted archive from Storefront Vault...",
                isError = false,
            )
            val tempFilePath = PlatformFiles.createTempFile("omnix-vault-dl-", ".omnixbak")
            val passphraseChars = passphrase.toCharArray()
            try {
                val dlRes = apiClient.downloadLatestVaultBackup(cleanUrl, cleanToken)
                if (dlRes.isFailure) {
                    state.update { it.copy(isRestoringFromVault = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Storefront Vault download failed: ${dlRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                    return@launch
                }
                PlatformFiles.writeBytes(tempFilePath, dlRes.getOrThrow())
                val wasDaemonRunning = connectivityState.value.isDaemonRunning && !repository.isDaemonPaused()
                orchestrator?.stopSyncLoopAndAwait()
                val restoreRes = controller.restoreFromBackup(
                    backupPath = tempFilePath,
                    passphrase = passphraseChars,
                    restoreWarehouseDatabases = false,
                    warehouseRestoreTargetDir = null,
                )
                if (restoreRes.isSuccess) {
                    val stats = restoreRes.getOrThrow()
                    repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
                    repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, cleanToken)
                    val recoveredCfg = stats.recoveredEncryptionConfig
                    if (recoveredCfg != null && repository.loadBackupEncryptionConfig() == null) {
                        repository.saveBackupEncryptionConfig(recoveredCfg)
                        controller.setEncryptionConfig(recoveredCfg)
                    }
                    val activeCfg = repository.loadBackupEncryptionConfig()
                    orchestrator?.reloadLocalMirrors()
                    val backups = controller.listLocalBackups()
                    val health = computeCurrentBackupHealth(repository, backupController)
                    val custCount = runCatchingNonFatal("StorefrontVault", "Count restored customers", stats.customerCount) {
                        repository.countStorefrontCustomers()
                    }
                    val ordCount = runCatchingNonFatal("StorefrontVault", "Count restored orders", stats.orderCount) {
                        repository.countStorefrontOrders()
                    }
                    val assetCount = runCatchingNonFatal("StorefrontVault", "Count restored CMS assets", stats.assetCount) {
                        repository.countCmsAssets()
                    }
                    val hasCfg = runCatchingNonFatal("StorefrontVault", "Check restored config snapshot", false) {
                        repository.getStorefrontConfigSnapshot() != null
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
                    if (wasDaemonRunning && !repository.isDaemonPaused()) {
                        orchestrator?.startSyncLoop(
                            baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                            tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                            intervalMs = (connectivityState.value.syncIntervalSeconds * 1000L),
                        )
                    }
                    onRestored?.invoke()
                } else {
                    if (wasDaemonRunning && !repository.isDaemonPaused()) {
                        orchestrator?.startSyncLoop(
                            baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                            tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                            intervalMs = (connectivityState.value.syncIntervalSeconds * 1000L),
                        )
                    }
                    state.update { it.copy(isRestoringFromVault = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Storefront Vault restore failed: ${restoreRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            } finally {
                passphraseChars.fill('\u0000')
                PlatformFiles.deleteIfExists(tempFilePath)
            }
        }
    }

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) {
        scope.launch {
            val url = (repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl).trim()
            val token = (repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: connectivityState.value.storefrontToken).trim()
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

            val activeOrchestrator = orchestrator ?: StorefrontSyncOrchestrator(
                apiClient = apiClient,
                repository = repository,
                warehouseGateway = warehouseGateway,
                scope = scope,
            )
            val res = activeOrchestrator.restoreStorefrontFromLocalMaster(url, token)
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
