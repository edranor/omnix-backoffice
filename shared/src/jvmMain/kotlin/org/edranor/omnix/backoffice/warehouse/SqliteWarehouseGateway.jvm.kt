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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.platform.FilesystemPermissionHardener
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.storefront.domain.JurisdictionPolicy
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

class SqliteWarehouseGateway(
    private var explicitDatabasePath: String? = null,
    private val pathProvider: (() -> String?)? = null,
    private val sellingEnabledProvider: (() -> Boolean)? = null,
) : WarehouseGateway {

    private val json = Json { ignoreUnknownKeys = true }
    private val walInitializedFiles = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun isValidImageMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return true
        }
        // GIF: GIF87a / GIF89a
        if (bytes.size >= 6 &&
            bytes[0] == 0x47.toByte() &&
            bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x38.toByte() &&
            (bytes[4] == 0x37.toByte() || bytes[4] == 0x39.toByte()) &&
            bytes[5] == 0x61.toByte()
        ) {
            return true
        }
        // WebP: RIFF....WEBP
        if (bytes.size >= 12 &&
            bytes[0] == 0x52.toByte() &&
            bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() &&
            bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() &&
            bytes[11] == 0x50.toByte()
        ) {
            return true
        }
        return false
    }

    private fun readConfinedImageFile(dbFile: File, rawPath: String?): ByteArray? {
        if (rawPath.isNullOrBlank()) return null
        return try {
            val allowedRoot = dbFile.canonicalFile.parentFile ?: return null
            val rootPrefix = allowedRoot.canonicalPath.trimEnd(File.separatorChar) + File.separator
            val candidate = File(rawPath).let { if (it.isAbsolute) it else File(allowedRoot, rawPath) }
            if (Files.isSymbolicLink(candidate.toPath())) return null
            val canonicalCandidate = candidate.canonicalFile
            if (!canonicalCandidate.path.startsWith(rootPrefix)) return null
            if (!canonicalCandidate.exists() || !canonicalCandidate.isFile || !canonicalCandidate.canRead()) return null
            val size = canonicalCandidate.length()
            if (size <= 0L || size > 25L * 1024L * 1024L) return null
            canonicalCandidate.readBytes().takeIf { isValidImageMagic(it) }
        } catch (_: Exception) {
            null
        }
    }

    override fun setDatabasePath(path: String?) {
        this.explicitDatabasePath = path
    }

    override fun getResolvedDatabasePath(): String? {
        val files = resolveDatabaseFiles()
        if (files.isEmpty()) return null
        if (files.size == 1) return files.first().absolutePath
        val parent = files.first().parentFile
        if (parent != null && files.all { it.parentFile?.absolutePath == parent.absolutePath }) {
            return parent.absolutePath
        }
        return files.joinToString(", ") { it.absolutePath }
    }

    override fun getResolvedDatabaseNames(): List<String> {
        return resolveDatabaseFiles().map { it.name }
    }

    override fun getConnectedDatabaseFiles(): List<File> {
        return resolveDatabaseFiles()
    }

    override suspend fun snapshotConnectedDatabases(targetDir: File): Result<List<File>> =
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
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun deduplicateSnapshotName(rawName: String, usedNames: MutableSet<String>): String {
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

    private fun expandTilde(path: String): String {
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

    private fun getConnection(file: File): Connection? {
        if (!file.exists() || !file.isFile || !file.canRead()) return null
        val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
        conn.createStatement().use { stmt ->
            if (walInitializedFiles.add(file.absolutePath)) {
                stmt.execute("PRAGMA journal_mode = WAL;")
            }
            stmt.execute("PRAGMA busy_timeout = 5000;")
            stmt.execute("PRAGMA foreign_keys = ON;")
        }
        return conn
    }

    private fun getConnection(): Connection? {
        val file = resolveDatabaseFile() ?: return null
        return getConnection(file)
    }

    private fun itemExists(conn: Connection, inventoryItemId: String): Boolean {
        return try {
            val sql = "SELECT 1 FROM inventory_item WHERE id = ? LIMIT 1"
            conn.prepareStatement(sql).use { stmt ->
                stmt.setString(1, inventoryItemId)
                val rs = stmt.executeQuery()
                rs.next()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun hasTable(conn: Connection, table: String): Boolean {
        return try {
            conn.prepareStatement("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?").use { stmt ->
                stmt.setString(1, table)
                val rs = stmt.executeQuery()
                rs.next()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun getStorageLocationColumn(c: Connection): String {
        return if (hasTable(c, "inventory_item_location_quantity") && hasTable(c, "location")) {
            "(SELECT GROUP_CONCAT(loc.name, ', ') FROM inventory_item_location_quantity iilq JOIN location loc ON iilq.location_id = loc.id WHERE iilq.inventory_item_id = ii.id) AS storage_location"
        } else {
            "NULL AS storage_location"
        }
    }

    private fun hasColumn(conn: Connection, table: String, column: String): Boolean {
        return try {
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info($table)").use { rs ->
                    while (rs.next()) {
                        if (rs.getString("name").equals(column, ignoreCase = true)) return true
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (!isOmnixSellingIntegrationEnabled()) return@withContext false
        val files = resolveDatabaseFiles()
        files.isNotEmpty() && files.any { it.canRead() }
    }

    override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val item = conn.use { c ->
                val countryDefaultCol = if (hasColumn(c, "country", "default_channel")) {
                    "cnt.default_channel AS country_default_channel"
                } else {
                    "NULL AS country_default_channel"
                }
                val storageLocationCol = getStorageLocationColumn(c)
                val hasFinancial = hasTable(c, "inventory_item_financial")
                val askingPriceCol = if (hasFinancial) {
                    "COALESCE(s.asking_price, iif.current_value) AS asking_price"
                } else {
                    "s.asking_price"
                }
                val purchasePriceCol = if (hasFinancial && hasColumn(c, "inventory_item_financial", "purchase_price")) {
                    "iif.purchase_price AS purchase_price"
                } else {
                    "NULL AS purchase_price"
                }
                val soldPriceCol = if (hasFinancial && hasColumn(c, "inventory_item_financial", "sold_price")) {
                    "iif.sold_price AS sold_price"
                } else {
                    "NULL AS sold_price"
                }
                val financialJoin = if (hasFinancial) {
                    "LEFT JOIN inventory_item_financial iif ON ii.id = iif.inventory_item_id"
                } else {
                    ""
                }
                val sql = """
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
                        ri.face_value_inscription,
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
                    WHERE ii.id = ?
                """.trimIndent()

                c.prepareStatement(sql).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    if (rs.next()) {
                        val summary = mapRowToSummary(rs)
                        val images = loadImagesForConn(c, inventoryItemId)
                        val summaryWithImages = summary.copy(images = images)
                        val hasValidationIssues = summaryWithImages.validationIssues(allowZeroPrice = false).isNotEmpty()
                        val isFatalIssue = images.isEmpty() || (summary.askingPrice ?: summary.purchasePrice ?: 0.0) <= 0.0
                        val finalStatus = if ((summary.status == "FOR_SALE" || summary.status == "FOR_SALE_INVALID" || summary.status == "FOR_SALE_VALIDATION") &&
                            hasValidationIssues &&
                            (isFatalIssue || summary.storefrontStatus != "ACTIVE")
                        ) {
                            "FOR_SALE_INVALID"
                        } else if ((summary.status == "FOR_SALE_INVALID" || summary.status == "FOR_SALE_VALIDATION") &&
                            !hasValidationIssues &&
                            summary.storefrontStatus != "ERROR"
                        ) {
                            try {
                                c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { uStmt ->
                                    uStmt.setString(1, summary.inventoryItemId)
                                    uStmt.executeUpdate()
                                }
                            } catch (_: Exception) {}
                            "FOR_SALE"
                        } else {
                            summary.status
                        }
                        val finalStorefrontStatus = if (images.isEmpty() && summary.storefrontStatus == "ACTIVE") {
                            "ERROR"
                        } else {
                            summary.storefrontStatus
                        }
                        summaryWithImages.copy(status = finalStatus, storefrontStatus = finalStorefrontStatus)
                    } else null
                }
            }
            if (item != null) return@withContext item
        }
        null
    }

    private fun isOmnixSellingIntegrationEnabled(): Boolean {
        sellingEnabledProvider?.let { return it() }
        val path = explicitDatabasePath
        val tmpDir = System.getProperty("java.io.tmpdir")?.trimEnd('/', '\\') ?: "/tmp"
        if (!path.isNullOrBlank() && (path.startsWith("/tmp/") || path.startsWith(tmpDir))) return true
        return try {
            val prefs = java.util.prefs.Preferences.userRoot().node("omnix_settings")
            try {
                prefs.sync()
            } catch (_: Exception) {
            }
            val raw = prefs.get("selling.enabled", "true")
            raw.toBooleanStrictOrNull() ?: true
        } catch (_: Exception) {
            true
        }
    }

    override suspend fun getItemsForSale(): List<WarehouseItemSummary> = withContext(Dispatchers.IO) {
        if (!isOmnixSellingIntegrationEnabled()) return@withContext emptyList()
        val files = resolveDatabaseFiles()
        val allItems = mutableListOf<WarehouseItemSummary>()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                val countryDefaultCol = if (hasColumn(c, "country", "default_channel")) {
                    "cnt.default_channel AS country_default_channel"
                } else {
                    "NULL AS country_default_channel"
                }
                val storageLocationCol = getStorageLocationColumn(c)
                val hasFinancial = hasTable(c, "inventory_item_financial")
                val askingPriceCol = if (hasFinancial) {
                    "COALESCE(s.asking_price, iif.current_value) AS asking_price"
                } else {
                    "s.asking_price"
                }
                val purchasePriceCol = if (hasFinancial && hasColumn(c, "inventory_item_financial", "purchase_price")) {
                    "iif.purchase_price AS purchase_price"
                } else {
                    "NULL AS purchase_price"
                }
                val soldPriceCol = if (hasFinancial && hasColumn(c, "inventory_item_financial", "sold_price")) {
                    "iif.sold_price AS sold_price"
                } else {
                    "NULL AS sold_price"
                }
                val financialJoin = if (hasFinancial) {
                    "LEFT JOIN inventory_item_financial iif ON ii.id = iif.inventory_item_id"
                } else {
                    ""
                }
                val sql = """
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
                        ri.face_value_inscription,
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
                    WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
                    ORDER BY ii.id DESC
                """.trimIndent()

                val imagesByItem = loadImagesMapForForSaleItems(c)
                val healedIds = mutableListOf<String>()
                val invalidatedIds = mutableListOf<String>()
                val missingImageStorefrontIds = mutableListOf<String>()
                c.prepareStatement(sql).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val summary = mapRowToSummary(rs)
                        val images = imagesByItem[summary.inventoryItemId] ?: emptyList()
                        val summaryWithImages = summary.copy(images = images)
                        val hasValidationIssues = summaryWithImages.validationIssues(allowZeroPrice = false).isNotEmpty()
                        val isFatalIssue = images.isEmpty() || (summary.askingPrice ?: summary.purchasePrice ?: 0.0) <= 0.0
                        val finalStatus = if ((summary.status == "FOR_SALE" || summary.status == "FOR_SALE_INVALID" || summary.status == "FOR_SALE_VALIDATION") &&
                            hasValidationIssues &&
                            (isFatalIssue || summary.storefrontStatus != "ACTIVE")
                        ) {
                            if (summary.status != "FOR_SALE_INVALID") {
                                invalidatedIds.add(summary.inventoryItemId)
                            }
                            "FOR_SALE_INVALID"
                        } else if ((summary.status == "FOR_SALE_INVALID" || summary.status == "FOR_SALE_VALIDATION") &&
                            !hasValidationIssues &&
                            summary.storefrontStatus != "ERROR"
                        ) {
                            healedIds.add(summary.inventoryItemId)
                            "FOR_SALE"
                        } else {
                            summary.status
                        }
                        val finalStorefrontStatus = if (images.isEmpty() && summary.storefrontStatus == "ACTIVE") {
                            missingImageStorefrontIds.add(summary.inventoryItemId)
                            "ERROR"
                        } else {
                            summary.storefrontStatus
                        }
                        allItems.add(summaryWithImages.copy(status = finalStatus, storefrontStatus = finalStorefrontStatus))
                    }
                }
                if (invalidatedIds.isNotEmpty()) {
                    try {
                        c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE_INVALID' WHERE id = ?").use { uStmt ->
                            for (id in invalidatedIds) {
                                uStmt.setString(1, id)
                                uStmt.addBatch()
                            }
                            uStmt.executeBatch()
                        }
                    } catch (_: Exception) {}
                }
                if (missingImageStorefrontIds.isNotEmpty()) {
                    try {
                        c.prepareStatement("UPDATE inventory_item_storefront SET listing_status = 'ERROR', last_error_message = 'Missing Image(s)' WHERE inventory_item_id = ?").use { sStmt ->
                            for (id in missingImageStorefrontIds) {
                                sStmt.setString(1, id)
                                sStmt.addBatch()
                            }
                            sStmt.executeBatch()
                        }
                    } catch (_: Exception) {}
                }
                if (healedIds.isNotEmpty()) {
                    try {
                        c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { uStmt ->
                            for (id in healedIds) {
                                uStmt.setString(1, id)
                                uStmt.addBatch()
                            }
                            uStmt.executeBatch()
                        }
                    } catch (_: Exception) {}
                }
            }
        }
        allItems
    }

    private fun loadImagesMapForForSaleItems(conn: Connection): Map<String, List<WarehouseImageInfo>> {
        val map = mutableMapOf<String, MutableList<WarehouseImageInfo>>()
        val sqlWithFilename = """
            SELECT 
                iii.inventory_item_id,
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order,
                iii.original_filename
            FROM inventory_item_image iii
            INNER JOIN inventory_item ii ON iii.inventory_item_id = ii.id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        val sqlWithoutFilename = """
            SELECT 
                iii.inventory_item_id,
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order
            FROM inventory_item_image iii
            INNER JOIN inventory_item ii ON iii.inventory_item_id = ii.id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        try {
            conn.prepareStatement(sqlWithFilename).use { stmt ->
                val rs = stmt.executeQuery()
                while (rs.next()) {
                    val itemId = rs.getString("inventory_item_id")
                    val isPrim = rs.getInt("is_primary") == 1
                    map.getOrPut(itemId) { mutableListOf() }.add(
                        WarehouseImageInfo(
                            hash = rs.getString("image_hash"),
                            caption = rs.getString("caption"),
                            filePath = rs.getString("original_filename"),
                            isPrimary = isPrim,
                            role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                        )
                    )
                }
            }
        } catch (_: Exception) {
            try {
                conn.prepareStatement(sqlWithoutFilename).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val itemId = rs.getString("inventory_item_id")
                        val isPrim = rs.getInt("is_primary") == 1
                        map.getOrPut(itemId) { mutableListOf() }.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = null,
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            )
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        // Fall back to reference_item_image for any for-sale items that didn't have inventory images
        val refSqlWithFilename = """
            SELECT 
                ii.id AS inventory_item_id,
                rii.image_hash,
                rii.caption,
                rii.is_primary,
                rii.sort_order,
                rii.original_filename
            FROM reference_item_image rii
            INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY rii.is_primary DESC, rii.sort_order ASC
        """.trimIndent()

        val refSqlWithoutFilename = """
            SELECT 
                ii.id AS inventory_item_id,
                rii.image_hash,
                rii.caption,
                rii.is_primary,
                rii.sort_order
            FROM reference_item_image rii
            INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY rii.is_primary DESC, rii.sort_order ASC
        """.trimIndent()

        val itemsWithInventoryImages = map.keys.toSet()
        try {
            conn.prepareStatement(refSqlWithFilename).use { stmt ->
                collectReferenceFallbackImages(
                    rs = stmt.executeQuery(),
                    itemsWithInventoryImages = itemsWithInventoryImages,
                    map = map,
                    includeFilename = true,
                )
            }
        } catch (_: Exception) {
            try {
                conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                    collectReferenceFallbackImages(
                        rs = stmt.executeQuery(),
                        itemsWithInventoryImages = itemsWithInventoryImages,
                        map = map,
                        includeFilename = false,
                    )
                }
            } catch (_: Exception) {}
        }

        return map
    }

    private fun collectReferenceFallbackImages(
        rs: ResultSet,
        itemsWithInventoryImages: Set<String>,
        map: MutableMap<String, MutableList<WarehouseImageInfo>>,
        includeFilename: Boolean,
    ) {
        while (rs.next()) {
            val itemId = rs.getString("inventory_item_id")
            if (itemId !in itemsWithInventoryImages) {
                val hash = rs.getString("image_hash")
                val isPrim = rs.getInt("is_primary") == 1
                val itemImages = map.getOrPut(itemId) { mutableListOf() }
                if (itemImages.none { it.hash == hash }) {
                    itemImages.add(
                        WarehouseImageInfo(
                            hash = hash,
                            caption = rs.getString("caption"),
                            filePath = if (includeFilename) rs.getString("original_filename") else null,
                            isPrimary = isPrim,
                            role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                        ),
                    )
                }
            }
        }
    }

    override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val list = conn.use { c -> loadImagesForConn(c, inventoryItemId) }
            if (list.isNotEmpty()) return@withContext list
        }
        emptyList()
    }

    private fun loadImagesForConn(conn: Connection, inventoryItemId: String): List<WarehouseImageInfo> {
        val list = mutableListOf<WarehouseImageInfo>()
        val sqlWithFilename = """
            SELECT 
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order,
                iii.original_filename
            FROM inventory_item_image iii
            WHERE iii.inventory_item_id = ?
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        val sqlWithoutFilename = """
            SELECT 
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order
            FROM inventory_item_image iii
            WHERE iii.inventory_item_id = ?
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        try {
            conn.prepareStatement(sqlWithFilename).use { stmt ->
                stmt.setString(1, inventoryItemId)
                val rs = stmt.executeQuery()
                while (rs.next()) {
                    val isPrim = rs.getInt("is_primary") == 1
                    list.add(
                        WarehouseImageInfo(
                            hash = rs.getString("image_hash"),
                            caption = rs.getString("caption"),
                            filePath = rs.getString("original_filename"),
                            isPrimary = isPrim,
                            role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                        )
                    )
                }
            }
        } catch (_: Exception) {
            try {
                conn.prepareStatement(sqlWithoutFilename).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val isPrim = rs.getInt("is_primary") == 1
                        list.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = null,
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            )
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        if (list.isEmpty()) {
            val refSqlWithFilename = """
                SELECT 
                    rii.image_hash,
                    rii.caption,
                    rii.is_primary,
                    rii.sort_order,
                    rii.original_filename
                FROM reference_item_image rii
                JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                WHERE ii.id = ?
                ORDER BY rii.is_primary DESC, rii.sort_order ASC
            """.trimIndent()

            val refSqlWithoutFilename = """
                SELECT 
                    rii.image_hash,
                    rii.caption,
                    rii.is_primary,
                    rii.sort_order
                FROM reference_item_image rii
                JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                WHERE ii.id = ?
                ORDER BY rii.is_primary DESC, rii.sort_order ASC
            """.trimIndent()

            try {
                conn.prepareStatement(refSqlWithFilename).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val isPrim = rs.getInt("is_primary") == 1
                        list.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = rs.getString("original_filename"),
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            ),
                        )
                    }
                }
            } catch (_: Exception) {
                try {
                    conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val isPrim = rs.getInt("is_primary") == 1
                            list.add(
                                WarehouseImageInfo(
                                    hash = rs.getString("image_hash"),
                                    caption = rs.getString("caption"),
                                    filePath = null,
                                    isPrimary = isPrim,
                                    role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                                ),
                            )
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        return list
    }

    override suspend fun getImageBytes(hash: String): ByteArray? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val bytes = conn.use { c ->
                var found: ByteArray? = null
                try {
                    c.prepareStatement("SELECT image_data FROM images WHERE hash = ?").use { stmt ->
                        stmt.setString(1, hash)
                        val rs = stmt.executeQuery()
                        if (rs.next()) {
                            val blob = rs.getBytes("image_data")
                            if (blob != null && blob.isNotEmpty()) {
                                found = blob
                            }
                        }
                    }
                } catch (_: Exception) {
                    try {
                        c.prepareStatement("SELECT path, data FROM images WHERE hash = ?").use { stmt ->
                            stmt.setString(1, hash)
                            val rs = stmt.executeQuery()
                            if (rs.next()) {
                                val path = rs.getString("path")
                                found = readConfinedImageFile(file, path)
                                if (found == null) {
                                    val blob = rs.getBytes("data")
                                    if (blob != null && blob.isNotEmpty()) {
                                        found = blob
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
                found
            }
            if (bytes != null) return@withContext bytes
        }
        null
    }

    override suspend fun getImageBytesBatch(hashes: List<String>): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val uniqueHashes = hashes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (uniqueHashes.isEmpty()) return@withContext emptyMap()
        val result = mutableMapOf<String, ByteArray>()
        val files = resolveDatabaseFiles()
        for (file in files) {
            val remaining = uniqueHashes.filterNot { result.containsKey(it) }
            if (remaining.isEmpty()) break
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                for (chunk in remaining.chunked(50)) {
                    val placeholders = chunk.joinToString(",") { "?" }
                    try {
                        c.prepareStatement("SELECT hash, image_data FROM images WHERE hash IN ($placeholders)").use { stmt ->
                            chunk.forEachIndexed { idx, h -> stmt.setString(idx + 1, h) }
                            val rs = stmt.executeQuery()
                            while (rs.next()) {
                                val h = rs.getString("hash") ?: continue
                                val blob = rs.getBytes("image_data")
                                if (blob != null && blob.isNotEmpty()) {
                                    result[h] = blob
                                }
                            }
                        }
                    } catch (_: Exception) {
                        try {
                            c.prepareStatement("SELECT hash, path, data FROM images WHERE hash IN ($placeholders)").use { stmt ->
                                chunk.forEachIndexed { idx, h -> stmt.setString(idx + 1, h) }
                                val rs = stmt.executeQuery()
                                while (rs.next()) {
                                    val h = rs.getString("hash") ?: continue
                                    val path = rs.getString("path")
                                    var found = readConfinedImageFile(file, path)
                                    if (found == null) {
                                        val blob = rs.getBytes("data")
                                        if (blob != null && blob.isNotEmpty()) {
                                            found = blob
                                        }
                                    }
                                    if (found != null) {
                                        result[h] = found
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        result
    }

    override suspend fun markItemSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String,
        soldTo: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                c.autoCommit = false
                try {
                    val dateNum = parseDateNum(soldDate)

                    val updateItemSql = """
                        UPDATE inventory_item
                        SET status = 'SOLD',
                            sold_date = ?,
                            sold_date_num = ?,
                            sold_to = ?
                        WHERE id = ?
                    """.trimIndent()
                    c.prepareStatement(updateItemSql).use { stmt ->
                        stmt.setString(1, soldDate)
                        if (dateNum != null) stmt.setInt(2, dateNum) else stmt.setNull(2, java.sql.Types.INTEGER)
                        stmt.setString(3, soldTo)
                        stmt.setString(4, inventoryItemId)
                        stmt.executeUpdate()
                    }

                    val updateStorefrontSql = """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'SOLD', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'SOLD',
                            updated_at = CURRENT_TIMESTAMP
                    """.trimIndent()
                    c.prepareStatement(updateStorefrontSql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }

                    if (soldPrice != null &&
                        hasTable(c, "inventory_item_financial") &&
                        hasColumn(c, "inventory_item_financial", "sold_price")
                    ) {
                        val updatedRows = c.prepareStatement(
                            "UPDATE inventory_item_financial SET sold_price = ? WHERE inventory_item_id = ?"
                        ).use { stmt ->
                            stmt.setDouble(1, soldPrice)
                            stmt.setString(2, inventoryItemId)
                            stmt.executeUpdate()
                        }
                        if (updatedRows == 0) {
                            val hasCurr = hasColumn(c, "inventory_item_financial", "currency")
                            val insertSql = if (hasCurr) {
                                "INSERT INTO inventory_item_financial (inventory_item_id, sold_price, currency) VALUES (?, ?, 'GBP')"
                            } else {
                                "INSERT INTO inventory_item_financial (inventory_item_id, sold_price) VALUES (?, ?)"
                            }
                            c.prepareStatement(insertSql).use { stmt ->
                                stmt.setString(1, inventoryItemId)
                                stmt.setDouble(2, soldPrice)
                                stmt.executeUpdate()
                            }
                        }
                    }

                    c.commit()
                    true
                } catch (_: Exception) {
                    c.rollback()
                    false
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun markItemReserved(inventoryItemId: String): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                c.autoCommit = false
                try {
                    try {
                        c.prepareStatement("UPDATE inventory_item SET status = 'RESERVED' WHERE id = ?").use { stmt ->
                            stmt.setString(1, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (_: Exception) {
                        // Table constraint might not include RESERVED in older unmigrated schema
                    }

                    val sql = """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'RESERVED', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'RESERVED',
                            updated_at = CURRENT_TIMESTAMP
                    """.trimIndent()
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }
                    c.commit()
                    true
                } catch (_: Exception) {
                    c.rollback()
                    false
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun markItemActive(inventoryItemId: String): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                c.autoCommit = false
                try {
                    try {
                        c.prepareStatement("""
                            UPDATE inventory_item 
                            SET status = 'FOR_SALE',
                                sold_date = NULL,
                                sold_date_num = NULL,
                                sold_to = NULL
                            WHERE id = ?
                        """.trimIndent()).use { stmt ->
                            stmt.setString(1, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (_: Exception) {
                        try {
                            c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { stmt ->
                                stmt.setString(1, inventoryItemId)
                                stmt.executeUpdate()
                            }
                        } catch (_: Exception) {}
                    }

                    val sql = """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'ACTIVE', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'ACTIVE',
                            updated_at = CURRENT_TIMESTAMP
                    """.trimIndent()
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }
                    c.commit()
                    true
                } catch (_: Exception) {
                    c.rollback()
                    false
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun markItemStatus(
        inventoryItemId: String,
        status: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                val sql = "UPDATE inventory_item SET status = ? WHERE id = ?"
                c.prepareStatement(sql).use { stmt ->
                    stmt.setString(1, status)
                    stmt.setString(2, inventoryItemId)
                    stmt.executeUpdate() > 0
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun setItemChannelOverride(
        inventoryItemId: String,
        channelOverride: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val normOverride = ChannelPolicy.normalizeChannel(channelOverride)
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                var updated = false
                if (hasColumn(c, "inventory_item", "custom_attributes")) {
                    val existingMap = mutableMapOf<String, JsonElement>()
                    c.prepareStatement("SELECT custom_attributes FROM inventory_item WHERE id = ?").use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        val rs = stmt.executeQuery()
                        if (rs.next()) {
                            val raw = rs.getString(1)
                            if (!raw.isNullOrBlank()) {
                                try {
                                    val elem = json.parseToJsonElement(raw)
                                    if (elem is JsonObject) {
                                        existingMap.putAll(elem)
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    }
                    if (normOverride != null) {
                        existingMap["channel_override"] = JsonPrimitive(normOverride)
                    } else {
                        existingMap.remove("channel_override")
                    }
                    val serialized = json.encodeToString(JsonObject.serializer(), JsonObject(existingMap))
                    c.prepareStatement("UPDATE inventory_item SET custom_attributes = ? WHERE id = ?").use { stmt ->
                        stmt.setString(1, serialized)
                        stmt.setString(2, inventoryItemId)
                        updated = stmt.executeUpdate() > 0
                    }
                }
                if (normOverride != null && hasTable(c, "inventory_item_storefront") && hasColumn(c, "inventory_item_storefront", "target_channel")) {
                    try {
                        c.prepareStatement("UPDATE inventory_item_storefront SET target_channel = ?, updated_at = CURRENT_TIMESTAMP WHERE inventory_item_id = ?").use { stmt ->
                            stmt.setString(1, normOverride)
                            stmt.setString(2, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (_: Exception) {}
                }
                updated
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun addProvenanceNote(
        inventoryItemId: String,
        note: String,
        title: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val resolvedTitle = title ?: "Buyer Inquiry Provenance"
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                val nowStr = LocalDate.now().toString()
                val dateNum = parseDateNum(nowStr) ?: 0

                // Deduplicate identical notes on the same item by updating the timestamp instead of inserting duplicates
                val existingId = c.prepareStatement(
                    """
                    SELECT id FROM inventory_item_note
                    WHERE inventory_item_id = ? AND COALESCE(title, '') = ? AND content = ?
                    LIMIT 1
                    """.trimIndent()
                ).use { checkStmt ->
                    checkStmt.setString(1, inventoryItemId)
                    checkStmt.setString(2, resolvedTitle)
                    checkStmt.setString(3, note)
                    val rs = checkStmt.executeQuery()
                    if (rs.next()) rs.getString(1) else null
                }

                if (existingId != null) {
                    c.prepareStatement(
                        """
                        UPDATE inventory_item_note
                        SET note_date = ?, note_date_num = ?, updated_at = CURRENT_TIMESTAMP
                        WHERE id = ?
                        """.trimIndent()
                    ).use { updateStmt ->
                        updateStmt.setString(1, nowStr)
                        updateStmt.setInt(2, dateNum)
                        updateStmt.setString(3, existingId)
                        updateStmt.executeUpdate() > 0
                    }
                } else {
                    val id = UUID.randomUUID().toString()
                    val sql = """
                        INSERT INTO inventory_item_note (id, inventory_item_id, note_date, note_date_num, title, content, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """.trimIndent()
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, id)
                        stmt.setString(2, inventoryItemId)
                        stmt.setString(3, nowStr)
                        stmt.setInt(4, dateNum)
                        stmt.setString(5, resolvedTitle)
                        stmt.setString(6, note)
                        stmt.executeUpdate() > 0
                    }
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun clearSystemNotes(
        inventoryItemId: String?,
    ): Int = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        var deletedCount = 0
        val systemFilterCondition = """
            (
                title IN (
                    'Publishing Error',
                    'Publishing Pipeline Error',
                    'Validation Exception Dismissed',
                    'Item Placed on Hold',
                    'Hold Released',
                    'Buyer Inquiry Provenance'
                )
                OR title LIKE 'Validation Failed:%'
                OR title LIKE 'Listing Withdrawn:%'
                OR content LIKE 'Auto-publish rejected by storefront:%'
                OR content LIKE 'Storefront publishing rejected:%'
                OR content LIKE 'Publishing validation failed:%'
                OR content LIKE 'Auto-publish validation failed:%'
                OR content LIKE 'Listing update validation failed:%'
                OR content LIKE 'Validation exception dismissed%'
            )
        """.trimIndent()

        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                if (!hasTable(c, "inventory_item_note")) return@use
                val sql = if (!inventoryItemId.isNullOrBlank()) {
                    "DELETE FROM inventory_item_note WHERE inventory_item_id = ? AND $systemFilterCondition"
                } else {
                    "DELETE FROM inventory_item_note WHERE $systemFilterCondition"
                }
                c.prepareStatement(sql).use { stmt ->
                    if (!inventoryItemId.isNullOrBlank()) {
                        stmt.setString(1, inventoryItemId)
                    }
                    deletedCount += stmt.executeUpdate()
                }
            }
        }
        deletedCount
    }

    override suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
    ): Boolean = updateStorefrontTracking(
        inventoryItemId = inventoryItemId,
        storefrontListingId = storefrontListingId,
        sku = sku,
        status = status,
        askingPrice = askingPrice,
        showcaseUrl = showcaseUrl,
        lastErrorMessage = lastErrorMessage,
        targetChannel = null,
    )

    override suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
        targetChannel: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                val hasTargetChannelCol = hasColumn(c, "inventory_item_storefront", "target_channel")
                if (hasTargetChannelCol) {
                    val sql = """
                        INSERT INTO inventory_item_storefront (
                            inventory_item_id,
                            storefront_listing_id,
                            sku,
                            target_channel,
                            listing_status,
                            asking_price,
                            showcase_url,
                            last_error_message,
                            last_synced_at,
                            updated_at
                        ) VALUES (?, ?, ?, COALESCE(?, 'DIRECT'), ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            storefront_listing_id = COALESCE(excluded.storefront_listing_id, inventory_item_storefront.storefront_listing_id),
                            sku = COALESCE(excluded.sku, inventory_item_storefront.sku),
                            target_channel = CASE WHEN ? IS NOT NULL THEN excluded.target_channel ELSE inventory_item_storefront.target_channel END,
                            listing_status = excluded.listing_status,
                            asking_price = COALESCE(excluded.asking_price, inventory_item_storefront.asking_price),
                            showcase_url = COALESCE(excluded.showcase_url, inventory_item_storefront.showcase_url),
                            last_error_message = excluded.last_error_message,
                            last_synced_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                    """.trimIndent()
                    val normCh = ChannelPolicy.normalizeChannel(targetChannel)
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.setString(2, storefrontListingId)
                        stmt.setString(3, sku)
                        stmt.setString(4, normCh)
                        stmt.setString(5, status)
                        if (askingPrice != null) stmt.setDouble(6, askingPrice) else stmt.setNull(6, java.sql.Types.DOUBLE)
                        stmt.setString(7, showcaseUrl)
                        stmt.setString(8, lastErrorMessage)
                        stmt.setString(9, normCh)
                        stmt.executeUpdate() > 0
                    }
                } else {
                    val sql = """
                        INSERT INTO inventory_item_storefront (
                            inventory_item_id,
                            storefront_listing_id,
                            sku,
                            listing_status,
                            asking_price,
                            showcase_url,
                            last_error_message,
                            last_synced_at,
                            updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            storefront_listing_id = COALESCE(excluded.storefront_listing_id, inventory_item_storefront.storefront_listing_id),
                            sku = COALESCE(excluded.sku, inventory_item_storefront.sku),
                            listing_status = excluded.listing_status,
                            asking_price = COALESCE(excluded.asking_price, inventory_item_storefront.asking_price),
                            showcase_url = COALESCE(excluded.showcase_url, inventory_item_storefront.showcase_url),
                            last_error_message = excluded.last_error_message,
                            last_synced_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                    """.trimIndent()

                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.setString(2, storefrontListingId)
                        stmt.setString(3, sku)
                        stmt.setString(4, status)
                        if (askingPrice != null) stmt.setDouble(5, askingPrice) else stmt.setNull(5, java.sql.Types.DOUBLE)
                        stmt.setString(6, showcaseUrl)
                        stmt.setString(7, lastErrorMessage)
                        stmt.executeUpdate() > 0
                    }
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0
        val files = resolveDatabaseFiles()
        var updated = 0
        val sql = """
            INSERT INTO inventory_item_storefront (
                inventory_item_id,
                storefront_listing_id,
                sku,
                listing_status,
                asking_price,
                showcase_url,
                last_error_message,
                last_synced_at,
                updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            ON CONFLICT(inventory_item_id) DO UPDATE SET
                storefront_listing_id = COALESCE(excluded.storefront_listing_id, inventory_item_storefront.storefront_listing_id),
                sku = COALESCE(excluded.sku, inventory_item_storefront.sku),
                listing_status = excluded.listing_status,
                asking_price = COALESCE(excluded.asking_price, inventory_item_storefront.asking_price),
                showcase_url = COALESCE(excluded.showcase_url, inventory_item_storefront.showcase_url),
                last_error_message = excluded.last_error_message,
                last_synced_at = CURRENT_TIMESTAMP,
                updated_at = CURRENT_TIMESTAMP
        """.trimIndent()

        val ids = items.map { it.inventoryItemId }.distinct()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                if (!hasTable(c, "inventory_item") || !hasTable(c, "inventory_item_storefront")) return@use
                val existingIds = mutableSetOf<String>()
                for (chunk in ids.chunked(200)) {
                    val placeholders = chunk.joinToString(",") { "?" }
                    c.prepareStatement("SELECT id FROM inventory_item WHERE id IN ($placeholders)").use { qStmt ->
                        chunk.forEachIndexed { idx, id -> qStmt.setString(idx + 1, id) }
                        val rs = qStmt.executeQuery()
                        while (rs.next()) {
                            rs.getString(1)?.let { existingIds.add(it) }
                        }
                    }
                }
                val matchingItems = items.filter { it.inventoryItemId in existingIds }
                if (matchingItems.isEmpty()) return@use
                val prevAuto = c.autoCommit
                try {
                    c.autoCommit = false
                    c.prepareStatement(sql).use { stmt ->
                        for (it in matchingItems) {
                            stmt.setString(1, it.inventoryItemId)
                            stmt.setString(2, it.storefrontListingId)
                            stmt.setString(3, it.sku)
                            stmt.setString(4, it.status)
                            if (it.askingPrice != null) stmt.setDouble(5, it.askingPrice) else stmt.setNull(5, java.sql.Types.DOUBLE)
                            stmt.setString(6, it.showcaseUrl)
                            stmt.setNull(7, java.sql.Types.VARCHAR)
                            stmt.addBatch()
                        }
                        val results = stmt.executeBatch()
                        updated += results.count { it >= 0 || it == java.sql.Statement.SUCCESS_NO_INFO }
                    }
                    c.commit()
                } catch (_: Exception) {
                    try { c.rollback() } catch (_: Exception) {}
                } finally {
                    try { c.autoCommit = prevAuto } catch (_: Exception) {}
                }
            }
        }
        updated
    }

    override suspend fun clearAllStorefrontTracking(): Int = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        var cleared = 0
        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                if (!hasTable(c, "inventory_item_storefront")) return@use
                try {
                    c.createStatement().use { stmt ->
                        cleared += stmt.executeUpdate("DELETE FROM inventory_item_storefront")
                        stmt.executeUpdate("UPDATE inventory_item SET status = 'FOR_SALE' WHERE status IN ('RESERVED', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION')")
                    }
                } catch (_: Exception) {
                }
            }
        }
        cleared
    }

    private fun mapRowToSummary(rs: ResultSet): WarehouseItemSummary {
        val detailsJson = rs.getString("details")
        val detailsMap = mutableMapOf<String, String>()
        if (!detailsJson.isNullOrBlank()) {
            try {
                val element = json.parseToJsonElement(detailsJson)
                if (element is JsonObject) {
                    for ((k, v) in element) {
                        try {
                            detailsMap[k] = v.jsonPrimitive.content
                        } catch (_: Exception) {
                            detailsMap[k] = v.toString()
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        val asking = rs.getDouble("asking_price")
        var askingPrice = if (rs.wasNull()) null else asking
        if (askingPrice == null || askingPrice <= 0.0) {
            val rawPrice = detailsMap["Price"] ?: detailsMap["price"]
            if (!rawPrice.isNullOrBlank()) {
                val cleaned = rawPrice.replace("GBP", "", ignoreCase = true)
                    .replace("£", "")
                    .replace("$", "")
                    .replace("EUR", "", ignoreCase = true)
                    .replace("€", "")
                    .trim()
                val parsed = cleaned.toDoubleOrNull()
                if (parsed != null && parsed > 0.0) {
                    askingPrice = parsed
                }
            }
        }

        val yearVal = rs.getLong("issue_year")
        val issueYear = if (rs.wasNull()) null else yearVal

        val rawTitle = rs.getString("title")?.trim()
        val addText = rs.getString("additional_text")?.trim()
        val cName = rs.getString("country_name")?.trim()
        val fVal = rs.getString("face_value")?.trim()
        val yStr = issueYear?.toString()
        val sec = rs.getString("section_name")?.trim()

        val issuer = detailsMap["Issuer"] ?: detailsMap["Brand"] ?: detailsMap["Publisher"]
        val series = detailsMap["Series"] ?: detailsMap["Set"]
        val cardNum = detailsMap["Card Number"] ?: detailsMap["Card #"] ?: detailsMap["Number"]
        val subject = detailsMap["Subject"] ?: detailsMap["Title"] ?: detailsMap["Name"]

        val derivedTitle = when {
            !rawTitle.isNullOrBlank() -> rawTitle
            !addText.isNullOrBlank() -> {
                val parts = listOfNotNull(cName, issuer, fVal, yStr).filter { it.isNotBlank() }
                if (parts.isNotEmpty()) {
                    parts.joinToString(" ")
                } else addText
            }
            !subject.isNullOrBlank() -> {
                val prefix = listOfNotNull(issuer, series, cardNum?.let { "#$it" }, yStr).filter { it.isNotBlank() }
                if (prefix.isNotEmpty()) "${prefix.joinToString(" ")} - $subject" else subject
            }
            else -> {
                val parts = listOfNotNull(cName, issuer, series, fVal, yStr).filter { it.isNotBlank() }
                if (parts.isNotEmpty()) {
                    parts.joinToString(" ")
                } else if (!sec.isNullOrBlank()) {
                    sec
                } else {
                    "Untitled Item"
                }
            }
        }

        val countryCode = rs.getString("country_code")
        val countryName = rs.getString("country_name")
        val countryDefChannel = try { rs.getString("country_default_channel") } catch (_: Exception) { null }
        val dbTargetChannel = rs.getString("target_channel")

        var customChannelOverride: String? = detailsMap["channel_override"]
        val customAttrsJson = try { rs.getString("custom_attributes") } catch (_: Exception) { null }
        if (!customAttrsJson.isNullOrBlank()) {
            try {
                val elem = json.parseToJsonElement(customAttrsJson)
                if (elem is JsonObject) {
                    elem["channel_override"]?.jsonPrimitive?.content?.let {
                        customChannelOverride = it
                    }
                }
            } catch (_: Exception) {}
        }

        val evaluatedCountryDefault = JurisdictionPolicy.evaluateChannel(
            requestedChannel = countryDefChannel?.takeIf { it.isNotBlank() } ?: "DIRECT",
            countryCode = countryCode,
            countryName = countryName,
        ).effectiveChannel

        val cleanOverride = ChannelPolicy.normalizeChannel(customChannelOverride)

        val rawChannel = cleanOverride
            ?: dbTargetChannel?.takeIf { it.isNotBlank() }
            ?: countryDefChannel?.takeIf { it.isNotBlank() }
            ?: "DIRECT"

        val evaluatedChannel = JurisdictionPolicy.evaluateChannel(
            requestedChannel = rawChannel,
            countryCode = countryCode,
            countryName = countryName,
        ).effectiveChannel

        val rawStatus = rs.getString("status") ?: "OWNED"
        val sfStatus = rs.getString("listing_status")
        val storageLocation = try { rs.getString("storage_location")?.takeIf { it.isNotBlank() } } catch (_: Exception) { null }
        // If an item has zero or missing asking price on migration/warehouse without active listing, it must be flagged FOR_SALE_INVALID
        val normalizedRawStatus = if (rawStatus == "FOR_SALE_VALIDATION") "FOR_SALE_INVALID" else rawStatus
        val effectiveStatus = if ((normalizedRawStatus == "FOR_SALE" || normalizedRawStatus == "FOR_SALE_INVALID") && (askingPrice == null || askingPrice <= 0.0) && sfStatus != "ACTIVE") {
            "FOR_SALE_INVALID"
        } else {
            normalizedRawStatus
        }

        val purchasePrice = try {
            val v = rs.getDouble("purchase_price")
            if (rs.wasNull()) null else v
        } catch (_: Exception) {
            null
        }
        val soldPrice = try {
            val v = rs.getDouble("sold_price")
            if (rs.wasNull()) null else v
        } catch (_: Exception) {
            null
        }

        return WarehouseItemSummary(
            inventoryItemId = rs.getString("inventory_item_id"),
            referenceItemId = rs.getString("reference_item_id"),
            categoryCode = rs.getString("category_code"),
            categoryName = rs.getString("category_name"),
            title = derivedTitle,
            countryCode = countryCode,
            countryName = countryName,
            section = rs.getString("section_name"),
            storageLocation = storageLocation,
            issueYear = issueYear,
            faceValue = rs.getString("face_value"),
            faceValueInscription = rs.getString("face_value_inscription"),
            additionalText = rs.getString("additional_text")?.takeIf { it.isNotBlank() }
                ?: rs.getString("section_name")?.takeIf { it.isNotBlank() },
            conditionCode = rs.getString("condition_code"),
            conditionName = rs.getString("condition_name"),
            status = effectiveStatus,
            acquisitionDate = rs.getString("acquisition_date"),
            acquiredFrom = rs.getString("acquired_from"),
            purchasePrice = purchasePrice,
            askingPrice = askingPrice,
            soldPrice = soldPrice,
            soldDate = rs.getString("sold_date"),
            soldTo = rs.getString("sold_to"),
            sku = rs.getString("sku"),
            storefrontListingId = rs.getString("storefront_listing_id"),
            storefrontStatus = sfStatus,
            countryDefaultChannel = evaluatedCountryDefault,
            channelOverride = cleanOverride,
            targetChannel = evaluatedChannel,
            sellerNotes = rs.getString("seller_notes"),
            lastErrorMessage = try { rs.getString("last_error_message") } catch (_: Exception) { null },
            details = detailsMap,
        )
    }

    override suspend fun findItemIdByStorefrontOrSku(identifier: String): String? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val found = conn.use { c ->
                try {
                    val sql = "SELECT inventory_item_id FROM inventory_item_storefront WHERE storefront_listing_id = ? OR sku = ? LIMIT 1"
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, identifier)
                        stmt.setString(2, identifier)
                        val rs = stmt.executeQuery()
                        if (rs.next()) rs.getString("inventory_item_id") else null
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (found != null) return@withContext found
        }
        null
    }

    override suspend fun getAvailableCountries(): List<String> = withContext(Dispatchers.IO) {
        val countries = mutableSetOf("Various")
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                if (!hasTable(c, "country")) return@use
                val hasDisplayName = hasColumn(c, "country", "display_name")
                val sql = if (hasDisplayName) {
                    "SELECT name, display_name FROM country"
                } else {
                    "SELECT name FROM country"
                }
                try {
                    c.prepareStatement(sql).use { stmt ->
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val name = rs.getString("name")?.trim()
                            val displayName = if (hasDisplayName) rs.getString("display_name")?.trim() else null
                            val candidate = displayName?.takeIf { it.isNotBlank() } ?: name
                            if (!candidate.isNullOrBlank() &&
                                !candidate.equals("Unknown Country", ignoreCase = true) &&
                                !candidate.equals("Unknown", ignoreCase = true)
                            ) {
                                countries.add(candidate)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        countries.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    override suspend fun applyValidationFixes(fix: WarehouseValidationFix): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        var updatedAny = false
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, fix.inventoryItemId)) return@use false
                val prevAuto = c.autoCommit
                c.autoCommit = false
                try {
                    val refId = c.prepareStatement("SELECT reference_item_id FROM inventory_item WHERE id = ?").use { stmt ->
                        stmt.setString(1, fix.inventoryItemId)
                        val rs = stmt.executeQuery()
                        if (rs.next()) rs.getString(1)?.takeIf { it.isNotBlank() } else null
                    }

                    val hasRefUpdatedAt = hasColumn(c, "reference_item", "updated_at")
                    val updatedAtClause = if (hasRefUpdatedAt) ", updated_at = CURRENT_TIMESTAMP" else ""

                    if (refId != null) {
                        val requestedCountry = fix.countryName?.trim()?.takeIf {
                            it.isNotBlank() &&
                                !it.equals("Unknown Country", ignoreCase = true) &&
                                !it.equals("Unknown", ignoreCase = true)
                        }
                        if (requestedCountry != null) {
                            val (currentCountryId, currentCountryName) = c.prepareStatement(
                                """
                                SELECT ri.country_id, cnt.name
                                FROM reference_item ri
                                LEFT JOIN country cnt ON ri.country_id = cnt.id
                                WHERE ri.id = ?
                                """.trimIndent()
                            ).use { stmt ->
                                stmt.setString(1, refId)
                                val rs = stmt.executeQuery()
                                if (rs.next()) {
                                    rs.getString(1) to rs.getString(2)
                                } else {
                                    null to null
                                }
                            }
                            val isCurrentCountryUnknown = currentCountryId.isNullOrBlank() ||
                                currentCountryName.isNullOrBlank() ||
                                currentCountryName.equals("Unknown Country", ignoreCase = true) ||
                                currentCountryName.equals("Unknown", ignoreCase = true)

                            if (isCurrentCountryUnknown) {
                                val resolvedCountryId = resolveOrCreateCountryId(c, requestedCountry)
                                c.prepareStatement("UPDATE reference_item SET country_id = ?$updatedAtClause WHERE id = ?").use { stmt ->
                                    stmt.setString(1, resolvedCountryId)
                                    stmt.setString(2, refId)
                                    stmt.executeUpdate()
                                }
                            }
                        }

                        val requestedTitle = fix.title?.trim()?.takeIf {
                            it.isNotBlank() && !it.equals("Untitled Item", ignoreCase = true)
                        }
                        if (requestedTitle != null) {
                            c.prepareStatement("UPDATE reference_item SET title = ?$updatedAtClause WHERE id = ?").use { stmt ->
                                stmt.setString(1, requestedTitle)
                                stmt.setString(2, refId)
                                stmt.executeUpdate()
                            }
                        }

                        if (fix.issueYear != null) {
                            c.prepareStatement("UPDATE reference_item SET issue_year = ?$updatedAtClause WHERE id = ?").use { stmt ->
                                stmt.setLong(1, fix.issueYear)
                                stmt.setString(2, refId)
                                stmt.executeUpdate()
                            }
                        }

                        val requestedFaceValue = fix.faceValue?.trim()?.takeIf { it.isNotBlank() }
                        if (requestedFaceValue != null) {
                            if (hasColumn(c, "reference_item", "face_value_inscription")) {
                                c.prepareStatement(
                                    "UPDATE reference_item SET face_value = ?, face_value_inscription = ?$updatedAtClause WHERE id = ?"
                                ).use { stmt ->
                                    stmt.setString(1, requestedFaceValue)
                                    stmt.setString(2, requestedFaceValue)
                                    stmt.setString(3, refId)
                                    stmt.executeUpdate()
                                }
                            } else {
                                c.prepareStatement("UPDATE reference_item SET face_value = ?$updatedAtClause WHERE id = ?").use { stmt ->
                                    stmt.setString(1, requestedFaceValue)
                                    stmt.setString(2, refId)
                                    stmt.executeUpdate()
                                }
                            }

                            if (requestedTitle == null) {
                                val (curTitle, curCountry, curYear) = c.prepareStatement(
                                    """
                                    SELECT ri.title, cnt.name, ri.issue_year
                                    FROM reference_item ri
                                    LEFT JOIN country cnt ON ri.country_id = cnt.id
                                    WHERE ri.id = ?
                                    """.trimIndent()
                                ).use { stmt ->
                                    stmt.setString(1, refId)
                                    val rs = stmt.executeQuery()
                                    if (rs.next()) {
                                        val yr = rs.getLong(3).let { if (rs.wasNull()) null else it }
                                        Triple(rs.getString(1)?.trim(), rs.getString(2)?.trim(), yr)
                                    } else {
                                        Triple(null, null, null)
                                    }
                                }
                                val countryAndYearOnly = listOfNotNull(curCountry, curYear?.toString()).joinToString(" ")
                                if (!curTitle.isNullOrBlank() && countryAndYearOnly.isNotBlank() && curTitle.equals(countryAndYearOnly, ignoreCase = true)) {
                                    val enrichedTitle = listOfNotNull(curCountry, requestedFaceValue, curYear?.toString()).joinToString(" ")
                                    c.prepareStatement("UPDATE reference_item SET title = ?$updatedAtClause WHERE id = ?").use { stmt ->
                                        stmt.setString(1, enrichedTitle)
                                        stmt.setString(2, refId)
                                        stmt.executeUpdate()
                                    }
                                }
                            }
                        }
                    }

                    if (fix.askingPrice != null && fix.askingPrice > 0.0) {
                        var savedInFinancial = false
                        if (hasTable(c, "inventory_item_financial")) {
                            val updatedRows = c.prepareStatement(
                                "UPDATE inventory_item_financial SET current_value = ? WHERE inventory_item_id = ?"
                            ).use { stmt ->
                                stmt.setDouble(1, fix.askingPrice)
                                stmt.setString(2, fix.inventoryItemId)
                                stmt.executeUpdate()
                            }
                            if (updatedRows == 0) {
                                c.prepareStatement(
                                    "INSERT INTO inventory_item_financial (inventory_item_id, current_value, currency) VALUES (?, ?, 'GBP')"
                                ).use { stmt ->
                                    stmt.setString(1, fix.inventoryItemId)
                                    stmt.setDouble(2, fix.askingPrice)
                                    stmt.executeUpdate()
                                }
                            }
                            savedInFinancial = true
                        }
                        if (hasTable(c, "inventory_item_storefront")) {
                            val hasUpdatedAt = hasColumn(c, "inventory_item_storefront", "updated_at")
                            val sfUpdSql = if (hasUpdatedAt) {
                                "UPDATE inventory_item_storefront SET asking_price = ?, updated_at = CURRENT_TIMESTAMP WHERE inventory_item_id = ?"
                            } else {
                                "UPDATE inventory_item_storefront SET asking_price = ? WHERE inventory_item_id = ?"
                            }
                            val sfUpdated = c.prepareStatement(sfUpdSql).use { stmt ->
                                stmt.setDouble(1, fix.askingPrice)
                                stmt.setString(2, fix.inventoryItemId)
                                stmt.executeUpdate()
                            }
                            if (sfUpdated == 0 && !savedInFinancial) {
                                c.prepareStatement(
                                    "INSERT INTO inventory_item_storefront (inventory_item_id, asking_price, listing_status) VALUES (?, ?, 'DRAFT')"
                                ).use { stmt ->
                                    stmt.setString(1, fix.inventoryItemId)
                                    stmt.setDouble(2, fix.askingPrice)
                                    stmt.executeUpdate()
                                }
                            }
                        }
                    }

                    c.commit()
                    true
                } catch (_: Exception) {
                    try { c.rollback() } catch (_: Exception) {}
                    false
                } finally {
                    try { c.autoCommit = prevAuto } catch (_: Exception) {}
                }
            }
            if (handled) {
                updatedAny = true
                // Re-fetch via getItemById to trigger automatic FOR_SALE healing if all validation issues are now resolved
                getItemById(fix.inventoryItemId)
                break
            }
        }
        updatedAny
    }

    private fun resolveOrCreateCountryId(conn: Connection, countryName: String): String {
        val trimmed = countryName.trim()
        val hasDisplayName = hasColumn(conn, "country", "display_name")
        val hasDefaultChannel = hasColumn(conn, "country", "default_channel")
        val lookupSql = if (hasDisplayName) {
            "SELECT id FROM country WHERE LOWER(TRIM(name)) = LOWER(TRIM(?)) OR LOWER(TRIM(COALESCE(display_name, ''))) = LOWER(TRIM(?)) OR LOWER(TRIM(COALESCE(code, ''))) = LOWER(TRIM(?)) LIMIT 1"
        } else {
            "SELECT id FROM country WHERE LOWER(TRIM(name)) = LOWER(TRIM(?)) OR LOWER(TRIM(COALESCE(code, ''))) = LOWER(TRIM(?)) LIMIT 1"
        }
        conn.prepareStatement(lookupSql).use { stmt ->
            stmt.setString(1, trimmed)
            stmt.setString(2, trimmed)
            if (hasDisplayName) {
                stmt.setString(3, trimmed)
            }
            val rs = stmt.executeQuery()
            if (rs.next()) {
                return rs.getString(1)
            }
        }

        val slug = trimmed.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        val newId = if (trimmed.equals("Various", ignoreCase = true)) "co_various" else "co_${slug.ifBlank { UUID.randomUUID().toString().take(8) }}"
        val code = if (trimmed.equals("Various", ignoreCase = true)) "VAR" else null
        val defChannel = JurisdictionPolicy.evaluateChannel("DIRECT", code, trimmed).effectiveChannel

        val insertSql = when {
            hasDisplayName && hasDefaultChannel ->
                "INSERT OR IGNORE INTO country (id, name, code, display_name, default_channel) VALUES (?, ?, ?, ?, ?)"
            hasDisplayName ->
                "INSERT OR IGNORE INTO country (id, name, code, display_name) VALUES (?, ?, ?, ?)"
            else ->
                "INSERT OR IGNORE INTO country (id, name, code) VALUES (?, ?, ?)"
        }
        conn.prepareStatement(insertSql).use { stmt ->
            stmt.setString(1, newId)
            stmt.setString(2, trimmed)
            stmt.setString(3, code)
            if (hasDisplayName) {
                stmt.setString(4, trimmed)
            }
            if (hasDisplayName && hasDefaultChannel) {
                stmt.setString(5, defChannel)
            }
            stmt.executeUpdate()
        }
        return newId
    }

    private fun parseDateNum(dateStr: String?): Int? {
        if (dateStr.isNullOrBlank()) return null
        return try {
            val date = LocalDate.parse(dateStr.take(10), DateTimeFormatter.ISO_LOCAL_DATE)
            date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        } catch (_: Exception) {
            null
        }
    }
}
