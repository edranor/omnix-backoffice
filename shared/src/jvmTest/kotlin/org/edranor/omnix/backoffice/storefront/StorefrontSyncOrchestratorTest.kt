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
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingImageHash
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.SyncHeartbeatRequest
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StorefrontSyncOrchestratorTest {

    private lateinit var server: HttpServer
    private var port: Int = 0
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var orchestrator: StorefrontSyncOrchestrator

    private var lastAckedCursor: String? = null
    private var lastUpdatedListingPayload: String? = null
    private var lastHeartbeatPayload: String? = null
    private val publishedListingPayloads = mutableListOf<String>()
    private val uploadedImageHashes = mutableListOf<String>()
    private var syncUpdatesResponseOverride: String? = null
    private var listingsGetResponseOverride: String? = null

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

    @Test
    fun testDrainHoldingQueueAssignsSequentialSkuAndActivatesListing() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        val count = orchestrator.eventProcessor.drainHoldingQueue(baseUrl, token).getOrThrow()
        assertEquals(1, count)

        // Verify payload updated on storefront with assigned SKU
        assertNotNull(lastUpdatedListingPayload)
        assertTrue(lastUpdatedListingPayload!!.contains("COIN-10001"))
        assertTrue(lastUpdatedListingPayload!!.contains("ACTIVE"))

        // Verify listing persisted in backoffice.db
        val boListing = repository.getListing("inv_item_queued_01")
        assertNotNull(boListing)
        assertEquals("COIN-10001", boListing.sku)
        assertEquals("ACTIVE", boListing.listing_status)
        assertEquals("lst_queued_01", boListing.storefront_listing_id)

        // Verify warehouse tracking updated
        assertEquals("COIN-10001", fakeWarehouse.trackedSkus["inv_item_queued_01"])
        assertEquals("ACTIVE", fakeWarehouse.trackedStatuses["inv_item_queued_01"])
    }

    @Test
    fun testPollSyncUpdatesReconcilesAllEventTypes() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        // Pre-seed listings in backoffice.db for the events
        repository.saveListing("inv_item_sold_1", "lst_s1", "COIN-10002", listingStatus = "ACTIVE", payloadJson = "{}")
        repository.saveListing("inv_item_inq_1", "lst_i1", "COIN-10003", listingStatus = "ACTIVE", payloadJson = "{}")
        repository.saveListing("inv_item_res_1", "lst_r1", "COIN-10004", listingStatus = "ACTIVE", askingPrice = 120.0, payloadJson = "{}")
        repository.saveListing("inv_item_err_1", "lst_e1", "COIN-10005", listingStatus = "ACTIVE", payloadJson = "{}")

        val count = orchestrator.eventProcessor.pollSyncUpdates(baseUrl, token).getOrThrow()
        assertEquals(4, count)

        // 1. ITEM_SOLD reconciliation
        val soldListing = repository.getListing("inv_item_sold_1")
        assertEquals("SOLD", soldListing?.listing_status)
        assertEquals(95.0, fakeWarehouse.soldPrices["inv_item_sold_1"])
        assertEquals("CollectorDave", fakeWarehouse.soldRecipients["inv_item_sold_1"])

        // 2. INQUIRY_RECEIVED reconciliation
        val inquiry = repository.getInquiry("evt_inq_1")
        assertNotNull(inquiry)
        assertEquals("Alice Smith", inquiry.sender_name)
        assertEquals("UNREAD", inquiry.status)
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Alice Smith") })

        // 3. ITEM_RESERVED reconciliation
        val resListing = repository.getListing("inv_item_res_1")
        assertEquals("RESERVED", resListing?.listing_status)
        val reservation = repository.getReservation("res_res_1")
        assertNotNull(reservation)
        assertEquals("PENDING_PAYMENT", reservation.status)
        assertEquals("Bob Jones", reservation.buyer_name)
        assertTrue(fakeWarehouse.reservedItems.contains("inv_item_res_1"))

        // 4. LISTING_ERROR reconciliation
        val errListing = repository.getListing("inv_item_err_1")
        assertEquals("ERROR", errListing?.listing_status)
        assertEquals("Storefront image verification failed", errListing?.last_error_message)

        // 5. Cursor acknowledged and stored in backoffice_settings
        assertNotNull(lastAckedCursor)
        assertTrue(lastAckedCursor!!.contains("cursor_12345"))
        assertEquals("cursor_12345", repository.getSetting("storefront_sync_cursor"))
    }

    @Test
    fun testReconcileCatalogImportsRemoteListingsAndLinksWarehouse() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        // Database starts empty
        assertTrue(repository.getAllListings().isEmpty())

        val count = orchestrator.catalogSyncService.reconcileCatalog(baseUrl, token).getOrThrow()
        assertEquals(1, count)

        // Verify listing was ingested into BackOffice repository
        val listing = repository.getListing("inv_remote_01")
        assertNotNull(listing)
        assertEquals("COIN-20001", listing.sku)
        assertEquals("ACTIVE", listing.listing_status)
        assertEquals("DIRECT", listing.target_channel)
        assertEquals(18.5, listing.asking_price)
        assertEquals("1887 Shilling", listing.listing_title_override)
        assertEquals("lst_remote_active_01", listing.storefront_listing_id)
        assertEquals("https://coins.example.co.uk/item/1887-shilling", listing.showcase_url)

        // Verify warehouse tracking was updated
        assertEquals("COIN-20001", fakeWarehouse.trackedSkus["inv_remote_01"])
        assertEquals("ACTIVE", fakeWarehouse.trackedStatuses["inv_remote_01"])
    }

    @Test
    fun testPropagateWarehouseRevisionsPushesPriceUpdate() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        repository.saveListing(
            inventoryItemId = "inv_active_01",
            storefrontListingId = "lst_active_01",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 100.0,
            currency = "GBP",
            payloadJson = "{}",
        )

        // Specimen in warehouse was edited in Omnix: price changed to 125.0
        fakeWarehouse.items["inv_active_01"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_01",
            title = "1887 Double Florin",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 125.0,
            images = listOf(WarehouseImageInfo(hash = "hash_df_125", isPrimary = true)),
        )

        val revisions = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, revisions)

        // BackOffice listing price must be updated to 125.0
        val updated = repository.getListing("inv_active_01")
        assertNotNull(updated)
        assertEquals(125.0, updated.asking_price)

        // Warehouse tracking asking price must be updated
        assertEquals(125.0, fakeWarehouse.trackedPrices["inv_active_01"])
    }

    @Test
    fun testPropagateWarehouseRevisionsWithdrawsItemWhenMarkedOwnedInWarehouse() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        repository.saveListing(
            inventoryItemId = "inv_active_01",
            storefrontListingId = "lst_active_01",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 100.0,
            currency = "GBP",
            payloadJson = "{}",
        )

        // Specimen in warehouse was edited in Omnix: status changed from FOR_SALE to OWNED
        fakeWarehouse.items["inv_active_01"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_01",
            title = "1887 Double Florin",
            categoryCode = "COIN",
            status = "OWNED",
            askingPrice = 100.0,
        )

        val revisions = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, revisions)

        // BackOffice listing must be ENDED
        val updated = repository.getListing("inv_active_01")
        assertNotNull(updated)
        assertEquals("ENDED", updated.listing_status)
        assertEquals("ENDED", fakeWarehouse.trackedStatuses["inv_active_01"])
    }

    @Test
    fun testPropagateWarehouseRevisionsWithdrawsZeroPriceItemToForSaleValidation() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        repository.setSetting("allow_zero_price_items", "false")

        repository.saveListing(
            inventoryItemId = "inv_active_01",
            storefrontListingId = "lst_active_01",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 100.0,
            currency = "GBP",
            payloadJson = "{}",
        )

        // Specimen in warehouse was edited in Omnix: price changed to 0.0
        fakeWarehouse.items["inv_active_01"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_01",
            title = "1887 Double Florin",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_df_0", isPrimary = true)),
        )

        val revisions = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, revisions)

        // BackOffice listing must be ENDED
        val updated = repository.getListing("inv_active_01")
        assertNotNull(updated)
        assertEquals("ENDED", updated.listing_status)

        // Warehouse status must be set to FOR_SALE_INVALID
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["inv_active_01"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Asking price reduced to £0.00") })
    }

    @Test
    fun testPublishStagedWarehouseItemsAutoPublishesValidAndFlagsZeroPrice() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        repository.setSetting("allow_zero_price_items", "false")

        // 1. Valid priced item marked FOR_SALE in warehouse
        fakeWarehouse.items["inv_staged_valid"] = WarehouseItemSummary(
            inventoryItemId = "inv_staged_valid",
            title = "1902 Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 420.0,
            images = listOf(WarehouseImageInfo(hash = "hash_staged_valid", isPrimary = true)),
        )

        // 2. Unpriced item marked FOR_SALE in warehouse
        fakeWarehouse.items["inv_staged_unpriced"] = WarehouseItemSummary(
            inventoryItemId = "inv_staged_unpriced",
            title = "1920 Unpriced Penny",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_staged_unpriced", isPrimary = true)),
        )

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(1, published)

        // Valid item must be published with sequential SKU COIN-10001
        val savedValid = repository.getListing("inv_staged_valid")
        assertNotNull(savedValid)
        assertEquals("COIN-10001", savedValid.sku)
        assertEquals("ACTIVE", savedValid.listing_status)
        assertEquals(420.0, savedValid.asking_price)
        assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["inv_staged_valid"])

        val autoPubEvent = repository.getRecentSyncEvents(10).find { it.event_id == "evt_autopub_inv_staged_valid" }
        assertNotNull(autoPubEvent)
        assertEquals("Auto-published item 1902 Sovereign with SKU COIN-10001.", autoPubEvent.summary)
        assertTrue(!autoPubEvent.summary.contains("inv_staged_valid"))

        // Unpriced item must NOT be published and must be flagged FOR_SALE_INVALID
        val savedUnpriced = repository.getListing("inv_staged_unpriced")
        assertEquals(null, savedUnpriced)
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["inv_staged_unpriced"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Auto-publish validation failed") })
    }

    @Test
    fun testPublishStagedWarehouseItemsFlagsMissingImages() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        fakeWarehouse.items["inv_no_img"] = WarehouseItemSummary(
            inventoryItemId = "inv_no_img",
            title = "1887 Penny Without Photo",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 15.0,
            images = emptyList(),
        )

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(0, published)
        assertEquals(null, repository.getListing("inv_no_img"))
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["inv_no_img"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Item has no images attached") })
    }

    @Test
    fun testPropagateWarehouseRevisionsWithdrawsItemWithMissingImages() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        repository.saveListing(
            inventoryItemId = "inv_active_no_img",
            storefrontListingId = "lst_active_no_img",
            sku = "COIN-10005",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 50.0,
            currency = "GBP",
            payloadJson = "{}",
        )

        fakeWarehouse.items["inv_active_no_img"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_no_img",
            title = "Coin Missing Images",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 50.0,
            images = emptyList(),
        )

        val revisions = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, revisions)

        val updated = repository.getListing("inv_active_no_img")
        assertNotNull(updated)
        assertEquals("ENDED", updated.listing_status)
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["inv_active_no_img"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Item has no images attached") })
        val loggedEvent = repository.getRecentSyncEvents().firstOrNull()
        assertNotNull(loggedEvent)
        assertTrue(loggedEvent.timestamp.matches(Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}.*")))
    }

    @Test
    fun testMultiItemBasketReservationCreatesLinkedReservationsAndReservesAllItems() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        repository.saveListing("inv_basket_1", "lst_b1", "COIN-30001", listingStatus = "ACTIVE", askingPrice = 3.0, payloadJson = "{}")
        repository.saveListing("inv_basket_2", "lst_b2", "COIN-30002", listingStatus = "ACTIVE", askingPrice = 2.5, payloadJson = "{}")

        syncUpdatesResponseOverride = """
            {
                "cursor": "cursor_basket_99",
                "hasMore": false,
                "events": [
                    {
                        "eventId": "evt_basket_1",
                        "timestamp": "2026-11-05T10:00:00Z",
                        "type": "ITEM_RESERVED",
                        "inventoryItemId": "inv_basket_1",
                        "channel": "showcase",
                        "inquiryDetails": {
                            "senderName": "Jane Collector",
                            "senderEmail": "jane@example.com",
                            "postalAddress": "10 Downing St, London",
                            "paymentMethod": "BANK_TRANSFER",
                            "postageAmount": 1.25,
                            "shippingDestination": "UK",
                            "bundleItems": [
                                {
                                    "inventoryItemId": "inv_basket_1",
                                    "storefrontListingId": "lst_b1",
                                    "sku": "COIN-30001",
                                    "title": "1940 Sixpence",
                                    "askingPrice": 3.0,
                                    "currency": "GBP"
                                },
                                {
                                    "inventoryItemId": "inv_basket_2",
                                    "storefrontListingId": "lst_b2",
                                    "sku": "COIN-30002",
                                    "title": "1942 Threepence",
                                    "askingPrice": 2.5,
                                    "currency": "GBP"
                                }
                            ]
                        }
                    }
                ]
            }
        """.trimIndent()

        val count = orchestrator.eventProcessor.pollSyncUpdates(baseUrl, token).getOrThrow()
        assertEquals(1, count)

        val res1 = repository.getReservation("res_basket_1")
        val res2 = repository.getReservation("res_basket_1_2")
        assertNotNull(res1)
        assertNotNull(res2)
        assertEquals("REF-res_basket_1", res1.payment_reference)
        assertEquals("REF-res_basket_1", res2.payment_reference)
        assertEquals("BACS", res1.payment_method)
        assertEquals(3.0, res1.agreed_price)
        assertEquals(1.25, res1.postage_amount)
        assertEquals(2.5, res2.agreed_price)
        assertEquals(0.0, res2.postage_amount)

        assertEquals("RESERVED", repository.getListing("inv_basket_1")?.listing_status)
        assertEquals("RESERVED", repository.getListing("inv_basket_2")?.listing_status)
        assertTrue(fakeWarehouse.reservedItems.contains("inv_basket_1"))
        assertTrue(fakeWarehouse.reservedItems.contains("inv_basket_2"))
    }

    @Test
    fun testPublishStagedAndReconcileCatalogNormalizeNonDirectChannelsToDirect() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        fakeWarehouse.items["inv_legacy_colnect"] = WarehouseItemSummary(
            inventoryItemId = "inv_legacy_colnect",
            title = "1965 Churchill Crown",
            categoryCode = "COIN",
            status = "FOR_SALE",
            targetChannel = "COLNECT",
            askingPrice = 1.50,
            images = listOf(WarehouseImageInfo(hash = "hash_churchill", isPrimary = true)),
        )

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(1, published)

        val saved = repository.getListing("inv_legacy_colnect")
        assertNotNull(saved)
        assertEquals("DIRECT", saved.target_channel)

        listingsGetResponseOverride = """
            {
                "listings": [
                    {
                        "storefrontListingId": "lst_remote_colnect",
                        "inventoryItemId": "inv_remote_colnect",
                        "sku": "COIN-77001",
                        "status": "ACTIVE",
                        "targetChannel": "colnect",
                        "pricing": { "askingPrice": 18.0, "currency": "GBP" },
                        "item": { "title": "1951 Festival Crown", "sku": "COIN-77001" }
                    }
                ]
            }
        """.trimIndent()

        orchestrator.catalogSyncService.reconcileCatalog(baseUrl, token).getOrThrow()
        val reconciled = repository.getListing("inv_remote_colnect")
        assertNotNull(reconciled)
        assertEquals("DIRECT", reconciled.target_channel)
    }

    @Test
    fun testReconcileCatalogPushesMissingLocalActiveListingsWhenUrlChanges() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        // Simulate a local ACTIVE listing that was previously synced to a different Storefront URL
        repository.setSetting("last_synced_storefront_url", "http://old-storefront.example.com")
        repository.setSetting("storefront_sync_cursor", "old_cursor_999")
        repository.saveListing(
            inventoryItemId = "inv_local_only_1",
            storefrontListingId = "lst_local_only_1",
            sku = "COIN-10099",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 65.0,
            currency = "GBP",
            listingTitleOverride = "1889 Victoria Crown",
            payloadJson = "{}",
        )
        fakeWarehouse.items["inv_local_only_1"] = WarehouseItemSummary(
            inventoryItemId = "inv_local_only_1",
            title = "1889 Victoria Crown",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 65.0,
            images = listOf(WarehouseImageInfo(hash = "hash_vic_crown", isPrimary = true)),
        )

        syncUpdatesResponseOverride = """{"cursor": "new_cursor_1", "hasMore": false, "events": []}"""

        // Running a normal sync cycle with the new URL must detect the URL change,
        // reset the sync cursor, reconcile catalog, and push the missing local ACTIVE listing!
        val cycleRes = orchestrator.runSyncCycle(baseUrl, token, reconcileCatalog = false).getOrThrow()
        assertTrue(cycleRes.reconciledCount >= 2)
        assertTrue(publishedListingPayloads.any { it.contains("COIN-10099") && it.contains("inv_local_only_1") })
        assertEquals(baseUrl, repository.getSetting("last_synced_storefront_url"))
        assertEquals("new_cursor_1", repository.getSetting("storefront_sync_cursor"))
    }

    @Test
    fun testRunSyncCycleReportsStorefrontOfflineWithoutErrorOnConnectivityFailure() = runTest {
        // Use an invalid/unreachable port where connection will be refused immediately
        val offlineUrl = "http://127.0.0.1:59999"
        val res = orchestrator.runSyncCycle(offlineUrl, "dummy_token")
        assertTrue(res.isSuccess)
        val progress = orchestrator.syncProgress.value
        assertEquals("Storefront offline", progress.lastSummary)
        assertFalse(progress.isError)
    }

    @Test
    fun testIsConnectivityFailureDetection() {
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("Socket timeout has expired [url=http://.../api/v1/sync/updates, socket_timeout=15000 ms]"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("Connect timeout has expired"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("Connection refused"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("Failed to connect to 127.0.0.1"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("Storefront offline"))
        assertFalse(orchestrator.catalogSyncService.isConnectivityFailure("HTTP 500 Internal Server Error: Database failure"))
        assertFalse(orchestrator.catalogSyncService.isConnectivityFailure("JSON parsing exception: unexpected token"))
    }

    @Test
    fun testPropagateWarehouseRevisionsUploadsAndSyncsSecondImageForActiveListing() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        val initialPayload = ListingPayload(
            inventoryItemId = "inv_active_01",
            targetChannel = "direct",
            pricing = ListingPricing(askingPrice = 15.0, currency = "GBP"),
            item = ListingItemDetails(
                title = "Singapore 1982 10 Dollar",
                sku = "COIN-10077",
                imageHashes = listOf(
                    ListingImageHash(hash = "hash_obv_1", role = "PRIMARY_OBVERSE"),
                ),
            ),
            sku = "COIN-10077",
            storefrontListingId = "lst_active_01",
        )
        repository.saveListing(
            inventoryItemId = "inv_active_01",
            storefrontListingId = "lst_active_01",
            sku = "COIN-10077",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 15.0,
            currency = "GBP",
            payloadJson = Json.encodeToString(ListingPayload.serializer(), initialPayload),
        )

        fakeWarehouse.items["inv_active_01"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_01",
            storefrontListingId = "lst_active_01",
            title = "Singapore 1982 10 Dollar",
            categoryCode = "COINS",
            status = "FOR_SALE",
            askingPrice = 15.0,
            sku = "COIN-10077",
            images = listOf(
                WarehouseImageInfo(hash = "hash_obv_1", isPrimary = true, role = "PRIMARY"),
                WarehouseImageInfo(hash = "hash_rev_2", isPrimary = false, role = "ADDITIONAL"),
            ),
        )
        fakeWarehouse.imageBytes["hash_rev_2"] = byteArrayOf(0xFF.toByte(), 0xD8.toByte())

        val rev1 = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, rev1)
        assertTrue(uploadedImageHashes.contains("hash_rev_2"))
        val updatedPut = lastUpdatedListingPayload
        assertNotNull(updatedPut)
        assertTrue(updatedPut.contains("hash_obv_1"))
        assertTrue(updatedPut.contains("hash_rev_2"))
        assertTrue(updatedPut.contains("REVERSE"))

        val saved = repository.getListing("inv_active_01")
        assertNotNull(saved)
        assertTrue(saved.payload_json.contains("hash_rev_2"))

        // Subsequent run is idempotent once images match stored payload_json
        val rev2 = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(0, rev2)
    }

    @Test
    fun testRunSyncCyclePushesHeartbeatWithEntityCountsPollIntervalAndLastBackup() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        syncUpdatesResponseOverride = """{"cursor":"c_hb","hasMore":false,"events":[]}"""
        repository.setSetting("storefront_sync_interval", "45")
        repository.upsertStorefrontCustomers(
            listOf(
                StorefrontCustomerDto(id = "c1", email = "a@example.com", name = "Alice"),
                StorefrontCustomerDto(id = "c2", email = "b@example.com", name = "Bob"),
            ),
        )
        repository.upsertStorefrontOrders(
            listOf(
                StorefrontOrderDto(
                    id = "o1",
                    orderNumber = "ORD-1",
                    customerId = "c1",
                    customerEmail = "a@example.com",
                    customerName = "Alice",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 50.0,
                    shippingOptionId = "uk",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 0.0,
                    totalAmount = 50.0,
                    createdAt = "2026-11-15T10:00:00Z",
                    updatedAt = "2026-11-15T10:00:00Z",
                ),
                StorefrontOrderDto(
                    id = "o2",
                    orderNumber = "ORD-2",
                    customerId = "c2",
                    customerEmail = "b@example.com",
                    customerName = "Bob",
                    status = "DISPATCHED",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 75.0,
                    shippingOptionId = "uk",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 0.0,
                    totalAmount = 75.0,
                    createdAt = "2026-11-15T10:05:00Z",
                    updatedAt = "2026-11-15T10:05:00Z",
                ),
                StorefrontOrderDto(
                    id = "o3",
                    orderNumber = "ORD-LOCK",
                    customerId = "c2",
                    customerEmail = "b@example.com",
                    customerName = "Bob",
                    status = "CHECKOUT_LOCK",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 25.0,
                    shippingOptionId = "uk",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 0.0,
                    totalAmount = 25.0,
                    createdAt = "2026-11-15T10:10:00Z",
                    updatedAt = "2026-11-15T10:10:00Z",
                ),
            ),
        )

        val backupEpochMs = 1_763_200_000_000L
        val fakeBackupController = object : DatabaseBackupController {
            override val databasePath: String = "/tmp/backoffice.db"
            override val autoBackupDirectoryPath: String = "/tmp/backups"
            override suspend fun createBackup(destinationPath: String) = Result.failure<BackupFileInfo>(UnsupportedOperationException())
            override suspend fun ensureDailyAutoBackup(maxRetained: Int) = Result.success<BackupFileInfo?>(null)
            override suspend fun createSafetySnapshot(prefix: String) = Result.failure<BackupFileInfo>(UnsupportedOperationException())
            override suspend fun listLocalBackups(): List<BackupFileInfo> = listOf(
                BackupFileInfo(
                    path = "/tmp/backups/backoffice-auto-2026-11-15.db",
                    fileName = "backoffice-auto-2026-11-15.db",
                    sizeBytes = 65536L,
                    modifiedAtEpochMillis = backupEpochMs,
                    isAutomatic = true,
                ),
            )
            override suspend fun validateBackupFile(backupPath: String) = Result.failure<BackupValidationResult>(UnsupportedOperationException())
            override suspend fun restoreFromBackup(backupPath: String) = Result.failure<BackupValidationResult>(UnsupportedOperationException())
        }

        val hbOrchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = fakeWarehouse,
            backupController = fakeBackupController,
        )

        hbOrchestrator.runSyncCycle(baseUrl, token).getOrThrow()

        val rawPayload = lastHeartbeatPayload
        assertNotNull(rawPayload)
        val decoded = Json.decodeFromString(SyncHeartbeatRequest.serializer(), rawPayload)
        assertEquals("ok", decoded.syncStatus)
        assertEquals(45, decoded.pollIntervalSeconds)
        assertEquals(2, decoded.activeListings)
        assertEquals(2, decoded.customersCount)
        assertEquals(2, decoded.ordersCount)
        assertEquals(java.time.Instant.ofEpochMilli(backupEpochMs).toString(), decoded.lastBackupAt)
    }

    @Test
    fun testReconcileCatalogPreservesExistingListingPayloadAndNormalizesRemoteListings() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        val existingPayload = ListingPayload(
            inventoryItemId = "inv_existing_payload_1",
            targetChannel = "direct",
            pricing = ListingPricing(askingPrice = 40.0, currency = "GBP"),
            item = ListingItemDetails(
                title = "1902 Edward VII Crown",
                sku = "COIN-55001",
                attributes = mapOf("Grade" to "EF", "Metal" to "Silver"),
                imageHashes = listOf(
                    ListingImageHash(hash = "hash_preserved_obv", role = "PRIMARY_OBVERSE"),
                ),
            ),
            sku = "COIN-55001",
            storefrontListingId = "lst_ex_1",
            status = "ACTIVE",
        )
        repository.saveListing(
            inventoryItemId = "inv_existing_payload_1",
            storefrontListingId = "lst_ex_1",
            sku = "COIN-55001",
            listingStatus = "ACTIVE",
            askingPrice = 40.0,
            payloadJson = Json.encodeToString(ListingPayload.serializer(), existingPayload),
        )

        listingsGetResponseOverride = """
            {
                "listings": [
                    {
                        "storefrontListingId": "lst_ex_1",
                        "inventoryItemId": "inv_existing_payload_1",
                        "sku": "COIN-55001",
                        "status": "RESERVED",
                        "targetChannel": "direct",
                        "pricing": { "askingPrice": 42.5, "currency": "GBP" }
                    },
                    {
                        "storefrontListingId": "lst_new_2",
                        "inventoryItemId": "inv_new_remote_2",
                        "sku": "COIN-55002",
                        "status": "ACTIVE",
                        "targetChannel": "direct",
                        "pricing": { "askingPrice": 22.0, "currency": "GBP" },
                        "item": { "title": "1890 Jubilee Shilling", "sku": "COIN-55002" }
                    }
                ]
            }
        """.trimIndent()

        orchestrator.catalogSyncService.reconcileCatalog(baseUrl, token).getOrThrow()

        val preservedRow = repository.getListing("inv_existing_payload_1")
        assertNotNull(preservedRow)
        val decodedPreserved = Json.decodeFromString(ListingPayload.serializer(), preservedRow.payload_json)
        assertEquals("RESERVED", decodedPreserved.status)
        assertEquals(42.5, decodedPreserved.pricing.askingPrice!!, 0.001)
        assertEquals("EF", decodedPreserved.item.attributes["Grade"])
        assertEquals(listOf("hash_preserved_obv"), decodedPreserved.item.imageHashes.map { it.hash })

        val newRow = repository.getListing("inv_new_remote_2")
        assertNotNull(newRow)
        val decodedNew = Json.decodeFromString(ListingPayload.serializer(), newRow.payload_json)
        assertEquals("COIN-55002", decodedNew.sku)
        assertEquals("1890 Jubilee Shilling", decodedNew.item.title)
        assertEquals("ACTIVE", decodedNew.status)
    }

    private class FakeWarehouseGateway : WarehouseGateway {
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

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = items[inventoryItemId]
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
