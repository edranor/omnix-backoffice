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
import org.edranor.omnix.backoffice.platform.PlatformFiles

fun expandUserHomePath(raw: String): String {
    val trimmed = raw.trim()
    val userHome = PlatformFiles.userHomePath()
    return when {
        trimmed == "~" -> userHome
        trimmed.startsWith("~/") || trimmed.startsWith("~\\") -> userHome + trimmed.substring(1)
        else -> trimmed
    }
}

@Serializable
data class OrderReferenceLookup(
    val byItemId: Map<String, String>,
    val bySku: Map<String, String>,
) {
    fun resolveForListing(listing: BackofficeListing): String? =
        byItemId[listing.inventoryItemId] ?: bySku[listing.sku.uppercase()]
}

@Serializable
data class SyncProgressState(
    val isSyncing: Boolean = false,
    val phase: String = "",
    val detail: String = "",
    val currentItem: Int = 0,
    val totalItems: Int = 0,
    val lastSyncedAt: String? = null,
    val lastSummary: String? = null,
    val isError: Boolean = false,
) {
    val fraction: Float?
        get() = if (totalItems > 0) (currentItem.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f) else null
}

@Serializable
data class OpenInOmnixResult(
    val success: Boolean,
    val inventoryItemId: String? = null,
    val referenceItemId: String? = null,
    val title: String? = null,
    val message: String? = null,
    val error: String? = null,
)
