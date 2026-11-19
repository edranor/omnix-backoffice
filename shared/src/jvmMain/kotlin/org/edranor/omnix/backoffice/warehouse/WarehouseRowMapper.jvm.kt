package org.edranor.omnix.backoffice.warehouse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.storefront.domain.JurisdictionPolicy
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
}
