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

import org.edranor.omnix.backoffice.storefront.domain.ListingFormat
import org.edranor.omnix.backoffice.storefront.domain.StorefrontPayloadBuilder
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StorefrontPayloadBuilderTest {

    @Test
    fun testBuildListingPayloadWithNumismaticDetails() {
        val item = WarehouseItemSummary(
            inventoryItemId = "item_1902_sov",
            referenceItemId = "ref_1902_sov",
            categoryCode = "COIN",
            categoryName = "Coins",
            title = "1902 Edward VII Gold Sovereign",
            countryCode = "GB",
            countryName = "United Kingdom",
            section = "Edward VII (1901-1910)",
            issueYear = 1902L,
            faceValue = "1 Sovereign",
            faceValueInscription = "ONE SOVEREIGN",
            additionalText = "St George and the Dragon",
            conditionCode = "EF45",
            conditionName = "Extremely Fine",
            certificationService = "PCGS",
            certificationNumber = "48392019",
            certificationGrade = "EF 45",
            status = "FOR_SALE",
            askingPrice = 495.0,
            sku = "COIN-10001",
            details = mapOf(
                "Mintage" to "2,100,000",
                "Weight" to "7.988g",
                "buyer_email" to "private@example.com",
                "sold_price" to "450.00",
            ),
            images = listOf(
                WarehouseImageInfo(hash = "hash_obverse", isPrimary = true, caption = "Obverse Portrait"),
                WarehouseImageInfo(hash = "hash_reverse", isPrimary = false, caption = "Reverse St George"),
            ),
        )

        val payload = StorefrontPayloadBuilder.buildListingPayload(
            item = item,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(
                sku = "COIN-10001",
                targetChannel = "DIRECT",
                askingPrice = 495.0,
            ),
        )

        assertEquals("item_1902_sov", payload.inventoryItemId)
        assertEquals("COIN-10001", payload.sku)
        assertEquals("direct", payload.targetChannel)
        assertEquals(495.0, payload.pricing.askingPrice)
        assertEquals(ListingFormat.FIXED_PRICE, payload.pricing.listingFormat)

        val details = payload.item
        assertEquals("1902 Edward VII Gold Sovereign", details.title)
        assertEquals("COIN", details.categoryCode)
        assertEquals("GB", details.countryCode)
        assertEquals("United Kingdom", details.countryName)
        assertEquals(1902L, details.issueYear)
        assertEquals("ONE SOVEREIGN", details.faceValueInscription)
        assertEquals("St George and the Dragon", details.additionalText)
        assertEquals("EF45", details.conditionCode)

        assertNotNull(details.certification)
        assertEquals("PCGS", details.certification.service)
        assertEquals("48392019", details.certification.certNumber)
        assertEquals("EF 45", details.certification.grade)

        // Sensitive attributes must be filtered out
        assertTrue(details.attributes.containsKey("Mintage"))
        assertTrue(details.attributes.containsKey("Weight"))
        assertFalse(details.attributes.containsKey("buyer_email"))
        assertFalse(details.attributes.containsKey("sold_price"))

        // Image hashes role verification
        assertEquals(2, details.imageHashes.size)
        assertEquals("PRIMARY_OBVERSE", details.imageHashes[0].role)
        assertEquals("hash_obverse", details.imageHashes[0].hash)
        assertEquals("REVERSE", details.imageHashes[1].role)
        assertEquals("hash_reverse", details.imageHashes[1].hash)
    }

    @Test
    fun testBestOfferConfiguration() {
        val item = WarehouseItemSummary(
            inventoryItemId = "item_offer",
            title = "Silver Crown",
            askingPrice = 100.0,
        )

        val payload = StorefrontPayloadBuilder.buildListingPayload(
            item = item,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(
                allowBestOffer = true,
                autoAcceptPrice = 90.0,
                minimumOfferPrice = 75.0,
            ),
        )

        assertEquals(ListingFormat.BEST_OFFER, payload.pricing.listingFormat)
        val bo = payload.pricing.bestOffer
        assertNotNull(bo)
        assertTrue(bo.enabled)
        assertEquals(90.0, bo.autoAcceptPrice)
        assertEquals(75.0, bo.minimumOfferPrice)
    }

    @Test
    fun testJurisdictionRoutingForSanctionedCountries() {
        val cubanItem = WarehouseItemSummary(
            inventoryItemId = "cuba_peso",
            title = "1915 Cuba 1 Peso Silver",
            countryCode = "CU",
            countryName = "Cuba",
            askingPrice = 65.0,
        )

        val payload = StorefrontPayloadBuilder.buildListingPayload(
            item = cubanItem,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(targetChannel = "EBAY"),
        )

        assertEquals("direct", payload.targetChannel)
    }

    @Test
    fun testLegacyChannelValuesAlwaysNormalizeToDirectInPayload() {
        val britishItem = WarehouseItemSummary(
            inventoryItemId = "uk_shilling",
            title = "1887 UK Victoria Shilling",
            countryCode = "GB",
            countryName = "United Kingdom",
            targetChannel = "COLNECT",
            askingPrice = 25.0,
        )

        val ebayPayload = StorefrontPayloadBuilder.buildListingPayload(
            item = britishItem,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(targetChannel = "EBAY"),
        )
        assertEquals("direct", ebayPayload.targetChannel)

        val colnectPayload = StorefrontPayloadBuilder.buildListingPayload(
            item = britishItem,
            options = StorefrontPayloadBuilder.ListingPayloadOptions(targetChannel = "COLNECT"),
        )
        assertEquals("direct", colnectPayload.targetChannel)
    }
}
