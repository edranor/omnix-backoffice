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

import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelPolicyTest {

    @Test
    fun testNormalizeChannelAlwaysResolvesLegacyChannelsToDirect() {
        listOf(
            null,
            "",
            "   ",
            "DIRECT",
            "direct",
            "SHOWCASE",
            "EBAY",
            "ebay",
            "COLNECT",
            "colnect",
            "DEFAULT",
            "COUNTRY_DEFAULT",
        ).forEach { raw ->
            assertEquals("DIRECT", ChannelPolicy.normalizeChannel(raw), "Expected '$raw' to normalize to DIRECT")
        }
    }

    @Test
    fun testResolveRoutesAllItemsToDirectWhileReportingRestrictedJurisdictions() {
        val unrestricted = ChannelPolicy.resolve(
            countryCode = "GB",
            countryName = "United Kingdom",
        )
        assertEquals("DIRECT", unrestricted.effectiveChannel)
        assertFalse(unrestricted.isRestrictedJurisdiction)
        assertEquals("Direct", unrestricted.displayBadgeLabel)

        val sanctioned = ChannelPolicy.resolve(
            countryCode = "CU",
            countryName = "Cuba",
        )
        assertEquals("DIRECT", sanctioned.effectiveChannel)
        assertTrue(sanctioned.isRestrictedJurisdiction)
        assertEquals("Direct", sanctioned.displayBadgeLabel)
    }

    @Test
    fun testResolveForItemIgnoresLegacyItemTargetChannelAndRoutesToDirect() {
        val item = WarehouseItemSummary(
            inventoryItemId = "inv_legacy_ch",
            title = "1887 Shilling",
            countryCode = "FR",
            countryName = "France",
            targetChannel = "COLNECT",
            askingPrice = 12.50,
        )
        val res = ChannelPolicy.resolveForItem(item)
        assertEquals("DIRECT", res.effectiveChannel)
        assertFalse(res.isRestrictedJurisdiction)
        assertEquals("Direct", res.displayBadgeLabel)
    }
}
