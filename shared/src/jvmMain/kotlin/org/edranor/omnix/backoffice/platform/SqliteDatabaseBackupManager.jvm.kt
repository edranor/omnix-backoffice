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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * WAL-safe local SQLite backup, integrity validator, and live transactional restore manager.
 */
class SqliteDatabaseBackupManager(
    private val dbFile: File,
    private val driver: SqlDriver,
    private val backupDir: File = File(dbFile.parentFile ?: File("."), "backups"),
) : DatabaseBackupController {

    private val lock = Any()
    private val defaultBackupDir: File = backupDir
    @Volatile
    private var activeBackupDir: File = backupDir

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
                return
            }
            val candidate = File(expandUserHome(trimmed))
            if (candidate.exists() && !candidate.isDirectory) {
                throw IllegalArgumentException("Auto-backup path must be a directory: ${candidate.absolutePath}")
            }
            activeBackupDir = candidate
        }
    }

    override suspend fun createBackup(destinationPath: String): Result<BackupFileInfo> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                createBackupSync(File(expandUserHome(destinationPath.trim())))
            }
        }

    override suspend fun ensureDailyAutoBackup(maxRetained: Int): Result<BackupFileInfo?> =
        ensureScheduledAutoBackup(intervalHours = 24, maxRetained = maxRetained)

    override suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
    ): Result<BackupFileInfo?> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                try {
                    val dir = activeBackupDir
                    dir.mkdirs()
                    val cleanHours = intervalHours.coerceIn(1, 720)
                    val cleanRetained = maxRetained.coerceAtLeast(1)
                    val existingAuto = listAutoBackupFiles(dir)
                    val nowMs = System.currentTimeMillis()
                    val todayTag = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

                    val targetFile: File? = if (cleanHours == 24) {
                        val hasToday = existingAuto.any {
                            it.name.startsWith("backoffice-auto-$todayTag", ignoreCase = true)
                        }
                        if (!hasToday) File(dir, "backoffice-auto-$todayTag.db") else null
                    } else {
                        val newestMs = existingAuto.maxOfOrNull { it.lastModified() } ?: 0L
                        val due = existingAuto.isEmpty() || (nowMs - newestMs) >= cleanHours.toLong() * 3_600_000L
                        if (!due) {
                            null
                        } else if (
                            cleanHours >= 24 &&
                            existingAuto.none { it.name.equals("backoffice-auto-$todayTag.db", ignoreCase = true) }
                        ) {
                            File(dir, "backoffice-auto-$todayTag.db")
                        } else {
                            File(dir, "backoffice-auto-${AUTO_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(nowMs))}.db")
                        }
                    }

                    val created: BackupFileInfo? = if (targetFile != null) {
                        val res = createBackupSync(targetFile)
                        if (res.isFailure) return@synchronized Result.failure(res.exceptionOrNull()!!)
                        res.getOrNull()
                    } else {
                        null
                    }
                    pruneOldAutoBackups(dir, cleanRetained)
                    Result.success(created)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }

    override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val dir = activeBackupDir
                dir.mkdirs()
                val safePrefix = prefix.trim().ifBlank { "backoffice-safety" }
                    .replace(Regex("[^A-Za-z0-9._-]"), "-")
                val stamp = SNAPSHOT_FORMATTER.format(Instant.now())
                val dest = File(dir, "$safePrefix-$stamp.db")
                createBackupSync(dest)
            }
        }

    override suspend fun listLocalBackups(): List<BackupFileInfo> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val dir = activeBackupDir
                if (!dir.exists() || !dir.isDirectory) return@synchronized emptyList()
                dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".db", ignoreCase = true) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.map(::toBackupFileInfo)
                    ?: emptyList()
            }
        }

    override suspend fun validateBackupFile(backupPath: String): Result<BackupValidationResult> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(validateBackupFileSync(File(backupPath.trim())))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun restoreFromBackup(backupPath: String): Result<BackupValidationResult> =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                restoreFromBackupSync(File(backupPath.trim()))
            }
        }

    private fun createBackupSync(destFile: File): Result<BackupFileInfo> {
        return try {
            if (destFile.path.isBlank()) {
                return Result.failure(IllegalArgumentException("Backup destination path cannot be blank."))
            }
            if (destFile.canonicalFile == dbFile.canonicalFile) {
                return Result.failure(IllegalArgumentException("Backup destination cannot overwrite the active backoffice database."))
            }
            destFile.parentFile?.mkdirs()
            val tempFile = File(
                destFile.parentFile ?: File("."),
                ".${destFile.name}.tmp-${System.currentTimeMillis()}",
            )
            if (tempFile.exists()) tempFile.delete()
            try {
                driver.execute(null, "VACUUM INTO '${escapeSql(tempFile.absolutePath)}';", 0)
                val validation = validateBackupFileSync(tempFile)
                if (!validation.isValid) {
                    return Result.failure(IllegalStateException("Created backup failed validation: ${validation.message}"))
                }
                Files.move(tempFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            Result.success(toBackupFileInfo(destFile))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun validateBackupFileSync(file: File): BackupValidationResult {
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

    private fun restoreFromBackupSync(backupFile: File): Result<BackupValidationResult> {
        return try {
            if (backupFile.canonicalFile == dbFile.canonicalFile) {
                return Result.failure(IllegalArgumentException("Cannot restore the active database onto itself."))
            }
            val validation = validateBackupFileSync(backupFile)
            if (!validation.isValid) {
                return Result.failure(IllegalArgumentException(validation.message))
            }

            // Always capture a safety snapshot before mutating the live database
            val safetyDir = activeBackupDir
            safetyDir.mkdirs()
            val stamp = SNAPSHOT_FORMATTER.format(Instant.now())
            val safetyRes = createBackupSync(File(safetyDir, "backoffice-pre-restore-$stamp.db"))
            if (safetyRes.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Aborted restore because safety snapshot failed: ${safetyRes.exceptionOrNull()?.message}",
                        safetyRes.exceptionOrNull(),
                    ),
                )
            }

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
                        stmt.execute("ATTACH DATABASE '${escapeSql(backupFile.absolutePath)}' AS restore_src;")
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
                            } catch (_: Exception) {
                            }
                        }
                        return Result.failure(t)
                    } finally {
                        if (attached) {
                            try {
                                stmt.execute("DETACH DATABASE restore_src;")
                            } catch (_: Exception) {
                            }
                        }
                        try {
                            stmt.execute("PRAGMA foreign_keys = ON;")
                        } catch (_: Exception) {
                        }
                        try {
                            stmt.execute("PRAGMA wal_checkpoint(TRUNCATE);")
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            Result.success(validation)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun listAutoBackupFiles(dir: File): List<File> =
        dir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.startsWith("backoffice-auto-", ignoreCase = true) &&
                    it.name.endsWith(".db", ignoreCase = true)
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
        return BackupFileInfo(
            path = file.absolutePath,
            fileName = file.name,
            sizeBytes = file.length(),
            modifiedAtEpochMillis = file.lastModified(),
            isAutomatic = file.name.startsWith("backoffice-auto-", ignoreCase = true),
        )
    }

    private fun escapeSql(raw: String): String = raw.replace("'", "''")

    private fun escapeIdentifier(raw: String): String = raw.replace("\"", "\"\"")

    companion object {
        private const val MIN_SQLITE_FILE_BYTES = 4096L
        private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".encodeToByteArray()
        private val SNAPSHOT_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault())
        private val AUTO_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneId.systemDefault())
    }
}
