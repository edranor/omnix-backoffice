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
data class BestOfferConfig(
    val enabled: Boolean = false,
    val autoAcceptPrice: Double? = null,
    val minimumOfferPrice: Double? = null,
)

@Serializable
data class ListingPricing(
    val askingPrice: Double?,
    val currency: String = "GBP",
    val listingFormat: ListingFormat = ListingFormat.FIXED_PRICE,
    val bestOffer: BestOfferConfig? = null,
)

@Serializable
data class ListingCertification(
    val service: String,
    val certNumber: String,
    val grade: String? = null,
    val verificationUrl: String? = null,
)

@Serializable
data class StorefrontCatalogRef(
    val publisher: String,
    val code: String,
)

@Serializable
data class DataSourceRef(
    val provider: String,
    val externalId: String,
)

@Serializable
data class ListingImageHash(
    val hash: String,
    val role: String = "ADDITIONAL",
    val caption: String? = null,
)

@Serializable
data class ListingItemDetails(
    val title: String,
    val categoryCode: String? = null,
    val countryCode: String? = null,
    val countryName: String? = null,
    val section: String? = null,
    val set: String? = null,
    val theme: String? = null,
    val issueYear: Long? = null,
    val faceValue: String? = null,
    val faceValueInscription: String? = null,
    val additionalText: String? = null,
    val sku: String? = null,
    val conditionCode: String? = null,
    val conditionName: String? = null,
    val certification: ListingCertification? = null,
    val catalogReferences: List<StorefrontCatalogRef> = emptyList(),
    val dataSource: DataSourceRef? = null,
    val attributes: Map<String, String> = emptyMap(),
    val sellerNotes: String? = null,
    val imageHashes: List<ListingImageHash> = emptyList(),
)

@Serializable
data class ListingPayload(
    val inventoryItemId: String,
    val targetChannel: String = "DIRECT",
    val pricing: ListingPricing,
    val item: ListingItemDetails,
    val sku: String? = null,
    val storefrontListingId: String? = null,
    val status: String? = null,
)

@Serializable
data class ChannelListingResult(
    val channel: String,
    val externalListingId: String? = null,
    val externalUrl: String? = null,
)

@Serializable
data class ListingResponse(
    val storefrontListingId: String,
    val inventoryItemId: String,
    val sku: String? = null,
    val status: String,
    val showcaseUrl: String? = null,
    val channelResult: ChannelListingResult? = null,
)

@Serializable
data class BatchListingRequest(
    val listings: List<ListingPayload>,
)

@Serializable
data class BatchListingResultItem(
    val storefrontListingId: String,
    val inventoryItemId: String,
    val sku: String? = null,
    val slug: String? = null,
    val status: String = "ACTIVE",
    val showcaseUrl: String? = null,
    val channelResult: ChannelListingResult? = null,
)

@Serializable
data class BatchListingErrorItem(
    val inventoryItemId: String? = null,
    val error: String,
)

@Serializable
data class BatchListingResponse(
    val total: Int = 0,
    val successful: Int = 0,
    val failed: Int = 0,
    val results: List<BatchListingResultItem> = emptyList(),
    val errors: List<BatchListingErrorItem> = emptyList(),
)

@Serializable
data class SaleDetails(
    val soldPrice: Double? = null,
    val currency: String = "GBP",
    val buyerHandle: String? = null,
    val externalOrderId: String? = null,
    val notes: String? = null,
)

@Serializable
data class BundleItemSummary(
    val inventoryItemId: String,
    val sku: String? = null,
    val title: String,
    val askingPrice: Double,
)

@Serializable
data class PurgeListingsResponse(
    val clearedCount: Int = 0,
    val clearedOrdersCount: Int = 0,
    val clearedCustomersCount: Int = 0,
    val status: String = "PURGED",
    val timestamp: String? = null,
)

@Serializable
data class InquiryDetails(
    val orderId: String? = null,
    val orderNumber: String? = null,
    val customerId: String? = null,
    val orderStatus: String? = null,
    val paymentReference: String? = null,
    val senderName: String,
    val senderEmail: String? = null,
    val message: String = "",
    val postalAddress: String? = null,
    val paymentMethod: String? = null,
    val inquiryType: String? = null,
    val shippingZone: String? = null,
    val agreedPrice: Double? = null,
    val postageAmount: Double? = null,
    val holdDurationDays: Int? = null,
    val bundleItems: List<BundleItemSummary> = emptyList(),
)

@Serializable
data class StorefrontCustomerAddressDto(
    val id: String,
    val customerId: String,
    val label: String = "Home",
    val recipientName: String,
    val line1: String,
    val line2: String? = null,
    val city: String,
    val county: String? = null,
    val postcode: String,
    val countryCode: String = "GB",
    val countryName: String = "United Kingdom",
    val isDefault: Boolean = false,
)

@Serializable
data class StorefrontCustomerDto(
    val id: String,
    val email: String,
    val name: String = "",
    val phone: String? = null,
    val passwordHash: String? = null,
    val emailVerified: Boolean = false,
    val status: String = "ACTIVE",
    val invoiceRequested: Boolean = false,
    val invoiceRequestedAt: String? = null,
    val invoiceApproved: Boolean = false,
    val invoiceApprovedAt: String? = null,
    val abandonedLockCount: Int = 0,
    val notes: String? = null,
    val orderCount: Int = 0,
    val paidOrderCount: Int = 0,
    val totalSpent: Double = 0.0,
    val addresses: List<StorefrontCustomerAddressDto> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val fullName: String get() = name
    val totalSpentGbp: Double get() = totalSpent
}

@Serializable
data class StorefrontCustomersResponse(
    val customers: List<StorefrontCustomerDto> = emptyList(),
)

@Serializable
data class UpdateStorefrontCustomerRequest(
    val customerId: String,
    val invoiceApproved: Boolean? = null,
    val invoiceRequested: Boolean? = null,
    val status: String? = null,
    val notes: String? = null,
    val newPassword: String? = null,
)

@Serializable
data class StorefrontOrderItemDto(
    val id: String,
    val orderId: String,
    val inventoryItemId: String,
    val listingId: String? = null,
    val sku: String? = null,
    val title: String,
    val price: Double,
    val currency: String = "GBP",
    val primaryImageHash: String? = null,
)

@Serializable
data class StorefrontOrderDto(
    val id: String,
    val orderNumber: String,
    val customerId: String,
    val customerEmail: String,
    val customerName: String,
    val status: String,
    val paymentMethod: String,
    val paymentReference: String? = null,
    val subtotalAmount: Double,
    val shippingOptionId: String,
    val shippingLabel: String,
    val shippingAmount: Double,
    val taxAmount: Double = 0.0,
    val taxLabel: String? = null,
    val totalAmount: Double,
    val currency: String = "GBP",
    val shippingAddressJson: String = "{}",
    val customerNote: String? = null,
    val invoiceSentAt: String? = null,
    val paidAt: String? = null,
    val dispatchedAt: String? = null,
    val trackingNumber: String? = null,
    val expiresAt: String? = null,
    val createdAt: String,
    val updatedAt: String,
    val items: List<StorefrontOrderItemDto> = emptyList(),
)

@Serializable
data class StorefrontOrdersResponse(
    val orders: List<StorefrontOrderDto> = emptyList(),
)

@Serializable
data class UpdateStorefrontOrderRequest(
    val orderId: String? = null,
    val orderNumber: String? = null,
    val status: String? = null,
    val invoiceSent: Boolean? = null,
    val trackingNumber: String? = null,
    val trackingCarrier: String? = null,
    val paymentReference: String? = null,
)

@Serializable
data class SyncEvent(
    val eventId: String,
    val timestamp: String,
    val type: String,
    val inventoryItemId: String? = null,
    val channel: String? = null,
    val externalListingId: String? = null,
    val error: String? = null,
    val saleDetails: SaleDetails? = null,
    val inquiryDetails: InquiryDetails? = null,
)

@Serializable
data class SyncUpdatesResponse(
    val cursor: String? = null,
    val hasMore: Boolean = false,
    val events: List<SyncEvent> = emptyList(),
)

@Serializable
data class SyncAckRequest(
    val cursor: String,
)

@Serializable
data class StorefrontRemoteListing(
    val storefrontListingId: String,
    val inventoryItemId: String? = null,
    val sku: String? = null,
    val status: String = "ACTIVE",
    val targetChannel: String = "direct",
    val showcaseUrl: String? = null,
    val channelResult: ChannelListingResult? = null,
    val pricing: ListingPricing? = null,
    val item: ListingItemDetails? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class StorefrontRemoteListingsResponse(
    val listings: List<StorefrontRemoteListing> = emptyList(),
)

@Serializable
data class ImagesCheckRequest(
    val hashes: List<String>,
)

@Serializable
data class ImagesCheckResponse(
    val missing: List<String> = emptyList(),
)
