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

package org.edranor.omnix.backoffice.platform

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.edranor.omnix.backoffice.database.PooledSqliteDriver
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Properties

/**
 * WAL-safe SQLite backup, hybrid authenticated encryption (.omnixbak), storage topology,
 * integrity validator, and live transactional restore manager.
 */
class SqliteDatabaseBackupManager(
    private val dbFile: File,
    private val driver: SqlDriver,
    private val backupDir: File = File(dbFile.parentFile ?: File("."), "backups"),
    private val warehouseGateway: WarehouseGateway? = null,
    private val fileStoreIdProvider: (File) -> Any? = { BackupStorageTopologyClassifier.defaultFileStoreId(it) },
    private val directoryReachabilityProbe: (File) -> Boolean = { BackupStorageTopologyClassifier.defaultIsDirectoryReachable(it) },
) : DatabaseBackupController {

    private val dirLock = Any()
    private val backupMutex = Mutex()
    private val defaultBackupDir: File = backupDir
    private val topologyClassifier = BackupStorageTopologyClassifier(
        dbFile = dbFile,
        defaultBackupDir = defaultBackupDir,
        fileStoreIdProvider = fileStoreIdProvider,
        directoryReachabilityProbe = directoryReachabilityProbe,
    )

    @Volatile
    private var activeBackupDir: File = backupDir

    @Volatile
    private var encryptionConfig: BackupEncryptionConfig? = null

    @Volatile
    private var lastDisconnectedFallback: Boolean = false

    override val databasePath: String
        get() = dbFile.absolutePath

    override val autoBackupDirectoryPath: String
        get() = activeBackupDir.absolutePath

    override val defaultAutoBackupDirectoryPath: String
        get() = defaultBackupDir.absolutePath

    override fun setAutoBackupDirectory(directoryPath: String?) {
        synchronized(dirLock) {
            val trimmed = directoryPath?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                activeBackupDir = defaultBackupDir
                lastDisconnectedFallback = false
                return
            }
            val candidate = File(expandUserHome(trimmed))
            if (candidate.exists() && !candidate.isDirectory) {
                throw IllegalArgumentException("Auto-backup path must be a directory: ${candidate.absolutePath}")
            }
            activeBackupDir = candidate
            lastDisconnectedFallback = false
        }
    }

    override fun setEncryptionConfig(config: BackupEncryptionConfig?) {
        encryptionConfig = config
    }

    override fun getEncryptionConfig(): BackupEncryptionConfig? = encryptionConfig

    override fun classifyDirectoryTopology(directoryPath: String?): BackupStorageTopology =
        topologyClassifier.classifyDirectoryTopology(directoryPath)

    override fun classifyExportPathTopology(destinationPath: String): BackupStorageTopology =
        topologyClassifier.classifyExportPathTopology(destinationPath)

    override suspend fun createBackup(destinationPath: String): Result<BackupFileInfo> {
        val trimmed = destinationPath.trim()
        val lower = trimmed.lowercase()
        val isOmnixBak = lower.endsWith(".omnixbak")
        val isZip = lower.endsWith(".zip")
        return createBackup(
            destinationPath = trimmed,
            encrypt = isOmnixBak,
            includeWarehouseDatabases = isZip,
        )
    }

    override suspend fun createBackup(
        destinationPath: String,
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo> = backupMutex.withLock {
        withContext(Dispatchers.IO) {
            createBackupInternal(
                destFile = File(expandUserHome(destinationPath.trim())),
                encrypt = encrypt,
                includeWarehouseDatabases = includeWarehouseDatabases,
            )
        }
    }

    override suspend fun ensureDailyAutoBackup(maxRetained: Int): Result<BackupFileInfo?> =
        ensureScheduledAutoBackup(intervalHours = 24, maxRetained = maxRetained, includeWarehouseDatabases = false)

    override suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
    ): Result<BackupFileInfo?> =
        ensureScheduledAutoBackup(intervalHours = intervalHours, maxRetained = maxRetained, includeWarehouseDatabases = false)

    override suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo?> = backupMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val configuredDir = activeBackupDir
                val isCustomDir = !isSameCanonicalFile(configuredDir, defaultBackupDir)
                val encCfg = encryptionConfig

                if (isCustomDir && encCfg == null) {
                    return@withContext Result.failure(
                        IllegalStateException(
                            "Automated backups outside the default local app-data folder require backup encryption.",
                        ),
                    )
                }

                val useEncryption = isCustomDir || (encCfg?.encryptLocalSnapshots == true)
                val effectiveIncludeWarehouse = includeWarehouseDatabases && useEncryption
                val cleanHours = intervalHours.coerceIn(1, 720)
                val cleanRetained = maxRetained.coerceIn(1, 365)
                val ext = if (useEncryption) ".omnixbak" else ".db"

                if (isCustomDir && !directoryReachabilityProbe(configuredDir)) {
                    lastDisconnectedFallback = true
                    defaultBackupDir.mkdirs()
                    FilesystemPermissionHardener.hardenDirectoryOwnerOnly(defaultBackupDir)
                    val targetFile = resolveDueAutoBackupTarget(
                        dir = defaultBackupDir,
                        cleanHours = cleanHours,
                        extension = ".omnixbak",
                    )
                    val created = if (targetFile != null) {
                        val res = createBackupInternal(
                            destFile = targetFile,
                            encrypt = true,
                            includeWarehouseDatabases = includeWarehouseDatabases,
                        )
                        if (res.isFailure) {
                            return@withContext Result.failure(
                                res.exceptionOrNull() ?: IllegalStateException("Encrypted auto-backup failed"),
                            )
                        }
                        res.getOrNull()
                    } else {
                        null
                    }
                    pruneOldAutoBackups(defaultBackupDir, cleanRetained)
                    return@withContext Result.success(created)
                }

                lastDisconnectedFallback = false
                configuredDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(configuredDir)

                var caughtUpInfo: BackupFileInfo? = null
                if (isCustomDir) {
                    caughtUpInfo = catchUpFallbackBackupsToCustomDir(configuredDir)
                }

                val targetFile = resolveDueAutoBackupTarget(
                    dir = configuredDir,
                    cleanHours = cleanHours,
                    extension = ext,
                )

                val created: BackupFileInfo? = if (targetFile != null) {
                    val res = createBackupInternal(
                        destFile = targetFile,
                        encrypt = useEncryption,
                        includeWarehouseDatabases = effectiveIncludeWarehouse,
                    )
                    if (res.isFailure) {
                        return@withContext Result.failure(
                            res.exceptionOrNull() ?: IllegalStateException("Auto-backup failed"),
                        )
                    }
                    res.getOrNull()
                } else {
                    null
                }
                pruneOldAutoBackups(configuredDir, cleanRetained)
                Result.success(created ?: caughtUpInfo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Scheduled auto-backup failed: ${e.message}", e)
                Result.failure(e)
            }
        }
    }

    override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> =
        backupMutex.withLock {
            withContext(Dispatchers.IO) {
                val isCustomDir = !isSameCanonicalFile(activeBackupDir, defaultBackupDir)
                val targetDir = if (isCustomDir && !directoryReachabilityProbe(activeBackupDir)) {
                    defaultBackupDir
                } else {
                    activeBackupDir
                }
                targetDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(targetDir)
                val encCfg = encryptionConfig
                val useEncryption = encCfg != null && (isCustomDir || encCfg.encryptLocalSnapshots)
                val ext = if (useEncryption) ".omnixbak" else ".db"
                val safePrefix = prefix.trim().ifBlank { "backoffice-safety" }
                    .replace(Regex("[^A-Za-z0-9._-]"), "-")
                val stamp = SNAPSHOT_FORMATTER.format(Instant.now())
                val dest = File(targetDir, "$safePrefix-$stamp$ext")
                createBackupInternal(
                    destFile = dest,
                    encrypt = useEncryption,
                    includeWarehouseDatabases = false,
                )
            }
        }

    override suspend fun listLocalBackups(): List<BackupFileInfo> =
        backupMutex.withLock {
            withContext(Dispatchers.IO) {
                val isCustomDir = !isSameCanonicalFile(activeBackupDir, defaultBackupDir)
                val dir = if (isCustomDir && !directoryReachabilityProbe(activeBackupDir)) {
                    defaultBackupDir
                } else {
                    activeBackupDir
                }
                if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()
                dir.listFiles()
                    ?.filter { it.isFile && !it.name.startsWith(".") && isSupportedBackupFileName(it.name) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.map(::toBackupFileInfo)
                    ?: emptyList()
            }
        }

    override suspend fun validateBackupFile(backupPath: String): Result<BackupValidationResult> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(validateBackupFileSync(File(expandUserHome(backupPath.trim()))))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Validate backup file failed for '$backupPath': ${e.message}", e)
                Result.failure(e)
            }
        }

    override suspend fun restoreFromBackup(backupPath: String): Result<BackupValidationResult> =
        restoreFromBackup(
            backupPath = backupPath,
            passphrase = null,
            restoreWarehouseDatabases = false,
            warehouseRestoreTargetDir = null,
        )

    override suspend fun restoreFromBackup(
        backupPath: String,
        passphrase: CharArray?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> = backupMutex.withLock {
        withContext(Dispatchers.IO) {
            restoreFromBackupInternal(
                backupFile = File(expandUserHome(backupPath.trim())),
                passphrase = passphrase,
                restoreWarehouseDatabases = restoreWarehouseDatabases,
                warehouseRestoreTargetDir = warehouseRestoreTargetDir,
            )
        }
    }

    override suspend fun computeBackupHealth(
        lastExternalEncryptedEpochMs: Long?,
        vaultLastUploadedEpochMs: Long?,
    ): BackupHealthSummary = backupMutex.withLock {
        withContext(Dispatchers.IO) {
            val nowMs = System.currentTimeMillis()
            val topology = classifyDirectoryTopology(
                if (isSameCanonicalFile(activeBackupDir, defaultBackupDir)) null else activeBackupDir.absolutePath,
            )

            val localBackups = collectSnapshotFiles(defaultBackupDir) +
                if (topology == BackupStorageTopology.SAME_VOLUME_LOCAL) collectSnapshotFiles(activeBackupDir) else emptyList()
            val localLatestMs = localBackups.maxOfOrNull { it.lastModified() }
            val localStatus = when {
                localLatestMs == null -> "NONE"
                (nowMs - localLatestMs) <= LOCAL_FRESHNESS_WINDOW_MS -> "OK"
                else -> "STALE"
            }

            val externalDirLatestMs = if (
                topology == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                topology == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
            ) {
                collectSnapshotFiles(activeBackupDir)
                    .filter { OmnixBackupCrypto.isOmnixBakFile(it) }
                    .maxOfOrNull { it.lastModified() }
            } else {
                null
            }

            val offPcLatestMs = listOfNotNull(
                externalDirLatestMs,
                lastExternalEncryptedEpochMs,
                vaultLastUploadedEpochMs,
            ).maxOrNull()

            val isOffPcFresh = offPcLatestMs != null && (nowMs - offPcLatestMs) <= OFF_PC_FRESHNESS_WINDOW_MS
            val isDisconnected = lastDisconnectedFallback || topology == BackupStorageTopology.DISCONNECTED_TARGET

            val (offPcStatus, detail) = when {
                isDisconnected -> {
                    val vaultHint = if (vaultLastUploadedEpochMs != null && (nowMs - vaultLastUploadedEpochMs) <= OFF_PC_FRESHNESS_WINDOW_MS) {
                        " Storefront Vault copy is up to date."
                    } else ""
                    "DISCONNECTED" to "External backup drive disconnected — saved encrypted local snapshot; plug drive in to sync off-PC backup.$vaultHint"
                }
                isOffPcFresh -> {
                    val sourceDesc = when {
                        vaultLastUploadedEpochMs != null && vaultLastUploadedEpochMs == offPcLatestMs -> "Storefront Zero-Knowledge Vault"
                        topology == BackupStorageTopology.CLOUD_SYNCED_FOLDER -> "Cloud-Synced Folder"
                        topology == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME -> "Separate / Removable Drive"
                        else -> "Off-PC Encrypted Backup"
                    }
                    "GREEN" to "Protected via encrypted .omnixbak ($sourceDesc)."
                }
                else -> {
                    "AMBER" to "Auto-backups are currently on the same drive as your database. Pick a cloud-synced folder, USB drive, or Storefront Vault (with encryption) to protect against laptop loss."
                }
            }

            BackupHealthSummary(
                localSnapshotStatus = localStatus,
                localLastBackupAtEpochMs = localLatestMs,
                offPcStatus = offPcStatus,
                offPcStatusDetail = detail,
                offPcLastBackupAtEpochMs = offPcLatestMs,
                topology = topology,
                isEncryptionConfigured = encryptionConfig != null,
                isExternalTargetDisconnected = isDisconnected,
            )
        }
    }

    private fun resolveDueAutoBackupTarget(
        dir: File,
        cleanHours: Int,
        extension: String,
    ): File? {
        val existingAuto = listAutoBackupFiles(dir)
            .filter { it.name.endsWith(extension, ignoreCase = true) }
        val nowMs = System.currentTimeMillis()
        val todayTag = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        return if (cleanHours == 24) {
            val hasToday = existingAuto.any {
                it.name.startsWith("backoffice-auto-$todayTag", ignoreCase = true)
            }
            if (!hasToday) File(dir, "backoffice-auto-$todayTag$extension") else null
        } else {
            val newestMs = existingAuto.maxOfOrNull { it.lastModified() } ?: 0L
            val due = existingAuto.isEmpty() || (nowMs - newestMs) >= cleanHours.toLong() * 3_600_000L
            if (!due) {
                null
            } else if (
                cleanHours >= 24 &&
                existingAuto.none { it.name.equals("backoffice-auto-$todayTag$extension", ignoreCase = true) }
            ) {
                File(dir, "backoffice-auto-$todayTag$extension")
            } else {
                File(dir, "backoffice-auto-${AUTO_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(nowMs))}$extension")
            }
        }
    }

    private fun catchUpFallbackBackupsToCustomDir(customDir: File): BackupFileInfo? {
        if (!defaultBackupDir.exists() || !defaultBackupDir.isDirectory) return null
        val fallbackEncrypted = listAutoBackupFiles(defaultBackupDir)
            .filter { it.name.endsWith(".omnixbak", ignoreCase = true) }
            .sortedBy { it.lastModified() }
        if (fallbackEncrypted.isEmpty()) return null

        val remoteAuto = listAutoBackupFiles(customDir)
        val newestRemoteMs = remoteAuto.maxOfOrNull { it.lastModified() } ?: 0L
        var latestCopied: File? = null
        for (fallbackFile in fallbackEncrypted) {
            val destFile = File(customDir, fallbackFile.name)
            val shouldCopy = remoteAuto.isEmpty() ||
                (!destFile.exists() && fallbackFile.lastModified() >= newestRemoteMs) ||
                (destFile.exists() && fallbackFile.lastModified() > destFile.lastModified())
            if (shouldCopy) {
                Files.copy(
                    fallbackFile.toPath(),
                    destFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES,
                )
                FilesystemPermissionHardener.hardenFileOwnerOnly(destFile)
                latestCopied = destFile
            }
        }
        return latestCopied?.let(::toBackupFileInfo)
    }

    private suspend fun createBackupInternal(
        destFile: File,
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo> {
        var stagingDir: File? = null
        return try {
            if (destFile.path.isBlank()) {
                return Result.failure(IllegalArgumentException("Backup destination path cannot be blank."))
            }
            if (destFile.canonicalFile == dbFile.canonicalFile) {
                return Result.failure(IllegalArgumentException("Backup destination cannot overwrite the active backoffice database."))
            }
            val encCfg = encryptionConfig
            if (encrypt && encCfg == null) {
                return Result.failure(IllegalStateException("Backup encryption is not configured."))
            }
            if (!encrypt && includeWarehouseDatabases && destFile.name.endsWith(".db", ignoreCase = true)) {
                return Result.failure(
                    IllegalArgumentException(
                        "Unencrypted suite backups bundle multiple databases and must use a .zip filename, not .db.",
                    ),
                )
            }

            destFile.parentFile?.let { parent ->
                parent.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(parent)
            }

            if (!encrypt && !includeWarehouseDatabases) {
                val tempFile = File(
                    destFile.parentFile ?: File("."),
                    ".${destFile.name}.tmp-${System.currentTimeMillis()}",
                )
                if (tempFile.exists()) tempFile.delete()
                try {
                    driver.execute(null, "VACUUM INTO '${escapeSql(tempFile.absolutePath)}';", 0)
                    val validation = validateSqliteDbSync(tempFile)
                    if (!validation.isValid) {
                        return Result.failure(IllegalStateException("Created backup failed validation: ${validation.message}"))
                    }
                    Files.move(tempFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    FilesystemPermissionHardener.hardenFileOwnerOnly(destFile)
                } finally {
                    if (tempFile.exists()) tempFile.delete()
                }
                return Result.success(toBackupFileInfo(destFile))
            }

            stagingDir = Files.createTempDirectory("omnix-bak-stage-").toFile()
            FilesystemPermissionHardener.hardenDirectoryOwnerOnly(stagingDir)
            val boSnapshot = File(stagingDir, "backoffice.db")
            driver.execute(null, "VACUUM INTO '${escapeSql(boSnapshot.absolutePath)}';", 0)
            FilesystemPermissionHardener.hardenFileOwnerOnly(boSnapshot)
            if (encrypt) {
                BackofficeSecretVault.unwrapStagingSnapshotSettings(sourceDbFile = dbFile, stagingDbFile = boSnapshot)
            }
            val boValidation = validateSqliteDbSync(boSnapshot)
            if (!boValidation.isValid) {
                return Result.failure(IllegalStateException("Created backup failed validation: ${boValidation.message}"))
            }

            val warehouseSnapshots = if (includeWarehouseDatabases && warehouseGateway != null) {
                val whStage = File(stagingDir, "warehouse")
                val whRes = warehouseGateway.snapshotConnectedDatabasePaths(whStage.absolutePath)
                    .map { paths -> paths.map(::File) }
                if (whRes.isFailure) {
                    return Result.failure(
                        IllegalStateException(
                            "Warehouse database snapshot failed: ${whRes.exceptionOrNull()?.message}",
                            whRes.exceptionOrNull(),
                        ),
                    )
                }
                whRes.getOrThrow()
            } else {
                emptyList()
            }

            if (encrypt) {
                val activeEncCfg = encCfg
                    ?: return Result.failure(IllegalStateException("Backup encryption is not configured."))
                OmnixBackupCrypto.writeEncryptedArchive(
                    backofficeDbFile = boSnapshot,
                    warehouseDbFiles = warehouseSnapshots,
                    outputFile = destFile,
                    encryptionConfig = activeEncCfg,
                    listingCount = boValidation.listingCount,
                    customerCount = boValidation.customerCount,
                    orderCount = boValidation.orderCount,
                    assetCount = boValidation.assetCount,
                )
            } else {
                OmnixBackupCrypto.writePlainSuiteZip(
                    backofficeDbFile = boSnapshot,
                    warehouseDbFiles = warehouseSnapshots,
                    outputZipFile = destFile,
                )
            }
            Result.success(toBackupFileInfo(destFile))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("BackupManager", "Create backup failed for '${destFile.absolutePath}': ${e.message}", e)
            Result.failure(e)
        } finally {
            stagingDir?.deleteRecursively()
        }
    }

    private fun validateBackupFileSync(file: File): BackupValidationResult =
        SqliteBackupIntegrityHelper.validateBackupFileSync(file)

    private fun validateSqliteDbSync(file: File): BackupValidationResult =
        SqliteBackupIntegrityHelper.validateSqliteDbSync(file)

    private fun verifySqliteIntegrity(file: File) =
        SqliteBackupIntegrityHelper.verifySqliteIntegrity(file)

    private suspend fun restoreFromBackupInternal(
        backupFile: File,
        passphrase: CharArray?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> {
        var extractDir: File? = null
        return try {
            if (!backupFile.exists() || !backupFile.isFile) {
                return Result.failure(IllegalArgumentException("Backup file does not exist: ${backupFile.absolutePath}"))
            }
            if (backupFile.canonicalFile == dbFile.canonicalFile) {
                return Result.failure(IllegalArgumentException("Cannot restore the active database onto itself."))
            }

            val isEncrypted = OmnixBackupCrypto.isOmnixBakFile(backupFile)
            val isZip = !isEncrypted && OmnixBackupCrypto.isZipFile(backupFile)

            val sqliteSourceFile: File
            val extractedArchive: ExtractedBackupArchive?
            if (isEncrypted) {
                val cleanPass = passphrase ?: charArrayOf()
                if (cleanPass.isEmpty()) {
                    return Result.failure(IllegalArgumentException("Recovery Passphrase is required to restore an encrypted .omnixbak backup."))
                }
                extractDir = Files.createTempDirectory("omnix-restore-").toFile()
                extractedArchive = OmnixBackupCrypto.decryptAndExtractArchive(backupFile, cleanPass, extractDir)
                sqliteSourceFile = extractedArchive.backofficeDbFile
            } else if (isZip) {
                extractDir = Files.createTempDirectory("omnix-restore-").toFile()
                extractedArchive = OmnixBackupCrypto.extractPlainSuiteZip(backupFile, extractDir)
                sqliteSourceFile = extractedArchive.backofficeDbFile
            } else {
                extractedArchive = null
                sqliteSourceFile = backupFile
            }

            val validation = validateSqliteDbSync(sqliteSourceFile)
            if (!validation.isValid) {
                return Result.failure(IllegalArgumentException(validation.message))
            }

            if (restoreWarehouseDatabases && extractedArchive != null) {
                for (whSnap in extractedArchive.warehouseDbFiles) {
                    verifySqliteIntegrity(whSnap)
                }
            }

            // Always capture a safety snapshot before mutating the live database
            val safetyDir = if (!isSameCanonicalFile(activeBackupDir, defaultBackupDir) && !directoryReachabilityProbe(activeBackupDir)) {
                defaultBackupDir
            } else {
                activeBackupDir
            }
            safetyDir.mkdirs()
            FilesystemPermissionHardener.hardenDirectoryOwnerOnly(safetyDir)
            val stamp = SNAPSHOT_FORMATTER.format(Instant.now())
            val encCfg = encryptionConfig
            val encryptSafety = encCfg != null && (!isSameCanonicalFile(safetyDir, defaultBackupDir) || encCfg.encryptLocalSnapshots)
            val safetyExt = if (encryptSafety) ".omnixbak" else ".db"
            val safetyRes = createBackupInternal(
                destFile = File(safetyDir, "backoffice-pre-restore-$stamp$safetyExt"),
                encrypt = encryptSafety,
                includeWarehouseDatabases = false,
            )
            if (safetyRes.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Aborted restore because safety snapshot failed: ${safetyRes.exceptionOrNull()?.message}",
                        safetyRes.exceptionOrNull(),
                    ),
                )
            }

            restoreSqliteAndRewrapSecrets(sqliteSourceFile)
            FilesystemPermissionHardener.hardenSqliteDatabaseFiles(dbFile)

            val restoredWhPaths = if (restoreWarehouseDatabases && extractedArchive != null && extractedArchive.warehouseDbFiles.isNotEmpty()) {
                restoreWarehouseDatabaseFiles(
                    extractedFiles = extractedArchive.warehouseDbFiles,
                    explicitTargetDir = warehouseRestoreTargetDir,
                    stamp = stamp,
                )
            } else {
                emptyList()
            }

            val header = extractedArchive?.header
            val recoveredConfig = header?.let {
                OmnixBackupCrypto.toBackupEncryptionConfig(
                    header = it,
                    encryptLocalSnapshots = encryptionConfig?.encryptLocalSnapshots ?: false,
                )
            }

            Result.success(
                validation.copy(
                    isEncrypted = isEncrypted,
                    requiresPassphrase = isEncrypted,
                    bundleType = extractedArchive?.bundleType ?: "BACKOFFICE_ONLY",
                    warehouseDbNames = extractedArchive?.warehouseDbFiles?.map { it.name }.orEmpty(),
                    keyFingerprint = header?.keyFingerprint,
                    restoredWarehouseFiles = restoredWhPaths,
                    recoveredEncryptionConfig = recoveredConfig,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("BackupManager", "Restore from backup failed: ${e.message}", e)
            Result.failure(e)
        } finally {
            extractDir?.deleteRecursively()
        }
    }

    private fun restoreSqliteAndRewrapSecrets(sourceSqliteFile: File) {
        if (driver is PooledSqliteDriver) {
            driver.withExclusiveConnection { conn ->
                SqliteBackupIntegrityHelper.copySqliteContentsTransactionally(conn, sourceSqliteFile)
                BackofficeSecretVault.rewrapDatabaseSettings(conn, dbFile)
            }
        } else {
            SqliteBackupIntegrityHelper.copySqliteContentsTransactionally(dbFile, sourceSqliteFile)
            BackofficeSecretVault.rewrapDatabaseSettings(dbFile)
        }
    }

    private fun restoreWarehouseDatabaseFiles(
        extractedFiles: List<File>,
        explicitTargetDir: String?,
        stamp: String,
    ): List<String> {
        val connectedByName = warehouseGateway?.getConnectedDatabasePaths().orEmpty()
            .map(::File)
            .associateBy { it.name.lowercase() }
        val explicitDir = explicitTargetDir?.trim()?.takeIf { it.isNotBlank() }?.let { File(expandUserHome(it)) }
        val fallbackDir = explicitDir
            ?: connectedByName.values.firstOrNull()?.parentFile
            ?: File(System.getProperty("user.home") ?: ".", "Documents/Omnix/Data/Databases")

        val restoredPaths = mutableListOf<String>()
        val preRestoreDir = File(defaultBackupDir, "warehouse-pre-restore-$stamp")

        for (srcWh in extractedFiles) {
            val destWh = if (explicitDir != null) {
                File(explicitDir, srcWh.name)
            } else {
                connectedByName[srcWh.name.lowercase()] ?: File(fallbackDir, srcWh.name)
            }
            destWh.parentFile?.let { parent ->
                parent.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(parent)
            }
            if (destWh.exists()) {
                preRestoreDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(preRestoreDir)
                val backupExisting = File(preRestoreDir, destWh.name)
                Files.copy(destWh.toPath(), backupExisting.toPath(), StandardCopyOption.REPLACE_EXISTING)
                FilesystemPermissionHardener.hardenFileOwnerOnly(backupExisting)
            }
            Files.copy(srcWh.toPath(), destWh.toPath(), StandardCopyOption.REPLACE_EXISTING)
            File("${destWh.path}-wal").delete()
            File("${destWh.path}-shm").delete()
            FilesystemPermissionHardener.hardenSqliteDatabaseFiles(destWh)
            restoredPaths.add(destWh.absolutePath)
        }
        return restoredPaths
    }

    private fun isSameCanonicalFile(a: File, b: File): Boolean =
        topologyClassifier.isSameCanonicalFile(a, b)

    private fun expandUserHome(raw: String): String =
        topologyClassifier.expandUserHome(raw)

    private fun toBackupFileInfo(file: File): BackupFileInfo {
        val isEncrypted = OmnixBackupCrypto.isOmnixBakFile(file)
        var bundleType = "BACKOFFICE_ONLY"
        var warehouseDbNames: List<String> = emptyList()
        if (isEncrypted) {
            try {
                val hdr = OmnixBackupCrypto.inspectEnvelopeHeader(file)
                bundleType = hdr.bundleType
                warehouseDbNames = hdr.warehouseDbNames
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to inspect .omnixbak header for '${file.name}': ${e.message}", e)
            }
        } else if (OmnixBackupCrypto.isZipFile(file)) {
            try {
                val manifest = OmnixBackupCrypto.inspectPlainSuiteZip(file)
                bundleType = manifest.bundleType
                warehouseDbNames = manifest.entries
                    .filter { it.zipEntryName.startsWith("warehouse/") }
                    .map { it.originalFileName }
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to inspect ZIP backup manifest for '${file.name}': ${e.message}", e)
            }
        }
        return BackupFileInfo(
            path = file.absolutePath,
            fileName = file.name,
            sizeBytes = file.length(),
            modifiedAtEpochMillis = file.lastModified(),
            isAutomatic = file.name.startsWith("backoffice-auto-", ignoreCase = true),
            isEncrypted = isEncrypted,
            bundleType = bundleType,
            warehouseDbNames = warehouseDbNames,
        )
    }

    private fun collectSnapshotFiles(dir: File): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && isSupportedBackupFileName(it.name) }
            .orEmpty()
    }

    private fun isSupportedBackupFileName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".db") || lower.endsWith(".omnixbak") || lower.endsWith(".zip")
    }

    private fun listAutoBackupFiles(dir: File): List<File> =
        dir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.startsWith("backoffice-auto-", ignoreCase = true) &&
                    isSupportedBackupFileName(it.name)
            }
            .orEmpty()

    private fun pruneOldAutoBackups(dir: File, maxRetained: Int) {
        val autoFiles = listAutoBackupFiles(dir)
            .sortedWith(
                compareByDescending<File> { it.name.lowercase() }
                    .thenByDescending { it.lastModified() },
            )
        if (autoFiles.size > maxRetained) {
            for (old in autoFiles.drop(maxRetained)) {
                old.delete()
            }
        }
    }

    private fun escapeSql(raw: String): String = SqliteBackupIntegrityHelper.escapeSql(raw)

    companion object {
        private const val LOCAL_FRESHNESS_WINDOW_MS = 48L * 3_600_000L
        private const val OFF_PC_FRESHNESS_WINDOW_MS = 7L * 24L * 3_600_000L
        private val SNAPSHOT_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault())
        private val AUTO_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneId.systemDefault())
    }
}
