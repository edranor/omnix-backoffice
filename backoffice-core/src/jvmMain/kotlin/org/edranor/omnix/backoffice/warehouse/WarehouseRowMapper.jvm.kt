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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus

import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.sql.Connection
import java.sql.ResultSet
import java.util.UUID

internal class WarehouseRowMapper(
    private val locator: WarehouseDatabaseLocator,
    private val json: Json,
) {
    fun mapRowToSummary(rs: ResultSet): WarehouseItemSummary {
        val detailsJson = rs.getString("details")
        val detailsMap = mutableMapOf<String, String>()
        if (!detailsJson.isNullOrBlank()) {
            try {
                val element = json.parseToJsonElement(detailsJson)
                if (element is JsonObject) {
                    for ((k, v) in element) {
                        detailsMap[k] = if (v is kotlinx.serialization.json.JsonPrimitive) {
                            v.content
                        } else {
                            v.toString()
                        }
                    }
                }
            } catch (e: Exception) {
                BackofficeLogger.warn("WarehouseRowMapper", "Failed to parse warehouse item details JSON: ${e.message ?: e::class.simpleName}", e)
            }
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

        val rawStatus = rs.getString("status") ?: WarehouseItemStatus.OWNED.name
        val sfStatus = rs.getString("listing_status")
        val storageLocation = try {
            rs.getString("storage_location")?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseRowMapper", "Failed to read optional column 'storage_location': ${e.message ?: e::class.simpleName}", e)
            null
        }
        // If an item has zero or missing asking price on migration/warehouse without active listing, it must be flagged FOR_SALE_INVALID
        val parsedStatus = WarehouseItemStatus.fromRaw(rawStatus)?.normalized()
        val effectiveStatus = if (parsedStatus != null && parsedStatus.isForSaleLike && (askingPrice == null || askingPrice <= 0.0) && sfStatus != BackofficeListingStatus.ACTIVE.name) {
            WarehouseItemStatus.FOR_SALE_INVALID.name
        } else {
            parsedStatus?.name ?: rawStatus
        }

        val purchasePrice = try {
            val v = rs.getDouble("purchase_price")
            if (rs.wasNull()) null else v
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseRowMapper", "Failed to read optional column 'purchase_price': ${e.message ?: e::class.simpleName}", e)
            null
        }
        val soldPrice = try {
            val v = rs.getDouble("sold_price")
            if (rs.wasNull()) null else v
        } catch (e: Exception) {
            BackofficeLogger.warn("WarehouseRowMapper", "Failed to read optional column 'sold_price': ${e.message ?: e::class.simpleName}", e)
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
            targetChannel = ChannelPolicy.DIRECT_CHANNEL,
            sellerNotes = rs.getString("seller_notes"),
            lastErrorMessage = try {
                rs.getString("last_error_message")
            } catch (e: Exception) {
                BackofficeLogger.warn("WarehouseRowMapper", "Failed to read optional column 'last_error_message': ${e.message ?: e::class.simpleName}", e)
                null
            },
            details = detailsMap,
        )
    }

    fun resolveOrCreateCountryId(conn: Connection, countryName: String): String {
        val trimmed = countryName.trim()
        val hasDisplayName = locator.hasColumn(conn, "country", "display_name")
        val hasDefaultChannel = locator.hasColumn(conn, "country", "default_channel")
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
        val defChannel = ChannelPolicy.DIRECT_CHANNEL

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
}
