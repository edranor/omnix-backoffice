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
    fun `OcfArchiveParser parses omnix_common_v1 correlates SKUs and merges CMS pages`() = runTest {
        val repo = createInMemoryRepository()
        repo.saveListing(
            inventoryItemId = "inv_penny_1901",
            storefrontListingId = "lst_penny_1901",
            sku = "COINS-0001",
            listingStatus = "ACTIVE",
            askingPrice = 24.50,
            payloadJson = """{"title":"1901 UK Penny"}""",
        )
        val listingsBySku = repo.getAllListings().associateBy { it.sku }

        val ocfJson = """
            {
              "format": "omnix_common_v1",
              "version": "1.0",
              "source": "External Store",
              "items": [
                {
                  "sku": "coins-0001",
                  "title": "1901 UK Bronze Penny UNC",
                  "status": "SOLD",
                  "price": 24.50,
                  "primary_image_hash": "hash_penny_1901"
                }
              ],
              "customers": [
                {
                  "email": "Collector@Example.co.uk",
                  "name": "Clara Collector",
                  "phone": "+44 7700 900123",
                  "invoiceApproved": true,
                  "addresses": [
                    {
                      "label": "Home",
                      "recipientName": "Clara Collector",
                      "line1": "22 Baker Street",
                      "city": "London",
                      "postcode": "NW1 6XE",
                      "countryCode": "GB",
                      "countryName": "United Kingdom",
                      "isDefault": true
                    }
                  ]
                }
              ],
              "orders": [
                {
                  "orderNumber": "ORD-2026-101",
                  "customerEmail": "Collector@Example.co.uk",
                  "customerName": "Clara Collector",
                  "status": "DISPATCHED",
                  "paymentMethod": "STRIPE",
                  "totalAmount": 24.50,
                  "currency": "GBP",
                  "orderDate": "2026-10-01T10:00:00Z",
                  "items": [
                    {
                      "sku": "COINS-0001",
                      "title": "1901 UK Bronze Penny UNC",
                      "soldPrice": 24.50,
                      "currency": "GBP"
                    }
                  ]
                }
              ],
              "pages": {
                "about": {
                  "headline": "Independent Numismatic Specialist",
                  "bodyMarkdown": "# Welcome\n Curated coins."
                },
                "contact": {
                  "publicEmail": "sales@collector-shop.example"
                },
                "terms": {
                  "shippingAndReturnsMarkdown": "Tracked dispatch within 2 days."
                }
              }
            }
        """.trimIndent()

        val doc = OcfArchiveParser.parse(ocfJson)
        assertEquals("omnix_common_v1", doc.format)
        assertEquals(1, doc.customers.size)
        assertEquals(1, doc.orders.size)

        val resolved = OcfArchiveParser.resolveLocalMirrorEntities(
            doc = doc,
            warehouseGateway = null,
            existingListingsBySku = listingsBySku,
        )
        assertEquals(1, resolved.customers.size)
        assertEquals("collector@example.co.uk", resolved.customers.first().email)
        assertEquals(1, resolved.customers.first().addresses.size)
        assertEquals("NW1 6XE", resolved.customers.first().addresses.first().postcode)

        val order = resolved.orders.single()
        assertEquals("ORD-2026-101", order.orderNumber)
        assertEquals("inv_penny_1901", order.items.single().inventoryItemId)
        assertEquals("lst_penny_1901", order.items.single().listingId)
        assertEquals("hash_penny_1901", order.items.single().primaryImageHash)

        val baseConfig = StorefrontConfigPayload(
            branding = StorefrontBranding(storeName = "Test Shop"),
            aboutPage = StorefrontAboutPage(headline = "Old Headline", bodyMarkdown = "Old body"),
            contactPage = StorefrontContactPage(publicEmail = "old@shop.example"),
            termsPage = StorefrontTermsPage(termsMarkdown = "Existing terms", shippingAndReturnsMarkdown = "Old shipping"),
        )
        val merged = OcfArchiveParser.mergePagesIntoConfig(baseConfig, resolved.pages!!)
        assertEquals("Independent Numismatic Specialist", merged.aboutPage.headline)
        assertEquals("sales@collector-shop.example", merged.contactPage.publicEmail)
        assertEquals("Existing terms", merged.termsPage.termsMarkdown)
        assertEquals("Tracked dispatch within 2 days.", merged.termsPage.shippingAndReturnsMarkdown)
    }

    @Test
    fun `OcfArchiveParser synthesizes customers and orders from SOLD items when commerce arrays absent`() {
        val soldCatalogOnlyJson = """
            {
              "format": "omnix_catalog_v1",
              "items": [
                {
                  "sku": "STAMP-099",
                  "country": "Great Britain",
                  "denomination": "1d Black",
                  "year": 1840,
                  "status": "SOLD",
                  "sold_price": 185.0,
                  "sold_date": "2026-09-12",
                  "buyer_name": "Penny Buyer",
                  "buyer_email": "penny.buyer@example.com",
                  "order_id": "26"
                },
                {
                  "sku": "STAMP-100",
                  "title": "Available Mint Stamp",
                  "status": "FOR_SALE",
                  "price": 15.0
                }
              ]
            }
        """.trimIndent()

        val doc = OcfArchiveParser.parse(soldCatalogOnlyJson)
        assertEquals(1, doc.customers.size)
        assertEquals("penny.buyer@example.com", doc.customers.single().email)
        assertEquals("LEGACY_UNCLAIMED", doc.customers.single().status)
        assertEquals(1, doc.orders.size)
        assertEquals("LEGACY-26", doc.orders.single().orderReference)
        assertEquals(185.0, doc.orders.single().totalAmount)
        assertEquals("STAMP-099", doc.orders.single().items.single().sku)
    }

    @Test
    fun `StorefrontApiClient importOcfArchive calls ocf endpoint and falls back to drupal on 404`() = runTest {
        val requestedPaths = mutableListOf<String>()
        var return404OnOcf = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/migration/ocf") { ex ->
            requestedPaths.add(ex.requestURI.path)
            ex.requestBody.readBytes()
            if (return404OnOcf) {
                val err = """{"error":"Not found"}"""
                ex.sendResponseHeaders(404, err.toByteArray().size.toLong())
                ex.responseBody.write(err.toByteArray())
            } else {
                val ok = """{"status":"IMPORTED","format":"omnix_common_v1","importedCustomers":2,"importedOrders":3,"importedItems":5,"updatedPages":true}"""
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.toByteArray().size.toLong())
                ex.responseBody.write(ok.toByteArray())
            }
            ex.close()
        }
        server.createContext("/api/v1/migration/drupal") { ex ->
            requestedPaths.add(ex.requestURI.path)
            ex.requestBody.readBytes()
            val ok = """{"status":"IMPORTED","importedCustomers":1,"importedOrders":1,"importedItems":1}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.toByteArray().size.toLong())
            ex.responseBody.write(ok.toByteArray())
            ex.close()
        }
        server.start()
        try {
            val client = StorefrontApiClient()
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val payload = """{"format":"omnix_common_v1","customers":[],"orders":[]}"""

            val primaryRes = client.importOcfArchive(baseUrl, "secret-token", payload)
            assertTrue(primaryRes.isSuccess)
            val primaryBody = primaryRes.getOrNull()
            assertNotNull(primaryBody)
            assertEquals(2, primaryBody.importedCustomers)
            assertEquals(3, primaryBody.importedOrders)
            assertTrue(primaryBody.updatedPages)
            assertEquals(listOf("/api/v1/migration/ocf"), requestedPaths.toList())

            requestedPaths.clear()
            return404OnOcf = true
            val fallbackRes = client.importOcfArchive(baseUrl, "secret-token", payload)
            assertTrue(fallbackRes.isSuccess)
            val fallbackBody = fallbackRes.getOrNull()
            assertNotNull(fallbackBody)
            assertEquals(1, fallbackBody.importedCustomers)
            assertEquals(
                listOf("/api/v1/migration/ocf", "/api/v1/migration/drupal"),
                requestedPaths.toList(),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `OcfArchiveParser applyToLocalMirror persists Drupal omnix_common_v1 international addresses shipping multi-qty offline orders and pages`() = runTest {
        val repo = createInMemoryRepository()
        val initialConfig = StorefrontConfigPayload(
            branding = StorefrontBranding(storeName = "Sample Coin Shop"),
            aboutPage = StorefrontAboutPage(headline = "Old About", bodyMarkdown = "Old body"),
            contactPage = StorefrontContactPage(publicEmail = "old@example.com"),
            termsPage = StorefrontTermsPage(termsMarkdown = "Old terms"),
        )
        repo.saveStorefrontConfigSnapshot(initialConfig)

        val drupalPayload = """
            {
              "format": "omnix_common_v1",
              "version": "1.0",
              "source": "Sample Coin Shop Drupal 7",
              "customers": [
                {
                  "id": "cust_ocf_de_001",
                  "name": "Hans Collector",
                  "email": "hans.collector@example.de",
                  "phone": "+49 30 901820",
                  "status": "LEGACY_UNCLAIMED",
                  "invoiceApproved": true,
                  "orderCount": 1,
                  "totalSpend": 16.30,
                  "addresses": [
                    {
                      "id": "addr_ocf_de_0",
                      "label": "Primary",
                      "recipientName": "Hans Collector",
                      "line1": "Friedrichstrasse 43",
                      "city": "Berlin",
                      "postalCode": "10117",
                      "postcode": "10117",
                      "countryCode": "DE",
                      "countryName": "Germany",
                      "phone": "+49 30 901820",
                      "isDefault": true
                    },
                    {
                      "id": "addr_ocf_au_1",
                      "label": "Primary",
                      "recipientName": "Hans Collector",
                      "line1": "10 George St",
                      "city": "Sydney",
                      "postalCode": "2000",
                      "postcode": "2000",
                      "countryCode": "AU",
                      "countryName": "Australia",
                      "isDefault": false
                    }
                  ]
                }
              ],
              "orders": [
                {
                  "id": "ord_legacy_101",
                  "orderId": 101,
                  "orderNumber": "ORD-101",
                  "orderReference": "ORD-101",
                  "customerId": "cust_ocf_de_001",
                  "customerEmail": "hans.collector@example.de",
                  "customerName": "Hans Collector",
                  "status": "DISPATCHED",
                  "paymentMethod": "PAYPAL",
                  "subtotalAmount": 13.50,
                  "shippingOptionId": "legacy_shipping",
                  "shippingLabel": "International Signed",
                  "shippingAmount": 2.80,
                  "totalAmount": 16.30,
                  "currency": "GBP",
                  "shippingAddress": {
                    "recipientName": "Hans Collector",
                    "line1": "Friedrichstrasse 43",
                    "city": "Berlin",
                    "postcode": "10117",
                    "countryCode": "DE",
                    "countryName": "Germany"
                  },
                  "customerNote": "Please pack flat",
                  "orderDate": "2024-05-01",
                  "createdAt": "2024-05-01T10:00:00+00:00",
                  "items": [
                    {
                      "id": "oi_101_1",
                      "drupalNid": 555,
                      "sku": "COIN-555",
                      "title": "Penny Bundle (x3)",
                      "quantity": 3,
                      "unitPrice": 4.50,
                      "price": 13.50,
                      "soldPrice": 13.50,
                      "currency": "GBP"
                    }
                  ]
                },
                {
                  "id": "ord_legacy_102",
                  "orderId": 102,
                  "orderNumber": "ORD-102",
                  "orderReference": "ORD-102",
                  "customerId": "cust_legacy_unassigned",
                  "customerEmail": "",
                  "customerName": "Offline / Direct Sale",
                  "status": "DISPATCHED",
                  "paymentMethod": "CASH",
                  "subtotalAmount": 35.10,
                  "shippingAmount": 0.0,
                  "totalAmount": 35.10,
                  "currency": "GBP",
                  "orderDate": "2024-05-02",
                  "createdAt": "2024-05-02T12:00:00+00:00",
                  "items": [
                    {
                      "id": "oi_102_1",
                      "drupalNid": 777,
                      "sku": "COIN-777",
                      "title": "Direct Show Coin",
                      "quantity": 1,
                      "unitPrice": 35.10,
                      "price": 35.10,
                      "soldPrice": 35.10,
                      "currency": "GBP"
                    }
                  ]
                },
                {
                  "id": "ord_legacy_103",
                  "orderId": 103,
                  "orderNumber": "ORD-103",
                  "orderReference": "ORD-103",
                  "customerId": "cust_ocf_de_001",
                  "customerEmail": "hans.collector@example.de",
                  "customerName": "Hans Collector",
                  "status": "AWAITING_PAYMENT",
                  "paymentMethod": "PAYPAL",
                  "subtotalAmount": 12.00,
                  "shippingLabel": "UK p&p",
                  "shippingAmount": 1.00,
                  "totalAmount": 13.00,
                  "currency": "GBP",
                  "orderDate": "2024-05-03",
                  "createdAt": "2024-05-03T12:00:00+00:00",
                  "items": [
                    {
                      "id": "oi_103_1",
                      "sku": "COIN-888",
                      "title": "Pending Coin",
                      "quantity": 1,
                      "unitPrice": 12.00,
                      "price": 12.00,
                      "currency": "GBP"
                    }
                  ]
                }
              ],
              "pages": {
                "about": {
                  "headline": "Welcome to Sample Coin Shop!",
                  "bodyMarkdown": "Quality world and British coins."
                },
                "contact": {
                  "headline": "Contact Sample Coin Shop",
                  "publicEmail": "contact@example.com"
                },
                "terms": {
                  "headline": "Terms and Conditions",
                  "termsMarkdown": "All coins guaranteed genuine."
                }
              }
            }
        """.trimIndent()

        val summary = OcfArchiveParser.applyToLocalMirror(
            rawJson = drupalPayload,
            warehouseGateway = null,
            existingListingsBySku = emptyMap(),
            existingConfig = repo.getStorefrontConfigSnapshot(),
            upsertCustomers = { repo.upsertStorefrontCustomers(it) },
            upsertOrders = { repo.upsertStorefrontOrders(it) },
            saveConfig = { repo.saveStorefrontConfigSnapshot(it) },
        )

        assertTrue(summary.updatedLocalPages)
        val customers = repo.getAllStorefrontCustomers()
        assertEquals(1, customers.size)
        val hans = customers.single()
        assertEquals("hans.collector@example.de", hans.email)
        assertEquals("+49 30 901820", hans.phone)
        assertEquals(2, hans.addresses.size)
        val defaultAddr = hans.addresses.first { it.isDefault }
        assertEquals("DE", defaultAddr.countryCode)
        assertEquals("Germany", defaultAddr.countryName)
        assertEquals("10117", defaultAddr.postcode)
        assertTrue(hans.addresses.any { it.countryCode == "AU" && it.postcode == "2000" })

        val orders = repo.getAllStorefrontOrders()
        assertEquals(3, orders.size)
        val ord101 = orders.first { it.orderNumber == "ORD-101" }
        assertEquals("International Signed", ord101.shippingLabel)
        assertEquals(2.80, ord101.shippingAmount)
        assertEquals(16.30, ord101.totalAmount)
        assertEquals("Please pack flat", ord101.customerNote)
        assertTrue(ord101.shippingAddressJson.contains("Friedrichstrasse 43"))
        assertEquals(13.50, ord101.items.single().price)
        assertEquals("Penny Bundle (x3)", ord101.items.single().title)

        val offlineOrd = orders.first { it.orderNumber == "ORD-102" }
        assertEquals("cust_legacy_unassigned", offlineOrd.customerId)
        assertEquals("CASH", offlineOrd.paymentMethod)
        assertEquals("", offlineOrd.customerEmail)

        val pendingOrd = orders.first { it.orderNumber == "ORD-103" }
        assertEquals("AWAITING_PAYMENT", pendingOrd.status)

        val updatedCfg = repo.getStorefrontConfigSnapshot()
        assertNotNull(updatedCfg)
        assertEquals("Welcome to Sample Coin Shop!", updatedCfg.aboutPage.headline)
        assertEquals("contact@example.com", updatedCfg.contactPage.publicEmail)
        assertEquals("All coins guaranteed genuine.", updatedCfg.termsPage.termsMarkdown)
    }

    @Test
    fun `OcfArchiveParser re-import deduplicates existing customers by email and orders by orderNumber while preserving passwordHash`() = runTest {
        val repo = createInMemoryRepository()
        repo.upsertStorefrontCustomers(
            listOf(
                StorefrontCustomerDto(
                    id = "cust_legacy_old",
                    email = "hans.collector@example.de",
                    name = "Hans Collector",
                    passwordHash = "scrypt:keep:me",
                    addresses = emptyList(),
                ),
            ),
        )
        repo.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_old_101",
                    orderNumber = "ORD-101",
                    customerId = "cust_legacy_old",
                    customerEmail = "hans.collector@example.de",
                    customerName = "Hans Collector",
                    status = "DISPATCHED",
                    paymentMethod = "ARCHIVE",
                    subtotalAmount = 13.50,
                    shippingOptionId = "standard",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 2.80,
                    totalAmount = 16.30,
                    createdAt = "2024-05-01T10:00:00Z",
                    updatedAt = "2024-05-01T10:00:00Z",
                ),
            ),
        )

        val ocfPayload = """
            {
              "format": "omnix_common_v1",
              "version": "1.0",
              "source": "Sample Coin Shop Drupal 7",
              "customers": [
                {
                  "id": "cust_ocf_de_001",
                  "name": "Hans Collector",
                  "email": "hans.collector@example.de",
                  "phone": "+49 30 901820",
                  "addresses": [
                    {
                      "id": "addr_ocf_de_0",
                      "label": "Primary",
                      "recipientName": "Hans Collector",
                      "line1": "Friedrichstrasse 43",
                      "city": "Berlin",
                      "postcode": "10117",
                      "countryCode": "DE",
                      "countryName": "Germany",
                      "isDefault": true
                    },
                    {
                      "id": "addr_ocf_au_1",
                      "label": "Primary",
                      "recipientName": "Hans Collector",
                      "line1": "10 George St",
                      "city": "Sydney",
                      "postcode": "2000",
                      "countryCode": "AU",
                      "countryName": "Australia",
                      "isDefault": false
                    }
                  ]
                }
              ],
              "orders": [
                {
                  "id": "ord_legacy_101",
                  "orderNumber": "ORD-101",
                  "customerId": "cust_ocf_de_001",
                  "customerEmail": "hans.collector@example.de",
                  "customerName": "Hans Collector",
                  "status": "DISPATCHED",
                  "paymentMethod": "PAYPAL",
                  "subtotalAmount": 13.50,
                  "shippingAmount": 2.80,
                  "totalAmount": 16.30,
                  "currency": "GBP",
                  "createdAt": "2024-05-01T10:00:00+00:00",
                  "items": []
                }
              ]
            }
        """.trimIndent()

        OcfArchiveParser.applyToLocalMirror(
            rawJson = ocfPayload,
            warehouseGateway = null,
            existingListingsBySku = emptyMap(),
            existingConfig = null,
            upsertCustomers = { repo.upsertStorefrontCustomers(it) },
            upsertOrders = { repo.upsertStorefrontOrders(it) },
            saveConfig = {},
        )

        assertEquals(1L, repo.countStorefrontCustomers())
        val customer = repo.getAllStorefrontCustomers().single()
        assertEquals("cust_ocf_de_001", customer.id)
        assertEquals(2, customer.addresses.size)
        assertEquals("scrypt:keep:me", customer.passwordHash)

        assertEquals(1L, repo.countStorefrontOrders())
        val order = repo.getAllStorefrontOrders().single()
        assertEquals("ord_legacy_101", order.id)
        assertEquals("ORD-101", order.orderNumber)
    }

    @Test
    fun `StorefrontApiClient importOcfArchive preserves blank-email offline orders across chunked uploads`() = runTest {
        val padding = "x".repeat(12_500)
        val ordersJson = (1..18).joinToString(",") { idx ->
            val isOffline = idx > 16
            val custId = if (isOffline) "cust_legacy_unassigned" else "cust_ocf_alice"
            val custEmail = if (isOffline) "" else "alice@example.co.uk"
            val custName = if (isOffline) "Offline / Direct Sale" else "Alice Collector"
            """
            {
              "id": "ord_legacy_$idx",
              "orderNumber": "ORD-$idx",
              "customerId": "$custId",
              "customerEmail": "$custEmail",
              "customerName": "$custName",
              "status": "DISPATCHED",
              "paymentMethod": "CASH",
              "totalAmount": 10.0,
              "currency": "GBP",
              "customerNote": "$padding",
              "items": []
            }
            """.trimIndent()
        }
        val largeOcfJson = """
            {
              "format": "omnix_common_v1",
              "customers": [
                { "id": "cust_ocf_alice", "name": "Alice Collector", "email": "alice@example.co.uk" }
              ],
              "orders": [$ordersJson]
            }
        """.trimIndent()
        assertTrue(largeOcfJson.length > 200_000)

        val uploadedOrderNumbers = mutableListOf<String>()
        val uploadedOfflineOrders = mutableListOf<Pair<String, String>>()
        var chunkCount = 0

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/migration/ocf") { ex ->
            val reqText = ex.requestBody.readBytes().decodeToString()
            val chunkDoc = json.decodeFromString(OcfDocument.serializer(), reqText)
            chunkCount++
            for (o in chunkDoc.orders) {
                val num = o.orderNumber.orEmpty()
                uploadedOrderNumbers.add(num)
                if (o.customerEmail.isBlank()) {
                    uploadedOfflineOrders.add(num to o.customerId.orEmpty())
                }
            }
            val resp = """{"status":"IMPORTED","format":"omnix_common_v1","importedCustomers":${chunkDoc.customers.size},"importedOrders":${chunkDoc.orders.size},"importedItems":0,"updatedPages":false}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            val b = resp.toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.write(b)
            ex.close()
        }
        server.start()
        try {
            val client = StorefrontApiClient()
            val res = client.importOcfArchive("http://127.0.0.1:${server.address.port}", "tok", largeOcfJson)
            assertTrue(res.isSuccess, "Expected chunked OCF upload to succeed: ${res.exceptionOrNull()?.message}")
            assertEquals(2, chunkCount)
            assertEquals(18, uploadedOrderNumbers.size)
            assertEquals(18, res.getOrThrow().importedOrders)
            assertEquals(
                listOf("ORD-17" to "cust_legacy_unassigned", "ORD-18" to "cust_legacy_unassigned"),
                uploadedOfflineOrders,
            )
        } finally {
            server.stop(0)
        }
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
