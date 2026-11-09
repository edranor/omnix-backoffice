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

import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

@Serializable
data class ChannelResolution(
    val countryDefaultChannel: String,
    val channelOverride: String?,
    val defaultChannel: String,
    val effectiveChannel: String,
    val isMarketplaceRestricted: Boolean,
    val isAutoRoutedBelowThreshold: Boolean,
    val isBelowEbayThresholdWarning: Boolean,
    val warningMessage: String?,
    val displayBadgeLabel: String,
)

@Serializable
enum class ThresholdDriftType {
    NONE,
    EBAY_BELOW_THRESHOLD,
    DIRECT_ELIGIBLE_FOR_EBAY,
}

@Serializable
data class ThresholdDriftEvaluation(
    val driftType: ThresholdDriftType,
    val currentChannel: String,
    val recommendedChannel: String,
    val isPinnedOverride: Boolean,
    val badgeLabel: String? = null,
    val description: String? = null,
)

object ChannelPolicy {

    const val DEFAULT_MIN_EBAY_VALUE = 0.0

    fun normalizeChannel(raw: String?): String? {
        val upper = raw?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        return when (upper) {
            "SHOWCASE", "EBAY", "DIRECT" -> "DIRECT"
            "DEFAULT", "COUNTRY_DEFAULT" -> null
            else -> upper
        }
    }

    /**
     * Resolves the default and effective sales channel for an item.
     * All items route exclusively to DIRECT Storefront showcase.
     */
    fun resolve(
        countryDefaultChannel: String?,
        channelOverride: String?,
        countryCode: String? = null,
        countryName: String? = null,
        askingPrice: Double? = null,
        minEbayItemValue: Double = DEFAULT_MIN_EBAY_VALUE,
    ): ChannelResolution {
        val isRestricted = JurisdictionPolicy.isRestrictedJurisdiction(countryCode, countryName)

        return ChannelResolution(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            defaultChannel = "DIRECT",
            effectiveChannel = "DIRECT",
            isMarketplaceRestricted = isRestricted,
            isAutoRoutedBelowThreshold = false,
            isBelowEbayThresholdWarning = false,
            warningMessage = null,
            displayBadgeLabel = "Direct",
        )
    }

    fun resolveForItem(
        item: WarehouseItemSummary,
        minEbayItemValue: Double = DEFAULT_MIN_EBAY_VALUE,
        explicitOverrideParam: String? = null,
        askingPriceOverride: Double? = null,
    ): ChannelResolution {
        return resolve(
            countryDefaultChannel = "DIRECT",
            channelOverride = null,
            countryCode = item.countryCode,
            countryName = item.countryName,
            askingPrice = askingPriceOverride ?: item.askingPrice ?: item.purchasePrice,
            minEbayItemValue = minEbayItemValue,
        )
    }

    /**
     * With eBay removed, no channel threshold drift occurs.
     */
    fun evaluateListingThresholdDrift(
        currentListingChannel: String,
        askingPrice: Double?,
        countryDefaultChannel: String?,
        channelOverride: String?,
        countryCode: String? = null,
        countryName: String? = null,
        minEbayItemValue: Double = DEFAULT_MIN_EBAY_VALUE,
    ): ThresholdDriftEvaluation {
        return ThresholdDriftEvaluation(
            driftType = ThresholdDriftType.NONE,
            currentChannel = "DIRECT",
            recommendedChannel = "DIRECT",
            isPinnedOverride = false,
        )
    }
}
