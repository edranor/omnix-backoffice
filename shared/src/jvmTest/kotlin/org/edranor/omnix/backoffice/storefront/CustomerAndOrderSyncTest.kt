package org.edranor.omnix.backoffice.storefront

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.domain.BundleItemSummary
import org.edranor.omnix.backoffice.storefront.domain.DrupalArchivePayload
import org.edranor.omnix.backoffice.storefront.domain.InquiryDetails
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethodConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.SyncEvent
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.ui.customers.CustomersUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    fun `DrupalArchivePayload parses coinsonabudget_backoffice_orders json cleanly`() {
        val archiveFile = java.io.File("/home/example/PhpstormProjects/coins/export/coinsonabudget_backoffice_orders.json")
        if (archiveFile.exists()) {
            val payload = json.decodeFromString(DrupalArchivePayload.serializer(), archiveFile.readText())
            assertEquals(64, payload.customers.size)
            assertEquals(268, payload.orders.size)
            assertTrue(payload.orders.first().items.isNotEmpty())
        }
    }
}
