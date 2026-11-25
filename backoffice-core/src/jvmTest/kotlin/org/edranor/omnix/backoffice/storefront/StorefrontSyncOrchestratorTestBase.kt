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

package org.edranor.omnix.backoffice.storefront

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate
import org.junit.After
import org.junit.Before
import java.net.InetSocketAddress

open class StorefrontSyncOrchestratorTestBase {

    protected lateinit var server: HttpServer
    protected var port: Int = 0
    protected lateinit var driver: JdbcSqliteDriver
    protected lateinit var repository: BackofficeRepository
    protected lateinit var fakeWarehouse: FakeWarehouseGateway
    protected lateinit var apiClient: StorefrontApiClient
    protected lateinit var orchestrator: StorefrontSyncOrchestrator

    protected var lastAckedCursor: String? = null
    protected var lastUpdatedListingPayload: String? = null
    protected var lastHeartbeatPayload: String? = null
    protected val publishedListingPayloads = mutableListOf<String>()
    protected val uploadedImageHashes = mutableListOf<String>()
    protected var syncUpdatesResponseOverride: String? = null
    protected var listingsGetResponseOverride: String? = null
    protected var remainingPublishConnectivityFailures: Int = 0
    protected var enableBatchPublishEndpoint: Boolean = false
    protected var batchPublishCallCount: Int = 0

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        apiClient = StorefrontApiClient()
        orchestrator = StorefrontSyncOrchestrator(apiClient, repository, fakeWarehouse)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port

        server.createContext("/api/v1/listings") { exchange ->
            if (exchange.requestMethod == "GET") {
                val query = exchange.requestURI.query ?: ""
                val resp = if (query.contains("status=QUEUED")) {
                    """
                    {
                        "listings": [
                            {
                                "storefrontListingId": "lst_queued_01",
                                "inventoryItemId": "inv_item_queued_01",
                                "status": "QUEUED",
                                "targetChannel": "direct",
                                "item": {
                                    "title": "1935 Crown",
                                    "categoryCode": "COIN"
                                },
                                "pricing": {
                                    "askingPrice": 45.0,
                                    "currency": "GBP"
                                }
                            }
                        ]
                    }
                    """.trimIndent()
                } else if (listingsGetResponseOverride != null) {
                    listingsGetResponseOverride!!
                } else if (query.contains("status=all") || query.isBlank()) {
                    """
                    {
                        "listings": [
                            {
                                "storefrontListingId": "lst_remote_active_01",
                                "inventoryItemId": "inv_remote_01",
                                "sku": "COIN-20001",
                                "status": "ACTIVE",
                                "targetChannel": "direct",
                                "showcaseUrl": "https://coins.example.co.uk/item/1887-shilling",
                                "item": {
                                    "title": "1887 Shilling",
                                    "sku": "COIN-20001"
                                },
                                "pricing": {
                                    "askingPrice": 18.5,
                                    "currency": "GBP"
                                }
                            }
                        ]
                    }
                    """.trimIndent()
                } else {
                    """{"listings": []}"""
                }
                exchange.responseHeaders.add("Content-Type", "application/json")
                val b = resp.toByteArray()
                exchange.sendResponseHeaders(200, b.size.toLong())
                exchange.responseBody.write(b)
            } else if (exchange.requestMethod == "POST") {
                val reqBody = exchange.requestBody.reader().readText()
                if (remainingPublishConnectivityFailures > 0) {
                    remainingPublishConnectivityFailures--
                    val errBody = """{"error":"Connection reset by peer (transient socket timeout)"}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(503, errBody.size.toLong())
                    exchange.responseBody.write(errBody)
                    exchange.close()
                    return@createContext
                }
                publishedListingPayloads.add(reqBody)
                val resp = """
                    {
                        "storefrontListingId": "lst_autopub_01",
                        "inventoryItemId": "inv_staged_valid",
                        "status": "ACTIVE",
                        "showcaseUrl": "https://coins.example.co.uk/item/autopub-01"
                    }
                """.trimIndent()
                exchange.responseHeaders.add("Content-Type", "application/json")
                val b = resp.toByteArray()
                exchange.sendResponseHeaders(201, b.size.toLong())
                exchange.responseBody.write(b)
            }
            exchange.close()
        }

        server.createContext("/api/v1/listings/batch") { exchange ->
            if (!enableBatchPublishEndpoint) {
                val errBody = """{"error":"Not Found"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(404, errBody.size.toLong())
                exchange.responseBody.write(errBody)
                exchange.close()
                return@createContext
            }
            val reqBody = exchange.requestBody.reader().readText()
            if (remainingPublishConnectivityFailures > 0) {
                remainingPublishConnectivityFailures--
                val errBody = """{"error":"Connection reset by peer (transient socket timeout)"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(503, errBody.size.toLong())
                exchange.responseBody.write(errBody)
                exchange.close()
                return@createContext
            }
            batchPublishCallCount++
            publishedListingPayloads.add(reqBody)
            val parsed = org.edranor.omnix.backoffice.util.BackofficeJson.Default
                .decodeFromString(org.edranor.omnix.backoffice.storefront.domain.BatchListingRequest.serializer(), reqBody)
            val results = parsed.listings.mapIndexed { idx, p ->
                org.edranor.omnix.backoffice.storefront.domain.BatchListingResultItem(
                    storefrontListingId = "lst_batch_${idx + 1}",
                    inventoryItemId = p.inventoryItemId,
                    sku = p.sku,
                    status = "ACTIVE",
                    showcaseUrl = "https://coins.example.co.uk/item/${p.sku?.lowercase() ?: idx}",
                )
            }
            val resp = org.edranor.omnix.backoffice.util.BackofficeJson.Default.encodeToString(
                org.edranor.omnix.backoffice.storefront.domain.BatchListingResponse.serializer(),
                org.edranor.omnix.backoffice.storefront.domain.BatchListingResponse(
                    total = results.size,
                    successful = results.size,
                    failed = 0,
                    results = results,
                ),
            )
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(200, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.createContext("/api/v1/listings/lst_queued_01") { exchange ->
            if (exchange.requestMethod == "PUT") {
                lastUpdatedListingPayload = exchange.requestBody.reader().readText()
                val resp = """
                    {
                        "storefrontListingId": "lst_queued_01",
                        "inventoryItemId": "inv_item_queued_01",
                        "status": "ACTIVE",
                        "showcaseUrl": "https://coins.example.co.uk/item/1935-crown"
                    }
                """.trimIndent()
                exchange.responseHeaders.add("Content-Type", "application/json")
                val b = resp.toByteArray()
                exchange.sendResponseHeaders(200, b.size.toLong())
                exchange.responseBody.write(b)
            } else if (exchange.requestMethod == "POST") {
                val reqBody = exchange.requestBody.reader().readText()
                if (remainingPublishConnectivityFailures > 0) {
                    remainingPublishConnectivityFailures--
                    val errBody = """{"error":"Connection reset by peer (transient socket timeout)"}""".toByteArray()
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(503, errBody.size.toLong())
                    exchange.responseBody.write(errBody)
                    exchange.close()
                    return@createContext
                }
                publishedListingPayloads.add(reqBody)
                val resp = """
                    {
                        "storefrontListingId": "lst_autopub_01",
                        "inventoryItemId": "inv_staged_valid",
                        "status": "ACTIVE",
                        "showcaseUrl": "https://coins.example.co.uk/item/autopub-01"
                    }
                """.trimIndent()
                exchange.responseHeaders.add("Content-Type", "application/json")
                val b = resp.toByteArray()
                exchange.sendResponseHeaders(201, b.size.toLong())
                exchange.responseBody.write(b)
            }
            exchange.close()
        }

        server.createContext("/api/v1/sync/updates") { exchange ->
            val resp = syncUpdatesResponseOverride ?: """
                {
                    "cursor": "cursor_12345",
                    "hasMore": false,
                    "events": [
                        {
                            "eventId": "evt_sold_1",
                            "timestamp": "2026-11-04T12:00:00Z",
                            "type": "ITEM_SOLD",
                            "inventoryItemId": "inv_item_sold_1",
                            "channel": "direct",
                            "saleDetails": {
                                "soldPrice": 95.0,
                                "currency": "GBP",
                                "buyerHandle": "CollectorDave"
                            }
                        },
                        {
                            "eventId": "evt_inq_1",
                            "timestamp": "2026-11-04T12:05:00Z",
                            "type": "INQUIRY_RECEIVED",
                            "inventoryItemId": "inv_item_inq_1",
                            "channel": "showcase",
                            "inquiryDetails": {
                                "senderName": "Alice Smith",
                                "senderEmail": "alice@example.com",
                                "message": "Is this coin struck in sterling silver?"
                            }
                        },
                        {
                            "eventId": "evt_res_1",
                            "timestamp": "2026-11-04T12:10:00Z",
                            "type": "ITEM_RESERVED",
                            "inventoryItemId": "inv_item_res_1",
                            "channel": "showcase",
                            "inquiryDetails": {
                                "senderName": "Bob Jones",
                                "senderEmail": "bob@example.com"
                            }
                        },
                        {
                            "eventId": "evt_err_1",
                            "timestamp": "2026-11-04T12:15:00Z",
                            "type": "LISTING_ERROR",
                            "inventoryItemId": "inv_item_err_1",
                            "channel": "direct",
                            "error": "Storefront image verification failed"
                        }
                    ]
                }
            """.trimIndent()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(200, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.createContext("/api/v1/sync/ack") { exchange ->
            val body = exchange.requestBody.reader().readText()
            lastAckedCursor = body
            exchange.sendResponseHeaders(200, 0)
            exchange.close()
        }

        server.createContext("/api/v1/sync/heartbeat") { exchange ->
            lastHeartbeatPayload = exchange.requestBody.reader().readText()
            val resp = """{"status":"ok","lastSyncedAt":"2026-11-15T12:00:00Z"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(200, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.createContext("/api/v1/listings/lst_active_01") { exchange ->
            if (exchange.requestMethod == "PUT") {
                lastUpdatedListingPayload = exchange.requestBody.reader().readText()
            }
            val resp = """
                {
                    "storefrontListingId": "lst_active_01",
                    "inventoryItemId": "inv_active_01",
                    "status": "ACTIVE",
                    "showcaseUrl": "https://coins.example.co.uk/item/1887-double-florin"
                }
            """.trimIndent()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(200, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.createContext("/api/v1/images/check") { exchange ->
            val reqBody = exchange.requestBody.reader().readText()
            val resp = if (reqBody.contains("hash_rev_2")) {
                """{"missing":["hash_rev_2"]}"""
            } else {
                """{"missing":[]}"""
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(200, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.createContext("/api/v1/images") { exchange ->
            val hashHeader = exchange.requestHeaders.getFirst("X-Image-Hash")
            if (!hashHeader.isNullOrBlank()) {
                uploadedImageHashes.add(hashHeader)
            }
            exchange.requestBody.readBytes()
            val resp = "{}"
            exchange.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            exchange.sendResponseHeaders(201, b.size.toLong())
            exchange.responseBody.write(b)
            exchange.close()
        }

        server.start()
    }

    @After
    fun tearDown() {
        server.stop(0)
        driver.close()
    }

    class FakeWarehouseGateway : WarehouseGateway {
        val items = mutableMapOf<String, WarehouseItemSummary>()
        val imageBytes = mutableMapOf<String, ByteArray>()
        val itemStatuses = mutableMapOf<String, String>()
        val trackedSkus = mutableMapOf<String, String>()
        val trackedStatuses = mutableMapOf<String, String>()
        val trackedPrices = mutableMapOf<String, Double?>()
        val soldPrices = mutableMapOf<String, Double?>()
        val soldRecipients = mutableMapOf<String, String?>()
        val reservedItems = mutableSetOf<String>()
        val provenanceNotes = mutableListOf<String>()
        var getItemByIdCallCount = 0

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? {
            getItemByIdCallCount++
            return items[inventoryItemId]
        }
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = imageBytes[hash]

        override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean {
            itemStatuses[inventoryItemId] = status
            return true
        }

        override suspend fun markItemSold(
            inventoryItemId: String,
            soldPrice: Double?,
            soldDate: String,
            soldTo: String?,
        ): Boolean {
            soldPrices[inventoryItemId] = soldPrice
            soldRecipients[inventoryItemId] = soldTo
            return true
        }

        override suspend fun markItemReserved(inventoryItemId: String): Boolean {
            reservedItems.add(inventoryItemId)
            return true
        }

        override suspend fun markItemActive(inventoryItemId: String): Boolean = true

        override suspend fun addProvenanceNote(
            inventoryItemId: String,
            note: String,
            title: String?,
        ): Boolean {
            provenanceNotes.add(note)
            return true
        }

        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean {
            if (sku != null) trackedSkus[inventoryItemId] = sku
            trackedStatuses[inventoryItemId] = status
            trackedPrices[inventoryItemId] = askingPrice
            return true
        }

        override suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int {
            for (it in items) {
                if (it.sku != null) trackedSkus[it.inventoryItemId] = it.sku
                trackedStatuses[it.inventoryItemId] = it.status
                trackedPrices[it.inventoryItemId] = it.askingPrice
            }
            return items.size
        }
    }
}
