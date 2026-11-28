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

import org.edranor.omnix.backoffice.util.getOrWarn

import kotlinx.coroutines.CoroutineDispatcher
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
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

class SettingsViewModel(
    private val engine: BackofficeEngine,
    private val autostartController: BackgroundServiceController? = null,
    private val documentPrinter: DocumentPrinter? = null,
    private val ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val backupController: DatabaseBackupController? = null,
    val capabilities: ClientCapabilities = ClientCapabilities(
        isRemoteEngine = false,
        supportsLocalPrinters = documentPrinter != null,
        supportsAirPrint = false,
        supportsLocalOmnixDesktop = true,
        supportsDirectFileSave = true,
    ),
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

    @kotlin.concurrent.Volatile
    private var lastBackupDiskScanMs: Long = 0L

    override fun close() {
        scope.cancel()
    }

    internal val templatesAndPrintCoordinator = SettingsTemplatesAndPrintCoordinator(
        engine = engine,
        documentPrinter = documentPrinter,
        capabilities = capabilities,
        scope = scope,
        state = _printersAndTemplatesState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
    )

    internal val driftAndArchiveCoordinator = SettingsDriftAndArchiveCoordinator(
        engine = engine,
        capabilities = capabilities,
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
        engine = engine,
        scope = scope,
        state = _policiesState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
    )

    internal val storefrontVaultCoordinator = SettingsStorefrontVaultCoordinator(
        engine = engine,
        backupController = backupController,
        scope = scope,
        state = _backupVaultState,
        connectivityState = connectivityState,
        feedbackState = _feedbackState,
        executeLoadSettings = ::executeLoadSettings,
    )

    internal val backupVaultCoordinator = SettingsBackupVaultCoordinator(
        engine = engine,
        documentPrinter = documentPrinter,
        backupController = backupController,
        capabilities = capabilities,
        scope = scope,
        state = _backupVaultState,
        connectivityState = connectivityState,
        printersAndTemplatesState = printersAndTemplatesState,
        feedbackState = _feedbackState,
        executeLoadSettings = ::executeLoadSettings,
        onEnableStorefrontVaultRequested = { storefrontVaultCoordinator.executeSetStorefrontVaultEnabled(true) },
    )

    internal val connectivityCoordinator = SettingsConnectivityCoordinator(
        engine = engine,
        autostartController = autostartController,
        backupController = backupController,
        capabilities = capabilities,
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
            val daemonPaused = engine.isDaemonPaused()
            val isWhAvailable = runCatchingNonFatal("SettingsViewModel", "Check warehouse availability", false) {
                engine.isWarehouseAvailable()
            }
            val dbNames = if (isWhAvailable) {
                runCatchingNonFatal("SettingsViewModel", "List warehouse databases", emptyList()) {
                    engine.getWarehouseDatabaseNames()
                }
            } else emptyList()
            val encCfg = runCatchingNonFatal("SettingsViewModel", "Load backup encryption config", null) {
                engine.loadBackupEncryptionConfig()
            }
            backupController?.setEncryptionConfig(encCfg)

            val nowMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
            val shouldScanDisk = includeHeavyDiskScan || (nowMs - lastBackupDiskScanMs >= BACKUP_DISK_SCAN_TTL_MS)
            val backups = if (shouldScanDisk) {
                runCatchingNonFatal("SettingsViewModel", "List daemon backups", emptyList()) {
                    engine.listDaemonBackups()
                }
            } else null
            val backupHealth = if (shouldScanDisk) {
                lastBackupDiskScanMs = nowMs
                backupVaultCoordinator.computeCurrentBackupHealth()
            } else null

            val custCount = runCatchingNonFatal("SettingsViewModel", "Count storefront customers", 0L) {
                engine.countStorefrontCustomers()
            }
            val ordCount = runCatchingNonFatal("SettingsViewModel", "Count storefront orders", 0L) {
                engine.countStorefrontOrders()
            }
            val assetCount = runCatchingNonFatal("SettingsViewModel", "Count CMS assets", 0L) {
                engine.countCmsAssets()
            }
            val hasCfg = runCatchingNonFatal("SettingsViewModel", "Check storefront config snapshot", false) {
                engine.hasStorefrontConfigSnapshot()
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

    private data class LoadedSettingsRemoteContext(
        val url: String,
        val token: String,
        val cachedPlugins: List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto>,
    )

    private suspend fun executeLoadSettings(preserveFeedback: Boolean = false) {
        if (!preserveFeedback) {
            _feedbackState.value = SettingsFeedbackState()
        }
        val remoteContext = loadConnectivityAndPoliciesSettings()
        loadPrintersTemplatesAndArchiveSettings()
        loadBackupAndMirrorSettings()
        refreshRemoteSettingsMetadata(remoteContext)
    }

    private suspend fun loadConnectivityAndPoliciesSettings(): LoadedSettingsRemoteContext {
        val url = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: "https://storefront.example.com"
        val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""
        val localIpcToken = engine.getSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN).orEmpty()
        val cachedPulseKey = engine.getSetting(BackofficeSettingKeys.PULSE_API_KEY) ?: ""
        val autoRotateDays = engine.getIntSetting(BackofficeSettingKeys.STOREFRONT_KEY_AUTO_ROTATE_DAYS, 0)
            .let { if (it in setOf(0, 30, 90, 180)) it else 0 }
        val interval = engine.getIntSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, 30)
        val savedPath = engine.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH)
        val resolved = engine.getWarehouseDatabasePath()
        val dbPath = savedPath?.takeIf { it.isNotBlank() } ?: resolved ?: "~/.local/share/omnix/omnix.db"

        engine.setWarehouseDatabasePath(dbPath)
        val isWhAvailable = engine.isWarehouseAvailable()
        val dbNames = if (isWhAvailable) engine.getWarehouseDatabaseNames() else emptyList()

        val autostartSupported = capabilities.supportsDaemonHostAutostart && (autostartController?.isAutostartSupported == true)
        val autostartEnabled = if (autostartSupported) autostartController.isAutostartEnabled() else false
        val command = if (autostartSupported) autostartController.getAutostartCommand() else null
        val allowZeroPrice = engine.getBooleanSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, false)
        val minBundleVal = engine.getMinimumBundleValue()
        val daemonPaused = engine.isDaemonPaused()
        val desktopNotifsEnabled = engine.getBooleanSetting(BackofficeSettingKeys.NOTIFICATIONS_DESKTOP_ENABLED, true)
        val emailAlertsEnabled = engine.getBooleanSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_ENABLED, false)
        val emailAlertsRecipient = engine.getSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_RECIPIENT).orEmpty()
        val emailAlertsScope = engine.getSetting(BackofficeSettingKeys.NOTIFICATIONS_EMAIL_SCOPE)
            ?.trim()?.uppercase()?.takeIf { it == "ALL" || it == "WARNINGS_ONLY" }
            ?: "ALL"
        val showSold = engine.getBooleanSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, false)
        val archiveWindow = engine.getStringSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, "90")
        val cachedPlugins = runCatchingNonFatal("SettingsViewModel", "Load cached plugins snapshot", emptyList()) {
            engine.getPluginsSnapshot()
        }
        val backofficePlugins = runCatchingNonFatal("SettingsViewModel", "Load BackOffice plugins", emptyList()) {
            engine.getBackofficePlugins()
        }
        val defaultExportDir = engine.getSetting(BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR).orEmpty()

        _connectivityState.update {
            it.copy(
                isRemoteEngine = capabilities.isRemoteEngine,
                keyManagementMessage = null,
                isKeyManagementError = false,
                storefrontUrl = url,
                storefrontToken = token,
                localIpcToken = localIpcToken,
                pulseApiKey = cachedPulseKey,
                storefrontKeyAutoRotateDays = autoRotateDays,
                syncIntervalSeconds = interval,
                warehouseDbPath = dbPath,
                isDaemonRunning = !daemonPaused,
                isAutostartSupported = autostartSupported,
                isAutostartEnabled = autostartEnabled,
                autostartCommand = command,
                isWarehouseConnected = isWhAvailable,
                connectedDatabases = dbNames,
                desktopNotificationsEnabled = desktopNotifsEnabled,
                emailAlertsEnabled = emailAlertsEnabled,
                emailAlertsRecipient = emailAlertsRecipient,
                emailAlertsScope = emailAlertsScope,
            )
        }
        _policiesState.update {
            it.copy(
                allowZeroPriceItems = allowZeroPrice,
                minimumBundleValue = minBundleVal,
                showSoldListingsTab = showSold,
                listingsArchiveWindow = archiveWindow,
                plugins = cachedPlugins.ifEmpty { it.plugins },
                backofficePlugins = backofficePlugins,
                defaultReportExportDir = defaultExportDir,
            )
        }
        return LoadedSettingsRemoteContext(url = url, token = token, cachedPlugins = cachedPlugins)
    }

    private suspend fun loadPrintersTemplatesAndArchiveSettings() {
        val detectedPrinters = if (capabilities.supportsLocalPrinters) {
            documentPrinter?.getAvailablePrinters() ?: emptyList()
        } else {
            emptyList()
        }
        val daemonPrinters = if (capabilities.isRemoteEngine) {
            runCatchingNonFatal("SettingsViewModel", "Query daemon host printers", emptyList()) {
                engine.getDaemonPrinters()
            }.filter { it.isNotBlank() }.distinct()
        } else {
            emptyList()
        }
        val savedPrintTarget = PrintTarget.resolveEffective(
            savedSetting = engine.getSetting(BackofficeSettingKeys.PRINT_TARGET),
            isRemoteEngine = capabilities.isRemoteEngine,
            daemonPrinters = daemonPrinters,
        )
        val savedDocPrinter = engine.getSetting(BackofficeSettingKeys.PRINTER_DOCUMENT) ?: "SYSTEM_DEFAULT"
        val savedLabelPrinter = engine.getSetting(BackofficeSettingKeys.PRINTER_LABEL) ?: "SYSTEM_DEFAULT"
        val savedOutputMode = engine.getSetting(BackofficeSettingKeys.PRINT_OUTPUT_MODE) ?: "VIEWER"

        val returnEnabled = engine.getBooleanSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ENABLED, true)
        val returnName = engine.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_NAME)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME) ?: MerchantDefaults.STORE_NAME
        val returnAddr = engine.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_RETURN_ADDRESS)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.SELLER_POSTAL_ADDRESS) ?: MerchantDefaults.RETURN_ADDRESS
        val labelFooter = engine.getSetting(BackofficeSettingKeys.SHIPPING_LABEL_FOOTER_NOTE)
            ?: MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE
        val printRef = engine.getBooleanSetting(BackofficeSettingKeys.SHIPPING_LABEL_PRINT_ORDER_REF, true)

        val slipHdr = engine.getSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME) ?: MerchantDefaults.STORE_NAME
        val slipTag = engine.getSetting(BackofficeSettingKeys.PACKING_SLIP_TAGLINE)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE) ?: MerchantDefaults.STORE_TAGLINE
        val slipInstr = engine.getSetting(BackofficeSettingKeys.PACKING_SLIP_INSTRUCTIONS)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.SELLER_PAYMENT_INSTRUCTIONS)
            ?: MerchantDefaults.PACKING_SLIP_INSTRUCTIONS
        val slipFoot = engine.getSetting(BackofficeSettingKeys.PACKING_SLIP_FOOTER_NOTE)
            ?: MerchantDefaults.PACKING_SLIP_FOOTER_NOTE
        val remitHoldsOnly = engine.getBooleanSetting(BackofficeSettingKeys.PACKING_SLIP_REMITTANCE_HOLDS_ONLY, true)
        val showTaxOnSlip = engine.getBooleanSetting(BackofficeSettingKeys.PACKING_SLIP_SHOW_TAX, false)

        val emailTemplates = engine.loadEmailTemplatesConfig()
        val savedInvoicePrinter = engine.getSetting(BackofficeSettingKeys.PRINTER_INVOICE) ?: "SYSTEM_DEFAULT"
        val invPrefix = engine.getSetting(BackofficeSettingKeys.INVOICE_PREFIX) ?: "INV-"
        val invDueDays = engine.getIntSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, 7)
        val invVat = engine.getSetting(BackofficeSettingKeys.INVOICE_VAT_NUMBER) ?: ""
        val invBankName = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_NAME) ?: ""
        val invBankAccName = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NAME) ?: ""
        val invBankSort = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_SORT_CODE) ?: ""
        val invBankAccNo = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_ACCOUNT_NUMBER) ?: ""
        val invBankIban = engine.getSetting(BackofficeSettingKeys.INVOICE_BANK_IBAN) ?: ""
        val invFoot = engine.getSetting(BackofficeSettingKeys.INVOICE_FOOTER_NOTE)
            ?: MerchantDefaults.INVOICE_FOOTER_NOTE

        val savedOcfImportPath = engine.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH)?.takeIf { it.isNotBlank() }
            ?: engine.getSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH)?.takeIf { it.isNotBlank() }
            ?: ""
        val savedShopExportPath = engine.getSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH)?.takeIf { it.isNotBlank() } ?: ""

        _printersAndTemplatesState.update {
            it.copy(
                availablePrinters = detectedPrinters,
                daemonPrinters = daemonPrinters,
                printTarget = savedPrintTarget,
                supportsLocalPrinters = capabilities.supportsLocalPrinters,
                supportsAirPrint = capabilities.supportsAirPrint,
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
        if (!capabilities.isRemoteEngine) {
            _driftAndArchiveState.update {
                it.copy(
                    ocfImportPath = savedOcfImportPath,
                    shopExportPath = savedShopExportPath,
                )
            }
        }
    }

    private suspend fun loadBackupAndMirrorSettings() {
        val autoBackupEnabled = engine.getBooleanSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED, true)
        val customAutoBackupDir = engine.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim() ?: ""
        val autoBackupIntervalHours = engine.getIntSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS, 24).coerceIn(1, 720)
        val autoBackupMaxRetained = engine.getIntSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED, 14).coerceIn(1, 365)
        val encCfg = runCatchingNonFatal("SettingsViewModel", "Load backup encryption config", null) {
            engine.loadBackupEncryptionConfig()
        }
        backupController?.setEncryptionConfig(encCfg)
        val includeWarehouseInAuto = runCatchingNonFatal("SettingsViewModel", "Check warehouse backup flag", false) {
            engine.isBackupIncludeWarehouseEnabled()
        }
        val vaultEnabled = runCatchingNonFatal("SettingsViewModel", "Check storefront vault flag", false) {
            engine.isStorefrontVaultEnabled()
        }
        val vaultLastUploadedMs = runCatchingNonFatal("SettingsViewModel", "Read vault last upload timestamp", null) {
            engine.getVaultLastUploadedEpochMs()
        }
        runCatchingNonFatal("SettingsViewModel", "Apply auto-backup directory", Unit) {
            backupController?.setAutoBackupDirectory(customAutoBackupDir.ifBlank { null })
        }
        val daemonBackupInfo = runCatchingNonFatal("SettingsViewModel", "Load daemon backup config", null) {
            engine.getDaemonBackupConfigInfo()
        }
        val backups = runCatchingNonFatal("SettingsViewModel", "List daemon backups", emptyList()) {
            engine.listDaemonBackups()
        }
        val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
        lastBackupDiskScanMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
        val custCount = runCatchingNonFatal("SettingsViewModel", "Count storefront customers", 0L) {
            engine.countStorefrontCustomers()
        }
        val ordCount = runCatchingNonFatal("SettingsViewModel", "Count storefront orders", 0L) {
            engine.countStorefrontOrders()
        }
        val assetCount = runCatchingNonFatal("SettingsViewModel", "Count CMS assets", 0L) {
            engine.countCmsAssets()
        }
        val hasCfg = runCatchingNonFatal("SettingsViewModel", "Check storefront config snapshot", false) {
            engine.hasStorefrontConfigSnapshot()
        }

        _backupVaultState.update {
            it.copy(
                databasePath = daemonBackupInfo?.databasePath?.ifBlank { null } ?: backupController?.databasePath ?: "",
                autoBackupDirPath = daemonBackupInfo?.autoBackupDirectoryPath?.ifBlank { null }
                    ?: backupController?.autoBackupDirectoryPath
                    ?: "",
                defaultAutoBackupDirPath = daemonBackupInfo?.defaultAutoBackupDirectoryPath?.ifBlank { null }
                    ?: backupController?.defaultAutoBackupDirectoryPath
                    ?: "",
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
    }

    private suspend fun refreshRemoteSettingsMetadata(context: LoadedSettingsRemoteContext) {
        if (context.url.isBlank() || context.token.isBlank()) return
        val pluginsRes = engine.getRemotePlugins(context.url, context.token)
        val vaultStatusRes = engine.getRemoteVaultStatus(context.url, context.token)
        val remotePlugins = pluginsRes.getOrWarn("SettingsViewModel", "Failed to refresh remote plugins")
        if (remotePlugins != null && (context.cachedPlugins.isEmpty() || remotePlugins.any { it.isEnabled || it.config != null })) {
            engine.savePluginsSnapshot(remotePlugins)
        }
        _policiesState.update { current ->
            current.copy(plugins = remotePlugins ?: current.plugins)
        }
        val remoteVaultStatus = vaultStatusRes.getOrWarn("SettingsViewModel", "Failed to refresh remote vault status")
        _backupVaultState.update { current ->
            current.copy(storefrontVaultRemoteStatus = remoteVaultStatus ?: current.storefrontVaultRemoteStatus)
        }
        connectivityCoordinator.fetchAndCacheApiKeys(context.url, context.token)
    }

    fun savePrinterSettings(
        documentPrinter: String,
        labelPrinter: String,
        invoicePrinter: String = "SYSTEM_DEFAULT",
        outputMode: String,
        printTarget: PrintTarget = _printersAndTemplatesState.value.printTarget,
    ) = templatesAndPrintCoordinator.savePrinterSettings(documentPrinter, labelPrinter, invoicePrinter, outputMode, printTarget)

    fun saveInvoiceSettings(params: SaveInvoiceSettingsParams) =
        templatesAndPrintCoordinator.saveInvoiceSettings(params)

    fun testPrintInvoice(
        printerNameOverride: String? = null,
        outputModeOverride: String? = null,
        printTargetOverride: PrintTarget? = null,
    ) = templatesAndPrintCoordinator.testPrintInvoice(
        printerNameOverride = printerNameOverride,
        outputModeOverride = outputModeOverride,
        printTargetOverride = printTargetOverride,
    )

    fun testPrint(
        printerName: String,
        isLabel: Boolean,
        outputModeOverride: String? = null,
        printTargetOverride: PrintTarget? = null,
    ) = templatesAndPrintCoordinator.testPrint(
        printerName = printerName,
        isLabel = isLabel,
        outputModeOverride = outputModeOverride,
        printTargetOverride = printTargetOverride,
    )

    fun saveTemplateSettings(
        params: SaveTemplateSettingsParams,
        onSaved: (() -> Unit)? = null,
    ) = templatesAndPrintCoordinator.saveTemplateSettings(params, onSaved)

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

    fun loadBackofficePlugins() = policiesCoordinator.loadBackofficePlugins()

    fun setBackofficePluginEnabled(pluginId: String, enabled: Boolean) =
        policiesCoordinator.setBackofficePluginEnabled(pluginId, enabled)

    fun updateBackofficePluginConfiguration(
        pluginId: String,
        config: kotlinx.serialization.json.JsonObject,
    ) = policiesCoordinator.updateBackofficePluginConfiguration(pluginId, config)

    fun saveDefaultReportExportDir(directory: String) =
        policiesCoordinator.saveDefaultReportExportDir(directory)

    fun registerCustomBackofficePlugin(descriptor: org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor) =
        policiesCoordinator.registerCustomBackofficePlugin(descriptor)

    fun removeCustomBackofficePlugin(pluginId: String) =
        policiesCoordinator.removeCustomBackofficePlugin(pluginId)

    fun validateAndSetDbPath(newPath: String, onChanged: (() -> Unit)? = null) =
        connectivityCoordinator.validateAndSetDbPath(newPath, onChanged)

    fun toggleAutostart(enabled: Boolean) = connectivityCoordinator.toggleAutostart(enabled)

    fun saveNotificationSettings(
        desktopEnabled: Boolean,
        emailEnabled: Boolean,
        emailRecipient: String,
        emailScope: String,
    ) {
        scope.launch {
            val cleanRecipient = emailRecipient.trim()
            val cleanScope = if (emailScope.equals("WARNINGS_ONLY", ignoreCase = true)) "WARNINGS_ONLY" else "ALL"
            engine.saveSettingsBatch(
                mapOf(
                    BackofficeSettingKeys.NOTIFICATIONS_DESKTOP_ENABLED to desktopEnabled.toString(),
                    BackofficeSettingKeys.NOTIFICATIONS_EMAIL_ENABLED to emailEnabled.toString(),
                    BackofficeSettingKeys.NOTIFICATIONS_EMAIL_RECIPIENT to cleanRecipient,
                    BackofficeSettingKeys.NOTIFICATIONS_EMAIL_SCOPE to cleanScope,
                ),
            )
            _connectivityState.update {
                it.copy(
                    desktopNotificationsEnabled = desktopEnabled,
                    emailAlertsEnabled = emailEnabled,
                    emailAlertsRecipient = cleanRecipient,
                    emailAlertsScope = cleanScope,
                )
            }
            _feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Notification preferences saved.",
                isError = false,
            )
        }
    }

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

    fun resetStorefrontAndBackoffice(
        flushOrders: Boolean = false,
        flushCustomers: Boolean = false,
        createSafetyBackup: Boolean = true,
        onResetComplete: (() -> Unit)? = null,
    ) = connectivityCoordinator.resetStorefrontAndBackoffice(
        flushOrders = flushOrders,
        flushCustomers = flushCustomers,
        createSafetyBackup = createSafetyBackup,
        onResetComplete = onResetComplete,
    )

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

    fun updateStorefrontKeyAutoRotateDays(days: Int) =
        connectivityCoordinator.updateStorefrontKeyAutoRotateDays(days)

    fun regeneratePulseApiKey(
        url: String = _connectivityState.value.storefrontUrl,
        currentToken: String = _connectivityState.value.storefrontToken,
    ) = connectivityCoordinator.regeneratePulseApiKey(url, currentToken)

    fun runDriftAudit() = driftAndArchiveCoordinator.runDriftAudit()

    fun reconcileCatalog() = driftAndArchiveCoordinator.reconcileCatalog()

    fun resolveAuditIssue(issue: AuditIssue, action: String) =
        driftAndArchiveCoordinator.resolveAuditIssue(issue, action)

    fun openItemInOmnix(inventoryItemId: String?, sku: String? = null) =
        driftAndArchiveCoordinator.openItemInOmnix(inventoryItemId, sku)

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

    fun prepareRestoreBackup(
        backupPath: String,
        isDaemonHostedSnapshot: Boolean = false,
    ) = backupVaultCoordinator.prepareRestoreBackup(backupPath, isDaemonHostedSnapshot)

    fun dismissPendingRestore() = backupVaultCoordinator.dismissPendingRestore()

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        isDaemonHostedSnapshot: Boolean = false,
        onRestored: (() -> Unit)? = null,
    ) = backupVaultCoordinator.restoreDatabaseFromBackup(
        backupPath, passphrase, restoreWarehouseDatabases, warehouseRestoreTargetDir, isDaemonHostedSnapshot, onRestored,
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
