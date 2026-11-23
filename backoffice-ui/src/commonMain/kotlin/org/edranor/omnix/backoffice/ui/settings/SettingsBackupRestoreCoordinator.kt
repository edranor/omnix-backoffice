package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.computeCurrentBackupHealth
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Handles quick local safety snapshots, backup inspection, and live transactional
 * database restore orchestration for [SettingsBackupVaultCoordinator].
 */
internal class SettingsBackupRestoreCoordinator(
    private val repository: BackofficeRepository,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val backupController: DatabaseBackupController?,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupAndVaultState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
) {
    fun createQuickLocalSnapshot() {
        val controller = backupController ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isBackingUpDatabase = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Creating local snapshot in ${controller.autoBackupDirectoryPath}...",
                isError = false,
            )
            val res = controller.createSafetySnapshot("backoffice-manual")
            val backups = controller.listLocalBackups()
            val health = computeCurrentBackupHealth(repository, backupController)
            if (res.isSuccess) {
                val info = res.getOrThrow()
                state.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Snapshot created: ${info.fileName} (${info.sizeBytes / 1024} KB).",
                    isError = false,
                )
            } else {
                state.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Snapshot creation failed: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun prepareRestoreBackup(backupPath: String) {
        val controller = backupController ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isInspectingRestoreBackup = true) }
            val valRes = controller.validateBackupFile(backupPath)
            if (valRes.isSuccess) {
                val validation = valRes.getOrThrow()
                if (validation.isValid) {
                    state.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            pendingRestoreInspection = PendingRestoreInspection(
                                backupPath = backupPath,
                                validation = validation,
                            ),
                        )
                    }
                } else {
                    state.update { it.copy(isInspectingRestoreBackup = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Invalid backup file: ${validation.message}",
                        isError = true,
                    )
                }
            } else {
                state.update { it.copy(isInspectingRestoreBackup = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Could not read backup file: ${valRes.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun dismissPendingRestore() {
        state.update { it.copy(pendingRestoreInspection = null) }
    }

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isRestoringDatabase = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Validating & restoring backoffice.db from backup (safety snapshot will be created first)...",
                isError = false,
            )
            val wasDaemonRunning = connectivityState.value.isDaemonRunning && !repository.isDaemonPaused()
            orchestrator?.stopSyncLoopAndAwait()
            val passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
            val res = try {
                controller.restoreFromBackup(
                    backupPath = backupPath,
                    passphrase = passphraseChars,
                    restoreWarehouseDatabases = restoreWarehouseDatabases,
                    warehouseRestoreTargetDir = warehouseRestoreTargetDir,
                )
            } finally {
                passphraseChars?.fill('\u0000')
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                val recoveredCfg = stats.recoveredEncryptionConfig
                if (recoveredCfg != null && repository.loadBackupEncryptionConfig() == null) {
                    repository.saveBackupEncryptionConfig(recoveredCfg)
                    controller.setEncryptionConfig(recoveredCfg)
                }
                val activeCfg = repository.loadBackupEncryptionConfig()
                orchestrator?.reloadLocalMirrors()
                val backups = controller.listLocalBackups()
                val health = computeCurrentBackupHealth(repository, backupController)
                val custCount = runCatchingNonFatal("BackupVault", "Count restored customers", stats.customerCount) {
                    repository.countStorefrontCustomers()
                }
                val ordCount = runCatchingNonFatal("BackupVault", "Count restored orders", stats.orderCount) {
                    repository.countStorefrontOrders()
                }
                val assetCount = runCatchingNonFatal("BackupVault", "Count restored CMS assets", stats.assetCount) {
                    repository.countCmsAssets()
                }
                val hasCfg = runCatchingNonFatal("BackupVault", "Check restored config snapshot", false) {
                    repository.getStorefrontConfigSnapshot() != null
                }
                val whNote = if (stats.restoredWarehouseFiles.isNotEmpty()) {
                    " Restored ${stats.restoredWarehouseFiles.size} Omnix warehouse DB(s)."
                } else ""
                executeLoadSettings(true)
                state.update {
                    it.copy(
                        isRestoringDatabase = false,
                        pendingRestoreInspection = null,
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
                    feedbackMessage = "Database restored! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).$whNote Safety snapshot captured.",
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
                val backups = runCatchingNonFatal("BackupVault", "List local backups after failed restore", emptyList()) {
                    controller.listLocalBackups()
                }
                state.update {
                    it.copy(
                        isRestoringDatabase = false,
                        localBackups = backups,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Database restore failed: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }
}
