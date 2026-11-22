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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

class SettingsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val autostartController: BackgroundServiceController? = null,
    private val documentPrinter: DocumentPrinter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val backupController: DatabaseBackupController? = null,
) : org.edranor.omnix.backoffice.platform.BackofficeCloseable {
    private val _feedbackState = MutableStateFlow(SettingsFeedbackState())
    val feedbackState: StateFlow<SettingsFeedbackState> = _feedbackState.asStateFlow()

    private val _connectivityState = MutableStateFlow(ConnectivitySettingsState())
    val connectivityState: StateFlow<ConnectivitySettingsState> = _connectivityState.asStateFlow()

    private val _policiesState = MutableStateFlow(PoliciesAndPluginsState())
    val policiesState: StateFlow<PoliciesAndPluginsState> = _policiesState.asStateFlow()

    private val _printersAndTemplatesState = MutableStateFlow(PrintersAndTemplatesState())
    val printersAndTemplatesState: StateFlow<PrintersAndTemplatesState> = _printersAndTemplatesState.asStateFlow()

    private val _driftAndArchiveState = MutableStateFlow(DriftAndArchiveState())
    val driftAndArchiveState: StateFlow<DriftAndArchiveState> = _driftAndArchiveState.asStateFlow()

    private val _backupVaultState = MutableStateFlow(BackupAndVaultState())
    val backupVaultState: StateFlow<BackupAndVaultState> = _backupVaultState.asStateFlow()

    @Volatile
    private var lastBackupDiskScanMs: Long = 0L

    override fun close() {
        scope.cancel()
    }

    internal val templatesAndPrintCoordinator = SettingsTemplatesAndPrintCoordinator(
        repository = repository,
        apiClient = apiClient,
        documentPrinter = documentPrinter,
        scope = scope,
        state = _printersAndTemplatesState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
    )

    internal val driftAndArchiveCoordinator = SettingsDriftAndArchiveCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        scope = scope,
        state = _driftAndArchiveState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
        onMirrorCountsUpdated = { custCount, ordCount ->
            _backupVaultState.update {
                it.copy(
                    mirroredCustomerCount = custCount,
                    mirroredOrderCount = ordCount,
                )
            }
        },
    )

    internal val policiesCoordinator = SettingsPoliciesCoordinator(
        repository = repository,
        apiClient = apiClient,
        scope = scope,
        state = _policiesState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
    )

    internal val storefrontVaultCoordinator: SettingsStorefrontVaultCoordinator

    internal val backupVaultCoordinator = SettingsBackupVaultCoordinator(
        repository = repository,
        orchestrator = orchestrator,
        documentPrinter = documentPrinter,
        backupController = backupController,
        scope = scope,
        state = _backupVaultState,
        connectivityState = connectivityState,
        printersAndTemplatesState = printersAndTemplatesState,
        feedbackState = _feedbackState,
        executeLoadSettings = ::executeLoadSettings,
        onEnableStorefrontVaultRequested = { storefrontVaultCoordinator.executeSetStorefrontVaultEnabled(true) },
    )

    init {
        storefrontVaultCoordinator = SettingsStorefrontVaultCoordinator(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = orchestrator,
            backupController = backupController,
            scope = scope,
            state = _backupVaultState,
            connectivityState = connectivityState,
            feedbackState = _feedbackState,
            computeCurrentBackupHealth = backupVaultCoordinator::computeCurrentBackupHealth,
            executeLoadSettings = ::executeLoadSettings,
        )
    }

    internal val connectivityCoordinator = SettingsConnectivityCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        autostartController = autostartController,
        backupController = backupController,
        scope = scope,
        state = _connectivityState,
        policiesState = _policiesState,
        backupVaultState = _backupVaultState,
        driftAndArchiveState = _driftAndArchiveState,
        feedbackState = _feedbackState,
        backupVaultCoordinator = backupVaultCoordinator,
        syncMinimumBundleValueToStorefront = policiesCoordinator::syncMinimumBundleValueToStorefront,
    )

    init {
        loadSettings()
    }

    fun refreshLocalStatus(includeHeavyDiskScan: Boolean = false) {
        scope.launch {
            val daemonPaused = repository.isDaemonPaused()
            val isWhAvailable = runCatchingNonFatal("SettingsViewModel", "Check warehouse availability", false) {
                warehouseGateway.isAvailable()
            }
            val dbNames = if (isWhAvailable) {
                runCatchingNonFatal("SettingsViewModel", "List warehouse databases", emptyList()) {
                    warehouseGateway.getResolvedDatabaseNames()
                }
            } else emptyList()
            val encCfg = runCatchingNonFatal("SettingsViewModel", "Load backup encryption config", null) {
                repository.loadBackupEncryptionConfig()
            }
            backupController?.setEncryptionConfig(encCfg)

            val nowMs = System.currentTimeMillis()
            val shouldScanDisk = includeHeavyDiskScan || (nowMs - lastBackupDiskScanMs >= BACKUP_DISK_SCAN_TTL_MS)
            val backups = if (shouldScanDisk) {
                runCatchingNonFatal("SettingsViewModel", "List local backups", emptyList()) {
                    backupController?.listLocalBackups().orEmpty()
                }
            } else null
            val backupHealth = if (shouldScanDisk) {
                lastBackupDiskScanMs = nowMs
                backupVaultCoordinator.computeCurrentBackupHealth()
            } else null

            val custCount = runCatchingNonFatal("SettingsViewModel", "Count storefront customers", 0L) {
                repository.countStorefrontCustomers()
            }
            val ordCount = runCatchingNonFatal("SettingsViewModel", "Count storefront orders", 0L) {
                repository.countStorefrontOrders()
            }
            val assetCount = runCatchingNonFatal("SettingsViewModel", "Count CMS assets", 0L) {
                repository.countCmsAssets()
            }
            val hasCfg = runCatchingNonFatal("SettingsViewModel", "Check storefront config snapshot", false) {
                repository.hasStorefrontConfigSnapshot()
            }

            _connectivityState.update {
                it.copy(
                    isDaemonRunning = !daemonPaused,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                )
            }
            _backupVaultState.update {
                it.copy(
                    localBackups = backups ?: it.localBackups,
                    isBackupEncryptionConfigured = encCfg != null,
                    backupKeyFingerprint = encCfg?.keyFingerprint,
                    encryptLocalSnapshots = encCfg?.encryptLocalSnapshots ?: false,
                    backupHealth = backupHealth ?: it.backupHealth,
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
        val url = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: "https://storefront.example.com"
        val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
        val cachedPulseKey = repository.getSetting(BackofficeSettingKeys.PULSE_API_KEY) ?: ""
        val interval = repository.getIntSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, 30)
        val savedPath = repository.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH)
        val resolved = warehouseGateway.getResolvedDatabasePath()
        val dbPath = savedPath?.takeIf { it.isNotBlank() } ?: resolved ?: "~/.local/share/omnix/omnix.db"

        warehouseGateway.setDatabasePath(dbPath)
        val isWhAvailable = warehouseGateway.isAvailable()
        val dbNames = if (isWhAvailable) warehouseGateway.getResolvedDatabaseNames() else emptyList()

        val autostartSupported = autostartController?.isAutostartSupported ?: false
        val autostartEnabled = autostartController?.isAutostartEnabled() ?: false
        val command = autostartController?.getAutostartCommand()
        val allowZeroPrice = repository.getBooleanSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, false)
        val minBundleVal = repository.getMinimumBundleValue()
        val daemonPaused = repository.isDaemonPaused()

        val detectedPrinters = documentPrinter?.getAvailablePrinters() ?: emptyList()
        val savedDocPrinter = repository.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT) ?: "SYSTEM_DEFAULT"
        val savedLabelPrinter = repository.getSetting(BackofficeSettingKeys.PRINTER_LABEL) ?: "SYSTEM_DEFAULT"
        val savedOutputMode = repository.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE) ?: "VIEWER"

        val returnEnabled = repository.getBooleanSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, true)
        val returnName = repository.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME) ?: MerchantDefaults.STORE_NAME
        val returnAddr = repository.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.SELLER_POSTAL_ADDRESS) ?: MerchantDefaults.RETURN_ADDRESS
        val labelFooter = repository.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE)
            ?: MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE
        val printRef = repository.getBooleanSetting(BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, true)

        val slipHdr = repository.getSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_NAME) ?: MerchantDefaults.STORE_NAME
        val slipTag = repository.getSetting(BackofficeSettingKeys.PACKING_SLIP_TAGLINE)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE) ?: MerchantDefaults.STORE_TAGLINE
        val slipInstr = repository.getSetting(BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS)
            ?: MerchantDefaults.PACKING_SLIP_INSTRUCTIONS
        val slipFoot = repository.getSetting(BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE)
            ?: MerchantDefaults.PACKING_SLIP_FOOTER_NOTE
        val remitHoldsOnly = repository.getBooleanSetting(BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, true)
        val showTaxOnSlip = repository.getBooleanSetting(BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, false)

        val emailTemplates = repository.loadEmailTemplatesConfig()
        val savedInvoicePrinter = repository.getSetting(BackofficeSettingKeys.PRINTER_INVOICE) ?: "SYSTEM_DEFAULT"
        val invPrefix = repository.getSetting(BackofficeSettingKeys.INVOICE_PREFIX) ?: "INV-"
        val invDueDays = repository.getIntSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, 7)
        val invVat = repository.getSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER) ?: ""
        val invBankName = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_NAME) ?: ""
        val invBankAccName = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME) ?: ""
        val invBankSort = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE) ?: ""
        val invBankAccNo = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER) ?: ""
        val invBankIban = repository.getSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN) ?: ""
        val invFoot = repository.getSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE)
            ?: MerchantDefaults.INVOICE_FOOTER_NOTE

        val showSold = repository.getBooleanSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, false)
        val archiveWindow = repository.getStringSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, "90")
        val autoBackupEnabled = repository.getBooleanSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED, true)
        val customAutoBackupDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim() ?: ""
        val autoBackupIntervalHours = repository.getIntSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS, 24).coerceIn(1, 720)
        val autoBackupMaxRetained = repository.getIntSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED, 14).coerceIn(1, 365)
        val encCfg = runCatchingNonFatal("SettingsViewModel", "Load backup encryption config", null) {
            repository.loadBackupEncryptionConfig()
        }
        backupController?.setEncryptionConfig(encCfg)
        val includeWarehouseInAuto = runCatchingNonFatal("SettingsViewModel", "Check warehouse backup flag", false) {
            repository.isBackupIncludeWarehouseEnabled()
        }
        val vaultEnabled = runCatchingNonFatal("SettingsViewModel", "Check storefront vault flag", false) {
            repository.isStorefrontVaultEnabled()
        }
        val vaultLastUploadedMs = runCatchingNonFatal("SettingsViewModel", "Read vault last upload timestamp", null) {
            repository.getVaultLastUploadedEpochMs()
        }
        runCatchingNonFatal("SettingsViewModel", "Apply auto-backup directory", Unit) {
            backupController?.setAutoBackupDirectory(customAutoBackupDir.ifBlank { null })
        }
        val backups = runCatchingNonFatal("SettingsViewModel", "List local backups", emptyList()) {
            backupController?.listLocalBackups().orEmpty()
        }
        val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
        lastBackupDiskScanMs = System.currentTimeMillis()
        val cachedPlugins = runCatchingNonFatal("SettingsViewModel", "Load cached plugins snapshot", emptyList()) {
            repository.getPluginsSnapshot()
        }
        val custCount = runCatchingNonFatal("SettingsViewModel", "Count storefront customers", 0L) {
            repository.countStorefrontCustomers()
        }
        val ordCount = runCatchingNonFatal("SettingsViewModel", "Count storefront orders", 0L) {
            repository.countStorefrontOrders()
        }
        val assetCount = runCatchingNonFatal("SettingsViewModel", "Count CMS assets", 0L) {
            repository.countCmsAssets()
        }
        val hasCfg = runCatchingNonFatal("SettingsViewModel", "Check storefront config snapshot", false) {
            repository.hasStorefrontConfigSnapshot()
        }
        val savedOcfImportPath = repository.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH)?.takeIf { it.isNotBlank() }
            ?: ""
        val savedShopExportPath = repository.getSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH)?.takeIf { it.isNotBlank() } ?: ""

        if (!preserveFeedback) {
            _feedbackState.value = SettingsFeedbackState()
        }
        _connectivityState.update {
            it.copy(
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
            )
        }
        _policiesState.update {
            it.copy(
                allowZeroPriceItems = allowZeroPrice,
                minimumBundleValue = minBundleVal,
                showSoldListingsTab = showSold,
                listingsArchiveWindow = archiveWindow,
                plugins = cachedPlugins.ifEmpty { it.plugins },
            )
        }
        _printersAndTemplatesState.update {
            it.copy(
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
                emailDispatchedSubject = emailTemplates.dispatchedSubject,
                emailDispatchedBody = emailTemplates.dispatchedBody,
                emailInvoiceSubject = emailTemplates.invoiceSubject,
                emailInvoiceBody = emailTemplates.invoiceBody,
                emailPaymentSubject = emailTemplates.paymentSubject,
                emailPaymentBody = emailTemplates.paymentBody,
                emailEnquirySubject = emailTemplates.enquiryReplySubject,
                emailEnquiryBody = emailTemplates.enquiryReplyBody,
            )
        }
        _driftAndArchiveState.update {
            it.copy(
                ocfImportPath = savedOcfImportPath,
                shopExportPath = savedShopExportPath,
            )
        }
        _backupVaultState.update {
            it.copy(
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
            )
        }

        if (url.isNotBlank() && token.isNotBlank()) {
            val pluginsRes = apiClient.getPlugins(url, token)
            val vaultStatusRes = apiClient.getVaultStatus(url, token)
            val remotePlugins = pluginsRes.getOrNull()
            if (remotePlugins != null && (cachedPlugins.isEmpty() || remotePlugins.any { it.isEnabled || it.config != null })) {
                repository.savePluginsSnapshot(remotePlugins)
            }
            _policiesState.update { current ->
                current.copy(plugins = remotePlugins ?: current.plugins)
            }
            _backupVaultState.update { current ->
                current.copy(storefrontVaultRemoteStatus = vaultStatusRes.getOrNull() ?: current.storefrontVaultRemoteStatus)
            }
            connectivityCoordinator.fetchAndCacheApiKeys(url, token)
        }
    }

    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
    ) = templatesAndPrintCoordinator.savePrinterSettings(documentPrinter, labelPrinter, invoicePrinter, outputMode)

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
        prefix, dueDays, vatNumber, bankName, accountName, sortCode, accountNumber, iban, footerNote,
    )

    fun testPrintInvoice() = templatesAndPrintCoordinator.testPrintInvoice()

    fun testPrint(printerName: String, isLabel: Boolean) =
        templatesAndPrintCoordinator.testPrint(printerName, isLabel)

    fun saveTemplateSettings(
        params: SaveTemplateSettingsParams,
        onSaved: (() -> Unit)? = null,
    ) = templatesAndPrintCoordinator.saveTemplateSettings(params, onSaved)

    @Deprecated("Use saveTemplateSettings(SaveTemplateSettingsParams, onSaved) instead.")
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
        params = SaveTemplateSettingsParams(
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
        ),
        onSaved = onSaved,
    )

    fun resetTemplatesToDefaults(onReset: (() -> Unit)? = null) =
        templatesAndPrintCoordinator.resetTemplatesToDefaults(onReset)

    fun printSamplePackingSlip() = templatesAndPrintCoordinator.printSamplePackingSlip()

    fun printSampleShippingLabel() = templatesAndPrintCoordinator.printSampleShippingLabel()

    fun loadPlugins() = policiesCoordinator.loadPlugins()

    fun activatePlugin(pluginId: String) = policiesCoordinator.activatePlugin(pluginId)

    fun updatePluginConfiguration(
        pluginId: String,
        config: kotlinx.serialization.json.JsonObject,
    ) = policiesCoordinator.updatePluginConfiguration(pluginId, config)

    fun validateAndSetDbPath(newPath: String, onChanged: (() -> Unit)? = null) =
        connectivityCoordinator.validateAndSetDbPath(newPath, onChanged)

    fun toggleAutostart(enabled: Boolean) = connectivityCoordinator.toggleAutostart(enabled)

    fun toggleDaemon(running: Boolean, onChanged: (() -> Unit)? = null) =
        connectivityCoordinator.toggleDaemon(running, onChanged)

    fun toggleAllowZeroPriceItems(allow: Boolean) = policiesCoordinator.toggleAllowZeroPriceItems(allow)

    fun setShowSoldListingsTab(enabled: Boolean) = policiesCoordinator.setShowSoldListingsTab(enabled)

    fun setListingsArchiveWindow(window: String) = policiesCoordinator.setListingsArchiveWindow(window)

    fun updateThresholdSettings(minBundleValue: Double) = policiesCoordinator.updateThresholdSettings(minBundleValue)

    fun savePublishingPolicies(
        minimumBundleValue: Double,
        onSaved: (() -> Unit)? = null,
    ) = policiesCoordinator.savePublishingPolicies(minimumBundleValue, onSaved)

    fun saveConnectivitySettings(
        params: SaveConnectivitySettingsParams,
        onSaved: (() -> Unit)? = null,
    ) = connectivityCoordinator.saveConnectivitySettings(params, onSaved)

    @Deprecated("Use saveConnectivitySettings(SaveConnectivitySettingsParams, onSaved) instead.")
    fun saveConnectivitySettings(
        url: String,
        token: String,
        intervalSeconds: Int,
        dbPath: String,
        minimumBundleValue: Double = _policiesState.value.minimumBundleValue,
        autoBackupEnabled: Boolean = _backupVaultState.value.autoBackupEnabled,
        customAutoBackupDir: String = _backupVaultState.value.customAutoBackupDir,
        autoBackupIntervalHours: Int = _backupVaultState.value.autoBackupIntervalHours,
        autoBackupMaxRetained: Int = _backupVaultState.value.autoBackupMaxRetained,
        onSaved: (() -> Unit)? = null,
    ) = connectivityCoordinator.saveConnectivitySettings(
        params = SaveConnectivitySettingsParams(
            url = url,
            token = token,
            intervalSeconds = intervalSeconds,
            dbPath = dbPath,
            minimumBundleValue = minimumBundleValue,
            autoBackupEnabled = autoBackupEnabled,
            customAutoBackupDir = customAutoBackupDir,
            autoBackupIntervalHours = autoBackupIntervalHours,
            autoBackupMaxRetained = autoBackupMaxRetained,
        ),
        onSaved = onSaved,
    )

    fun resetStorefrontAndBackoffice(
        flushOrders: Boolean = false,
        flushCustomers: Boolean = false,
        onResetComplete: (() -> Unit)? = null,
    ) = connectivityCoordinator.resetStorefrontAndBackoffice(flushOrders, flushCustomers, onResetComplete)

    fun testStorefrontConnection(
        urlOverride: String? = null,
        tokenOverride: String? = null,
    ) = connectivityCoordinator.testStorefrontConnection(urlOverride, tokenOverride)

    fun ensurePulseApiKey(
        url: String = _connectivityState.value.storefrontUrl,
        token: String = _connectivityState.value.storefrontToken,
    ) = connectivityCoordinator.ensurePulseApiKey(url, token)

    fun regenerateStorefrontApiKey(
        url: String = _connectivityState.value.storefrontUrl,
        currentToken: String = _connectivityState.value.storefrontToken,
    ) = connectivityCoordinator.regenerateStorefrontApiKey(url, currentToken)

    fun regeneratePulseApiKey(
        url: String = _connectivityState.value.storefrontUrl,
        currentToken: String = _connectivityState.value.storefrontToken,
    ) = connectivityCoordinator.regeneratePulseApiKey(url, currentToken)

    fun runDriftAudit() = driftAndArchiveCoordinator.runDriftAudit()

    fun reconcileCatalog() = driftAndArchiveCoordinator.reconcileCatalog()

    fun resolveAuditIssue(issue: AuditIssue, action: String) =
        driftAndArchiveCoordinator.resolveAuditIssue(issue, action)

    fun updateOcfImportPath(path: String) {
        _driftAndArchiveState.update { it.copy(ocfImportPath = path) }
    }

    fun updateShopExportPath(path: String) {
        _driftAndArchiveState.update { it.copy(shopExportPath = path) }
    }

    fun setShopExportIncludeImages(include: Boolean) {
        _driftAndArchiveState.update { it.copy(shopExportIncludeImages = include) }
    }

    fun setShopExportCreateZip(createZip: Boolean) {
        _driftAndArchiveState.update { it.copy(shopExportCreateZip = createZip) }
    }

    fun importOcfArchive(customPath: String? = null, onImported: (() -> Unit)? = null) =
        driftAndArchiveCoordinator.importOcfArchive(customPath, onImported)

    fun exportShopData(customDirectory: String? = null) =
        driftAndArchiveCoordinator.exportShopData(customDirectory)

    fun dismissKeyManagementFeedback() {
        _connectivityState.update { it.copy(keyManagementMessage = null) }
    }

    fun dismissFeedback() {
        _feedbackState.update { it.copy(feedbackMessage = null) }
    }

    fun openEncryptionSetupPrompt() = backupVaultCoordinator.openEncryptionSetupPrompt()

    fun dismissEncryptionSetupPrompt() = backupVaultCoordinator.dismissEncryptionSetupPrompt()

    fun suggestRecoveryPassphrase() = backupVaultCoordinator.suggestRecoveryPassphrase()

    fun setupBackupEncryption(
        passphrase: String,
        encryptLocalSnapshots: Boolean = _backupVaultState.value.encryptLocalSnapshots,
        kdfIterations: Int = 600_000,
        onConfigured: (() -> Unit)? = null,
    ) = backupVaultCoordinator.setupBackupEncryption(passphrase, encryptLocalSnapshots, kdfIterations, onConfigured)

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
    ) = backupVaultCoordinator.saveAutoBackupSettings(enabled, customDirectory, intervalHours, maxRetained, runIfDue)

    fun exportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean = _backupVaultState.value.isBackupEncryptionConfigured,
        includeWarehouseDatabases: Boolean = false,
        forceUnencrypted: Boolean = false,
    ) = backupVaultCoordinator.exportDatabaseBackup(destinationPath, encrypt, includeWarehouseDatabases, forceUnencrypted)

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
        backupPath, passphrase, restoreWarehouseDatabases, warehouseRestoreTargetDir, onRestored,
    )

    fun setStorefrontVaultEnabled(enabled: Boolean) =
        storefrontVaultCoordinator.setStorefrontVaultEnabled(enabled)

    fun uploadToStorefrontVaultNow() = storefrontVaultCoordinator.uploadToStorefrontVaultNow()

    fun restoreFromStorefrontVault(
        url: String = _connectivityState.value.storefrontUrl,
        token: String = _connectivityState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) = storefrontVaultCoordinator.restoreFromStorefrontVault(url, token, passphrase, onRestored)

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) = storefrontVaultCoordinator.rebuildStorefrontFromLocalMaster(onRebuilt)

    private companion object {
        const val BACKUP_DISK_SCAN_TTL_MS = 60_000L
    }
}
