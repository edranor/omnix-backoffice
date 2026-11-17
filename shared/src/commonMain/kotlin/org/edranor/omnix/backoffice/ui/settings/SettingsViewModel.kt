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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.export.ShopDataExporter
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.time.LocalDate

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

sealed class PendingBackupEncryptionAction {
    data class SaveAutoBackup(
        val enabled: Boolean,
        val customDirectory: String,
        val intervalHours: Int,
        val maxRetained: Int,
        val runIfDue: Boolean,
    ) : PendingBackupEncryptionAction()

    data object EnableStorefrontVault : PendingBackupEncryptionAction()

    data class ExportEncryptedBackup(
        val destinationPath: String,
        val includeWarehouseDatabases: Boolean,
    ) : PendingBackupEncryptionAction()
}

data class UnencryptedExportWarningState(
    val destinationPath: String,
    val includeWarehouseDatabases: Boolean,
    val topology: BackupStorageTopology,
)

data class PendingRestoreInspection(
    val backupPath: String,
    val validation: BackupValidationResult,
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
    val pulseApiKey: String = "",
    val pulseKeySource: String = "none",
    val storefrontKeySource: String = "env",
    val isRotatingStorefrontKey: Boolean = false,
    val isRotatingPulseKey: Boolean = false,
    val keyManagementMessage: String? = null,
    val isKeyManagementError: Boolean = false,
    val storefrontKeyRotationCount: Int = 0,
    val pulseKeyRotationCount: Int = 0,
    val syncIntervalSeconds: Int = 30,
    val connectionStatus: String = "IDLE", // IDLE, TESTING, ONLINE, ERROR
    val connectionError: String? = null,
    val isAuditing: Boolean = false,
    val auditIssues: List<AuditIssue> = emptyList(),
    val allowZeroPriceItems: Boolean = false,
    val minimumBundleValue: Double = 5.00,
    val isResettingStorefront: Boolean = false,
    val adapterCapabilities: List<StoreCapabilities> = emptyList(),
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
    val availablePrinters: List<String> = emptyList(),
    val documentPrinter: String = "SYSTEM_DEFAULT",
    val labelPrinter: String = "SYSTEM_DEFAULT",
    val printerInvoice: String = "SYSTEM_DEFAULT",
    val printOutputMode: String = "VIEWER", // "VIEWER" (Preview in PDF App) or "DIRECT" (Direct spooling)
    val isTestingPrinter: Boolean = false,
    // Invoicing Configuration
    val invoicePrefix: String = "INV-",
    val invoiceDueDays: Int = 7,
    val invoiceVatNumber: String = "",
    val invoiceBankName: String = "",
    val invoiceBankAccountName: String = "",
    val invoiceBankSortCode: String = "",
    val invoiceBankAccountNumber: String = "",
    val invoiceBankIban: String = "",
    val invoiceFooterNote: String = "Payment due within 7 days. Please quote invoice number as payment reference.",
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
    val ocfImportPath: String = "",
    val shopExportPath: String = "",
    val shopExportIncludeImages: Boolean = false,
    val shopExportCreateZip: Boolean = false,
    val isExportingShopData: Boolean = false,
    // Plugins (Shipping & Tax)
    val plugins: List<PluginStateDto> = emptyList(),
    val isLoadingPlugins: Boolean = false,
    val isSavingPlugin: Boolean = false,
    // Listings & Archive Preferences
    val showSoldListingsTab: Boolean = false,
    val listingsArchiveWindow: String = "90", // "30", "60", "90", "365", "ALL"
    // Local Database Backup & Disaster Recovery
    val databasePath: String = "",
    val autoBackupDirPath: String = "",
    val defaultAutoBackupDirPath: String = "",
    val autoBackupEnabled: Boolean = true,
    val customAutoBackupDir: String = "",
    val autoBackupIntervalHours: Int = 24,
    val autoBackupMaxRetained: Int = 14,
    val localBackups: List<BackupFileInfo> = emptyList(),
    val mirroredCustomerCount: Long = 0L,
    val mirroredOrderCount: Long = 0L,
    val mirroredCmsAssetCount: Long = 0L,
    val hasStorefrontConfigSnapshot: Boolean = false,
    val isBackingUpDatabase: Boolean = false,
    val isRestoringDatabase: Boolean = false,
    val isRebuildingStorefront: Boolean = false,
    // Tiered Backup Encryption, Topology & Zero-Knowledge Storefront Vault
    val isBackupEncryptionConfigured: Boolean = false,
    val backupKeyFingerprint: String? = null,
    val encryptLocalSnapshots: Boolean = false,
    val includeWarehouseInAutoBackups: Boolean = false,
    val backupHealth: BackupHealthSummary = BackupHealthSummary(),
    val showEncryptionSetupPrompt: Boolean = false,
    val suggestedRecoveryPassphrase: String = "",
    val pendingEncryptionAction: PendingBackupEncryptionAction? = null,
    val pendingUnencryptedExportWarning: UnencryptedExportWarningState? = null,
    val pendingRestoreInspection: PendingRestoreInspection? = null,
    val isInspectingRestoreBackup: Boolean = false,
    val isSettingUpEncryption: Boolean = false,
    val isGeneratingRecoverySheet: Boolean = false,
    val storefrontVaultEnabled: Boolean = false,
    val storefrontVaultLastUploadedEpochMs: Long? = null,
    val isUploadingToVault: Boolean = false,
    val isRestoringFromVault: Boolean = false,
    val storefrontVaultRemoteStatus: VaultSnapshotStatusDto? = null,
)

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

    init {
        loadSettings()
    }

    private suspend fun computeCurrentBackupHealth(): BackupHealthSummary {
        return try {
            backupController?.computeBackupHealth(
                lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
                vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
            ) ?: BackupHealthSummary(
                isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
            )
        } catch (_: Exception) {
            BackupHealthSummary(
                isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
            )
        }
    }

    private fun isLeavingDefaultBackupDir(cleanDir: String): Boolean {
        if (cleanDir.isBlank()) return false
        val defaultPath = backupController?.defaultAutoBackupDirectoryPath?.takeIf { it.isNotBlank() } ?: return true
        return try {
            File(expandUserHomePath(cleanDir)).canonicalFile != File(defaultPath).canonicalFile
        } catch (_: Exception) {
            cleanDir != defaultPath
        }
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
            val backupHealth = computeCurrentBackupHealth()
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
        val backupHealth = computeCurrentBackupHealth()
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
    ) {
        scope.launch {
            repository.setSetting("printer_document", documentPrinter)
            repository.setSetting("printer_label", labelPrinter)
            repository.setSetting("printer_invoice", invoicePrinter)
            repository.setSetting("print_output_mode", outputMode)
            _uiState.update {
                it.copy(
                    documentPrinter = documentPrinter,
                    labelPrinter = labelPrinter,
                    printerInvoice = invoicePrinter,
                    printOutputMode = outputMode,
                    feedbackMessage = "Printer configuration saved successfully.",
                    isError = false,
                )
            }
        }
    }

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
    ) {
        scope.launch {
            repository.setSetting("invoice_prefix", prefix.trim())
            repository.setSetting("invoice_due_days", dueDays.toString())
            repository.setSetting("invoice_vat_number", vatNumber.trim())
            repository.setSetting("invoice_bank_name", bankName.trim())
            repository.setSetting("invoice_bank_account_name", accountName.trim())
            repository.setSetting("invoice_bank_sort_code", sortCode.trim())
            repository.setSetting("invoice_bank_account_number", accountNumber.trim())
            repository.setSetting("invoice_bank_iban", iban.trim())
            repository.setSetting("invoice_footer_note", footerNote.trim())

            _uiState.update {
                it.copy(
                    invoicePrefix = prefix.trim(),
                    invoiceDueDays = dueDays,
                    invoiceVatNumber = vatNumber.trim(),
                    invoiceBankName = bankName.trim(),
                    invoiceBankAccountName = accountName.trim(),
                    invoiceBankSortCode = sortCode.trim(),
                    invoiceBankAccountNumber = accountNumber.trim(),
                    invoiceBankIban = iban.trim(),
                    invoiceFooterNote = footerNote.trim(),
                    feedbackMessage = "Customer invoicing options successfully saved.",
                    isError = false,
                )
            }
        }
    }

    fun testPrintInvoice() {
        scope.launch {
            val sampleItems = listOf(
                OrderSlipLineItem(sku = "SAMPLE-INV-1", title = "1887 Victoria Double Florin Roman I", price = 85.00),
                OrderSlipLineItem(sku = "SAMPLE-INV-2", title = "1902 Edward VII Crown VF", price = 65.00),
            )
            val bankDetails = buildString {
                val bName = _uiState.value.invoiceBankName.takeIf { it.isNotBlank() } ?: "Barclays Bank UK"
                val accName = _uiState.value.invoiceBankAccountName.takeIf { it.isNotBlank() } ?: "Sample Coin Shop"
                val sort = _uiState.value.invoiceBankSortCode.takeIf { it.isNotBlank() } ?: "20-00-00"
                val acc = _uiState.value.invoiceBankAccountNumber.takeIf { it.isNotBlank() } ?: "12345678"
                append("Bank: $bName  |  Account Name: $accName\n")
                append("Sort Code: $sort  |  Account Number: $acc")
                val iban = _uiState.value.invoiceBankIban
                if (iban.isNotBlank()) append("  |  IBAN: $iban")
            }
            val sampleData = OrderSlipData(
                storeName = _uiState.value.packingSlipHeader.ifBlank { "Sample Coin Shop" },
                storeTagline = _uiState.value.packingSlipTagline,
                sellerPostalAddress = _uiState.value.shippingLabelReturnAddress,
                reservationId = "sample_inv_001",
                date = java.time.LocalDate.now().toString(),
                sku = "SAMPLE-INV-1",
                specimenTitle = "1887 Victoria Double Florin Roman I",
                agreedPrice = 150.0,
                postageAmount = 4.50,
                currency = "GBP",
                buyerName = "Arthur Pendelton",
                buyerPostalAddress = "10 Downing Street\nLondon\nSW1A 2AA",
                paymentMethod = "INVOICE",
                paymentReference = "SAMPLE-1001",
                holdExpiresAt = java.time.LocalDate.now().plusDays(_uiState.value.invoiceDueDays.toLong()).toString(),
                lineItems = sampleItems,
                orderRef = "SAMPLE-1001",
                isPaid = false,
                isInvoice = true,
                invoiceNumber = "${_uiState.value.invoicePrefix}SAMPLE-1001",
                invoiceDate = java.time.LocalDate.now().toString(),
                invoiceDueDate = java.time.LocalDate.now().plusDays(_uiState.value.invoiceDueDays.toLong()).toString(),
                vatRegistrationNumber = _uiState.value.invoiceVatNumber.ifBlank { null },
                bankDetails = bankDetails,
                invoiceFooterNote = _uiState.value.invoiceFooterNote,
            )
            val printerSetting = _uiState.value.printerInvoice.takeIf { it != "SYSTEM_DEFAULT" }
                ?: _uiState.value.documentPrinter
            val isDirect = _uiState.value.printOutputMode == "DIRECT"
            val ok = documentPrinter?.printInvoicePdf(sampleData, printerSetting, isDirect) ?: false
            _uiState.update {
                it.copy(
                    feedbackMessage = if (ok) "Sample commercial invoice generated & opened." else "Could not generate sample invoice PDF.",
                    isError = !ok,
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
            if (autoBackupEnabled && isLeavingDefaultBackupDir(cleanAutoDir) && repository.loadBackupEncryptionConfig() == null) {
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
                applyAutoBackupConfiguration(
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
                } catch (_: Exception) {}
            }

            val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
            val resolvedBackupDir = backupController?.autoBackupDirectoryPath ?: _uiState.value.autoBackupDirPath
            val backupHealth = computeCurrentBackupHealth()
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
                            description = "Listing on storefront is missing a local item link.",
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
                            description = "Remote listing (${remote.sku ?: remote.item?.title ?: "unassigned"}) is not found in Omnix DB.",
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
                                feedbackMessage = "Listing ${issue.sku?.takeIf { it.isNotBlank() } ?: issue.title} forced inactive.",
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

    fun importOcfArchive(customPath: String? = null, onImported: (() -> Unit)? = null) {
        scope.launch {
            val rawInput = (customPath ?: _uiState.value.ocfImportPath).trim()
            val targetPath = expandUserHomePath(rawInput)
            val file = File(targetPath)
            if (targetPath.isBlank() || !file.exists() || !file.isFile) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "OCF import file not found at: ${targetPath.ifBlank { "(none)" }}",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isImportingArchive = true,
                    ocfImportPath = file.absolutePath,
                    feedbackMessage = "Importing Omnix Common Format (OCF) commerce data...",
                    isError = false,
                )
            }

            try {
                val rawJson = file.readText()
                val existingListingsBySku = repository.getAllListings().associateBy { it.sku }
                val mirrorSummary = OcfArchiveParser.applyToLocalMirror(
                    rawJson = rawJson,
                    warehouseGateway = warehouseGateway,
                    existingListingsBySku = existingListingsBySku,
                    existingConfig = repository.getStorefrontConfigSnapshot(),
                    upsertCustomers = { repository.upsertStorefrontCustomers(it) },
                    upsertOrders = { repository.upsertStorefrontOrders(it) },
                    saveConfig = { repository.saveStorefrontConfigSnapshot(it) },
                )
                val parsed = mirrorSummary.parsed
                orchestrator?.reloadLocalMirrors()
                repository.setSetting("ocf_import_path", file.absolutePath)

                val custCount = repository.countStorefrontCustomers()
                val ordCount = repository.countStorefrontOrders()

                val baseUrl = repository.getSetting("storefront_url")?.trim().orEmpty()
                val token = repository.getSetting("storefront_token")?.trim().orEmpty()
                val canPushRemote = baseUrl.isNotBlank() &&
                    !baseUrl.contains("example.com", ignoreCase = true) &&
                    token.isNotBlank()

                if (canPushRemote) {
                    val remoteRes = apiClient.importOcfArchive(baseUrl, token, rawJson)
                    if (remoteRes.isFailure) {
                        _uiState.update {
                            it.copy(
                                isImportingArchive = false,
                                mirroredCustomerCount = custCount,
                                mirroredOrderCount = ordCount,
                                feedbackMessage = "Imported +${parsed.customers.size} customer(s) and +${parsed.orders.size} order(s) into local BackOffice mirror, but Storefront push failed: ${remoteRes.exceptionOrNull()?.message}",
                                isError = false,
                            )
                        }
                        onImported?.invoke()
                        return@launch
                    }
                    val summary = remoteRes.getOrThrow()
                    orchestrator?.pushSyncHeartbeat(
                        baseUrl = baseUrl,
                        token = token,
                        syncStatus = "ok",
                        lastSummary = "Imported OCF archive",
                    )
                    val pageSuffix = if (summary.updatedPages || mirrorSummary.updatedLocalPages) ", updated CMS pages" else ""
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            mirroredCustomerCount = custCount,
                            mirroredOrderCount = ordCount,
                            feedbackMessage = "OCF imported! Local mirror: +${parsed.customers.size} customer(s), +${parsed.orders.size} order(s). Storefront: +${summary.importedCustomers} customer(s), +${summary.importedOrders} order(s) (${summary.importedItems} items)$pageSuffix.",
                            isError = false,
                        )
                    }
                } else {
                    val pageSuffix = if (mirrorSummary.updatedLocalPages) ", updated local CMS pages" else ""
                    _uiState.update {
                        it.copy(
                            isImportingArchive = false,
                            mirroredCustomerCount = custCount,
                            mirroredOrderCount = ordCount,
                            feedbackMessage = "OCF imported offline into local BackOffice mirror (+${parsed.customers.size} customer(s), +${parsed.orders.size} order(s)$pageSuffix).",
                            isError = false,
                        )
                    }
                }
                onImported?.invoke()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isImportingArchive = false,
                        feedbackMessage = "Failed to import OCF archive: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun exportShopData(customDirectory: String? = null) {
        scope.launch {
            val rawDir = (customDirectory ?: _uiState.value.shopExportPath).trim()
            val expandedDir = expandUserHomePath(rawDir)
            if (expandedDir.isBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Choose an export destination folder before exporting shop data.",
                        isError = true,
                    )
                }
                return@launch
            }

            val stateSnapshot = _uiState.value
            _uiState.update {
                it.copy(
                    isExportingShopData = true,
                    shopExportPath = expandedDir,
                    feedbackMessage = "Exporting Open Shop Data (OCF, CSVs, and Markdown pages)...",
                    isError = false,
                )
            }

            try {
                val exporter = ShopDataExporter(repository = repository, warehouseGateway = warehouseGateway)
                val result = exporter.export(
                    ShopExportOptions(
                        outputDirectory = expandedDir,
                        includeImages = stateSnapshot.shopExportIncludeImages,
                        createZipArchive = stateSnapshot.shopExportCreateZip,
                    ),
                )
                repository.setSetting("shop_export_path", expandedDir)
                val imgPart = if (result.imageCount > 0) ", ${result.imageCount} image(s)" else ""
                _uiState.update {
                    it.copy(
                        isExportingShopData = false,
                        feedbackMessage = "Open Shop Data exported to ${result.outputPath} (${result.productCount} item(s), ${result.customerCount} customer(s), ${result.orderCount} order(s), ${result.pageCount} page(s)$imgPart).",
                        isError = false,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isExportingShopData = false,
                        feedbackMessage = "Failed to export shop data: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun dismissKeyManagementFeedback() {
        _uiState.update { it.copy(keyManagementMessage = null) }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private fun applyAutoBackupConfiguration(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
    ): String? {
        val cleanDir = customDirectory.trim()
        if (cleanDir.isNotEmpty()) {
            val candidate = File(expandUserHomePath(cleanDir))
            if (candidate.exists() && !candidate.isDirectory) {
                return "Auto-backup destination must be a folder, not a file."
            }
        }
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)
        repository.setSetting("auto_backup_enabled", enabled.toString())
        repository.setSetting("auto_backup_dir", cleanDir)
        repository.setSetting("auto_backup_interval_hours", cleanHours.toString())
        repository.setSetting("auto_backup_max_retained", cleanRetained.toString())
        backupController?.setAutoBackupDirectory(cleanDir.ifBlank { null })
        return null
    }

    fun openEncryptionSetupPrompt() {
        _uiState.update {
            it.copy(
                showEncryptionSetupPrompt = true,
                suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                pendingEncryptionAction = null,
            )
        }
    }

    fun dismissEncryptionSetupPrompt() {
        _uiState.update {
            it.copy(
                showEncryptionSetupPrompt = false,
                pendingEncryptionAction = null,
            )
        }
    }

    fun suggestRecoveryPassphrase() {
        _uiState.update {
            it.copy(suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase())
        }
    }

    fun setupBackupEncryption(
        passphrase: String,
        encryptLocalSnapshots: Boolean = _uiState.value.encryptLocalSnapshots,
        kdfIterations: Int = 600_000,
        onConfigured: (() -> Unit)? = null,
    ) {
        val trimmedChars = passphrase.trim().toCharArray()
        if (trimmedChars.size < 8) {
            trimmedChars.fill('\u0000')
            _uiState.update {
                it.copy(
                    feedbackMessage = "Recovery Passphrase must be at least 8 characters long.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isSettingUpEncryption = true) }
            try {
                val cfg = createBackupEncryptionConfig(
                    passphrase = trimmedChars,
                    encryptLocalSnapshots = encryptLocalSnapshots,
                    kdfIterations = kdfIterations,
                )
                repository.saveBackupEncryptionConfig(cfg)
                backupController?.setEncryptionConfig(cfg)

                val pending = _uiState.value.pendingEncryptionAction
                _uiState.update {
                    it.copy(
                        isSettingUpEncryption = false,
                        isBackupEncryptionConfigured = true,
                        backupKeyFingerprint = cfg.keyFingerprint,
                        encryptLocalSnapshots = cfg.encryptLocalSnapshots,
                        showEncryptionSetupPrompt = false,
                        pendingEncryptionAction = null,
                    )
                }

                when (pending) {
                    is PendingBackupEncryptionAction.SaveAutoBackup -> {
                        executeSaveAutoBackupSettings(
                            enabled = pending.enabled,
                            customDirectory = pending.customDirectory,
                            intervalHours = pending.intervalHours,
                            maxRetained = pending.maxRetained,
                            runIfDue = pending.runIfDue,
                        )
                    }
                    is PendingBackupEncryptionAction.EnableStorefrontVault -> {
                        executeSetStorefrontVaultEnabled(true)
                    }
                    is PendingBackupEncryptionAction.ExportEncryptedBackup -> {
                        val normalizedDest = ensureOmnixBakExtension(pending.destinationPath)
                        executeExportDatabaseBackup(
                            destinationPath = normalizedDest,
                            encrypt = true,
                            includeWarehouseDatabases = pending.includeWarehouseDatabases,
                            forceUnencrypted = false,
                        )
                    }
                    null -> {
                        val health = computeCurrentBackupHealth()
                        val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
                        _uiState.update {
                            it.copy(
                                localBackups = backups,
                                backupHealth = health,
                                feedbackMessage = "Backup encryption configured (Key ID ${cfg.keyFingerprint}). Print or save your Emergency Recovery Sheet!",
                                isError = false,
                            )
                        }
                    }
                }
                onConfigured?.invoke()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSettingUpEncryption = false,
                        feedbackMessage = "Failed to set up backup encryption: ${e.message}",
                        isError = true,
                    )
                }
            } finally {
                trimmedChars.fill('\u0000')
            }
        }
    }

    fun generateEmergencyRecoverySheet(
        outputPath: String? = null,
        passphraseToPrint: String? = null,
    ) {
        val printer = documentPrinter ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "PDF printer is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        val cfg = repository.loadBackupEncryptionConfig() ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Set up backup encryption first before printing an Emergency Recovery Sheet.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isGeneratingRecoverySheet = true) }
            val sheetData = BackupRecoverySheetData(
                storeName = _uiState.value.packingSlipHeader.ifBlank { "Omnix BackOffice" },
                storefrontUrl = repository.getSetting("storefront_url") ?: _uiState.value.storefrontUrl,
                keyFingerprint = cfg.keyFingerprint,
                createdDate = LocalDate.now().toString(),
                recoveryPassphrase = passphraseToPrint?.trim()?.takeIf { it.isNotEmpty() },
            )
            val ok = printer.generateEmergencyRecoverySheetPdf(
                data = sheetData,
                outputPath = outputPath,
            )
            _uiState.update {
                it.copy(
                    isGeneratingRecoverySheet = false,
                    feedbackMessage = if (ok) {
                        if (!outputPath.isNullOrBlank()) {
                            "Emergency Recovery Sheet saved to $outputPath (Key ID ${cfg.keyFingerprint})."
                        } else {
                            "Emergency Recovery Sheet generated (Key ID ${cfg.keyFingerprint})."
                        }
                    } else {
                        "Failed to generate Emergency Recovery Sheet PDF."
                    },
                    isError = !ok,
                )
            }
        }
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        scope.launch {
            val existing = repository.loadBackupEncryptionConfig()
            if (enabled && existing == null) {
                _uiState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        feedbackMessage = "Set up a Recovery Passphrase first to encrypt local snapshots.",
                        isError = true,
                    )
                }
                return@launch
            }
            repository.setEncryptLocalSnapshots(enabled)
            if (existing != null) {
                val updated = existing.copy(encryptLocalSnapshots = enabled)
                repository.saveBackupEncryptionConfig(updated)
                backupController?.setEncryptionConfig(updated)
            }
            val health = computeCurrentBackupHealth()
            _uiState.update {
                it.copy(
                    encryptLocalSnapshots = enabled,
                    backupHealth = health,
                    feedbackMessage = if (enabled) {
                        "Local app-data snapshots will also be encrypted (.omnixbak)."
                    } else {
                        "Local app-data snapshots will use owner-only SQLite (.db); off-site auto-backups stay encrypted."
                    },
                    isError = false,
                )
            }
        }
    }

    fun setIncludeWarehouseInAutoBackups(enabled: Boolean) {
        scope.launch {
            repository.setBackupIncludeWarehouseEnabled(enabled)
            _uiState.update {
                it.copy(
                    includeWarehouseInAutoBackups = enabled,
                    feedbackMessage = if (enabled) {
                        "Scheduled off-PC backups will bundle connected Omnix collection databases."
                    } else {
                        "Scheduled off-PC backups will include only backoffice.db."
                    },
                    isError = false,
                )
            }
        }
    }

    fun saveAutoBackupSettings(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
        runIfDue: Boolean = true,
    ) {
        scope.launch {
            executeSaveAutoBackupSettings(
                enabled = enabled,
                customDirectory = customDirectory,
                intervalHours = intervalHours,
                maxRetained = maxRetained,
                runIfDue = runIfDue,
            )
        }
    }

    private suspend fun executeSaveAutoBackupSettings(
        enabled: Boolean,
        customDirectory: String,
        intervalHours: Int,
        maxRetained: Int,
        runIfDue: Boolean,
    ) {
        val cleanDir = customDirectory.trim()
        val cleanHours = intervalHours.coerceIn(1, 720)
        val cleanRetained = maxRetained.coerceIn(1, 365)

        if (cleanDir.isNotEmpty()) {
            val candidate = File(expandUserHomePath(cleanDir))
            if (candidate.exists() && !candidate.isDirectory) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Auto-backup destination must be a folder, not a file.",
                        isError = true,
                    )
                }
                return
            }
        }

        val encCfg = repository.loadBackupEncryptionConfig()
        backupController?.setEncryptionConfig(encCfg)

        if (enabled && isLeavingDefaultBackupDir(cleanDir) && encCfg == null) {
            _uiState.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.SaveAutoBackup(
                        enabled = enabled,
                        customDirectory = cleanDir,
                        intervalHours = cleanHours,
                        maxRetained = cleanRetained,
                        runIfDue = runIfDue,
                    ),
                    feedbackMessage = "Automated backups outside the private app-data folder require backup encryption. Set up your Recovery Passphrase to continue.",
                    isError = true,
                )
            }
            return
        }

        val validationError = try {
            applyAutoBackupConfiguration(
                enabled = enabled,
                customDirectory = cleanDir,
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
            )
        } catch (e: Exception) {
            e.message ?: "Invalid auto-backup folder."
        }
        if (validationError != null) {
            _uiState.update {
                it.copy(
                    feedbackMessage = validationError,
                    isError = true,
                )
            }
            return
        }

        var createdBackup: BackupFileInfo? = null
        var backupError: String? = null
        val includeWarehouse = repository.isBackupIncludeWarehouseEnabled()
        if (enabled && runIfDue && backupController != null) {
            val res = backupController.ensureScheduledAutoBackup(
                intervalHours = cleanHours,
                maxRetained = cleanRetained,
                includeWarehouseDatabases = includeWarehouse,
            )
            if (res.isSuccess) {
                createdBackup = res.getOrNull()
                if (createdBackup != null && createdBackup.isEncrypted) {
                    val topo = backupController.classifyDirectoryTopology(cleanDir.ifBlank { null })
                    if (
                        topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                        topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                    ) {
                        val writtenParent = File(createdBackup.path).parentFile?.canonicalFile
                        val defaultParent = backupController.defaultAutoBackupDirectoryPath
                            .takeIf { it.isNotBlank() }?.let { File(it).canonicalFile }
                        if (writtenParent != null && writtenParent != defaultParent) {
                            repository.recordExternalEncryptedBackupEpochMs(createdBackup.modifiedAtEpochMillis)
                        }
                    }
                }
            } else {
                backupError = res.exceptionOrNull()?.message
            }
        }
        val backups = try { backupController?.listLocalBackups().orEmpty() } catch (_: Exception) { emptyList() }
        val resolvedDir = backupController?.autoBackupDirectoryPath ?: _uiState.value.autoBackupDirPath
        val health = computeCurrentBackupHealth()
        val msg = when {
            backupError != null -> "Auto-backup settings saved, but backup failed: $backupError"
            !enabled -> "Automatic scheduled backups disabled."
            createdBackup != null -> "Auto-backup settings saved ($resolvedDir). Created ${createdBackup.fileName}."
            else -> "Auto-backup settings saved ($resolvedDir)."
        }
        _uiState.update {
            it.copy(
                autoBackupEnabled = enabled,
                customAutoBackupDir = cleanDir,
                autoBackupDirPath = resolvedDir,
                defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: it.defaultAutoBackupDirPath,
                autoBackupIntervalHours = cleanHours,
                autoBackupMaxRetained = cleanRetained,
                localBackups = backups,
                backupHealth = health,
                feedbackMessage = msg,
                isError = backupError != null,
            )
        }
    }

    fun exportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean = _uiState.value.isBackupEncryptionConfigured,
        includeWarehouseDatabases: Boolean = false,
        forceUnencrypted: Boolean = false,
    ) {
        if (backupController == null) {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            executeExportDatabaseBackup(
                destinationPath = destinationPath,
                encrypt = encrypt,
                includeWarehouseDatabases = includeWarehouseDatabases,
                forceUnencrypted = forceUnencrypted,
            )
        }
    }

    private suspend fun executeExportDatabaseBackup(
        destinationPath: String,
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
        forceUnencrypted: Boolean,
    ) {
        val controller = backupController ?: return
        val expandedPath = expandUserHomePath(destinationPath.trim())
        if (expandedPath.isBlank()) {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Backup destination path cannot be blank.",
                    isError = true,
                )
            }
            return
        }

        if (!encrypt && !forceUnencrypted) {
            val topo = controller.classifyExportPathTopology(expandedPath)
            if (
                topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
            ) {
                _uiState.update {
                    it.copy(
                        pendingUnencryptedExportWarning = UnencryptedExportWarningState(
                            destinationPath = expandedPath,
                            includeWarehouseDatabases = includeWarehouseDatabases,
                            topology = topo,
                        ),
                    )
                }
                return
            }
        }

        val encCfg = repository.loadBackupEncryptionConfig()
        controller.setEncryptionConfig(encCfg)
        if (encrypt && encCfg == null) {
            _uiState.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.ExportEncryptedBackup(
                        destinationPath = expandedPath,
                        includeWarehouseDatabases = includeWarehouseDatabases,
                    ),
                    feedbackMessage = "Set up backup encryption to export an encrypted .omnixbak archive.",
                    isError = true,
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                pendingUnencryptedExportWarning = null,
                isBackingUpDatabase = true,
                feedbackMessage = if (encrypt) {
                    "Creating encrypted .omnixbak backup archive..."
                } else {
                    "Creating verified SQLite backup..."
                },
                isError = false,
            )
        }

        val res = controller.createBackup(
            destinationPath = expandedPath,
            encrypt = encrypt,
            includeWarehouseDatabases = includeWarehouseDatabases,
        )
        val backups = controller.listLocalBackups()
        if (res.isSuccess) {
            val info = res.getOrThrow()
            if (info.isEncrypted) {
                val topo = controller.classifyExportPathTopology(info.path)
                if (
                    topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                    topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                ) {
                    repository.recordExternalEncryptedBackupEpochMs(info.modifiedAtEpochMillis)
                }
            }
            val health = computeCurrentBackupHealth()
            _uiState.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                    backupHealth = health,
                    feedbackMessage = "Database backup saved to ${info.path} (${info.sizeBytes / 1024} KB)${if (info.isEncrypted) " [Encrypted .omnixbak]" else ""}.",
                    isError = false,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isBackingUpDatabase = false,
                    localBackups = backups,
                    feedbackMessage = "Database backup failed: ${res.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun dismissUnencryptedExportWarning() {
        _uiState.update { it.copy(pendingUnencryptedExportWarning = null) }
    }

    fun proceedWithEncryptionFromExportWarning() {
        val warning = _uiState.value.pendingUnencryptedExportWarning ?: return
        val omxPath = ensureOmnixBakExtension(warning.destinationPath)
        _uiState.update {
            it.copy(
                pendingUnencryptedExportWarning = null,
                showEncryptionSetupPrompt = true,
                suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                pendingEncryptionAction = PendingBackupEncryptionAction.ExportEncryptedBackup(
                    destinationPath = omxPath,
                    includeWarehouseDatabases = warning.includeWarehouseDatabases,
                ),
            )
        }
    }

    private fun ensureOmnixBakExtension(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".omnixbak") -> path
            lower.endsWith(".db") -> path.dropLast(3) + ".omnixbak"
            lower.endsWith(".sqlite") -> path.dropLast(7) + ".omnixbak"
            lower.endsWith(".zip") -> path.dropLast(4) + ".omnixbak"
            else -> "$path.omnixbak"
        }
    }

    fun createQuickLocalSnapshot() {
        val controller = backupController ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    isBackingUpDatabase = true,
                    feedbackMessage = "Creating local snapshot in ${controller.autoBackupDirectoryPath}...",
                    isError = false,
                )
            }
            val res = controller.createSafetySnapshot("backoffice-manual")
            val backups = controller.listLocalBackups()
            val health = computeCurrentBackupHealth()
            if (res.isSuccess) {
                val info = res.getOrThrow()
                _uiState.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                        feedbackMessage = "Snapshot created: ${info.fileName} (${info.sizeBytes / 1024} KB).",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBackingUpDatabase = false,
                        localBackups = backups,
                        backupHealth = health,
                        feedbackMessage = "Snapshot creation failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun prepareRestoreBackup(backupPath: String) {
        val controller = backupController ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update { it.copy(isInspectingRestoreBackup = true) }
            val valRes = controller.validateBackupFile(backupPath)
            if (valRes.isSuccess) {
                val validation = valRes.getOrThrow()
                if (validation.isValid) {
                    _uiState.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            pendingRestoreInspection = PendingRestoreInspection(
                                backupPath = backupPath,
                                validation = validation,
                            ),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isInspectingRestoreBackup = false,
                            feedbackMessage = "Invalid backup file: ${validation.message}",
                            isError = true,
                        )
                    }
                }
            } else {
                _uiState.update {
                    it.copy(
                        isInspectingRestoreBackup = false,
                        feedbackMessage = "Could not read backup file: ${valRes.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun dismissPendingRestore() {
        _uiState.update { it.copy(pendingRestoreInspection = null) }
    }

    fun restoreDatabaseFromBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    isRestoringDatabase = true,
                    feedbackMessage = "Validating & restoring backoffice.db from backup (safety snapshot will be created first)...",
                    isError = false,
                )
            }
            val passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
            val res = try {
                controller.restoreFromBackup(
                    backupPath = backupPath,
                    passphrase = passphraseChars,
                    restoreWarehouseDatabases = restoreWarehouseDatabases,
                    warehouseRestoreTargetDir = warehouseRestoreTargetDir,
                )
            } finally {
                passphraseChars?.fill('\u0000')
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                if (stats.recoveredEncryptionConfig != null && repository.loadBackupEncryptionConfig() == null) {
                    repository.saveBackupEncryptionConfig(stats.recoveredEncryptionConfig)
                    controller.setEncryptionConfig(stats.recoveredEncryptionConfig)
                }
                val activeCfg = repository.loadBackupEncryptionConfig()
                orchestrator?.reloadLocalMirrors()
                val backups = controller.listLocalBackups()
                val health = computeCurrentBackupHealth()
                val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { stats.customerCount }
                val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { stats.orderCount }
                val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { stats.assetCount }
                val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
                val whNote = if (stats.restoredWarehouseFiles.isNotEmpty()) {
                    " Restored ${stats.restoredWarehouseFiles.size} Omnix warehouse DB(s)."
                } else ""
                executeLoadSettings(preserveFeedback = true)
                _uiState.update {
                    it.copy(
                        isRestoringDatabase = false,
                        pendingRestoreInspection = null,
                        localBackups = backups,
                        backupHealth = health,
                        isBackupEncryptionConfigured = activeCfg != null,
                        backupKeyFingerprint = activeCfg?.keyFingerprint,
                        mirroredCustomerCount = custCount,
                        mirroredOrderCount = ordCount,
                        mirroredCmsAssetCount = assetCount,
                        hasStorefrontConfigSnapshot = hasCfg,
                        feedbackMessage = "Database restored! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).$whNote Safety snapshot captured.",
                        isError = false,
                    )
                }
                onRestored?.invoke()
            } else {
                val backups = try { controller.listLocalBackups() } catch (_: Exception) { emptyList() }
                _uiState.update {
                    it.copy(
                        isRestoringDatabase = false,
                        localBackups = backups,
                        feedbackMessage = "Database restore failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun setStorefrontVaultEnabled(enabled: Boolean) {
        scope.launch {
            executeSetStorefrontVaultEnabled(enabled)
        }
    }

    private suspend fun executeSetStorefrontVaultEnabled(enabled: Boolean) {
        val encCfg = repository.loadBackupEncryptionConfig()
        if (enabled && encCfg == null) {
            _uiState.update {
                it.copy(
                    showEncryptionSetupPrompt = true,
                    suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                    pendingEncryptionAction = PendingBackupEncryptionAction.EnableStorefrontVault,
                    feedbackMessage = "Zero-Knowledge Storefront Vault requires client-side backup encryption. Set up your Recovery Passphrase first.",
                    isError = true,
                )
            }
            return
        }
        repository.setStorefrontVaultEnabled(enabled)
        val health = computeCurrentBackupHealth()
        _uiState.update {
            it.copy(
                storefrontVaultEnabled = enabled,
                backupHealth = health,
                feedbackMessage = if (enabled) {
                    "Zero-Knowledge Storefront Vault enabled (encrypted client-side before upload)."
                } else {
                    "Zero-Knowledge Storefront Vault uploads paused."
                },
                isError = false,
            )
        }
    }

    fun uploadToStorefrontVaultNow() {
        val controller = backupController ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            val url = (repository.getSetting("storefront_url") ?: _uiState.value.storefrontUrl).trim()
            val token = (repository.getSetting("storefront_token") ?: _uiState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Storefront API Key before uploading to Storefront Vault.",
                        isError = true,
                    )
                }
                return@launch
            }
            val encCfg = repository.loadBackupEncryptionConfig()
            if (encCfg == null) {
                _uiState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        feedbackMessage = "Storefront Vault unconditionally requires client-side encryption. Set up your Recovery Passphrase first.",
                        isError = true,
                    )
                }
                return@launch
            }
            controller.setEncryptionConfig(encCfg)

            _uiState.update {
                it.copy(
                    isUploadingToVault = true,
                    feedbackMessage = "Encrypting backoffice.db locally (.omnixbak) and uploading to Storefront Vault...",
                    isError = false,
                )
            }

            val tempVault = Files.createTempFile("omnix-vault-manual-", ".omnixbak").toFile()
            try {
                val snapRes = controller.createBackup(
                    destinationPath = tempVault.absolutePath,
                    encrypt = true,
                    includeWarehouseDatabases = false,
                )
                if (snapRes.isFailure) {
                    _uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            feedbackMessage = "Failed to encrypt backup for Vault: ${snapRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }
                val bytes = tempVault.readBytes()
                val sha = sha256Hex(bytes)
                val upRes = apiClient.uploadVaultBackup(
                    baseUrl = url,
                    token = token,
                    encryptedBytes = bytes,
                    sha256Hex = sha,
                    keyFingerprint = encCfg.keyFingerprint,
                )
                if (upRes.isSuccess) {
                    val nowMs = System.currentTimeMillis()
                    repository.recordVaultLastUploadedEpochMs(nowMs)
                    repository.recordExternalEncryptedBackupEpochMs(nowMs)
                    val remoteStatus = apiClient.getVaultStatus(url, token).getOrNull()
                    val health = computeCurrentBackupHealth()
                    _uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            storefrontVaultLastUploadedEpochMs = nowMs,
                            storefrontVaultRemoteStatus = remoteStatus ?: it.storefrontVaultRemoteStatus,
                            backupHealth = health,
                            feedbackMessage = "Encrypted backup uploaded to Storefront Vault (${bytes.size / 1024} KB • Key ${encCfg.keyFingerprint}).",
                            isError = false,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isUploadingToVault = false,
                            feedbackMessage = "Storefront Vault upload failed: ${upRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                }
            } finally {
                tempVault.delete()
            }
        }
    }

    fun restoreFromStorefrontVault(
        url: String = _uiState.value.storefrontUrl,
        token: String = _uiState.value.storefrontToken,
        passphrase: String,
        onRestored: (() -> Unit)? = null,
    ) {
        val controller = backupController ?: run {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Local backup manager is unavailable in this environment.",
                    isError = true,
                )
            }
            return
        }
        val cleanUrl = url.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || passphrase.isEmpty()) {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Storefront URL, Storefront API Key, and Recovery Passphrase are all required to restore from Vault.",
                    isError = true,
                )
            }
            return
        }
        scope.launch {
            _uiState.update {
                it.copy(
                    isRestoringFromVault = true,
                    feedbackMessage = "Downloading encrypted archive from Storefront Vault...",
                    isError = false,
                )
            }
            val tempFile = Files.createTempFile("omnix-vault-dl-", ".omnixbak").toFile()
            val passphraseChars = passphrase.toCharArray()
            try {
                val dlRes = apiClient.downloadLatestVaultBackup(cleanUrl, cleanToken)
                if (dlRes.isFailure) {
                    _uiState.update {
                        it.copy(
                            isRestoringFromVault = false,
                            feedbackMessage = "Storefront Vault download failed: ${dlRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                    return@launch
                }
                tempFile.writeBytes(dlRes.getOrThrow())
                val restoreRes = controller.restoreFromBackup(
                    backupPath = tempFile.absolutePath,
                    passphrase = passphraseChars,
                    restoreWarehouseDatabases = false,
                    warehouseRestoreTargetDir = null,
                )
                if (restoreRes.isSuccess) {
                    val stats = restoreRes.getOrThrow()
                    repository.setSetting("storefront_url", cleanUrl)
                    repository.setSetting("storefront_token", cleanToken)
                    if (stats.recoveredEncryptionConfig != null && repository.loadBackupEncryptionConfig() == null) {
                        repository.saveBackupEncryptionConfig(stats.recoveredEncryptionConfig)
                        controller.setEncryptionConfig(stats.recoveredEncryptionConfig)
                    }
                    val activeCfg = repository.loadBackupEncryptionConfig()
                    orchestrator?.reloadLocalMirrors()
                    val backups = controller.listLocalBackups()
                    val health = computeCurrentBackupHealth()
                    val custCount = try { repository.countStorefrontCustomers() } catch (_: Exception) { stats.customerCount }
                    val ordCount = try { repository.countStorefrontOrders() } catch (_: Exception) { stats.orderCount }
                    val assetCount = try { repository.countCmsAssets() } catch (_: Exception) { stats.assetCount }
                    val hasCfg = try { repository.getStorefrontConfigSnapshot() != null } catch (_: Exception) { false }
                    executeLoadSettings(preserveFeedback = true)
                    _uiState.update {
                        it.copy(
                            isRestoringFromVault = false,
                            localBackups = backups,
                            backupHealth = health,
                            isBackupEncryptionConfigured = activeCfg != null,
                            backupKeyFingerprint = activeCfg?.keyFingerprint,
                            mirroredCustomerCount = custCount,
                            mirroredOrderCount = ordCount,
                            mirroredCmsAssetCount = assetCount,
                            hasStorefrontConfigSnapshot = hasCfg,
                            feedbackMessage = "Restored from Storefront Vault! (${stats.listingCount} listings, $custCount customers, $ordCount orders, $assetCount CMS assets).",
                            isError = false,
                        )
                    }
                    onRestored?.invoke()
                } else {
                    _uiState.update {
                        it.copy(
                            isRestoringFromVault = false,
                            feedbackMessage = "Storefront Vault restore failed: ${restoreRes.exceptionOrNull()?.message}",
                            isError = true,
                        )
                    }
                }
            } finally {
                passphraseChars.fill('\u0000')
                tempFile.delete()
            }
        }
    }

    fun rebuildStorefrontFromLocalMaster(
        onRebuilt: (() -> Unit)? = null,
    ) {
        scope.launch {
            val url = (repository.getSetting("storefront_url") ?: _uiState.value.storefrontUrl).trim()
            val token = (repository.getSetting("storefront_token") ?: _uiState.value.storefrontToken).trim()
            if (url.isBlank() || token.isBlank()) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Configure Storefront URL and Storefront API Key before rebuilding Storefront.",
                        isError = true,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isRebuildingStorefront = true,
                    feedbackMessage = "Rebuilding remote Storefront from BackOffice master database...",
                    isError = false,
                )
            }

            val activeOrchestrator = orchestrator ?: StorefrontSyncOrchestrator(
                apiClient = apiClient,
                repository = repository,
                warehouseGateway = warehouseGateway,
                scope = scope,
            )
            val res = activeOrchestrator.restoreStorefrontFromLocalMaster(url, token)
            if (res.isSuccess) {
                val s = res.getOrThrow()
                val warnNote = if (s.warnings.isNotEmpty()) {
                    " Warnings: ${s.warnings.joinToString("; ")}"
                } else ""
                _uiState.update {
                    it.copy(
                        isRebuildingStorefront = false,
                        feedbackMessage = buildString {
                            append("Storefront rebuild complete: ")
                            append(if (s.configRestored) "CMS config restored, " else "")
                            append("${s.cmsAssetsUploaded} CMS image(s) uploaded, ")
                            append("${s.pluginsRestored} plugin(s) restored, ")
                            append("${s.listingsQueued} listing(s) pushed, ")
                            append("${s.customersRestored} customer(s) (${s.addressesRestored} addresses), ")
                            append("${s.ordersRestored} order(s).$warnNote")
                        },
                        isError = s.warnings.isNotEmpty(),
                    )
                }
                onRebuilt?.invoke()
            } else {
                _uiState.update {
                    it.copy(
                        isRebuildingStorefront = false,
                        feedbackMessage = "Storefront rebuild failed: ${res.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }
}
