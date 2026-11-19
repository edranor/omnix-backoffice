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
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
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
