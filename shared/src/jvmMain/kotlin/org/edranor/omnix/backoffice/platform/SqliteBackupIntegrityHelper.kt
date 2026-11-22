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

import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties

/**
 * Handles SQLite backup validation, integrity checks, and transactional SQLite restore operations.
 */
internal object SqliteBackupIntegrityHelper {
    private const val MIN_SQLITE_FILE_BYTES = 4096L
    private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".encodeToByteArray()

    fun escapeSql(raw: String): String = raw.replace("'", "''")

    fun escapeIdentifier(raw: String): String = raw.replace("\"", "\"\"")

    fun validateBackupFileSync(file: File): BackupValidationResult {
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

    fun validateSqliteDbSync(file: File): BackupValidationResult {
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
            setProperty("open_mode", "1")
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

    fun verifySqliteIntegrity(file: File) {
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

    fun copySqliteContentsTransactionally(targetDbFile: File, sourceSqliteFile: File) {
        val restoreProps = Properties().apply {
            setProperty("busy_timeout", "30000")
        }
        DriverManager.getConnection("jdbc:sqlite:${targetDbFile.absolutePath}", restoreProps).use { conn ->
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
}
