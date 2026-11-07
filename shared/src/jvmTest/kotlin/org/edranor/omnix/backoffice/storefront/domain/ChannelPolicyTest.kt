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

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelPolicyTest {

    @Test
    fun testCountryDirectDefaultRegardlessOfPrice() {
        val belowThreshold = ChannelPolicy.resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = "FR",
            countryName = "France",
            askingPrice = 1.50,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", belowThreshold.defaultChannel)
        assertEquals("DIRECT", belowThreshold.effectiveChannel)
        assertFalse(belowThreshold.isAutoRoutedBelowThreshold)
        assertFalse(belowThreshold.isBelowEbayThresholdWarning)
        assertEquals("Direct", belowThreshold.displayBadgeLabel)

        val aboveThreshold = ChannelPolicy.resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = "FR",
            countryName = "France",
            askingPrice = 50.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", aboveThreshold.defaultChannel)
        assertEquals("DIRECT", aboveThreshold.effectiveChannel)
        assertFalse(aboveThreshold.isAutoRoutedBelowThreshold)
        assertEquals("Direct", aboveThreshold.displayBadgeLabel)
    }

    @Test
    fun testCountryEbayDefaultsToDirectWhenBelowThresholdAndEbayWhenAtOrAbove() {
        val below = ChannelPolicy.resolve(
            countryDefaultChannel = "EBAY",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 3.50,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", below.defaultChannel)
        assertEquals("DIRECT", below.effectiveChannel)
        assertTrue(below.isAutoRoutedBelowThreshold)
        assertFalse(below.isBelowEbayThresholdWarning)
        assertEquals("Direct", below.displayBadgeLabel)

        val above = ChannelPolicy.resolve(
            countryDefaultChannel = "EBAY",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 5.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("EBAY", above.defaultChannel)
        assertEquals("EBAY", above.effectiveChannel)
        assertFalse(above.isAutoRoutedBelowThreshold)
        assertEquals("eBay", above.displayBadgeLabel)
    }

    @Test
    fun testExplicitOverridesAndBelowThresholdWarning() {
        // Explicit EBAY override below threshold -> honors EBAY and emits warning
        val ebayOverrideBelow = ChannelPolicy.resolve(
            countryDefaultChannel = "EBAY",
            channelOverride = "EBAY",
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 2.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", ebayOverrideBelow.defaultChannel)
        assertEquals("EBAY", ebayOverrideBelow.effectiveChannel)
        assertFalse(ebayOverrideBelow.isAutoRoutedBelowThreshold)
        assertTrue(ebayOverrideBelow.isBelowEbayThresholdWarning)
        assertNotNull(ebayOverrideBelow.warningMessage)
        assertEquals("eBay (⚠ < £5.00)", ebayOverrideBelow.displayBadgeLabel)

        // Explicit DIRECT override above threshold -> honors DIRECT without warning
        val directOverrideAbove = ChannelPolicy.resolve(
            countryDefaultChannel = "EBAY",
            channelOverride = "DIRECT",
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 25.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("EBAY", directOverrideAbove.defaultChannel)
        assertEquals("DIRECT", directOverrideAbove.effectiveChannel)
        assertFalse(directOverrideAbove.isBelowEbayThresholdWarning)
        assertNull(directOverrideAbove.warningMessage)
    }

    @Test
    fun testThresholdDriftEvaluationOnActiveListings() {
        // Active EBAY listing priced at £3.50 when threshold is raised to £5.00
        val ebayBelow = ChannelPolicy.evaluateListingThresholdDrift(
            currentListingChannel = "EBAY",
            askingPrice = 3.50,
            countryDefaultChannel = "EBAY",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            minEbayItemValue = 5.00,
        )
        assertEquals(ThresholdDriftType.EBAY_BELOW_THRESHOLD, ebayBelow.driftType)
        assertEquals("DIRECT", ebayBelow.recommendedChannel)

        // Same active EBAY listing when pinned with explicit EBAY override -> no drift
        val ebayPinned = ChannelPolicy.evaluateListingThresholdDrift(
            currentListingChannel = "EBAY",
            askingPrice = 3.50,
            countryDefaultChannel = "EBAY",
            channelOverride = "EBAY",
            countryCode = "GB",
            countryName = "United Kingdom",
            minEbayItemValue = 5.00,
        )
        assertEquals(ThresholdDriftType.NONE, ebayPinned.driftType)
        assertTrue(ebayPinned.isPinnedOverride)

        // Active DIRECT listing from eBay country priced at £4.00 when threshold is lowered to £2.50
        val directEligible = ChannelPolicy.evaluateListingThresholdDrift(
            currentListingChannel = "DIRECT",
            askingPrice = 4.00,
            countryDefaultChannel = "EBAY",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            minEbayItemValue = 2.50,
        )
        assertEquals(ThresholdDriftType.DIRECT_ELIGIBLE_FOR_EBAY, directEligible.driftType)
        assertEquals("EBAY", directEligible.recommendedChannel)
    }
}
