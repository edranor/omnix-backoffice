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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: HttpServer
    private var port: Int = 0
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var fakeAutostart: FakeAutostartController
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        fakeAutostart = FakeAutostartController()

        // Seed warehouse item
        fakeWarehouse.items["item_coin_1"] = WarehouseItemSummary(
            inventoryItemId = "item_coin_1",
            title = "1887 Double Florin",
            askingPrice = 120.0,
            sku = "COIN-10001",
        )
        fakeWarehouse.items["item_coin_2"] = WarehouseItemSummary(
            inventoryItemId = "item_coin_2",
            title = "1902 Edward VII Crown",
            askingPrice = 250.0,
            sku = "COIN-10002",
        )

        // Built-in test HTTP server
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port

        server.createContext("/api/v1/health") { exchange ->
            val resp = """{"status":"ok","timestamp":"2026-11-04T12:00:00Z","version":"1.0.0"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/listings") { exchange ->
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (exchange.requestMethod == "GET") {
                val resp = """{
                    "listings": [
                        {
                            "storefrontListingId": "store_1",
                            "inventoryItemId": "item_coin_1",
                            "sku": "COIN-10001",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 99.0, "currency": "GBP"},
                            "status": "ACTIVE",
                            "item": {"title": "1887 Double Florin", "sku": "COIN-10001"}
                        },
                        {
                            "storefrontListingId": "store_2",
                            "inventoryItemId": "item_coin_2",
                            "sku": "COIN-10002",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 250.0, "currency": "GBP"},
                            "status": "RESERVED",
                            "item": {"title": "1902 Edward VII Crown", "sku": "COIN-10002"}
                        },
                        {
                            "storefrontListingId": "store_orphan",
                            "inventoryItemId": "item_deleted_3",
                            "sku": "COIN-99999",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 50.0, "currency": "GBP"},
                            "status": "ACTIVE",
                            "item": {"title": "Ghost Penny", "sku": "COIN-99999"}
                        }
                    ]
                }""".trimIndent()
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else {
                val resp = """{"storefrontListingId":"store_1","inventoryItemId":"item_coin_1","status":"ACTIVE","targetChannel":"DIRECT"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            }
            exchange.close()
        }
        server.start()

        repository.setSetting("storefront_url", "http://127.0.0.1:$port")
        repository.setSetting("storefront_token", "test-token")

        apiClient = StorefrontApiClient()
        viewModel = SettingsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            orchestrator = null,
            autostartController = fakeAutostart,
            scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testSaveConnectivitySettings() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.saveConnectivitySettings(
            url = "https://numismatics.store",
            token = "secret-token-xyz",
            intervalSeconds = 60,
            dbPath = "/var/omnix/warehouse.db",
        )
        advanceUntilIdle()

        assertEquals("https://numismatics.store", repository.getSetting("storefront_url"))
        assertEquals("secret-token-xyz", repository.getSetting("storefront_token"))
        assertEquals("60", repository.getSetting("storefront_sync_interval"))
        assertEquals("/var/omnix/warehouse.db", repository.getSetting("warehouse_db_path"))
    }

    @Test
    fun testAutostartToggle() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isAutostartSupported)
        assertFalse(viewModel.uiState.value.isAutostartEnabled)

        viewModel.toggleAutostart(true)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isAutostartEnabled)
        assertTrue(fakeAutostart.enabled)

        viewModel.toggleAutostart(false)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isAutostartEnabled)
        assertFalse(fakeAutostart.enabled)
    }

    @Test
    fun testHealthTestConnection() = runTest(testDispatcher) {
        viewModel.testStorefrontConnection()
        var attempts = 0
        while (viewModel.uiState.value.connectionStatus != "ONLINE" && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals("ONLINE", viewModel.uiState.value.connectionStatus)
    }

    @Test
    fun testDriftAuditDetectsIssues() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.uiState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val issues = viewModel.uiState.value.auditIssues
        assertEquals(3, issues.size)

        val priceDrift = issues.find { it.issueType == AuditIssueType.PRICE_DRIFT }
        assertNotNull(priceDrift)
        assertEquals("item_coin_1", priceDrift.inventoryItemId)
        assertEquals(99.0, priceDrift.remotePrice)
        assertEquals(120.0, priceDrift.localPrice)

        val ghostHold = issues.find { it.issueType == AuditIssueType.GHOST_HOLD }
        assertNotNull(ghostHold)
        assertEquals("item_coin_2", ghostHold.inventoryItemId)

        val orphan = issues.find { it.issueType == AuditIssueType.ORPHAN_LISTING }
        assertNotNull(orphan)
        assertEquals("item_deleted_3", orphan.inventoryItemId)
    }

    @Test
    fun testResolvePriceDrift() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.uiState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val priceDrift = viewModel.uiState.value.auditIssues.find { it.issueType == AuditIssueType.PRICE_DRIFT }!!
        viewModel.resolveAuditIssue(priceDrift, "RE_SYNC_PRICE")
        attempts = 0
        while (viewModel.uiState.value.auditIssues.size == 3 && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Issue removed from active list
        val remaining = viewModel.uiState.value.auditIssues
        println("DEBUG: remaining.size=${remaining.size}, types=${remaining.map { it.issueType }}, feedback=${viewModel.uiState.value.feedbackMessage}")
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.issueType == AuditIssueType.PRICE_DRIFT })
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val items = mutableMapOf<String, WarehouseItemSummary>()

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = items[inventoryItemId]
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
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

    private class FakeAutostartController : BackgroundServiceController {
        var enabled = false

        override val isAutostartSupported: Boolean = true
        override fun isAutostartEnabled(): Boolean = enabled
        override fun setAutostartEnabled(enabled: Boolean): Boolean {
            this.enabled = enabled
            return true
        }
        override fun getAutostartCommand(): String = "omnix-backoffice --daemon"
    }
}
