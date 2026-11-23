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

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class OcfItemInventory(
    val sku: String? = null,
    val status: String? = null,
    val condition_grade: String? = null,
    val sell_price: Double? = null,
    val asking_price: Double? = null,
    val sold_price: Double? = null,
    val sold_date: String? = null,
    val sold_to: String? = null,
    val currency: String? = null,
    val quantity: Int? = null,
    val order_id: JsonPrimitive? = null,
    val custom_attributes: Map<String, JsonElement> = emptyMap(),
)

@Serializable
data class OcfItem(
    val id: String? = null,
    val inventoryItemId: String? = null,
    val referenceItemId: String? = null,
    @SerialName("drupal_nid")
    val drupalNid: JsonPrimitive? = null,
    val sku: String? = null,
    val title: String = "",
    val category: String? = null,
    val subcategory: String? = null,
    val country: String? = null,
    val denomination: String? = null,
    val face_value: String? = null,
    val year: JsonPrimitive? = null,
    val condition: String? = null,
    val condition_grade: String? = null,
    val description: String? = null,
    val description_clean: String? = null,
    val status: String = "FOR_SALE",
    val price: Double? = null,
    val sell_price: Double? = null,
    val soldPrice: Double? = null,
    val sold_price: Double? = null,
    val soldDate: String? = null,
    val sold_date: String? = null,
    val soldTo: String? = null,
    val sold_to: String? = null,
    val order_id: JsonPrimitive? = null,
    val buyer_name: String? = null,
    val buyer_email: String? = null,
    val currency: String = "GBP",
    val quantity: Int = 1,
    val images: List<String> = emptyList(),
    val primary_image_hash: String? = null,
    val primaryImageHash: String? = null,
    val image_hashes: List<String> = emptyList(),
    val attributes: Map<String, String> = emptyMap(),
    val custom_attributes: Map<String, JsonElement> = emptyMap(),
    val inventory: OcfItemInventory? = null,
)

@Serializable
data class OcfCustomerAddress(
    val id: String? = null,
    val label: String? = "Home",
    val recipientName: String = "",
    val recipient_name: String? = null,
    val line1: String = "",
    val line2: String? = null,
    val city: String = "",
    val countyOrState: String? = null,
    val county: String? = null,
    val postalCode: String = "",
    val postcode: String? = null,
    val countryCode: String = "GB",
    val country_code: String? = null,
    val countryName: String? = null,
    val country_name: String? = null,
    val phone: String? = null,
    val isDefault: Boolean = false,
    val is_default: Boolean? = null,
) {
    fun resolvedRecipientName(fallback: String): String =
        recipientName.ifBlank { recipient_name?.takeIf { it.isNotBlank() } ?: fallback }

    fun resolvedPostcode(): String =
        postalCode.ifBlank { postcode.orEmpty() }

    fun resolvedCountryCode(): String =
        countryCode.ifBlank { country_code?.takeIf { it.isNotBlank() } ?: "GB" }
}

@Serializable
data class OcfCustomer(
    val id: String? = null,
    val customerId: String? = null,
    val email: String = "",
    val name: String = "",
    val fullName: String = "",
    val phone: String? = null,
    val status: String = "LEGACY_UNCLAIMED",
    val emailVerified: Boolean = false,
    val invoiceRequested: Boolean = false,
    val invoiceApproved: Boolean = true,
    val notes: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val orderCount: Int? = null,
    val totalSpend: Double? = null,
    val totalSpent: Double? = null,
    val addresses: List<OcfCustomerAddress> = emptyList(),
    // Flat address fallback fields used by legacy exporters
    val addressLine1: String? = null,
    val city: String? = null,
    val postalCode: String? = null,
    val countryCode: String? = null,
) {
    fun resolvedName(): String =
        name.ifBlank { fullName }.ifBlank { email.substringBefore('@') }
}

@Serializable
data class OcfOrderItem(
    val id: String? = null,
    val inventoryItemId: String? = null,
    val referenceItemId: String? = null,
    val listingId: String? = null,
    val drupalNid: JsonPrimitive? = null,
    val sku: String? = null,
    val title: String = "",
    val quantity: Int = 1,
    val unitPrice: Double? = null,
    val price: Double? = null,
    val soldPrice: Double? = null,
    val currency: String = "GBP",
    val primaryImageHash: String? = null,
    val primary_image_hash: String? = null,
) {
    fun resolvedPrice(): Double = price ?: soldPrice ?: unitPrice ?: 0.0
}

@Serializable
data class OcfOrder(
    val id: String? = null,
    val orderId: JsonPrimitive? = null,
    val orderNumber: String? = null,
    val orderReference: String? = null,
    val customerId: String? = null,
    val customerEmail: String = "",
    val customerName: String = "",
    val status: String = "DISPATCHED",
    val paymentMethod: String = "ARCHIVE",
    val paymentReference: String? = null,
    val subtotalAmount: Double? = null,
    val shippingOptionId: String? = null,
    val shippingLabel: String? = null,
    val shippingAmount: Double = 0.0,
    val shippingAddress: JsonElement? = null,
    val shippingAddressJson: String? = null,
    val taxAmount: Double = 0.0,
    val taxLabel: String? = null,
    val totalAmount: Double = 0.0,
    val currency: String = "GBP",
    val trackingNumber: String? = null,
    val notes: String? = null,
    val customerNote: String? = null,
    val orderDate: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val paidAt: String? = null,
    val dispatchedAt: String? = null,
    val items: List<OcfOrderItem> = emptyList(),
)

@Serializable
data class OcfAboutPage(
    val headline: String? = null,
    val bodyMarkdown: String? = null,
    val markdown: String? = null,
)

@Serializable
data class OcfContactPage(
    val headline: String? = null,
    val bodyMarkdown: String? = null,
    val markdown: String? = null,
    val publicEmail: String? = null,
    val locationSummary: String? = null,
)

@Serializable
data class OcfTermsPage(
    val headline: String? = null,
    val termsMarkdown: String? = null,
    val markdown: String? = null,
    val shippingAndReturnsMarkdown: String? = null,
)

@Serializable
data class OcfPages(
    val about: OcfAboutPage? = null,
    val contact: OcfContactPage? = null,
    val terms: OcfTermsPage? = null,
    val aboutMarkdown: String? = null,
    val termsMarkdown: String? = null,
    val privacyMarkdown: String? = null,
    val shippingReturnsMarkdown: String? = null,
    val faqMarkdown: String? = null,
    val customPages: Map<String, String> = emptyMap(),
)

@Serializable
data class OcfDocument(
    val format: String? = "omnix_common_v1",
    val version: String? = "1.0",
    val source: String? = null,
    val exportedAt: String? = null,
    val metadata: Map<String, JsonElement> = emptyMap(),
    val items: List<OcfItem> = emptyList(),
    val customers: List<OcfCustomer> = emptyList(),
    val orders: List<OcfOrder> = emptyList(),
    val pages: OcfPages? = null,
)

@Serializable
data class OcfMigrationResponse(
    val status: String = "IMPORTED",
    val format: String? = "omnix_common_v1",
    val importedCustomers: Int = 0,
    val importedOrders: Int = 0,
    val importedItems: Int = 0,
    val updatedPages: Boolean = false,
)

@Serializable
data class ParsedOcfCommerceData(
    val document: OcfDocument,
    val customers: List<StorefrontCustomerDto>,
    val orders: List<StorefrontOrderDto>,
    val pages: OcfPages?,
    val synthesizedFromSoldItems: Boolean = false,
)

@Serializable
data class LocalMirrorImportSummary(
    val parsed: ParsedOcfCommerceData,
    val updatedLocalPages: Boolean,
)
