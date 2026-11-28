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

import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto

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
    val isDaemonHostedSnapshot: Boolean = false,
)

data class SettingsFeedbackState(
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
)

data class ConnectivitySettingsState(
    val isRemoteEngine: Boolean = false,
    val isDaemonRunning: Boolean = true,
    val isAutostartSupported: Boolean = false,
    val isAutostartEnabled: Boolean = false,
    val autostartCommand: String? = null,
    val warehouseDbPath: String = "~/.local/share/omnix/warehouse.db",
    val isWarehouseConnected: Boolean = true,
    val connectedDatabases: List<String> = emptyList(),
    val storefrontUrl: String = "https://storefront.example.com",
    val storefrontToken: String = "",
    val localIpcToken: String = "",
    val pulseApiKey: String = "",
    val pulseKeySource: String = "none",
    val storefrontKeySource: String = "env",
    val storefrontKeyRotatedAt: String? = null,
    val storefrontKeyAutoRotateDays: Int = 0, // 0 = Off, or 30 / 90 / 180 days
    val isRotatingStorefrontKey: Boolean = false,
    val isRotatingPulseKey: Boolean = false,
    val keyManagementMessage: String? = null,
    val isKeyManagementError: Boolean = false,
    val storefrontKeyRotationCount: Int = 0,
    val pulseKeyRotationCount: Int = 0,
    val syncIntervalSeconds: Int = 30,
    val connectionStatus: String = "IDLE", // IDLE, TESTING, ONLINE, ERROR
    val connectionError: String? = null,
    val isResettingStorefront: Boolean = false,
    val desktopNotificationsEnabled: Boolean = true,
    val emailAlertsEnabled: Boolean = false,
    val emailAlertsRecipient: String = "",
    val emailAlertsScope: String = "ALL",
)

data class PoliciesAndPluginsState(
    val allowZeroPriceItems: Boolean = false,
    val minimumBundleValue: Double = 5.00,
    val showSoldListingsTab: Boolean = false,
    val listingsArchiveWindow: String = "90", // "30", "60", "90", "365", "ALL"
    val plugins: List<PluginStateDto> = emptyList(),
    val isLoadingPlugins: Boolean = false,
    val isSavingPlugin: Boolean = false,
    val backofficePlugins: List<org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor> = emptyList(),
    val isLoadingBackofficePlugins: Boolean = false,
    val isSavingBackofficePlugin: Boolean = false,
    val defaultReportExportDir: String = "",
)

data class PrintersAndTemplatesState(
    val availablePrinters: List<String> = emptyList(),
    val daemonPrinters: List<String> = emptyList(),
    val printTarget: PrintTarget = PrintTarget.LOCAL,
    val supportsLocalPrinters: Boolean = false,
    val supportsAirPrint: Boolean = false,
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
    val shippingLabelReturnName: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME,
    val shippingLabelReturnAddress: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.RETURN_ADDRESS,
    val shippingLabelFooterNote: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.SHIPPING_LABEL_FOOTER_NOTE,
    val shippingLabelPrintOrderRef: Boolean = true,
    // Packing Slip Template
    val packingSlipHeader: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_NAME,
    val packingSlipTagline: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.STORE_TAGLINE,
    val packingSlipInstructions: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_INSTRUCTIONS,
    val packingSlipFooterNote: String = org.edranor.omnix.backoffice.storefront.data.MerchantDefaults.PACKING_SLIP_FOOTER_NOTE,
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
)

data class DriftAndArchiveState(
    val isAuditing: Boolean = false,
    val auditIssues: List<AuditIssue> = emptyList(),
    val isImportingArchive: Boolean = false,
    val ocfImportPath: String = "",
    val shopExportPath: String = "",
    val shopExportIncludeImages: Boolean = false,
    val shopExportCreateZip: Boolean = false,
    val isExportingShopData: Boolean = false,
)

data class BackupAndVaultState(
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

data class SaveTemplateSettingsParams(
    val shippingLabelReturnEnabled: Boolean,
    val shippingLabelReturnName: String,
    val shippingLabelReturnAddress: String,
    val shippingLabelFooterNote: String,
    val shippingLabelPrintOrderRef: Boolean,
    val packingSlipHeader: String,
    val packingSlipTagline: String,
    val packingSlipInstructions: String,
    val packingSlipFooterNote: String,
    val packingSlipRemittanceForHoldsOnly: Boolean,
    val packingSlipShowTax: Boolean = false,
    val emailDispatchedSubject: String,
    val emailDispatchedBody: String,
    val emailInvoiceSubject: String,
    val emailInvoiceBody: String,
    val emailPaymentSubject: String,
    val emailPaymentBody: String,
    val emailEnquirySubject: String,
    val emailEnquiryBody: String,
)

data class SaveInvoiceSettingsParams(
    val prefix: String = "INV-",
    val dueDaysText: String = "7",
    val vatNumber: String = "",
    val bankName: String = "",
    val accountName: String = "",
    val sortCode: String = "",
    val accountNumber: String = "",
    val iban: String = "",
    val footerNote: String = "",
)

data class SaveConnectivitySettingsParams(
    val url: String,
    val token: String,
    val intervalSeconds: Int,
    val dbPath: String,
    val minimumBundleValue: Double? = null,
    val autoBackupEnabled: Boolean? = null,
    val customAutoBackupDir: String? = null,
    val autoBackupIntervalHours: Int? = null,
    val autoBackupMaxRetained: Int? = null,
)

internal fun PrintersAndTemplatesState.toTemplateDraft(): SaveTemplateSettingsParams =
    SaveTemplateSettingsParams(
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
    )

internal fun PrintersAndTemplatesState.toInvoiceDraft(): SaveInvoiceSettingsParams =
    SaveInvoiceSettingsParams(
        prefix = invoicePrefix,
        dueDaysText = invoiceDueDays.toString(),
        vatNumber = invoiceVatNumber,
        bankName = invoiceBankName,
        accountName = invoiceBankAccountName,
        sortCode = invoiceBankSortCode,
        accountNumber = invoiceBankAccountNumber,
        iban = invoiceBankIban,
        footerNote = invoiceFooterNote,
    )
