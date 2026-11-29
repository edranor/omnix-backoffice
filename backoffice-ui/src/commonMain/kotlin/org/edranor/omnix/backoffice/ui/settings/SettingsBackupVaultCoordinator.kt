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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.ui.printing.DocumentPrintRouter
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsBackupVaultCoordinator(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter?,
    private val backupController: DatabaseBackupController?,
    private val capabilities: ClientCapabilities = ClientCapabilities(),
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupAndVaultState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val printersAndTemplatesState: StateFlow<PrintersAndTemplatesState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
    private val onEnableStorefrontVaultRequested: suspend () -> Unit,
) {
    private val printRouter = DocumentPrintRouter(
        engine = engine,
        documentPrinter = documentPrinter,
        capabilities = capabilities,
    )
    private val restoreCoordinator = SettingsBackupRestoreCoordinator(
        engine = engine,
        backupController = backupController,
        capabilities = capabilities,
        scope = scope,
        state = state,
        connectivityState = connectivityState,
        feedbackState = feedbackState,
        executeLoadSettings = executeLoadSettings,
    )

    suspend fun computeCurrentBackupHealth(): BackupHealthSummary {
        return engine.computeDetailedBackupHealth()
    }

    fun isLeavingDefaultBackupDir(cleanDir: String): Boolean {
        if (cleanDir.isBlank()) return false
        val defaultPath = backupController?.defaultAutoBackupDirectoryPath?.takeIf { it.isNotBlank() }
            ?: state.value.defaultAutoBackupDirPath.takeIf { it.isNotBlank() }
            ?: return true
        if (capabilities.isRemoteEngine) {
            return cleanDir.trim().trimEnd('/', '\\') != defaultPath.trim().trimEnd('/', '\\')
        }
        return try {
            PlatformFiles.canonicalPath(expandUserHomePath(cleanDir)) != PlatformFiles.canonicalPath(defaultPath)
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("SettingsBackupVault", "Failed to canonicalize backup dir '$cleanDir': ${e.message ?: e::class.simpleName}", e)
            cleanDir != defaultPath
        }
    }

    suspend fun applyAutoBackupConfiguration(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
    ): String? {
        val cleanDir = customDirectory.trim()
        if (!capabilities.isRemoteEngine && cleanDir.isNotEmpty()) {
            val candidatePath = expandUserHomePath(cleanDir)
            if (PlatformFiles.exists(candidatePath) && !PlatformFiles.isDirectory(candidatePath)) {
                return "Auto-backup destination must be a folder, not a file."
            }
        }
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)
        val dirRes = engine.setDaemonAutoBackupDirectory(cleanDir.ifBlank { null })
        if (dirRes.isFailure) {
            val err = dirRes.exceptionOrNull()
            val msg = err?.message.orEmpty()
            val isUnavailable = err is UnsupportedOperationException ||
                msg.contains("Backup manager is not configured", ignoreCase = true)
            if (!isUnavailable) {
                return msg.ifBlank { "Invalid auto-backup folder." }
            }
        }
        engine.setSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED, enabled.toString())
        engine.setSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR, cleanDir)
        engine.setSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS, cleanHours.toString())
        engine.setSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED, cleanRetained.toString())
        backupController?.setAutoBackupDirectory(cleanDir.ifBlank { null })
        return null
    }

    fun openEncryptionSetupPrompt() {
        state.update {
            it.copy(
                showEncryptionSetupPrompt = true,
                suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                pendingEncryptionAction = null,
            )
        }
    }

    fun dismissEncryptionSetupPrompt() {
        state.update {
            it.copy(
                showEncryptionSetupPrompt = false,
                pendingEncryptionAction = null,
            )
        }
    }

    fun suggestRecoveryPassphrase() {
        state.update {
            it.copy(suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase())
        }
    }

    fun setupBackupEncryption(
        passphrase: String,
        encryptLocalSnapshots: Boolean = state.value.encryptLocalSnapshots,
        kdfIterations: Int = 600_000,
        onConfigured: (() -> Unit)? = null,
    ) {
        val trimmedChars = passphrase.trim().toCharArray()
        if (trimmedChars.size < 8) {
            trimmedChars.fill('\u0000')
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Recovery Passphrase must be at least 8 characters long.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isSettingUpEncryption = true) }
            try {
                val cfg = createBackupEncryptionConfig(
                    passphrase = trimmedChars,
                    encryptLocalSnapshots = encryptLocalSnapshots,
                    kdfIterations = kdfIterations,
                )
                engine.saveBackupEncryptionConfig(cfg)
                backupController?.setEncryptionConfig(cfg)

                val pending = state.value.pendingEncryptionAction
                state.update {
                    it.copy(
                        isSettingUpEncryption = false,
                        isBackupEncryptionConfigured = true,
                        backupKeyFingerprint = cfg.keyFingerprint,
                        encryptLocalSnapshots = cfg.encryptLocalSnapshots,
                        showEncryptionSetupPrompt = false,
                        pendingEncryptionAction = null,
                    )
                }

                when (pending) {
                    is PendingBackupEncryptionAction.SaveAutoBackup -> {
                        executeSaveAutoBackupSettings(
                            enabled = pending.enabled,
                            customDirectory = pending.customDirectory,
                            intervalHours = pending.intervalHours,
                            maxRetained = pending.maxRetained,
                            runIfDue = pending.runIfDue,
                        )
                    }
                    is PendingBackupEncryptionAction.EnableStorefrontVault -> {
                        onEnableStorefrontVaultRequested()
                    }
                    is PendingBackupEncryptionAction.ExportEncryptedBackup -> {
                        val normalizedDest = ensureOmnixBakExtension(pending.destinationPath)
                        executeExportDatabaseBackup(
                            destinationPath = normalizedDest,
                            encrypt = true,
                            includeWarehouseDatabases = pending.includeWarehouseDatabases,
                            forceUnencrypted = false,
                        )
                    }
                    null -> {
                        val health = computeCurrentBackupHealth()
                        val backups = runCatchingNonFatal("BackupVault", "List daemon backups after encryption setup", emptyList()) {
                            engine.listDaemonBackups()
                        }
                        state.update {
                            it.copy(
                                localBackups = backups,
                                backupHealth = health,
                            )
                        }
                        feedbackState.value = SettingsFeedbackState(
                            feedbackMessage = "Backup encryption configured (Key ID ${cfg.keyFingerprint}). Print or save your Emergency Recovery Sheet!",
                            isError = false,
                        )
                    }
                }
                onConfigured?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(isSettingUpEncryption = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to set up backup encryption: ${e.message}",
                    isError = true,
                )
            } finally {
                trimmedChars.fill('\u0000')
            }
        }
    }

    fun generateEmergencyRecoverySheet(
        outputPath: String? = null,
        passphraseToPrint: String? = null,
    ) {
        scope.launch {
            val cfg = engine.loadBackupEncryptionConfig() ?: run {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Set up backup encryption first before printing an Emergency Recovery Sheet.",
                    isError = true,
                )
                return@launch
            }
            state.update { it.copy(isGeneratingRecoverySheet = true) }
            val sheetData = BackupRecoverySheetData(
                storeName = printersAndTemplatesState.value.packingSlipHeader.ifBlank { "Omnix BackOffice" },
                storefrontUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl,
                keyFingerprint = cfg.keyFingerprint,
                createdDate = PlatformTime.currentLocalDateIso(),
                recoveryPassphrase = passphraseToPrint?.trim()?.takeIf { it.isNotEmpty() },
            )
            val outcome = printRouter.printRecoverySheet(
                data = sheetData,
                outputPath = outputPath,
                printerName = printersAndTemplatesState.value.documentPrinter,
                directPrint = false,
            )
            state.update { it.copy(isGeneratingRecoverySheet = false) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = when {
                    outcome.printerUnavailable -> "PDF printer is unavailable in this environment."
                    outcome.ok && !outputPath.isNullOrBlank() ->
                        "Emergency Recovery Sheet saved to $outputPath (Key ID ${cfg.keyFingerprint})."
                    outcome.ok && outcome.target == PrintTarget.DAEMON_HOST ->
                        "Emergency Recovery Sheet spooled on BackOffice Host Service (Key ID ${cfg.keyFingerprint})."
                    outcome.ok ->
                        "Emergency Recovery Sheet generated (Key ID ${cfg.keyFingerprint})."
                    else -> "Failed to generate Emergency Recovery Sheet PDF."
                },
                isError = !outcome.ok,
            )
        }
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        scope.launch {
            val existing = engine.loadBackupEncryptionConfig()
            if (enabled && existing == null) {
                state.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Set up a Recovery Passphrase first to encrypt local snapshots.",
                    isError = true,
                )
                return@launch
            }
            engine.setEncryptLocalSnapshots(enabled)
            if (existing != null) {
                val updated = existing.copy(encryptLocalSnapshots = enabled)
                engine.saveBackupEncryptionConfig(updated)
                backupController?.setEncryptionConfig(updated)
            }
            val health = computeCurrentBackupHealth()
            state.update {
                it.copy(
                    encryptLocalSnapshots = enabled,
                    backupHealth = health,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (enabled) {
                    "Local app-data snapshots will also be encrypted (.omnixbak)."
                } else {
                    "Local app-data snapshots will use owner-only SQLite (.db); off-site auto-backups stay encrypted."
                },
                isError = false,
            )
        }
    }

    fun setIncludeWarehouseInAutoBackups(enabled: Boolean) {
        scope.launch {
            engine.setBackupIncludeWarehouseEnabled(enabled)
            state.update { it.copy(includeWarehouseInAutoBackups = enabled) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (enabled) {
                    "Scheduled off-PC backups will bundle connected Omnix collection databases."
                } else {
                    "Scheduled off-PC backups will include only backoffice.db."
                },
                isError = false,
            )
        }
    }

    fun saveAutoBackupSettings(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
        runIfDue: Boolean = true,
    ) {
        scope.launch {
            executeSaveAutoBackupSettings(
                enabled = enabled,
                customDirectory = customDirectory,
                intervalHours = intervalHours,
                maxRetained = maxRetained,
                runIfDue = runIfDue,
            )
        }
    }

    suspend fun executeSaveAutoBackupSettings(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
        runIfDue: Boolean,
    ) {
        val cleanDir = customDirectory.trim()
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)

        if (!capabilities.isRemoteEngine && cleanDir.isNotEmpty()) {
            val candidatePath = expandUserHomePath(cleanDir)
            if (PlatformFiles.exists(candidatePath) && !PlatformFiles.isDirectory(candidatePath)) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Auto-backup destination must be a folder, not a file.",
                    isError = true,
                )
                return
            }
        }

        val encCfg = engine.loadBackupEncryptionConfig()
        backupController?.setEncryptionConfig(encCfg)

        if (enabled && isLeavingDefaultBackupDir(cleanDir) && encCfg == null) {
            state.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.SaveAutoBackup(
                        enabled = enabled,
                        customDirectory = cleanDir,
                        intervalHours = cleanHours,
                        maxRetained = cleanRetained,
                        runIfDue = runIfDue,
                    ),
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Automated backups outside the private app-data folder require backup encryption. Set up your Recovery Passphrase to continue.",
                isError = true,
            )
            return
        }

        val validationError = try {
            applyAutoBackupConfiguration(
                enabled = enabled,
                customDirectory = cleanDir,
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "Invalid auto-backup folder."
        }
        if (validationError != null) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = validationError,
                isError = true,
            )
            return
        }

        var createdBackup: BackupFileInfo? = null
        var backupError: String? = null
        val includeWarehouse = engine.isBackupIncludeWarehouseEnabled()
        if (enabled && runIfDue) {
            val res = engine.ensureScheduledAutoBackup(
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
                includeWarehouseDatabases = includeWarehouse,
            )
            if (res.isSuccess) {
                createdBackup = res.getOrThrow()
            } else {
                backupError = res.exceptionOrNull()?.message
            }
        }
        val backups = runCatchingNonFatal("BackupVault", "List daemon backups after auto-backup save", emptyList()) {
            engine.listDaemonBackups()
        }
        val daemonInfo = runCatchingNonFatal("BackupVault", "Fetch daemon backup config", null) {
            engine.getDaemonBackupConfigInfo()
        }
        val resolvedDir = daemonInfo?.autoBackupDirectoryPath?.ifBlank { null }
            ?: backupController?.autoBackupDirectoryPath
            ?: state.value.autoBackupDirPath
        val resolvedDefaultDir = daemonInfo?.defaultAutoBackupDirectoryPath?.ifBlank { null }
            ?: backupController?.defaultAutoBackupDirectoryPath
            ?: state.value.defaultAutoBackupDirPath
        val health = computeCurrentBackupHealth()
        val msg = when {
            backupError != null -> "Auto-backup settings saved, but backup failed: $backupError"
            !enabled -> "Automatic scheduled backups disabled."
            createdBackup != null -> "Auto-backup settings saved ($resolvedDir). Created ${createdBackup.fileName}."
            else -> "Auto-backup settings saved ($resolvedDir)."
        }
        state.update {
            it.copy(
                autoBackupEnabled = enabled,
                customAutoBackupDir = cleanDir,
                autoBackupDirPath = resolvedDir,
                defaultAutoBackupDirPath = resolvedDefaultDir,
                autoBackupIntervalHours = cleanHours,
                autoBackupMaxRetained = cleanRetained,
                localBackups = backups,
                backupHealth = health,
            )
        }
        feedbackState.value = SettingsFeedbackState(
            feedbackMessage = msg,
            isError = backupError != null,
        )
    }

    fun exportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean = state.value.isBackupEncryptionConfigured,
        includeWarehouseDatabases: Boolean = false,
        forceUnencrypted: Boolean = false,
    ) {
        scope.launch {
            executeExportDatabaseBackup(
                destinationPath = destinationPath,
                encrypt = encrypt,
                includeWarehouseDatabases = includeWarehouseDatabases,
                forceUnencrypted = forceUnencrypted,
            )
        }
    }

    suspend fun executeExportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
        forceUnencrypted: Boolean,
    ) {
        val expandedPath = expandUserHomePath(destinationPath.trim())
        if (expandedPath.isBlank()) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Backup destination path cannot be blank.",
                isError = true,
            )
            return
        }

        val localController = if (!capabilities.isRemoteEngine) backupController else null
        if (!encrypt && !forceUnencrypted && localController != null) {
            val topo = localController.classifyExportPathTopology(expandedPath)
            if (
                topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
            ) {
                state.update {
                    it.copy(
                        pendingUnencryptedExportWarning = UnencryptedExportWarningState(
                            destinationPath = expandedPath,
                            includeWarehouseDatabases = includeWarehouseDatabases,
                            topology = topo,
                        ),
                    )
                }
                return
            }
        }

        val encCfg = engine.loadBackupEncryptionConfig()
        localController?.setEncryptionConfig(encCfg)
        if (encrypt && encCfg == null) {
            state.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.ExportEncryptedBackup(
                        destinationPath = expandedPath,
                        includeWarehouseDatabases = includeWarehouseDatabases,
                    ),
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Set up backup encryption to export an encrypted .omnixbak archive.",
                isError = true,
            )
            return
        }

        state.update {
            it.copy(
                pendingUnencryptedExportWarning = null,
                isBackingUpDatabase = true,
            )
        }
        feedbackState.value = SettingsFeedbackState(
            feedbackMessage = if (encrypt) {
                "Creating encrypted .omnixbak backup archive..."
            } else {
                "Creating verified SQLite backup..."
            },
            isError = false,
        )

        val res: Result<BackupFileInfo> = if (localController != null) {
            localController.createBackup(expandedPath, encrypt, includeWarehouseDatabases)
        } else {
            engine.exportBackupBytes(encrypt, includeWarehouseDatabases).mapCatching { payload ->
                PlatformFiles.writeBytes(expandedPath, payload.bytes)
                payload.info.copy(
                    path = PlatformFiles.absolutePath(expandedPath),
                    sizeBytes = payload.bytes.size.toLong(),
                )
            }
        }
        val backups = runCatchingNonFatal("BackupVault", "List daemon backups after export", emptyList()) {
            engine.listDaemonBackups()
        }
        if (res.isSuccess) {
            val info = res.getOrThrow()
            if (info.isEncrypted) {
                val isExternal = localController == null ||
                    localController.classifyExportPathTopology(info.path).let {
                        it == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                            it == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                    }
                if (isExternal) engine.recordExternalEncryptedBackupEpochMs(info.modifiedAtEpochMillis)
            }
            val health = computeCurrentBackupHealth()
            state.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                    backupHealth = health,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Database backup saved to ${info.path} (${info.sizeBytes / 1024} KB)${if (info.isEncrypted) " [Encrypted .omnixbak]" else ""}.",
                isError = false,
            )
        } else {
            state.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Database backup failed: ${res.exceptionOrNull()?.message}",
                isError = true,
            )
        }
    }

    fun dismissUnencryptedExportWarning() {
        state.update { it.copy(pendingUnencryptedExportWarning = null) }
    }

    fun proceedWithEncryptionFromExportWarning() {
        val warning = state.value.pendingUnencryptedExportWarning ?: return
        val omxPath = ensureOmnixBakExtension(warning.destinationPath)
        state.update {
            it.copy(
                pendingUnencryptedExportWarning = null,
                showEncryptionSetupPrompt = true,
                suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                pendingEncryptionAction = PendingBackupEncryptionAction.ExportEncryptedBackup(
                    destinationPath = omxPath,
                    includeWarehouseDatabases = warning.includeWarehouseDatabases,
                ),
            )
        }
    }

    fun ensureOmnixBakExtension(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".omnixbak") -> path
            lower.endsWith(".db") -> path.dropLast(3) + ".omnixbak"
            lower.endsWith(".sqlite") -> path.dropLast(7) + ".omnixbak"
            lower.endsWith(".zip") -> path.dropLast(4) + ".omnixbak"
            else -> "$path.omnixbak"
        }
    }

    fun createQuickLocalSnapshot() = restoreCoordinator.createQuickLocalSnapshot()

    fun prepareRestoreBackup(
        backupPath: String,
        isDaemonHostedSnapshot: Boolean = false,
    ) = restoreCoordinator.prepareRestoreBackup(backupPath, isDaemonHostedSnapshot)

    fun dismissPendingRestore() = restoreCoordinator.dismissPendingRestore()

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        isDaemonHostedSnapshot: Boolean = false,
        onRestored: (() -> Unit)? = null,
    ) = restoreCoordinator.restoreDatabaseFromBackup(
        backupPath = backupPath,
        passphrase = passphrase,
        restoreWarehouseDatabases = restoreWarehouseDatabases,
        warehouseRestoreTargetDir = warehouseRestoreTargetDir,
        isDaemonHostedSnapshot = isDaemonHostedSnapshot,
        onRestored = onRestored,
    )
}
