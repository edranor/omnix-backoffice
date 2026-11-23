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

package org.edranor.omnix.backoffice.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.AppNavigationDestination
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.MasterRestoreSummary
import org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.SyncCycleResult
import org.edranor.omnix.backoffice.storefront.domain.SyncProgressState
import org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest
import org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BackofficeAppSessionTest {

    private class FakeBackofficeEngine : BackofficeEngine {
        val mutableSyncGeneration = MutableStateFlow(0L)
        override val syncGeneration: StateFlow<Long> = mutableSyncGeneration.asStateFlow()
        override val syncProgress: StateFlow<SyncProgressState> = MutableStateFlow(SyncProgressState()).asStateFlow()
        override val customers: StateFlow<List<StorefrontCustomerDto>> =
            MutableStateFlow<List<StorefrontCustomerDto>>(emptyList()).asStateFlow()

        var warehouseAvailableCalls = 0
        var getAllListingsCalls = 0
        var getAllInquiriesCalls = 0
        val settings = mutableMapOf<String, String>()

        override suspend fun runSyncCycle(baseUrl: String, token: String, reconcileCatalog: Boolean): Result<SyncCycleResult> =
            Result.success(SyncCycleResult())

        override suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int> = Result.success(0)
        override suspend fun reloadLocalMirrors() {}
        override fun stopSyncLoop() {}
        override suspend fun stopSyncLoopAndAwait() {}
        override fun startSyncLoop(baseUrlProvider: () -> String?, tokenProvider: () -> String?, intervalMs: Long) {}
        override suspend fun reconcileCatalog(baseUrl: String, token: String): Result<Int> = Result.success(0)
        override suspend fun pushSyncHeartbeat(baseUrl: String, token: String, syncStatus: String, lastSummary: String) {}
        override suspend fun restoreStorefrontFromLocalMaster(baseUrl: String, token: String): Result<MasterRestoreSummary> =
            Result.failure(UnsupportedOperationException())

        override suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse> =
            Result.failure(UnsupportedOperationException())

        override fun getAllListings(): List<BackofficeListing> {
            getAllListingsCalls++
            return emptyList()
        }

        override fun getListing(inventoryItemId: String): BackofficeListing? = null
        override fun getListingBySku(sku: String): BackofficeListing? = null
        override fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing> {
            getAllListingsCalls++
            return emptyList()
        }

        override fun buildOrderReferenceLookup(): UnifiedOrderAggregator.OrderReferenceLookup =
            UnifiedOrderAggregator.OrderReferenceLookup(emptyMap(), emptyMap())

        override fun updateListingStatus(inventoryItemId: String, listingStatus: String, askingPrice: Double, lastSyncedAt: String) {}
        override suspend fun getRemoteListings(
            baseUrl: String,
            token: String,
            status: String?,
        ): Result<List<org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListing>> = Result.success(emptyList())

        override suspend fun pushRemoteStatusUpdate(
            request: org.edranor.omnix.backoffice.storefront.domain.PushRemoteStatusUpdateRequest,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.ListingResponse>? = null

        override suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing? = null
        override suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing? = null
        override suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing? = null
        override suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing? = null
        override suspend fun isWarehouseAvailable(): Boolean {
            warehouseAvailableCalls++
            return false
        }

        override suspend fun getWarehouseDatabaseNames(): List<String> = emptyList()
        override suspend fun getWarehouseDatabasePath(): String? = null
        override suspend fun setWarehouseDatabasePath(path: String) {}
        override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> =
            emptyMap()

        override suspend fun getWarehouseAvailableCountries(): List<String> = listOf("Various")
        override suspend fun getWarehouseImageBytes(hash: String): ByteArray? = null
        override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean = true
        override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int = 0
        override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean = false
        override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {}
        override suspend fun updateWarehouseStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
        ) {}

        override suspend fun clearAllWarehouseStorefrontTracking(): Int = 0
        override suspend fun isZeroPriceAllowed(): Boolean = false
        override suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome =
            ListingPublishOutcome.RemoteRejected("unsupported", isConnectivityFailure = false)

        override fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> = emptyList()
        override fun logSyncEvent(request: LogSyncEventRequest) {}
        override fun getAllInquiries(): List<BackofficeInquiry> {
            getAllInquiriesCalls++
            return emptyList()
        }

        override fun getInquiry(inquiryId: String): BackofficeInquiry? = null
        override fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) {}
        override fun getAllReservations(): List<BackofficeReservation> = emptyList()
        override fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation? = null
        override fun saveReservation(params: SaveReservationParams) {}
        override fun updateReservationStatus(reservationId: String, status: String, completedAt: String?, notes: String?) {}
        override fun updateReservationDispatch(
            reservationId: String,
            status: String,
            completedAt: String?,
            dispatchedAt: String?,
            trackingNumber: String?,
            trackingCarrier: String?,
            notes: String?,
        ) {}

        override fun extendReservationHold(reservationId: String, holdExpiresAt: String) {}
        override fun updateReservationPostage(reservationId: String, postageAmount: Double) {}
        override fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation> = emptyList()

        override suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> =
            Result.failure(UnsupportedOperationException())

        override suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>> =
            Result.success(emptyList())

        override suspend fun updateRemoteOrder(
            baseUrl: String,
            token: String,
            request: UpdateStorefrontOrderRequest,
        ): Result<Unit> = Result.success(Unit)

        override fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = emptyList()
        override fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>) {}
        override suspend fun refreshRemoteCustomers(baseUrl: String, token: String): Result<List<StorefrontCustomerDto>> =
            Result.success(emptyList())

        override suspend fun updateRemoteCustomer(
            baseUrl: String,
            token: String,
            request: org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun importOcfArchiveToLocalMirror(
            rawJson: String,
        ): org.edranor.omnix.backoffice.storefront.domain.LocalMirrorImportSummary =
            throw UnsupportedOperationException()

        override suspend fun importOcfArchiveRemote(
            baseUrl: String,
            token: String,
            rawJson: String,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.OcfMigrationResponse> =
            Result.failure(UnsupportedOperationException())

        override fun getAllStorefrontOrders(): List<StorefrontOrderDto> = emptyList()
        override fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) {}
        override fun countStorefrontCustomers(): Long = 0L
        override fun countStorefrontOrders(): Long = 0L
        override fun countCmsAssets(): Long = 0L
        override fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? = null
        override fun aggregateStorefrontOrders(
            mirroredOrders: List<StorefrontOrderDto>?,
            completedOnly: Boolean,
            requireBuyerEmailForReservations: Boolean,
            includeSoldListings: Boolean,
            includeArchiveFile: Boolean,
            truncateDatesToIsoDay: Boolean,
            baseUrl: String,
        ): List<StorefrontOrderDto> = emptyList()

        override fun getSetting(key: String): String? = settings[key]
        override fun getStringSetting(key: String, defaultValue: String): String = settings[key] ?: defaultValue
        override fun getIntSetting(key: String, defaultValue: Int): Int = settings[key]?.toIntOrNull() ?: defaultValue
        override fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean =
            settings[key]?.toBooleanStrictOrNull() ?: defaultValue

        override fun setSetting(key: String, value: String) {
            settings[key] = value
        }

        override fun runSettingsTransaction(block: () -> Unit) = block()
        override fun isDaemonPaused(): Boolean = false
        override fun isDaemonServiceActive(): Boolean = true
        override fun currentIsoTimestamp(): String = PlatformTime.currentIsoTimestamp()
        override fun getMinimumBundleValue(): Double = 0.0
        override fun setMinimumBundleValue(value: Double) {}
        override fun loadEmailTemplatesConfig(): EmailTemplatesConfig = EmailTemplatesConfig()
        override fun saveEmailTemplatesConfig(config: EmailTemplatesConfig) {}
        override fun getShippingRateOptions(): List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions()
        override fun setShippingRateOptions(options: List<ShippingRateOption>) {}
        override fun hasStorefrontConfigSnapshot(): Boolean = false
        override fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {}
        override fun updateStorefrontConfigSnapshot(
            transform: (StorefrontConfigPayload) -> StorefrontConfigPayload,
        ): StorefrontConfigPayload = transform(
            StorefrontConfigPayload(
                branding = org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding(storeName = "Test Store"),
                aboutPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage(),
                contactPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage(),
                termsPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage(),
            ),
        )

        override fun isStorefrontConfigDirty(): Boolean = false
        override fun setStorefrontConfigDirty(dirty: Boolean) {}
        override suspend fun updateStorefrontConfig(
            baseUrl: String,
            token: String,
            payload: StorefrontConfigPayload,
        ): Result<StorefrontConfigPayload> = Result.success(payload)

        override suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String> =
            Result.success("Sent")

        override fun getCmsAssetBytes(hash: String): ByteArray? = null
        override fun saveCmsAsset(hash: String, contentType: String, data: ByteArray) {}
        override suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray> =
            Result.failure(UnsupportedOperationException())

        override suspend fun uploadRemoteImage(
            baseUrl: String,
            token: String,
            hash: String,
            bytes: ByteArray,
            mimeType: String,
        ): Result<Unit> = Result.success(Unit)

        override fun getPluginsSnapshot(): List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto> = emptyList()
        override fun savePluginsSnapshot(plugins: List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto>) {}
        override suspend fun getRemotePlugins(
            baseUrl: String,
            token: String,
        ): Result<List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto>> = Result.success(emptyList())

        override suspend fun updateRemotePlugin(
            baseUrl: String,
            token: String,
            request: org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto> =
            Result.failure(UnsupportedOperationException())

        override suspend fun getRemoteVaultStatus(
            baseUrl: String,
            token: String,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto> =
            Result.failure(UnsupportedOperationException())

        override suspend fun uploadVaultBackup(
            baseUrl: String,
            token: String,
            encryptedBytes: ByteArray,
            sha256Hex: String,
            keyFingerprint: String,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.VaultUploadResponseDto> =
            Result.failure(UnsupportedOperationException())

        override suspend fun downloadLatestVaultBackup(baseUrl: String, token: String): Result<ByteArray> =
            Result.failure(UnsupportedOperationException())

        override suspend fun getApiKeysStatus(
            baseUrl: String,
            token: String,
            ensurePulseKey: Boolean,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse> =
            Result.failure(UnsupportedOperationException())

        override suspend fun rotateApiKey(
            baseUrl: String,
            token: String,
            target: String,
            newKey: String?,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyResponse> =
            Result.failure(UnsupportedOperationException())

        override suspend fun purgeAllRemoteListings(
            baseUrl: String,
            token: String,
            purge: Boolean,
            purgeOrders: Boolean,
            purgeCustomers: Boolean,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.PurgeListingsResponse> =
            Result.failure(UnsupportedOperationException())

        override fun clearAllStorefrontRecords() {}
        override suspend fun exportShopData(
            options: org.edranor.omnix.backoffice.export.ShopExportOptions,
        ): org.edranor.omnix.backoffice.export.ShopExportResult = throw UnsupportedOperationException()

        override fun loadBackupEncryptionConfig() = null
        override fun saveBackupEncryptionConfig(config: org.edranor.omnix.backoffice.platform.BackupEncryptionConfig) {}
        override fun setEncryptLocalSnapshots(enabled: Boolean) {}
        override fun isBackupIncludeWarehouseEnabled(): Boolean = false
        override fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {}
        override fun isStorefrontVaultEnabled(): Boolean = false
        override fun setStorefrontVaultEnabled(enabled: Boolean) {}
        override fun getVaultLastUploadedEpochMs(): Long? = null
        override fun recordVaultLastUploadedEpochMs(epochMs: Long) {}
        override fun recordExternalEncryptedBackupEpochMs(epochMs: Long) {}
        override suspend fun computeCurrentBackupHealth(): BackupHealthSummary? = null
        override suspend fun computeDetailedBackupHealth(): BackupHealthSummary = BackupHealthSummary()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `syncGeneration fan-out refreshes dashboard listings and fulfillment without Compose`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine()
        val dashboard = DashboardViewModel(engine = engine, ioDispatcher = dispatcher)
        val listings = ListingsViewModel(engine = engine, ioDispatcher = dispatcher)
        val fulfillment = FulfillmentViewModel(engine = engine, ioDispatcher = dispatcher)

        val session = BackofficeAppSession(
            syncStatusPort = engine,
            dashboard = dashboard,
            listings = listings,
            fulfillment = fulfillment,
            customers = null,
            reports = null,
            cms = null,
            settings = null,
            initialWindowVisible = false,
            pollingIntervalMs = 15_000L,
            ioDispatcher = dispatcher,
        )

        runCurrent()
        val initialListings = engine.getAllListingsCalls
        val initialInquiries = engine.getAllInquiriesCalls

        engine.mutableSyncGeneration.value = 1L
        runCurrent()
        advanceUntilIdle()

        assertTrue(engine.getAllListingsCalls > initialListings, "Expected syncGeneration > 0 to refresh Dashboard & Listings")
        assertTrue(engine.getAllInquiriesCalls > initialInquiries, "Expected syncGeneration > 0 to refresh Fulfillment")

        session.close()
    }

    @Test
    fun `visibility-gated polling pauses when hidden and resumes when visible`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine()
        val dashboard = DashboardViewModel(engine = engine, ioDispatcher = dispatcher)

        val session = BackofficeAppSession(
            syncStatusPort = engine,
            dashboard = dashboard,
            listings = null,
            fulfillment = null,
            customers = null,
            reports = null,
            cms = null,
            settings = null,
            initialDestination = AppNavigationDestination.DASHBOARD,
            initialWindowVisible = false,
            pollingIntervalMs = 15_000L,
            ioDispatcher = dispatcher,
        )

        runCurrent()
        val baselineCalls = engine.warehouseAvailableCalls
        advanceTimeBy(45_000L)
        runCurrent()
        assertEquals(baselineCalls, engine.warehouseAvailableCalls, "Hidden window must not poll")

        session.setWindowVisible(true)
        runCurrent()
        val afterVisibleCalls = engine.warehouseAvailableCalls
        assertTrue(afterVisibleCalls > baselineCalls, "Showing window should trigger immediate refreshLocalStatus")

        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(engine.warehouseAvailableCalls > afterVisibleCalls, "Visible window should poll every 15s")

        session.close()
    }

    @Test
    fun `fromDependencies wires all 7 ViewModels from standalone engine without concrete backend dependencies`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine()

        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(engine = engine),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            assertTrue(session.dashboard != null, "Expected DashboardViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.listings != null, "Expected ListingsViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.fulfillment != null, "Expected FulfillmentViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.customers != null, "Expected CustomersViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.reports != null, "Expected ReportsViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.cms != null, "Expected StorefrontCmsViewModel when standalone BackofficeEngine is provided")
            assertTrue(session.settings != null, "Expected SettingsViewModel when standalone BackofficeEngine is provided")
        } finally {
            session.close()
        }
    }
}
