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
    val effectiveChannel: String = ChannelPolicy.DIRECT_CHANNEL,
    val isRestrictedJurisdiction: Boolean = false,
    val displayBadgeLabel: String = "Direct",
)

object ChannelPolicy {

    const val DIRECT_CHANNEL = "DIRECT"

    fun normalizeChannel(raw: String?): String = DIRECT_CHANNEL

    /**
     * Resolves the sales channel for an item.
     * Omnix operates exclusively on the Direct Storefront channel.
     */
    fun resolve(
        countryCode: String? = null,
        countryName: String? = null,
    ): ChannelResolution {
        val isRestricted = JurisdictionPolicy.isRestrictedJurisdiction(countryCode, countryName)
        return ChannelResolution(
            effectiveChannel = DIRECT_CHANNEL,
            isRestrictedJurisdiction = isRestricted,
            displayBadgeLabel = "Direct",
        )
    }

    fun resolveForItem(
        item: WarehouseItemSummary,
    ): ChannelResolution = resolve(
        countryCode = item.countryCode,
        countryName = item.countryName,
    )
}
