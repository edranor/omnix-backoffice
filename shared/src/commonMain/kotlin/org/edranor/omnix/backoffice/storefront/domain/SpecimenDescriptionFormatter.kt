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

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

fun formatItemDescription(
    title: String,
    additionalText: String? = null,
    issueYear: Long? = null,
    gradeCode: String? = null,
): String {
    val cleanAddText = additionalText?.trim()?.takeIf { it.isNotBlank() }
    val formattedAddText = if (cleanAddText != null) "[$cleanAddText]" else null
    val formattedGrade = gradeCode?.trim()?.takeIf { it.isNotBlank() }?.let { "Grade:$it" }

    var baseTitle = title.trim()
    if (cleanAddText != null) {
        if (baseTitle.endsWith(" - $cleanAddText")) {
            baseTitle = baseTitle.removeSuffix(" - $cleanAddText").trim()
        } else if (baseTitle.endsWith(" [$cleanAddText]")) {
            baseTitle = baseTitle.removeSuffix(" [$cleanAddText]").trim()
        } else if (baseTitle.endsWith(" $cleanAddText")) {
            baseTitle = baseTitle.removeSuffix(" $cleanAddText").trim()
        }
    }

    val extraParts = listOfNotNull(formattedAddText, formattedGrade)
    val extraStr = if (extraParts.isNotEmpty()) extraParts.joinToString(" ") else null

    if (issueYear != null) {
        val yStr = issueYear.toString()
        if (baseTitle.contains(yStr)) {
            return if (extraStr != null) {
                baseTitle.replaceFirst(yStr, "$yStr $extraStr")
            } else {
                baseTitle
            }
        } else {
            return if (extraStr != null) {
                "$baseTitle $yStr $extraStr"
            } else {
                "$baseTitle $yStr"
            }
        }
    }

    return if (extraStr != null) "$baseTitle $extraStr" else baseTitle
}

fun WarehouseItemSummary.toDerivedDescription(): String {
    val gradeCode = conditionCode?.takeIf { it.isNotBlank() } ?: details["Grade"]?.takeIf { it.isNotBlank() }
    val addText = additionalText?.takeIf { it.isNotBlank() } ?: section?.takeIf { it.isNotBlank() }
    return formatItemDescription(title, addText, issueYear, gradeCode)
}

fun Storefront_listing.toDerivedDescription(json: Json = Json { ignoreUnknownKeys = true }): String? {
    if (payload_json.isNotBlank() && payload_json != "{}") {
        try {
            val payload = json.decodeFromString(ListingPayload.serializer(), payload_json)
            val gradeCode = payload.item.conditionCode?.takeIf { it.isNotBlank() }
                ?: payload.item.attributes["Grade"]?.takeIf { it.isNotBlank() }
            val addText = payload.item.additionalText?.takeIf { it.isNotBlank() }
                ?: payload.item.section?.takeIf { it.isNotBlank() }
            return formatItemDescription(payload.item.title, addText, payload.item.issueYear, gradeCode)
        } catch (_: Exception) {
        }
    }
    return listing_title_override?.takeIf { it.isNotBlank() }
}

private val KNOWN_MULTIWORD_COUNTRIES = listOf(
    "great britain", "united kingdom", "united states", "south africa",
    "new zealand", "isle of man", "east africa", "central africa",
    "west africa", "hong kong", "czech republic", "saudi arabia",
    "sri lanka", "costa rica", "puerto rico", "sierra leone",
    "papua new guinea", "trinidad & tobago", "dominican republic",
    "falkland islands", "cayman islands", "cook islands", "solomon islands",
    "british virgin islands", "british west africa", "british caribbean",
    "east caribbean", "french indo-china", "french west africa",
    "french polynesia", "german east africa", "saint helena", "st helena",
    "st. helena", "channel islands"
)

private val YEAR_REGEX = Regex("""\b(1[6-9]\d\d|20\d\d)\b""")
private val TITLE_YEAR_MATCH_REGEX = Regex("""^(.*?)\s+\b(1[6-9]\d\d|20\d\d)\b(\s*(?:\([^)]+\)|[-—].*))?$""")

fun formatNumismaticTitle(title: String): String {
    val trimmed = title.trim()
    if (trimmed.isEmpty()) return ""

    // If it's a lot, set, or contains a date range (e.g. 1887-1901 or 1920/1921), preserve as is
    if (trimmed.contains(Regex("""\b(lot|set|collection|accumulation|mixed)\b""", RegexOption.IGNORE_CASE)) ||
        trimmed.contains(Regex("""\b(1[6-9]\d\d|20\d\d)\s*[-–/]\s*(1[6-9]\d\d|20\d\d|\d{2})\b"""))) {
        return trimmed
    }

    // If starts with year (e.g. "1902 Great Britain..."), already has year first
    if (Regex("""^\b(1[6-9]\d\d|20\d\d)\b""").containsMatchIn(trimmed)) {
        return trimmed
    }

    val match = TITLE_YEAR_MATCH_REGEX.find(trimmed) ?: return trimmed
    val beforeYear = match.groupValues[1].trim()
    val year = match.groupValues[2]
    val suffix = match.groupValues[3]

    // If beforeYear already has a year in it, keep as is
    if (YEAR_REGEX.containsMatchIn(beforeYear)) {
        return trimmed
    }

    val lower = beforeYear.lowercase()
    var matchedCountry: String? = null

    for (c in KNOWN_MULTIWORD_COUNTRIES) {
        if (lower == c || lower.startsWith("$c ")) {
            matchedCountry = beforeYear.substring(0, c.length)
            break
        }
    }

    if (matchedCountry == null) {
        val firstSpace = beforeYear.indexOf(' ')
        if (firstSpace > 0) {
            matchedCountry = beforeYear.substring(0, firstSpace)
        }
    }

    if (matchedCountry == null) return trimmed

    val faceValue = beforeYear.substring(matchedCountry.length).trim()
    if (faceValue.isEmpty()) return trimmed

    return "$matchedCountry $year $faceValue$suffix"
}
