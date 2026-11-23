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
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.File
import java.sql.Connection

/**
 * Applies catalog metadata and asking-price validation fixes directly to Omnix Warehouse
 * SQLite databases (`reference_item`, `inventory_item_financial`, `inventory_item_storefront`).
 */
internal class WarehouseValidationFixOperations(
    private val locator: WarehouseDatabaseLocator,
    private val rowMapper: WarehouseRowMapper,
    private val healItemValidationStatusIfResolved: (File, Connection, String) -> Unit,
) {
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
                    val requestedPrice = fix.askingPrice
                    if (requestedPrice != null && requestedPrice > 0.0) {
                        applyAskingPriceFixes(c, fix.inventoryItemId, requestedPrice, schema)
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

        val requestedIssueYear = fix.issueYear
        if (requestedIssueYear != null) {
            c.prepareStatement("UPDATE reference_item SET issue_year = ?$updatedAtClause WHERE id = ?").use { stmt ->
                stmt.setLong(1, requestedIssueYear)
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
