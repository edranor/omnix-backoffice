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
data class PriceBandConfig(
    val label: String,
    val min: Double? = null,
    val max: Double? = null,
)

@Serializable
data class PluginConfigFieldSchema(
    val key: String,
    val label: String,
    val type: String, // 'string', 'number', 'boolean', 'string_array'
    val description: String? = null,
    val required: Boolean = false,
    val defaultValue: kotlinx.serialization.json.JsonElement? = null,
)

@Serializable
data class PluginStateDto(
    val pluginId: String,
    val pluginType: String, // 'SHIPPING' or 'TAX'
    val name: String,
    val description: String = "",
    val isEnabled: Boolean = false,
    val isDefault: Boolean = false,
    val config: kotlinx.serialization.json.JsonObject? = null,
    val configSchema: List<PluginConfigFieldSchema> = emptyList(),
    val updatedAt: String? = null,
)

@Serializable
data class PluginsListResponse(
    val plugins: List<PluginStateDto> = emptyList(),
)

@Serializable
data class UpdatePluginRequest(
    val pluginId: String,
    val isEnabled: Boolean? = null,
    val isDefault: Boolean? = null,
    val config: kotlinx.serialization.json.JsonObject? = null,
)

@Serializable
data class UpdatePluginResponse(
    val success: Boolean = false,
    val plugin: PluginStateDto? = null,
    val error: String? = null,
    val message: String? = null,
)

@Serializable
data class ShippingRateOption(
    val id: String,
    val label: String,
    val amount: Double,
)

@Serializable
data class ShippingRateConfig(
    val options: List<ShippingRateOption> = defaultShippingRateOptions(),
    val ukRate: Double = 1.25,
    val europeRate: Double = 4.00,
    val restOfWorldRate: Double = 6.00,
    val currency: String = "GBP",
    val restrictedDestinationNotice: String = "Unfortunately I can no longer because of losses in the post send items to Russia unless it is clearly understood that the buyer stands all losses.",
    val minimumBundleValue: Double = 5.00,
) {
    companion object {
        fun defaultShippingRateOptions(): List<ShippingRateOption> = listOf(
            ShippingRateOption(id = "uk_1st", label = "Royal Mail 1st Class (UK only)", amount = 1.25),
            ShippingRateOption(id = "uk_signed", label = "Royal Mail Signed For (UK only)", amount = 2.95),
            ShippingRateOption(id = "europe", label = "Royal Mail (Europe)", amount = 4.00),
            ShippingRateOption(id = "row", label = "Royal Mail (Rest of the World)", amount = 6.00),
        )
    }
}

@Serializable
data class StorefrontBranding(
    val storeName: String,
    val tagline: String = "",
    val publicUrl: String? = null,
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
data class PaymentMethodConfig(
    val enableStripe: Boolean = true,
    val enablePaypal: Boolean = true,
    val enableInvoice: Boolean = true,
    // Gateway credentials (optional UI-managed)
    val paypalEnvironment: String? = null, // "sandbox" or "production"
    val paypalClientId: String? = null,
    val paypalClientSecret: String? = null,
    val stripePublishableKey: String? = null,
    val stripeSecretKey: String? = null,
)

@Serializable
data class SmtpServerConfig(
    val host: String? = null,
    val port: Int? = null,
    val secure: Boolean? = null,
    val user: String? = null,
    val pass: String? = null,
    val from: String? = null,
)

@Serializable
data class EmailTemplatesConfig(
    val dispatchedSubject: String = "{storeName} — Order {orderNumber} Dispatched",
    val dispatchedBody: String = "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!",
    val invoiceSubject: String = "{storeName} — Invoice Order Received ({orderNumber})",
    val invoiceBody: String = "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}",
    val paymentSubject: String = "{storeName} — Payment Confirmed for Order {orderNumber}",
    val paymentBody: String = "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}",
    val enquiryReplySubject: String = "Re: [{sku}] {itemTitle}",
    val enquiryReplyBody: String = "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}",
)

@Serializable
data class StorefrontConfigPayload(
    val branding: StorefrontBranding,
    val aboutPage: StorefrontAboutPage = StorefrontAboutPage(),
    val contactPage: StorefrontContactPage,
    val termsPage: StorefrontTermsPage,
    val priceBands: List<PriceBandConfig>? = null,
    val shippingRates: ShippingRateConfig? = null,
    val paymentMethods: PaymentMethodConfig? = PaymentMethodConfig(),
    val smtpConfig: SmtpServerConfig? = null,
    val emailTemplates: EmailTemplatesConfig? = null,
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

@Serializable
data class ActionQueueMetricsDto(
    val ordersReadyToDispatch: Int = 0,
    val ordersAwaitingPayment: Int = 0,
    val unreadInquiries: Int = 0,
    val unacknowledgedEvents: Int = 0,
    val pendingInvoiceRequests: Int = 0,
    val totalActionRequired: Int = 0,
)

@Serializable
data class ShopFloorMetricsDto(
    val activeCheckoutLocks: Int = 0,
    val activeCollectorSessions: Int = 0,
    val verifiedCollectors: Int = 0,
    val soldLast30Days: Int = 0,
    val soldOrdersLast30Days: Int = 0,
    val soldItemsLast30Days: Int = 0,
    val soldRevenueLast30Days: Double = 0.0,
    val abandonedCheckoutLocks: Int = 0,
)

@Serializable
data class CatalogPulseMetricsDto(
    val activeCount: Int = 0,
    val reservedCount: Int = 0,
    val soldCount: Int = 0,
    val endedCount: Int = 0,
    val totalListedCount: Int = 0,
    val activeCatalogValue: Double = 0.0,
    val currency: String = "GBP",
    val listingsMissingImages: Int = 0,
)

@Serializable
data class EmailErrorDto(
    val message: String = "",
    val timestamp: String = "",
)

@Serializable
data class EmailHealthDto(
    val status: String = "ok",
    val smtpConfigured: Boolean = false,
    val webhookConfigured: Boolean = false,
    val devPreviewEnabled: Boolean = false,
    val lastSentAt: String? = null,
    val lastError: EmailErrorDto? = null,
    val failedCount: Int = 0,
)

@Serializable
data class PaymentMethodsHealthDto(
    val stripeEnabled: Boolean = true,
    val paypalEnabled: Boolean = true,
    val invoiceEnabled: Boolean = true,
    val anyMethodEnabled: Boolean = true,
)

@Serializable
data class StorageMetricsDto(
    val imageCount: Int = 0,
    val imageBytes: Long = 0L,
    val databaseBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val totalStorageMb: Double = 0.0,
)

@Serializable
data class SystemIntegrityMetricsDto(
    val overallStatus: String = "ok",
    val email: EmailHealthDto = EmailHealthDto(),
    val payments: PaymentMethodsHealthDto = PaymentMethodsHealthDto(),
    val listingsMissingImages: Int = 0,
    val storage: StorageMetricsDto = StorageMetricsDto(),
)

@Serializable
data class ZeroResultSearchDto(
    val query: String,
    val count: Int = 1,
    val lastSearchedAt: String = "",
)

@Serializable
data class SyncEntityCountsDto(
    val activeListings: Int = 0,
    val reservedListings: Int = 0,
    val soldListings: Int = 0,
    val customersCount: Int = 0,
    val ordersCount: Int = 0,
)

@Serializable
data class BackofficeSyncMetricsDto(
    val status: String = "never_synced",
    val daemonOnline: Boolean = false,
    val daemonEnabled: Boolean = false,
    val lastSyncedAt: String? = null,
    val ageSeconds: Long? = null,
    val pollIntervalSeconds: Int = 15,
    val lastSummary: String? = null,
    val lastError: String? = null,
    val unacknowledgedEvents: Int = 0,
    val unpulledOrdersCount: Int = 0,
    val unpulledCustomersCount: Int = 0,
    val queuedListingsCount: Int = 0,
    val cmsDirty: Boolean = false,
    val parityOk: Boolean = true,
    val driftSummary: String? = null,
    val storefrontCounts: SyncEntityCountsDto = SyncEntityCountsDto(),
    val backofficeCounts: SyncEntityCountsDto? = null,
    val lastBackupAt: String? = null,
    val lastBackupAgeSeconds: Long? = null,
    val localBackupStatus: String? = null,
    val offPcBackupStatus: String? = null,
    val lastOffPcBackupAt: String? = null,
    val backupEncrypted: Boolean? = null,
)

@Serializable
data class StorefrontHealthMetricsDto(
    val actionQueue: ActionQueueMetricsDto = ActionQueueMetricsDto(),
    val shopFloor: ShopFloorMetricsDto = ShopFloorMetricsDto(),
    val catalog: CatalogPulseMetricsDto = CatalogPulseMetricsDto(),
    val integrity: SystemIntegrityMetricsDto = SystemIntegrityMetricsDto(),
    val backofficeSync: BackofficeSyncMetricsDto? = null,
    val topZeroSearches: List<ZeroResultSearchDto> = emptyList(),
    val cachedAt: String? = null,
)

@Serializable
data class HealthResponse(
    val status: String = "ok",
    val healthStatus: String = "ok",
    val version: String? = "1.0.0",
    val role: String? = null,
    val listingCount: Int = 0,
    val metrics: StorefrontHealthMetricsDto? = null,
)

@Serializable
data class ApiKeysStatusResponse(
    val pulseApiKey: String? = null,
    val pulseKeySource: String = "none",
    val storefrontKeySource: String = "env",
)

@Serializable
data class RotateApiKeyRequest(
    val target: String,
    val newKey: String? = null,
)

@Serializable
data class RotateApiKeyResponse(
    val rotated: String,
    val storefrontApiKey: String? = null,
    val pulseApiKey: String? = null,
    val storefrontKeySource: String? = null,
    val pulseKeySource: String? = null,
    val timestamp: String? = null,
)

@Serializable
data class PulseQrPairingPayload(
    val v: Int = 1,
    val name: String = "Omnix Storefront",
    val url: String,
    val token: String,
)

enum class BackofficeListingStatus {
    DRAFT, QUEUED, ACTIVE, RESERVED, SOLD, ENDED, ERROR;

    val isLiveOnStorefront: Boolean
        get() = this == ACTIVE || this == RESERVED

    companion object {
        fun fromRaw(raw: String?): BackofficeListingStatus? =
            raw?.trim()?.uppercase()?.let { norm -> entries.firstOrNull { it.name == norm } }

        fun normalizeRemote(raw: String?, hasNoImages: Boolean): BackofficeListingStatus {
            val parsed = fromRaw(raw)
            if (hasNoImages && (parsed == ACTIVE || parsed == QUEUED || raw?.trim()?.equals("FOR_SALE", ignoreCase = true) == true)) {
                return ERROR
            }
            return when (parsed) {
                ACTIVE, RESERVED, SOLD, ENDED, QUEUED, ERROR -> parsed
                else -> ACTIVE
            }
        }
    }
}

enum class WarehouseItemStatus {
    FOR_SALE, FOR_SALE_INVALID, FOR_SALE_VALIDATION, RESERVED, SOLD, OWNED;

    val isForSaleLike: Boolean
        get() = this == FOR_SALE || this == FOR_SALE_INVALID || this == FOR_SALE_VALIDATION

    fun normalized(): WarehouseItemStatus =
        if (this == FOR_SALE_VALIDATION) FOR_SALE_INVALID else this

    companion object {
        fun fromRaw(raw: String?): WarehouseItemStatus? =
            raw?.trim()?.uppercase()?.let { norm -> entries.firstOrNull { it.name == norm } }
    }
}

enum class InquiryStatus {
    UNREAD, READ, REPLIED, CONVERTED, CONVERTED_TO_HOLD, CLOSED, ARCHIVED;

    val isConvertedOrReserved: Boolean
        get() = this == CONVERTED || this == CONVERTED_TO_HOLD

    companion object {
        fun fromRaw(raw: String?): InquiryStatus? = when (raw?.trim()?.uppercase()) {
            "RESERVED" -> CONVERTED_TO_HOLD
            null, "" -> null
            else -> entries.firstOrNull { it.name == raw.trim().uppercase() }
        }
    }
}

enum class ReservationStatus {
    PENDING_PAYMENT, PAID_SOLD, EXPIRED_RELEASED, CANCELLED;

    val isActiveOrPaid: Boolean
        get() = this == PENDING_PAYMENT || this == PAID_SOLD

    companion object {
        fun fromRaw(raw: String?): ReservationStatus? = when (raw?.trim()?.uppercase()) {
            "PENDING_PAYMENT", "AWAITING_INVOICE_PAYMENT", "ON_HOLD", "RESERVED" -> PENDING_PAYMENT
            "PAID_SOLD", "PAID", "DISPATCHED", "COMPLETED", "SOLD" -> PAID_SOLD
            "EXPIRED_RELEASED", "EXPIRED", "RELEASED" -> EXPIRED_RELEASED
            "CANCELLED" -> CANCELLED
            else -> null
        }
    }
}

enum class PaymentMethod {
    CHEQUE, POSTAL_ORDER, PAYPAL_INVOICE, BACS, OTHER;

    companion object {
        fun normalizeDbCode(raw: String?): String = when (raw?.trim()?.uppercase()) {
            "CHEQUE" -> CHEQUE.name
            "POSTAL_ORDER" -> POSTAL_ORDER.name
            "PAYPAL_INVOICE", "PAYPAL" -> PAYPAL_INVOICE.name
            "BACS", "BANK_TRANSFER", "WIRE" -> BACS.name
            else -> OTHER.name
        }
    }
}

data class SyncCycleResult(
    val drainedCount: Int = 0,
    val polledCount: Int = 0,
    val reconciledCount: Int = 0,
    val revisionsCount: Int = 0,
)

data class StorefrontNotification(
    val title: String,
    val message: String,
    val type: StorefrontNotificationType = StorefrontNotificationType.INFO,
)

enum class StorefrontNotificationType {
    INFO,
    WARNING,
    ERROR,
}

@Serializable
data class RestoreCustomersRequest(
    val customers: List<StorefrontCustomerDto>,
)

@Serializable
data class RestoreCustomersResponse(
    val upsertedCount: Int = 0,
    val addressCount: Int = 0,
    val status: String = "OK",
)

@Serializable
data class RestoreOrdersRequest(
    val orders: List<StorefrontOrderDto>,
)

@Serializable
data class RestoreOrdersResponse(
    val upsertedCount: Int = 0,
    val itemCount: Int = 0,
    val status: String = "OK",
)

@Serializable
data class MasterRestoreSummary(
    val configRestored: Boolean = false,
    val pluginsRestored: Int = 0,
    val cmsAssetsUploaded: Int = 0,
    val listingsQueued: Int = 0,
    val customersRestored: Int = 0,
    val addressesRestored: Int = 0,
    val ordersRestored: Int = 0,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class SyncHeartbeatRequest(
    val syncedAt: String,
    val pollIntervalSeconds: Int = 15,
    val daemonActive: Boolean = true,
    val syncStatus: String = "ok",
    val lastSummary: String? = null,
    val lastError: String? = null,
    val cmsDirty: Boolean = false,
    val activeListings: Int = 0,
    val reservedListings: Int = 0,
    val soldListings: Int = 0,
    val customersCount: Int = 0,
    val ordersCount: Int = 0,
    val lastBackupAt: String? = null,
    val localBackupStatus: String? = null,
    val offPcBackupStatus: String? = null,
    val lastOffPcBackupAt: String? = null,
    val backupEncrypted: Boolean? = null,
)

@Serializable
data class SyncHeartbeatResponse(
    val status: String = "ok",
    val lastSyncedAt: String? = null,
)

@Serializable
data class VaultSnapshotStatusDto(
    val available: Boolean = false,
    val uploadedAt: String? = null,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val keyFingerprint: String? = null,
    val snapshotCount: Int = 0,
)

@Serializable
data class VaultUploadResponseDto(
    val status: String = "ok",
    val uploadedAt: String? = null,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
)
