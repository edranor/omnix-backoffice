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
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.export.ShopExportResult
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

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

    fun stopSyncLoop()

    suspend fun stopSyncLoopAndAwait()

    fun startSyncLoop(
        baseUrlProvider: () -> String?,
        tokenProvider: () -> String?,
        intervalMs: Long,
    )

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
    fun getAllListings(): List<BackofficeListing>

    fun getListing(inventoryItemId: String): BackofficeListing?

    fun getListingBySku(sku: String): BackofficeListing?

    fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing>

    fun buildOrderReferenceLookup(): UnifiedOrderAggregator.OrderReferenceLookup

    fun updateListingStatus(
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
}

interface FulfillmentPort {
    fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent>

    fun logSyncEvent(request: LogSyncEventRequest)

    fun getAllInquiries(): List<BackofficeInquiry>

    fun getInquiry(inquiryId: String): BackofficeInquiry?

    fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?)

    fun getAllReservations(): List<BackofficeReservation>

    fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation?

    fun saveReservation(params: SaveReservationParams)

    fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String?,
        notes: String?,
    )

    fun updateReservationDispatch(
        reservationId: String,
        status: String,
        completedAt: String?,
        dispatchedAt: String?,
        trackingNumber: String?,
        trackingCarrier: String?,
        notes: String?,
    )

    fun extendReservationHold(reservationId: String, holdExpiresAt: String)

    fun updateReservationPostage(reservationId: String, postageAmount: Double)

    fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation>

    suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload>

    suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>>

    suspend fun updateRemoteOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit>
}

interface CustomerOrderPort {
    fun getAllStorefrontCustomers(): List<StorefrontCustomerDto>

    fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>)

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

    fun getAllStorefrontOrders(): List<StorefrontOrderDto>

    fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>)

    fun countStorefrontCustomers(): Long

    fun countStorefrontOrders(): Long

    fun countCmsAssets(): Long

    fun getStorefrontConfigSnapshot(): StorefrontConfigPayload?

    fun aggregateStorefrontOrders(
        mirroredOrders: List<StorefrontOrderDto>? = null,
        completedOnly: Boolean = false,
        requireBuyerEmailForReservations: Boolean = false,
        includeSoldListings: Boolean = false,
        includeArchiveFile: Boolean = true,
        truncateDatesToIsoDay: Boolean = false,
        baseUrl: String = "",
    ): List<StorefrontOrderDto>
}

interface SettingsAndBackupPort {
    fun getSetting(key: String): String?

    fun getStringSetting(key: String, defaultValue: String): String

    fun getIntSetting(key: String, defaultValue: Int): Int

    fun getBooleanSetting(key: String, defaultValue: Boolean = false): Boolean

    fun setSetting(key: String, value: String)

    fun runSettingsTransaction(block: () -> Unit)

    fun isDaemonPaused(): Boolean

    fun isDaemonServiceActive(): Boolean

    fun currentIsoTimestamp(): String

    fun getMinimumBundleValue(): Double

    fun setMinimumBundleValue(value: Double)

    fun loadEmailTemplatesConfig(): EmailTemplatesConfig

    fun saveEmailTemplatesConfig(config: EmailTemplatesConfig)

    fun getShippingRateOptions(): List<ShippingRateOption>

    fun setShippingRateOptions(options: List<ShippingRateOption>)

    fun hasStorefrontConfigSnapshot(): Boolean

    fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload)

    fun updateStorefrontConfigSnapshot(
        transform: (StorefrontConfigPayload) -> StorefrontConfigPayload,
    ): StorefrontConfigPayload

    fun isStorefrontConfigDirty(): Boolean

    fun setStorefrontConfigDirty(dirty: Boolean)

    suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        payload: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload>

    suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String>

    fun getCmsAssetBytes(hash: String): ByteArray?

    fun saveCmsAsset(hash: String, contentType: String = "image/jpeg", data: ByteArray)

    suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray>

    suspend fun uploadRemoteImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit>

    fun getPluginsSnapshot(): List<PluginStateDto>

    fun savePluginsSnapshot(plugins: List<PluginStateDto>)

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
    ): Result<RotateApiKeyResponse>

    suspend fun purgeAllRemoteListings(
        baseUrl: String,
        token: String,
        purge: Boolean = true,
        purgeOrders: Boolean = false,
        purgeCustomers: Boolean = false,
    ): Result<PurgeListingsResponse>

    fun clearAllStorefrontRecords()

    suspend fun exportShopData(options: ShopExportOptions): ShopExportResult

    fun loadBackupEncryptionConfig(): BackupEncryptionConfig?

    fun saveBackupEncryptionConfig(config: BackupEncryptionConfig)

    fun setEncryptLocalSnapshots(enabled: Boolean)

    fun isBackupIncludeWarehouseEnabled(): Boolean

    fun setBackupIncludeWarehouseEnabled(enabled: Boolean)

    fun isStorefrontVaultEnabled(): Boolean

    fun setStorefrontVaultEnabled(enabled: Boolean)

    fun getVaultLastUploadedEpochMs(): Long?

    fun recordVaultLastUploadedEpochMs(epochMs: Long)

    fun recordExternalEncryptedBackupEpochMs(epochMs: Long)

    suspend fun computeCurrentBackupHealth(): BackupHealthSummary?

    suspend fun computeDetailedBackupHealth(): BackupHealthSummary
}

interface BackofficeEngine :
    SyncStatusPort,
    ListingCatalogPort,
    FulfillmentPort,
    CustomerOrderPort,
    SettingsAndBackupPort
