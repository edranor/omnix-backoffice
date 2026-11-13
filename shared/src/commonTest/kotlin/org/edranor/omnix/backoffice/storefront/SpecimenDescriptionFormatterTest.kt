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

import org.edranor.omnix.backoffice.storefront.domain.extractPayloadDescription
import org.edranor.omnix.backoffice.storefront.domain.extractPayloadSku
import org.edranor.omnix.backoffice.storefront.domain.formatActivityEventSummary
import org.edranor.omnix.backoffice.storefront.domain.formatNumismaticTitle
import org.edranor.omnix.backoffice.storefront.domain.toDisplayLabel
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SpecimenDescriptionFormatterTest {

    @Test
    fun testFormatNumismaticTitleReordersYearBeforeFaceValue() {
        assertEquals(
            "Great Britain 1944 Half Crown (GVF)",
            formatNumismaticTitle("Great Britain Half Crown 1944 (GVF)")
        )
        assertEquals(
            "Bahrain 1965 5 Fils",
            formatNumismaticTitle("Bahrain 5 Fils 1965")
        )
        assertEquals(
            "Chile 1982 10 Peso",
            formatNumismaticTitle("Chile 10 Peso 1982")
        )
        assertEquals(
            "Indonesia 1994 25 Rupiah",
            formatNumismaticTitle("Indonesia 25 Rupiah 1994")
        )
        assertEquals(
            "Sweden 1970 50 Ore",
            formatNumismaticTitle("Sweden 50 Ore 1970")
        )
        assertEquals(
            "South Africa 1987 50 Cents",
            formatNumismaticTitle("South Africa 50 Cents 1987")
        )
    }

    @Test
    fun testFormatNumismaticTitlePreservesAlreadyReorderedOrYearFirstTitles() {
        assertEquals(
            "1902 Great Britain Edward VII Gold Sovereign - Matte Proof",
            formatNumismaticTitle("1902 Great Britain Edward VII Gold Sovereign - Matte Proof")
        )
        assertEquals(
            "Great Britain 1944 Half Crown",
            formatNumismaticTitle("Great Britain 1944 Half Crown")
        )
    }

    @Test
    fun testWarehouseItemToDisplayLabelUsesDerivedDescriptionBeforeSku() {
        val fullItem = WarehouseItemSummary(
            inventoryItemId = "inv_1234567890",
            title = "1887 Double Florin",
            issueYear = 1887L,
            conditionCode = "EF",
            status = "FOR_SALE",
            additionalText = "Victoria",
            sku = "COIN-10001",
        )
        assertEquals("1887 [Victoria] Grade:EF Double Florin", fullItem.toDisplayLabel())

        val skuFallbackItem = WarehouseItemSummary(
            inventoryItemId = "inv_1234567890",
            title = "",
            status = "FOR_SALE",
        )
        assertEquals("COIN-10002", skuFallbackItem.toDisplayLabel(fallbackSku = "COIN-10002"))
        assertEquals("item", skuFallbackItem.toDisplayLabel())
    }

    @Test
    fun testFormatActivityEventSummarySanitizesLegacyIds() {
        val autoPub = formatActivityEventSummary(
            summary = "Auto-published item inv_9876543210abcdef with SKU COIN-10009.",
            inventoryItemId = "inv_9876543210abcdef",
            itemDescription = "1902 Sovereign",
            sku = "COIN-10009",
        )
        assertEquals("Auto-published item 1902 Sovereign with SKU COIN-10009.", autoPub)
        assertFalse(autoPub.contains("inv_"))

        val drained = formatActivityEventSummary(
            summary = "Drained queued listing lst_abcdef1234, assigned SKU COIN-10010 and activated.",
            sku = "COIN-10010",
            listingId = "lst_abcdef1234",
        )
        assertEquals("Drained queued listing COIN-10010, assigned SKU COIN-10010 and activated.", drained)
        assertFalse(drained.contains("lst_"))

        val hold = formatActivityEventSummary(
            summary = "Placed COIN-10011 on hold (res_99887766) for Alice (£25.00).",
            sku = "COIN-10011",
        )
        assertEquals("Placed COIN-10011 on hold for Alice (£25.00).", hold)
        assertFalse(hold.contains("res_"))
    }

    @Test
    fun testExtractPayloadHelpers() {
        val jsonPayload = """
            {
              "inventoryItemId": "inv_111",
              "targetChannel": "DIRECT",
              "pricing": {"askingPrice": 50.0, "currency": "GBP"},
              "item": {"title": "Penny", "issueYear": 1911, "conditionCode": "VF"},
              "sku": "COIN-10099"
            }
        """.trimIndent()
        assertEquals("Penny 1911 Grade:VF", extractPayloadDescription(jsonPayload))
        assertEquals("COIN-10099", extractPayloadSku(jsonPayload))
    }
}
