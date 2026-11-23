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
import kotlinx.coroutines.CoroutineDispatcher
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
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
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

class StorefrontCmsViewModel(
    private val engine: BackofficeEngine,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    constructor(
        repository: BackofficeRepository,
        apiClient: StorefrontApiClient,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    ) : this(
        engine = LocalBackofficeEngine(
            repository = repository,
            warehouseGateway = null,
            apiClient = apiClient,
        ),
        ioDispatcher = ioDispatcher,
        scope = scope,
    )

    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val _uiState = MutableStateFlow(StorefrontCmsUiState())
    val uiState: StateFlow<StorefrontCmsUiState> = _uiState.asStateFlow()
    private val saveMutex = Mutex()
    internal val mediaCoordinator = CmsAssetAndMediaCoordinator(
        engine = engine,
        uiState = _uiState,
        scope = scope,
    )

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
            val localStoreName = engine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME)
            val localTagline = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE)
            val localPublicUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL)
            val localTheme = engine.getSetting(BackofficeSettingKeys.STOREFRONT_THEME)
            val localAccent = engine.getSetting(BackofficeSettingKeys.STOREFRONT_ACCENT)
            val localLogo = engine.getSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH)
            val localBanner = engine.getSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH)
            val localUkRate = engine.getSetting(BackofficeSettingKeys.SHIPPING_RATE_UK)?.toDoubleOrNull()
            val localEuropeRate = engine.getSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE)?.toDoubleOrNull()
            val localRowRate = engine.getSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW)?.toDoubleOrNull()
            val localRestrictedNotice = engine.getSetting(BackofficeSettingKeys.SHIPPING_RESTRICTED_NOTICE)
            val localShippingOptions = engine.getShippingRateOptions()
            val localEnableStripe = engine.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_STRIPE)?.toBooleanStrictOrNull()
            val localEnablePaypal = engine.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_PAYPAL)?.toBooleanStrictOrNull()
            val localEnableInvoice = engine.getSetting(BackofficeSettingKeys.PAYMENT_ENABLE_INVOICE)?.toBooleanStrictOrNull()
            val localPaypalEnv = engine.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_ENV)
            val localPaypalClientId = engine.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_CLIENT_ID)
            val localPaypalSecret = engine.getSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_SECRET)
            val localStripePub = engine.getSetting(BackofficeSettingKeys.PAYMENT_STRIPE_PUB)
            val localStripeSec = engine.getSetting(BackofficeSettingKeys.PAYMENT_STRIPE_SEC)

            val localSmtpHost = engine.getSetting(BackofficeSettingKeys.SMTP_HOST)
            val localSmtpPort = engine.getSetting(BackofficeSettingKeys.SMTP_PORT)
            val localSmtpSecure = engine.getSetting(BackofficeSettingKeys.SMTP_SECURE)?.toBooleanStrictOrNull()
            val localSmtpUser = engine.getSetting(BackofficeSettingKeys.SMTP_USER)
            val localSmtpPass = engine.getSetting(BackofficeSettingKeys.SMTP_PASS)
            val localSmtpFrom = engine.getSetting(BackofficeSettingKeys.SMTP_FROM)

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
            val localSnapshot = engine.getStorefrontConfigSnapshot()
            if (localSnapshot != null) {
                applyPayloadToState(localSnapshot)
            }

            // 3. Push dirty local edits or pull from storefront cloud if connected
            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
                if (engine.isStorefrontConfigDirty() && localSnapshot != null) {
                    val pushRes = engine.updateStorefrontConfig(baseUrl, token, localSnapshot)
                    if (pushRes.isSuccess) {
                        engine.setStorefrontConfigDirty(false)
                    }
                } else {
                    val res = engine.getStorefrontConfig(baseUrl, token)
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
                            engine.saveStorefrontConfigSnapshot(remote)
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
    ) = mediaCoordinator.cacheMissingCmsAssets(baseUrl, payload)

    fun saveAndPublish() {
        scope.launch {
            saveAndPublishInternal()
        }
    }

    private data class DerivedShippingRates(
        val uk: Double,
        val europe: Double,
        val row: Double,
    )

    internal suspend fun saveAndPublishInternal(): Result<Unit> = saveMutex.withLock {
        _uiState.update { it.copy(isSaving = true) }
        val state = _uiState.value
        val rates = deriveShippingRates(state)
        val payload = buildStorefrontConfigPayload(state, rates)
        persistCmsSettingsLocally(state, rates, payload)
        return@withLock publishConfigToRemote(payload)
    }

    private fun deriveShippingRates(state: StorefrontCmsUiState): DerivedShippingRates {
        val derivedUk = state.shippingRateOptions.firstOrNull {
            it.id.contains("uk", ignoreCase = true) || it.label.contains("UK", ignoreCase = true)
        }?.amount ?: state.shippingRateOptions.firstOrNull()?.amount ?: state.shippingUkRate
        val derivedEurope = state.shippingRateOptions.firstOrNull {
            it.id.contains("eu", ignoreCase = true) || it.label.contains("Europe", ignoreCase = true)
        }?.amount ?: state.shippingEuropeRate
        val derivedRow = state.shippingRateOptions.firstOrNull {
            it.id.contains("row", ignoreCase = true) || it.label.contains("World", ignoreCase = true)
        }?.amount ?: state.shippingRowRate
        return DerivedShippingRates(uk = derivedUk, europe = derivedEurope, row = derivedRow)
    }

    private fun buildStorefrontConfigPayload(
        state: StorefrontCmsUiState,
        rates: DerivedShippingRates,
    ): StorefrontConfigPayload {
        val existingSnapshot = engine.getStorefrontConfigSnapshot()
        val preservedMinimumBundleValue = engine.getMinimumBundleValue()
        val preservedEmailTemplates = existingSnapshot?.emailTemplates ?: engine.loadEmailTemplatesConfig()

        return StorefrontConfigPayload(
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
                ukRate = rates.uk,
                europeRate = rates.europe,
                restOfWorldRate = rates.row,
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
    }

    private fun persistCmsSettingsLocally(
        state: StorefrontCmsUiState,
        rates: DerivedShippingRates,
        payload: StorefrontConfigPayload,
    ) {
        engine.runSettingsTransaction {
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, state.storeName)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE, state.tagline)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL, state.publicUrl)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_THEME, state.themePreset)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_ACCENT, state.accentColorHex)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH, state.logoImageHash)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH, state.heroBannerImageHash)
            engine.setShippingRateOptions(state.shippingRateOptions)
            engine.setSetting(BackofficeSettingKeys.SHIPPING_RATE_UK, org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(rates.uk))
            engine.setSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE, org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(rates.europe))
            engine.setSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW, org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(rates.row))
            engine.setSetting(BackofficeSettingKeys.SHIPPING_RESTRICTED_NOTICE, state.restrictedDestinationNotice)
            engine.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_STRIPE, state.enableStripe.toString())
            engine.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_PAYPAL, state.enablePaypal.toString())
            engine.setSetting(BackofficeSettingKeys.PAYMENT_ENABLE_INVOICE, state.enableInvoice.toString())
            engine.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_ENV, state.paypalEnvironment)
            engine.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_CLIENT_ID, state.paypalClientId)
            engine.setSetting(BackofficeSettingKeys.PAYMENT_PAYPAL_SECRET, state.paypalClientSecret)
            engine.setSetting(BackofficeSettingKeys.PAYMENT_STRIPE_PUB, state.stripePublishableKey)
            engine.setSetting(BackofficeSettingKeys.PAYMENT_STRIPE_SEC, state.stripeSecretKey)

            engine.setSetting(BackofficeSettingKeys.SMTP_HOST, state.smtpHost.trim())
            engine.setSetting(BackofficeSettingKeys.SMTP_PORT, state.smtpPort.replace("'", "").replace("\"", "").trim())
            engine.setSetting(BackofficeSettingKeys.SMTP_SECURE, state.smtpSecure.toString())
            engine.setSetting(BackofficeSettingKeys.SMTP_USER, state.smtpUser.trim())
            engine.setSetting(BackofficeSettingKeys.SMTP_PASS, state.smtpPass)
            engine.setSetting(BackofficeSettingKeys.SMTP_FROM, state.smtpFrom.trim())
            engine.saveStorefrontConfigSnapshot(payload)
        }
    }

    private suspend fun publishConfigToRemote(payload: StorefrontConfigPayload): Result<Unit> {
        val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
        val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
        return if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank()) {
            val res = engine.updateStorefrontConfig(baseUrl, token, payload)
            if (res.isSuccess) {
                engine.setStorefrontConfigDirty(false)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        feedbackMessage = "Storefront configuration & Price Bands published successfully!",
                        isError = false,
                    )
                }
                Result.success(Unit)
            } else {
                engine.setStorefrontConfigDirty(true)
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
            engine.setStorefrontConfigDirty(true)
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

            val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
            val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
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

            val result = engine.sendTestEmail(baseUrl, token, to)
            if (result.isSuccess) {
                _uiState.update {
                    it.copy(
                        isSendingTestEmail = false,
                        testEmailFeedback = result.getOrThrow(),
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

    suspend fun loadPreviewImageBytes(pathOrUrl: String): ByteArray? =
        mediaCoordinator.loadPreviewImageBytes(pathOrUrl)

    fun uploadAndInsertMarkdownImage(
        filePath: String,
        caption: String = "",
        floatRight: Boolean = true,
    ) = mediaCoordinator.uploadAndInsertMarkdownImage(
        filePath = filePath,
        caption = caption,
        floatRight = floatRight,
    )

    fun uploadBrandingImage(
        filePath: String,
        isHeroBanner: Boolean,
    ) = mediaCoordinator.uploadBrandingImage(
        filePath = filePath,
        isHeroBanner = isHeroBanner,
    )

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
