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
    private lateinit var viewModel: DashboardViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        val apiClient = StorefrontApiClient()
        val orchestrator = StorefrontSyncOrchestrator(apiClient, repository, fakeWarehouse)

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
                status = "FOR_SALE_VALIDATION",
                askingPrice = 0.0,
            )
        )

        viewModel = DashboardViewModel(repository, fakeWarehouse, apiClient, orchestrator)
    }

    @After
    fun tearDown() {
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
        assertEquals(1, state.exceptionsCount) // 1 in warehouse FOR_SALE_VALIDATION
        assertEquals(1, state.unreadInquiriesCount)
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val itemsForSale = mutableListOf<WarehouseItemSummary>()
        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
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
