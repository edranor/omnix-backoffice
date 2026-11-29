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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Handles quick safety snapshots, backup inspection, and live transactional
 * database restore orchestration for [SettingsBackupVaultCoordinator].
 *
 * Works both on the daemon host and on remote thin clients via byte-based
 * upload RPC (for client-picked files) or daemon-snapshot RPC (for daemon-listed snapshots).
 */
internal class SettingsBackupRestoreCoordinator(
    private val engine: BackofficeEngine,
    private val backupController: DatabaseBackupController? = null,
    private val capabilities: ClientCapabilities = ClientCapabilities(),
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupAndVaultState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
) {
    fun createQuickLocalSnapshot() {
        scope.launch {
            state.update { it.copy(isBackingUpDatabase = true) }
            val dirHint = state.value.autoBackupDirPath.ifBlank {
                backupController?.autoBackupDirectoryPath.orEmpty()
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (dirHint.isNotBlank()) {
                    "Creating snapshot in $dirHint..."
                } else {
                    "Creating snapshot on BackOffice host..."
                },
                isError = false,
            )
            val res = engine.createSafetySnapshot("backoffice-manual")
            val backups = runCatchingNonFatal("BackupVault", "List daemon backups after snapshot", emptyList()) {
                engine.listDaemonBackups()
            }
            val health = engine.computeDetailedBackupHealth()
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

    fun prepareRestoreBackup(
        backupPath: String,
        isDaemonHostedSnapshot: Boolean = false,
    ) {
        scope.launch {
            state.update { it.copy(isInspectingRestoreBackup = true) }
            val valRes = try {
                if (isDaemonHostedSnapshot) {
                    engine.validateDaemonBackup(backupPath)
                } else {
                    if (!PlatformFiles.exists(backupPath) || !PlatformFiles.isFile(backupPath)) {
                        Result.failure(IllegalArgumentException("Selected backup file not found: $backupPath"))
                    } else {
                        val fileName = backupPath.substringAfterLast('/').substringAfterLast('\\')
                        val bytes = PlatformFiles.readBytes(backupPath)
                        engine.validateBackupBytes(fileName = fileName, bytes = bytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (valRes.isSuccess) {
                val validation = valRes.getOrThrow()
                if (validation.isValid) {
                    state.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            pendingRestoreInspection = PendingRestoreInspection(
                                backupPath = backupPath,
                                validation = validation,
                                isDaemonHostedSnapshot = isDaemonHostedSnapshot,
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
        isDaemonHostedSnapshot: Boolean = false,
        onRestored: (() -> Unit)? = null,
    ) {
        scope.launch {
            state.update { it.copy(isRestoringDatabase = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Validating & restoring backoffice.db from backup (safety snapshot will be created first)...",
                isError = false,
            )
            val res = try {
                if (isDaemonHostedSnapshot) {
                    engine.restoreFromDaemonBackup(
                        backupPath = backupPath,
                        passphrase = passphrase,
                        restoreWarehouseDatabases = restoreWarehouseDatabases,
                        warehouseRestoreTargetDir = warehouseRestoreTargetDir,
                    )
                } else {
                    if (!PlatformFiles.exists(backupPath) || !PlatformFiles.isFile(backupPath)) {
                        Result.failure(IllegalArgumentException("Selected backup file not found: $backupPath"))
                    } else {
                        val fileName = backupPath.substringAfterLast('/').substringAfterLast('\\')
                        val bytes = PlatformFiles.readBytes(backupPath)
                        engine.restoreFromBackupBytes(
                            fileName = fileName,
                            bytes = bytes,
                            passphrase = passphrase,
                            restoreWarehouseDatabases = restoreWarehouseDatabases,
                            warehouseRestoreTargetDir = warehouseRestoreTargetDir,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                val activeCfg = engine.loadBackupEncryptionConfig()
                if (activeCfg != null) {
                    backupController?.setEncryptionConfig(activeCfg)
                }
                val backups = runCatchingNonFatal("BackupVault", "List daemon backups after restore", emptyList()) {
                    engine.listDaemonBackups()
                }
                val health = engine.computeDetailedBackupHealth()
                val custCount = runCatchingNonFatal("BackupVault", "Count restored customers", stats.customerCount) {
                    engine.countStorefrontCustomers()
                }
                val ordCount = runCatchingNonFatal("BackupVault", "Count restored orders", stats.orderCount) {
                    engine.countStorefrontOrders()
                }
                val assetCount = runCatchingNonFatal("BackupVault", "Count restored CMS assets", stats.assetCount) {
                    engine.countCmsAssets()
                }
                val hasCfg = runCatchingNonFatal("BackupVault", "Check restored config snapshot", false) {
                    engine.getStorefrontConfigSnapshot() != null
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
                onRestored?.invoke()
            } else {
                val backups = runCatchingNonFatal("BackupVault", "List daemon backups after failed restore", emptyList()) {
                    engine.listDaemonBackups()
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
