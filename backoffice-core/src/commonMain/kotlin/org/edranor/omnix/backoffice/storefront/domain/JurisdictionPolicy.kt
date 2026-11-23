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

@Serializable
data class ChannelEvaluationResult(
    val requestedChannel: String,
    val effectiveChannel: String,
    val isMarketplaceRestricted: Boolean,
    val reason: String? = null,
)

object JurisdictionPolicy {

    // Sanctioned / OFAC-embargoed countries & regions flagged for trade compliance
    private val OFAC_SANCTIONED_COUNTRY_CODES = setOf(
        "CU", // Cuba
        "IR", // Iran
        "KP", // North Korea
        "SY", // Syria
        "RU", // Russia (comprehensive items / import bans)
        "BY", // Belarus
        "SD", // Sudan (historical OFAC restrictions)
        "MM", // Myanmar / Burma (jade/ruby/gems sanctions)
    )

    private val OFAC_SANCTIONED_NAMES = listOf(
        "cuba",
        "iran",
        "north korea",
        "democratic people's republic of korea",
        "syria",
        "crimea",
        "donetsk",
        "luhansk",
        "sevastopol",
        "russia",
        "belarus",
        "sudan",
        "myanmar",
        "burma",
    )

    /**
     * Checks whether an origin country/region is subject to marketplace trade restrictions or sanctions.
     */
    fun isRestrictedJurisdiction(countryCode: String?, countryName: String?): Boolean {
        if (!countryCode.isNullOrBlank()) {
            if (OFAC_SANCTIONED_COUNTRY_CODES.contains(countryCode.trim().uppercase())) {
                return true
            }
        }
        if (!countryName.isNullOrBlank()) {
            val lower = countryName.trim().lowercase()
            if (OFAC_SANCTIONED_NAMES.any { lower.contains(it) }) {
                return true
            }
        }
        return false
    }

    /**
     * Evaluates jurisdiction compliance and normalizes the target channel exclusively to DIRECT.
     */
    fun evaluateChannel(
        requestedChannel: String,
        countryCode: String?,
        countryName: String?,
    ): ChannelEvaluationResult {
        val isRestricted = isRestrictedJurisdiction(countryCode, countryName)
        return ChannelEvaluationResult(
            requestedChannel = requestedChannel,
            effectiveChannel = ChannelPolicy.DIRECT_CHANNEL,
            isMarketplaceRestricted = isRestricted,
            reason = if (isRestricted) {
                "Items from ${countryName ?: countryCode ?: "restricted jurisdiction"} are subject to export/sanctions restrictions."
            } else {
                null
            },
        )
    }
}
