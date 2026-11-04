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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.PriceBandConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage

data class StorefrontCmsUiState(
    val selectedTab: Int = 0, // 0 = Branding, 1 = Pages (Markdown), 2 = Price Bands
    val selectedPageTab: Int = 0, // 0 = About Us, 1 = Terms, 2 = Contact

    // Branding
    val storeName: String = "Omnix Collectibles",
    val tagline: String = "Curated Rare Collectibles, Historical Artifacts & Ephemera",
    val themePreset: String = "OMNIX_CLASSIC",
    val accentColorHex: String = "#041E49",
    val logoImageHash: String = "",
    val heroBannerImageHash: String = "",

    // About Us
    val aboutHeadline: String = "About Our Collection",
    val aboutMarkdown: String = """
# Welcome to Omnix Collectibles

We specialize in curated historical collectibles, rare specimens, and philatelic, numismatic, card, and ephemera collections.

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
### Secure Postal Dispatch
All orders are shipped via Royal Mail Special Delivery Guaranteed (Insured up to £2,500) or international tracked courier.

### 14-Day Inspection Return Window
Items may be returned in original unaltered state within 14 days for full refund less shipping.
    """.trimIndent(),
    val requireTermsAcknowledgement: Boolean = true,

    // Contact
    val contactHeadline: String = "Inquiries & Physical Remittance",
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
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
)

class StorefrontCmsViewModel(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val _uiState = MutableStateFlow(StorefrontCmsUiState())
    val uiState: StateFlow<StorefrontCmsUiState> = _uiState.asStateFlow()

    init {
        loadConfig()
    }

    fun selectTab(tabIndex: Int) {
        _uiState.update { it.copy(selectedTab = tabIndex) }
    }

    fun selectPageTab(pageIndex: Int) {
        _uiState.update { it.copy(selectedPageTab = pageIndex) }
    }

    fun updateBranding(
        storeName: String? = null,
        tagline: String? = null,
        themePreset: String? = null,
        accentColorHex: String? = null,
        logoImageHash: String? = null,
        heroBannerImageHash: String? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                storeName = storeName ?: current.storeName,
                tagline = tagline ?: current.tagline,
                themePreset = themePreset ?: current.themePreset,
                accentColorHex = accentColorHex ?: current.accentColorHex,
                logoImageHash = logoImageHash ?: current.logoImageHash,
                heroBannerImageHash = heroBannerImageHash ?: current.heroBannerImageHash,
            )
        }
    }

    fun updateAboutPage(headline: String? = null, markdown: String? = null) {
        _uiState.update { current ->
            current.copy(
                aboutHeadline = headline ?: current.aboutHeadline,
                aboutMarkdown = markdown ?: current.aboutMarkdown,
            )
        }
    }

    fun updateTermsPage(
        headline: String? = null,
        termsMarkdown: String? = null,
        shippingMarkdown: String? = null,
        requireAck: Boolean? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                termsHeadline = headline ?: current.termsHeadline,
                termsMarkdown = termsMarkdown ?: current.termsMarkdown,
                shippingAndReturnsMarkdown = shippingMarkdown ?: current.shippingAndReturnsMarkdown,
                requireTermsAcknowledgement = requireAck ?: current.requireTermsAcknowledgement,
            )
        }
    }

    fun updateContactPage(
        headline: String? = null,
        contactMarkdown: String? = null,
        email: String? = null,
        location: String? = null,
        enableInquiryForm: Boolean? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                contactHeadline = headline ?: current.contactHeadline,
                contactMarkdown = contactMarkdown ?: current.contactMarkdown,
                publicEmail = email ?: current.publicEmail,
                locationSummary = location ?: current.locationSummary,
                enableInquiryForm = enableInquiryForm ?: current.enableInquiryForm,
            )
        }
    }

    fun addPriceBand(label: String, min: Double?, max: Double?) {
        _uiState.update { current ->
            val updated = current.priceBands + PriceBandConfig(label = label, min = min, max = max)
            current.copy(priceBands = updated)
        }
    }

    fun removePriceBand(index: Int) {
        _uiState.update { current ->
            if (index in current.priceBands.indices) {
                val updated = current.priceBands.toMutableList()
                updated.removeAt(index)
                current.copy(priceBands = updated)
            } else current
        }
    }

    fun updatePriceBand(index: Int, label: String, min: Double?, max: Double?) {
        _uiState.update { current ->
            if (index in current.priceBands.indices) {
                val updated = current.priceBands.toMutableList()
                updated[index] = PriceBandConfig(label = label, min = min, max = max)
                current.copy(priceBands = updated)
            } else current
        }
    }

    fun loadConfig() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true) }

            // 1. First populate from backoffice settings if saved locally
            val localStoreName = repository.getSetting("storefront_name")
            val localTagline = repository.getSetting("storefront_tagline")
            val localTheme = repository.getSetting("storefront_theme")
            val localAccent = repository.getSetting("storefront_accent")
            val localLogo = repository.getSetting("storefront_logo_hash")
            val localBanner = repository.getSetting("storefront_banner_hash")

            if (!localStoreName.isNullOrBlank()) {
                _uiState.update { current ->
                    current.copy(
                        storeName = localStoreName,
                        tagline = localTagline ?: current.tagline,
                        themePreset = localTheme ?: current.themePreset,
                        accentColorHex = localAccent ?: current.accentColorHex,
                        logoImageHash = localLogo ?: current.logoImageHash,
                        heroBannerImageHash = localBanner ?: current.heroBannerImageHash,
                    )
                }
            }

            // 2. Fetch from storefront cloud if connected
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                val res = apiClient.getStorefrontConfig(baseUrl, token)
                if (res.isSuccess) {
                    val remote = res.getOrThrow()
                    _uiState.update { current ->
                        current.copy(
                            storeName = remote.branding.storeName,
                            tagline = remote.branding.tagline,
                            themePreset = remote.branding.themePreset,
                            accentColorHex = remote.branding.accentColorHex,
                            logoImageHash = remote.branding.logoImageHash ?: "",
                            heroBannerImageHash = remote.branding.heroBannerImageHash ?: "",
                            aboutHeadline = remote.aboutPage.headline,
                            aboutMarkdown = remote.aboutPage.bodyMarkdown,
                            termsHeadline = remote.termsPage.headline,
                            termsMarkdown = remote.termsPage.termsMarkdown,
                            shippingAndReturnsMarkdown = remote.termsPage.shippingAndReturnsMarkdown,
                            requireTermsAcknowledgement = remote.termsPage.requireTermsAcknowledgementOnInquiry,
                            contactHeadline = remote.contactPage.headline,
                            contactMarkdown = remote.contactPage.bodyMarkdown,
                            publicEmail = remote.contactPage.publicEmail ?: "",
                            locationSummary = remote.contactPage.locationSummary ?: "",
                            enableInquiryForm = remote.contactPage.enableGeneralInquiryForm,
                            priceBands = remote.priceBands ?: current.priceBands,
                        )
                    }
                }
            }

            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun saveAndPublish() {
        scope.launch {
            _uiState.update { it.copy(isSaving = true) }
            val state = _uiState.value

            // 1. Cache to local repository
            repository.setSetting("storefront_name", state.storeName)
            repository.setSetting("storefront_tagline", state.tagline)
            repository.setSetting("storefront_theme", state.themePreset)
            repository.setSetting("storefront_accent", state.accentColorHex)
            repository.setSetting("storefront_logo_hash", state.logoImageHash)
            repository.setSetting("storefront_banner_hash", state.heroBannerImageHash)

            val payload = StorefrontConfigPayload(
                branding = StorefrontBranding(
                    storeName = state.storeName,
                    tagline = state.tagline,
                    logoImageHash = state.logoImageHash.ifBlank { null },
                    heroBannerImageHash = state.heroBannerImageHash.ifBlank { null },
                    themePreset = state.themePreset,
                    accentColorHex = state.accentColorHex,
                ),
                aboutPage = StorefrontAboutPage(
                    headline = state.aboutHeadline,
                    bodyMarkdown = state.aboutMarkdown,
                ),
                termsPage = StorefrontTermsPage(
                    headline = state.termsHeadline,
                    termsMarkdown = state.termsMarkdown,
                    shippingAndReturnsMarkdown = state.shippingAndReturnsMarkdown,
                    requireTermsAcknowledgementOnInquiry = state.requireTermsAcknowledgement,
                ),
                contactPage = StorefrontContactPage(
                    headline = state.contactHeadline,
                    bodyMarkdown = state.contactMarkdown,
                    publicEmail = state.publicEmail.ifBlank { null },
                    locationSummary = state.locationSummary.ifBlank { null },
                    enableGeneralInquiryForm = state.enableInquiryForm,
                ),
                priceBands = state.priceBands,
            )

            // 2. Publish to remote Storefront if reachable
            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                val res = apiClient.updateStorefrontConfig(baseUrl, token, payload)
                if (res.isSuccess) {
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Storefront configuration & Price Bands published successfully!",
                            isError = false,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Saved locally. Remote sync failed: ${res.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Saved locally. (Storefront URL or token not configured in Settings).",
                        isError = false,
                    )
                }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
