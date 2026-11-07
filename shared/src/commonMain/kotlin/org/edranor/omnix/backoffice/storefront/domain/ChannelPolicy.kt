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

    const val DEFAULT_MIN_EBAY_VALUE = 2.50

    fun normalizeChannel(raw: String?): String? {
        val upper = raw?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: return null
        return when (upper) {
            "SHOWCASE" -> "DIRECT"
            "DEFAULT", "COUNTRY_DEFAULT" -> null
            else -> upper
        }
    }

    /**
     * Resolves the default and effective sales channel for an item based on:
     * 1. OFAC / Jurisdiction restrictions (always forces DIRECT).
     * 2. Country default channel:
     *    - If country default is DIRECT -> default is DIRECT regardless of price.
     *    - If country default is EBAY -> default is EBAY unless 0 < askingPrice < minEbayItemValue,
     *      in which case default is DIRECT.
     * 3. Explicit per-item override (EBAY or DIRECT):
     *    - Overrides the default (except OFAC restrictions).
     *    - If overridden to EBAY while 0 < askingPrice < minEbayItemValue, produces a non-blocking warning.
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
        val normCountryDefault = if (isRestricted) {
            "DIRECT"
        } else {
            normalizeChannel(countryDefaultChannel) ?: "EBAY"
        }

        val price = askingPrice ?: 0.0
        val isPositiveBelowThreshold = minEbayItemValue > 0.0 &&
            price > 0.0 &&
            (price + 0.0001 < minEbayItemValue)

        val defaultChannel = when {
            isRestricted -> "DIRECT"
            normCountryDefault == "DIRECT" -> "DIRECT"
            normCountryDefault == "EBAY" && isPositiveBelowThreshold -> "DIRECT"
            else -> normCountryDefault
        }

        val normOverride = normalizeChannel(channelOverride)
        val effectiveChannel = when {
            isRestricted && (normOverride == "EBAY" || defaultChannel == "EBAY") -> "DIRECT"
            normOverride != null -> normOverride
            else -> defaultChannel
        }

        val isAutoRoutedBelowThreshold = normOverride == null &&
            !isRestricted &&
            normCountryDefault == "EBAY" &&
            isPositiveBelowThreshold

        val isBelowEbayThresholdWarning = normOverride == "EBAY" &&
            !isRestricted &&
            isPositiveBelowThreshold

        val warningMessage = if (isBelowEbayThresholdWarning) {
            "Price £%.2f is below £%.2f eBay threshold".format(price, minEbayItemValue)
        } else {
            null
        }

        val displayBadgeLabel = when (effectiveChannel) {
            "EBAY" -> {
                if (isBelowEbayThresholdWarning) {
                    "eBay (⚠ < £%.2f)".format(minEbayItemValue)
                } else {
                    "eBay"
                }
            }
            "DIRECT" -> "Direct"
            "COLNECT" -> "Colnect"
            else -> effectiveChannel
        }

        return ChannelResolution(
            countryDefaultChannel = normCountryDefault,
            channelOverride = normOverride,
            defaultChannel = defaultChannel,
            effectiveChannel = effectiveChannel,
            isMarketplaceRestricted = isRestricted,
            isAutoRoutedBelowThreshold = isAutoRoutedBelowThreshold,
            isBelowEbayThresholdWarning = isBelowEbayThresholdWarning,
            warningMessage = warningMessage,
            displayBadgeLabel = displayBadgeLabel,
        )
    }

    fun resolveForItem(
        item: WarehouseItemSummary,
        minEbayItemValue: Double = DEFAULT_MIN_EBAY_VALUE,
        explicitOverrideParam: String? = null,
        askingPriceOverride: Double? = null,
    ): ChannelResolution {
        val baseCountry = item.countryDefaultChannel ?: item.targetChannel ?: "EBAY"
        val effectiveOverride = normalizeChannel(explicitOverrideParam) ?: item.channelOverride
        val effectivePrice = askingPriceOverride ?: item.askingPrice ?: item.purchasePrice
        return resolve(
            countryDefaultChannel = baseCountry,
            channelOverride = effectiveOverride,
            countryCode = item.countryCode,
            countryName = item.countryName,
            askingPrice = effectivePrice,
            minEbayItemValue = minEbayItemValue,
        )
    }

    /**
     * Evaluates whether an already-published active listing has drifted from the current
     * eBay price threshold rule (when the listing does not have an explicit user override).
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
        val normCurrent = normalizeChannel(currentListingChannel) ?: "DIRECT"
        val normOverride = normalizeChannel(channelOverride)
        if (normOverride != null) {
            return ThresholdDriftEvaluation(
                driftType = ThresholdDriftType.NONE,
                currentChannel = normCurrent,
                recommendedChannel = normCurrent,
                isPinnedOverride = true,
            )
        }

        val price = askingPrice ?: 0.0
        if (price <= 0.0 || minEbayItemValue <= 0.0) {
            return ThresholdDriftEvaluation(
                driftType = ThresholdDriftType.NONE,
                currentChannel = normCurrent,
                recommendedChannel = normCurrent,
                isPinnedOverride = false,
            )
        }

        val defaultRes = resolve(
            countryDefaultChannel = countryDefaultChannel,
            channelOverride = null,
            countryCode = countryCode,
            countryName = countryName,
            askingPrice = price,
            minEbayItemValue = minEbayItemValue,
        )

        return when {
            normCurrent == "EBAY" &&
                defaultRes.defaultChannel == "DIRECT" &&
                defaultRes.countryDefaultChannel == "EBAY" &&
                !defaultRes.isMarketplaceRestricted -> {
                ThresholdDriftEvaluation(
                    driftType = ThresholdDriftType.EBAY_BELOW_THRESHOLD,
                    currentChannel = "EBAY",
                    recommendedChannel = "DIRECT",
                    isPinnedOverride = false,
                    badgeLabel = "⚠ < £%.2f".format(minEbayItemValue),
                    description = "Listed on eBay at £%.2f, which is below the £%.2f eBay threshold.".format(price, minEbayItemValue),
                )
            }
            normCurrent == "DIRECT" &&
                defaultRes.defaultChannel == "EBAY" &&
                defaultRes.countryDefaultChannel == "EBAY" &&
                !defaultRes.isMarketplaceRestricted -> {
                ThresholdDriftEvaluation(
                    driftType = ThresholdDriftType.DIRECT_ELIGIBLE_FOR_EBAY,
                    currentChannel = "DIRECT",
                    recommendedChannel = "EBAY",
                    isPinnedOverride = false,
                    badgeLabel = "⬆ ≥ £%.2f".format(minEbayItemValue),
                    description = "Listed on Direct at £%.2f, which now meets the £%.2f eBay threshold.".format(price, minEbayItemValue),
                )
            }
            else -> {
                ThresholdDriftEvaluation(
                    driftType = ThresholdDriftType.NONE,
                    currentChannel = normCurrent,
                    recommendedChannel = normCurrent,
                    isPinnedOverride = false,
                )
            }
        }
    }
}
