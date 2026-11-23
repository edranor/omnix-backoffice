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
    countryName: String? = null,
    faceValue: String? = null,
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
        val titleWithYear = if (baseTitle.contains(yStr)) baseTitle else "$baseTitle $yStr"
        val reordered = formatNumismaticTitle(titleWithYear, countryName = countryName, faceValue = faceValue)
        if (reordered != titleWithYear) {
            return if (extraStr != null) {
                val suffixMatch = TITLE_YEAR_MATCH_REGEX.find(titleWithYear)
                val suffix = suffixMatch?.groupValues?.get(3).orEmpty()
                if (suffix.isNotEmpty() && reordered.endsWith(suffix)) {
                    val core = reordered.removeSuffix(suffix).trimEnd()
                    "$core $extraStr$suffix"
                } else {
                    "$reordered $extraStr"
                }
            } else {
                reordered
            }
        } else {
            val alreadyCountryYearDenom = isCountryYearFaceValue(titleWithYear, yStr, countryName, faceValue)
            return if (extraStr != null) {
                if (alreadyCountryYearDenom) {
                    "$titleWithYear $extraStr"
                } else {
                    titleWithYear.replaceFirst(yStr, "$yStr $extraStr")
                }
            } else {
                titleWithYear
            }
        }
    }

    val reorderedNoYear = formatNumismaticTitle(baseTitle, countryName = countryName, faceValue = faceValue)
    return if (extraStr != null) "$reorderedNoYear $extraStr" else reorderedNoYear
}

fun WarehouseItemSummary.toDerivedDescription(): String {
    val gradeCode = conditionCode?.takeIf { it.isNotBlank() } ?: details["Grade"]?.takeIf { it.isNotBlank() }
    val addText = additionalText?.takeIf { it.isNotBlank() } ?: section?.takeIf { it.isNotBlank() }
    return formatItemDescription(
        title = title,
        additionalText = addText,
        issueYear = issueYear,
        gradeCode = gradeCode,
        countryName = countryName,
        faceValue = faceValue,
    )
}

fun Storefront_listing.toDerivedDescription(json: Json = org.edranor.omnix.backoffice.util.BackofficeJson.Default): String? =
    deriveListingDescription(payload_json, listing_title_override, json)

fun BackofficeListing.toDerivedDescription(json: Json = org.edranor.omnix.backoffice.util.BackofficeJson.Default): String? =
    deriveListingDescription(payloadJson, listingTitleOverride, json)

private fun deriveListingDescription(
    payloadJson: String,
    listingTitleOverride: String?,
    json: Json,
): String? {
    if (payloadJson.isNotBlank() && payloadJson != "{}") {
        try {
            val payload = json.decodeFromString(ListingPayload.serializer(), payloadJson)
            val gradeCode = payload.item.conditionCode?.takeIf { it.isNotBlank() }
                ?: payload.item.attributes["Grade"]?.takeIf { it.isNotBlank() }
            val addText = payload.item.additionalText?.takeIf { it.isNotBlank() }
                ?: payload.item.section?.takeIf { it.isNotBlank() }
            return formatItemDescription(
                title = payload.item.title,
                additionalText = addText,
                issueYear = payload.item.issueYear,
                gradeCode = gradeCode,
                countryName = payload.item.countryName,
                faceValue = payload.item.faceValue,
            )
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("SpecimenDescriptionFormatter", "Failed to decode listing payload for derived description: ${e.message ?: e::class.simpleName}")
        }
    }
    return listingTitleOverride?.takeIf { it.isNotBlank() }?.let { formatNumismaticTitle(it) }
}

private val KNOWN_MULTIWORD_COUNTRIES = listOf(
    "great britain", "united kingdom", "united states", "south africa",
    "south korea", "north korea", "czech slovak fed rep", "czech republic",
    "new zealand", "isle of man", "east africa", "central africa",
    "west africa", "hong kong", "saudi arabia", "sri lanka", "costa rica",
    "puerto rico", "sierra leone", "papua new guinea", "trinidad & tobago",
    "trinidad and tobago", "dominican republic", "falkland islands",
    "cayman islands", "cook islands", "solomon islands",
    "british virgin islands", "british west africa", "british caribbean",
    "british north borneo", "british honduras", "british guiana",
    "east caribbean", "french indo-china", "french west africa",
    "french equatorial africa", "french polynesia", "german east africa",
    "saint helena", "st helena", "st. helena", "channel islands",
    "bosnia and herzegovina", "bosnia & herzegovina", "netherlands antilles",
    "netherlands east indies", "belgian congo", "portuguese india",
    "straits settlements", "southern rhodesia", "northern rhodesia",
    "rhodesia and nyasaland", "el salvador", "san marino", "vatican city",
    "ivory coast", "cape verde", "equatorial guinea", "burkina faso",
    "central african republic", "united arab emirates", "soviet union",
)

private val DENOMINATION_WORDS = setOf(
    "half", "quarter", "one", "two", "three", "four", "five", "six",
    "seven", "eight", "nine", "ten", "twenty", "twenty-five", "fifty",
    "hundred", "farthing", "halfpenny", "penny", "pennies", "pence",
    "threepence", "fourpence", "sixpence", "shilling", "shillings",
    "florin", "crown", "double", "sovereign", "half-sovereign", "guinea",
    "groat", "cent", "cents", "centime", "centimes", "centavo", "centavos",
    "centesimo", "centesimi", "centimo", "centimos", "pfennig", "pfennige",
    "mark", "marks", "reichsmark", "franc", "francs", "lira", "lire",
    "peseta", "pesetas", "real", "reales", "reis", "escudo", "escudos",
    "gulden", "guilder", "ducat", "thaler", "taler", "kopek", "kopeks",
    "kopeck", "rouble", "roubles", "ruble", "rubles", "yen", "won",
    "dollar", "dollars", "peso", "pesos", "fils", "sen", "halierov",
    "haleru", "heller", "filler", "groschen", "kreuzer", "krona", "kroner",
    "kronor", "ore", "øre", "penni", "markka", "zloty", "grosz", "groszy",
    "leu", "lei", "bani", "lev", "leva", "stotinki", "dinar", "dinars",
    "dirham", "dirhams", "riyal", "riyals", "rupee", "rupees", "anna",
    "annas", "pice", "paisa", "paise", "baht", "satang", "cash", "mace",
    "drachma", "drachmai", "lepta", "para", "kurus", "piastre", "piastres",
    "bolivar", "boliviano", "sucre", "sol", "cruzeiro", "token", "medal", "jeton",
)

private fun isDenominationStartToken(token: String): Boolean {
    val clean = token.trim()
    if (clean.isEmpty()) return false
    val firstChar = clean[0]
    if (firstChar.isDigit() || firstChar in "½¼¾⅓⅔⅛⅜⅝⅞") return true
    val wordLower = clean.trim(',', '.', ';', ':', '(', ')').lowercase()
    return wordLower in DENOMINATION_WORDS
}

private fun isCountryYearFaceValue(
    title: String,
    yearStr: String,
    countryName: String?,
    faceValue: String?,
): Boolean {
    if (!countryName.isNullOrBlank() && !faceValue.isNullOrBlank()) {
        val expected = "${countryName.trim()} $yearStr ${faceValue.trim()}"
        if (title.startsWith(expected, ignoreCase = true)) return true
    }
    val match = Regex("""^(.+?)\s+\b$yearStr\b\s+(.+)$""").find(title.trim()) ?: return false
    val afterYearFirstWord = match.groupValues[2].trim().split(Regex("\\s+")).firstOrNull().orEmpty()
    return isDenominationStartToken(afterYearFirstWord)
}

private val YEAR_REGEX = Regex("""\b(1[6-9]\d\d|20\d\d)\b""")
private val TITLE_YEAR_MATCH_REGEX = Regex("""^(.*?)\s+\b(1[6-9]\d\d|20\d\d)\b(\s*(?:\([^)]+\)|[-—#].*))?$""")

fun formatNumismaticTitle(
    title: String,
    countryName: String? = null,
    faceValue: String? = null,
): String {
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

    val cleanCountry = countryName?.trim()?.takeIf { it.isNotBlank() }
    if (cleanCountry != null && lower.startsWith("${cleanCountry.lowercase()} ")) {
        matchedCountry = beforeYear.substring(0, cleanCountry.length)
    }

    if (matchedCountry == null) {
        for (c in KNOWN_MULTIWORD_COUNTRIES) {
            if (lower == c || lower.startsWith("$c ")) {
                matchedCountry = beforeYear.substring(0, c.length)
                break
            }
        }
    }

    if (matchedCountry == null) {
        val words = beforeYear.split(Regex("\\s+"))
        val denomIdx = (1 until words.size).firstOrNull { isDenominationStartToken(words[it]) }
        if (denomIdx != null) {
            matchedCountry = words.subList(0, denomIdx).joinToString(" ")
        }
    }

    if (matchedCountry == null) return trimmed

    val resolvedFaceValue = beforeYear.substring(matchedCountry.length).trim()
    if (resolvedFaceValue.isEmpty()) return trimmed

    return "$matchedCountry $year $resolvedFaceValue$suffix"
}

private val INV_ID_REGEX = Regex("""\binv_[A-Za-z0-9_-]+\b""")
private val LST_ID_REGEX = Regex("""\blst_[A-Za-z0-9_-]+\b""")
private val PAREN_RES_ID_REGEX = Regex("""\s*\(\s*res_[A-Za-z0-9_-]+\s*\)""")
private val LEADING_PAREN_RES_ID_REGEX = Regex("""\(\s*res_[A-Za-z0-9_-]+\s*,\s*""")
private val RES_ID_REGEX = Regex("""\bres_[A-Za-z0-9_-]+\b""")

/**
 * Returns a human-readable label for a warehouse item (derived description first, then title/SKU).
 */
fun WarehouseItemSummary.toDisplayLabel(fallbackSku: String? = null): String {
    return toDerivedDescription().takeIf { it.isNotBlank() }
        ?: title.takeIf { it.isNotBlank() }
        ?: sku?.takeIf { it.isNotBlank() }
        ?: fallbackSku?.takeIf { it.isNotBlank() }
        ?: "item"
}

/**
 * Extracts a derived human-readable item description from a stored listing `payload_json`.
 */
fun extractPayloadDescription(
    payloadJson: String?,
    json: Json = org.edranor.omnix.backoffice.util.BackofficeJson.Default,
): String? {
    if (payloadJson.isNullOrBlank() || payloadJson == "{}") return null
    return try {
        val payload = json.decodeFromString(ListingPayload.serializer(), payloadJson)
        val gradeCode = payload.item.conditionCode?.takeIf { it.isNotBlank() }
            ?: payload.item.attributes["Grade"]?.takeIf { it.isNotBlank() }
        val addText = payload.item.additionalText?.takeIf { it.isNotBlank() }
            ?: payload.item.section?.takeIf { it.isNotBlank() }
        formatItemDescription(
            title = payload.item.title,
            additionalText = addText,
            issueYear = payload.item.issueYear,
            gradeCode = gradeCode,
            countryName = payload.item.countryName,
            faceValue = payload.item.faceValue,
        ).takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.debug("SpecimenDescriptionFormatter", "Failed to extract description from payload JSON: ${e.message ?: e::class.simpleName}")
        null
    }
}

/**
 * Extracts the SKU from a stored listing `payload_json`, if present.
 */
fun extractPayloadSku(
    payloadJson: String?,
    json: Json = org.edranor.omnix.backoffice.util.BackofficeJson.Default,
): String? {
    if (payloadJson.isNullOrBlank() || payloadJson == "{}") return null
    return try {
        val payload = json.decodeFromString(ListingPayload.serializer(), payloadJson)
        payload.sku?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.debug("SpecimenDescriptionFormatter", "Failed to extract SKU from payload JSON: ${e.message ?: e::class.simpleName}")
        null
    }
}

/**
 * Replaces raw internal IDs (`inv_...`, `lst_...`, `res_...`, or a known item ID) in an
 * activity log summary with human-readable item descriptions or SKUs for UI display.
 */
fun formatActivityEventSummary(
    summary: String,
    inventoryItemId: String? = null,
    itemDescription: String? = null,
    sku: String? = null,
    listingId: String? = null,
): String {
    val itemReplacement = itemDescription?.takeIf { it.isNotBlank() }
        ?: sku?.takeIf { it.isNotBlank() }
        ?: "item"
    val listingReplacement = sku?.takeIf { it.isNotBlank() }
        ?: itemDescription?.takeIf { it.isNotBlank() }
        ?: "listing"

    var result = summary
    if (!inventoryItemId.isNullOrBlank() && result.contains(inventoryItemId)) {
        result = result.replace(inventoryItemId, itemReplacement)
    }
    if (!listingId.isNullOrBlank() && result.contains(listingId)) {
        result = result.replace(listingId, listingReplacement)
    }
    result = result.replace(INV_ID_REGEX, itemReplacement)
    result = result.replace(LST_ID_REGEX, listingReplacement)
    result = result.replace(PAREN_RES_ID_REGEX, "")
    result = result.replace(LEADING_PAREN_RES_ID_REGEX, "(")
    result = result.replace(RES_ID_REGEX, "hold")
    return result.trim()
}
