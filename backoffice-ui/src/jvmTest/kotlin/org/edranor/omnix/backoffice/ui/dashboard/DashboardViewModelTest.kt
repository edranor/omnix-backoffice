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

package org.edranor.omnix.backoffice.ui.dashboard

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var orchestrator: StorefrontSyncOrchestrator
    private lateinit var viewModel: DashboardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        val apiClient = StorefrontApiClient()
        orchestrator = StorefrontSyncOrchestrator(apiClient, repository, fakeWarehouse)

        // Seed listings and inquiries in repository
        repository.saveListing(
            inventoryItemId = "item_act_1",
            storefrontListingId = "lst_1",
            sku = "COIN-10001",
            listingStatus = "ACTIVE",
            askingPrice = 150.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "item_act_2",
            storefrontListingId = "lst_2",
            sku = "COIN-10002",
            listingStatus = "ACTIVE",
            askingPrice = 250.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "item_res_1",
            storefrontListingId = "lst_3",
            sku = "COIN-10003",
            listingStatus = "RESERVED",
            askingPrice = 75.0,
            payloadJson = "{}",
        )

        repository.saveInquiry(
            inquiryId = "inq_1",
            inventoryItemId = "item_act_1",
            sku = "COIN-10001",
            itemTitle = "Sovereign",
            senderName = "Buyer",
            senderEmail = "buyer@example.com",
            message = "Is this available?",
            status = "UNREAD",
            receivedAt = "2026-11-04",
        )

        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_val_1",
                title = "Invalid Specimen",
                status = "FOR_SALE_INVALID",
                askingPrice = 0.0,
            )
        )

        viewModel = DashboardViewModel(repository, fakeWarehouse, apiClient, orchestrator, ioDispatcher = testDispatcher)
    }

    @After
    fun tearDown() {
        viewModel.close()
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testDashboardKpiAggregation() = runTest(testDispatcher) {
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isWarehouseConnected)
        assertEquals(2, state.activeCount)
        assertEquals(400.0, state.activeTotalValue)
        assertEquals(1, state.exceptionsCount) // 1 in warehouse FOR_SALE_INVALID
        assertEquals(1, state.unreadInquiriesCount)
        assertEquals(0, state.recentSalesCount)
        assertEquals(0.0, state.recentSalesRevenue)
    }

    @Test
    fun testOnboardingChecklistTracksProgressAndPersistsDismissal() = runTest(testDispatcher) {
        // Before first refresh finishes, checklist must not flash prematurely
        assertTrue(!DashboardUiState().showOnboardingChecklist)

        advanceUntilIdle()

        val initial = viewModel.uiState.value
        assertTrue(initial.hasLoadedOnce)
        assertTrue(initial.isWarehouseConnected)
        assertTrue(initial.showOnboardingChecklist)
        assertEquals(1, initial.completedSetupStepsCount)

        viewModel.dismissOnboardingChecklist()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isOnboardingChecklistDismissed)
        assertTrue(!viewModel.uiState.value.showOnboardingChecklist)
        assertEquals("true", repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.ONBOARDING_CHECKLIST_DISMISSED))

        // Refreshing preserves dismissed state
        viewModel.refresh()
        advanceUntilIdle()
        assertTrue(!viewModel.uiState.value.showOnboardingChecklist)
    }

    @Test
    fun testRelistedItemUpdatesRecentSalesCountAndRevenueOnDashboard() = runTest(testDispatcher) {
        advanceUntilIdle()

        // 1. Add a SOLD listing and log an ITEM_SOLD event
        repository.saveListing(
            inventoryItemId = "item_sold_1",
            storefrontListingId = "lst_sold_1",
            sku = "COIN-10004",
            listingStatus = "SOLD",
            askingPrice = 120.0,
            payloadJson = "{}",
        )
        repository.logSyncEvent(
            eventId = "evt_sold_1",
            timestamp = "2026-11-06T10:00:00",
            eventType = "ITEM_SOLD",
            inventoryItemId = "item_sold_1",
            channel = "DIRECT",
            summary = "Marked COIN-10004 as SOLD (£120.00).",
            rawPayloadJson = "{}",
        )

        viewModel.refresh()
        advanceUntilIdle()

        var state = viewModel.uiState.value
        assertEquals(2, state.activeCount)
        assertEquals(400.0, state.activeTotalValue)
        assertEquals(1, state.recentSalesCount)
        assertEquals(120.0, state.recentSalesRevenue)

        // 2. Relist the item: restore status to ACTIVE and log ITEM_RELISTED event
        repository.updateListingStatus("item_sold_1", "ACTIVE")
        repository.logSyncEvent(
            eventId = "evt_relist_1",
            timestamp = "2026-11-07T12:00:00",
            eventType = "ITEM_RELISTED",
            inventoryItemId = "item_sold_1",
            channel = "DIRECT",
            summary = "Relisted COIN-10004; returned to Active status.",
            rawPayloadJson = "{}",
        )

        viewModel.refresh()
        advanceUntilIdle()

        state = viewModel.uiState.value
        // Recent sales count must now be 0, not stuck at 1!
        assertEquals(0, state.recentSalesCount)
        assertEquals(0.0, state.recentSalesRevenue)
        // Active listings count and revenue must be incremented
        assertEquals(3, state.activeCount)
        assertEquals(520.0, state.activeTotalValue)
    }

    @Test
    fun testRecentSalesRevenueFallsBackToWarehousePriceWhenListingPriceNull() = runTest(testDispatcher) {
        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_wh_price_1",
                categoryCode = "COIN",
                title = "1890 Sovereign",
                status = "SOLD",
                askingPrice = 85.0,
            )
        )
        repository.saveListing(
            inventoryItemId = "item_wh_price_1",
            storefrontListingId = "lst_wh_1",
            sku = "COIN-10005",
            listingStatus = "SOLD",
            askingPrice = null,
            payloadJson = "{}",
        )

        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.recentSalesCount)
        assertEquals(85.0, state.recentSalesRevenue)
    }

    @Test
    fun testRecentSalesRespectsArchiveWindowSetting() = runTest(testDispatcher) {
        val recentDate = org.edranor.omnix.backoffice.platform.PlatformTime.currentIsoTimestamp()
        repository.saveReservation(
            org.edranor.omnix.backoffice.storefront.data.SaveReservationParams(
                reservationId = "res_old_sale",
                inventoryItemId = "item_old_sale",
                storefrontListingId = "lst_old_sale",
                sku = "COIN-OLD-1",
                itemTitle = "Old Sold Coin",
                buyerName = "Old Buyer",
                buyerEmail = "old@example.com",
                buyerPostalAddress = null,
                paymentMethod = "BACS",
                agreedPrice = 500.0,
                postageAmount = 0.0,
                currency = "GBP",
                paymentReference = "ORD-OLD-1",
                status = "PAID_SOLD",
                reservedAt = "2020-01-10T10:00:00Z",
                holdExpiresAt = "2020-01-17T10:00:00Z",
                notes = null,
                sourceInquiryId = null,
            ),
        )
        repository.saveReservation(
            org.edranor.omnix.backoffice.storefront.data.SaveReservationParams(
                reservationId = "res_new_sale",
                inventoryItemId = "item_new_sale",
                storefrontListingId = "lst_new_sale",
                sku = "COIN-NEW-1",
                itemTitle = "Recent Sold Coin",
                buyerName = "Recent Buyer",
                buyerEmail = "recent@example.com",
                buyerPostalAddress = null,
                paymentMethod = "BACS",
                agreedPrice = 95.0,
                postageAmount = 0.0,
                currency = "GBP",
                paymentReference = "ORD-NEW-1",
                status = "PAID_SOLD",
                reservedAt = recentDate,
                holdExpiresAt = recentDate,
                notes = null,
                sourceInquiryId = null,
            ),
        )

        viewModel.refresh()
        advanceUntilIdle()

        // Default archive window is 90 days -> old 2020 sale excluded
        var state = viewModel.uiState.value
        assertEquals("90", state.recentSalesWindow)
        assertEquals("Recent Sales (90d)", state.recentSalesCardTitle)
        assertEquals(1, state.recentSalesOrdersCount)
        assertEquals(1, state.recentSalesItemsCount)
        assertEquals(95.0, state.recentSalesRevenue, 0.001)

        // Switching Sold & Archive window to ALL includes the 2020 sale and updates card title
        repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, "ALL")
        viewModel.refresh()
        advanceUntilIdle()

        state = viewModel.uiState.value
        assertEquals("ALL", state.recentSalesWindow)
        assertEquals("Total Sales (All)", state.recentSalesCardTitle)
        assertEquals(2, state.recentSalesOrdersCount)
        assertEquals(2, state.recentSalesItemsCount)
        assertEquals(595.0, state.recentSalesRevenue, 0.001)
    }

    @Test
    fun testRecentActivityItemDescriptionDerivedFromWarehouse() = runTest(testDispatcher) {
        val summary = WarehouseItemSummary(
            inventoryItemId = "item_event_1",
            categoryCode = "COIN",
            title = "1887 Double Florin",
            issueYear = 1887L,
            conditionCode = "EF",
            status = "FOR_SALE",
            additionalText = "Victoria",
        )
        fakeWarehouse.itemsForSale.add(summary)
        repository.logSyncEvent(
            eventId = "evt_1",
            timestamp = "2026-11-05T12:00:00",
            eventType = "PUBLISHED",
            inventoryItemId = "item_event_1",
            channel = "DIRECT",
            summary = "Published item to Storefront",
            rawPayloadJson = "{}",
        )
        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("1887 [Victoria] Grade:EF Double Florin", state.itemDescriptions["item_event_1"])
    }

    @Test
    fun testLegacyAutoPublishEventSummaryReplacesUuidWithDerivedDescription() = runTest(testDispatcher) {
        val summary = WarehouseItemSummary(
            inventoryItemId = "inv_1234567890abcdef",
            title = "1887 Double Florin",
            issueYear = 1887L,
            conditionCode = "EF",
            status = "FOR_SALE",
            additionalText = "Victoria",
            sku = "COIN-10042",
        )
        fakeWarehouse.itemsForSale.add(summary)
        repository.logSyncEvent(
            eventId = "evt_autopub_inv_1234567890abcdef",
            timestamp = "2026-11-13T10:00:00",
            eventType = "ITEM_PUBLISHED",
            inventoryItemId = "inv_1234567890abcdef",
            channel = "DIRECT",
            summary = "Auto-published item inv_1234567890abcdef with SKU COIN-10042.",
            rawPayloadJson = "{}",
        )
        viewModel.refresh()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        val event = state.recentEvents.firstOrNull { it.eventId == "evt_autopub_inv_1234567890abcdef" }
        assertEquals(
            "Auto-published item 1887 [Victoria] Grade:EF Double Florin with SKU COIN-10042.",
            event?.summary,
        )
        assertEquals(false, event?.summary?.contains("inv_") ?: true)
    }

    @Test
    fun testDaemonPausedReflectedInDashboardState() = runTest(testDispatcher) {
        advanceUntilIdle()
        assertEquals(true, viewModel.uiState.value.isDaemonRunning)

        repository.setSetting("sync_daemon_paused", "true")
        viewModel.refresh()
        advanceUntilIdle()

        assertEquals(false, viewModel.uiState.value.isDaemonRunning)

        repository.setSetting("sync_daemon_paused", "false")
        viewModel.refreshLocalStatus()
        advanceUntilIdle()

        assertEquals(true, viewModel.uiState.value.isDaemonRunning)
    }

    @Test
    fun testMirroredActiveHoldCountedOnDashboard() = runTest(testDispatcher) {
        val localEngine = org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = StorefrontApiClient(),
            orchestrator = orchestrator,
        )
        val offlineHealthEngine = object : org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine by localEngine {
            override suspend fun getStorefrontHealth(
                baseUrl: String,
                token: String?,
            ): Result<org.edranor.omnix.backoffice.storefront.domain.HealthResponse> =
                Result.failure(IllegalStateException("Offline in unit test"))
        }
        val vm = DashboardViewModel(offlineHealthEngine, ioDispatcher = testDispatcher)
        try {
            advanceUntilIdle()
            assertEquals(0, vm.uiState.value.pendingHoldsCount)

            // Seed an active hold mirrored from Storefront / Drupal migration (no local storefront_reservation row)
            repository.setSetting("storefront_url", "https://shop.example.co.uk")
            repository.upsertStorefrontOrders(
                listOf(
                    org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                        id = "ord_drupal_hold_1",
                        orderNumber = "ORD-1001",
                        customerId = "cust_1",
                        customerEmail = "buyer@example.com",
                        customerName = "Migrated Buyer",
                        status = "PENDING_PAYMENT",
                        paymentMethod = "BACS",
                        subtotalAmount = 75.0,
                        shippingOptionId = "uk_1st",
                        shippingLabel = "Royal Mail 1st Class",
                        shippingAmount = 3.5,
                        totalAmount = 78.5,
                        currency = "GBP",
                        createdAt = "2026-11-20T10:00:00Z",
                        updatedAt = "2026-11-20T10:00:00Z",
                        items = listOf(
                            org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                                id = "oi_1",
                                orderId = "ord_drupal_hold_1",
                                inventoryItemId = "item_drupal_hold_1",
                                sku = "COIN-90001",
                                title = "1902 Crown",
                                price = 75.0,
                            ),
                        ),
                    ),
                    org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                        id = "ord_drupal_paid_1",
                        orderNumber = "ORD-1002",
                        customerId = "cust_2",
                        customerEmail = "collector@example.com",
                        customerName = "Migrated Collector",
                        status = "DISPATCHED",
                        paymentMethod = "PAYPAL",
                        subtotalAmount = 140.0,
                        shippingOptionId = "uk_1st",
                        shippingLabel = "Royal Mail 1st Class",
                        shippingAmount = 3.5,
                        totalAmount = 143.5,
                        currency = "GBP",
                        createdAt = "2026-11-18T10:00:00Z",
                        updatedAt = "2026-11-19T10:00:00Z",
                        dispatchedAt = "2026-11-19T10:00:00Z",
                        items = listOf(
                            org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                                id = "oi_2",
                                orderId = "ord_drupal_paid_1",
                                inventoryItemId = "item_drupal_sold_1",
                                sku = "COIN-90002",
                                title = "1887 Florin",
                                price = 60.0,
                            ),
                            org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                                id = "oi_3",
                                orderId = "ord_drupal_paid_1",
                                inventoryItemId = "item_drupal_sold_2",
                                sku = "COIN-90003",
                                title = "1887 Shilling",
                                price = 80.0,
                            ),
                        ),
                    ),
                ),
            )

            orchestrator.reloadLocalMirrors()
            vm.refresh()
            advanceUntilIdle()

            assertEquals(1, vm.uiState.value.pendingHoldsCount)
            assertEquals(1, vm.uiState.value.pendingReservationsCount)
            assertEquals(1, vm.uiState.value.recentSalesOrdersCount)
            assertEquals(2, vm.uiState.value.recentSalesItemsCount)
            assertEquals(140.0, vm.uiState.value.recentSalesRevenue)

            // Clearing all storefront records (Reset) must also clear recent sales on refresh
            localEngine.clearAllStorefrontRecords()
            vm.refresh()
            advanceUntilIdle()

            assertEquals(0, vm.uiState.value.pendingHoldsCount)
            assertEquals(0, vm.uiState.value.pendingReservationsCount)
            assertEquals(0, vm.uiState.value.recentSalesCount)
            assertEquals(0, vm.uiState.value.recentSalesOrdersCount)
            assertEquals(0, vm.uiState.value.recentSalesItemsCount)
            assertEquals(0.0, vm.uiState.value.recentSalesRevenue, 0.001)
            assertTrue(orchestrator.orders.value.isEmpty())
        } finally {
            vm.close()
        }
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val itemsForSale = mutableListOf<WarehouseItemSummary>()
        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? =
            itemsForSale.find { it.inventoryItemId == inventoryItemId }
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = itemsForSale
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = true
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = true
    }
}
