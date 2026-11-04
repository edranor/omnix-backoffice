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
enum class ListingFormat { FIXED_PRICE, BEST_OFFER, AUCTION }

@Serializable
enum class StoreFeature {
    AUTO_DELIST_ON_SOLD,
    OFFERS_ENABLED,
    BUYER_INQUIRY,
    CATALOG_TIED_LISTING,
    SWAP_ENABLED,
}

@Serializable
data class ImagePolicy(
    val maxPhotos: Int = 24,
    val maxFileSizeBytes: Long = 10 * 1024 * 1024L,
    val allowedMimeTypes: List<String> = listOf("image/jpeg", "image/png", "image/webp"),
)

@Serializable
data class AttributeRequirement(
    val key: String,
    val label: String,
    val categoryCodes: List<String> = emptyList(),
    val required: Boolean = false,
)

@Serializable
data class StoreCapabilities(
    val adapterId: String,
    val displayName: String,
    val isConfigured: Boolean,
    val listingFormats: Set<ListingFormat> = setOf(ListingFormat.FIXED_PRICE),
    val imagePolicy: ImagePolicy = ImagePolicy(),
    val descriptionFormat: String = "MARKDOWN",
    val supportedCurrencies: Set<String> = setOf("GBP", "USD", "EUR"),
    val features: Set<StoreFeature> = emptySet(),
    val requiredDataSource: String? = null,
    val requiredItemSpecifics: List<AttributeRequirement> = emptyList(),
)

@Serializable
data class PriceBandConfig(
    val label: String,
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
data class StorefrontBranding(
    val storeName: String,
    val tagline: String = "",
    val logoImageHash: String? = null,
    val heroBannerImageHash: String? = null,
    val themePreset: String = "OMNIX_CLASSIC",
    val accentColorHex: String = "#041E49",
)

@Serializable
data class StorefrontAboutPage(
    val headline: String = "About Our Collection",
    val bodyMarkdown: String = "",
)

@Serializable
data class StorefrontContactPage(
    val headline: String = "Contact the Seller",
    val bodyMarkdown: String = "",
    val publicEmail: String? = null,
    val locationSummary: String? = null,
    val enableGeneralInquiryForm: Boolean = true,
)

@Serializable
data class StorefrontTermsPage(
    val headline: String = "Terms & Conditions of Sale",
    val termsMarkdown: String = "",
    val shippingAndReturnsMarkdown: String = "",
    val requireTermsAcknowledgementOnInquiry: Boolean = true,
)

@Serializable
data class StorefrontConfigPayload(
    val branding: StorefrontBranding,
    val aboutPage: StorefrontAboutPage = StorefrontAboutPage(),
    val contactPage: StorefrontContactPage,
    val termsPage: StorefrontTermsPage,
    val priceBands: List<PriceBandConfig>? = null,
)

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
data class InquiryDetails(
    val senderName: String,
    val senderEmail: String? = null,
    val message: String = "",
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

@Serializable
data class HealthResponse(
    val status: String = "ok",
    val version: String? = "1.0.0",
    val role: String? = null,
)

enum class BackofficeListingStatus {
    DRAFT, QUEUED, ACTIVE, RESERVED, SOLD, ENDED, ERROR
}

enum class InquiryStatus {
    UNREAD, READ, REPLIED, CONVERTED_TO_HOLD, ARCHIVED
}

enum class ReservationStatus {
    PENDING_PAYMENT, PAID_SOLD, EXPIRED_RELEASED, CANCELLED
}

enum class PaymentMethod {
    CHEQUE, POSTAL_ORDER, PAYPAL_INVOICE, BACS, OTHER
}

data class SyncCycleResult(
    val drainedCount: Int,
    val polledCount: Int,
    val reconciledCount: Int = 0,
    val revisionsCount: Int = 0,
)
