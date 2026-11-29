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
import kotlinx.coroutines.test.resetMain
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
import java.net.InetSocketAddress

@OptIn(ExperimentalCoroutinesApi::class)
open class SettingsViewModelTestBase {

    protected val testDispatcher = StandardTestDispatcher()
    protected lateinit var server: HttpServer
    protected var port: Int = 0
    protected lateinit var driver: JdbcSqliteDriver
    protected lateinit var repository: BackofficeRepository
    protected lateinit var fakeWarehouse: FakeWarehouseGateway
    protected lateinit var fakeAutostart: FakeAutostartController
    protected lateinit var apiClient: StorefrontApiClient
    protected lateinit var viewModel: SettingsViewModel
    protected var serverAdminKey = "test-token"
    protected var serverPulseKey = "pulse-initial-token"
    protected var serverAdminKeySource = "env"
    protected var serverPulseKeySource = "database"
    protected val keyRotationTargets = mutableListOf<String>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        fakeAutostart = FakeAutostartController()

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

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port

        server.createContext("/api/v1/health") { exchange ->
            val resp = """{"status":"ok","timestamp":"2026-11-04T12:00:00Z","version":"1.0.0"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/storefront") { exchange ->
            val reqBytes = exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = if (exchange.requestMethod == "PUT" && reqBytes.isNotEmpty()) {
                String(reqBytes)
            } else {
                """{"storeName":"Sample Coin Shop","tagline":"Quality Collectible Coins","currency":"GBP"}"""
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/auth/keys") { exchange ->
            val reqBytes = exchange.requestBody.readBytes()
            val authHeader = exchange.requestHeaders.getFirst("Authorization") ?: ""
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (authHeader != "Bearer $serverAdminKey") {
                val errResp = """{"error":"Unauthorized","message":"Invalid Bearer API token"}"""
                exchange.sendResponseHeaders(401, errResp.toByteArray().size.toLong())
                exchange.responseBody.write(errResp.toByteArray())
                exchange.close()
                return@createContext
            }

            if (exchange.requestMethod == "GET") {
                val resp = """{"pulseApiKey":"$serverPulseKey","pulseKeySource":"$serverPulseKeySource","storefrontKeySource":"$serverAdminKeySource"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else if (exchange.requestMethod == "POST") {
                val bodyStr = String(reqBytes)
                val targetMatch = Regex(""""target"\s*:\s*"([^"]+)"""").find(bodyStr)
                val newKeyMatch = Regex(""""newKey"\s*:\s*"([^"]+)"""").find(bodyStr)
                val target = targetMatch?.groupValues?.get(1) ?: ""
                val requestedKey = newKeyMatch?.groupValues?.get(1)
                keyRotationTargets.add(target)

                val resp = when (target) {
                    "storefront" -> {
                        val nextKey = requestedKey ?: "omnix_sk_generated_test_key_0123456789abcdef0123456789abcdef"
                        serverAdminKey = nextKey
                        serverAdminKeySource = "database"
                        """{"rotated":"storefront","storefrontApiKey":"$nextKey","storefrontKeySource":"database","rotatedAt":"2026-11-14T08:00:00Z","graceUntil":null,"timestamp":"2026-11-14T08:00:00Z"}"""
                    }
                    "pulse" -> {
                        val nextKey = requestedKey ?: "omnix_pk_generated_test_key_0123456789abcdef0123456789abcdef"
                        serverPulseKey = nextKey
                        serverPulseKeySource = "database"
                        """{"rotated":"pulse","pulseApiKey":"$nextKey","pulseKeySource":"database","timestamp":"2026-11-14T08:00:00Z"}"""
                    }
                    else -> {
                        val badResp = """{"error":"Bad Request","message":"Invalid rotation target"}"""
                        exchange.sendResponseHeaders(400, badResp.toByteArray().size.toLong())
                        exchange.responseBody.write(badResp.toByteArray())
                        exchange.close()
                        return@createContext
                    }
                }
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else {
                val err = """{"error":"Method Not Allowed"}"""
                exchange.sendResponseHeaders(405, err.toByteArray().size.toLong())
                exchange.responseBody.write(err.toByteArray())
            }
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
            } else if (exchange.requestMethod == "DELETE") {
                val resp = """{"clearedCount":3,"status":"PURGED","timestamp":"2026-11-05T12:00:00Z"}"""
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
        apiClient.close()
        Dispatchers.resetMain()
        driver.close()
    }

    class FakeWarehouseGateway : WarehouseGateway {
        val items = mutableMapOf<String, WarehouseItemSummary>()
        var clearedAllTracking = false

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = items[inventoryItemId]
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = true
        override suspend fun clearAllStorefrontTracking(): Int {
            clearedAllTracking = true
            return items.size
        }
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

    class FakeAutostartController : BackgroundServiceController {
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
