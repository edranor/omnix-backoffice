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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.JurisdictionPolicy
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

class SqliteWarehouseGateway(
    private var explicitDatabasePath: String? = null,
    private val pathProvider: (() -> String?)? = null,
) : WarehouseGateway {

    private val json = Json { ignoreUnknownKeys = true }
    private val walInitializedFiles = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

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
                        s.asking_price,
                        s.target_channel,
                        s.seller_notes
                    FROM inventory_item ii
                    LEFT JOIN reference_item ri ON ii.reference_item_id = ri.id
                    LEFT JOIN category_schema cs ON ri.category_id = cs.id
                    LEFT JOIN country cnt ON ri.country_id = cnt.id
                    LEFT JOIN catalog_section sec ON ri.section_id = sec.id
                    LEFT JOIN condition_grade cg ON ii.condition_id = cg.id
                    LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
                    WHERE ii.id = ?
                """.trimIndent()

                c.prepareStatement(sql).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    if (rs.next()) {
                        val summary = mapRowToSummary(rs)
                        val images = loadImagesForConn(c, inventoryItemId)
                        val finalStatus = if ((summary.status == "FOR_SALE" || summary.status == "FOR_SALE_VALIDATION") &&
                            (summary.askingPrice == null || summary.askingPrice <= 0.0 || images.isEmpty()) &&
                            summary.storefrontStatus.isNullOrBlank()
                        ) {
                            "FOR_SALE_VALIDATION"
                        } else {
                            summary.status
                        }
                        summary.copy(images = images, status = finalStatus)
                    } else null
                }
            }
            if (item != null) return@withContext item
        }
        null
    }

    override suspend fun getItemsForSale(): List<WarehouseItemSummary> = withContext(Dispatchers.IO) {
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
                        s.asking_price,
                        s.target_channel,
                        s.seller_notes
                    FROM inventory_item ii
                    LEFT JOIN reference_item ri ON ii.reference_item_id = ri.id
                    LEFT JOIN category_schema cs ON ri.category_id = cs.id
                    LEFT JOIN country cnt ON ri.country_id = cnt.id
                    LEFT JOIN catalog_section sec ON ri.section_id = sec.id
                    LEFT JOIN condition_grade cg ON ii.condition_id = cg.id
                    LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
                    WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
                    ORDER BY ii.id DESC
                """.trimIndent()

                val imagesByItem = loadImagesMapForForSaleItems(c)
                c.prepareStatement(sql).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val summary = mapRowToSummary(rs)
                        val images = imagesByItem[summary.inventoryItemId] ?: emptyList()
                        val finalStatus = if ((summary.status == "FOR_SALE" || summary.status == "FOR_SALE_VALIDATION") &&
                            (summary.askingPrice == null || summary.askingPrice <= 0.0 || images.isEmpty()) &&
                            summary.storefrontStatus.isNullOrBlank()
                        ) {
                            "FOR_SALE_VALIDATION"
                        } else {
                            summary.status
                        }
                        allItems.add(summary.copy(images = images, status = finalStatus))
                    }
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
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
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
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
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
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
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
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY rii.is_primary DESC, rii.sort_order ASC
        """.trimIndent()

        try {
            conn.prepareStatement(refSqlWithFilename).use { stmt ->
                val rs = stmt.executeQuery()
                while (rs.next()) {
                    val itemId = rs.getString("inventory_item_id")
                    if (!map.containsKey(itemId)) {
                        val isPrim = rs.getInt("is_primary") == 1
                        map.getOrPut(itemId) { mutableListOf() }.add(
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
            }
        } catch (_: Exception) {
            try {
                conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val itemId = rs.getString("inventory_item_id")
                        if (!map.containsKey(itemId)) {
                            val isPrim = rs.getInt("is_primary") == 1
                            map.getOrPut(itemId) { mutableListOf() }.add(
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
                }
            } catch (_: Exception) {}
        }

        return map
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
                                if (!path.isNullOrBlank()) {
                                    val f = File(path)
                                    if (f.exists() && f.canRead()) {
                                        found = f.readBytes()
                                    }
                                }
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
                        c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { stmt ->
                            stmt.setString(1, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (_: Exception) {
                        // Fallback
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

    override suspend fun addProvenanceNote(
        inventoryItemId: String,
        note: String,
        title: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
                val id = UUID.randomUUID().toString()
                val nowStr = LocalDate.now().toString()
                val dateNum = parseDateNum(nowStr) ?: 0
                val sql = """
                    INSERT INTO inventory_item_note (id, inventory_item_id, note_date, note_date_num, title, content, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """.trimIndent()
                c.prepareStatement(sql).use { stmt ->
                    stmt.setString(1, id)
                    stmt.setString(2, inventoryItemId)
                    stmt.setString(3, nowStr)
                    stmt.setInt(4, dateNum)
                    stmt.setString(5, title ?: "Buyer Inquiry Provenance")
                    stmt.setString(6, note)
                    stmt.executeUpdate() > 0
                }
            }
            if (handled) return@withContext true
        }
        false
    }

    override suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!itemExists(c, inventoryItemId)) return@use false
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

        for (file in files) {
            val conn = getConnection(file) ?: continue
            conn.use { c ->
                val prevAuto = c.autoCommit
                try {
                    c.autoCommit = false
                    c.prepareStatement(sql).use { stmt ->
                        for (it in items) {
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

        val rawChannel = dbTargetChannel?.takeIf { it.isNotBlank() }
            ?: countryDefChannel?.takeIf { it.isNotBlank() }
            ?: "EBAY"

        val evaluatedChannel = JurisdictionPolicy.evaluateChannel(
            requestedChannel = rawChannel,
            countryCode = countryCode,
            countryName = countryName,
        ).effectiveChannel

        val rawStatus = rs.getString("status") ?: "OWNED"
        val sfStatus = rs.getString("listing_status")
        val storageLocation = try { rs.getString("storage_location")?.takeIf { it.isNotBlank() } } catch (_: Exception) { null }
        // If an item has zero or missing asking price on migration/warehouse without active listing, it must be flagged FOR_SALE_VALIDATION
        val effectiveStatus = if ((rawStatus == "FOR_SALE" || rawStatus == "FOR_SALE_VALIDATION") && (askingPrice == null || askingPrice <= 0.0) && sfStatus.isNullOrBlank()) {
            "FOR_SALE_VALIDATION"
        } else {
            rawStatus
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
            soldDate = rs.getString("sold_date"),
            soldTo = rs.getString("sold_to"),
            sku = rs.getString("sku"),
            storefrontListingId = rs.getString("storefront_listing_id"),
            storefrontStatus = sfStatus,
            askingPrice = askingPrice,
            targetChannel = evaluatedChannel,
            sellerNotes = rs.getString("seller_notes"),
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
