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
    fun testCountryAlwaysResolvesToDirect() {
        val below = ChannelPolicy.resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 3.50,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", below.defaultChannel)
        assertEquals("DIRECT", below.effectiveChannel)
        assertFalse(below.isAutoRoutedBelowThreshold)
        assertFalse(below.isBelowEbayThresholdWarning)
        assertEquals("Direct", below.displayBadgeLabel)

        val above = ChannelPolicy.resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 5.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", above.defaultChannel)
        assertEquals("DIRECT", above.effectiveChannel)
        assertFalse(above.isAutoRoutedBelowThreshold)
        assertEquals("Direct", above.displayBadgeLabel)
    }

    @Test
    fun testExplicitOverridesNormalizeToDirect() {
        val directOverride = ChannelPolicy.resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = "DIRECT",
            countryCode = "GB",
            countryName = "United Kingdom",
            askingPrice = 25.00,
            minEbayItemValue = 5.00,
        )
        assertEquals("DIRECT", directOverride.defaultChannel)
        assertEquals("DIRECT", directOverride.effectiveChannel)
        assertFalse(directOverride.isBelowEbayThresholdWarning)
        assertNull(directOverride.warningMessage)
        assertEquals("Direct", directOverride.displayBadgeLabel)
    }

    @Test
    fun testThresholdDriftEvaluationReturnsNone() {
        val drift = ChannelPolicy.evaluateListingThresholdDrift(
            currentListingChannel = "DIRECT",
            askingPrice = 3.50,
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = "GB",
            countryName = "United Kingdom",
            minEbayItemValue = 5.00,
        )
        assertEquals(ThresholdDriftType.NONE, drift.driftType)
        assertEquals("DIRECT", drift.recommendedChannel)
        assertEquals("DIRECT", drift.currentChannel)
        assertFalse(drift.isPinnedOverride)
    }
}
