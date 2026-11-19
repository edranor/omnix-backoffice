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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import java.io.File
import java.time.LocalDate
import java.util.UUID

class SqliteWarehouseGateway(
    explicitDatabasePath: String? = null,
    pathProvider: (() -> String?)? = null,
    sellingEnabledProvider: (() -> Boolean)? = null,
) : WarehouseGateway {

    private val json = Json { ignoreUnknownKeys = true }

    internal val locator = WarehouseDatabaseLocator(
        explicitDatabasePath = explicitDatabasePath,
        pathProvider = pathProvider,
        sellingEnabledProvider = sellingEnabledProvider,
    )
    internal val imageLoader = WarehouseImageLoader(locator)
    internal val rowMapper = WarehouseRowMapper(locator, json)

    override fun setDatabasePath(path: String?) {
        locator.setDatabasePath(path)
    }

    override fun getResolvedDatabasePath(): String? =
        locator.getResolvedDatabasePath()

    override fun getResolvedDatabaseNames(): List<String> =
        locator.getResolvedDatabaseNames()

    override fun getConnectedDatabaseFiles(): List<File> =
        locator.getConnectedDatabaseFiles()

    override suspend fun snapshotConnectedDatabases(targetDir: File): Result<List<File>> =
        locator.snapshotConnectedDatabases(targetDir)

    fun resolveDatabaseFile(): File? =
        locator.resolveDatabaseFile()

    fun resolveDatabaseFiles(): List<File> =
        locator.resolveDatabaseFiles()

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (!locator.isOmnixSellingIntegrationEnabled()) return@withContext false
        val files = resolveDatabaseFiles()
        files.isNotEmpty() && files.any { it.canRead() }
    }

    override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = locator.getConnection(file) ?: continue
            val item = conn.use { c ->
                val countryDefaultCol = if (locator.hasColumn(c, "country", "default_channel")) {
                    "cnt.default_channel AS country_default_channel"
                } else {
                    "NULL AS country_default_channel"
                }
                val storageLocationCol = locator.getStorageLocationColumn(c)
                val hasFinancial = locator.hasTable(c, "inventory_item_financial")
                val askingPriceCol = if (hasFinancial) {
                    "COALESCE(s.asking_price, iif.current_value) AS asking_price"
                } else {
                    "s.asking_price"
                }
                val purchasePriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "purchase_price")) {
                    "iif.purchase_price AS purchase_price"
                } else {
                    "NULL AS purchase_price"
                }
                val soldPriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "sold_price")) {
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
                        val summary = rowMapper.mapRowToSummary(rs)
                        val images = imageLoader.loadImagesForConn(c, inventoryItemId)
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

    override suspend fun getItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> = withContext(Dispatchers.IO) {
        val distinctIds = inventoryItemIds
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("ocf_") && !it.startsWith("ord_item_") }
            .distinct()
        if (distinctIds.isEmpty()) return@withContext emptyMap()
        val files = resolveDatabaseFiles()
        val results = mutableMapOf<String, WarehouseItemSummary>()
        for (file in files) {
            val remaining = distinctIds.filterNot { results.containsKey(it) }
            if (remaining.isEmpty()) break
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                val countryDefaultCol = if (locator.hasColumn(c, "country", "default_channel")) {
                    "cnt.default_channel AS country_default_channel"
                } else {
                    "NULL AS country_default_channel"
                }
                val storageLocationCol = locator.getStorageLocationColumn(c)
                val hasFinancial = locator.hasTable(c, "inventory_item_financial")
                val askingPriceCol = if (hasFinancial) {
                    "COALESCE(s.asking_price, iif.current_value) AS asking_price"
                } else {
                    "s.asking_price"
                }
                val purchasePriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "purchase_price")) {
                    "iif.purchase_price AS purchase_price"
                } else {
                    "NULL AS purchase_price"
                }
                val soldPriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "sold_price")) {
                    "iif.sold_price AS sold_price"
                } else {
                    "NULL AS sold_price"
                }
                val financialJoin = if (hasFinancial) {
                    "LEFT JOIN inventory_item_financial iif ON ii.id = iif.inventory_item_id"
                } else {
                    ""
                }
                for (chunk in remaining.chunked(200)) {
                    val placeholders = chunk.joinToString(",") { "?" }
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
                        WHERE ii.id IN ($placeholders)
                    """.trimIndent()
                    c.prepareStatement(sql).use { stmt ->
                        chunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val summary = rowMapper.mapRowToSummary(rs)
                            results[summary.inventoryItemId] = summary
                        }
                    }
                }
            }
        }
        results
    }

    override suspend fun getItemsForSale(): List<WarehouseItemSummary> = withContext(Dispatchers.IO) {
        if (!locator.isOmnixSellingIntegrationEnabled()) return@withContext emptyList()
        val files = resolveDatabaseFiles()
        val allItems = mutableListOf<WarehouseItemSummary>()
        for (file in files) {
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                val countryDefaultCol = if (locator.hasColumn(c, "country", "default_channel")) {
                    "cnt.default_channel AS country_default_channel"
                } else {
                    "NULL AS country_default_channel"
                }
                val storageLocationCol = locator.getStorageLocationColumn(c)
                val hasFinancial = locator.hasTable(c, "inventory_item_financial")
                val askingPriceCol = if (hasFinancial) {
                    "COALESCE(s.asking_price, iif.current_value) AS asking_price"
                } else {
                    "s.asking_price"
                }
                val purchasePriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "purchase_price")) {
                    "iif.purchase_price AS purchase_price"
                } else {
                    "NULL AS purchase_price"
                }
                val soldPriceCol = if (hasFinancial && locator.hasColumn(c, "inventory_item_financial", "sold_price")) {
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

                val imagesByItem = imageLoader.loadImagesMapForForSaleItems(c)
                val healedIds = mutableListOf<String>()
                val invalidatedIds = mutableListOf<String>()
                val missingImageStorefrontIds = mutableListOf<String>()
                c.prepareStatement(sql).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val summary = rowMapper.mapRowToSummary(rs)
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

    override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> =
        imageLoader.getImagesForItem(inventoryItemId)

    override suspend fun getImageBytes(hash: String): ByteArray? =
        imageLoader.getImageBytes(hash)

    override suspend fun getImageBytesBatch(hashes: List<String>): Map<String, ByteArray> =
        imageLoader.getImageBytesBatch(hashes)

    override suspend fun markItemSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String,
        soldTo: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
                c.autoCommit = false
                try {
                    val dateNum = locator.parseDateNum(soldDate)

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
                        locator.hasTable(c, "inventory_item_financial") &&
                        locator.hasColumn(c, "inventory_item_financial", "sold_price")
                    ) {
                        val updatedRows = c.prepareStatement(
                            "UPDATE inventory_item_financial SET sold_price = ? WHERE inventory_item_id = ?"
                        ).use { stmt ->
                            stmt.setDouble(1, soldPrice)
                            stmt.setString(2, inventoryItemId)
                            stmt.executeUpdate()
                        }
                        if (updatedRows == 0) {
                            val hasCurr = locator.hasColumn(c, "inventory_item_financial", "currency")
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
                var updated = false
                if (locator.hasColumn(c, "inventory_item", "custom_attributes")) {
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
                if (normOverride != null && locator.hasTable(c, "inventory_item_storefront") && locator.hasColumn(c, "inventory_item_storefront", "target_channel")) {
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
                val nowStr = LocalDate.now().toString()
                val dateNum = locator.parseDateNum(nowStr) ?: 0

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
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                if (!locator.hasTable(c, "inventory_item_note")) return@use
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@use false
                val hasTargetChannelCol = locator.hasColumn(c, "inventory_item_storefront", "target_channel")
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
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                if (!locator.hasTable(c, "inventory_item") || !locator.hasTable(c, "inventory_item_storefront")) return@use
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
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                if (!locator.hasTable(c, "inventory_item_storefront")) return@use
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

    override suspend fun findItemIdByStorefrontOrSku(identifier: String): String? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val conn = locator.getConnection(file) ?: continue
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
            val conn = locator.getConnection(file) ?: continue
            conn.use { c ->
                if (!locator.hasTable(c, "country")) return@use
                val hasDisplayName = locator.hasColumn(c, "country", "display_name")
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
            val conn = locator.getConnection(file) ?: continue
            val handled = conn.use { c ->
                if (!locator.itemExists(c, fix.inventoryItemId)) return@use false
                val prevAuto = c.autoCommit
                c.autoCommit = false
                try {
                    val refId = c.prepareStatement("SELECT reference_item_id FROM inventory_item WHERE id = ?").use { stmt ->
                        stmt.setString(1, fix.inventoryItemId)
                        val rs = stmt.executeQuery()
                        if (rs.next()) rs.getString(1)?.takeIf { it.isNotBlank() } else null
                    }

                    val hasRefUpdatedAt = locator.hasColumn(c, "reference_item", "updated_at")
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
                                val resolvedCountryId = rowMapper.resolveOrCreateCountryId(c, requestedCountry)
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
                            if (locator.hasColumn(c, "reference_item", "face_value_inscription")) {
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
                        if (locator.hasTable(c, "inventory_item_financial")) {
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
                        if (locator.hasTable(c, "inventory_item_storefront")) {
                            val hasUpdatedAt = locator.hasColumn(c, "inventory_item_storefront", "updated_at")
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
}
