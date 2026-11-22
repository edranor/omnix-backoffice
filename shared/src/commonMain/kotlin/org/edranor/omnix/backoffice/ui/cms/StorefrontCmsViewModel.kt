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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethodConfig
import org.edranor.omnix.backoffice.storefront.domain.PriceBandConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.SmtpServerConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage

data class StorefrontCmsUiState(
    val selectedTab: Int = 0, // 0 = Branding, 1 = Pages (Markdown), 2 = Price Bands
    val selectedPageTab: Int = 0, // 0 = About Us, 1 = Terms, 2 = Contact

    // Branding
    val storeName: String = "Omnix Collectibles",
    val tagline: String = "Curated Rare Collectibles, Historical Artifacts & Ephemera",
    val publicUrl: String = "",
    val themePreset: String = "OMNIX_CLASSIC",
    val accentColorHex: String = "#041E49",
    val logoImageHash: String = "",
    val heroBannerImageHash: String = "",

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

class StorefrontCmsViewModel(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : BackofficeCloseable {
    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val _uiState = MutableStateFlow(StorefrontCmsUiState())
    val uiState: StateFlow<StorefrontCmsUiState> = _uiState.asStateFlow()
    private val imageCache = PlatformCollections.createConcurrentMap<String, ByteArray>()
    private val saveMutex = Mutex()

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
        publicUrl: String? = null,
        themePreset: String? = null,
        accentColorHex: String? = null,
        logoImageHash: String? = null,
        heroBannerImageHash: String? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                storeName = storeName ?: current.storeName,
                tagline = tagline ?: current.tagline,
                publicUrl = publicUrl ?: current.publicUrl,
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

    fun updateAboutPageImageMeta(caption: String, floatRight: Boolean) {
        _uiState.update { current ->
            val updatedMd = updateFirstMarkdownImageMeta(
                markdown = current.aboutMarkdown,
                caption = caption,
                floatRight = floatRight,
            )
            if (updatedMd == current.aboutMarkdown) {
                current
            } else {
                current.copy(
                    aboutMarkdown = updatedMd,
                    feedbackMessage = "About page image caption updated. Click 'Save & Publish' to publish.",
                    isError = false,
                )
            }
        }
    }

    fun updateTermsPage(
        headline: String? = null,
        termsMarkdown: String? = null,
        shippingMarkdown: String? = null,
        requireAck: Boolean? = null,
        ukRate: Double? = null,
        europeRate: Double? = null,
        rowRate: Double? = null,
        restrictedNotice: String? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                termsHeadline = headline ?: current.termsHeadline,
                termsMarkdown = termsMarkdown ?: current.termsMarkdown,
                shippingAndReturnsMarkdown = shippingMarkdown ?: current.shippingAndReturnsMarkdown,
                requireTermsAcknowledgement = requireAck ?: current.requireTermsAcknowledgement,
                shippingUkRate = ukRate ?: current.shippingUkRate,
                shippingEuropeRate = europeRate ?: current.shippingEuropeRate,
                shippingRowRate = rowRate ?: current.shippingRowRate,
                restrictedDestinationNotice = restrictedNotice ?: current.restrictedDestinationNotice,
            )
        }
    }

    fun updatePaymentMethods(
        enableStripe: Boolean? = null,
        enablePaypal: Boolean? = null,
        enableInvoice: Boolean? = null,
        paypalEnvironment: String? = null,
        paypalClientId: String? = null,
        paypalClientSecret: String? = null,
        stripePublishableKey: String? = null,
        stripeSecretKey: String? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                enableStripe = enableStripe ?: current.enableStripe,
                enablePaypal = enablePaypal ?: current.enablePaypal,
                enableInvoice = enableInvoice ?: current.enableInvoice,
                paypalEnvironment = paypalEnvironment ?: current.paypalEnvironment,
                paypalClientId = paypalClientId ?: current.paypalClientId,
                paypalClientSecret = paypalClientSecret ?: current.paypalClientSecret,
                stripePublishableKey = stripePublishableKey ?: current.stripePublishableKey,
                stripeSecretKey = stripeSecretKey ?: current.stripeSecretKey,
            )
        }
    }

    fun updateSmtpConfig(
        host: String? = null,
        port: String? = null,
        secure: Boolean? = null,
        user: String? = null,
        pass: String? = null,
        from: String? = null,
    ) {
        _uiState.update { current ->
            current.copy(
                smtpHost = host ?: current.smtpHost,
                smtpPort = port ?: current.smtpPort,
                smtpSecure = secure ?: current.smtpSecure,
                smtpUser = user ?: current.smtpUser,
                smtpPass = pass ?: current.smtpPass,
                smtpFrom = from ?: current.smtpFrom,
            )
        }
    }

    fun addShippingRateOption(label: String, amount: Double) {
        _uiState.update { current ->
            val cleanId = label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "rate_${current.shippingRateOptions.size + 1}" }
            val updated = current.shippingRateOptions + ShippingRateOption(id = cleanId, label = label, amount = amount)
            current.copy(shippingRateOptions = updated)
        }
    }

    fun updateShippingRateOption(index: Int, label: String, amount: Double) {
        _uiState.update { current ->
            if (index in current.shippingRateOptions.indices) {
                val updated = current.shippingRateOptions.toMutableList()
                val existing = updated[index]
                updated[index] = existing.copy(label = label, amount = amount)
                current.copy(shippingRateOptions = updated)
            } else current
        }
    }

    fun removeShippingRateOption(index: Int) {
        _uiState.update { current ->
            if (index in current.shippingRateOptions.indices) {
                val updated = current.shippingRateOptions.toMutableList()
                updated.removeAt(index)
                current.copy(shippingRateOptions = updated)
            } else current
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
            val localStoreName = repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME)
            val localTagline = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE)
            val localPublicUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL)
            val localTheme = repository.getSetting(BackofficeSettingKeys.STOREFRONT_THEME)
            val localAccent = repository.getSetting(BackofficeSettingKeys.STOREFRONT_ACCENT)
            val localLogo = repository.getSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH)
            val localBanner = repository.getSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH)
            val localUkRate = repository.getSetting(BackofficeSettingKeys.SHIPPING_RATE_UK)?.toDoubleOrNull()
            val localEuropeRate = repository.getSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE)?.toDoubleOrNull()
            val localRowRate = repository.getSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW)?.toDoubleOrNull()
            val localRestrictedNotice = repository.getSetting(BackofficeSettingKeys.SHIPPING_RESTRICTED_NOTICE)
            val localShippingOptions = repository.getShippingRateOptions()
            val localEnableStripe = repository.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_STRIPE)?.toBooleanStrictOrNull()
            val localEnablePaypal = repository.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_PAYPAL)?.toBooleanStrictOrNull()
            val localEnableInvoice = repository.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_INVOICE)?.toBooleanStrictOrNull()
            val localPaypalEnv = repository.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_ENV)
            val localPaypalClientId = repository.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_CLIENT_ID)
            val localPaypalSecret = repository.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_SECRET)
            val localStripePub = repository.getSetting(BackofficeSettingKeys.PAYMENT_STRIPE_PUB)
            val localStripeSec = repository.getSetting(BackofficeSettingKeys.PAYMENT_STRIPE_SEC)

            val localSmtpHost = repository.getSetting(BackofficeSettingKeys.SMTP_HOST)
            val localSmtpPort = repository.getSetting(BackofficeSettingKeys.SMTP_PORT)
            val localSmtpSecure = repository.getSetting(BackofficeSettingKeys.SMTP_SECURE)?.toBooleanStrictOrNull()
            val localSmtpUser = repository.getSetting(BackofficeSettingKeys.SMTP_USER)
            val localSmtpPass = repository.getSetting(BackofficeSettingKeys.SMTP_PASS)
            val localSmtpFrom = repository.getSetting(BackofficeSettingKeys.SMTP_FROM)

            _uiState.update { current ->
                current.copy(
                    storeName = localStoreName?.takeIf { it.isNotBlank() } ?: current.storeName,
                    tagline = localTagline ?: current.tagline,
                    publicUrl = localPublicUrl ?: current.publicUrl,
                    themePreset = localTheme ?: current.themePreset,
                    accentColorHex = localAccent ?: current.accentColorHex,
                    logoImageHash = localLogo ?: current.logoImageHash,
                    heroBannerImageHash = localBanner ?: current.heroBannerImageHash,
                    shippingRateOptions = localShippingOptions,
                    shippingUkRate = localUkRate ?: current.shippingUkRate,
                    shippingEuropeRate = localEuropeRate ?: current.shippingEuropeRate,
                    shippingRowRate = localRowRate ?: current.shippingRowRate,
                    restrictedDestinationNotice = localRestrictedNotice ?: current.restrictedDestinationNotice,
                    enableStripe = localEnableStripe ?: current.enableStripe,
                    enablePaypal = localEnablePaypal ?: current.enablePaypal,
                    enableInvoice = localEnableInvoice ?: current.enableInvoice,
                    paypalEnvironment = localPaypalEnv ?: current.paypalEnvironment,
                    paypalClientId = localPaypalClientId ?: current.paypalClientId,
                    paypalClientSecret = localPaypalSecret ?: current.paypalClientSecret,
                    stripePublishableKey = localStripePub ?: current.stripePublishableKey,
                    stripeSecretKey = localStripeSec ?: current.stripeSecretKey,
                    smtpHost = localSmtpHost ?: current.smtpHost,
                    smtpPort = localSmtpPort ?: current.smtpPort,
                    smtpSecure = localSmtpSecure ?: current.smtpSecure,
                    smtpUser = localSmtpUser ?: current.smtpUser,
                    smtpPass = localSmtpPass ?: current.smtpPass,
                    smtpFrom = localSmtpFrom ?: current.smtpFrom,
                )
            }

            // 2. Hydrate from mirrored Storefront JSON snapshot if present
            val localSnapshot = repository.getStorefrontConfigSnapshot()
            if (localSnapshot != null) {
                applyPayloadToState(localSnapshot)
            }

            // 3. Push dirty local edits or pull from storefront cloud if connected
            val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                if (repository.isStorefrontConfigDirty() && localSnapshot != null) {
                    val pushRes = apiClient.updateStorefrontConfig(baseUrl, token, localSnapshot)
                    if (pushRes.isSuccess) {
                        repository.setStorefrontConfigDirty(false)
                    }
                } else {
                    val res = apiClient.getStorefrontConfig(baseUrl, token)
                    if (res.isSuccess) {
                        val remote = res.getOrThrow()
                        val isRemoteFactoryDefault = remote.branding.storeName == "Omnix Storefront" &&
                            remote.aboutPage.bodyMarkdown.isBlank() &&
                            remote.termsPage.termsMarkdown.isBlank()
                        val isLocalCustomized = localSnapshot != null && (
                            localSnapshot.branding.storeName != "Omnix Storefront" ||
                                localSnapshot.aboutPage.bodyMarkdown.isNotBlank() ||
                                localSnapshot.termsPage.termsMarkdown.isNotBlank()
                            )
                        if (!isRemoteFactoryDefault || !isLocalCustomized) {
                            repository.saveStorefrontConfigSnapshot(remote)
                            applyPayloadToState(remote)
                            cacheMissingCmsAssets(baseUrl, remote)
                        }
                    }
                }
            }

            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private fun applyPayloadToState(remote: StorefrontConfigPayload) {
        _uiState.update { current ->
            current.copy(
                storeName = remote.branding.storeName,
                tagline = remote.branding.tagline,
                publicUrl = remote.branding.publicUrl ?: current.publicUrl,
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
                shippingRateOptions = remote.shippingRates?.options?.takeIf { it.isNotEmpty() } ?: current.shippingRateOptions,
                shippingUkRate = remote.shippingRates?.ukRate ?: current.shippingUkRate,
                shippingEuropeRate = remote.shippingRates?.europeRate ?: current.shippingEuropeRate,
                shippingRowRate = remote.shippingRates?.restOfWorldRate ?: current.shippingRowRate,
                restrictedDestinationNotice = remote.shippingRates?.restrictedDestinationNotice ?: current.restrictedDestinationNotice,
                enableStripe = remote.paymentMethods?.enableStripe ?: current.enableStripe,
                enablePaypal = remote.paymentMethods?.enablePaypal ?: current.enablePaypal,
                enableInvoice = remote.paymentMethods?.enableInvoice ?: current.enableInvoice,
                paypalEnvironment = remote.paymentMethods?.paypalEnvironment ?: current.paypalEnvironment,
                paypalClientId = remote.paymentMethods?.paypalClientId ?: current.paypalClientId,
                paypalClientSecret = remote.paymentMethods?.paypalClientSecret ?: current.paypalClientSecret,
                stripePublishableKey = remote.paymentMethods?.stripePublishableKey ?: current.stripePublishableKey,
                stripeSecretKey = remote.paymentMethods?.stripeSecretKey ?: current.stripeSecretKey,
                smtpHost = remote.smtpConfig?.host ?: current.smtpHost,
                smtpPort = remote.smtpConfig?.port?.toString() ?: current.smtpPort,
                smtpSecure = remote.smtpConfig?.secure ?: current.smtpSecure,
                smtpUser = remote.smtpConfig?.user ?: current.smtpUser,
                smtpPass = remote.smtpConfig?.pass ?: current.smtpPass,
                smtpFrom = remote.smtpConfig?.from ?: current.smtpFrom,
                contactHeadline = remote.contactPage.headline,
                contactMarkdown = remote.contactPage.bodyMarkdown,
                publicEmail = remote.contactPage.publicEmail ?: "",
                locationSummary = remote.contactPage.locationSummary ?: "",
                enableInquiryForm = remote.contactPage.enableGeneralInquiryForm,
                priceBands = remote.priceBands ?: current.priceBands,
            )
        }
    }

    private suspend fun cacheMissingCmsAssets(
        baseUrl: String,
        payload: StorefrontConfigPayload,
    ) {
        val hashes = linkedSetOf<String>()
        fun addHash(raw: String?) {
            val cleaned = raw?.trim()
                ?.removePrefix("/api/v1/images/")
                ?.substringBefore("?")
                ?.trim()
                ?: return
            if (cleaned.length >= 16 && !cleaned.contains('/')) {
                hashes.add(cleaned)
            }
        }
        addHash(payload.branding.logoImageHash)
        addHash(payload.branding.heroBannerImageHash)
        val regex = Regex("/api/v1/images/([A-Za-z0-9_-]{16,128})")
        listOf(
            payload.aboutPage.bodyMarkdown,
            payload.termsPage.termsMarkdown,
            payload.termsPage.shippingAndReturnsMarkdown,
            payload.contactPage.bodyMarkdown,
        ).forEach { md ->
            regex.findAll(md).forEach { addHash(it.groupValues[1]) }
        }
        for (hash in hashes) {
            if (repository.getCmsAssetBytes(hash) == null) {
                val bytes = apiClient.fetchImageBytes(baseUrl, hash).getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    repository.saveCmsAsset(hash = hash, data = bytes)
                }
            }
        }
    }

    fun saveAndPublish() {
        scope.launch {
            saveAndPublishInternal()
        }
    }

    internal suspend fun saveAndPublishInternal(): Result<Unit> = saveMutex.withLock {
        _uiState.update { it.copy(isSaving = true) }
        val state = _uiState.value

            val derivedUk = state.shippingRateOptions.firstOrNull {
                it.id.contains("uk", ignoreCase = true) || it.label.contains("UK", ignoreCase = true)
            }?.amount ?: state.shippingRateOptions.firstOrNull()?.amount ?: state.shippingUkRate
            val derivedEurope = state.shippingRateOptions.firstOrNull {
                it.id.contains("eu", ignoreCase = true) || it.label.contains("Europe", ignoreCase = true)
            }?.amount ?: state.shippingEuropeRate
            val derivedRow = state.shippingRateOptions.firstOrNull {
                it.id.contains("row", ignoreCase = true) || it.label.contains("World", ignoreCase = true)
            }?.amount ?: state.shippingRowRate

            val existingSnapshot = repository.getStorefrontConfigSnapshot()
            val preservedMinimumBundleValue = repository.getMinimumBundleValue()
            val preservedEmailTemplates = existingSnapshot?.emailTemplates ?: repository.loadEmailTemplatesConfig()

            val payload = StorefrontConfigPayload(
                branding = StorefrontBranding(
                    storeName = state.storeName,
                    tagline = state.tagline,
                    publicUrl = state.publicUrl.ifBlank { null },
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
                shippingRates = ShippingRateConfig(
                    options = state.shippingRateOptions,
                    ukRate = derivedUk,
                    europeRate = derivedEurope,
                    restOfWorldRate = derivedRow,
                    restrictedDestinationNotice = state.restrictedDestinationNotice,
                    minimumBundleValue = preservedMinimumBundleValue,
                ),
                paymentMethods = PaymentMethodConfig(
                    enableStripe = state.enableStripe,
                    enablePaypal = state.enablePaypal,
                    enableInvoice = state.enableInvoice,
                    paypalEnvironment = state.paypalEnvironment,
                    paypalClientId = state.paypalClientId.ifBlank { null },
                    paypalClientSecret = state.paypalClientSecret.ifBlank { null },
                    stripePublishableKey = state.stripePublishableKey.ifBlank { null },
                    stripeSecretKey = state.stripeSecretKey.ifBlank { null },
                ),
                smtpConfig = SmtpServerConfig(
                    host = state.smtpHost.ifBlank { null },
                    port = state.smtpPort.replace("'", "").replace("\"", "").trim().toIntOrNull(),
                    secure = state.smtpSecure,
                    user = state.smtpUser.ifBlank { null },
                    pass = state.smtpPass.ifBlank { null },
                    from = state.smtpFrom.ifBlank { null },
                ),
                emailTemplates = preservedEmailTemplates,
            )

            // 1. Atomically persist settings and full CMS payload snapshot locally (Single Source of Truth)
            repository.transaction {
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, state.storeName)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE, state.tagline)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL, state.publicUrl)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_THEME, state.themePreset)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_ACCENT, state.accentColorHex)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH, state.logoImageHash)
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH, state.heroBannerImageHash)
                repository.setShippingRateOptions(state.shippingRateOptions)
                repository.setSetting(BackofficeSettingKeys.SHIPPING_RATE_UK, "%.2f".format(derivedUk))
                repository.setSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE, "%.2f".format(derivedEurope))
                repository.setSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW, "%.2f".format(derivedRow))
                repository.setSetting(BackofficeSettingKeys.SHIPPING_RESTRICTED_NOTICE, state.restrictedDestinationNotice)
                repository.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_STRIPE, state.enableStripe.toString())
                repository.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_PAYPAL, state.enablePaypal.toString())
                repository.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_INVOICE, state.enableInvoice.toString())
                repository.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_ENV, state.paypalEnvironment)
                repository.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_CLIENT_ID, state.paypalClientId)
                repository.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_SECRET, state.paypalClientSecret)
                repository.setSetting(BackofficeSettingKeys.PAYMENT_STRIPE_PUB, state.stripePublishableKey)
                repository.setSetting(BackofficeSettingKeys.PAYMENT_STRIPE_SEC, state.stripeSecretKey)

                repository.setSetting(BackofficeSettingKeys.SMTP_HOST, state.smtpHost.trim())
                repository.setSetting(BackofficeSettingKeys.SMTP_PORT, state.smtpPort.replace("'", "").replace("\"", "").trim())
                repository.setSetting(BackofficeSettingKeys.SMTP_SECURE, state.smtpSecure.toString())
                repository.setSetting(BackofficeSettingKeys.SMTP_USER, state.smtpUser.trim())
                repository.setSetting(BackofficeSettingKeys.SMTP_PASS, state.smtpPass)
                repository.setSetting(BackofficeSettingKeys.SMTP_FROM, state.smtpFrom.trim())
                repository.saveStorefrontConfigSnapshot(payload)
            }

            // 2. Publish to remote Storefront if reachable
            val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            return@withLock if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                val res = apiClient.updateStorefrontConfig(baseUrl, token, payload)
                if (res.isSuccess) {
                    repository.setStorefrontConfigDirty(false)
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Storefront configuration & Price Bands published successfully!",
                            isError = false,
                        )
                    }
                    Result.success(Unit)
                } else {
                    repository.setStorefrontConfigDirty(true)
                    val err = res.exceptionOrNull()?.message ?: "Remote sync failed"
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            feedbackMessage = "Saved locally. Remote sync failed: $err",
                            isError = true,
                        )
                    }
                    Result.failure(res.exceptionOrNull() ?: IllegalStateException(err))
                }
            } else {
                repository.setStorefrontConfigDirty(true)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Saved locally. (Storefront URL or token not configured in Settings).",
                        isError = false,
                    )
                }
                Result.success(Unit)
            }
        }

    fun sendTestEmail(recipient: String) {
        scope.launch {
            val to = recipient.trim()
            if (to.isBlank() || !to.contains("@")) {
                _uiState.update {
                    it.copy(
                        testEmailFeedback = "Please enter a valid recipient email address.",
                        isTestEmailError = true,
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(isSendingTestEmail = true, testEmailFeedback = null, isTestEmailError = false) }

            // Ensure current SMTP credentials in UI are saved and pushed to Storefront first
            val saveResult = saveAndPublishInternal()
            if (saveResult.isFailure) {
                _uiState.update {
                    it.copy(
                        isSendingTestEmail = false,
                        testEmailFeedback = "Could not sync SMTP settings: ${saveResult.exceptionOrNull()?.message}",
                        isTestEmailError = true,
                    )
                }
                return@launch
            }

            val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
            if (baseUrl.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        isSendingTestEmail = false,
                        testEmailFeedback = "Storefront URL or Token is not configured.",
                        isTestEmailError = true,
                    )
                }
                return@launch
            }

            val result = apiClient.sendTestEmail(baseUrl, token, to)
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isSendingTestEmail = false,
                        testEmailFeedback = result.getOrNull() ?: "Test email delivered successfully!",
                        isTestEmailError = false,
                    )
                }
            } else {
                val err = result.exceptionOrNull()?.message ?: "Failed to send test email."
                _uiState.update {
                    it.copy(
                        isSendingTestEmail = false,
                        testEmailFeedback = err,
                        isTestEmailError = true,
                    )
                }
            }
        }
    }

    fun dismissTestEmailFeedback() {
        _uiState.update { it.copy(testEmailFeedback = null, isTestEmailError = false) }
    }

    suspend fun loadPreviewImageBytes(pathOrUrl: String): ByteArray? {
        val key = pathOrUrl.trim()
        if (key.isEmpty()) return null
        imageCache[key]?.let { return it }

        val cleanHash = key.removePrefix("/api/v1/images/").substringBefore("?").trim()
        if (cleanHash.isNotEmpty()) {
            val localAsset = repository.getCmsAssetBytes(cleanHash)
            if (localAsset != null && localAsset.isNotEmpty()) {
                imageCache[key] = localAsset
                imageCache[cleanHash] = localAsset
                imageCache["/api/v1/images/$cleanHash"] = localAsset
                return localAsset
            }
        }

        val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.takeIf { it.isNotBlank() } ?: "http://localhost:5173"
        val fetched = apiClient.fetchImageBytes(baseUrl, key).getOrNull()
        if (fetched != null && fetched.isNotEmpty()) {
            imageCache[key] = fetched
            if (cleanHash.length >= 16 && !cleanHash.contains('/')) {
                repository.saveCmsAsset(hash = cleanHash, data = fetched)
            }
            return fetched
        }

        // Local static fallback if path starts with "/" (confined to sibling static directory)
        if (key.startsWith("/")) {
            val staticRoot = "../omnix-storefront/static"
            if (PlatformFiles.exists(staticRoot) && PlatformFiles.isDirectory(staticRoot)) {
                try {
                    val canonicalRoot = PlatformFiles.canonicalPath(staticRoot)
                    val candidatePath = PlatformFiles.canonicalPath(PlatformFiles.resolveChild(staticRoot, key.removePrefix("/")))
                    val isInsideRoot = candidatePath == canonicalRoot ||
                        candidatePath.startsWith("$canonicalRoot/") ||
                        candidatePath.startsWith("$canonicalRoot\\")
                    if (isInsideRoot && PlatformFiles.exists(candidatePath) && PlatformFiles.isFile(candidatePath)) {
                        val bytes = PlatformFiles.readBytes(candidatePath)
                        imageCache[key] = bytes
                        return bytes
                    }
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontCmsViewModel", "Failed to read local CMS static image '$key': ${e.message ?: e::class.simpleName}", e)
                    return null
                }
            }
        }
        return null
    }

    private fun computeSha256Hex(bytes: ByteArray): String =
        PlatformCrypto.sha256Hex(bytes)

    private fun detectMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            else -> "image/jpeg"
        }
    }

    fun uploadAndInsertMarkdownImage(
        filePath: String,
        caption: String = "",
        floatRight: Boolean = true,
    ) {
        scope.launch {
            val cleanPath = filePath.trim()
            if (!PlatformFiles.exists(cleanPath) || !PlatformFiles.isFile(cleanPath)) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Selected image file not found: $filePath",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isUploadingImage = true,
                    feedbackMessage = "Uploading image to Storefront...",
                    isError = false,
                )
            }

            try {
                val bytes = PlatformFiles.readBytes(cleanPath)
                val hash = computeSha256Hex(bytes)
                val fileName = cleanPath.substringAfterLast('/').substringAfterLast('\\')
                val mimeType = detectMimeType(fileName)
                val imagePath = "/api/v1/images/$hash"

                // Persist locally in BackOffice DB + memory cache immediately
                repository.saveCmsAsset(hash = hash, contentType = mimeType, data = bytes)
                imageCache[imagePath] = bytes
                imageCache[hash] = bytes

                val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    val uploadRes = apiClient.uploadImage(baseUrl, token, hash, bytes, mimeType)
                    if (uploadRes.isFailure) {
                        _uiState.update {
                            it.copy(
                                isUploadingImage = false,
                                feedbackMessage = "Failed to upload image to Storefront: ${uploadRes.exceptionOrNull()?.message}",
                                isError = true,
                            )
                        }
                        return@launch
                    }
                }

                val cleanCaption = caption.trim().ifBlank {
                    fileName.substringBeforeLast('.').replace('-', ' ').replace('_', ' ')
                }
                val altSpec = if (floatRight) "$cleanCaption|float" else cleanCaption
                val markdownTag = "![$altSpec]($imagePath)"

                _uiState.update { current ->
                    when (current.selectedPageTab) {
                        0 -> {
                            val updatedMd = if (current.aboutMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "$markdownTag\n\n${current.aboutMarkdown.trimStart()}"
                            }
                            current.copy(
                                aboutMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into About Us page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                        1 -> {
                            val updatedMd = if (current.termsMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "${current.termsMarkdown.trimEnd()}\n\n$markdownTag"
                            }
                            current.copy(
                                termsMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into Terms page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                        else -> {
                            val updatedMd = if (current.contactMarkdown.isBlank()) {
                                markdownTag
                            } else {
                                "${current.contactMarkdown.trimEnd()}\n\n$markdownTag"
                            }
                            current.copy(
                                contactMarkdown = updatedMd,
                                isUploadingImage = false,
                                feedbackMessage = "Image uploaded and inserted into Contact page. Click 'Save & Publish' to publish.",
                                isError = false,
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        feedbackMessage = "Error reading or uploading image: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun uploadBrandingImage(
        filePath: String,
        isHeroBanner: Boolean,
    ) {
        scope.launch {
            val cleanPath = filePath.trim()
            if (!PlatformFiles.exists(cleanPath) || !PlatformFiles.isFile(cleanPath)) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Selected image file not found: $filePath",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isUploadingImage = true,
                    feedbackMessage = "Uploading ${if (isHeroBanner) "hero banner" else "logo"} image to Storefront...",
                    isError = false,
                )
            }

            try {
                val bytes = PlatformFiles.readBytes(cleanPath)
                val hash = computeSha256Hex(bytes)
                val fileName = cleanPath.substringAfterLast('/').substringAfterLast('\\')
                val mimeType = detectMimeType(fileName)
                repository.saveCmsAsset(hash = hash, contentType = mimeType, data = bytes)
                imageCache[hash] = bytes
                imageCache["/api/v1/images/$hash"] = bytes

                val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                    val uploadRes = apiClient.uploadImage(baseUrl, token, hash, bytes, mimeType)
                    if (uploadRes.isFailure) {
                        _uiState.update {
                            it.copy(
                                isUploadingImage = false,
                                feedbackMessage = "Failed to upload image to Storefront: ${uploadRes.exceptionOrNull()?.message}",
                                isError = true,
                            )
                        }
                        return@launch
                    }
                }

                _uiState.update { current ->
                    if (isHeroBanner) {
                        current.copy(
                            heroBannerImageHash = hash,
                            isUploadingImage = false,
                            feedbackMessage = "Hero Banner uploaded (Hash: ${hash.take(12)}...). Click 'Save & Publish' to apply.",
                            isError = false,
                        )
                    } else {
                        current.copy(
                            logoImageHash = hash,
                            isUploadingImage = false,
                            feedbackMessage = "Logo uploaded (Hash: ${hash.take(12)}...). Click 'Save & Publish' to apply.",
                            isError = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        feedbackMessage = "Error reading or uploading image: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}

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
