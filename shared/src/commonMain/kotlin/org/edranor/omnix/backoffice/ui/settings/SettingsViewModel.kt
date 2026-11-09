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

package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.EbayAdapterConfig
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File

enum class AuditIssueType {
    ORPHAN_LISTING,
    PRICE_DRIFT,
    GHOST_HOLD,
}

data class AuditIssue(
    val issueType: AuditIssueType,
    val storefrontListingId: String,
    val inventoryItemId: String?,
    val sku: String?,
    val title: String,
    val remotePrice: Double?,
    val localPrice: Double?,
    val remoteStatus: String,
    val description: String,
)

data class SettingsUiState(
    val isDaemonRunning: Boolean = true,
    val isAutostartSupported: Boolean = false,
    val isAutostartEnabled: Boolean = false,
    val autostartCommand: String? = null,
    val warehouseDbPath: String = "~/.local/share/omnix/warehouse.db",
    val isWarehouseConnected: Boolean = true,
    val connectedDatabases: List<String> = emptyList(),
    val storefrontUrl: String = "https://storefront.example.com",
    val storefrontToken: String = "",
    val syncIntervalSeconds: Int = 30,
    val connectionStatus: String = "IDLE", // IDLE, TESTING, ONLINE, ERROR
    val connectionError: String? = null,
    val isAuditing: Boolean = false,
    val auditIssues: List<AuditIssue> = emptyList(),
    val allowZeroPriceItems: Boolean = false,
    val minEbayItemValue: Double = 2.50,
    val minimumBundleValue: Double = 5.00,
    val isResettingStorefront: Boolean = false,
    val adapterCapabilities: List<StoreCapabilities> = emptyList(),
    val ebayConfig: EbayAdapterConfig = EbayAdapterConfig(),
    val isSavingEbay: Boolean = false,
    val ebayVerifyStatus: String = "IDLE", // IDLE, VERIFYING, VERIFIED, ERROR
    val ebayVerifyMessage: String? = null,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
    val availablePrinters: List<String> = emptyList(),
    val documentPrinter: String = "SYSTEM_DEFAULT",
    val labelPrinter: String = "SYSTEM_DEFAULT",
    val printOutputMode: String = "VIEWER", // "VIEWER" (Preview in PDF App) or "DIRECT" (Direct spooling)
    val isTestingPrinter: Boolean = false,
    // Shipping Label Template
    val shippingLabelReturnEnabled: Boolean = true,
    val shippingLabelReturnName: String = "Sample Coin Shop",
    val shippingLabelReturnAddress: String = "14 Sample Street, Sample Lane\nExample Town, Suffolk, EX1 1AA\nUnited Kingdom",
    val shippingLabelFooterNote: String = "FRAGILE — PLEASE DO NOT BEND",
    val shippingLabelPrintOrderRef: Boolean = true,
    // Packing Slip Template
    val packingSlipHeader: String = "Sample Coin Shop",
    val packingSlipTagline: String = "Affordable Coins and More",
    val packingSlipInstructions: String = "Cheques and postal orders should be made payable to S. Seller. Please quote order reference on the reverse.",
    val packingSlipFooterNote: String = "Thank you for collecting with us! 14-day no-quibble return privilege on original holders.",
    val packingSlipRemittanceForHoldsOnly: Boolean = true,
    val packingSlipShowTax: Boolean = false,
    // Email Templates
    val emailDispatchedSubject: String = "{storeName} — Order {orderNumber} Dispatched",
    val emailDispatchedBody: String = "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!",
    val emailInvoiceSubject: String = "{storeName} — Invoice Order Received ({orderNumber})",
    val emailInvoiceBody: String = "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}",
    val emailPaymentSubject: String = "{storeName} — Payment Confirmed for Order {orderNumber}",
    val emailPaymentBody: String = "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}",
    val emailEnquirySubject: String = "Re: [{sku}] {itemTitle}",
    val emailEnquiryBody: String = "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}",
    val isImportingArchive: Boolean = false,
    val drupalArchivePath: String = "/home/example/IdeaProjects/omnix-storefront/drupal_archive.json",
    // Plugins (Shipping & Tax)
    val plugins: List<PluginStateDto> = emptyList(),
    val isLoadingPlugins: Boolean = false,
    val isSavingPlugin: Boolean = false,
)

class SettingsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val autostartController: BackgroundServiceController? = null,
    private val documentPrinter: DocumentPrinter? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadSettings()
    }

    fun refreshLocalStatus() {
        scope.launch {
            val daemonPaused = repository.getSetting("sync_daemon_paused")?.trim()?.toBooleanStrictOrNull() ?: false
            val isWhAvailable = try { warehouseGateway.isAvailable() } catch (_: Exception) { false }
            val dbNames = if (isWhAvailable) {
                try { warehouseGateway.getResolvedDatabaseNames() } catch (_: Exception) { emptyList() }
            } else emptyList()
            _uiState.update {
                it.copy(
                    isDaemonRunning = !daemonPaused,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                )
            }
        }
    }

    fun loadSettings() {
        scope.launch {
            val url = repository.getSetting("storefront_url") ?: "https://storefront.example.com"
            val token = repository.getSetting("storefront_token") ?: ""
            val interval = repository.getSetting("storefront_sync_interval")?.trim('\'', '"', ' ')?.toIntOrNull() ?: 30
            val savedPath = repository.getSetting("warehouse_db_path")
            val resolved = warehouseGateway.getResolvedDatabasePath()
            val dbPath = savedPath?.takeIf { it.isNotBlank() } ?: resolved ?: "~/.local/share/omnix/omnix.db"

            warehouseGateway.setDatabasePath(dbPath)
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = if (isWhAvailable) warehouseGateway.getResolvedDatabaseNames() else emptyList()

            val autostartSupported = autostartController?.isAutostartSupported ?: false
            val autostartEnabled = autostartController?.isAutostartEnabled() ?: false
            val command = autostartController?.getAutostartCommand()
            val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false
            val minEbayVal = repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: 2.50
            val minBundleVal = repository.getSetting("minimum_bundle_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: 5.00
            val daemonPaused = repository.getSetting("sync_daemon_paused")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false

            val detectedPrinters = documentPrinter?.getAvailablePrinters() ?: emptyList()
            val savedDocPrinter = repository.getSetting("printer_document") ?: "SYSTEM_DEFAULT"
            val savedLabelPrinter = repository.getSetting("printer_label") ?: "SYSTEM_DEFAULT"
            val savedOutputMode = repository.getSetting("print_output_mode") ?: "VIEWER"

            val returnEnabled = repository.getSetting("shipping_label_return_enabled")?.toBooleanStrictOrNull() ?: true
            val returnName = repository.getSetting("shipping_label_return_name")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("storefront_name") ?: "Sample Coin Shop"
            val returnAddr = repository.getSetting("shipping_label_return_address")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("seller_postal_address") ?: "14 Sample Street, Sample Lane\nExample Town, Suffolk, EX1 1AA\nUnited Kingdom"
            val labelFooter = repository.getSetting("shipping_label_footer_note") ?: "FRAGILE — PLEASE DO NOT BEND"
            val printRef = repository.getSetting("shipping_label_print_order_ref")?.toBooleanStrictOrNull() ?: true

            val slipHdr = repository.getSetting("packing_slip_header")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("storefront_name") ?: "Sample Coin Shop"
            val slipTag = repository.getSetting("packing_slip_tagline")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("storefront_tagline") ?: "Affordable Coins and More"
            val slipInstr = repository.getSetting("packing_slip_instructions")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("seller_payment_instructions")
                ?: "Cheques and postal orders should be made payable to S. Seller. Please quote order reference on the reverse."
            val slipFoot = repository.getSetting("packing_slip_footer_note")
                ?: "Thank you for collecting with us! 14-day no-quibble return privilege on original holders."
            val remitHoldsOnly = repository.getSetting("packing_slip_remittance_holds_only")?.toBooleanStrictOrNull() ?: true
            val showTaxOnSlip = repository.getSetting("packing_slip_show_tax")?.toBooleanStrictOrNull() ?: false

            val emDispSub = repository.getSetting("template_email_dispatched_subject") ?: "{storeName} — Order {orderNumber} Dispatched"
            val emDispBody = repository.getSetting("template_email_dispatched_body")
                ?: "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!"
            val emInvSub = repository.getSetting("template_email_invoice_subject") ?: "{storeName} — Invoice Order Received ({orderNumber})"
            val emInvBody = repository.getSetting("template_email_invoice_body")
                ?: "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}"
            val emPaySub = repository.getSetting("template_email_payment_subject") ?: "{storeName} — Payment Confirmed for Order {orderNumber}"
            val emPayBody = repository.getSetting("template_email_payment_body")
                ?: "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}"
            val emEnqSub = repository.getSetting("template_email_enquiry_subject") ?: "Re: [{sku}] {itemTitle}"
            val emEnqBody = repository.getSetting("template_email_enquiry_body")
                ?: "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}"

            val localEbayConfig = loadLocalEbayConfig()

            _uiState.update {
                it.copy(
                    storefrontUrl = url,
                    storefrontToken = token,
                    syncIntervalSeconds = interval,
                    warehouseDbPath = dbPath,
                    isDaemonRunning = !daemonPaused,
                    isAutostartSupported = autostartSupported,
                    isAutostartEnabled = autostartEnabled,
                    autostartCommand = command,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    allowZeroPriceItems = allowZeroPrice,
                    minEbayItemValue = minEbayVal,
                    minimumBundleValue = minBundleVal,
                    ebayConfig = localEbayConfig,
                    availablePrinters = detectedPrinters,
                    documentPrinter = savedDocPrinter,
                    labelPrinter = savedLabelPrinter,
                    printOutputMode = savedOutputMode,
                    shippingLabelReturnEnabled = returnEnabled,
                    shippingLabelReturnName = returnName,
                    shippingLabelReturnAddress = returnAddr,
                    shippingLabelFooterNote = labelFooter,
                    shippingLabelPrintOrderRef = printRef,
                    packingSlipHeader = slipHdr,
                    packingSlipTagline = slipTag,
                    packingSlipInstructions = slipInstr,
                    packingSlipFooterNote = slipFoot,
                    packingSlipRemittanceForHoldsOnly = remitHoldsOnly,
                    packingSlipShowTax = showTaxOnSlip,
                    emailDispatchedSubject = emDispSub,
                    emailDispatchedBody = emDispBody,
                    emailInvoiceSubject = emInvSub,
                    emailInvoiceBody = emInvBody,
                    emailPaymentSubject = emPaySub,
                    emailPaymentBody = emPayBody,
                    emailEnquirySubject = emEnqSub,
                    emailEnquiryBody = emEnqBody,
                )
            }

            if (url.isNotBlank() && token.isNotBlank()) {
                val capsRes = apiClient.getCapabilities(url, token)
                val remoteEbayRes = apiClient.getEbayConfig(url, token)
                val pluginsRes = apiClient.getPlugins(url, token)
                val hasLocalEnabledPref = repository.getSetting("ebay_enabled") != null
                _uiState.update { current ->
                    val mergedEbay = if (remoteEbayRes.isSuccess) {
                        val rem = remoteEbayRes.getOrThrow()
                        rem.copy(
                            enabled = if (hasLocalEnabledPref) current.ebayConfig.enabled else (rem.enabled && rem.refreshToken.isNotBlank()),
                            clientSecret = rem.clientSecret.ifBlank { current.ebayConfig.clientSecret },
                            refreshToken = rem.refreshToken.ifBlank { current.ebayConfig.refreshToken },
                        )
                    } else current.ebayConfig
                    current.copy(
                        adapterCapabilities = capsRes.getOrNull() ?: current.adapterCapabilities,
                        ebayConfig = mergedEbay,
                        plugins = pluginsRes.getOrNull() ?: current.plugins,
                    )
                }
            }
        }
    }

    fun toggleEbayEnabled(enabled: Boolean, onChanged: (() -> Unit)? = null) {
        scope.launch {
            repository.setSetting("ebay_enabled", enabled.toString())
            _uiState.update { current ->
                current.copy(
                    ebayConfig = current.ebayConfig.copy(enabled = enabled),
                )
            }
            onChanged?.invoke()
        }
    }

    private fun loadLocalEbayConfig(): EbayAdapterConfig {
        return EbayAdapterConfig(
            enabled = repository.getSetting("ebay_enabled")?.toBooleanStrictOrNull() ?: false,
            environment = repository.getSetting("ebay_environment")?.takeIf { it.isNotBlank() } ?: "SANDBOX",
            marketplaceId = repository.getSetting("ebay_marketplace_id")?.takeIf { it.isNotBlank() } ?: "EBAY_GB",
            clientId = repository.getSetting("ebay_client_id") ?: "",
            devId = repository.getSetting("ebay_dev_id") ?: "",
            clientSecret = repository.getSetting("ebay_client_secret") ?: "",
            ruName = repository.getSetting("ebay_ru_name") ?: "",
            refreshToken = repository.getSetting("ebay_refresh_token") ?: "",
            merchantLocationKey = repository.getSetting("ebay_merchant_location_key")?.takeIf { it.isNotBlank() } ?: "DEFAULT_UK",
            fulfillmentPolicyId = repository.getSetting("ebay_fulfillment_policy_id") ?: "",
            paymentPolicyId = repository.getSetting("ebay_payment_policy_id") ?: "",
            returnPolicyId = repository.getSetting("ebay_return_policy_id") ?: "",
        )
    }

    private fun saveLocalEbayConfig(config: EbayAdapterConfig) {
        repository.setSetting("ebay_enabled", config.enabled.toString())
        repository.setSetting("ebay_environment", config.environment.trim())
        repository.setSetting("ebay_marketplace_id", config.marketplaceId.trim())
        repository.setSetting("ebay_client_id", config.clientId.trim())
        repository.setSetting("ebay_dev_id", config.devId.trim())
        repository.setSetting("ebay_client_secret", config.clientSecret.trim())
        repository.setSetting("ebay_ru_name", config.ruName.trim())
        repository.setSetting("ebay_refresh_token", config.refreshToken.trim())
        repository.setSetting("ebay_merchant_location_key", config.merchantLocationKey.trim())
        repository.setSetting("ebay_fulfillment_policy_id", config.fulfillmentPolicyId.trim())
        repository.setSetting("ebay_payment_policy_id", config.paymentPolicyId.trim())
        repository.setSetting("ebay_return_policy_id", config.returnPolicyId.trim())
    }

    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        outputMode: String,
    ) {
        scope.launch {
            repository.setSetting("printer_document", documentPrinter)
            repository.setSetting("printer_label", labelPrinter)
            repository.setSetting("print_output_mode", outputMode)
            _uiState.update {
                it.copy(
                    documentPrinter = documentPrinter,
                    labelPrinter = labelPrinter,
                    printOutputMode = outputMode,
                    feedbackMessage = "Printer configuration saved successfully.",
                    isError = false,
                )
            }
        }
    }

    fun testPrint(printerName: String, isLabel: Boolean) {
        scope.launch {
            _uiState.update { it.copy(isTestingPrinter = true) }
            val ok = documentPrinter?.printTestPage(printerName = printerName, labelMode = isLabel) ?: false
            _uiState.update {
                it.copy(
                    isTestingPrinter = false,
                    feedbackMessage = if (ok) {
                        "Test ${if (isLabel) "label" else "document"} pattern successfully generated for '$printerName'."
                    } else {
                        "Could not generate or send test print to '$printerName'."
                    },
                    isError = !ok,
                )
            }
        }
    }

    fun saveTemplateSettings(
        shippingLabelReturnEnabled: Boolean,
        shippingLabelReturnName: String,
        shippingLabelReturnAddress: String,
        shippingLabelFooterNote: String,
        shippingLabelPrintOrderRef: Boolean,
        packingSlipHeader: String,
        packingSlipTagline: String,
        packingSlipInstructions: String,
        packingSlipFooterNote: String,
        packingSlipRemittanceForHoldsOnly: Boolean,
        packingSlipShowTax: Boolean = false,
        emailDispatchedSubject: String,
        emailDispatchedBody: String,
        emailInvoiceSubject: String,
        emailInvoiceBody: String,
        emailPaymentSubject: String,
        emailPaymentBody: String,
        emailEnquirySubject: String,
        emailEnquiryBody: String,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            repository.setSetting("shipping_label_return_enabled", shippingLabelReturnEnabled.toString())
            repository.setSetting("shipping_label_return_name", shippingLabelReturnName.trim())
            repository.setSetting("shipping_label_return_address", shippingLabelReturnAddress.trim())
            repository.setSetting("shipping_label_footer_note", shippingLabelFooterNote.trim())
            repository.setSetting("shipping_label_print_order_ref", shippingLabelPrintOrderRef.toString())

            repository.setSetting("packing_slip_header", packingSlipHeader.trim())
            repository.setSetting("packing_slip_tagline", packingSlipTagline.trim())
            repository.setSetting("packing_slip_instructions", packingSlipInstructions.trim())
            repository.setSetting("packing_slip_footer_note", packingSlipFooterNote.trim())
            repository.setSetting("packing_slip_remittance_holds_only", packingSlipRemittanceForHoldsOnly.toString())
            repository.setSetting("packing_slip_show_tax", packingSlipShowTax.toString())

            if (shippingLabelReturnAddress.isNotBlank()) {
                repository.setSetting("seller_postal_address", shippingLabelReturnAddress.trim())
            }
            if (packingSlipInstructions.isNotBlank()) {
                repository.setSetting("seller_payment_instructions", packingSlipInstructions.trim())
            }

            repository.setSetting("template_email_dispatched_subject", emailDispatchedSubject.trim())
            repository.setSetting("template_email_dispatched_body", emailDispatchedBody)
            repository.setSetting("template_email_invoice_subject", emailInvoiceSubject.trim())
            repository.setSetting("template_email_invoice_body", emailInvoiceBody)
            repository.setSetting("template_email_payment_subject", emailPaymentSubject.trim())
            repository.setSetting("template_email_payment_body", emailPaymentBody)
            repository.setSetting("template_email_enquiry_subject", emailEnquirySubject.trim())
            repository.setSetting("template_email_enquiry_body", emailEnquiryBody)

            val sfUrl = _uiState.value.storefrontUrl
            val sfToken = _uiState.value.storefrontToken
            if (sfUrl.isNotBlank() && sfToken.isNotBlank()) {
                try {
                    val cfgRes = apiClient.getStorefrontConfig(sfUrl, sfToken)
                    if (cfgRes.isSuccess) {
                        val current = cfgRes.getOrThrow()
                        val updated = current.copy(
                            emailTemplates = EmailTemplatesConfig(
                                dispatchedSubject = emailDispatchedSubject.trim(),
                                dispatchedBody = emailDispatchedBody,
                                invoiceSubject = emailInvoiceSubject.trim(),
                                invoiceBody = emailInvoiceBody,
                                paymentSubject = emailPaymentSubject.trim(),
                                paymentBody = emailPaymentBody,
                                enquiryReplySubject = emailEnquirySubject.trim(),
                                enquiryReplyBody = emailEnquiryBody,
                            ),
                        )
                        apiClient.updateStorefrontConfig(sfUrl, sfToken, updated)
                    }
                } catch (_: Exception) {}
            }

            _uiState.update {
                it.copy(
                    shippingLabelReturnEnabled = shippingLabelReturnEnabled,
                    shippingLabelReturnName = shippingLabelReturnName.trim(),
                    shippingLabelReturnAddress = shippingLabelReturnAddress.trim(),
                    shippingLabelFooterNote = shippingLabelFooterNote.trim(),
                    shippingLabelPrintOrderRef = shippingLabelPrintOrderRef,
                    packingSlipHeader = packingSlipHeader.trim(),
                    packingSlipTagline = packingSlipTagline.trim(),
                    packingSlipInstructions = packingSlipInstructions.trim(),
                    packingSlipFooterNote = packingSlipFooterNote.trim(),
                    packingSlipRemittanceForHoldsOnly = packingSlipRemittanceForHoldsOnly,
                    packingSlipShowTax = packingSlipShowTax,
                    emailDispatchedSubject = emailDispatchedSubject.trim(),
                    emailDispatchedBody = emailDispatchedBody,
                    emailInvoiceSubject = emailInvoiceSubject.trim(),
                    emailInvoiceBody = emailInvoiceBody,
                    emailPaymentSubject = emailPaymentSubject.trim(),
                    emailPaymentBody = emailPaymentBody,
                    emailEnquirySubject = emailEnquirySubject.trim(),
                    emailEnquiryBody = emailEnquiryBody,
                    feedbackMessage = "Templates saved and updated successfully.",
                    isError = false,
                )
            }
            onSaved?.invoke()
        }
    }

    fun loadPlugins() {
        scope.launch {
            val url = repository.getSetting("storefront_url") ?: ""
            val token = repository.getSetting("storefront_token") ?: ""
            if (url.isNotBlank() && token.isNotBlank()) {
                _uiState.update { it.copy(isLoadingPlugins = true) }
                val pluginsRes = apiClient.getPlugins(url, token)
                _uiState.update {
                    it.copy(
                        isLoadingPlugins = false,
                        plugins = pluginsRes.getOrNull() ?: it.plugins,
                    )
                }
            }
        }
    }

    fun activatePlugin(pluginId: String) {
        scope.launch {
            val url = repository.getSetting("storefront_url") ?: ""
            val token = repository.getSetting("storefront_token") ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            _uiState.update { it.copy(isSavingPlugin = true) }
            val res = apiClient.updatePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    isEnabled = true,
                    isDefault = true,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = apiClient.getPlugins(url, token)
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = pluginsRes.getOrNull() ?: it.plugins,
                        feedbackMessage = "Active plugin switched to ${res.getOrNull()?.name ?: pluginId}.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        feedbackMessage = "Failed to switch plugin: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun updatePluginConfiguration(
        pluginId: String,
        config: kotlinx.serialization.json.JsonObject,
    ) {
        scope.launch {
            val url = repository.getSetting("storefront_url") ?: ""
            val token = repository.getSetting("storefront_token") ?: ""
            if (url.isBlank() || token.isBlank()) return@launch

            _uiState.update { it.copy(isSavingPlugin = true) }
            val res = apiClient.updatePlugin(
                baseUrl = url,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = pluginId,
                    config = config,
                ),
            )
            if (res.isSuccess) {
                val pluginsRes = apiClient.getPlugins(url, token)
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = pluginsRes.getOrNull() ?: it.plugins,
                        feedbackMessage = "Saved configuration for ${res.getOrNull()?.name ?: pluginId}.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        feedbackMessage = "Failed to save plugin configuration: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun resetTemplatesToDefaults(onReset: (() -> Unit)? = null) {
        saveTemplateSettings(
            shippingLabelReturnEnabled = true,
            shippingLabelReturnName = "Sample Coin Shop",
            shippingLabelReturnAddress = "14 Sample Street, Sample Lane\nExample Town, Suffolk, EX1 1AA\nUnited Kingdom",
            shippingLabelFooterNote = "FRAGILE — PLEASE DO NOT BEND",
            shippingLabelPrintOrderRef = true,
            packingSlipHeader = "Sample Coin Shop",
            packingSlipTagline = "Affordable Coins and More",
            packingSlipInstructions = "Cheques and postal orders should be made payable to S. Seller. Please quote order reference on the reverse.",
            packingSlipFooterNote = "Thank you for collecting with us! 14-day no-quibble return privilege on original holders.",
            packingSlipRemittanceForHoldsOnly = true,
            packingSlipShowTax = false,
            emailDispatchedSubject = "{storeName} — Order {orderNumber} Dispatched",
            emailDispatchedBody = "Hello {customerName},\n\nGreat news! Your order {orderNumber} has been dispatched via {shippingMethod}.{trackingInfo}\n\nThank you for collecting with {storeName}!",
            emailInvoiceSubject = "{storeName} — Invoice Order Received ({orderNumber})",
            emailInvoiceBody = "Hello {customerName},\n\nThank you for your order {orderNumber} ({itemCount} item(s), Total: £{totalAmount}).\n\nYour items are reserved while we prepare and send your invoice.\n\nBest regards,\n{storeName}",
            emailPaymentSubject = "{storeName} — Payment Confirmed for Order {orderNumber}",
            emailPaymentBody = "Hello {customerName},\n\nWe have received your {paymentMethod} payment of £{totalAmount} for Order {orderNumber}.\n\nYour items are now being prepared for dispatch to:\n{shippingAddress}\n\nBest regards,\n{storeName}",
            emailEnquirySubject = "Re: [{sku}] {itemTitle}",
            emailEnquiryBody = "Hello {customerName},\n\nThank you for contacting {storeName} regarding {itemTitle} ({sku}).\n\n\n\nBest regards,\n{storeName}",
            onSaved = onReset,
        )
    }

    fun printSamplePackingSlip() {
        scope.launch {
            val sampleData = OrderSlipData(
                storeName = _uiState.value.packingSlipHeader,
                storeTagline = _uiState.value.packingSlipTagline,
                sellerPostalAddress = _uiState.value.shippingLabelReturnAddress,
                sellerPaymentInstructions = _uiState.value.packingSlipInstructions,
                packingSlipFooterNote = _uiState.value.packingSlipFooterNote,
                returnAddressEnabled = _uiState.value.shippingLabelReturnEnabled,
                shippingLabelFooterNote = _uiState.value.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = _uiState.value.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = _uiState.value.packingSlipRemittanceForHoldsOnly,
                showTaxOnSlip = _uiState.value.packingSlipShowTax,
                reservationId = "res_sample_001",
                date = "2026-11-08",
                sku = "COIN-1001",
                specimenTitle = "Great Britain 1902 Edward VII Crown",
                agreedPrice = 45.00,
                postageAmount = 2.95,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerEmail = "arthur.pendelton@example.co.uk",
                buyerPostalAddress = "Arthur Pendelton\n42 High Street\nWinchester, Hampshire\nSO23 9BL\nUnited Kingdom",
                paymentMethod = "CHEQUE",
                paymentReference = "ORD-2026-0001",
                holdExpiresAt = "2026-11-22",
                lineItems = listOf(
                    OrderSlipLineItem("COIN-1001", "Great Britain 1902 Edward VII Crown", 45.00),
                    OrderSlipLineItem("COIN-1045", "Canada 1967 Centennial Silver Dollar (Goose)", 18.50),
                ),
                orderRef = "ORD-2026-0001",
                isPaid = false,
                deliveryMethod = "Royal Mail Signed For (UK only)",
            )
            val printerSetting = _uiState.value.documentPrinter
            val isDirect = _uiState.value.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printDocumentPdf(sampleData, printerSetting, isDirect)
        }
    }

    fun printSampleShippingLabel() {
        scope.launch {
            val sampleData = OrderSlipData(
                storeName = _uiState.value.shippingLabelReturnName,
                storeTagline = _uiState.value.packingSlipTagline,
                sellerPostalAddress = _uiState.value.shippingLabelReturnAddress,
                sellerPaymentInstructions = _uiState.value.packingSlipInstructions,
                packingSlipFooterNote = _uiState.value.packingSlipFooterNote,
                returnAddressEnabled = _uiState.value.shippingLabelReturnEnabled,
                shippingLabelFooterNote = _uiState.value.shippingLabelFooterNote,
                shippingLabelPrintOrderRef = _uiState.value.shippingLabelPrintOrderRef,
                packingSlipRemittanceForHoldsOnly = _uiState.value.packingSlipRemittanceForHoldsOnly,
                reservationId = "res_sample_001",
                date = "2026-11-08",
                sku = "COIN-1001",
                specimenTitle = "Great Britain 1902 Edward VII Crown",
                agreedPrice = 45.00,
                postageAmount = 2.95,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerEmail = "arthur.pendelton@example.co.uk",
                buyerPostalAddress = "Arthur Pendelton\n42 High Street\nWinchester, Hampshire\nSO23 9BL\nUnited Kingdom",
                paymentMethod = "PAYPAL",
                paymentReference = "ORD-2026-0001",
                holdExpiresAt = "2026-11-22",
                lineItems = listOf(
                    OrderSlipLineItem("COIN-1001", "Great Britain 1902 Edward VII Crown", 45.00),
                    OrderSlipLineItem("COIN-1045", "Canada 1967 Centennial Silver Dollar (Goose)", 18.50),
                ),
                orderRef = "ORD-2026-0001",
                isPaid = true,
                deliveryMethod = "Royal Mail 1st Class (UK only)",
            )
            val printerSetting = _uiState.value.labelPrinter
            val isDirect = _uiState.value.printOutputMode.uppercase() == "DIRECT"
            documentPrinter?.printShippingLabel(sampleData, printerSetting, isDirect)
        }
    }

    fun refreshAdapterCapabilities() {
        scope.launch {
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront Base URL and Bearer Token first to query adapter capabilities.",
                        isError = true,
                    )
                }
                return@launch
            }
            val capsRes = apiClient.getCapabilities(url, token)
            if (capsRes.isSuccess) {
                val caps = capsRes.getOrThrow()
                _uiState.update {
                    it.copy(
                        adapterCapabilities = caps,
                        feedbackMessage = "Refreshed capabilities from Storefront (${caps.size} adapters reported).",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Could not query Storefront capabilities: ${capsRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun saveEbayConfig(config: EbayAdapterConfig, onSaved: (() -> Unit)? = null) {
        scope.launch {
            val cleaned = config.copy(
                environment = config.environment.trim().uppercase().ifBlank { "SANDBOX" },
                marketplaceId = config.marketplaceId.trim().uppercase().ifBlank { "EBAY_GB" },
                clientId = config.clientId.trim(),
                devId = config.devId.trim(),
                clientSecret = config.clientSecret.trim(),
                ruName = config.ruName.trim(),
                refreshToken = config.refreshToken.trim(),
                merchantLocationKey = config.merchantLocationKey.trim().ifBlank { "DEFAULT_UK" },
                fulfillmentPolicyId = config.fulfillmentPolicyId.trim(),
                paymentPolicyId = config.paymentPolicyId.trim(),
                returnPolicyId = config.returnPolicyId.trim(),
            )
            _uiState.update { it.copy(isSavingEbay = true, ebayConfig = cleaned) }
            saveLocalEbayConfig(cleaned)

            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        isSavingEbay = false,
                        feedbackMessage = "eBay configuration saved locally. Connect Storefront Cloud to push adapter credentials.",
                        isError = false,
                    )
                }
                onSaved?.invoke()
                return@launch
            }

            val pushRes = apiClient.updateEbayConfig(url, token, cleaned)
            val capsRes = apiClient.getCapabilities(url, token)
            if (pushRes.isSuccess) {
                _uiState.update {
                    it.copy(
                        isSavingEbay = false,
                        ebayConfig = cleaned,
                        adapterCapabilities = capsRes.getOrNull() ?: it.adapterCapabilities,
                        feedbackMessage = "eBay (${cleaned.environment}) configuration saved and pushed to Storefront.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSavingEbay = false,
                        ebayConfig = cleaned,
                        adapterCapabilities = capsRes.getOrNull() ?: it.adapterCapabilities,
                        feedbackMessage = "Saved locally, but Storefront push returned: ${pushRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
            onSaved?.invoke()
        }
    }

    fun verifyEbayConnection(config: EbayAdapterConfig) {
        scope.launch {
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        ebayVerifyStatus = "ERROR",
                        ebayVerifyMessage = "Storefront URL and Token are required.",
                        feedbackMessage = "Configure Storefront connection before verifying eBay adapter.",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    ebayVerifyStatus = "VERIFYING",
                    ebayVerifyMessage = "Storefront is testing eBay ${config.environment} credentials...",
                )
            }

            val res = apiClient.verifyEbayConfig(url, token, config)
            if (res.isSuccess) {
                val body = res.getOrThrow()
                if (body.ok) {
                    val sellerInfo = body.sellerUsername?.let { " (Seller: $it)" } ?: ""
                    val msg = body.message ?: "eBay ${body.environment ?: config.environment} connection verified$sellerInfo."
                    _uiState.update {
                        it.copy(
                            ebayVerifyStatus = "VERIFIED",
                            ebayVerifyMessage = msg,
                            feedbackMessage = msg,
                            isError = false,
                        )
                    }
                } else {
                    val err = body.message ?: "eBay verification rejected by Storefront."
                    _uiState.update {
                        it.copy(
                            ebayVerifyStatus = "ERROR",
                            ebayVerifyMessage = err,
                            feedbackMessage = "eBay verification failed: $err",
                            isError = true,
                        )
                    }
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown verification error"
                _uiState.update {
                    it.copy(
                        ebayVerifyStatus = "ERROR",
                        ebayVerifyMessage = err,
                        feedbackMessage = "eBay verification failed: $err",
                        isError = true,
                    )
                }
            }
        }
    }

    fun validateAndSetDbPath(newPath: String, onChanged: (() -> Unit)? = null) {
        scope.launch {
            warehouseGateway.setDatabasePath(newPath.trim())
            val available = warehouseGateway.isAvailable()
            val dbNames = if (available) warehouseGateway.getResolvedDatabaseNames() else emptyList()
            _uiState.update {
                it.copy(
                    warehouseDbPath = newPath.trim(),
                    isWarehouseConnected = available,
                    connectedDatabases = dbNames,
                    feedbackMessage = if (available) {
                        if (dbNames.isNotEmpty()) "Omnix Database connected (${dbNames.joinToString(", ")})."
                        else "Omnix Database connected successfully."
                    } else "Database file or directory not accessible at specified path.",
                    isError = !available,
                )
            }
            if (available) {
                repository.setSetting("warehouse_db_path", newPath.trim())
            }
            onChanged?.invoke()
        }
    }

    fun toggleAutostart(enabled: Boolean) {
        val success = autostartController?.setAutostartEnabled(enabled) ?: false
        if (success) {
            _uiState.update {
                it.copy(
                    isAutostartEnabled = enabled,
                    feedbackMessage = if (enabled) "Autostart at system login enabled." else "Autostart disabled.",
                    isError = false,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Failed to update system autostart configuration.",
                    isError = true,
                )
            }
        }
    }

    fun toggleDaemon(running: Boolean, onChanged: (() -> Unit)? = null) {
        repository.setSetting("sync_daemon_paused", (!running).toString())
        if (running) {
            orchestrator?.startSyncLoop(
                baseUrlProvider = { repository.getSetting("storefront_url") },
                tokenProvider = { repository.getSetting("storefront_token") },
                intervalMs = (_uiState.value.syncIntervalSeconds * 1000L),
            )
            _uiState.update { it.copy(isDaemonRunning = true, feedbackMessage = "Daemon sync engine started.") }
        } else {
            orchestrator?.stopSyncLoop()
            _uiState.update { it.copy(isDaemonRunning = false, feedbackMessage = "Daemon sync engine stopped.") }
        }
        onChanged?.invoke()
    }

    fun toggleAllowZeroPriceItems(allow: Boolean) {
        scope.launch {
            repository.setSetting("allow_zero_price_items", allow.toString())
            _uiState.update {
                it.copy(
                    allowZeroPriceItems = allow,
                    feedbackMessage = if (allow) "Zero-price listings permitted." else "Zero-price listings prohibited.",
                    isError = false,
                )
            }
        }
    }

    fun updateThresholdSettings(minEbayValue: Double, minBundleValue: Double) {
        scope.launch {
            val cleanEbay = minEbayValue.coerceAtLeast(0.0)
            val cleanBundle = minBundleValue.coerceAtLeast(0.0)
            repository.setSetting("min_ebay_item_value", cleanEbay.toString())
            repository.setSetting("minimum_bundle_value", cleanBundle.toString())
            _uiState.update {
                it.copy(
                    minEbayItemValue = cleanEbay,
                    minimumBundleValue = cleanBundle,
                )
            }
        }
    }

    fun saveConnectivitySettings(
        url: String,
        token: String,
        intervalSeconds: Int,
        dbPath: String,
        minEbayItemValue: Double = _uiState.value.minEbayItemValue,
        minimumBundleValue: Double = _uiState.value.minimumBundleValue,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            val previousUrl = repository.getSetting("storefront_url")?.trim()
            val cleanEbay = minEbayItemValue.coerceAtLeast(0.0)
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            repository.setSetting("storefront_url", cleanUrl)
            repository.setSetting("storefront_token", cleanToken)
            repository.setSetting("storefront_sync_interval", intervalSeconds.toString())
            repository.setSetting("warehouse_db_path", dbPath.trim())
            repository.setSetting("min_ebay_item_value", cleanEbay.toString())
            repository.setSetting("minimum_bundle_value", cleanBundle.toString())

            if (!previousUrl.isNullOrBlank() && !previousUrl.equals(cleanUrl, ignoreCase = true)) {
                repository.setSetting("storefront_sync_cursor", "")
                repository.setSetting("last_synced_storefront_url", "")
            }

            warehouseGateway.setDatabasePath(dbPath.trim())
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = if (isWhAvailable) warehouseGateway.getResolvedDatabaseNames() else emptyList()

            // Push minimumBundleValue to Storefront shippingRates if connected
            if (cleanUrl.isNotBlank() && cleanToken.isNotBlank()) {
                val sfConfigRes = apiClient.getStorefrontConfig(cleanUrl, cleanToken)
                if (sfConfigRes.isSuccess) {
                    val existingConfig = sfConfigRes.getOrThrow()
                    val currentShipping = existingConfig.shippingRates ?: ShippingRateConfig()
                    val updatedConfig = existingConfig.copy(
                        shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle),
                    )
                    apiClient.updateStorefrontConfig(cleanUrl, cleanToken, updatedConfig)
                }
            }

            // Restart orchestrator loop if daemon running (or run immediate reconcile if URL changed)
            if (_uiState.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { cleanUrl },
                    tokenProvider = { cleanToken },
                    intervalMs = (intervalSeconds * 1000L),
                )
            } else if (cleanUrl.isNotBlank() && cleanToken.isNotBlank()) {
                try {
                    orchestrator?.runSyncCycle(cleanUrl, cleanToken, reconcileCatalog = true)
                } catch (_: Exception) {}
            }

            _uiState.update {
                it.copy(
                    storefrontUrl = url.trim(),
                    storefrontToken = token.trim(),
                    syncIntervalSeconds = intervalSeconds,
                    warehouseDbPath = dbPath.trim(),
                    minEbayItemValue = cleanEbay,
                    minimumBundleValue = cleanBundle,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    feedbackMessage = "Settings saved successfully.",
                    isError = false,
                )
            }
            onSaved?.invoke()
        }
    }

    fun resetStorefrontAndBackoffice(onResetComplete: (() -> Unit)? = null) {
        scope.launch {
            // Stop the background sync loop and await any in-flight sync iteration before resetting
            repository.setSetting("sync_daemon_paused", "true")
            _uiState.update {
                it.copy(
                    isDaemonRunning = false,
                    isResettingStorefront = true,
                    feedbackMessage = "Stopping sync daemon, delisting Storefront & clearing BackOffice state...",
                )
            }
            orchestrator?.stopSyncLoopAndAwait()
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            var remoteCleared = 0
            if (url.isNotBlank() && token.isNotBlank()) {
                val purgeRes = apiClient.purgeAllListings(url, token, purge = true)
                if (purgeRes.isSuccess) {
                    remoteCleared = purgeRes.getOrDefault(0)
                }
            }
            repository.clearAllStorefrontRecords()
            val whCleared = warehouseGateway.clearAllStorefrontTracking()
            _uiState.update {
                it.copy(
                    isResettingStorefront = false,
                    auditIssues = emptyList(),
                    feedbackMessage = "Storefront reset complete: purged $remoteCleared remote listings and unlocked $whCleared Omnix database items. (Sync daemon paused until re-enabled.)",
                    isError = false,
                )
            }
            onResetComplete?.invoke()
        }
    }

    fun testStorefrontConnection() {
        scope.launch {
            _uiState.update { it.copy(connectionStatus = "TESTING", connectionError = null) }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            val res = apiClient.getHealth(url, token)
            if (res.isSuccess) {
                _uiState.update {
                    it.copy(
                        connectionStatus = "ONLINE",
                        connectionError = null,
                        feedbackMessage = "Connection verified: Storefront API is ONLINE and authenticated.",
                        isError = false,
                    )
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown connection error"
                _uiState.update {
                    it.copy(
                        connectionStatus = "ERROR",
                        connectionError = err,
                        feedbackMessage = "Connection test failed: $err",
                        isError = true,
                    )
                }
            }
        }
    }

    fun runDriftAudit() {
        scope.launch {
            _uiState.update { it.copy(isAuditing = true, auditIssues = emptyList()) }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            val res = apiClient.getListings(url, token, status = "all")
            if (res.isFailure) {
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Audit failed: Could not retrieve listings from storefront (${res.exceptionOrNull()?.message})",
                        isError = true,
                    )
                }
                return@launch
            }

            val remoteListings = res.getOrThrow()
            val issues = mutableListOf<AuditIssue>()

            for (remote in remoteListings) {
                val itemId = remote.inventoryItemId
                if (itemId.isNullOrBlank()) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.ORPHAN_LISTING,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = null,
                            sku = remote.sku,
                            title = remote.item?.title ?: "Unknown Listing",
                            remotePrice = remote.pricing?.askingPrice,
                            localPrice = null,
                            remoteStatus = remote.status,
                            description = "Listing on storefront is missing local inventoryItemId binding.",
                        ),
                    )
                    continue
                }

                // Check local warehouse
                val warehouseItem = warehouseGateway.getItemById(itemId)
                if (warehouseItem == null) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.ORPHAN_LISTING,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = itemId,
                            sku = remote.sku,
                            title = remote.item?.title ?: "Orphan Item",
                            remotePrice = remote.pricing?.askingPrice,
                            localPrice = null,
                            remoteStatus = remote.status,
                            description = "Remote listing exists for itemId '$itemId', but item is not found in Omnix DB.",
                        ),
                    )
                    continue
                }

                // Check price drift
                val remPrice = remote.pricing?.askingPrice
                val locPrice = warehouseItem.askingPrice
                if (remPrice != null && locPrice != null && kotlin.math.abs(remPrice - locPrice) > 0.01) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.PRICE_DRIFT,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = itemId,
                            sku = remote.sku ?: warehouseItem.sku,
                            title = warehouseItem.title,
                            remotePrice = remPrice,
                            localPrice = locPrice,
                            remoteStatus = remote.status,
                            description = "Price mismatch: Remote £%.2f vs Local £%.2f".format(remPrice, locPrice),
                        ),
                    )
                }

                // Check Ghost Holds
                if (remote.status.equals("RESERVED", ignoreCase = true)) {
                    val activeReservation = repository.getReservationForInventoryItem(itemId)
                    if (activeReservation == null || activeReservation.status != "PENDING_PAYMENT") {
                        issues.add(
                            AuditIssue(
                                issueType = AuditIssueType.GHOST_HOLD,
                                storefrontListingId = remote.storefrontListingId,
                                inventoryItemId = itemId,
                                sku = remote.sku ?: warehouseItem.sku,
                                title = warehouseItem.title,
                                remotePrice = remPrice,
                                localPrice = locPrice,
                                remoteStatus = remote.status,
                                description = "Item marked ON HOLD on storefront without an active backoffice hold.",
                            ),
                        )
                    }
                }
            }

            _uiState.update {
                it.copy(
                    isAuditing = false,
                    auditIssues = issues,
                    feedbackMessage = "Audit complete. Found ${issues.size} integrity issues.",
                    isError = false,
                )
            }
        }
    }

    fun reconcileCatalog() {
        if (orchestrator == null) return
        scope.launch {
            _uiState.update { it.copy(isAuditing = true, feedbackMessage = "Reconciling catalog with Storefront & Omnix DB...") }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            val result = orchestrator.reconcileCatalog(url, token)
            if (result.isSuccess) {
                val count = result.getOrThrow()
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Catalog reconciliation complete: $count listings synchronized.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Reconciliation failed: ${result.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun resolveAuditIssue(issue: AuditIssue, action: String) {
        scope.launch {
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            when (action) {
                "RE_SYNC_PRICE" -> {
                    if (issue.localPrice != null && issue.inventoryItemId != null) {
                        val payload = ListingPayload(
                            inventoryItemId = issue.inventoryItemId,
                            targetChannel = "DIRECT",
                            pricing = ListingPricing(askingPrice = issue.localPrice),
                            item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                            sku = issue.sku ?: "SKU",
                            storefrontListingId = issue.storefrontListingId,
                            status = issue.remoteStatus,
                        )
                        val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                        if (res.isSuccess) {
                            _uiState.update { current ->
                                current.copy(
                                    auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                    feedbackMessage = "Price re-synced to £%.2f for ${issue.title}.".format(issue.localPrice),
                                )
                            }
                        }
                    }
                }
                "FORCE_TAKEDOWN" -> {
                    val payload = ListingPayload(
                        inventoryItemId = issue.inventoryItemId ?: "ORPHAN",
                        targetChannel = "DIRECT",
                        pricing = ListingPricing(askingPrice = issue.remotePrice ?: 0.0),
                        item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                        sku = issue.sku ?: "SKU",
                        storefrontListingId = issue.storefrontListingId,
                        status = "INACTIVE",
                    )
                    val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                    if (res.isSuccess) {
                        _uiState.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                feedbackMessage = "Listing ${issue.storefrontListingId} forced inactive.",
                            )
                        }
                    }
                }
                "RELEASE_GHOST_HOLD" -> {
                    val payload = ListingPayload(
                        inventoryItemId = issue.inventoryItemId ?: "",
                        targetChannel = "DIRECT",
                        pricing = ListingPricing(askingPrice = issue.localPrice ?: issue.remotePrice ?: 0.0),
                        item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                        sku = issue.sku ?: "SKU",
                        storefrontListingId = issue.storefrontListingId,
                        status = "ACTIVE",
                    )
                    val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                    if (res.isSuccess) {
                        _uiState.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                feedbackMessage = "Ghost hold released: Listing restored to ACTIVE.",
                            )
                        }
                    }
                }
            }
        }
    }

    fun updateDrupalArchivePath(path: String) {
        _uiState.update { it.copy(drupalArchivePath = path) }
    }

    fun importDrupalArchive(customPath: String? = null, onImported: (() -> Unit)? = null) {
        scope.launch {
            val targetPath = (customPath ?: _uiState.value.drupalArchivePath).trim()
            val file = File(targetPath)
            if (!file.exists() || !file.isFile) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Drupal archive file not found at: $targetPath",
                        isError = true,
                    )
                }
                return@launch
            }

            val baseUrl = repository.getSetting("storefront_url")
            val token = repository.getSetting("storefront_token")
            if (baseUrl.isNullOrBlank() || token.isNullOrBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Bearer Token before importing.",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isImportingArchive = true,
                    feedbackMessage = "Importing Drupal historical customers & orders...",
                    isError = false,
                )
            }

            try {
                val rawJson = file.readText()
                val remoteRes = apiClient.importDrupalArchive(baseUrl, token, rawJson)
                if (remoteRes.isFailure) {
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            feedbackMessage = "Storefront import failed: ${remoteRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }

                val summary = remoteRes.getOrThrow()
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Drupal archive imported! Storefront: +${summary.importedCustomers} customers (Pay by Invoice pre-approved), +${summary.importedOrders} orders (${summary.importedItems} items).",
                        isError = false,
                    )
                }
                onImported?.invoke()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Failed to import Drupal archive: ${e.message}",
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
