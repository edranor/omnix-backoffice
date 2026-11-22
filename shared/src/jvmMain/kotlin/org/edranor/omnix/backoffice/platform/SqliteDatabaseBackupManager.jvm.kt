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
import kotlinx.coroutines.withContext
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
    private val fileStoreIdProvider: (File) -> Any? = { defaultFileStoreId(it) },
    private val directoryReachabilityProbe: (File) -> Boolean = { defaultIsDirectoryReachable(it) },
) : DatabaseBackupController {

    private val lock = Any()
    private val defaultBackupDir: File = backupDir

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
        synchronized(lock) {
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

    override fun classifyDirectoryTopology(directoryPath: String?): BackupStorageTopology {
        val raw = directoryPath?.trim().orEmpty()
        if (raw.isEmpty()) {
            return if (matchesCloudSyncedFolder(defaultBackupDir)) {
                BackupStorageTopology.CLOUD_SYNCED_FOLDER
            } else {
                BackupStorageTopology.DEFAULT_LOCAL_APPDATA
            }
        }
        val target = File(expandUserHome(raw))
        val isDefault = isSameCanonicalFile(target, defaultBackupDir)
        if (isDefault && !matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.DEFAULT_LOCAL_APPDATA
        }
        if (!isDefault && !directoryReachabilityProbe(target)) {
            return BackupStorageTopology.DISCONNECTED_TARGET
        }
        return classifyReachableTarget(target)
    }

    override fun classifyExportPathTopology(destinationPath: String): BackupStorageTopology {
        val raw = destinationPath.trim()
        if (raw.isEmpty()) return BackupStorageTopology.SAME_VOLUME_LOCAL
        val target = File(expandUserHome(raw))
        val parent = target.parentFile
        if (parent != null && isSameCanonicalFile(parent, defaultBackupDir) && !matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.DEFAULT_LOCAL_APPDATA
        }
        if (matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.CLOUD_SYNCED_FOLDER
        }
        return classifyVolumeComparison(target)
    }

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
    ): Result<BackupFileInfo> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            createBackupSync(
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
    ): Result<BackupFileInfo?> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                val configuredDir = activeBackupDir
                val isCustomDir = !isSameCanonicalFile(configuredDir, defaultBackupDir)
                val encCfg = encryptionConfig

                if (isCustomDir && encCfg == null) {
                    return@synchronized Result.failure(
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
                        val res = createBackupSync(
                            destFile = targetFile,
                            encrypt = true,
                            includeWarehouseDatabases = includeWarehouseDatabases,
                        )
                        if (res.isFailure) return@synchronized Result.failure(res.exceptionOrNull()!!)
                        res.getOrNull()
                    } else {
                        null
                    }
                    pruneOldAutoBackups(defaultBackupDir, cleanRetained)
                    return@synchronized Result.success(created)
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
                    val res = createBackupSync(
                        destFile = targetFile,
                        encrypt = useEncryption,
                        includeWarehouseDatabases = effectiveIncludeWarehouse,
                    )
                    if (res.isFailure) return@synchronized Result.failure(res.exceptionOrNull()!!)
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
        withContext(Dispatchers.IO) {
            synchronized(lock) {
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
                createBackupSync(
                    destFile = dest,
                    encrypt = useEncryption,
                    includeWarehouseDatabases = false,
                )
            }
        }

    override suspend fun listLocalBackups(): List<BackupFileInfo> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val isCustomDir = !isSameCanonicalFile(activeBackupDir, defaultBackupDir)
                val dir = if (isCustomDir && !directoryReachabilityProbe(activeBackupDir)) {
                    defaultBackupDir
                } else {
                    activeBackupDir
                }
                if (!dir.exists() || !dir.isDirectory) return@synchronized emptyList()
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
    ): Result<BackupValidationResult> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            restoreFromBackupSync(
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
    ): BackupHealthSummary = withContext(Dispatchers.IO) {
        synchronized(lock) {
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

    private fun createBackupSync(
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
                val whRes = kotlinx.coroutines.runBlocking {
                    warehouseGateway.snapshotConnectedDatabasePaths(whStage.absolutePath)
                }.map { paths -> paths.map(::File) }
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
                OmnixBackupCrypto.writeEncryptedArchive(
                    backofficeDbFile = boSnapshot,
                    warehouseDbFiles = warehouseSnapshots,
                    outputFile = destFile,
                    encryptionConfig = encCfg!!,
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

    private fun validateBackupFileSync(file: File): BackupValidationResult {
        if (!file.exists() || !file.isFile) {
            return BackupValidationResult(isValid = false, message = "Backup file does not exist: ${file.absolutePath}")
        }
        if (OmnixBackupCrypto.isOmnixBakFile(file)) {
            return try {
                val header = OmnixBackupCrypto.inspectEnvelopeHeader(file)
                val bundleLabel = if (header.bundleType == "FULL_SUITE") {
                    "Complete Suite (${1 + header.warehouseDbNames.size} DBs)"
                } else {
                    "BackOffice Master"
                }
                BackupValidationResult(
                    isValid = true,
                    message = "Verified encrypted .omnixbak header ($bundleLabel • ${header.listingCount} listings, ${header.customerCount} customers, ${header.orderCount} orders • Key ${header.keyFingerprint}).",
                    listingCount = header.listingCount,
                    customerCount = header.customerCount,
                    orderCount = header.orderCount,
                    assetCount = header.assetCount,
                    isEncrypted = true,
                    requiresPassphrase = true,
                    bundleType = header.bundleType,
                    warehouseDbNames = header.warehouseDbNames,
                    keyFingerprint = header.keyFingerprint,
                )
            } catch (e: Exception) {
                BackupValidationResult(
                    isValid = false,
                    message = "Invalid .omnixbak archive header: ${e.message}",
                    isEncrypted = true,
                    requiresPassphrase = true,
                )
            }
        }
        if (OmnixBackupCrypto.isZipFile(file)) {
            val tempDir = Files.createTempDirectory("omnix-zip-val-").toFile()
            return try {
                val extracted = OmnixBackupCrypto.extractPlainSuiteZip(file, tempDir)
                val sqliteRes = validateSqliteDbSync(extracted.backofficeDbFile)
                for (whFile in extracted.warehouseDbFiles) {
                    verifySqliteIntegrity(whFile)
                }
                sqliteRes.copy(
                    bundleType = extracted.bundleType,
                    warehouseDbNames = extracted.warehouseDbFiles.map { it.name },
                )
            } catch (e: Exception) {
                BackupValidationResult(isValid = false, message = "Invalid ZIP backup archive: ${e.message}")
            } finally {
                tempDir.deleteRecursively()
            }
        }
        return validateSqliteDbSync(file)
    }

    private fun validateSqliteDbSync(file: File): BackupValidationResult {
        if (!file.exists() || !file.isFile) {
            return BackupValidationResult(isValid = false, message = "Backup file does not exist: ${file.absolutePath}")
        }
        if (file.length() < MIN_SQLITE_FILE_BYTES) {
            return BackupValidationResult(isValid = false, message = "Backup file is too small (${file.length()} bytes) to be a valid SQLite database.")
        }
        val header = ByteArray(16)
        file.inputStream().use { input ->
            val read = input.read(header)
            if (read < 16 || !header.contentEquals(SQLITE_MAGIC_HEADER)) {
                return BackupValidationResult(isValid = false, message = "File does not have a valid SQLite 3 header.")
            }
        }

        val props = Properties().apply {
            setProperty("open_mode", "1") // SQLITE_OPEN_READONLY
            setProperty("busy_timeout", "5000")
        }
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", props).use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA query_only = ON;")
                stmt.executeQuery("PRAGMA integrity_check;").use { rs ->
                    val status = if (rs.next()) rs.getString(1)?.trim() else null
                    if (!status.equals("ok", ignoreCase = true)) {
                        return BackupValidationResult(
                            isValid = false,
                            message = "SQLite integrity_check failed: ${status ?: "unknown"}",
                        )
                    }
                }
                val tables = linkedSetOf<String>()
                stmt.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table';").use { rs ->
                    while (rs.next()) {
                        rs.getString(1)?.let { tables.add(it) }
                    }
                }
                if ("backoffice_settings" !in tables || "storefront_listing" !in tables) {
                    return BackupValidationResult(
                        isValid = false,
                        message = "Database is not a valid Omnix BackOffice database (missing core tables).",
                    )
                }

                fun countTable(name: String): Long {
                    if (name !in tables) return 0L
                    stmt.executeQuery("""SELECT COUNT(*) FROM "${escapeIdentifier(name)}";""").use { rs ->
                        return if (rs.next()) rs.getLong(1) else 0L
                    }
                }

                val listingCount = countTable("storefront_listing")
                val customerCount = countTable("storefront_customer")
                val orderCount = countTable("storefront_order")
                val assetCount = countTable("storefront_cms_asset")

                return BackupValidationResult(
                    isValid = true,
                    message = "Verified valid SQLite backup ($listingCount listings, $customerCount customers, $orderCount orders, $assetCount CMS assets).",
                    listingCount = listingCount,
                    customerCount = customerCount,
                    orderCount = orderCount,
                    assetCount = assetCount,
                )
            }
        }
    }

    private fun verifySqliteIntegrity(file: File) {
        val props = Properties().apply {
            setProperty("open_mode", "1")
            setProperty("busy_timeout", "5000")
        }
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", props).use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA query_only = ON;")
                stmt.executeQuery("PRAGMA integrity_check;").use { rs ->
                    val status = if (rs.next()) rs.getString(1)?.trim() else null
                    if (!status.equals("ok", ignoreCase = true)) {
                        throw IllegalStateException("Warehouse DB '${file.name}' failed integrity_check: ${status ?: "unknown"}")
                    }
                }
            }
        }
    }

    private fun restoreFromBackupSync(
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
            val safetyRes = createBackupSync(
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

            copySqliteContentsTransactionally(sqliteSourceFile)
            BackofficeSecretVault.rewrapDatabaseSettings(dbFile)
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

    private fun copySqliteContentsTransactionally(sourceSqliteFile: File) {
        // Hold a single JDBC connection for ATTACH -> BEGIN IMMEDIATE -> COPY -> COMMIT -> DETACH
        // because SQLDelight's JdbcSqliteDriver opens/closes separate connections outside transactions.
        val restoreProps = Properties().apply {
            setProperty("busy_timeout", "30000")
        }
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}", restoreProps).use { conn ->
            conn.createStatement().use { stmt ->
                fun queryColumnValues(sql: String, columnIndex: Int): List<String> {
                    val values = mutableListOf<String>()
                    stmt.executeQuery(sql).use { rs ->
                        while (rs.next()) {
                            rs.getString(columnIndex)?.let { values.add(it) }
                        }
                    }
                    return values
                }

                val mainTables = queryColumnValues(
                    "SELECT name FROM main.sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%';",
                    1,
                )
                stmt.execute("PRAGMA foreign_keys = OFF;")
                var attached = false
                var inTx = false
                try {
                    stmt.execute("ATTACH DATABASE '${escapeSql(sourceSqliteFile.absolutePath)}' AS restore_src;")
                    attached = true

                    val srcTables = queryColumnValues(
                        "SELECT name FROM restore_src.sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%';",
                        1,
                    ).toSet()

                    stmt.execute("BEGIN IMMEDIATE;")
                    inTx = true

                    for (table in mainTables) {
                        stmt.execute("""DELETE FROM main."${escapeIdentifier(table)}";""")
                    }

                    for (table in mainTables) {
                        if (table !in srcTables) continue
                        val escTable = escapeIdentifier(table)
                        val mainCols = queryColumnValues("""PRAGMA main.table_info("$escTable");""", 2)
                        val srcCols = queryColumnValues("""PRAGMA restore_src.table_info("$escTable");""", 2).toSet()
                        val sharedCols = mainCols.filter { it in srcCols }
                        if (sharedCols.isNotEmpty()) {
                            val colsSql = sharedCols.joinToString(", ") { """"${escapeIdentifier(it)}"""" }
                            stmt.execute(
                                """INSERT INTO main."$escTable" ($colsSql) SELECT $colsSql FROM restore_src."$escTable";""",
                            )
                        }
                    }

                    if ("storefront_reservation" in mainTables && "storefront_inquiry" in mainTables) {
                        stmt.execute(
                            """
                            UPDATE main."storefront_reservation"
                            SET source_inquiry_id = NULL
                            WHERE source_inquiry_id IS NOT NULL
                              AND source_inquiry_id NOT IN (SELECT inquiry_id FROM main."storefront_inquiry");
                            """.trimIndent(),
                        )
                    }

                    stmt.execute("COMMIT;")
                    inTx = false
                } catch (t: Throwable) {
                    if (inTx) {
                        try {
                            stmt.execute("ROLLBACK;")
                        } catch (re: Exception) {
                            BackofficeLogger.warn("BackupManager", "Rollback failed during restore: ${re.message}", re)
                        }
                    }
                    throw t
                } finally {
                    if (attached) {
                        try {
                            stmt.execute("DETACH DATABASE restore_src;")
                        } catch (de: Exception) {
                            BackofficeLogger.warn("BackupManager", "Detach restore_src failed: ${de.message}", de)
                        }
                    }
                    try {
                        stmt.execute("PRAGMA foreign_keys = ON;")
                    } catch (fe: Exception) {
                        BackofficeLogger.warn("BackupManager", "Re-enabling foreign_keys failed: ${fe.message}", fe)
                    }
                    try {
                        stmt.execute("PRAGMA wal_checkpoint(TRUNCATE);")
                    } catch (we: Exception) {
                        BackofficeLogger.warn("BackupManager", "WAL checkpoint after restore failed: ${we.message}", we)
                    }
                }
            }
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

    private fun classifyReachableTarget(target: File): BackupStorageTopology {
        if (matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.CLOUD_SYNCED_FOLDER
        }
        return classifyVolumeComparison(target)
    }

    private fun classifyVolumeComparison(target: File): BackupStorageTopology {
        val dbStore = fileStoreIdProvider(dbFile)
        val targetStore = fileStoreIdProvider(target)
        if (dbStore != null && targetStore != null && dbStore != targetStore) {
            return BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
        }
        if (isExplicitRemovableMountPath(target)) {
            return BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
        }
        return BackupStorageTopology.SAME_VOLUME_LOCAL
    }

    private fun matchesCloudSyncedFolder(path: File): Boolean {
        val segments = path.absolutePath.replace('\\', '/')
            .split('/')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return segments.any { seg ->
            seg == "dropbox" ||
                seg == "onedrive" ||
                seg.startsWith("onedrive -") ||
                seg.startsWith("onedrive_") ||
                seg == "icloud drive" ||
                seg == "mobile documents" ||
                seg == "com~apple~clouddocs" ||
                seg == "google drive" ||
                seg == "googledrive" ||
                seg == "my drive" ||
                seg == "nextcloud" ||
                seg == "proton drive" ||
                seg == "protondrive" ||
                seg == "pcloud" ||
                seg == "pcloud drive" ||
                seg == "syncthing" ||
                seg == "mega"
        }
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

    private fun isSameCanonicalFile(a: File, b: File): Boolean {
        return try {
            a.canonicalFile == b.canonicalFile
        } catch (e: Exception) {
            BackofficeLogger.warn("BackupManager", "Failed to canonicalize paths '${a.path}' / '${b.path}': ${e.message ?: e::class.simpleName}", e)
            a.absoluteFile == b.absoluteFile
        }
    }

    private fun expandUserHome(raw: String): String {
        val trimmed = raw.trim()
        val userHome = System.getProperty("user.home") ?: ""
        return when {
            trimmed == "~" -> userHome
            trimmed.startsWith("~/") || trimmed.startsWith("~\\") -> userHome + trimmed.substring(1)
            else -> trimmed
        }
    }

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

    private fun escapeSql(raw: String): String = raw.replace("'", "''")

    private fun escapeIdentifier(raw: String): String = raw.replace("\"", "\"\"")

    companion object {
        private const val MIN_SQLITE_FILE_BYTES = 4096L
        private const val LOCAL_FRESHNESS_WINDOW_MS = 48L * 3_600_000L
        private const val OFF_PC_FRESHNESS_WINDOW_MS = 7L * 24L * 3_600_000L
        private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".encodeToByteArray()
        private val SNAPSHOT_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault())
        private val AUTO_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneId.systemDefault())

        fun defaultFileStoreId(path: File): Any? {
            return try {
                var cursor: File? = path.absoluteFile
                while (cursor != null && !cursor.exists()) {
                    cursor = cursor.parentFile
                }
                cursor?.let { Files.getFileStore(it.toPath()) }
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to resolve file store for '${path.path}': ${e.message ?: e::class.simpleName}", e)
                null
            }
        }

        fun defaultIsDirectoryReachable(dir: File): Boolean {
            if (dir.exists() && !dir.isDirectory) return false
            val mountRoot = resolveExternalMountRoot(dir)
            if (mountRoot != null && !mountRoot.exists()) return false
            return try {
                (dir.exists() || dir.mkdirs()) && dir.isDirectory && dir.canWrite()
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Backup directory reachability probe failed for '${dir.path}': ${e.message ?: e::class.simpleName}", e)
                false
            }
        }

        private fun isExplicitRemovableMountPath(dir: File): Boolean {
            return resolveExternalMountRoot(dir) != null
        }

        private fun resolveExternalMountRoot(dir: File): File? {
            val normalized = dir.absolutePath.replace('\\', '/')
            val parts = normalized.split('/').filter { it.isNotEmpty() }
            if (normalized.startsWith("/Volumes/") && parts.size >= 2) {
                return File("/Volumes/${parts[1]}")
            }
            if (normalized.startsWith("/media/") && parts.size >= 3) {
                return File("/media/${parts[1]}/${parts[2]}")
            }
            if (normalized.startsWith("/run/media/") && parts.size >= 4) {
                return File("/run/media/${parts[2]}/${parts[3]}")
            }
            if (Regex("^[A-Za-z]:/.*").matches(normalized)) {
                val drive = normalized.substring(0, 2)
                return File("$drive\\")
            }
            return null
        }
    }
}
