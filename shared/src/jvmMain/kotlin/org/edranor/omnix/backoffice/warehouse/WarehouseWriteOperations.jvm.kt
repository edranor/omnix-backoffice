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
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.File
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID

/**
 * Handles SQLite write/mutation operations for Omnix Warehouse databases
 * (status transitions, provenance notes, storefront tracking, and validation fixes).
 */
internal class WarehouseWriteOperations(
    private val locator: WarehouseDatabaseLocator,
    private val rowMapper: WarehouseRowMapper,
    private val healItemValidationStatusIfResolved: (File, Connection, String) -> Unit,
) {
    suspend fun markItemSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String,
        soldTo: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                val schema = locator.getSchemaCapabilities(file, c)
                c.autoCommit = false
                try {
                    val dateNum = locator.parseDateNum(soldDate)
                    c.prepareStatement(
                        """
                        UPDATE inventory_item
                        SET status = 'SOLD',
                            sold_date = ?,
                            sold_date_num = ?,
                            sold_to = ?
                        WHERE id = ?
                        """.trimIndent(),
                    ).use { stmt ->
                        stmt.setString(1, soldDate)
                        if (dateNum != null) stmt.setInt(2, dateNum) else stmt.setNull(2, java.sql.Types.INTEGER)
                        stmt.setString(3, soldTo)
                        stmt.setString(4, inventoryItemId)
                        stmt.executeUpdate()
                    }

                    c.prepareStatement(
                        """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'SOLD', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'SOLD',
                            updated_at = CURRENT_TIMESTAMP
                        """.trimIndent(),
                    ).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }

                    if (soldPrice != null && schema.hasFinancialTable && schema.hasFinancialSoldPrice) {
                        val updatedRows = c.prepareStatement(
                            "UPDATE inventory_item_financial SET sold_price = ? WHERE inventory_item_id = ?",
                        ).use { stmt ->
                            stmt.setDouble(1, soldPrice)
                            stmt.setString(2, inventoryItemId)
                            stmt.executeUpdate()
                        }
                        if (updatedRows == 0) {
                            val insertSql = if (schema.hasFinancialCurrency) {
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("SqliteWarehouseGateway", "markItemSold failed for $inventoryItemId: ${e.message}", e)
                    runCatchingNonFatal("SqliteWarehouseGateway", "Rollback markItemSold", Unit) { c.rollback() }
                    false
                }
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun markItemReserved(inventoryItemId: String): Boolean = withContext(Dispatchers.IO) {
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                c.autoCommit = false
                try {
                    try {
                        c.prepareStatement("UPDATE inventory_item SET status = 'RESERVED' WHERE id = ?").use { stmt ->
                            stmt.setString(1, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (e: Exception) {
                        BackofficeLogger.warn("SqliteWarehouseGateway", "Optional RESERVED status update skipped for $inventoryItemId: ${e.message}", e)
                    }

                    c.prepareStatement(
                        """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'RESERVED', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'RESERVED',
                            updated_at = CURRENT_TIMESTAMP
                        """.trimIndent(),
                    ).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }
                    c.commit()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("SqliteWarehouseGateway", "markItemReserved failed for $inventoryItemId: ${e.message}", e)
                    runCatchingNonFatal("SqliteWarehouseGateway", "Rollback markItemReserved", Unit) { c.rollback() }
                    false
                }
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun markItemActive(inventoryItemId: String): Boolean = withContext(Dispatchers.IO) {
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                c.autoCommit = false
                try {
                    try {
                        c.prepareStatement(
                            """
                            UPDATE inventory_item 
                            SET status = 'FOR_SALE',
                                sold_date = NULL,
                                sold_date_num = NULL,
                                sold_to = NULL
                            WHERE id = ?
                            """.trimIndent(),
                        ).use { stmt ->
                            stmt.setString(1, inventoryItemId)
                            stmt.executeUpdate()
                        }
                    } catch (e: Exception) {
                        BackofficeLogger.warn("SqliteWarehouseGateway", "Full FOR_SALE reset fallback for $inventoryItemId: ${e.message}", e)
                        try {
                            c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { stmt ->
                                stmt.setString(1, inventoryItemId)
                                stmt.executeUpdate()
                            }
                        } catch (fallbackErr: Exception) {
                            BackofficeLogger.warn("SqliteWarehouseGateway", "Fallback FOR_SALE update failed for $inventoryItemId: ${fallbackErr.message}", fallbackErr)
                        }
                    }

                    c.prepareStatement(
                        """
                        INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, updated_at)
                        VALUES (?, 'ACTIVE', CURRENT_TIMESTAMP)
                        ON CONFLICT(inventory_item_id) DO UPDATE SET
                            listing_status = 'ACTIVE',
                            updated_at = CURRENT_TIMESTAMP
                        """.trimIndent(),
                    ).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeUpdate()
                    }
                    c.commit()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("SqliteWarehouseGateway", "markItemActive failed for $inventoryItemId: ${e.message}", e)
                    runCatchingNonFatal("SqliteWarehouseGateway", "Rollback markItemActive", Unit) { c.rollback() }
                    false
                }
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun markItemStatus(
        inventoryItemId: String,
        status: String,
    ): Boolean = withContext(Dispatchers.IO) {
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                c.prepareStatement("UPDATE inventory_item SET status = ? WHERE id = ?").use { stmt ->
                    stmt.setString(1, status)
                    stmt.setString(2, inventoryItemId)
                    stmt.executeUpdate() > 0
                }
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun addProvenanceNote(
        inventoryItemId: String,
        note: String,
        title: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        val resolvedTitle = title ?: "Buyer Inquiry Provenance"
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                val nowStr = LocalDate.now().toString()
                val dateNum = locator.parseDateNum(nowStr) ?: 0

                val existingId = c.prepareStatement(
                    """
                    SELECT id FROM inventory_item_note
                    WHERE inventory_item_id = ? AND COALESCE(title, '') = ? AND content = ?
                    LIMIT 1
                    """.trimIndent(),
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
                        """.trimIndent(),
                    ).use { updateStmt ->
                        updateStmt.setString(1, nowStr)
                        updateStmt.setInt(2, dateNum)
                        updateStmt.setString(3, existingId)
                        updateStmt.executeUpdate() > 0
                    }
                } else {
                    val id = UUID.randomUUID().toString()
                    c.prepareStatement(
                        """
                        INSERT INTO inventory_item_note (id, inventory_item_id, note_date, note_date_num, title, content, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                        """.trimIndent(),
                    ).use { stmt ->
                        stmt.setString(1, id)
                        stmt.setString(2, inventoryItemId)
                        stmt.setString(3, nowStr)
                        stmt.setInt(4, dateNum)
                        stmt.setString(5, resolvedTitle)
                        stmt.setString(6, note)
                        stmt.executeUpdate() > 0
                    }
                }
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun clearSystemNotes(inventoryItemId: String?): Int = withContext(Dispatchers.IO) {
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

        for (file in locator.resolveDatabaseFiles()) {
            locator.withConnection(file) { c ->
                val schema = locator.getSchemaCapabilities(file, c)
                if (!schema.hasNoteTable) return@withConnection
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

    suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
        targetChannel: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, inventoryItemId)) return@withConnection false
                val schema = locator.getSchemaCapabilities(file, c)
                if (schema.hasStorefrontTargetChannel) {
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
            } ?: false
            if (handled) return@withContext true
        }
        false
    }

    suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0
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
        for (file in locator.resolveDatabaseFiles()) {
            locator.withConnection(file) { c ->
                val schema = locator.getSchemaCapabilities(file, c)
                if (!schema.hasInventoryItemTable || !schema.hasStorefrontTable) return@withConnection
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
                if (matchingItems.isEmpty()) return@withConnection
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("SqliteWarehouseGateway", "Batch storefront tracking update failed: ${e.message}", e)
                    runCatchingNonFatal("SqliteWarehouseGateway", "Rollback batch tracking update", Unit) { c.rollback() }
                } finally {
                    runCatchingNonFatal("SqliteWarehouseGateway", "Restore autoCommit after batch update", Unit) { c.autoCommit = prevAuto }
                }
            }
        }
        updated
    }

    suspend fun clearAllStorefrontTracking(): Int = withContext(Dispatchers.IO) {
        var cleared = 0
        for (file in locator.resolveDatabaseFiles()) {
            locator.withConnection(file) { c ->
                val schema = locator.getSchemaCapabilities(file, c)
                if (!schema.hasStorefrontTable) return@withConnection
                runCatchingNonFatal("SqliteWarehouseGateway", "Clear storefront tracking in ${file.name}", Unit) {
                    c.createStatement().use { stmt ->
                        cleared += stmt.executeUpdate("DELETE FROM inventory_item_storefront")
                        stmt.executeUpdate("UPDATE inventory_item SET status = 'FOR_SALE' WHERE status IN ('RESERVED', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION')")
                    }
                }
            }
        }
        cleared
    }

    suspend fun applyValidationFixes(fix: WarehouseValidationFix): Boolean = withContext(Dispatchers.IO) {
        var updatedAny = false
        for (file in locator.resolveDatabaseFiles()) {
            val handled = locator.withConnection(file) { c ->
                if (!locator.itemExists(c, fix.inventoryItemId)) return@withConnection false
                val schema = locator.getSchemaCapabilities(file, c)
                val prevAuto = c.autoCommit
                c.autoCommit = false
                try {
                    val refId = c.prepareStatement("SELECT reference_item_id FROM inventory_item WHERE id = ?").use { stmt ->
                        stmt.setString(1, fix.inventoryItemId)
                        val rs = stmt.executeQuery()
                        if (rs.next()) rs.getString(1)?.takeIf { it.isNotBlank() } else null
                    }
                    val updatedAtClause = if (schema.hasReferenceUpdatedAt) ", updated_at = CURRENT_TIMESTAMP" else ""

                    if (refId != null) {
                        applyReferenceItemFixes(c, refId, fix, schema, updatedAtClause)
                    }
                    if (fix.askingPrice != null && fix.askingPrice > 0.0) {
                        applyAskingPriceFixes(c, fix.inventoryItemId, fix.askingPrice, schema)
                    }

                    healItemValidationStatusIfResolved(file, c, fix.inventoryItemId)
                    c.commit()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    BackofficeLogger.warn("SqliteWarehouseGateway", "applyValidationFixes failed: ${e.message}", e)
                    runCatchingNonFatal("SqliteWarehouseGateway", "Rollback applyValidationFixes", Unit) { c.rollback() }
                    false
                } finally {
                    runCatchingNonFatal("SqliteWarehouseGateway", "Restore autoCommit after applyValidationFixes", Unit) { c.autoCommit = prevAuto }
                }
            } ?: false
            if (handled) {
                updatedAny = true
                break
            }
        }
        updatedAny
    }

    private fun applyReferenceItemFixes(
        c: Connection,
        refId: String,
        fix: WarehouseValidationFix,
        schema: WarehouseSchemaCapabilities,
        updatedAtClause: String,
    ) {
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
                """.trimIndent(),
            ).use { stmt ->
                stmt.setString(1, refId)
                val rs = stmt.executeQuery()
                if (rs.next()) rs.getString(1) to rs.getString(2) else null to null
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
            if (schema.hasReferenceFaceValueInscription) {
                c.prepareStatement(
                    "UPDATE reference_item SET face_value = ?, face_value_inscription = ?$updatedAtClause WHERE id = ?",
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
                    """.trimIndent(),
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

    private fun applyAskingPriceFixes(
        c: Connection,
        inventoryItemId: String,
        askingPrice: Double,
        schema: WarehouseSchemaCapabilities,
    ) {
        var savedInFinancial = false
        if (schema.hasFinancialTable) {
            val updatedRows = c.prepareStatement(
                "UPDATE inventory_item_financial SET current_value = ? WHERE inventory_item_id = ?",
            ).use { stmt ->
                stmt.setDouble(1, askingPrice)
                stmt.setString(2, inventoryItemId)
                stmt.executeUpdate()
            }
            if (updatedRows == 0) {
                c.prepareStatement(
                    "INSERT INTO inventory_item_financial (inventory_item_id, current_value, currency) VALUES (?, ?, 'GBP')",
                ).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    stmt.setDouble(2, askingPrice)
                    stmt.executeUpdate()
                }
            }
            savedInFinancial = true
        }
        if (schema.hasStorefrontTable) {
            val sfUpdSql = if (schema.hasStorefrontUpdatedAt) {
                "UPDATE inventory_item_storefront SET asking_price = ?, updated_at = CURRENT_TIMESTAMP WHERE inventory_item_id = ?"
            } else {
                "UPDATE inventory_item_storefront SET asking_price = ? WHERE inventory_item_id = ?"
            }
            val sfUpdated = c.prepareStatement(sfUpdSql).use { stmt ->
                stmt.setDouble(1, askingPrice)
                stmt.setString(2, inventoryItemId)
                stmt.executeUpdate()
            }
            if (sfUpdated == 0 && !savedInFinancial) {
                c.prepareStatement(
                    "INSERT INTO inventory_item_storefront (inventory_item_id, asking_price, listing_status) VALUES (?, ?, 'DRAFT')",
                ).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    stmt.setDouble(2, askingPrice)
                    stmt.executeUpdate()
                }
            }
        }
    }
}
