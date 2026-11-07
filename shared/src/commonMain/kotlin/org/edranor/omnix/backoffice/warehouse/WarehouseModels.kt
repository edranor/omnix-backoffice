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

import kotlinx.serialization.Serializable

@Serializable
data class WarehouseImageInfo(
    val hash: String,
    val role: String = "ADDITIONAL",
    val caption: String? = null,
    val filePath: String? = null,
    val isPrimary: Boolean = false,
)

@Serializable
data class WarehouseItemSummary(
    val inventoryItemId: String,
    val referenceItemId: String? = null,
    val categoryCode: String? = null,
    val categoryName: String? = null,
    val title: String,
    val countryCode: String? = null,
    val countryName: String? = null,
    val section: String? = null,
    val set: String? = null,
    val theme: String? = null,
    val issueYear: Long? = null,
    val faceValue: String? = null,
    val faceValueInscription: String? = null,
    val additionalText: String? = null,
    val conditionCode: String? = null,
    val conditionName: String? = null,
    val certificationService: String? = null,
    val certificationNumber: String? = null,
    val certificationGrade: String? = null,
    val storageLocation: String? = null,
    val status: String = "OWNED",
    val acquisitionDate: String? = null,
    val acquiredFrom: String? = null,
    val purchasePrice: Double? = null,
    val askingPrice: Double? = null,
    val soldPrice: Double? = null,
    val soldDate: String? = null,
    val soldTo: String? = null,
    val sellerNotes: String? = null,
    val sku: String? = null,
    val storefrontListingId: String? = null,
    val storefrontStatus: String? = null,
    val countryDefaultChannel: String? = null,
    val channelOverride: String? = null,
    val targetChannel: String? = null,
    val lastErrorMessage: String? = null,
    val details: Map<String, String> = emptyMap(),
    val images: List<WarehouseImageInfo> = emptyList(),
)

private val YEAR_IN_TITLE_REGEX = Regex("\\b(1[0-9]{3}|20[0-2][0-9])\\b")

fun WarehouseItemSummary.isSpecialtySetOrLot(): Boolean {
    val sec = section?.lowercase() ?: ""
    if (sec.contains("set") || sec.contains("proof") || sec.contains("bulk") || sec.contains("lot")) {
        return true
    }
    if (details["is_lot"].equals("true", ignoreCase = true) || details["lot_type"].equals("LOT", ignoreCase = true)) {
        return true
    }
    return false
}

fun WarehouseItemSummary.validationIssues(allowZeroPrice: Boolean = false): List<String> = buildList {
    if (images.isEmpty()) {
        add("Missing Image(s)")
    }
    val effectivePrice = askingPrice ?: purchasePrice ?: 0.0
    if (!allowZeroPrice && effectivePrice <= 0.0) {
        add("£0.00 Asking Price")
    }
    val isUntitled = title.isBlank() || title.equals("Untitled Item", ignoreCase = true)
    if (isUntitled) {
        add("Missing Title")
    } else {
        if ((countryName.isNullOrBlank() ||
                countryName.equals("Unknown Country", ignoreCase = true) ||
                countryName.equals("Unknown", ignoreCase = true)) &&
            (!faceValue.isNullOrBlank() || details.containsKey("Drupal NID") || details.containsKey("Source"))
        ) {
            add("Missing Country")
        }
        if (issueYear == null && !isSpecialtySetOrLot() && !YEAR_IN_TITLE_REGEX.containsMatchIn(title)) {
            add("Missing Year")
        }
        val countryAndYearOnly = listOfNotNull(countryName?.trim(), issueYear?.toString()).joinToString(" ")
        if (faceValue.isNullOrBlank() && countryAndYearOnly.isNotBlank() && title.trim().equals(countryAndYearOnly, ignoreCase = true)) {
            add("Missing Denomination")
        }
    }
    val err = lastErrorMessage?.trim()?.takeIf { it.isNotBlank() }
    if (err != null && none { err.contains(it, ignoreCase = true) }) {
        add(err)
    }
}

fun WarehouseItemSummary.isTitleInError(): Boolean =
    title.isBlank() || title.equals("Untitled Item", ignoreCase = true)

fun WarehouseItemSummary.isCountryInError(): Boolean =
    "Missing Country" in validationIssues(allowZeroPrice = true) ||
        countryName.isNullOrBlank() ||
        countryName.equals("Unknown Country", ignoreCase = true) ||
        countryName.equals("Unknown", ignoreCase = true)

fun WarehouseItemSummary.isYearInError(): Boolean =
    "Missing Year" in validationIssues(allowZeroPrice = true) ||
        (isTitleInError() && issueYear == null && !isSpecialtySetOrLot())

fun WarehouseItemSummary.isDenominationInError(): Boolean =
    "Missing Denomination" in validationIssues(allowZeroPrice = true)

fun WarehouseItemSummary.isPriceInError(allowZeroPrice: Boolean = false): Boolean =
    !allowZeroPrice && (askingPrice ?: purchasePrice ?: 0.0) <= 0.0

fun WarehouseItemSummary.hasFixableValidationIssues(allowZeroPrice: Boolean = false): Boolean =
    isTitleInError() ||
        isCountryInError() ||
        isYearInError() ||
        isDenominationInError() ||
        isPriceInError(allowZeroPrice)

@Serializable
data class WarehouseValidationFix(
    val inventoryItemId: String,
    val title: String? = null,
    val countryName: String? = null,
    val issueYear: Long? = null,
    val faceValue: String? = null,
    val askingPrice: Double? = null,
)
