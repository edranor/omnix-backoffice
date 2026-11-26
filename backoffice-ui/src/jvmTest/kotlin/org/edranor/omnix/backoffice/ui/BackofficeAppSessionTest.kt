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
        val mutableSyncProgress = MutableStateFlow(SyncProgressState())
        override val syncProgress: StateFlow<SyncProgressState> = mutableSyncProgress.asStateFlow()
        override val customers: StateFlow<List<StorefrontCustomerDto>> =
            MutableStateFlow<List<StorefrontCustomerDto>>(emptyList()).asStateFlow()

        var warehouseAvailable = false
        var warehouseAvailableCalls = 0
        var getWarehouseItemsForSaleCalls = 0
        var getWarehouseItemsByIdsCalls = 0
        var getAllListingsCalls = 0
        var getAllInquiriesCalls = 0
        var listingsData: List<BackofficeListing> = emptyList()
        var recentEventsData: List<BackofficeSyncEvent> = emptyList()
        var daemonPrintersData: List<String> = emptyList()
        val daemonSpooledPrinters = mutableListOf<String?>()
        val settings = mutableMapOf<String, String>()

        override suspend fun getDaemonPrinters(): List<String> = daemonPrintersData

        override suspend fun renderInvoicePdfBytes(orderData: org.edranor.omnix.backoffice.storefront.domain.OrderSlipData): Result<ByteArray> =
            Result.success("%PDF-1.4-invoice".encodeToByteArray())

        override suspend fun printPdfOnDaemon(pdfBytes: ByteArray, printerName: String?, jobName: String): Result<Boolean> {
            daemonSpooledPrinters += printerName
            return Result.success(true)
        }

        override suspend fun runSyncCycle(baseUrl: String, token: String, reconcileCatalog: Boolean): Result<SyncCycleResult> =
            Result.success(SyncCycleResult())

        override suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int> = Result.success(0)
        override suspend fun reloadLocalMirrors() {}
        override suspend fun stopSyncLoop() {}
        override suspend fun stopSyncLoopAndAwait() {}
        override suspend fun startSyncLoop(intervalMs: Long) {}
        override suspend fun reconcileCatalog(baseUrl: String, token: String): Result<Int> = Result.success(0)
        override suspend fun pushSyncHeartbeat(baseUrl: String, token: String, syncStatus: String, lastSummary: String) {}
        override suspend fun restoreStorefrontFromLocalMaster(baseUrl: String, token: String): Result<MasterRestoreSummary> =
            Result.failure(UnsupportedOperationException())

        override suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse> =
            Result.failure(UnsupportedOperationException())

        override suspend fun getAllListings(): List<BackofficeListing> {
            getAllListingsCalls++
            return listingsData
        }

        override suspend fun getListing(inventoryItemId: String): BackofficeListing? = null
        override suspend fun getListingBySku(sku: String): BackofficeListing? = null
        override suspend fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing> {
            getAllListingsCalls++
            return emptyList()
        }

        override suspend fun buildOrderReferenceLookup(): org.edranor.omnix.backoffice.storefront.domain.OrderReferenceLookup =
            org.edranor.omnix.backoffice.storefront.domain.OrderReferenceLookup(emptyMap(), emptyMap())

        override suspend fun updateListingStatus(inventoryItemId: String, listingStatus: String, askingPrice: Double, lastSyncedAt: String) {}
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
            return warehouseAvailable
        }

        override suspend fun getWarehouseDatabaseNames(): List<String> = emptyList()
        override suspend fun getWarehouseDatabasePath(): String? = null
        override suspend fun setWarehouseDatabasePath(path: String) {}
        override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> {
            getWarehouseItemsForSaleCalls++
            return emptyList()
        }
        override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> {
            getWarehouseItemsByIdsCalls++
            return emptyMap()
        }

        override suspend fun getWarehouseAvailableCountries(): List<String> = listOf("Various")
        override suspend fun getWarehouseImageBytes(hash: String): ByteArray? = null
        override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean = true
        override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int = 0
        override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean = false
        override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {}
        override suspend fun openItemInOmnix(
            inventoryItemId: String?,
            referenceItemId: String?,
            sku: String?,
            edit: Boolean,
        ): Result<org.edranor.omnix.backoffice.storefront.domain.OpenInOmnixResult> =
            Result.success(
                org.edranor.omnix.backoffice.storefront.domain.OpenInOmnixResult(
                    success = true,
                    inventoryItemId = inventoryItemId,
                    referenceItemId = referenceItemId,
                ),
            )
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

        override suspend fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> = recentEventsData
        override suspend fun logSyncEvent(request: LogSyncEventRequest) {}
        override suspend fun getAllInquiries(): List<BackofficeInquiry> {
            getAllInquiriesCalls++
            return emptyList()
        }

        override suspend fun getInquiry(inquiryId: String): BackofficeInquiry? = null
        override suspend fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) {}
        override suspend fun getAllReservations(): List<BackofficeReservation> = emptyList()
        override suspend fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation? = null
        override suspend fun saveReservation(params: SaveReservationParams) {}
        override suspend fun updateReservationStatus(reservationId: String, status: String, completedAt: String?, notes: String?) {}
        override suspend fun updateReservationDispatch(
            reservationId: String,
            status: String,
            completedAt: String?,
            dispatchedAt: String?,
            trackingNumber: String?,
            trackingCarrier: String?,
            notes: String?,
        ) {}

        override suspend fun extendReservationHold(reservationId: String, holdExpiresAt: String) {}
        override suspend fun updateReservationPostage(reservationId: String, postageAmount: Double) {}
        override suspend fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation> = emptyList()

        override suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> =
            Result.failure(UnsupportedOperationException())

        override suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>> =
            Result.success(emptyList())

        override suspend fun updateRemoteOrder(
            baseUrl: String,
            token: String,
            request: UpdateStorefrontOrderRequest,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = emptyList()
        override suspend fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>) {}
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

        override suspend fun getAllStorefrontOrders(): List<StorefrontOrderDto> = emptyList()
        override suspend fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) {}
        override suspend fun countStorefrontCustomers(): Long = 0L
        override suspend fun countStorefrontOrders(): Long = 0L
        override suspend fun countCmsAssets(): Long = 0L
        override suspend fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? = null
        override suspend fun aggregateStorefrontOrders(
            mirroredOrders: List<StorefrontOrderDto>?,
            completedOnly: Boolean,
            requireBuyerEmailForReservations: Boolean,
            includeSoldListings: Boolean,
            includeArchiveFile: Boolean,
            truncateDatesToIsoDay: Boolean,
            baseUrl: String,
        ): List<StorefrontOrderDto> = emptyList()

        override suspend fun getSetting(key: String): String? = settings[key]
        override suspend fun getStringSetting(key: String, defaultValue: String): String = settings[key] ?: defaultValue
        override suspend fun getIntSetting(key: String, defaultValue: Int): Int = settings[key]?.toIntOrNull() ?: defaultValue
        override suspend fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean =
            settings[key]?.toBooleanStrictOrNull() ?: defaultValue

        override suspend fun setSetting(key: String, value: String) {
            settings[key] = value
        }

        override suspend fun saveSettingsBatch(entries: Map<String, String>) {
            settings.putAll(entries)
        }

        override suspend fun isDaemonPaused(): Boolean = false
        override suspend fun isDaemonServiceActive(): Boolean = true
        override fun currentIsoTimestamp(): String = PlatformTime.currentIsoTimestamp()
        override suspend fun getMinimumBundleValue(): Double = 0.0
        override suspend fun setMinimumBundleValue(value: Double) {}
        override suspend fun loadEmailTemplatesConfig(): EmailTemplatesConfig = EmailTemplatesConfig()
        override suspend fun saveEmailTemplatesConfig(config: EmailTemplatesConfig) {}
        override suspend fun getShippingRateOptions(): List<ShippingRateOption> = ShippingRateConfig.defaultShippingRateOptions()
        override suspend fun setShippingRateOptions(options: List<ShippingRateOption>) {}
        override suspend fun hasStorefrontConfigSnapshot(): Boolean = false
        override suspend fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {}
        override suspend fun isStorefrontConfigDirty(): Boolean = false
        override suspend fun setStorefrontConfigDirty(dirty: Boolean) {}
        override suspend fun updateStorefrontConfig(
            baseUrl: String,
            token: String,
            payload: StorefrontConfigPayload,
        ): Result<StorefrontConfigPayload> = Result.success(payload)

        override suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String> =
            Result.success("Sent")

        override suspend fun getCmsAssetBytes(hash: String): ByteArray? = null
        override suspend fun saveCmsAsset(hash: String, contentType: String, data: ByteArray) {}
        override suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray> =
            Result.failure(UnsupportedOperationException())

        override suspend fun uploadRemoteImage(
            baseUrl: String,
            token: String,
            hash: String,
            bytes: ByteArray,
            mimeType: String,
        ): Result<Unit> = Result.success(Unit)

        override suspend fun getPluginsSnapshot(): List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto> = emptyList()
        override suspend fun savePluginsSnapshot(plugins: List<org.edranor.omnix.backoffice.storefront.domain.PluginStateDto>) {}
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
            graceSeconds: Int?,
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

        override suspend fun clearAllStorefrontRecords() {}
        override suspend fun exportShopData(
            options: org.edranor.omnix.backoffice.export.ShopExportOptions,
        ): org.edranor.omnix.backoffice.export.ShopExportResult = throw UnsupportedOperationException()

        override suspend fun loadBackupEncryptionConfig() = null
        override suspend fun saveBackupEncryptionConfig(config: org.edranor.omnix.backoffice.platform.BackupEncryptionConfig) {}
        override suspend fun setEncryptLocalSnapshots(enabled: Boolean) {}
        override suspend fun isBackupIncludeWarehouseEnabled(): Boolean = false
        override suspend fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {}
        override suspend fun isStorefrontVaultEnabled(): Boolean = false
        override suspend fun setStorefrontVaultEnabled(enabled: Boolean) {}
        override suspend fun getVaultLastUploadedEpochMs(): Long? = null
        override suspend fun recordVaultLastUploadedEpochMs(epochMs: Long) {}
        override suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long) {}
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
    fun `syncGeneration bursts during active sync coalesce and avoid off-tab and full warehouse scans`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine().apply {
            warehouseAvailable = true
            listingsData = listOf(
                BackofficeListing(
                    inventoryItemId = "inv_sync_1",
                    storefrontListingId = "lst_sync_1",
                    sku = "COIN-10001",
                    listingStatus = "ACTIVE",
                    askingPrice = 50.0,
                    listingTitleOverride = "1902 Sovereign",
                    payloadJson = """{"inventoryItemId":"inv_sync_1","targetChannel":"direct","pricing":{"askingPrice":50.0,"currency":"GBP"},"item":{"title":"1902 Sovereign","sku":"COIN-10001"}}""",
                ),
            )
            recentEventsData = listOf(
                BackofficeSyncEvent(
                    eventId = "evt_autopub_inv_sync_1",
                    timestamp = "2026-11-25T16:30:00",
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = "inv_sync_1",
                    channel = "DIRECT",
                    summary = "Auto-published item 1902 Sovereign with SKU COIN-10001.",
                    rawPayloadJson = "{}",
                ),
            )
        }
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
            initialDestination = AppNavigationDestination.DASHBOARD,
            initialWindowVisible = true,
            pollingIntervalMs = 60_000L,
            ioDispatcher = dispatcher,
        )

        runCurrent()
        val baselineListingsCalls = engine.getAllListingsCalls
        val baselineForSaleCalls = engine.getWarehouseItemsForSaleCalls
        val baselineByIdsCalls = engine.getWarehouseItemsByIdsCalls

        // Simulate rapid batch completions during initial sync
        engine.mutableSyncProgress.value = SyncProgressState(isSyncing = true, phase = "Publishing...")
        for (gen in 1L..10L) {
            engine.mutableSyncGeneration.value = gen
            advanceTimeBy(100L)
            runCurrent()
        }
        // Still within debounce window -> no refresh storm yet
        assertEquals(baselineListingsCalls, engine.getAllListingsCalls)

        // Advance past debounce window -> exactly 1 coalesced Dashboard refresh, 0 full warehouse scans, 0 by-ID lookups
        advanceTimeBy(BackofficeAppSession.SYNCING_REFRESH_DEBOUNCE_MS)
        runCurrent()
        assertEquals(baselineListingsCalls + 1, engine.getAllListingsCalls, "Expected 1 coalesced Dashboard refresh while syncing")
        assertEquals(baselineForSaleCalls, engine.getWarehouseItemsForSaleCalls, "Dashboard must skip full warehouse scan while syncing")
        assertEquals(baselineByIdsCalls, engine.getWarehouseItemsByIdsCalls, "Dashboard must skip warehouse lookup when listing has local description")
        assertEquals(1, dashboard.uiState.value.recentEvents.size)
        assertEquals(1, dashboard.uiState.value.activeCount)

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

    @Test
    fun `BackofficeAppSession runs all 7 ViewModels over HTTP via RemoteBackofficeEngine against live host`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val tempDir = java.nio.file.Files.createTempDirectory("omnix-ui-remote-session-test").toFile()
        val freePort = java.net.ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_ui_remote_token_12345"
        val host = org.edranor.omnix.backoffice.runtime.BackofficeServiceHost.start(
            org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig(
                dbFile = java.io.File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = freePort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        host.repository.setSetting(
            org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME,
            "Remote Session Shop",
        )
        val remoteEngine = org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$freePort",
            token = apiToken,
            startStatePolling = false,
        )
        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(engine = remoteEngine),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            assertTrue(session.dashboard != null)
            assertTrue(session.listings != null)
            assertTrue(session.fulfillment != null)
            assertTrue(session.customers != null)
            assertTrue(session.reports != null)
            assertTrue(session.cms != null)
            assertTrue(session.settings != null)
            assertEquals("Remote Session Shop", remoteEngine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_NAME))
        } finally {
            session.close()
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `desktopRemote capabilities gate autostart while preserving local printers and local Omnix Desktop`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine()
        var autostartSetCalls = 0
        val fakeAutostart = object : org.edranor.omnix.backoffice.platform.BackgroundServiceController {
            override val isAutostartSupported: Boolean = true
            override fun isAutostartEnabled(): Boolean = true
            override fun setAutostartEnabled(enabled: Boolean): Boolean {
                autostartSetCalls++
                return true
            }
            override fun getAutostartCommand(): String = "/usr/bin/omnix-backoffice"
        }
        val fakePrinter = object : org.edranor.omnix.backoffice.platform.DocumentPrinter {
            override suspend fun printOrderSlipHtml(html: String): Boolean = true
            override suspend fun generateOrderSlipPdf(
                orderData: org.edranor.omnix.backoffice.storefront.domain.OrderSlipData,
                outputPath: String?,
            ): Boolean = true
            override suspend fun getAvailablePrinters(): List<String> = listOf("Brother_QL_800", "HP_LaserJet")
        }

        val caps = org.edranor.omnix.backoffice.platform.ClientCapabilities.desktopRemote()
        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(
                engine = engine,
                autostartController = fakeAutostart,
                documentPrinter = fakePrinter,
                capabilities = caps,
            ),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            advanceUntilIdle()
            val settingsVm = requireNotNull(session.settings)
            val customersVm = requireNotNull(session.customers)
            assertEquals(caps, session.capabilities)
            assertEquals(caps, customersVm.capabilities)
            assertTrue(settingsVm.connectivityState.value.isRemoteEngine)
            assertEquals(false, settingsVm.connectivityState.value.isAutostartSupported)
            assertEquals(false, settingsVm.connectivityState.value.isAutostartEnabled)

            // Attempting to toggle autostart against a remote engine must not invoke local autostartController.
            settingsVm.toggleAutostart(true)
            assertEquals(0, autostartSetCalls)
            assertTrue(settingsVm.feedbackState.value.isError)
            assertTrue(settingsVm.feedbackState.value.feedbackMessage.orEmpty().contains("remote BackOffice host"))

            // Local printers remain available on a PC thin client connected to a NAS daemon.
            assertTrue(settingsVm.printersAndTemplatesState.value.supportsLocalPrinters)
            assertEquals(false, settingsVm.printersAndTemplatesState.value.supportsAirPrint)
            assertEquals(listOf("Brother_QL_800", "HP_LaserJet"), settingsVm.printersAndTemplatesState.value.availablePrinters)

            val options = org.edranor.omnix.backoffice.ui.settings.buildAvailablePrinterOptions(
                detectedPrinters = settingsVm.printersAndTemplatesState.value.availablePrinters,
                capabilities = caps,
            )
            assertEquals(listOf("SYSTEM_DEFAULT", "PDF_VIEWER", "Brother_QL_800", "HP_LaserJet"), options)
        } finally {
            session.close()
        }
    }

    @Test
    fun `iPadRemote capabilities expose AirPrint and suppress local OS printers and autostart`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine()
        var printerQueryCalls = 0
        val fakePrinter = object : org.edranor.omnix.backoffice.platform.DocumentPrinter {
            override suspend fun printOrderSlipHtml(html: String): Boolean = true
            override suspend fun generateOrderSlipPdf(
                orderData: org.edranor.omnix.backoffice.storefront.domain.OrderSlipData,
                outputPath: String?,
            ): Boolean = true
            override suspend fun getAvailablePrinters(): List<String> {
                printerQueryCalls++
                return listOf("ShouldNotAppear")
            }
        }

        val caps = org.edranor.omnix.backoffice.platform.ClientCapabilities.iPadRemote()
        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(
                engine = engine,
                documentPrinter = fakePrinter,
                capabilities = caps,
            ),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            advanceUntilIdle()
            val settingsVm = requireNotNull(session.settings)
            val customersVm = requireNotNull(session.customers)
            assertEquals(caps, customersVm.capabilities)
            assertEquals(0, printerQueryCalls)
            assertTrue(settingsVm.connectivityState.value.isRemoteEngine)
            assertEquals(false, settingsVm.connectivityState.value.isAutostartSupported)
            assertEquals(false, settingsVm.printersAndTemplatesState.value.supportsLocalPrinters)
            assertTrue(settingsVm.printersAndTemplatesState.value.supportsAirPrint)
            assertEquals(emptyList(), settingsVm.printersAndTemplatesState.value.availablePrinters)

            val options = org.edranor.omnix.backoffice.ui.settings.buildAvailablePrinterOptions(
                detectedPrinters = listOf("ShouldNotAppear"),
                capabilities = caps,
            )
            assertEquals(listOf("SYSTEM_DEFAULT", "AIRPRINT", "PDF_VIEWER"), options)
            assertEquals("AirPrint (iOS / iPadOS)", org.edranor.omnix.backoffice.ui.settings.formatPrinterOptionLabel("AIRPRINT"))
        } finally {
            session.close()
        }
    }

    @Test
    fun `inferClientCapabilities preserves preferLocalOmnixDesktop on RemoteBackofficeEngine without conflating remote with iPad`() {
        val pcRemoteEngine = org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine(
            baseUrl = "http://192.168.1.50:8787",
            token = "tok",
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
        )
        val iPadRemoteEngine = org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine(
            baseUrl = "http://192.168.1.50:8787",
            token = "tok",
            startStatePolling = false,
            preferLocalOmnixDesktop = false,
        )
        try {
            val pcCaps = org.edranor.omnix.backoffice.inferClientCapabilities(engine = pcRemoteEngine)
            assertTrue(pcCaps.isRemoteEngine)
            assertTrue(pcCaps.supportsLocalOmnixDesktop)

            val iPadCaps = org.edranor.omnix.backoffice.inferClientCapabilities(engine = iPadRemoteEngine)
            assertTrue(iPadCaps.isRemoteEngine)
            assertEquals(false, iPadCaps.supportsLocalOmnixDesktop)
        } finally {
            pcRemoteEngine.close()
            iPadRemoteEngine.close()
        }
    }

    @Test
    fun `SettingsViewModel loads daemon printers and persists PrintTarget only when remote daemon exposes printers`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine().apply {
            daemonPrintersData = listOf("Brother_QL_800", "HP_LaserJet")
        }
        val caps = org.edranor.omnix.backoffice.platform.ClientCapabilities.iPadRemote()
        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(
                engine = engine,
                capabilities = caps,
            ),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            advanceUntilIdle()
            val settingsVm = requireNotNull(session.settings)
            assertEquals(listOf("Brother_QL_800", "HP_LaserJet"), settingsVm.printersAndTemplatesState.value.daemonPrinters)
            assertEquals(
                org.edranor.omnix.backoffice.platform.PrintTarget.LOCAL,
                settingsVm.printersAndTemplatesState.value.printTarget,
            )

            settingsVm.savePrinterSettings(
                documentPrinter = "HP_LaserJet",
                labelPrinter = "Brother_QL_800",
                invoicePrinter = "HP_LaserJet",
                outputMode = "DIRECT",
                printTarget = org.edranor.omnix.backoffice.platform.PrintTarget.DAEMON_HOST,
            )
            advanceUntilIdle()

            assertEquals(
                org.edranor.omnix.backoffice.platform.PrintTarget.DAEMON_HOST,
                settingsVm.printersAndTemplatesState.value.printTarget,
            )
            assertEquals(
                "DAEMON_HOST",
                engine.settings[org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.PRINT_TARGET],
            )
        } finally {
            session.close()
        }
    }

    @Test
    fun `SettingsViewModel testPrintInvoice honors unsaved printerNameOverride and DAEMON_HOST printTargetOverride`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val engine = FakeBackofficeEngine().apply {
            daemonPrintersData = listOf("Brother_QL_800", "HP_LaserJet_Host")
        }
        val caps = org.edranor.omnix.backoffice.platform.ClientCapabilities.iPadRemote()
        val session = BackofficeAppSession.fromDependencies(
            dependencies = org.edranor.omnix.backoffice.AppDependencies(
                engine = engine,
                capabilities = caps,
            ),
            initialWindowVisible = false,
            ioDispatcher = dispatcher,
        )
        try {
            advanceUntilIdle()
            val settingsVm = requireNotNull(session.settings)

            // Saved printTarget is still LOCAL and saved printerInvoice is SYSTEM_DEFAULT,
            // but the user selected DAEMON_HOST + HP_LaserJet_Host in the UI and clicked Test Invoice Print.
            settingsVm.testPrintInvoice(
                printerNameOverride = "HP_LaserJet_Host",
                outputModeOverride = "DIRECT",
                printTargetOverride = org.edranor.omnix.backoffice.platform.PrintTarget.DAEMON_HOST,
            )
            advanceUntilIdle()

            assertEquals(listOf<String?>("HP_LaserJet_Host"), engine.daemonSpooledPrinters)
            assertEquals(false, settingsVm.feedbackState.value.isError)
            assertTrue(settingsVm.feedbackState.value.feedbackMessage.orEmpty().contains("BackOffice Host Service"))
        } finally {
            session.close()
        }
    }
}
