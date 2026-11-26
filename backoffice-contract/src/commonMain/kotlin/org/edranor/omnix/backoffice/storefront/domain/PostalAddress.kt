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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Canonical postal address representation shared across Storefront orders, customer records,
 * OCF archives, packing slips, and shipping labels.
 *
 * External/legacy address shapes (Storefront JSON, OCF/Drupal archives, raw multiline text)
 * should be normalized into [PostalAddress] at import/sync boundaries.
 */
@Serializable
data class PostalAddress(
    val line1: String = "",
    val line2: String? = null,
    val city: String = "",
    val county: String? = null,
    val postcode: String = "",
    val countryCode: String? = null,
    val countryName: String? = null,
    val raw: String? = null,
) {
    val isEmpty: Boolean
        get() = line1.isBlank() &&
            line2.isNullOrBlank() &&
            city.isBlank() &&
            county.isNullOrBlank() &&
            postcode.isBlank() &&
            countryName.isNullOrBlank() &&
            countryCode.isNullOrBlank() &&
            raw.isNullOrBlank()

    fun toMultilineString(): String? {
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val lines = listOfNotNull(
            line1.trim().takeIf { it.isNotEmpty() },
            line2?.trim()?.takeIf { it.isNotEmpty() },
            city.trim().takeIf { it.isNotEmpty() },
            county?.trim()?.takeIf { it.isNotEmpty() },
            postcode.trim().takeIf { it.isNotEmpty() },
            (countryName?.trim()?.takeIf { it.isNotEmpty() } ?: countryCode?.trim()?.takeIf { it.isNotEmpty() }),
        )
        return if (lines.isEmpty()) null else lines.joinToString("\n")
    }

    fun toCanonicalJson(json: Json = BackofficeJson.Default): String =
        if (isEmpty) "{}" else json.encodeToString(serializer(), this)

    companion object {
        fun fromRawText(text: String?): PostalAddress? {
            val clean = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return PostalAddress(raw = clean)
        }

        fun fromCustomer(customer: StorefrontCustomerDto?): PostalAddress? {
            val addr = customer?.addresses?.firstOrNull { it.isDefault }
                ?: customer?.addresses?.firstOrNull()
                ?: return null
            return PostalAddress(
                line1 = addr.line1.trim(),
                line2 = addr.line2?.trim()?.takeIf { it.isNotEmpty() },
                city = addr.city.trim(),
                county = addr.county?.trim()?.takeIf { it.isNotEmpty() },
                postcode = addr.postcode.trim(),
                countryCode = addr.countryCode.trim().takeIf { it.isNotEmpty() },
                countryName = addr.countryName.trim().takeIf { it.isNotEmpty() },
            ).takeUnless { it.isEmpty }
        }

        fun fromOcfCustomer(customer: OcfCustomer?): PostalAddress? {
            if (customer == null) return null
            val structured = customer.addresses.firstOrNull { it.isDefault || it.is_default == true }
                ?: customer.addresses.firstOrNull()
            if (structured != null) {
                val candidate = PostalAddress(
                    line1 = structured.line1.trim(),
                    line2 = structured.line2?.trim()?.takeIf { it.isNotEmpty() },
                    city = structured.city.trim(),
                    county = (structured.countyOrState ?: structured.county)?.trim()?.takeIf { it.isNotEmpty() },
                    postcode = structured.resolvedPostcode().trim(),
                    countryCode = (structured.country_code ?: structured.countryCode).trim().takeIf { it.isNotEmpty() },
                    countryName = (structured.countryName ?: structured.country_name)?.trim()?.takeIf { it.isNotEmpty() },
                )
                if (!candidate.isEmpty) return candidate
            }
            return PostalAddress(
                line1 = customer.addressLine1?.trim().orEmpty(),
                city = customer.city?.trim().orEmpty(),
                postcode = customer.postalCode?.trim().orEmpty(),
                countryCode = customer.countryCode?.trim()?.takeIf { it.isNotEmpty() },
            ).takeUnless { it.isEmpty }
        }

        fun fromJson(
            element: JsonElement? = null,
            rawJson: String? = null,
            json: Json = BackofficeJson.Default,
        ): PostalAddress? {
            parseElement(element)?.let { return it }
            val trimmed = rawJson?.trim()?.takeIf { it.isNotEmpty() && it != "{}" && it != "null" } ?: return null
            val parsed = runCatchingNonFatal("PostalAddress", "Parse shipping address JSON", null) {
                json.parseToJsonElement(trimmed)
            }
            return if (parsed != null) parseElement(parsed) else fromRawText(trimmed)
        }

        private fun parseElement(el: JsonElement?): PostalAddress? = when (el) {
            null -> null
            is JsonPrimitive -> fromRawText(el.contentOrNull?.takeUnless { it.trim() == "{}" })
            is JsonObject -> {
                val rawField = el.firstString("raw", "formatted", "address", "fullAddress", "full_address")
                val candidate = PostalAddress(
                    line1 = el.firstString("line1", "address1", "address_line_1", "addressLine1", "street", "thoroughfare").orEmpty(),
                    line2 = el.firstString("line2", "address2", "address_line_2", "addressLine2", "premise"),
                    city = el.firstString("city", "town", "locality").orEmpty(),
                    county = el.firstString("county", "countyOrState", "county_or_state", "state", "region", "administrative_area"),
                    postcode = el.firstString("postcode", "postalCode", "postal_code", "zip").orEmpty(),
                    countryCode = el.firstString("countryCode", "country_code"),
                    countryName = el.firstString("countryName", "country_name", "country"),
                    raw = rawField,
                )
                candidate.takeUnless { it.isEmpty }
            }
            else -> null
        }

        private fun JsonObject.firstString(vararg keys: String): String? {
            for (k in keys) {
                val v = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()
                if (!v.isNullOrEmpty()) return v
            }
            return null
        }
    }
}
