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
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsBackupVaultCoordinator(
    private val repository: BackofficeRepository,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val documentPrinter: DocumentPrinter?,
    private val backupController: DatabaseBackupController?,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupAndVaultState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val printersAndTemplatesState: StateFlow<PrintersAndTemplatesState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
    private val onEnableStorefrontVaultRequested: suspend () -> Unit,
) {
    suspend fun computeCurrentBackupHealth(): BackupHealthSummary {
        return org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "SettingsBackupVault",
            "Failed to compute current backup health",
            BackupHealthSummary(isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null),
        ) {
            backupController?.computeBackupHealth(
                lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
                vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
            ) ?: BackupHealthSummary(
                isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
            )
        }
    }

    fun isLeavingDefaultBackupDir(cleanDir: String): Boolean {
        if (cleanDir.isBlank()) return false
        val defaultPath = backupController?.defaultAutoBackupDirectoryPath?.takeIf { it.isNotBlank() } ?: return true
        return try {
            PlatformFiles.canonicalPath(expandUserHomePath(cleanDir)) != PlatformFiles.canonicalPath(defaultPath)
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("SettingsBackupVault", "Failed to canonicalize backup dir '$cleanDir': ${e.message ?: e::class.simpleName}", e)
            cleanDir != defaultPath
        }
    }

    fun applyAutoBackupConfiguration(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
    ): String? {
        val cleanDir = customDirectory.trim()
        if (cleanDir.isNotEmpty()) {
            val candidatePath = expandUserHomePath(cleanDir)
            if (PlatformFiles.exists(candidatePath) && !PlatformFiles.isDirectory(candidatePath)) {
                return "Auto-backup destination must be a folder, not a file."
            }
        }
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)
        repository.setSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED, enabled.toString())
        repository.setSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR, cleanDir)
        repository.setSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS, cleanHours.toString())
        repository.setSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED, cleanRetained.toString())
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
                repository.saveBackupEncryptionConfig(cfg)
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
                        val backups = runCatchingNonFatal("BackupVault", "List local backups after encryption setup", emptyList()) {
                            backupController?.listLocalBackups().orEmpty()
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
        val printer = documentPrinter ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "PDF printer is unavailable in this environment.",
                isError = true,
            )
            return
        }
        val cfg = repository.loadBackupEncryptionConfig() ?: run {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Set up backup encryption first before printing an Emergency Recovery Sheet.",
                isError = true,
            )
            return
        }
        scope.launch {
            state.update { it.copy(isGeneratingRecoverySheet = true) }
            val sheetData = BackupRecoverySheetData(
                storeName = printersAndTemplatesState.value.packingSlipHeader.ifBlank { "Omnix BackOffice" },
                storefrontUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: connectivityState.value.storefrontUrl,
                keyFingerprint = cfg.keyFingerprint,
                createdDate = PlatformTime.currentLocalDateIso(),
                recoveryPassphrase = passphraseToPrint?.trim()?.takeIf { it.isNotEmpty() },
            )
            val ok = printer.generateEmergencyRecoverySheetPdf(
                data = sheetData,
                outputPath = outputPath,
            )
            state.update { it.copy(isGeneratingRecoverySheet = false) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (ok) {
                    if (!outputPath.isNullOrBlank()) {
                        "Emergency Recovery Sheet saved to $outputPath (Key ID ${cfg.keyFingerprint})."
                    } else {
                        "Emergency Recovery Sheet generated (Key ID ${cfg.keyFingerprint})."
                    }
                } else {
                    "Failed to generate Emergency Recovery Sheet PDF."
                },
                isError = !ok,
            )
        }
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        scope.launch {
            val existing = repository.loadBackupEncryptionConfig()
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
            repository.setEncryptLocalSnapshots(enabled)
            if (existing != null) {
                val updated = existing.copy(encryptLocalSnapshots = enabled)
                repository.saveBackupEncryptionConfig(updated)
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
            repository.setBackupIncludeWarehouseEnabled(enabled)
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

        if (cleanDir.isNotEmpty()) {
            val candidatePath = expandUserHomePath(cleanDir)
            if (PlatformFiles.exists(candidatePath) && !PlatformFiles.isDirectory(candidatePath)) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Auto-backup destination must be a folder, not a file.",
                    isError = true,
                )
                return
            }
        }

        val encCfg = repository.loadBackupEncryptionConfig()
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
        val includeWarehouse = repository.isBackupIncludeWarehouseEnabled()
        if (enabled && runIfDue && backupController != null) {
            val res = backupController.ensureScheduledAutoBackup(
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
                includeWarehouseDatabases = includeWarehouse,
            )
            if (res.isSuccess) {
                createdBackup = res.getOrNull()
                if (createdBackup != null && createdBackup.isEncrypted) {
                    val topo = backupController.classifyDirectoryTopology(cleanDir.ifBlank { null })
                    if (
                        topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                        topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                    ) {
                        val writtenParent = PlatformFiles.parentCanonicalPath(createdBackup.path)
                        val defaultParent = backupController.defaultAutoBackupDirectoryPath
                            .takeIf { it.isNotBlank() }?.let { PlatformFiles.canonicalPath(it) }
                        if (writtenParent != null && writtenParent != defaultParent) {
                            repository.recordExternalEncryptedBackupEpochMs(createdBackup.modifiedAtEpochMillis)
                        }
                    }
                }
            } else {
                backupError = res.exceptionOrNull()?.message
            }
        }
        val backups = runCatchingNonFatal("BackupVault", "List local backups after auto-backup save", emptyList()) {
            backupController?.listLocalBackups().orEmpty()
        }
        val resolvedDir = backupController?.autoBackupDirectoryPath ?: state.value.autoBackupDirPath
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
                defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: it.defaultAutoBackupDirPath,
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
        if (backupController == null) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Local backup manager is unavailable in this environment.",
                isError = true,
            )
            return
        }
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
        val controller = backupController ?: return
        val expandedPath = expandUserHomePath(destinationPath.trim())
        if (expandedPath.isBlank()) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Backup destination path cannot be blank.",
                isError = true,
            )
            return
        }

        if (!encrypt && !forceUnencrypted) {
            val topo = controller.classifyExportPathTopology(expandedPath)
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

        val encCfg = repository.loadBackupEncryptionConfig()
        controller.setEncryptionConfig(encCfg)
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

        val res = controller.createBackup(
            destinationPath = expandedPath,
            encrypt = encrypt,
            includeWarehouseDatabases = includeWarehouseDatabases,
        )
        val backups = controller.listLocalBackups()
        if (res.isSuccess) {
            val info = res.getOrThrow()
            if (info.isEncrypted) {
                val topo = controller.classifyExportPathTopology(info.path)
                if (
                    topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                    topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                ) {
                    repository.recordExternalEncryptedBackupEpochMs(info.modifiedAtEpochMillis)
                }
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
            val health = computeCurrentBackupHealth()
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
                if (stats.recoveredEncryptionConfig != null && repository.loadBackupEncryptionConfig() == null) {
                    repository.saveBackupEncryptionConfig(stats.recoveredEncryptionConfig)
                    controller.setEncryptionConfig(stats.recoveredEncryptionConfig)
                }
                val activeCfg = repository.loadBackupEncryptionConfig()
                orchestrator?.reloadLocalMirrors()
                val backups = controller.listLocalBackups()
                val health = computeCurrentBackupHealth()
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
