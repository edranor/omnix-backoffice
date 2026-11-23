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

object SkuGenerator {

    const val STARTING_SEQUENCE_NUMBER = 10001L

    /**
     * Resolves a clean 4-letter category prefix for SKU generation (e.g. COIN, NOTE, STMP, CARD).
     */
    fun resolveCategoryPrefix(
        categoryCode: String? = null,
        categoryName: String? = null,
    ): String {
        val norm = (categoryCode ?: categoryName ?: "ITEM").trim().uppercase()
        return when {
            norm.contains("COIN") || norm.contains("NUMIS") -> "COIN"
            norm.contains("BANK") || norm.contains("NOTE") || norm.contains("PAPER") -> "NOTE"
            norm.contains("STAMP") || norm.contains("STMP") || norm.contains("PHILAT") -> "STMP"
            norm.contains("CARD") || norm.contains("CIGAR") -> "CARD"
            else -> norm.filter { it.isLetter() }.take(4).padEnd(4, 'X')
        }
    }

    /**
     * Generates a formatted SKU string.
     */
    fun formatSku(prefix: String, sequenceNumber: Long): String {
        return "$prefix-$sequenceNumber"
    }

    /**
     * Extracts the sequence number from an SKU (e.g. "COIN-10005" -> 10005L).
     */
    fun extractSequenceNumber(sku: String): Long? {
        val idx = sku.lastIndexOf('-')
        if (idx < 0 || idx == sku.length - 1) return null
        return sku.substring(idx + 1).toLongOrNull()
    }

    /**
     * Computes the next sequential SKU for a given category prefix given the highest known sequence number.
     */
    fun computeNextSku(prefix: String, highestKnownNumber: Long?): String {
        val nextNum = if (highestKnownNumber == null || highestKnownNumber < STARTING_SEQUENCE_NUMBER) {
            STARTING_SEQUENCE_NUMBER
        } else {
            highestKnownNumber + 1
        }
        return formatSku(prefix, nextNum)
    }

    /**
     * Determines the SKU for an inventory item.
     *
     * Rules:
     * 1. If the item already has an SKU assigned (either in existing listing or in inventory tracking),
     *    it permanently retains that existing SKU.
     * 2. If the item does not have an SKU, generates the next sequential SKU for the category prefix.
     */
    fun resolveOrGenerateSku(
        inventoryItemId: String,
        categoryPrefix: String,
        existingSkuForThisItem: String?,
        highestSequenceNumberForPrefix: Long?,
    ): String {
        if (!existingSkuForThisItem.isNullOrBlank()) {
            return existingSkuForThisItem
        }
        return computeNextSku(categoryPrefix, highestSequenceNumberForPrefix)
    }
}
