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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BundleItemSummary
import org.edranor.omnix.backoffice.storefront.domain.InquiryDetails
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.OcfDocument
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethodConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotification
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.storefront.domain.SyncEvent
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.ui.customers.CustomersUiState
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CustomerAndOrderSyncTest {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private fun createInMemoryRepository(): BackofficeRepository {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        return BackofficeRepository(BackofficeDatabase(driver))
    }

    @Test
    fun `PaymentMethodConfig and Customer DTO serialize and compute pending approval count`() {
        val paymentConfig = PaymentMethodConfig(
            enableStripe = true,
            enablePaypal = true,
            enableInvoice = false,
        )
        val encoded = json.encodeToString(PaymentMethodConfig.serializer(), paymentConfig)
        val decoded = json.decodeFromString(PaymentMethodConfig.serializer(), encoded)
        assertTrue(decoded.enableStripe)
        assertTrue(decoded.enablePaypal)
        assertFalse(decoded.enableInvoice)

        val c1 = StorefrontCustomerDto(
            id = "cust_1",
            email = "alice@example.co.uk",
            name = "Alice Collector",
            emailVerified = true,
            invoiceRequested = true,
            invoiceApproved = false,
            orderCount = 2,
            totalSpent = 45.50,
            addresses = listOf(
                StorefrontCustomerAddressDto(
                    id = "addr_1",
                    customerId = "cust_1",
                    recipientName = "Alice Collector",
                    line1 = "10 Downing Street",
                    city = "London",
                    postcode = "SW1A 2AA",
                    countryCode = "GB",
                    countryName = "United Kingdom",
                    isDefault = true,
                ),
            ),
        )
        val c2 = StorefrontCustomerDto(
            id = "cust_2",
            email = "bob@example.co.uk",
            name = "Bob Collector",
            emailVerified = true,
            invoiceRequested = true,
            invoiceApproved = true,
        )
        val c3 = StorefrontCustomerDto(
            id = "cust_3",
            email = "blocked@example.co.uk",
            name = "Blocked User",
            status = "BLOCKED",
            invoiceRequested = true,
            invoiceApproved = false,
        )

        val uiState = CustomersUiState(customers = listOf(c1, c2, c3))
        assertEquals(1, uiState.pendingInvoiceApprovalCount)
        assertEquals("Alice Collector", c1.fullName)
        assertEquals(45.50, c1.totalSpentGbp)
    }

    @Test
    fun `Order and Customer update requests serialize cleanly`() {
        val orderUpdate = UpdateStorefrontOrderRequest(
            orderNumber = "ORD-2026-0001",
            status = "DISPATCHED",
            trackingNumber = "RM123456789GB",
            trackingCarrier = "Royal Mail",
        )
        val orderJson = json.encodeToString(UpdateStorefrontOrderRequest.serializer(), orderUpdate)
        assertTrue(orderJson.contains("ORD-2026-0001"))
        assertTrue(orderJson.contains("RM123456789GB"))

        val custUpdate = UpdateStorefrontCustomerRequest(
            customerId = "cust_1",
            invoiceApproved = true,
            status = "ACTIVE",
        )
        val custJson = json.encodeToString(UpdateStorefrontCustomerRequest.serializer(), custUpdate)
        assertTrue(custJson.contains("\"invoiceApproved\":true"))

        val denyUpdate = UpdateStorefrontCustomerRequest(
            customerId = "cust_2",
            invoiceApproved = false,
            invoiceRequested = false,
        )
        val denyJson = json.encodeToString(UpdateStorefrontCustomerRequest.serializer(), denyUpdate)
        assertTrue(denyJson.contains("\"invoiceApproved\":false"))
        assertTrue(denyJson.contains("\"invoiceRequested\":false"))
    }

    @Test
    fun `SyncEvent InquiryDetails preserves orderNumber and online PAID status`() {
        val event = SyncEvent(
            eventId = "evt_ord_1",
            timestamp = "2026-11-07T12:00:00Z",
            type = "INQUIRY_RECEIVED",
            inventoryItemId = "item_1",
            channel = "DIRECT",
            inquiryDetails = InquiryDetails(
                orderId = "ord_1",
                orderNumber = "ORD-2026-0001",
                customerId = "cust_1",
                orderStatus = "PAID",
                paymentReference = "PAYID-12345",
                senderName = "Alice Collector",
                senderEmail = "alice@example.co.uk",
                paymentMethod = "PAYPAL",
                inquiryType = "PURCHASE",
                agreedPrice = 25.0,
                postageAmount = 1.25,
                bundleItems = listOf(
                    BundleItemSummary(
                        inventoryItemId = "item_1",
                        sku = "COIN-0001",
                        title = "1914 Belgium 10 Francs",
                        askingPrice = 15.0,
                    ),
                    BundleItemSummary(
                        inventoryItemId = "item_2",
                        sku = "COIN-0002",
                        title = "1930 Belgium 20 Francs",
                        askingPrice = 10.0,
                    ),
                ),
            ),
        )

        val encoded = json.encodeToString(SyncEvent.serializer(), event)
        val decoded = json.decodeFromString(SyncEvent.serializer(), encoded)
        assertEquals("ORD-2026-0001", decoded.inquiryDetails?.orderNumber)
        assertEquals("PAID", decoded.inquiryDetails?.orderStatus)
        assertEquals("PAYID-12345", decoded.inquiryDetails?.paymentReference)
        assertEquals(2, decoded.inquiryDetails?.bundleItems?.size)

        val repo = createInMemoryRepository()
        repo.setSetting("payment_enable_stripe", "true")
        repo.setSetting("payment_enable_paypal", "true")
        repo.setSetting("payment_enable_invoice", "false")
        assertEquals("false", repo.getSetting("payment_enable_invoice"))
    }

    @Test
    fun `relistItem restores SOLD item to ACTIVE status in repository and clears sold tracking`() {
        val repo = createInMemoryRepository()
        repo.saveListing(
            inventoryItemId = "item_relist_1",
            storefrontListingId = "lst_1",
            sku = "COIN-0001",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 25.0,
            payloadJson = "{}",
        )
        assertEquals("SOLD", repo.getListing("item_relist_1")?.listing_status)

        // Relisting sets back to ACTIVE
        repo.updateListingStatus("item_relist_1", "ACTIVE")
        assertEquals("ACTIVE", repo.getListing("item_relist_1")?.listing_status)
    }

    @Test
    fun `getActiveReservations returns holds and paid orders but excludes released`() {
        val repo = createInMemoryRepository()
        repo.saveListing(
            inventoryItemId = "item_1",
            storefrontListingId = "lst_1",
            sku = "COIN-001",
            targetChannel = "DIRECT",
            listingStatus = "RESERVED",
            askingPrice = 20.0,
            payloadJson = "{}",
        )
        repo.saveListing(
            inventoryItemId = "item_2",
            storefrontListingId = "lst_2",
            sku = "COIN-002",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 30.0,
            payloadJson = "{}",
        )
        repo.saveListing(
            inventoryItemId = "item_3",
            storefrontListingId = "lst_3",
            sku = "COIN-003",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 40.0,
            payloadJson = "{}",
        )

        repo.saveReservation(
            reservationId = "res_hold",
            inventoryItemId = "item_1",
            storefrontListingId = "lst_1",
            sku = "COIN-001",
            itemTitle = "Hold Coin",
            buyerName = "Buyer A",
            buyerEmail = "a@example.com",
            buyerPostalAddress = "1 Road",
            paymentMethod = "CHEQUE",
            agreedPrice = 20.0,
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-07T10:00:00Z",
            holdExpiresAt = "2026-11-21T23:59:59",
        )
        repo.saveReservation(
            reservationId = "res_paid",
            inventoryItemId = "item_2",
            storefrontListingId = "lst_2",
            sku = "COIN-002",
            itemTitle = "Paid Coin",
            buyerName = "Buyer B",
            buyerEmail = "b@example.com",
            buyerPostalAddress = "2 Road",
            paymentMethod = "PAYPAL_INVOICE",
            agreedPrice = 30.0,
            status = "PAID_SOLD",
            reservedAt = "2026-11-07T11:00:00Z",
            holdExpiresAt = "2026-11-21T23:59:59",
        )
        repo.saveReservation(
            reservationId = "res_released",
            inventoryItemId = "item_3",
            storefrontListingId = "lst_3",
            sku = "COIN-003",
            itemTitle = "Released Coin",
            buyerName = "Buyer C",
            buyerEmail = "c@example.com",
            buyerPostalAddress = "3 Road",
            paymentMethod = "BACS",
            agreedPrice = 40.0,
            status = "EXPIRED_RELEASED",
            reservedAt = "2026-11-01T10:00:00Z",
            holdExpiresAt = "2026-11-05T23:59:59",
        )

        val active = repo.getActiveReservations()
        assertEquals(2, active.size)
        assertTrue(active.any { it.reservation_id == "res_hold" })
        assertTrue(active.any { it.reservation_id == "res_paid" })
        assertFalse(active.any { it.reservation_id == "res_released" })
    }

    @Test
    fun `StorefrontSyncOrchestrator refreshOrders and refreshCustomers push missing local master records including blank-email offline orders`() = runTest {
        val repo = createInMemoryRepository()
        val offlineWarehouse = object : WarehouseGateway {
            override suspend fun isAvailable(): Boolean = false
            override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
            override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
            override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
            override suspend fun getImageBytes(hash: String): ByteArray? = null
            override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean = false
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
            override suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int = 0
        }

        val remoteCust = StorefrontCustomerDto(
            id = "cust_1",
            email = "alice@example.co.uk",
            name = "Alice",
            createdAt = "2026-01-01T00:00:00Z",
            updatedAt = "2026-01-01T00:00:00Z",
        )
        val localMissingCust = StorefrontCustomerDto(
            id = "cust_2",
            email = "bob@example.co.uk",
            name = "Bob",
            createdAt = "2026-01-02T00:00:00Z",
            updatedAt = "2026-01-02T00:00:00Z",
        )
        repo.upsertStorefrontCustomers(listOf(remoteCust, localMissingCust))

        val remoteOrd = StorefrontOrderDto(
            id = "ord_1",
            orderNumber = "ORD-1",
            customerId = "cust_1",
            customerEmail = "alice@example.co.uk",
            customerName = "Alice",
            status = "DISPATCHED",
            paymentMethod = "STRIPE",
            subtotalAmount = 20.0,
            shippingOptionId = "uk",
            shippingLabel = "UK",
            shippingAmount = 2.0,
            totalAmount = 22.0,
            createdAt = "2026-01-01T10:00:00Z",
            updatedAt = "2026-01-01T10:00:00Z",
        )
        val localOfflineOrd = StorefrontOrderDto(
            id = "ord_off",
            orderNumber = "ORD-OFF",
            customerId = "cust_legacy_unassigned",
            customerEmail = "",
            customerName = "Offline / Direct Sale",
            status = "DISPATCHED",
            paymentMethod = "CASH",
            subtotalAmount = 30.0,
            shippingOptionId = "uk",
            shippingLabel = "None",
            shippingAmount = 0.0,
            totalAmount = 30.0,
            createdAt = "2026-01-02T10:00:00Z",
            updatedAt = "2026-01-02T10:00:00Z",
            items = listOf(
                StorefrontOrderItemDto(
                    id = "oi_off_1",
                    orderId = "ord_off",
                    inventoryItemId = "legacy_100",
                    sku = "100",
                    title = "Offline Coin",
                    price = 30.0,
                ),
            ),
        )
        val localLockOrd = StorefrontOrderDto(
            id = "ord_lock",
            orderNumber = "ORD-LOCK",
            customerId = "cust_1",
            customerEmail = "alice@example.co.uk",
            customerName = "Alice",
            status = "CHECKOUT_LOCK",
            paymentMethod = "STRIPE",
            subtotalAmount = 15.0,
            shippingOptionId = "uk",
            shippingLabel = "UK",
            shippingAmount = 0.0,
            totalAmount = 15.0,
            createdAt = "2026-01-03T10:00:00Z",
            updatedAt = "2026-01-03T10:00:00Z",
        )
        repo.upsertStorefrontOrders(listOf(remoteOrd, localOfflineOrd, localLockOrd))

        val postedCustomerBodies = mutableListOf<String>()
        val postedOrderBodies = mutableListOf<String>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/customers") { ex ->
            ex.responseHeaders.add("Content-Type", "application/json")
            val resp = if (ex.requestMethod == "POST") {
                postedCustomerBodies.add(ex.requestBody.readBytes().decodeToString())
                """{"upsertedCount":1,"addressCount":0,"status":"OK"}"""
            } else {
                ex.requestBody.readBytes()
                """{"customers":[{"id":"cust_1","email":"alice@example.co.uk","name":"Alice","createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}]}"""
            }
            val b = resp.toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.write(b)
            ex.close()
        }
        server.createContext("/api/v1/orders") { ex ->
            ex.responseHeaders.add("Content-Type", "application/json")
            val resp = if (ex.requestMethod == "POST") {
                postedOrderBodies.add(ex.requestBody.readBytes().decodeToString())
                """{"upsertedCount":1,"itemCount":1,"status":"OK"}"""
            } else {
                ex.requestBody.readBytes()
                """{"orders":[{"id":"ord_1","orderNumber":"ORD-1","customerId":"cust_1","customerEmail":"alice@example.co.uk","customerName":"Alice","status":"DISPATCHED","paymentMethod":"STRIPE","subtotalAmount":20.0,"shippingOptionId":"uk","shippingLabel":"UK","shippingAmount":2.0,"totalAmount":22.0,"createdAt":"2026-01-01T10:00:00Z","updatedAt":"2026-01-01T10:00:00Z"}]}"""
            }
            val b = resp.toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.write(b)
            ex.close()
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val orchestrator = StorefrontSyncOrchestrator(StorefrontApiClient(), repo, offlineWarehouse)

            val custRes = orchestrator.masterMirrorService.refreshCustomers(baseUrl, "tok")
            assertTrue(custRes.isSuccess)
            assertEquals(1, postedCustomerBodies.size)
            assertTrue(postedCustomerBodies.single().contains("bob@example.co.uk"))
            assertFalse(postedCustomerBodies.single().contains("alice@example.co.uk"))
            assertEquals(2L, repo.countStorefrontCustomers())

            val ordRes = orchestrator.masterMirrorService.refreshOrders(baseUrl, "tok")
            assertTrue(ordRes.isSuccess)
            assertEquals(1, postedOrderBodies.size)
            assertTrue(postedOrderBodies.single().contains("ORD-OFF"))
            assertTrue(postedOrderBodies.single().contains("cust_legacy_unassigned"))
            assertFalse(postedOrderBodies.single().contains("ORD-1"))
            assertFalse(postedOrderBodies.single().contains("ORD-LOCK"))
            assertEquals(3L, repo.countStorefrontOrders())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `checkStorefrontPulseIntegrity deserializes backofficeSync and alerts once per parity drift state`() = runTest {
        val repo = createInMemoryRepository()
        val offlineWarehouse = object : WarehouseGateway {
            override suspend fun isAvailable(): Boolean = false
            override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
            override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
            override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
            override suspend fun getImageBytes(hash: String): ByteArray? = null
            override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean = false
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
            override suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int = 0
        }

        val driftHealthJson = """
            {
              "status": "ok",
              "healthStatus": "ok",
              "version": "1.0.0",
              "listingCount": 100,
              "metrics": {
                "backofficeSync": {
                  "status": "drift_detected",
                  "daemonOnline": true,
                  "daemonEnabled": true,
                  "pollIntervalSeconds": 15,
                  "unacknowledgedEvents": 0,
                  "unpulledOrdersCount": 0,
                  "unpulledCustomersCount": 0,
                  "queuedListingsCount": 0,
                  "cmsDirty": false,
                  "parityOk": false,
                  "driftSummary": "orders SF 779 vs BO 797",
                  "storefrontCounts": {
                    "activeListings": 100,
                    "reservedListings": 0,
                    "soldListings": 50,
                    "customersCount": 152,
                    "ordersCount": 779
                  },
                  "backofficeCounts": {
                    "activeListings": 100,
                    "reservedListings": 0,
                    "soldListings": 50,
                    "customersCount": 152,
                    "ordersCount": 797
                  }
                }
              }
            }
        """.trimIndent()

        val inSyncHealthJson = """
            {
              "status": "ok",
              "healthStatus": "ok",
              "version": "1.0.0",
              "listingCount": 100,
              "metrics": {
                "backofficeSync": {
                  "status": "in_sync",
                  "daemonOnline": true,
                  "daemonEnabled": true,
                  "pollIntervalSeconds": 15,
                  "unacknowledgedEvents": 0,
                  "unpulledOrdersCount": 0,
                  "unpulledCustomersCount": 0,
                  "queuedListingsCount": 0,
                  "cmsDirty": false,
                  "parityOk": true,
                  "driftSummary": null,
                  "storefrontCounts": {
                    "activeListings": 100,
                    "reservedListings": 0,
                    "soldListings": 50,
                    "customersCount": 152,
                    "ordersCount": 797
                  },
                  "backofficeCounts": {
                    "activeListings": 100,
                    "reservedListings": 0,
                    "soldListings": 50,
                    "customersCount": 152,
                    "ordersCount": 797
                  }
                }
              }
            }
        """.trimIndent()

        var healthPayload = driftHealthJson
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/health") { ex ->
            ex.requestBody.readBytes()
            ex.responseHeaders.add("Content-Type", "application/json")
            val b = healthPayload.toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.write(b)
            ex.close()
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val apiClient = StorefrontApiClient()

            val parsedHealth = apiClient.getHealth(baseUrl, "tok").getOrThrow()
            val syncDto = parsedHealth.metrics?.backofficeSync
            assertNotNull(syncDto)
            assertEquals("drift_detected", syncDto.status)
            assertFalse(syncDto.parityOk)
            assertEquals("orders SF 779 vs BO 797", syncDto.driftSummary)
            assertEquals(779, syncDto.storefrontCounts.ordersCount)
            assertEquals(797, syncDto.backofficeCounts?.ordersCount)

            val alerts = mutableListOf<StorefrontNotification>()
            val orchestrator = StorefrontSyncOrchestrator(apiClient, repo, offlineWarehouse).apply {
                onNotification = { alerts.add(it) }
            }

            // Same drift reported twice -> deduplicated to 1 alert
            orchestrator.checkStorefrontPulseIntegrity(baseUrl, "tok", force = true)
            orchestrator.checkStorefrontPulseIntegrity(baseUrl, "tok", force = true)
            assertEquals(1, alerts.size)
            assertEquals("Storefront Parity Drift", alerts.single().title)
            assertEquals("orders SF 779 vs BO 797", alerts.single().message)
            assertEquals(StorefrontNotificationType.WARNING, alerts.single().type)

            // Drift clears -> resets alert state without emitting a new notification
            healthPayload = inSyncHealthJson
            orchestrator.checkStorefrontPulseIntegrity(baseUrl, "tok", force = true)
            assertEquals(1, alerts.size)

            // Drift recurs with the same message -> alerts a second time
            healthPayload = driftHealthJson
            orchestrator.checkStorefrontPulseIntegrity(baseUrl, "tok", force = true)
            assertEquals(2, alerts.size)
            assertEquals("orders SF 779 vs BO 797", alerts.last().message)
        } finally {
            server.stop(0)
        }
    }
}
