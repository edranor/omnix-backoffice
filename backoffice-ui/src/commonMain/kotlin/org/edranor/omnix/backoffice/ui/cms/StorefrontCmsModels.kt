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

package org.edranor.omnix.backoffice.ui.cms

import org.edranor.omnix.backoffice.storefront.domain.PriceBandConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAnnouncementBanner

data class StorefrontCmsUiState(
    val selectedTab: Int = 0, // 0 = Announcement, 1 = Branding, 2 = Payments, 3 = Email, 4 = Content Pages, 5 = Price Bands
    val selectedPageTab: Int = 0, // 0 = About Us, 1 = Terms, 2 = Contact

    // Branding
    val storeName: String = "Omnix Collectibles",
    val tagline: String = "Curated Rare Collectibles, Historical Artifacts & Ephemera",
    val publicUrl: String = "",
    val themePreset: String = "OMNIX_CLASSIC",
    val accentColorHex: String = "#041E49",
    val logoImageHash: String = "",
    val heroBannerImageHash: String = "",

    // Flash Announcement Banner
    val announcementEnabled: Boolean = false,
    val announcementMessage: String = "",
    val announcementStyle: String = "INFO", // "INFO", "PROMO", "NOTICE"
    val announcementLinkLabel: String = "",
    val announcementLinkUrl: String = "",
    val announcementExpiresAt: String = "",

    // About Us
    val aboutHeadline: String = "About Our Collection",
    val aboutMarkdown: String = """
# Welcome to Omnix Collectibles

We specialise in curated historical collectibles, rare items, and philatelic, numismatic, card, and ephemera collections.

### Authentication & Standards
Every piece in our inventory has been carefully inspected for authenticity, condition, and provenance.

- Lifetime guarantee of authenticity.
- High-resolution photographic provenance archive.
- Dedicated specialist handling across coins, stamps, cards, and ephemera.
    """.trimIndent(),

    // Terms
    val termsHeadline: String = "Terms of Sale & Guarantee",
    val termsMarkdown: String = """
### Authenticity Guarantee
All items offered are unconditional lifetime guaranteed authentic without time limit.

### Payment Directives
- **Cheques & Postal Orders**: Please allow 3-5 banking days for clearance prior to dispatch.
- **BACS Wire**: Same-day dispatch upon settlement confirmation.
    """.trimIndent(),
    val shippingAndReturnsMarkdown: String = """
### Flat-Rate Postage & Packaging
- **£1.25**: Royal Mail 1st Class (UK only)
- **£2.95**: Royal Mail Signed For (UK only)
- **£4.00**: Royal Mail (Europe)
- **£6.00**: Royal Mail (Rest of the World)

### Postal Risk Notice (Russia)
Unfortunately I can no longer, because of losses in the post, send items to Russia unless it is clearly understood that the buyer stands all losses.

### 14-Day Inspection Return Window
Items may be returned in original unaltered state within 14 days for full refund less shipping.
    """.trimIndent(),
    val requireTermsAcknowledgement: Boolean = true,
    val shippingRateOptions: List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions(),
    val shippingUkRate: Double = 1.25,
    val shippingEuropeRate: Double = 4.00,
    val shippingRowRate: Double = 6.00,
    val restrictedDestinationNotice: String = "Unfortunately I can no longer because of losses in the post send items to Russia unless it is clearly understood that the buyer stands all losses.",
    val enableStripe: Boolean = true,
    val enablePaypal: Boolean = true,
    val enableInvoice: Boolean = true,

    // Online Payments & Gateway Credentials
    val paypalEnvironment: String = "sandbox", // "sandbox" or "production"
    val paypalClientId: String = "",
    val paypalClientSecret: String = "",
    val stripePublishableKey: String = "",
    val stripeSecretKey: String = "",

    // Email (SMTP) Configuration
    val smtpHost: String = "",
    val smtpPort: String = "465",
    val smtpSecure: Boolean = true,
    val smtpUser: String = "",
    val smtpPass: String = "",
    val smtpFrom: String = "",

    // Contact
    val contactHeadline: String = "Enquiries & Physical Remittance",
    val contactMarkdown: String = """
### Physical Remittance Address
Cheques, Postal Orders, and postal correspondence should be remitted to:

**Omnix Collectibles**
Suite 42, St. George's House
London, WC2N 5DU, United Kingdom

*Please note: Public visits to our security vaults are by advance appointment only.*
    """.trimIndent(),
    val publicEmail: String = "curator@omnix.store",
    val locationSummary: String = "London, United Kingdom",
    val enableInquiryForm: Boolean = true,

    // Price Bands
    val priceBands: List<PriceBandConfig> = listOf(
        PriceBandConfig(label = "Entry / Budget (< £50)", min = 0.0, max = 50.0),
        PriceBandConfig(label = "Mid-Tier (£50 - £250)", min = 50.0, max = 250.0),
        PriceBandConfig(label = "Premium Cabinet (£250 - £1,000)", min = 250.0, max = 1000.0),
        PriceBandConfig(label = "Rarities & Museum Tier (£1,000+)", min = 1000.0, max = null),
    ),

    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isUploadingImage: Boolean = false,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
    val isSendingTestEmail: Boolean = false,
    val testEmailFeedback: String? = null,
    val isTestEmailError: Boolean = false,
)

internal data class MarkdownImageMeta(
    val caption: String,
    val floatRight: Boolean,
    val url: String,
)

private val markdownImageLineRegex = Regex("""^!\[(.*?)\]\((.*?)\)$""")

internal fun extractFirstMarkdownImageMeta(markdown: String): MarkdownImageMeta? {
    for (line in markdown.lineSequence()) {
        val match = markdownImageLineRegex.matchEntire(line.trim()) ?: continue
        val rawAlt = match.groupValues[1]
        val url = match.groupValues[2].trim()
        val altParts = rawAlt.split("|")
        val caption = altParts.firstOrNull()?.trim() ?: ""
        val modifier = altParts.getOrNull(1)?.trim()?.lowercase()
        val floatRight = modifier == "float" || modifier == "right"
        return MarkdownImageMeta(caption = caption, floatRight = floatRight, url = url)
    }
    return null
}

internal fun updateFirstMarkdownImageMeta(
    markdown: String,
    caption: String,
    floatRight: Boolean,
): String {
    val lines = markdown.split("\n").toMutableList()
    for (i in lines.indices) {
        val trimmed = lines[i].trim()
        val match = markdownImageLineRegex.matchEntire(trimmed) ?: continue
        val url = match.groupValues[2].trim()
        val cleanCaption = caption.trim()
        val altSpec = if (floatRight) "$cleanCaption|float" else cleanCaption
        lines[i] = "![$altSpec]($url)"
        return lines.joinToString("\n")
    }
    return markdown
}

internal fun StorefrontCmsUiState.withAnnouncement(
    enabled: Boolean? = null,
    message: String? = null,
    style: String? = null,
    linkLabel: String? = null,
    linkUrl: String? = null,
    expiresAt: String? = null,
): StorefrontCmsUiState = copy(
    announcementEnabled = enabled ?: announcementEnabled,
    announcementMessage = message ?: announcementMessage,
    announcementStyle = style ?: announcementStyle,
    announcementLinkLabel = linkLabel ?: announcementLinkLabel,
    announcementLinkUrl = linkUrl ?: announcementLinkUrl,
    announcementExpiresAt = expiresAt ?: announcementExpiresAt,
)

internal fun StorefrontCmsUiState.toAnnouncementBanner(): StorefrontAnnouncementBanner =
    StorefrontAnnouncementBanner(
        enabled = announcementEnabled,
        message = announcementMessage.trim(),
        style = announcementStyle.ifBlank { "INFO" },
        linkLabel = announcementLinkLabel.trim().ifBlank { null },
        linkUrl = announcementLinkUrl.trim().ifBlank { null },
        expiresAt = announcementExpiresAt.trim().ifBlank { null },
    )
