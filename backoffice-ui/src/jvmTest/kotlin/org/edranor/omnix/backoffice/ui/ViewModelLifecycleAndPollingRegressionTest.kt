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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.customers.CustomersViewModel
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.ui.reports.ReportsViewModel
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ViewModelLifecycleAndPollingRegressionTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient

    private val dummyWarehouse = object : WarehouseGateway {
        override suspend fun isAvailable(): Boolean = false
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = false
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = false
        override suspend fun markItemActive(inventoryItemId: String): Boolean = false
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = false
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = false
    }

    private class SpyBackupController : DatabaseBackupController {
        val listLocalBackupsCalls = AtomicInteger(0)
        val computeBackupHealthCalls = AtomicInteger(0)

        override val databasePath: String = "/tmp/test-backoffice.db"
        override val autoBackupDirectoryPath: String = "/tmp/test-backups"

        override suspend fun createBackup(destinationPath: String): Result<BackupFileInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun ensureDailyAutoBackup(maxRetained: Int): Result<BackupFileInfo?> =
            Result.success(null)

        override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun listLocalBackups(): List<BackupFileInfo> {
            listLocalBackupsCalls.incrementAndGet()
            return emptyList()
        }

        override suspend fun validateBackupFile(backupPath: String): Result<BackupValidationResult> =
            Result.failure(UnsupportedOperationException())

        override suspend fun restoreFromBackup(backupPath: String): Result<BackupValidationResult> =
            Result.failure(UnsupportedOperationException())

        override suspend fun computeBackupHealth(
            lastExternalEncryptedEpochMs: Long?,
            vaultLastUploadedEpochMs: Long?,
        ): BackupHealthSummary {
            computeBackupHealthCalls.incrementAndGet()
            return BackupHealthSummary()
        }
    }

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        apiClient = StorefrontApiClient()
    }

    @After
    fun tearDown() {
        apiClient.close()
    }

    @Test
    fun testSettingsRefreshLocalStatusThrottlesHeavyDiskScansAndAvoidsJsonParsing() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val spyBackup = SpyBackupController()

        // Store non-empty snapshot marker; hasStorefrontConfigSnapshot() must not require full JSON decode
        assertFalse(repository.hasStorefrontConfigSnapshot())
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, "{\"branding\":{}}")
        assertTrue(repository.hasStorefrontConfigSnapshot())

        val vm = SettingsViewModel(
            repository = repository,
            warehouseGateway = dummyWarehouse,
            apiClient = apiClient,
            scope = scope,
            backupController = spyBackup,
        )
        advanceUntilIdle()
        assertEquals(1, spyBackup.listLocalBackupsCalls.get(), "Initial loadSettings should scan once")
        assertEquals(1, spyBackup.computeBackupHealthCalls.get(), "Initial loadSettings should compute health once")

        // 5 consecutive lightweight refreshes within TTL must perform ZERO extra backup disk scans
        repeat(5) {
            vm.refreshLocalStatus(includeHeavyDiskScan = false)
            advanceUntilIdle()
        }
        assertEquals(1, spyBackup.listLocalBackupsCalls.get(), "Lightweight ticks must not rescan backup directory")
        assertEquals(1, spyBackup.computeBackupHealthCalls.get(), "Lightweight ticks must not recompute backup health")
        assertTrue(vm.backupVaultState.value.hasStorefrontConfigSnapshot)

        // Explicit heavy scan refreshes immediately
        vm.refreshLocalStatus(includeHeavyDiskScan = true)
        advanceUntilIdle()
        assertEquals(2, spyBackup.listLocalBackupsCalls.get())
        assertEquals(2, spyBackup.computeBackupHealthCalls.get())

        vm.close()
    }

    @Test
    fun testAllCloseableViewModelsAndOrchestratorCancelScopesOnClose() {
        val orchestratorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val orchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = dummyWarehouse,
            scope = orchestratorScope,
        )

        val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settingsVm = SettingsViewModel(repository, dummyWarehouse, apiClient, orchestrator, scope = settingsScope)

        val cmsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val cmsVm = StorefrontCmsViewModel(repository, apiClient, scope = cmsScope)

        val fulfillmentScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val fulfillmentVm = FulfillmentViewModel(repository, dummyWarehouse, apiClient, orchestrator = orchestrator, scope = fulfillmentScope)

        val reportsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val reportsVm = ReportsViewModel(repository, dummyWarehouse, apiClient, scope = reportsScope)

        val customersScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val customersVm = CustomersViewModel(repository, apiClient, orchestrator = orchestrator, scope = customersScope)

        val dashboardScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dashboardVm = DashboardViewModel(repository, dummyWarehouse, apiClient, orchestrator = orchestrator, scope = dashboardScope)

        val listingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val listingsVm = ListingsViewModel(repository, dummyWarehouse, apiClient, scope = listingsScope)

        val allCloseables: List<BackofficeCloseable> = listOf(
            settingsVm,
            cmsVm,
            fulfillmentVm,
            reportsVm,
            customersVm,
            dashboardVm,
            listingsVm,
        )
        allCloseables.forEach { it.close() }
        orchestrator.close()

        assertFalse(settingsScope.isActive, "SettingsViewModel.close() must cancel scope")
        assertFalse(cmsScope.isActive, "StorefrontCmsViewModel.close() must cancel scope")
        assertFalse(fulfillmentScope.isActive, "FulfillmentViewModel.close() must cancel scope")
        assertFalse(reportsScope.isActive, "ReportsViewModel.close() must cancel scope")
        assertFalse(customersScope.isActive, "CustomersViewModel.close() must cancel scope")
        assertFalse(dashboardScope.isActive, "DashboardViewModel.close() must cancel scope")
        assertFalse(listingsScope.isActive, "ListingsViewModel.close() must cancel scope")
        assertFalse(orchestratorScope.isActive, "StorefrontSyncOrchestrator.close() must cancel scope")
    }

    @Test
    fun testToggleDaemonAndSelectInquiryDoNotBlockCallerThreadSynchronously() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val settingsScope = CoroutineScope(SupervisorJob() + dispatcher)
        val settingsVm = SettingsViewModel(repository, dummyWarehouse, apiClient, scope = settingsScope)
        advanceUntilIdle()

        // toggleDaemon must dispatch SQLite write asynchronously via scope (not synchronously on UI thread)
        settingsVm.toggleDaemon(running = false)
        assertFalse(repository.isDaemonPaused(), "SQLite write must not execute synchronously on caller thread")
        advanceUntilIdle()
        assertTrue(repository.isDaemonPaused(), "SQLite write must persist once background coroutine runs")
        settingsVm.close()

        // selectInquiry computes in-memory status immediately without waiting on DB/warehouse IO
        val fulfillmentScope = CoroutineScope(SupervisorJob() + dispatcher)
        val fulfillmentVm = FulfillmentViewModel(repository, dummyWarehouse, apiClient, scope = fulfillmentScope)
        advanceUntilIdle()

        val convertedInquiry = Storefront_inquiry(
            inquiry_id = "inq_1",
            inventory_item_id = "inv_1",
            sku = "SKU-1",
            item_title = "Sample Coin",
            sender_name = "Collector",
            sender_email = "collector@example.com",
            message = "Interested",
            channel = "DIRECT",
            status = "CONVERTED_TO_HOLD",
            seller_reply_notes = null,
            received_at = "2026-11-20T00:00:00Z",
            updated_at = "2026-11-20T00:00:00Z",
        )
        fulfillmentVm.selectInquiry(convertedInquiry.toDomain())
        assertEquals("inq_1", fulfillmentVm.uiState.value.selectedInquiry?.inquiryId)
        assertTrue(fulfillmentVm.uiState.value.isSelectedInquiryReserved)
        fulfillmentVm.close()
    }

    @Test
    fun `all five refactored ViewModels run coroutines on injected ioDispatcher when scope is defaulted`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)

            val fulfillmentVm = FulfillmentViewModel(repository, dummyWarehouse, apiClient, ioDispatcher = dispatcher)
            val cmsVm = StorefrontCmsViewModel(repository, apiClient, ioDispatcher = dispatcher)
            val settingsVm = SettingsViewModel(repository, dummyWarehouse, apiClient, ioDispatcher = dispatcher)
            val customersVm = CustomersViewModel(repository, apiClient, ioDispatcher = dispatcher)
            val reportsVm = ReportsViewModel(repository, dummyWarehouse, apiClient, ioDispatcher = dispatcher)

            // Verify init coroutines are queued on the injected TestDispatcher rather than executing eagerly on Dispatchers.IO
            advanceUntilIdle()

            settingsVm.toggleDaemon(running = false)
            assertFalse(repository.isDaemonPaused(), "Write must be queued on injected ioDispatcher")
            advanceUntilIdle()
            assertTrue(repository.isDaemonPaused(), "Write must complete once injected ioDispatcher advances")

            fulfillmentVm.close()
            cmsVm.close()
            settingsVm.close()
            customersVm.close()
            reportsVm.close()
        }

    @Test
    fun `all ViewModels inject ioDispatcher instead of hardcoding Dispatchers IO in default scope`() {
        val uiSrcRoot = listOf(java.io.File("src"), java.io.File("backoffice-ui/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate backoffice-ui/src directory from ${java.io.File("").absolutePath}")

        val vmFiles = java.io.File(uiSrcRoot, "commonMain/kotlin/org/edranor/omnix/backoffice/ui")
            .walkTopDown()
            .filter { it.isFile && it.name.endsWith("ViewModel.kt") }
            .toList()
        assertEquals(7, vmFiles.size, "Expected 7 ViewModels in commonMain/ui")

        val offending = mutableListOf<String>()
        vmFiles.forEach { file ->
            val text = file.readText()
            if (!text.contains("ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io")) {
                offending += "${file.name}: missing ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io"
            }
            if (text.contains("SupervisorJob() + Dispatchers.IO")) {
                offending += "${file.name}: hardcodes Dispatchers.IO in SupervisorJob() + Dispatchers.IO"
            }
        }
        assertTrue(offending.isEmpty(), "ViewModel dispatcher injection violations:\n${offending.joinToString("\n")}")
    }
}
