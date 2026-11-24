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
data class StorefrontAnnouncementBanner(
    val enabled: Boolean = false,
    val message: String = "",
    val style: String = "INFO", // "INFO", "PROMO", "NOTICE"
    val linkLabel: String? = null,
    val linkUrl: String? = null,
    val expiresAt: String? = null, // Optional ISO date YYYY-MM-DD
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
    val announcement: StorefrontAnnouncementBanner? = null,
)
