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

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontMasterMirrorService
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.SyncHeartbeatRequest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorefrontSyncOrchestratorTest : StorefrontSyncOrchestratorTestBase() {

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
    fun testScheduledApiKeyAutoRotationRespectsSettingAndUsesGraceWindow() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val initialToken = "test_token"
        var serverRotatedAt: String? = "2020-01-01T00:00:00Z"
        var serverSource = "database"
        var capturedGraceSeconds: Int? = null
        var rotationCount = 0

        server.createContext("/api/v1/auth/keys") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (exchange.requestMethod == "GET") {
                val rotatedJson = serverRotatedAt?.let { "\"$it\"" } ?: "null"
                val resp = """{"pulseApiKey":"omnix_pk_test","pulseKeySource":"database","storefrontKeySource":"$serverSource","storefrontKeyRotatedAt":$rotatedJson,"storefrontKeyGraceUntil":null}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else if (exchange.requestMethod == "POST") {
                val body = String(exchange.requestBody.readBytes())
                val newKey = Regex(""""newKey"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1) ?: "omnix_sk_fallback"
                capturedGraceSeconds = Regex(""""graceSeconds"\s*:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
                rotationCount++
                serverRotatedAt = org.edranor.omnix.backoffice.platform.PlatformTime.currentIsoTimestamp()
                serverSource = "database"
                val resp = """{"rotated":"storefront","storefrontApiKey":"$newKey","storefrontKeySource":"database","rotatedAt":"$serverRotatedAt","graceUntil":"2099-01-01T00:00:00Z","timestamp":"$serverRotatedAt"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            }
            exchange.close()
        }

        // 1. Disabled by default (0): does not rotate
        assertNull(orchestrator.masterMirrorService.maybeRunScheduledApiKeyRotation(baseUrl, initialToken, forceCheck = true))
        assertEquals(0, rotationCount)

        // 2. Enabled (90 days) with stale rotatedAt: rotates with 300s grace window and persists new token
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_KEY_AUTO_ROTATE_DAYS, "90")
        val rotatedKey = orchestrator.masterMirrorService.maybeRunScheduledApiKeyRotation(baseUrl, initialToken, forceCheck = true)
        assertNotNull(rotatedKey)
        assertTrue(rotatedKey.startsWith("omnix_sk_"))
        assertEquals(1, rotationCount)
        assertEquals(StorefrontMasterMirrorService.AUTO_ROTATION_GRACE_SECONDS, capturedGraceSeconds)
        assertEquals(rotatedKey, repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN))

        // 3. Immediately checking again skips because serverRotatedAt is now today
        assertNull(orchestrator.masterMirrorService.maybeRunScheduledApiKeyRotation(baseUrl, rotatedKey, forceCheck = true))
        assertEquals(1, rotationCount)

        // 4. Even if an older Storefront omits storefrontKeyRotatedAt, local fallback timestamp prevents re-rotation
        serverRotatedAt = null
        assertNull(orchestrator.masterMirrorService.maybeRunScheduledApiKeyRotation(baseUrl, rotatedKey, forceCheck = true))
        assertEquals(1, rotationCount)
    }

}
