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

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.export.ShopExportBytesResult
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.export.ShopExportResult
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupExportPayload
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DaemonBackupConfigInfo
import org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest
import org.edranor.omnix.backoffice.plugins.BackofficePluginResponse
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

@Serializable
data class LogSyncEventRequest(
    val eventId: String,
    val timestamp: String,
    val eventType: String,
    val inventoryItemId: String?,
    val channel: String?,
    val summary: String,
    val rawPayloadJson: String = "{}",
)

interface SyncStatusPort {
    val syncGeneration: StateFlow<Long>
    val syncProgress: StateFlow<SyncProgressState>
    val customers: StateFlow<List<StorefrontCustomerDto>>

    suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean = true,
    ): Result<SyncCycleResult>

    suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int>

    suspend fun reloadLocalMirrors()

    suspend fun stopSyncLoop()

    suspend fun stopSyncLoopAndAwait()

    suspend fun startSyncLoop(intervalMs: Long)

    suspend fun reconcileCatalog(baseUrl: String, token: String): Result<Int>

    suspend fun pushSyncHeartbeat(
        baseUrl: String,
        token: String,
        syncStatus: String,
        lastSummary: String,
    )

    suspend fun restoreStorefrontFromLocalMaster(
        baseUrl: String,
        token: String,
    ): Result<MasterRestoreSummary>

    suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse>
}

interface ListingCatalogPort {
    suspend fun getAllListings(): List<BackofficeListing>

    suspend fun getListing(inventoryItemId: String): BackofficeListing?

    suspend fun getListingBySku(sku: String): BackofficeListing?

    suspend fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing>

    suspend fun buildOrderReferenceLookup(): OrderReferenceLookup

    suspend fun updateListingStatus(
        inventoryItemId: String,
        listingStatus: String,
        askingPrice: Double,
        lastSyncedAt: String,
    )

    suspend fun getRemoteListings(
        baseUrl: String,
        token: String,
        status: String? = "all",
    ): Result<List<StorefrontRemoteListing>>

    suspend fun pushRemoteStatusUpdate(request: PushRemoteStatusUpdateRequest): Result<ListingResponse>?

    suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing?

    suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing?

    suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing?

    suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing?

    suspend fun isWarehouseAvailable(): Boolean

    suspend fun getWarehouseDatabaseNames(): List<String>

    suspend fun getWarehouseDatabasePath(): String?

    suspend fun setWarehouseDatabasePath(path: String)

    suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary>

    suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary?

    suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary>

    suspend fun getWarehouseAvailableCountries(): List<String>

    suspend fun getWarehouseImageBytes(hash: String): ByteArray?

    suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean

    suspend fun clearWarehouseSystemNotes(inventoryItemId: String? = null): Int

    suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean

    suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String)

    suspend fun updateWarehouseStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
    )

    suspend fun clearAllWarehouseStorefrontTracking(): Int

    suspend fun isZeroPriceAllowed(): Boolean

    suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome

    suspend fun openItemInOmnix(
        inventoryItemId: String? = null,
        referenceItemId: String? = null,
        sku: String? = null,
        edit: Boolean = true,
    ): Result<OpenInOmnixResult>
}

interface FulfillmentPort {
    suspend fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent>

    suspend fun logSyncEvent(request: LogSyncEventRequest)

    suspend fun getAllInquiries(): List<BackofficeInquiry>

    suspend fun getInquiry(inquiryId: String): BackofficeInquiry?

    suspend fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?)

    suspend fun getAllReservations(): List<BackofficeReservation>

    suspend fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation?

    suspend fun saveReservation(params: SaveReservationParams)

    suspend fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String?,
        notes: String?,
    )

    suspend fun updateReservationDispatch(
        reservationId: String,
        status: String,
        completedAt: String?,
        dispatchedAt: String?,
        trackingNumber: String?,
        trackingCarrier: String?,
        notes: String?,
    )

    suspend fun extendReservationHold(reservationId: String, holdExpiresAt: String)

    suspend fun updateReservationPostage(reservationId: String, postageAmount: Double)

    suspend fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation>

    suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload>

    suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>>

    suspend fun updateRemoteOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit>
}

interface CustomerOrderPort {
    suspend fun getAllStorefrontCustomers(): List<StorefrontCustomerDto>

    suspend fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>)

    suspend fun refreshRemoteCustomers(baseUrl: String, token: String): Result<List<StorefrontCustomerDto>>

    suspend fun updateRemoteCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit>

    suspend fun importOcfArchiveToLocalMirror(rawJson: String): LocalMirrorImportSummary

    suspend fun importOcfArchiveRemote(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse>

    suspend fun getAllStorefrontOrders(): List<StorefrontOrderDto>

    suspend fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>)

    suspend fun countStorefrontCustomers(): Long

    suspend fun countStorefrontOrders(): Long

    suspend fun countCmsAssets(): Long

    suspend fun getStorefrontConfigSnapshot(): StorefrontConfigPayload?

    suspend fun aggregateStorefrontOrders(
        mirroredOrders: List<StorefrontOrderDto>? = null,
        completedOnly: Boolean = false,
        requireBuyerEmailForReservations: Boolean = false,
        includeSoldListings: Boolean = false,
        includeArchiveFile: Boolean = true,
        truncateDatesToIsoDay: Boolean = false,
        baseUrl: String = "",
    ): List<StorefrontOrderDto>
}

@Serializable
data class VaultUploadExecutionResult(
    val sizeBytes: Long,
    val sha256Hex: String,
    val keyFingerprint: String,
    val uploadedAtEpochMs: Long,
    val remoteStatus: VaultSnapshotStatusDto? = null,
)

interface SettingsAndBackupPort {
    suspend fun getSetting(key: String): String?

    suspend fun getStringSetting(key: String, defaultValue: String): String

    suspend fun getIntSetting(key: String, defaultValue: Int): Int

    suspend fun getBooleanSetting(key: String, defaultValue: Boolean = false): Boolean

    suspend fun setSetting(key: String, value: String)

    suspend fun saveSettingsBatch(entries: Map<String, String>)

    suspend fun isDaemonPaused(): Boolean

    suspend fun isDaemonServiceActive(): Boolean

    fun currentIsoTimestamp(): String

    suspend fun getMinimumBundleValue(): Double

    suspend fun setMinimumBundleValue(value: Double)

    suspend fun loadEmailTemplatesConfig(): EmailTemplatesConfig

    suspend fun saveEmailTemplatesConfig(config: EmailTemplatesConfig)

    suspend fun getShippingRateOptions(): List<ShippingRateOption>

    suspend fun setShippingRateOptions(options: List<ShippingRateOption>)

    suspend fun hasStorefrontConfigSnapshot(): Boolean

    suspend fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload)

    suspend fun isStorefrontConfigDirty(): Boolean

    suspend fun setStorefrontConfigDirty(dirty: Boolean)

    suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        payload: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload>

    suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String>

    suspend fun getCmsAssetBytes(hash: String): ByteArray?

    suspend fun saveCmsAsset(hash: String, contentType: String = "image/jpeg", data: ByteArray)

    suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray>

    suspend fun uploadRemoteImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit>

    suspend fun getPluginsSnapshot(): List<PluginStateDto>

    suspend fun savePluginsSnapshot(plugins: List<PluginStateDto>)

    suspend fun getRemotePlugins(baseUrl: String, token: String): Result<List<PluginStateDto>>

    suspend fun updateRemotePlugin(
        baseUrl: String,
        token: String,
        request: UpdatePluginRequest,
    ): Result<PluginStateDto>

    suspend fun getRemoteVaultStatus(baseUrl: String, token: String): Result<VaultSnapshotStatusDto>

    suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto>

    suspend fun downloadLatestVaultBackup(baseUrl: String, token: String): Result<ByteArray>

    suspend fun getApiKeysStatus(
        baseUrl: String,
        token: String,
        ensurePulseKey: Boolean = true,
    ): Result<ApiKeysStatusResponse>

    suspend fun rotateApiKey(
        baseUrl: String,
        token: String,
        target: String,
        newKey: String? = null,
        graceSeconds: Int? = null,
    ): Result<RotateApiKeyResponse>

    suspend fun purgeAllRemoteListings(
        baseUrl: String,
        token: String,
        purge: Boolean = true,
        purgeOrders: Boolean = false,
        purgeCustomers: Boolean = false,
    ): Result<PurgeListingsResponse>

    suspend fun clearAllStorefrontRecords()

    suspend fun exportShopData(options: ShopExportOptions): ShopExportResult

    suspend fun loadBackupEncryptionConfig(): BackupEncryptionConfig?

    suspend fun saveBackupEncryptionConfig(config: BackupEncryptionConfig)

    suspend fun setEncryptLocalSnapshots(enabled: Boolean)

    suspend fun isBackupIncludeWarehouseEnabled(): Boolean

    suspend fun setBackupIncludeWarehouseEnabled(enabled: Boolean)

    suspend fun isStorefrontVaultEnabled(): Boolean

    suspend fun setStorefrontVaultEnabled(enabled: Boolean)

    suspend fun getVaultLastUploadedEpochMs(): Long?

    suspend fun recordVaultLastUploadedEpochMs(epochMs: Long)

    suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long)

    suspend fun computeCurrentBackupHealth(): BackupHealthSummary?

    suspend fun computeDetailedBackupHealth(): BackupHealthSummary

    suspend fun getDaemonBackupConfigInfo(): DaemonBackupConfigInfo = DaemonBackupConfigInfo()

    suspend fun setDaemonAutoBackupDirectory(directoryPath: String?): Result<DaemonBackupConfigInfo> =
        Result.failure(UnsupportedOperationException("Daemon backup directory configuration is not supported on this engine."))

    suspend fun listDaemonBackups(): List<BackupFileInfo> = emptyList()

    suspend fun createSafetySnapshot(prefix: String = "backoffice-safety"): Result<BackupFileInfo> =
        Result.failure(UnsupportedOperationException("Safety snapshots are not configured on this engine."))

    suspend fun ensureScheduledAutoBackup(
        intervalHours: Int = 24,
        maxRetained: Int = 14,
        includeWarehouseDatabases: Boolean = false,
    ): Result<BackupFileInfo?> = Result.success(null)

    suspend fun exportBackupBytes(
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean = false,
    ): Result<BackupExportPayload> =
        Result.failure(UnsupportedOperationException("Byte-based backup export is not configured on this engine."))

    suspend fun validateDaemonBackup(backupPath: String): Result<BackupValidationResult> =
        Result.failure(UnsupportedOperationException("Daemon backup validation is not configured on this engine."))

    suspend fun restoreFromDaemonBackup(
        backupPath: String,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
    ): Result<BackupValidationResult> =
        Result.failure(UnsupportedOperationException("Daemon backup restore is not configured on this engine."))

    suspend fun validateBackupBytes(
        fileName: String,
        bytes: ByteArray,
    ): Result<BackupValidationResult> =
        Result.failure(UnsupportedOperationException("Byte-based backup validation is not configured on this engine."))

    suspend fun restoreFromBackupBytes(
        fileName: String,
        bytes: ByteArray,
        passphrase: String? = null,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
    ): Result<BackupValidationResult> =
        Result.failure(UnsupportedOperationException("Byte-based backup restore is not configured on this engine."))

    suspend fun uploadBackupToStorefrontVault(
        baseUrl: String,
        token: String,
    ): Result<VaultUploadExecutionResult> =
        Result.failure(UnsupportedOperationException("Server-side Storefront Vault upload is not configured on this engine."))

    suspend fun restoreFromStorefrontVault(
        baseUrl: String,
        token: String,
        passphrase: String,
    ): Result<BackupValidationResult> =
        Result.failure(UnsupportedOperationException("Server-side Storefront Vault restore is not configured on this engine."))

    suspend fun exportShopDataZipBytes(
        includeImages: Boolean = true,
    ): Result<ShopExportBytesResult> =
        Result.failure(UnsupportedOperationException("Byte-based Open Shop Data export is not configured on this engine."))
}

interface PrintingPort {
    suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun renderTestPagePdfBytes(
        printerName: String? = null,
        labelMode: Boolean = false,
    ): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("PDF rendering is not configured on this engine."))

    suspend fun getDaemonPrinters(): List<String> = emptyList()

    suspend fun printPdfOnDaemon(
        pdfBytes: ByteArray,
        printerName: String? = null,
        jobName: String = "omnix_document",
    ): Result<Boolean> =
        Result.failure(UnsupportedOperationException("Daemon host print spooling is not configured on this engine."))
}

interface BackofficePluginPort {
    suspend fun getBackofficePlugins(): List<BackofficePluginDescriptor> = emptyList()

    suspend fun saveBackofficePluginConfig(
        update: BackofficePluginConfigUpdate,
    ): Result<BackofficePluginDescriptor> =
        Result.failure(UnsupportedOperationException("BackOffice plugins are not configured on this engine."))

    suspend fun registerCustomBackofficePlugin(
        descriptor: BackofficePluginDescriptor,
    ): Result<BackofficePluginDescriptor> =
        Result.failure(UnsupportedOperationException("BackOffice plugins are not configured on this engine."))

    suspend fun removeCustomBackofficePlugin(pluginId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("BackOffice plugins are not configured on this engine."))

    suspend fun executeBackofficePlugin(
        request: BackofficePluginExecutionRequest,
    ): Result<BackofficePluginResponse> =
        Result.failure(UnsupportedOperationException("BackOffice plugins are not configured on this engine."))
}

interface BackofficeEngine :
    SyncStatusPort,
    ListingCatalogPort,
    FulfillmentPort,
    CustomerOrderPort,
    SettingsAndBackupPort,
    PrintingPort,
    BackofficePluginPort

suspend fun BackofficeEngine.updateStorefrontConfigSnapshot(
    transform: (StorefrontConfigPayload) -> StorefrontConfigPayload,
): StorefrontConfigPayload {
    val current = getStorefrontConfigSnapshot() ?: StorefrontConfigPayload(
        branding = StorefrontBranding(
            storeName = getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME)
                ?: "Omnix Storefront",
        ),
        aboutPage = StorefrontAboutPage(),
        termsPage = StorefrontTermsPage(),
        contactPage = StorefrontContactPage(),
    )
    val updated = transform(current)
    saveStorefrontConfigSnapshot(updated)
    return updated
}
