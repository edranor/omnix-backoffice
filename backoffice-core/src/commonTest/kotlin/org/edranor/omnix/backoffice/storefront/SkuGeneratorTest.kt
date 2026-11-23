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

package org.edranor.omnix.backoffice.storefront

import org.edranor.omnix.backoffice.storefront.domain.SkuGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SkuGeneratorTest {

    @Test
    fun testResolveCategoryPrefix() {
        assertEquals("COIN", SkuGenerator.resolveCategoryPrefix(categoryCode = "COIN"))
        assertEquals("COIN", SkuGenerator.resolveCategoryPrefix(categoryName = "Coins of the World"))
        assertEquals("NOTE", SkuGenerator.resolveCategoryPrefix(categoryCode = "BANKNOTE"))
        assertEquals("NOTE", SkuGenerator.resolveCategoryPrefix(categoryName = "Paper Money & Banknotes"))
        assertEquals("STMP", SkuGenerator.resolveCategoryPrefix(categoryCode = "STAMPS"))
        assertEquals("STMP", SkuGenerator.resolveCategoryPrefix(categoryName = "Postage Stamps"))
        assertEquals("CARD", SkuGenerator.resolveCategoryPrefix(categoryCode = "TRADING_CARD"))
        assertEquals("CARD", SkuGenerator.resolveCategoryPrefix(categoryName = "Cigarette Cards"))
        assertEquals("MEDA", SkuGenerator.resolveCategoryPrefix(categoryCode = "MEDALS"))
        assertEquals("ITEM", SkuGenerator.resolveCategoryPrefix(categoryCode = null, categoryName = null))
    }

    @Test
    fun testInitialSkuGenerationStartsAt10001() {
        val sku = SkuGenerator.computeNextSku("COIN", highestKnownNumber = null)
        assertEquals("COIN-10001", sku)
    }

    @Test
    fun testSequentialSkuProgression() {
        val sku1 = SkuGenerator.computeNextSku("COIN", 10001L)
        assertEquals("COIN-10002", sku1)

        val sku2 = SkuGenerator.computeNextSku("NOTE", 10042L)
        assertEquals("NOTE-10043", sku2)
    }

    @Test
    fun testExtractSequenceNumber() {
        assertEquals(10001L, SkuGenerator.extractSequenceNumber("COIN-10001"))
        assertEquals(10555L, SkuGenerator.extractSequenceNumber("STMP-10555"))
        assertNull(SkuGenerator.extractSequenceNumber("INVALID"))
        assertNull(SkuGenerator.extractSequenceNumber("COIN-"))
    }

    @Test
    fun testDistinctSkusForMultiplePhysicalCopiesOfSameReferenceItem() {
        val sharedReferenceItemId = "ref_1902_sovereign"
        val physicalCopy1 = "inv_item_copy_1"
        val physicalCopy2 = "inv_item_copy_2"

        // First copy gets COIN-10001
        val sku1 = SkuGenerator.resolveOrGenerateSku(
            inventoryItemId = physicalCopy1,
            categoryPrefix = "COIN",
            existingSkuForThisItem = null,
            highestSequenceNumberForPrefix = null,
        )
        assertEquals("COIN-10001", sku1)

        // Second physical copy of the exact same reference coin gets brand new unique sequential SKU
        val highestAfterFirst = SkuGenerator.extractSequenceNumber(sku1)
        val sku2 = SkuGenerator.resolveOrGenerateSku(
            inventoryItemId = physicalCopy2,
            categoryPrefix = "COIN",
            existingSkuForThisItem = null,
            highestSequenceNumberForPrefix = highestAfterFirst,
        )
        assertEquals("COIN-10002", sku2)
    }

    @Test
    fun testRetentionOfExistingSkuOnRepublishOrWithdrawal() {
        val inventoryItemId = "inv_item_123"
        val assignedSku = "COIN-10001"

        // Item was previously published and ended, now being re-published
        val reevaluatedSku = SkuGenerator.resolveOrGenerateSku(
            inventoryItemId = inventoryItemId,
            categoryPrefix = "COIN",
            existingSkuForThisItem = assignedSku,
            highestSequenceNumberForPrefix = 10050L,
        )

        // Must retain original SKU, not assign 10051
        assertEquals("COIN-10001", reevaluatedSku)
    }
}
