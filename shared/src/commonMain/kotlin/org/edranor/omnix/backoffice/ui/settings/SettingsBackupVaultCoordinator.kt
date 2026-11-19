package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

internal class SettingsBackupVaultCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val documentPrinter: DocumentPrinter?,
    private val backupController: DatabaseBackupController?,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<SettingsUiState>,
    private val executeLoadSettings: suspend (Boolean) -> Unit,
) {
    suspend fun computeCurrentBackupHealth(): BackupHealthSummary {
        return try {
            backupController?.computeBackupHealth(
                lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
                vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
            ) ?: BackupHealthSummary(
                isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BackupHealthSummary(
                isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
            )
        }
    }

    fun isLeavingDefaultBackupDir(cleanDir: String): Boolean {
        if (cleanDir.isBlank()) return false
        val defaultPath = backupController?.defaultAutoBackupDirectoryPath?.takeIf { it.isNotBlank() } ?: return true
        return try {
            File(expandUserHomePath(cleanDir)).canonicalFile != File(defaultPath).canonicalFile
        } catch (_: Exception) {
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
            val candidate = File(expandUserHomePath(cleanDir))
            if (candidate.exists() && !candidate.isDirectory) {
                return "Auto-backup destination must be a folder, not a file."
            }
        }
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)
        repository.setSetting("auto_backup_enabled", enabled.toString())
        repository.setSetting("auto_backup_dir", cleanDir)
        repository.setSetting("auto_backup_interval_hours", cleanHours.toString())
        repository.setSetting("auto_backup_max_retained", cleanRetained.toString())
        backupController?.setAutoBackupDirectory(cleanDir.ifBlank { null })
        return null
    }

    fun openEncryptionSetupPrompt() {
        uiState.update {
            it.copy(
                showEncryptionSetupPrompt = true,
                suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                pendingEncryptionAction = null,
            )
        }
    }

    fun dismissEncryptionSetupPrompt() {
        uiState.update {
            it.copy(
                showEncryptionSetupPrompt = false,
                pendingEncryptionAction = null,
            )
        }
    }

    fun suggestRecoveryPassphrase() {
        uiState.update {
            it.copy(suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase())
        }
    }

    fun setupBackupEncryption(
        passphrase: String,
        encryptLocalSnapshots: Boolean = uiState.value.encryptLocalSnapshots,
        kdfIterations: Int = 600_000,
        onConfigured: (() -> Unit)? = null,
    ) {
        val trimmedChars = passphrase.trim().toCharArray()
        if (trimmedChars.size < 8) {
            trimmedChars.fill('\u0000')
            uiState.update {
                it.copy(
                    feedbackMessage = "Recovery Passphrase must be at least 8 characters long.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update { it.copy(isSettingUpEncryption = true) }
            try {
                val cfg = createBackupEncryptionConfig(
                    passphrase = trimmedChars,
                    encryptLocalSnapshots = encryptLocalSnapshots,
                    kdfIterations = kdfIterations,
                )
                repository.saveBackupEncryptionConfig(cfg)
                backupController?.setEncryptionConfig(cfg)

                val pending = uiState.value.pendingEncryptionAction
                uiState.update {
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
                        executeSetStorefrontVaultEnabled(true)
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
                        val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
                        uiState.update {
                            it.copy(
                                localBackups = backups,
                                backupHealth = health,
                                feedbackMessage = "Backup encryption configured (Key ID ${cfg.keyFingerprint}). Print or save your Emergency Recovery Sheet!",
                                isError = false,
                            )
                        }
                    }
                }
                onConfigured?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        isSettingUpEncryption = false,
                        feedbackMessage = "Failed to set up backup encryption: ${e.message}",
                        isError = true,
                    )
                }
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
            uiState.update {
                it.copy(
                    feedbackMessage = "PDF printer is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        val cfg = repository.loadBackupEncryptionConfig() ?: run {
            uiState.update {
                it.copy(
                    feedbackMessage = "Set up backup encryption first before printing an Emergency Recovery Sheet.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update { it.copy(isGeneratingRecoverySheet = true) }
            val sheetData = BackupRecoverySheetData(
                storeName = uiState.value.packingSlipHeader.ifBlank { "Omnix BackOffice" },
                storefrontUrl = repository.getSetting("storefront_url") ?: uiState.value.storefrontUrl,
                keyFingerprint = cfg.keyFingerprint,
                createdDate = LocalDate.now().toString(),
                recoveryPassphrase = passphraseToPrint?.trim()?.takeIf { it.isNotEmpty() },
            )
            val ok = printer.generateEmergencyRecoverySheetPdf(
                data = sheetData,
                outputPath = outputPath,
            )
            uiState.update {
                it.copy(
                    isGeneratingRecoverySheet = false,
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
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        scope.launch {
            val existing = repository.loadBackupEncryptionConfig()
            if (enabled && existing == null) {
                uiState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        feedbackMessage = "Set up a Recovery Passphrase first to encrypt local snapshots.",
                        isError = true,
                    )
                }
                return@launch
            }
            repository.setEncryptLocalSnapshots(enabled)
            if (existing != null) {
                val updated = existing.copy(encryptLocalSnapshots = enabled)
                repository.saveBackupEncryptionConfig(updated)
                backupController?.setEncryptionConfig(updated)
            }
            val health = computeCurrentBackupHealth()
            uiState.update {
                it.copy(
                    encryptLocalSnapshots = enabled,
                    backupHealth = health,
                    feedbackMessage = if (enabled) {
                        "Local app-data snapshots will also be encrypted (.omnixbak)."
                    } else {
                        "Local app-data snapshots will use owner-only SQLite (.db); off-site auto-backups stay encrypted."
                    },
                    isError = false,
                )
            }
        }
    }

    fun setIncludeWarehouseInAutoBackups(enabled: Boolean) {
        scope.launch {
            repository.setBackupIncludeWarehouseEnabled(enabled)
            uiState.update {
                it.copy(
                    includeWarehouseInAutoBackups = enabled,
                    feedbackMessage = if (enabled) {
                        "Scheduled off-PC backups will bundle connected Omnix collection databases."
                    } else {
                        "Scheduled off-PC backups will include only backoffice.db."
                    },
                    isError = false,
                )
            }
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
            val candidate = File(expandUserHomePath(cleanDir))
            if (candidate.exists() && !candidate.isDirectory) {
                uiState.update {
                    it.copy(
                        feedbackMessage = "Auto-backup destination must be a folder, not a file.",
                        isError = true,
                    )
                }
                return
            }
        }

        val encCfg = repository.loadBackupEncryptionConfig()
        backupController?.setEncryptionConfig(encCfg)

        if (enabled && isLeavingDefaultBackupDir(cleanDir) && encCfg == null) {
            uiState.update {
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
                    feedbackMessage = "Automated backups outside the private app-data folder require backup encryption. Set up your Recovery Passphrase to continue.",
                    isError = true,
                )
            }
            return
        }

        val validationError = try {
            applyAutoBackupConfiguration(
                enabled = enabled,
                customDirectory = cleanDir,
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
            )
        } catch (e: Exception) {
            e.message ?: "Invalid auto-backup folder."
        }
        if (validationError != null) {
            uiState.update {
                it.copy(
                    feedbackMessage = validationError,
                    isError = true,
                )
            }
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
                        val writtenParent = File(createdBackup.path).parentFile?.canonicalFile
                        val defaultParent = backupController.defaultAutoBackupDirectoryPath
                            .takeIf { it.isNotBlank() }?.let { File(it).canonicalFile }
                        if (writtenParent != null && writtenParent != defaultParent) {
                            repository.recordExternalEncryptedBackupEpochMs(createdBackup.modifiedAtEpochMillis)
                        }
                    }
                }
            } else {
                backupError = res.exceptionOrNull()?.message
            }
        }
        val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
        val resolvedDir = backupController?.autoBackupDirectoryPath ?: uiState.value.autoBackupDirPath
        val health = computeCurrentBackupHealth()
        val msg = when {
            backupError != null -> "Auto-backup settings saved, but backup failed: $backupError"
            !enabled -> "Automatic scheduled backups disabled."
            createdBackup != null -> "Auto-backup settings saved ($resolvedDir). Created ${createdBackup.fileName}."
            else -> "Auto-backup settings saved ($resolvedDir)."
        }
        uiState.update {
            it.copy(
                autoBackupEnabled = enabled,
                customAutoBackupDir = cleanDir,
                autoBackupDirPath = resolvedDir,
                defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: it.defaultAutoBackupDirPath,
                autoBackupIntervalHours = cleanHours,
                autoBackupMaxRetained = cleanRetained,
                localBackups = backups,
                backupHealth = health,
                feedbackMessage = msg,
                isError = backupError != null,
            )
        }
    }

    fun exportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean = uiState.value.isBackupEncryptionConfigured,
        includeWarehouseDatabases: Boolean = false,
        forceUnencrypted: Boolean = false,
    ) {
        if (backupController == null) {
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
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
            uiState.update {
                it.copy(
                    feedbackMessage = "Backup destination path cannot be blank.",
                    isError = true,
                )
            }
            return
        }

        if (!encrypt && !forceUnencrypted) {
            val topo = controller.classifyExportPathTopology(expandedPath)
            if (
                topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
            ) {
                uiState.update {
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
            uiState.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.ExportEncryptedBackup(
                        destinationPath = expandedPath,
                        includeWarehouseDatabases = includeWarehouseDatabases,
                    ),
                    feedbackMessage = "Set up backup encryption to export an encrypted .omnixbak archive.",
                    isError = true,
                )
            }
            return
        }

        uiState.update {
            it.copy(
                pendingUnencryptedExportWarning = null,
                isBackingUpDatabase = true,
                feedbackMessage = if (encrypt) {
                    "Creating encrypted .omnixbak backup archive..."
                } else {
                    "Creating verified SQLite backup..."
                },
                isError = false,
            )
        }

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
            uiState.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                    backupHealth = health,
                    feedbackMessage = "Database backup saved to ${info.path} (${info.sizeBytes / 1024} KB)${if (info.isEncrypted) " [Encrypted .omnixbak]" else ""}.",
                    isError = false,
                )
            }
        } else {
            uiState.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                    feedbackMessage = "Database backup failed: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun dismissUnencryptedExportWarning() {
        uiState.update { it.copy(pendingUnencryptedExportWarning = null) }
    }

    fun proceedWithEncryptionFromExportWarning() {
        val warning = uiState.value.pendingUnencryptedExportWarning ?: return
        val omxPath = ensureOmnixBakExtension(warning.destinationPath)
        uiState.update {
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
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update {
                it.copy(
                    isBackingUpDatabase = true,
                    feedbackMessage = "Creating local snapshot in ${controller.autoBackupDirectoryPath}...",
                    isError = false,
                )
            }
            val res = controller.createSafetySnapshot("backoffice-manual")
            val backups = controller.listLocalBackups()
            val health = computeCurrentBackupHealth()
            if (res.isSuccess) {
                val info = res.getOrThrow()
                uiState.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                        feedbackMessage = "Snapshot created: ${info.fileName} (${info.sizeBytes / 1024} KB).",
                        isError = false,
                    )
                }
            } else {
                uiState.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                        feedbackMessage = "Snapshot creation failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun prepareRestoreBackup(backupPath: String) {
        val controller = backupController ?: run {
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update { it.copy(isInspectingRestoreBackup = true) }
            val valRes = controller.validateBackupFile(backupPath)
            if (valRes.isSuccess) {
                val validation = valRes.getOrThrow()
                if (validation.isValid) {
                    uiState.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            pendingRestoreInspection = PendingRestoreInspection(
                                backupPath = backupPath,
                                validation = validation,
                            ),
                        )
                    }
                } else {
                    uiState.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            feedbackMessage = "Invalid backup file: ${validation.message}",
                            isError = true,
                        )
                    }
                }
            } else {
                uiState.update {
                    it.copy(
                        isInspectingRestoreBackup = false,
                        feedbackMessage = "Could not read backup file: ${valRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun dismissPendingRestore() {
        uiState.update { it.copy(pendingRestoreInspection = null) }
    }

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update {
                it.copy(
                    isRestoringDatabase = true,
                    feedbackMessage = "Validating & restoring backoffice.db from backup (safety snapshot will be created first)...",
                    isError = false,
                )
            }
            val wasDaemonRunning = uiState.value.isDaemonRunning && !repository.isDaemonPaused()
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
                val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { stats.customerCount }
                val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { stats.orderCount }
                val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { stats.assetCount }
                val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
                val whNote = if (stats.restoredWarehouseFiles.isNotEmpty()) {
                    " Restored ${stats.restoredWarehouseFiles.size} Omnix warehouse DB(s)."
                } else ""
                executeLoadSettings(true)
                uiState.update {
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
                        feedbackMessage = "Database restored! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).$whNote Safety snapshot captured.",
                        isError = false,
                    )
                }
                if (wasDaemonRunning && !repository.isDaemonPaused()) {
                    orchestrator?.startSyncLoop(
                        baseUrlProvider = { repository.getSetting("storefront_url") },
                        tokenProvider = { repository.getSetting("storefront_token") },
                        intervalMs = (uiState.value.syncIntervalSeconds * 1000L),
                    )
                }
                onRestored?.invoke()
            } else {
                if (wasDaemonRunning && !repository.isDaemonPaused()) {
                    orchestrator?.startSyncLoop(
                        baseUrlProvider = { repository.getSetting("storefront_url") },
                        tokenProvider = { repository.getSetting("storefront_token") },
                        intervalMs = (uiState.value.syncIntervalSeconds * 1000L),
                    )
                }
                val backups = try { controller.listLocalBackups() } catch (_: Exception) { emptyList() }
                uiState.update {
                    it.copy(
                        isRestoringDatabase = false,
                        localBackups = backups,
                        feedbackMessage = "Database restore failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun setStorefrontVaultEnabled(enabled: Boolean) {
        scope.launch {
            executeSetStorefrontVaultEnabled(enabled)
        }
    }

    suspend fun executeSetStorefrontVaultEnabled(enabled: Boolean) {
        val encCfg = repository.loadBackupEncryptionConfig()
        if (enabled && encCfg == null) {
            uiState.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.EnableStorefrontVault,
                    feedbackMessage = "Zero-Knowledge Storefront Vault requires client-side backup encryption. Set up your Recovery Passphrase first.",
                    isError = true,
                )
            }
            return
        }
        repository.setStorefrontVaultEnabled(enabled)
        val health = computeCurrentBackupHealth()
        uiState.update {
            it.copy(
                storefrontVaultEnabled = enabled,
                backupHealth = health,
                feedbackMessage = if (enabled) {
                    "Zero-Knowledge Storefront Vault enabled (encrypted client-side before upload)."
                } else {
                    "Zero-Knowledge Storefront Vault uploads paused."
                },
                isError = false,
            )
        }
    }

    fun uploadToStorefrontVaultNow() {
        val controller = backupController ?: run {
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            val url = (repository.getSetting("storefront_url") ?: uiState.value.storefrontUrl).trim()
            val token = (repository.getSetting("storefront_token") ?: uiState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Storefront API Key before uploading to Storefront Vault.",
                        isError = true,
                    )
                }
                return@launch
            }
            val encCfg = repository.loadBackupEncryptionConfig()
            if (encCfg == null) {
                uiState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        feedbackMessage = "Storefront Vault unconditionally requires client-side encryption. Set up your Recovery Passphrase first.",
                        isError = true,
                    )
                }
                return@launch
            }
            controller.setEncryptionConfig(encCfg)

            uiState.update {
                it.copy(
                    isUploadingToVault = true,
                    feedbackMessage = "Encrypting backoffice.db locally (.omnixbak) and uploading to Storefront Vault...",
                    isError = false,
                )
            }

            val tempVault = Files.createTempFile("omnix-vault-manual-", ".omnixbak").toFile()
            try {
                val snapRes = controller.createBackup(
                    destinationPath = tempVault.absolutePath,
                    encrypt = true,
                    includeWarehouseDatabases = false,
                )
                if (snapRes.isFailure) {
                    uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            feedbackMessage = "Failed to encrypt backup for Vault: ${snapRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }
                val bytes = tempVault.readBytes()
                val sha = sha256Hex(bytes)
                val upRes = apiClient.uploadVaultBackup(
                    baseUrl = url,
                    token = token,
                    encryptedBytes = bytes,
                    sha256Hex = sha,
                    keyFingerprint = encCfg.keyFingerprint,
                )
                if (upRes.isSuccess) {
                    val nowMs = System.currentTimeMillis()
                    repository.recordVaultLastUploadedEpochMs(nowMs)
                    repository.recordExternalEncryptedBackupEpochMs(nowMs)
                    val remoteStatus = apiClient.getVaultStatus(url, token).getOrNull()
                    val health = computeCurrentBackupHealth()
                    uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            storefrontVaultLastUploadedEpochMs = nowMs,
                            storefrontVaultRemoteStatus = remoteStatus ?: it.storefrontVaultRemoteStatus,
                            backupHealth = health,
                            feedbackMessage = "Encrypted backup uploaded to Storefront Vault (${bytes.size / 1024} KB • Key ${encCfg.keyFingerprint}).",
                            isError = false,
                        )
                    }
                } else {
                    uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            feedbackMessage = "Storefront Vault upload failed: ${upRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                }
            } finally {
                tempVault.delete()
            }
        }
    }

    fun restoreFromStorefrontVault(
        url: String = uiState.value.storefrontUrl,
        token: String = uiState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        val cleanUrl = url.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || passphrase.isEmpty()) {
            uiState.update {
                it.copy(
                    feedbackMessage = "Storefront URL, Storefront API Key, and Recovery Passphrase are all required to restore from Vault.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            uiState.update {
                it.copy(
                    isRestoringFromVault = true,
                    feedbackMessage = "Downloading encrypted archive from Storefront Vault...",
                    isError = false,
                )
            }
            val tempFile = Files.createTempFile("omnix-vault-dl-", ".omnixbak").toFile()
            val passphraseChars = passphrase.toCharArray()
            try {
                val dlRes = apiClient.downloadLatestVaultBackup(cleanUrl, cleanToken)
                if (dlRes.isFailure) {
                    uiState.update {
                        it.copy(
                            isRestoringFromVault = false,
                            feedbackMessage = "Storefront Vault download failed: ${dlRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }
                tempFile.writeBytes(dlRes.getOrThrow())
                val wasDaemonRunning = uiState.value.isDaemonRunning && !repository.isDaemonPaused()
                orchestrator?.stopSyncLoopAndAwait()
                val restoreRes = controller.restoreFromBackup(
                    backupPath = tempFile.absolutePath,
                    passphrase = passphraseChars,
                    restoreWarehouseDatabases = false,
                    warehouseRestoreTargetDir = null,
                )
                if (restoreRes.isSuccess) {
                    val stats = restoreRes.getOrThrow()
                    repository.setSetting("storefront_url", cleanUrl)
                    repository.setSetting("storefront_token", cleanToken)
                    if (stats.recoveredEncryptionConfig != null && repository.loadBackupEncryptionConfig() == null) {
                        repository.saveBackupEncryptionConfig(stats.recoveredEncryptionConfig)
                        controller.setEncryptionConfig(stats.recoveredEncryptionConfig)
                    }
                    val activeCfg = repository.loadBackupEncryptionConfig()
                    orchestrator?.reloadLocalMirrors()
                    val backups = controller.listLocalBackups()
                    val health = computeCurrentBackupHealth()
                    val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { stats.customerCount }
                    val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { stats.orderCount }
                    val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { stats.assetCount }
                    val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
                    executeLoadSettings(true)
                    uiState.update {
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
                            feedbackMessage = "Restored from Storefront Vault! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).",
                            isError = false,
                        )
                    }
                    if (wasDaemonRunning && !repository.isDaemonPaused()) {
                        orchestrator?.startSyncLoop(
                            baseUrlProvider = { repository.getSetting("storefront_url") },
                            tokenProvider = { repository.getSetting("storefront_token") },
                            intervalMs = (uiState.value.syncIntervalSeconds * 1000L),
                        )
                    }
                    onRestored?.invoke()
                } else {
                    if (wasDaemonRunning && !repository.isDaemonPaused()) {
                        orchestrator?.startSyncLoop(
                            baseUrlProvider = { repository.getSetting("storefront_url") },
                            tokenProvider = { repository.getSetting("storefront_token") },
                            intervalMs = (uiState.value.syncIntervalSeconds * 1000L),
                        )
                    }
                    uiState.update {
                        it.copy(
                            isRestoringFromVault = false,
                            feedbackMessage = "Storefront Vault restore failed: ${restoreRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                }
            } finally {
                passphraseChars.fill('\u0000')
                tempFile.delete()
            }
        }
    }

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) {
        scope.launch {
            val url = (repository.getSetting("storefront_url") ?: uiState.value.storefrontUrl).trim()
            val token = (repository.getSetting("storefront_token") ?: uiState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Storefront API Key before rebuilding Storefront.",
                        isError = true,
                    )
                }
                return@launch
            }

            uiState.update {
                it.copy(
                    isRebuildingStorefront = true,
                    feedbackMessage = "Rebuilding remote Storefront from BackOffice master database...",
                    isError = false,
                )
            }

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
                uiState.update {
                    it.copy(
                        isRebuildingStorefront = false,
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
                }
                onRebuilt?.invoke()
            } else {
                uiState.update {
                    it.copy(
                        isRebuildingStorefront = false,
                        feedbackMessage = "Storefront rebuild failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }
}
