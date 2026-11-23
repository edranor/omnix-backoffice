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

import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.util.BackofficeJson

fun Storefront_listing.toDerivedDescription(json: Json = BackofficeJson.Default): String? =
    toDomain().toDerivedDescription(json)

fun OrderReferenceLookup.resolveForListing(listing: Storefront_listing): String? =
    byItemId[listing.inventory_item_id] ?: bySku[listing.sku.uppercase()]
