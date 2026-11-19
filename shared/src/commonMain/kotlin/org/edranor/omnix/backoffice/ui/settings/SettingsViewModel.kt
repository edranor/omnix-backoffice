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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.security.SecureRandom

class SettingsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val autostartController: BackgroundServiceController? = null,
    private val documentPrinter: DocumentPrinter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val backupController: DatabaseBackupController? = null,
) {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    internal val templatesAndPrintCoordinator = SettingsTemplatesAndPrintCoordinator(
        repository = repository,
        apiClient = apiClient,
        documentPrinter = documentPrinter,
        scope = scope,
        uiState = _uiState,
    )

    internal val driftAndArchiveCoordinator = SettingsDriftAndArchiveCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        scope = scope,
        uiState = _uiState,
    )

    internal val backupVaultCoordinator = SettingsBackupVaultCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        documentPrinter = documentPrinter,
        backupController = backupController,
        scope = scope,
        uiState = _uiState,
        executeLoadSettings = ::executeLoadSettings,
    )

    init {
        loadSettings()
    }

    fun refreshLocalStatus() {
        scope.launch {
            val daemonPaused = repository.isDaemonPaused()
            val isWhAvailable = try { warehouseGateway.isAvailable() } catch (_: Exception) { false }
            val dbNames = if (isWhAvailable) {
                try { warehouseGateway.getResolvedDatabaseNames() } catch (_: Exception) { emptyList() }
            } else emptyList()
            val encCfg = try { repository.loadBackupEncryptionConfig() } catch (_: Exception) { null }
            backupController?.setEncryptionConfig(encCfg)
            val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
            val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
            val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { 0L }
            val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { 0L }
            val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { 0L }
            val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
            _uiState.update {
                it.copy(
                    isDaemonRunning = !daemonPaused,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    localBackups = backups,
                    isBackupEncryptionConfigured = encCfg != null,
                    backupKeyFingerprint = encCfg?.keyFingerprint,
                    encryptLocalSnapshots = encCfg?.encryptLocalSnapshots ?: false,
                    backupHealth = backupHealth,
                    mirroredCustomerCount = custCount,
                    mirroredOrderCount = ordCount,
                    mirroredCmsAssetCount = assetCount,
                    hasStorefrontConfigSnapshot = hasCfg,
                )
            }
        }
    }

    fun loadSettings(preserveFeedback: Boolean = false) {
        scope.launch {
            executeLoadSettings(preserveFeedback = preserveFeedback)
        }
    }

    private suspend fun executeLoadSettings(preserveFeedback: Boolean = false) {
        val url = repository.getSetting("storefront_url") ?: "https://storefront.example.com"
        val token = repository.getSetting("storefront_token") ?: ""
        val cachedPulseKey = repository.getSetting("pulse_api_key") ?: ""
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
        val minBundleVal = repository.getSetting("minimum_bundle_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: 5.00
        val daemonPaused = repository.isDaemonPaused()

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

        val savedInvoicePrinter = repository.getSetting("printer_invoice") ?: "SYSTEM_DEFAULT"
        val invPrefix = repository.getSetting("invoice_prefix") ?: "INV-"
        val invDueDays = repository.getSetting("invoice_due_days")?.toIntOrNull() ?: 7
        val invVat = repository.getSetting("invoice_vat_number") ?: ""
        val invBankName = repository.getSetting("invoice_bank_name") ?: ""
        val invBankAccName = repository.getSetting("invoice_bank_account_name") ?: ""
        val invBankSort = repository.getSetting("invoice_bank_sort_code") ?: ""
        val invBankAccNo = repository.getSetting("invoice_bank_account_number") ?: ""
        val invBankIban = repository.getSetting("invoice_bank_iban") ?: ""
        val invFoot = repository.getSetting("invoice_footer_note")
            ?: "Payment due within 7 days. Please quote invoice number as payment reference."

        val showSold = repository.getSetting("listings_show_sold_tab")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false
        val archiveWindow = repository.getSetting("listings_archive_window")?.trim('\'', '"', ' ') ?: "90"
        val autoBackupEnabled = repository.getSetting("auto_backup_enabled")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: true
        val customAutoBackupDir = repository.getSetting("auto_backup_dir")?.trim() ?: ""
        val autoBackupIntervalHours = (repository.getSetting("auto_backup_interval_hours")?.trim('\'', '"', ' ')?.toIntOrNull() ?: 24).coerceIn(1, 720)
        val autoBackupMaxRetained = (repository.getSetting("auto_backup_max_retained")?.trim('\'', '"', ' ')?.toIntOrNull() ?: 14).coerceIn(1, 365)
        val encCfg = try { repository.loadBackupEncryptionConfig() } catch (_: Exception) { null }
        backupController?.setEncryptionConfig(encCfg)
        val includeWarehouseInAuto = try { repository.isBackupIncludeWarehouseEnabled() } catch (_: Exception) { false }
        val vaultEnabled = try { repository.isStorefrontVaultEnabled() } catch (_: Exception) { false }
        val vaultLastUploadedMs = try { repository.getVaultLastUploadedEpochMs() } catch (_: Exception) { null }
        try {
            backupController?.setAutoBackupDirectory(customAutoBackupDir.ifBlank { null })
        } catch (_: Exception) {
        }
        val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
        val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
        val cachedPlugins = try { repository.getPluginsSnapshot() } catch (_: Exception) { emptyList() }
        val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { 0L }
        val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { 0L }
        val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { 0L }
        val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
        val savedOcfImportPath = repository.getSetting("ocf_import_path")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("drupal_archive_orders_path")?.takeIf { it.isNotBlank() }
            ?: ""
        val savedShopExportPath = repository.getSetting("shop_export_path")?.takeIf { it.isNotBlank() }
            ?: ""

        _uiState.update {
            it.copy(
                feedbackMessage = if (preserveFeedback) it.feedbackMessage else null,
                isError = if (preserveFeedback) it.isError else false,
                keyManagementMessage = null,
                isKeyManagementError = false,
                storefrontUrl = url,
                storefrontToken = token,
                pulseApiKey = cachedPulseKey,
                syncIntervalSeconds = interval,
                warehouseDbPath = dbPath,
                isDaemonRunning = !daemonPaused,
                isAutostartSupported = autostartSupported,
                isAutostartEnabled = autostartEnabled,
                autostartCommand = command,
                isWarehouseConnected = isWhAvailable,
                connectedDatabases = dbNames,
                allowZeroPriceItems = allowZeroPrice,
                minimumBundleValue = minBundleVal,
                availablePrinters = detectedPrinters,
                documentPrinter = savedDocPrinter,
                labelPrinter = savedLabelPrinter,
                printerInvoice = savedInvoicePrinter,
                invoicePrefix = invPrefix,
                invoiceDueDays = invDueDays,
                invoiceVatNumber = invVat,
                invoiceBankName = invBankName,
                invoiceBankAccountName = invBankAccName,
                invoiceBankSortCode = invBankSort,
                invoiceBankAccountNumber = invBankAccNo,
                invoiceBankIban = invBankIban,
                invoiceFooterNote = invFoot,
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
                showSoldListingsTab = showSold,
                listingsArchiveWindow = archiveWindow,
                plugins = cachedPlugins.ifEmpty { it.plugins },
                databasePath = backupController?.databasePath ?: "",
                autoBackupDirPath = backupController?.autoBackupDirectoryPath ?: "",
                defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: "",
                autoBackupEnabled = autoBackupEnabled,
                customAutoBackupDir = customAutoBackupDir,
                autoBackupIntervalHours = autoBackupIntervalHours,
                autoBackupMaxRetained = autoBackupMaxRetained,
                localBackups = backups,
                isBackupEncryptionConfigured = encCfg != null,
                backupKeyFingerprint = encCfg?.keyFingerprint,
                encryptLocalSnapshots = encCfg?.encryptLocalSnapshots ?: false,
                includeWarehouseInAutoBackups = includeWarehouseInAuto,
                backupHealth = backupHealth,
                storefrontVaultEnabled = vaultEnabled,
                storefrontVaultLastUploadedEpochMs = vaultLastUploadedMs,
                mirroredCustomerCount = custCount,
                mirroredOrderCount = ordCount,
                mirroredCmsAssetCount = assetCount,
                hasStorefrontConfigSnapshot = hasCfg,
                ocfImportPath = savedOcfImportPath,
                shopExportPath = savedShopExportPath,
            )
        }

        if (url.isNotBlank() && token.isNotBlank()) {
            val capsRes = apiClient.getCapabilities(url, token)
            val pluginsRes = apiClient.getPlugins(url, token)
            val vaultStatusRes = apiClient.getVaultStatus(url, token)
            val remotePlugins = pluginsRes.getOrNull()
            if (remotePlugins != null && (cachedPlugins.isEmpty() || remotePlugins.any { it.isEnabled || it.config != null })) {
                repository.savePluginsSnapshot(remotePlugins)
            }
            _uiState.update { current ->
                current.copy(
                    adapterCapabilities = capsRes.getOrNull() ?: current.adapterCapabilities,
                    plugins = remotePlugins ?: current.plugins,
                    storefrontVaultRemoteStatus = vaultStatusRes.getOrNull() ?: current.storefrontVaultRemoteStatus,
                )
            }
            fetchAndCacheApiKeys(url, token)
        }
    }

    private fun generateSecureToken(prefix: String): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$prefix$hex"
    }

    private suspend fun fetchAndCacheApiKeys(url: String, token: String): ApiKeysStatusResponse? {
        if (url.isBlank() || token.isBlank()) return null
        val keysStatus = apiClient.getApiKeysStatus(url.trim(), token.trim(), ensurePulseKey = true).getOrNull()
            ?: return null
        val fetchedPulse = keysStatus.pulseApiKey?.trim()?.takeIf { it.isNotBlank() }
        if (fetchedPulse != null) {
            repository.setSetting("pulse_api_key", fetchedPulse)
        }
        _uiState.update { current ->
            current.copy(
                pulseApiKey = fetchedPulse ?: current.pulseApiKey,
                pulseKeySource = keysStatus.pulseKeySource,
                storefrontKeySource = keysStatus.storefrontKeySource,
            )
        }
        return keysStatus
    }

    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
    ) = templatesAndPrintCoordinator.savePrinterSettings(
        documentPrinter = documentPrinter,
        labelPrinter = labelPrinter,
        invoicePrinter = invoicePrinter,
        outputMode = outputMode,
    )

    fun saveInvoiceSettings(
        prefix: String,
        dueDays: Int,
        vatNumber: String,
        bankName: String,
        accountName: String,
        sortCode: String,
        accountNumber: String,
        iban: String,
        footerNote: String,
    ) = templatesAndPrintCoordinator.saveInvoiceSettings(
        prefix = prefix,
        dueDays = dueDays,
        vatNumber = vatNumber,
        bankName = bankName,
        accountName = accountName,
        sortCode = sortCode,
        accountNumber = accountNumber,
        iban = iban,
        footerNote = footerNote,
    )

    fun testPrintInvoice() = templatesAndPrintCoordinator.testPrintInvoice()

    fun testPrint(printerName: String, isLabel: Boolean) =
        templatesAndPrintCoordinator.testPrint(printerName, isLabel)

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
    ) = templatesAndPrintCoordinator.saveTemplateSettings(
        shippingLabelReturnEnabled = shippingLabelReturnEnabled,
        shippingLabelReturnName = shippingLabelReturnName,
        shippingLabelReturnAddress = shippingLabelReturnAddress,
        shippingLabelFooterNote = shippingLabelFooterNote,
        shippingLabelPrintOrderRef = shippingLabelPrintOrderRef,
        packingSlipHeader = packingSlipHeader,
        packingSlipTagline = packingSlipTagline,
        packingSlipInstructions = packingSlipInstructions,
        packingSlipFooterNote = packingSlipFooterNote,
        packingSlipRemittanceForHoldsOnly = packingSlipRemittanceForHoldsOnly,
        packingSlipShowTax = packingSlipShowTax,
        emailDispatchedSubject = emailDispatchedSubject,
        emailDispatchedBody = emailDispatchedBody,
        emailInvoiceSubject = emailInvoiceSubject,
        emailInvoiceBody = emailInvoiceBody,
        emailPaymentSubject = emailPaymentSubject,
        emailPaymentBody = emailPaymentBody,
        emailEnquirySubject = emailEnquirySubject,
        emailEnquiryBody = emailEnquiryBody,
        onSaved = onSaved,
    )

    fun loadPlugins() {
        scope.launch {
            val cached = try { repository.getPluginsSnapshot() } catch (_: Exception) { emptyList() }
            if (cached.isNotEmpty()) {
                _uiState.update { it.copy(plugins = cached) }
            }
            val url = repository.getSetting("storefront_url") ?: ""
            val token = repository.getSetting("storefront_token") ?: ""
            if (url.isNotBlank() && token.isNotBlank()) {
                _uiState.update { it.copy(isLoadingPlugins = true) }
                val pluginsRes = apiClient.getPlugins(url, token)
                val remotePlugins = pluginsRes.getOrNull()
                if (remotePlugins != null) {
                    repository.savePluginsSnapshot(remotePlugins)
                }
                _uiState.update {
                    it.copy(
                        isLoadingPlugins = false,
                        plugins = remotePlugins ?: it.plugins,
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
                val updatedPlugins = pluginsRes.getOrNull()
                if (updatedPlugins != null) {
                    repository.savePluginsSnapshot(updatedPlugins)
                }
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = updatedPlugins ?: it.plugins,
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
                val updatedPlugins = pluginsRes.getOrNull()
                if (updatedPlugins != null) {
                    repository.savePluginsSnapshot(updatedPlugins)
                }
                _uiState.update {
                    it.copy(
                        isSavingPlugin = false,
                        plugins = updatedPlugins ?: it.plugins,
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

    fun resetTemplatesToDefaults(onReset: (() -> Unit)? = null) =
        templatesAndPrintCoordinator.resetTemplatesToDefaults(onReset)

    fun printSamplePackingSlip() = templatesAndPrintCoordinator.printSamplePackingSlip()

    fun printSampleShippingLabel() = templatesAndPrintCoordinator.printSampleShippingLabel()

    fun refreshAdapterCapabilities() {
        scope.launch {
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront Base URL and Storefront API Key first to query adapter capabilities.",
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

    fun setShowSoldListingsTab(enabled: Boolean) {
        scope.launch {
            repository.setSetting("listings_show_sold_tab", enabled.toString())
            _uiState.update {
                it.copy(
                    showSoldListingsTab = enabled,
                    feedbackMessage = if (enabled) "Sold & Archive tab enabled in Listings Manager." else "Sold & Archive tab hidden in Listings Manager.",
                    isError = false,
                )
            }
        }
    }

    fun setListingsArchiveWindow(window: String) {
        scope.launch {
            repository.setSetting("listings_archive_window", window)
            val label = when (window) {
                "30" -> "30 Days"
                "60" -> "60 Days"
                "90" -> "90 Days"
                "365" -> "1 Year"
                else -> "All Time"
            }
            _uiState.update {
                it.copy(
                    listingsArchiveWindow = window,
                    feedbackMessage = "Archive retention window set to $label.",
                    isError = false,
                )
            }
        }
    }

    fun updateThresholdSettings(minBundleValue: Double) {
        scope.launch {
            val cleanBundle = minBundleValue.coerceAtLeast(0.0)
            repository.setSetting("minimum_bundle_value", cleanBundle.toString())
            _uiState.update {
                it.copy(
                    minimumBundleValue = cleanBundle,
                )
            }
        }
    }

    fun savePublishingPolicies(
        minimumBundleValue: Double,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            repository.setSetting("minimum_bundle_value", cleanBundle.toString())
            _uiState.update {
                it.copy(
                    minimumBundleValue = cleanBundle,
                    feedbackMessage = "Storefront policies saved successfully.",
                    isError = false,
                )
            }
            val url = _uiState.value.storefrontUrl.trim()
            val token = _uiState.value.storefrontToken.trim()
            if (url.isNotBlank() && token.isNotBlank()) {
                val sfConfigRes = apiClient.getStorefrontConfig(url, token)
                if (sfConfigRes.isSuccess) {
                    val existingConfig = sfConfigRes.getOrThrow()
                    val currentShipping = existingConfig.shippingRates ?: ShippingRateConfig()
                    val updatedConfig = existingConfig.copy(
                        shippingRates = currentShipping.copy(minimumBundleValue = cleanBundle),
                    )
                    apiClient.updateStorefrontConfig(url, token, updatedConfig)
                }
            }
            onSaved?.invoke()
        }
    }

    fun saveConnectivitySettings(
        url: String,
        token: String,
        intervalSeconds: Int,
        dbPath: String,
        minimumBundleValue: Double = _uiState.value.minimumBundleValue,
        autoBackupEnabled: Boolean = _uiState.value.autoBackupEnabled,
        customAutoBackupDir: String = _uiState.value.customAutoBackupDir,
        autoBackupIntervalHours: Int = _uiState.value.autoBackupIntervalHours,
        autoBackupMaxRetained: Int = _uiState.value.autoBackupMaxRetained,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            val cleanAutoDir = customAutoBackupDir.trim()
            val cleanAutoHours = autoBackupIntervalHours.coerceIn(1, 720)
            val cleanAutoRetained = autoBackupMaxRetained.coerceIn(1, 365)
            if (autoBackupEnabled && backupVaultCoordinator.isLeavingDefaultBackupDir(cleanAutoDir) && repository.loadBackupEncryptionConfig() == null) {
                _uiState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        pendingEncryptionAction = PendingBackupEncryptionAction.SaveAutoBackup(
                            enabled = autoBackupEnabled,
                            customDirectory = cleanAutoDir,
                            intervalHours = cleanAutoHours,
                            maxRetained = cleanAutoRetained,
                            runIfDue = true,
                        ),
                        feedbackMessage = "Automated backups outside the private app-data folder require backup encryption. Set up your Recovery Passphrase to continue.",
                        isError = true,
                    )
                }
                return@launch
            }
            val backupConfigError = try {
                backupVaultCoordinator.applyAutoBackupConfiguration(
                    enabled = autoBackupEnabled,
                    customDirectory = cleanAutoDir,
                    intervalHours = cleanAutoHours,
                    maxRetained = cleanAutoRetained,
                )
            } catch (e: Exception) {
                e.message ?: "Invalid auto-backup folder."
            }
            if (backupConfigError != null) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = backupConfigError,
                        isError = true,
                    )
                }
                return@launch
            }
            val previousUrl = repository.getSetting("storefront_url")?.trim()
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            repository.setSetting("storefront_url", cleanUrl)
            repository.setSetting("storefront_token", cleanToken)
            repository.setSetting("storefront_sync_interval", intervalSeconds.toString())
            repository.setSetting("warehouse_db_path", dbPath.trim())
            repository.setSetting("minimum_bundle_value", cleanBundle.toString())

            if (!previousUrl.isNullOrBlank() && !previousUrl.equals(cleanUrl, ignoreCase = true)) {
                repository.setSetting("storefront_sync_cursor", "")
                repository.setSetting("last_synced_storefront_url", "")
                repository.setSetting("pulse_api_key", "")
                _uiState.update { it.copy(pulseApiKey = "", pulseKeySource = "none") }
            }

            warehouseGateway.setDatabasePath(dbPath.trim())
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = if (isWhAvailable) warehouseGateway.getResolvedDatabaseNames() else emptyList()

            // Push minimumBundleValue to Storefront shippingRates and sync Pulse API key if connected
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
                fetchAndCacheApiKeys(cleanUrl, cleanToken)
            }

            // Restart orchestrator loop if daemon running (or run immediate reconcile if URL changed)
            if (_uiState.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { repository.getSetting("storefront_url") },
                    tokenProvider = { repository.getSetting("storefront_token") },
                    intervalMs = (intervalSeconds * 1000L),
                )
            } else if (cleanUrl.isNotBlank() && cleanToken.isNotBlank()) {
                try {
                    orchestrator?.runSyncCycle(cleanUrl, cleanToken, reconcileCatalog = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }

            val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
            val resolvedBackupDir = backupController?.autoBackupDirectoryPath ?: _uiState.value.autoBackupDirPath
            val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
            _uiState.update {
                it.copy(
                    storefrontUrl = url.trim(),
                    storefrontToken = token.trim(),
                    syncIntervalSeconds = intervalSeconds,
                    warehouseDbPath = dbPath.trim(),
                    minimumBundleValue = cleanBundle,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    autoBackupEnabled = autoBackupEnabled,
                    customAutoBackupDir = cleanAutoDir,
                    autoBackupDirPath = resolvedBackupDir,
                    defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: it.defaultAutoBackupDirPath,
                    autoBackupIntervalHours = cleanAutoHours,
                    autoBackupMaxRetained = cleanAutoRetained,
                    localBackups = backups,
                    backupHealth = backupHealth,
                    feedbackMessage = "Settings saved successfully.",
                    isError = false,
                )
            }
            onSaved?.invoke()
        }
    }

    fun resetStorefrontAndBackoffice(
        flushOrders: Boolean = false,
        flushCustomers: Boolean = false,
        onResetComplete: (() -> Unit)? = null,
    ) {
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
            try {
                backupController?.createSafetySnapshot("backoffice-pre-reset")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            var remoteCleared = 0
            var ordersCleared = 0
            var customersCleared = 0
            if (url.isNotBlank() && token.isNotBlank()) {
                val purgeRes = apiClient.purgeAllListings(
                    url,
                    token,
                    purge = true,
                    purgeOrders = flushOrders,
                    purgeCustomers = flushCustomers,
                )
                if (purgeRes.isSuccess) {
                    val resp = purgeRes.getOrNull()
                    remoteCleared = resp?.clearedCount ?: 0
                    ordersCleared = resp?.clearedOrdersCount ?: 0
                    customersCleared = resp?.clearedCustomersCount ?: 0
                }
            }
            repository.clearAllStorefrontRecords()
            val whCleared = warehouseGateway.clearAllStorefrontTracking()
            _uiState.update {
                it.copy(
                    isResettingStorefront = false,
                    auditIssues = emptyList(),
                    feedbackMessage = buildString {
                        append("Storefront reset complete: purged $remoteCleared remote listings")
                        if (flushOrders) {
                            append(", $ordersCleared orders")
                        }
                        if (flushCustomers) {
                            append(", $customersCleared customers")
                        }
                        append(" and unlocked $whCleared Omnix database items. (Sync daemon paused until re-enabled.)")
                    },
                    isError = false,
                )
            }
            onResetComplete?.invoke()
        }
    }

    fun testStorefrontConnection(
        urlOverride: String? = null,
        tokenOverride: String? = null,
    ) {
        scope.launch {
            _uiState.update { it.copy(connectionStatus = "TESTING", connectionError = null) }
            val url = (urlOverride ?: _uiState.value.storefrontUrl).trim()
            val token = (tokenOverride ?: _uiState.value.storefrontToken).trim()

            val res = apiClient.getHealth(url, token)
            if (res.isSuccess) {
                fetchAndCacheApiKeys(url, token)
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

    fun ensurePulseApiKey(
        url: String = _uiState.value.storefrontUrl,
        token: String = _uiState.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) return@launch
            fetchAndCacheApiKeys(cleanUrl, cleanToken)
        }
    }

    fun regenerateStorefrontApiKey(
        url: String = _uiState.value.storefrontUrl,
        currentToken: String = _uiState.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = currentToken.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) {
                val msg = "Configure Storefront Base URL and current Storefront API Key first."
                _uiState.update {
                    it.copy(
                        feedbackMessage = msg,
                        isError = true,
                        keyManagementMessage = msg,
                        isKeyManagementError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isRotatingStorefrontKey = true,
                    keyManagementMessage = null,
                    isKeyManagementError = false,
                )
            }
            val candidateKey = generateSecureToken("omnix_sk_")
            val rotateRes = apiClient.rotateApiKey(cleanUrl, cleanToken, target = "storefront", newKey = candidateKey)

            val committedKey = if (rotateRes.isSuccess) {
                rotateRes.getOrThrow().storefrontApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
            } else {
                // Verify whether the server rotated the key before dropping the response
                val probeRes = apiClient.getCapabilities(cleanUrl, candidateKey)
                if (probeRes.isSuccess) {
                    candidateKey
                } else {
                    val errMsg = "Failed to regenerate Storefront API Key: ${rotateRes.exceptionOrNull()?.message}"
                    _uiState.update {
                        it.copy(
                            isRotatingStorefrontKey = false,
                            feedbackMessage = errMsg,
                            isError = true,
                            keyManagementMessage = errMsg,
                            isKeyManagementError = true,
                        )
                    }
                    return@launch
                }
            }

            repository.setSetting("storefront_url", cleanUrl)
            repository.setSetting("storefront_token", committedKey)
            if (_uiState.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { repository.getSetting("storefront_url") },
                    tokenProvider = { repository.getSetting("storefront_token") },
                    intervalMs = (_uiState.value.syncIntervalSeconds * 1000L),
                )
            }

            val okMsg = "Storefront API Key regenerated, encrypted in Storefront DB, and updated in BackOffice."
            _uiState.update {
                it.copy(
                    storefrontUrl = cleanUrl,
                    storefrontToken = committedKey,
                    storefrontKeySource = "database",
                    connectionStatus = "ONLINE",
                    connectionError = null,
                    isRotatingStorefrontKey = false,
                    storefrontKeyRotationCount = it.storefrontKeyRotationCount + 1,
                    feedbackMessage = okMsg,
                    isError = false,
                    keyManagementMessage = okMsg,
                    isKeyManagementError = false,
                )
            }
        }
    }

    fun regeneratePulseApiKey(
        url: String = _uiState.value.storefrontUrl,
        currentToken: String = _uiState.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = currentToken.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) {
                val msg = "Configure Storefront Base URL and Storefront API Key first."
                _uiState.update {
                    it.copy(
                        feedbackMessage = msg,
                        isError = true,
                        keyManagementMessage = msg,
                        isKeyManagementError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isRotatingPulseKey = true,
                    keyManagementMessage = null,
                    isKeyManagementError = false,
                )
            }
            val candidateKey = generateSecureToken("omnix_pk_")
            val rotateRes = apiClient.rotateApiKey(cleanUrl, cleanToken, target = "pulse", newKey = candidateKey)

            if (rotateRes.isSuccess) {
                val newPulseKey = rotateRes.getOrThrow().pulseApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
                repository.setSetting("pulse_api_key", newPulseKey)
                val okMsg = "Omnix Pulse API Key regenerated. Please re-pair your Omnix Pulse mobile app(s) using the updated QR code."
                _uiState.update {
                    it.copy(
                        pulseApiKey = newPulseKey,
                        pulseKeySource = "database",
                        isRotatingPulseKey = false,
                        pulseKeyRotationCount = it.pulseKeyRotationCount + 1,
                        feedbackMessage = okMsg,
                        isError = false,
                        keyManagementMessage = okMsg,
                        isKeyManagementError = false,
                    )
                }
            } else {
                val errMsg = "Failed to regenerate Omnix Pulse API Key: ${rotateRes.exceptionOrNull()?.message}"
                _uiState.update {
                    it.copy(
                        isRotatingPulseKey = false,
                        feedbackMessage = errMsg,
                        isError = true,
                        keyManagementMessage = errMsg,
                        isKeyManagementError = true,
                    )
                }
            }
        }
    }

    fun runDriftAudit() = driftAndArchiveCoordinator.runDriftAudit()

    fun reconcileCatalog() = driftAndArchiveCoordinator.reconcileCatalog()

    fun resolveAuditIssue(issue: AuditIssue, action: String) =
        driftAndArchiveCoordinator.resolveAuditIssue(issue, action)

    fun updateOcfImportPath(path: String) {
        _uiState.update { it.copy(ocfImportPath = path) }
    }

    fun updateShopExportPath(path: String) {
        _uiState.update { it.copy(shopExportPath = path) }
    }

    fun setShopExportIncludeImages(include: Boolean) {
        _uiState.update { it.copy(shopExportIncludeImages = include) }
    }

    fun setShopExportCreateZip(createZip: Boolean) {
        _uiState.update { it.copy(shopExportCreateZip = createZip) }
    }

    fun importOcfArchive(customPath: String? = null, onImported: (() -> Unit)? = null) =
        driftAndArchiveCoordinator.importOcfArchive(customPath, onImported)

    fun exportShopData(customDirectory: String? = null) =
        driftAndArchiveCoordinator.exportShopData(customDirectory)

    fun dismissKeyManagementFeedback() {
        _uiState.update { it.copy(keyManagementMessage = null) }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun openEncryptionSetupPrompt() = backupVaultCoordinator.openEncryptionSetupPrompt()

    fun dismissEncryptionSetupPrompt() = backupVaultCoordinator.dismissEncryptionSetupPrompt()

    fun suggestRecoveryPassphrase() = backupVaultCoordinator.suggestRecoveryPassphrase()

    fun setupBackupEncryption(
        passphrase: String,
        encryptLocalSnapshots: Boolean = _uiState.value.encryptLocalSnapshots,
        kdfIterations: Int = 600_000,
        onConfigured: (() -> Unit)? = null,
    ) = backupVaultCoordinator.setupBackupEncryption(
        passphrase = passphrase,
        encryptLocalSnapshots = encryptLocalSnapshots,
        kdfIterations = kdfIterations,
        onConfigured = onConfigured,
    )

    fun generateEmergencyRecoverySheet(
        outputPath: String? = null,
        passphraseToPrint: String? = null,
    ) = backupVaultCoordinator.generateEmergencyRecoverySheet(outputPath, passphraseToPrint)

    fun setEncryptLocalSnapshots(enabled: Boolean) =
        backupVaultCoordinator.setEncryptLocalSnapshots(enabled)

    fun setIncludeWarehouseInAutoBackups(enabled: Boolean) =
        backupVaultCoordinator.setIncludeWarehouseInAutoBackups(enabled)

    fun saveAutoBackupSettings(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
        runIfDue: Boolean = true,
    ) = backupVaultCoordinator.saveAutoBackupSettings(
        enabled = enabled,
        customDirectory = customDirectory,
        intervalHours = intervalHours,
        maxRetained = maxRetained,
        runIfDue = runIfDue,
    )

    fun exportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean = _uiState.value.isBackupEncryptionConfigured,
        includeWarehouseDatabases: Boolean = false,
        forceUnencrypted: Boolean = false,
    ) = backupVaultCoordinator.exportDatabaseBackup(
        destinationPath = destinationPath,
        encrypt = encrypt,
        includeWarehouseDatabases = includeWarehouseDatabases,
        forceUnencrypted = forceUnencrypted,
    )

    fun dismissUnencryptedExportWarning() = backupVaultCoordinator.dismissUnencryptedExportWarning()

    fun proceedWithEncryptionFromExportWarning() =
        backupVaultCoordinator.proceedWithEncryptionFromExportWarning()

    fun createQuickLocalSnapshot() = backupVaultCoordinator.createQuickLocalSnapshot()

    fun prepareRestoreBackup(backupPath: String) =
        backupVaultCoordinator.prepareRestoreBackup(backupPath)

    fun dismissPendingRestore() = backupVaultCoordinator.dismissPendingRestore()

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        onRestored: (() -> Unit)? = null,
    ) = backupVaultCoordinator.restoreDatabaseFromBackup(
        backupPath = backupPath,
        passphrase = passphrase,
        restoreWarehouseDatabases = restoreWarehouseDatabases,
        warehouseRestoreTargetDir = warehouseRestoreTargetDir,
        onRestored = onRestored,
    )

    fun setStorefrontVaultEnabled(enabled: Boolean) =
        backupVaultCoordinator.setStorefrontVaultEnabled(enabled)

    fun uploadToStorefrontVaultNow() = backupVaultCoordinator.uploadToStorefrontVaultNow()

    fun restoreFromStorefrontVault(
        url: String = _uiState.value.storefrontUrl,
        token: String = _uiState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) = backupVaultCoordinator.restoreFromStorefrontVault(
        url = url,
        token = token,
        passphrase = passphrase,
        onRestored = onRestored,
    )

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) = backupVaultCoordinator.rebuildStorefrontFromLocalMaster(onRebuilt)
}
