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
    val targetChannel: String? = null,
    val details: Map<String, String> = emptyMap(),
    val images: List<WarehouseImageInfo> = emptyList(),
)
