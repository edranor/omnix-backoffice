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

package org.edranor.omnix.backoffice.warehouse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.edranor.omnix.backoffice.platform.FilesystemPermissionHardener
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal data class WarehouseSchemaCapabilities(
    val schemaVersion: Int,
    val hasCountryDefaultChannel: Boolean,
    val hasLocationTables: Boolean,
    val hasFinancialTable: Boolean,
    val hasFinancialPurchasePrice: Boolean,
    val hasFinancialSoldPrice: Boolean,
    val hasFinancialCurrency: Boolean,
    val hasInventoryItemTable: Boolean,
    val hasStorefrontTable: Boolean,
    val hasStorefrontTargetChannel: Boolean,
    val hasStorefrontUpdatedAt: Boolean,
    val hasNoteTable: Boolean,
    val hasCountryTable: Boolean,
    val hasCountryDisplayName: Boolean,
    val hasReferenceUpdatedAt: Boolean,
    val hasReferenceFaceValueInscription: Boolean,
) {
    val baseSelectFromClause: String = buildString {
        val countryDefaultCol = if (hasCountryDefaultChannel) {
            "cnt.default_channel AS country_default_channel"
        } else {
            "NULL AS country_default_channel"
        }
        val storageLocationCol = if (hasLocationTables) {
            "(SELECT GROUP_CONCAT(loc.name, ', ') FROM inventory_item_location_quantity iilq JOIN location loc ON iilq.location_id = loc.id WHERE iilq.inventory_item_id = ii.id) AS storage_location"
        } else {
            "NULL AS storage_location"
        }
        val askingPriceCol = if (hasFinancialTable) {
            "COALESCE(s.asking_price, iif.current_value) AS asking_price"
        } else {
            "s.asking_price"
        }
        val purchasePriceCol = if (hasFinancialTable && hasFinancialPurchasePrice) {
            "iif.purchase_price AS purchase_price"
        } else {
            "NULL AS purchase_price"
        }
        val soldPriceCol = if (hasFinancialTable && hasFinancialSoldPrice) {
            "iif.sold_price AS sold_price"
        } else {
            "NULL AS sold_price"
        }
        val faceValueInscriptionCol = if (hasReferenceFaceValueInscription) {
            "ri.face_value_inscription"
        } else {
            "NULL AS face_value_inscription"
        }
        val financialJoin = if (hasFinancialTable) {
            "LEFT JOIN inventory_item_financial iif ON ii.id = iif.inventory_item_id"
        } else {
            ""
        }
        append(
            """
            SELECT
                ii.id AS inventory_item_id,
                ii.reference_item_id,
                ii.status,
                ii.acquisition_date,
                ii.acquired_from,
                ii.sold_date,
                ii.sold_to,
                ii.custom_attributes,
                ri.title,
                ri.issue_year,
                ri.face_value,
                $faceValueInscriptionCol,
                ri.additional_text,
                ri.details,
                cs.code AS category_code,
                cs.name AS category_name,
                cnt.code AS country_code,
                cnt.name AS country_name,
                $countryDefaultCol,
                $storageLocationCol,
                sec.name AS section_name,
                cg.code AS condition_code,
                cg.description AS condition_name,
                s.sku,
                s.storefront_listing_id,
                s.listing_status,
                $askingPriceCol,
                $purchasePriceCol,
                $soldPriceCol,
                s.target_channel,
                s.seller_notes,
                s.last_error_message
            FROM inventory_item ii
            LEFT JOIN reference_item ri ON ii.reference_item_id = ri.id
            LEFT JOIN category_schema cs ON ri.category_id = cs.id
            LEFT JOIN country cnt ON ri.country_id = cnt.id
            LEFT JOIN catalog_section sec ON ri.section_id = sec.id
            LEFT JOIN condition_grade cg ON ii.condition_id = cg.id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            $financialJoin
            """.trimIndent(),
        )
    }
}

internal class WarehouseDatabaseLocator(
    var explicitDatabasePath: String? = null,
    private val pathProvider: (() -> String?)? = null,
    private val sellingEnabledProvider: (() -> Boolean)? = null,
) {
    private class ManagedConnection {
        val lock = ReentrantLock()
        var connection: Connection? = null
    }

    private val walInitializedFiles = ConcurrentHashMap.newKeySet<String>()
    private val managedConnections = ConcurrentHashMap<String, ManagedConnection>()
    private val schemaCache = ConcurrentHashMap<String, WarehouseSchemaCapabilities>()

    internal val connectionsOpenedCount = AtomicInteger(0)
    internal val schemaProbesCount = AtomicInteger(0)

    fun setDatabasePath(path: String?) {
        if (this.explicitDatabasePath != path) {
            closeAllConnections()
        }
        this.explicitDatabasePath = path
    }

    fun closeAllConnections() {
        val entries = managedConnections.values.toList()
        managedConnections.clear()
        schemaCache.clear()
        walInitializedFiles.clear()
        for (entry in entries) {
            entry.lock.withLock {
                try {
                    entry.connection?.close()
                } catch (e: Exception) {
                    BackofficeLogger.warn("WarehouseLocator", "Failed to close cached warehouse connection: ${e.message ?: e::class.simpleName}", e)
                }
                entry.connection = null
            }
        }
    }

    fun invalidateSchemaCache() {
        schemaCache.clear()
    }

    fun getResolvedDatabasePath(): String? {
        val files = resolveDatabaseFiles()
        if (files.isEmpty()) return null
        if (files.size == 1) return files.first().absolutePath
        val parent = files.first().parentFile
        if (parent != null && files.all { it.parentFile?.absolutePath == parent.absolutePath }) {
            return parent.absolutePath
        }
        return files.joinToString(", ") { it.absolutePath }
    }

    fun getResolvedDatabaseNames(): List<String> {
        return resolveDatabaseFiles().map { it.name }
    }

    fun getConnectedDatabaseFiles(): List<File> {
        return resolveDatabaseFiles()
    }

    suspend fun snapshotConnectedDatabases(targetDir: File): Result<List<File>> =
        withContext(Dispatchers.IO) {
            try {
                targetDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(targetDir)
                val sourceFiles = resolveDatabaseFiles()
                if (sourceFiles.isEmpty()) {
                    return@withContext Result.success(emptyList())
                }

                val usedNames = mutableSetOf<String>()
                val snapshots = mutableListOf<File>()
                val srcProps = java.util.Properties().apply {
                    setProperty("busy_timeout", "10000")
                }
                val verifyProps = java.util.Properties().apply {
                    setProperty("open_mode", "1")
                    setProperty("busy_timeout", "10000")
                }

                for (srcFile in sourceFiles) {
                    if (!srcFile.exists() || !srcFile.isFile || !srcFile.canRead()) {
                        return@withContext Result.failure(
                            IllegalStateException("Warehouse database is unreadable: ${srcFile.absolutePath}"),
                        )
                    }
                    val targetName = deduplicateSnapshotName(srcFile.name, usedNames)
                    val destFile = File(targetDir, targetName)
                    val tempFile = File(targetDir, ".$targetName.tmp-${System.currentTimeMillis()}")
                    if (tempFile.exists()) tempFile.delete()
                    try {
                        DriverManager.getConnection("jdbc:sqlite:${srcFile.absolutePath}", srcProps).use { conn ->
                            conn.createStatement().use { stmt ->
                                stmt.execute("PRAGMA busy_timeout = 10000;")
                                val escaped = tempFile.absolutePath.replace("'", "''")
                                stmt.execute("VACUUM INTO '$escaped';")
                            }
                        }
                        DriverManager.getConnection("jdbc:sqlite:${tempFile.absolutePath}", verifyProps).use { snapConn ->
                            snapConn.createStatement().use { stmt ->
                                stmt.execute("PRAGMA query_only = ON;")
                                stmt.executeQuery("PRAGMA integrity_check;").use { rs ->
                                    val status = if (rs.next()) rs.getString(1)?.trim() else null
                                    if (!status.equals("ok", ignoreCase = true)) {
                                        return@withContext Result.failure(
                                            IllegalStateException("Warehouse snapshot failed integrity_check (${srcFile.name}): ${status ?: "unknown"}"),
                                        )
                                    }
                                }
                            }
                        }
                        Files.move(tempFile.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        FilesystemPermissionHardener.hardenFileOwnerOnly(destFile)
                        snapshots.add(destFile)
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }
                }
                Result.success(snapshots)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun deduplicateSnapshotName(rawName: String, usedNames: MutableSet<String>): String {
        val safe = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "warehouse.db" }
        if (usedNames.add(safe.lowercase())) return safe
        val base = safe.substringBeforeLast('.')
        val ext = safe.substringAfterLast('.', "")
        var idx = 2
        while (true) {
            val candidate = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
            if (usedNames.add(candidate.lowercase())) return candidate
            idx++
        }
    }

    fun expandTilde(path: String): String {
        val trimmed = path.trim()
        val userHome = System.getProperty("user.home") ?: ""
        return if (trimmed.startsWith("~/")) {
            userHome + trimmed.removePrefix("~")
        } else if (trimmed == "~") {
            userHome
        } else {
            trimmed
        }
    }

    fun resolveDatabaseFile(): File? {
        return resolveDatabaseFiles().firstOrNull()
    }

    fun resolveDatabaseFiles(): List<File> {
        val path = explicitDatabasePath ?: pathProvider?.invoke()
        if (!path.isNullOrBlank()) {
            val tokens = path.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
            val resolved = mutableListOf<File>()
            for (token in tokens) {
                val expanded = expandTilde(token)
                val f = File(expanded)
                if (f.exists()) {
                    if (f.isDirectory) {
                        val dbFiles = f.listFiles { file ->
                            file.isFile && file.extension.equals("db", ignoreCase = true)
                                && !file.name.contains("backup", ignoreCase = true)
                                && !file.name.contains("sync_", ignoreCase = true)
                                && !file.name.startsWith(".")
                        }?.sortedBy { it.name.lowercase() }
                        if (dbFiles != null) {
                            resolved.addAll(dbFiles)
                        }
                    } else if (f.isFile) {
                        resolved.add(f)
                    }
                }
            }
            return resolved.distinctBy { it.absolutePath }
        }

        System.getProperty("omnix.db.path")?.let {
            val f = File(expandTilde(it))
            if (f.exists()) {
                if (f.isDirectory) {
                    val dbFiles = f.listFiles { file -> file.isFile && file.extension.equals("db", ignoreCase = true) }?.toList()
                    if (!dbFiles.isNullOrEmpty()) return dbFiles
                } else if (f.isFile) {
                    return listOf(f)
                }
            }
        }

        System.getenv("OMNIX_DB_PATH")?.let {
            val f = File(expandTilde(it))
            if (f.exists()) {
                if (f.isDirectory) {
                    val dbFiles = f.listFiles { file -> file.isFile && file.extension.equals("db", ignoreCase = true) }?.toList()
                    if (!dbFiles.isNullOrEmpty()) return dbFiles
                } else if (f.isFile) {
                    return listOf(f)
                }
            }
        }

        val userHome = System.getProperty("user.home") ?: ""
        val os = System.getProperty("os.name", "").lowercase()

        // Check standard Omnix Databases folder: ~/Documents/Omnix/Data/Databases
        val standardDbDir = File(userHome, "Documents/Omnix/Data/Databases")
        if (standardDbDir.exists() && standardDbDir.isDirectory) {
            val dbFiles = standardDbDir.listFiles { file ->
                file.isFile && file.extension.equals("db", ignoreCase = true)
                    && !file.name.contains("backup", ignoreCase = true)
                    && !file.name.contains("sync_", ignoreCase = true)
                    && !file.name.startsWith(".")
            }?.sortedBy { it.name.lowercase() }
            if (!dbFiles.isNullOrEmpty()) {
                return dbFiles
            }
        }

        val candidates = when {
            os.contains("win") -> {
                val appData = System.getenv("APPDATA") ?: "$userHome/AppData/Roaming"
                listOf(
                    File(userHome, "Documents/Omnix/Data/Databases/omnix.db"),
                    File(userHome, "Documents/Omnix/omnix.db"),
                    File(appData, "omnix/omnix.db"),
                    File(userHome, ".omnix/omnix.db"),
                    File(userHome, ".local/share/omnix/omnix.db"),
                    File(userHome, "Documents/Omnix/Data/Databases/warehouse.db"),
                )
            }
            os.contains("mac") -> {
                listOf(
                    File(userHome, "Documents/Omnix/Data/Databases/omnix.db"),
                    File(userHome, "Documents/Omnix/omnix.db"),
                    File(userHome, "Library/Application Support/omnix/omnix.db"),
                    File(userHome, ".local/share/omnix/omnix.db"),
                    File(userHome, ".omnix/omnix.db"),
                    File(userHome, "Documents/Omnix/Data/Databases/warehouse.db"),
                )
            }
            else -> {
                listOf(
                    File(userHome, "Documents/Omnix/Data/Databases/omnix.db"),
                    File(userHome, "Documents/Omnix/omnix.db"),
                    File(userHome, ".local/share/omnix/omnix.db"),
                    File(userHome, ".omnix/omnix.db"),
                    File(userHome, "Documents/Omnix/Data/Databases/warehouse.db"),
                    File(userHome, ".local/share/omnix/warehouse.db"),
                )
            }
        }

        val found = candidates.firstOrNull { it.exists() && it.isFile }
        return if (found != null) listOf(found) else emptyList()
    }

    fun <T> withConnection(file: File, block: (Connection) -> T): T? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        val key = try {
            file.canonicalPath
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to canonicalize warehouse DB path '${file.path}': ${e.message ?: e::class.simpleName}", e)
            file.absolutePath
        }
        val managed = managedConnections.computeIfAbsent(key) { ManagedConnection() }
        return managed.lock.withLock {
            var conn = managed.connection
            if (conn == null || isConnectionClosed(conn)) {
                conn = openConfiguredConnection(file)
                managed.connection = conn
            }
            try {
                block(conn)
            } finally {
                try {
                    if (!conn.isClosed && !conn.autoCommit) {
                        try {
                            conn.rollback()
                        } catch (re: Exception) {
                            BackofficeLogger.warn("WarehouseLocator", "Rollback failed during connection cleanup for '${file.name}': ${re.message ?: re::class.simpleName}", re)
                        }
                        conn.autoCommit = true
                    }
                } catch (e: Exception) {
                    BackofficeLogger.warn("WarehouseLocator", "Cleanup/rollback failed for '${file.name}': ${e.message}", e)
                    try {
                        conn.close()
                    } catch (ce: Exception) {
                        BackofficeLogger.warn("WarehouseLocator", "Close failed after cleanup error: ${ce.message}", ce)
                    }
                    managed.connection = null
                }
            }
        }
    }

    private fun isConnectionClosed(conn: Connection): Boolean = try {
        conn.isClosed
    } catch (e: Exception) {
        BackofficeLogger.warn("WarehouseLocator", "Failed to inspect warehouse connection closed state: ${e.message ?: e::class.simpleName}", e)
        true
    }

    private fun openConfiguredConnection(file: File): Connection {
        val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        connectionsOpenedCount.incrementAndGet()
        conn.createStatement().use { stmt ->
            if (walInitializedFiles.add(file.absolutePath)) {
                stmt.execute("PRAGMA journal_mode = WAL;")
            }
            stmt.execute("PRAGMA synchronous = NORMAL;")
            stmt.execute("PRAGMA temp_store = MEMORY;")
            stmt.execute("PRAGMA busy_timeout = 5000;")
            stmt.execute("PRAGMA foreign_keys = ON;")
        }
        return conn
    }

    fun getSchemaCapabilities(file: File, conn: Connection): WarehouseSchemaCapabilities {
        val key = try {
            file.canonicalPath
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to canonicalize warehouse DB path '${file.path}': ${e.message ?: e::class.simpleName}", e)
            file.absolutePath
        }
        val currentVersion = readSchemaVersion(conn)
        val cached = schemaCache[key]
        if (cached != null && cached.schemaVersion == currentVersion) {
            return cached
        }
        schemaProbesCount.incrementAndGet()
        val hasFinancial = hasTable(conn, "inventory_item_financial")
        val hasStorefront = hasTable(conn, "inventory_item_storefront")
        val hasCountry = hasTable(conn, "country")
        val capabilities = WarehouseSchemaCapabilities(
            schemaVersion = currentVersion,
            hasCountryDefaultChannel = hasCountry && hasColumn(conn, "country", "default_channel"),
            hasLocationTables = hasTable(conn, "inventory_item_location_quantity") && hasTable(conn, "location"),
            hasFinancialTable = hasFinancial,
            hasFinancialPurchasePrice = hasFinancial && hasColumn(conn, "inventory_item_financial", "purchase_price"),
            hasFinancialSoldPrice = hasFinancial && hasColumn(conn, "inventory_item_financial", "sold_price"),
            hasFinancialCurrency = hasFinancial && hasColumn(conn, "inventory_item_financial", "currency"),
            hasInventoryItemTable = hasTable(conn, "inventory_item"),
            hasStorefrontTable = hasStorefront,
            hasStorefrontTargetChannel = hasStorefront && hasColumn(conn, "inventory_item_storefront", "target_channel"),
            hasStorefrontUpdatedAt = hasStorefront && hasColumn(conn, "inventory_item_storefront", "updated_at"),
            hasNoteTable = hasTable(conn, "inventory_item_note"),
            hasCountryTable = hasCountry,
            hasCountryDisplayName = hasCountry && hasColumn(conn, "country", "display_name"),
            hasReferenceUpdatedAt = hasColumn(conn, "reference_item", "updated_at"),
            hasReferenceFaceValueInscription = hasColumn(conn, "reference_item", "face_value_inscription"),
        )
        schemaCache[key] = capabilities
        return capabilities
    }

    private fun readSchemaVersion(conn: Connection): Int {
        return try {
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA schema_version").use { rs ->
                    if (rs.next()) rs.getInt(1) else -1
                }
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to read SQLite schema_version: ${e.message ?: e::class.simpleName}", e)
            -1
        }
    }

    fun itemExists(conn: Connection, inventoryItemId: String): Boolean {
        return try {
            val sql = "SELECT 1 FROM inventory_item WHERE id = ? LIMIT 1"
            conn.prepareStatement(sql).use { stmt ->
                stmt.setString(1, inventoryItemId)
                val rs = stmt.executeQuery()
                rs.next()
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to check existence of warehouse item '$inventoryItemId': ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    fun hasTable(conn: Connection, table: String): Boolean {
        return try {
            conn.prepareStatement("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?").use { stmt ->
                stmt.setString(1, table)
                val rs = stmt.executeQuery()
                rs.next()
            }
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to probe table '$table': ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    fun getStorageLocationColumn(c: Connection): String {
        return if (hasTable(c, "inventory_item_location_quantity") && hasTable(c, "location")) {
            "(SELECT GROUP_CONCAT(loc.name, ', ') FROM inventory_item_location_quantity iilq JOIN location loc ON iilq.location_id = loc.id WHERE iilq.inventory_item_id = ii.id) AS storage_location"
        } else {
            "NULL AS storage_location"
        }
    }

    fun hasColumn(conn: Connection, table: String, column: String): Boolean {
        return try {
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info($table)").use { rs ->
                    while (rs.next()) {
                        if (rs.getString("name").equals(column, ignoreCase = true)) return true
                    }
                }
            }
            false
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to probe column '$table.$column': ${e.message ?: e::class.simpleName}", e)
            false
        }
    }

    fun readOmnixDesktopApiPort(): Int? = readLocalOmnixDesktopApiPort()

    fun isOmnixSellingIntegrationEnabled(): Boolean {
        sellingEnabledProvider?.let { return it() }
        val path = explicitDatabasePath
        val tmpDir = System.getProperty("java.io.tmpdir")?.trimEnd('/', '\\') ?: "/tmp"
        if (!path.isNullOrBlank() && (path.startsWith("/tmp/") || path.startsWith(tmpDir))) return true
        return try {
            val prefs = java.util.prefs.Preferences.userRoot().node("omnix_settings")
            try {
                prefs.sync()
            } catch (e: Exception) {
                BackofficeLogger.warn("WarehouseLocator", "Preferences.sync() failed for omnix_settings: ${e.message ?: e::class.simpleName}", e)
            }
            val raw = prefs.get("selling.enabled", "true")
            raw.toBooleanStrictOrNull() ?: true
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to read selling.enabled preference, defaulting to true: ${e.message ?: e::class.simpleName}", e)
            true
        }
    }

    fun parseDateNum(dateStr: String?): Int? {
        if (dateStr.isNullOrBlank()) return null
        return try {
            val date = LocalDate.parse(dateStr.take(10), DateTimeFormatter.ISO_LOCAL_DATE)
            date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseLocator", "Failed to parse warehouse ISO date '$dateStr': ${e.message ?: e::class.simpleName}", e)
            null
        }
    }
}
