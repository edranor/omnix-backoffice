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

package org.edranor.omnix.backoffice.ui.fulfillment

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FulfillmentViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var fakePrinter: FakeDocumentPrinter
    private lateinit var viewModel: FulfillmentViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        fakePrinter = FakeDocumentPrinter()
        val apiClient = StorefrontApiClient()

        // Seed an inquiry
        repository.saveInquiry(
            inquiryId = "inq_1001",
            inventoryItemId = "item_1",
            sku = "COIN-10001",
            itemTitle = "1887 Double Florin",
            channel = "showcase",
            senderName = "Lord Sterling",
            senderEmail = "sterling@numis.org",
            message = "I would like to acquire this coin via Cheque payment.",
            status = "UNREAD",
            receivedAt = "2026-11-04T10:00:00Z",
        )

        // Seed a listing
        repository.saveListing(
            inventoryItemId = "item_1",
            storefrontListingId = "store_list_1",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            payloadJson = "{}",
        )

        viewModel = FulfillmentViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = fakePrinter,
            scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testInitialLoadAndInquiryDetails() = runTest(testDispatcher) {
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.inquiries.size)
        assertEquals("Lord Sterling", state.inquiries.first().senderName)
        assertEquals("inq_1001", state.selectedInquiry?.inquiryId)
    }

    @Test
    fun testInquiryNotesAndStatusUpdate() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.saveInquiryNotes("inq_1001", "Agreed on £115 + £5 postage.")
        advanceUntilIdle()

        val inq = repository.getInquiry("inq_1001")
        assertNotNull(inq)
        assertEquals("Agreed on £115 + £5 postage.", inq.seller_reply_notes)

        viewModel.updateInquiryStatus("inq_1001", "REPLIED")
        advanceUntilIdle()

        val repliedInq = repository.getInquiry("inq_1001")
        assertEquals("REPLIED", repliedInq?.status)
    }

    @Test
    fun testCreateReservationFromInquiry() = runTest(testDispatcher) {
        advanceUntilIdle()

        val inq = viewModel.uiState.value.inquiries.first()
        viewModel.openReservationDialogForInquiry(inq)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.showHoldDialog)

        viewModel.createReservation(
            CreateReservationRequest(
                inventoryItemId = "item_1",
                itemTitle = "1887 Double Florin",
                sku = "COIN-10001",
                agreedPrice = 115.0,
                postageAmount = 5.0,
                paymentMethod = "CHEQUE",
                holdDurationDays = 14,
                buyerName = "Lord Sterling",
                buyerEmail = "sterling@numis.org",
                buyerPostalAddress = "Sterling Manor, Yorkshire",
                notes = "Cheque incoming",
                sourceInquiryId = "inq_1001",
            ),
        )
        advanceUntilIdle()

        // 1. Reservation is created
        val reservations = repository.getAllReservations()
        assertEquals(1, reservations.size)
        val res = reservations.first()
        assertEquals("PENDING_PAYMENT", res.status)
        assertEquals(115.0, res.agreed_price)
        assertEquals(5.0, res.postage_amount)
        assertEquals("Lord Sterling", res.buyer_name)

        // 2. Listing is marked RESERVED
        val listing = repository.getListing("item_1")
        assertEquals("RESERVED", listing?.listing_status)
        assertTrue(fakeWarehouse.reservedItems.contains("item_1"))

        // 3. Source inquiry marked CONVERTED_TO_HOLD
        val updatedInq = repository.getInquiry("inq_1001")
        assertEquals("CONVERTED_TO_HOLD", updatedInq?.status)
    }

    @Test
    fun testInquiryForReservedItemDisablesReservationAction() = runTest(testDispatcher) {
        // Given an inquiry for coin-13303 which is already reserved
        repository.saveListing(
            inventoryItemId = "item_13303",
            storefrontListingId = "lst_13303",
            sku = "COIN-13303",
            listingStatus = "RESERVED",
            askingPrice = 250.0,
            payloadJson = "{}",
        )
        repository.saveInquiry(
            inquiryId = "inq_13303",
            inventoryItemId = "item_13303",
            sku = "COIN-13303",
            itemTitle = "1887 Double Florin",
            senderName = "Interested Collector",
            senderEmail = "collector@example.com",
            message = "Is coin-13303 available?",
            status = "UNREAD",
            receivedAt = "2026-11-05T08:00:00",
        )
        viewModel.loadData()
        advanceUntilIdle()

        val inq = repository.getInquiry("inq_13303")!!.toDomain()
        viewModel.selectInquiry(inq)
        advanceUntilIdle()

        // 1. isSelectedInquiryReserved must be true
        assertTrue(viewModel.uiState.value.isSelectedInquiryReserved)
        assertTrue(viewModel.checkIsItemReserved(inq))

        // 2. Attempting to open reservation dialog must be blocked
        viewModel.openReservationDialogForInquiry(inq)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.showHoldDialog)
        assertNotNull(viewModel.uiState.value.feedbackMessage)
        assertTrue(viewModel.uiState.value.feedbackMessage!!.contains("already on hold"))
    }

    @Test
    fun testMarkReservationSold() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.createReservation(
            CreateReservationRequest(
                inventoryItemId = "item_1",
                itemTitle = "1887 Double Florin",
                sku = "COIN-10001",
                agreedPrice = 120.0,
                postageAmount = 0.0,
                paymentMethod = "BACS",
                holdDurationDays = 7,
                buyerName = "Arthur Pendelton",
            ),
        )
        advanceUntilIdle()

        val reservation = repository.getAllReservations().first()
        viewModel.markReservationSold(reservation.toDomain())
        advanceUntilIdle()

        val updatedRes = repository.getReservation(reservation.reservation_id)
        assertEquals("PAID_SOLD", updatedRes?.status)

        val listing = repository.getListing("item_1")
        assertEquals("SOLD", listing?.listing_status)
        assertTrue(fakeWarehouse.soldItems.contains("item_1"))
    }

    @Test
    fun testReleaseHoldReturnsItemToActive() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.createReservation(
            CreateReservationRequest(
                inventoryItemId = "item_1",
                itemTitle = "1887 Double Florin",
                sku = "COIN-10001",
                agreedPrice = 120.0,
                postageAmount = 0.0,
                paymentMethod = "CHEQUE",
                holdDurationDays = 7,
                buyerName = "Arthur Pendelton",
            ),
        )
        advanceUntilIdle()

        val reservation = repository.getAllReservations().first()
        viewModel.releaseHold(reservation.toDomain())
        advanceUntilIdle()

        val updatedRes = repository.getReservation(reservation.reservation_id)
        assertEquals("EXPIRED_RELEASED", updatedRes?.status)

        val listing = repository.getListing("item_1")
        assertEquals("ACTIVE", listing?.listing_status)
        assertTrue(fakeWarehouse.activeItems.contains("item_1"))
    }

    @Test
    fun testRefundPaidOrderRelistsOrEndsAndExcludesFromCompletedOrders() = runTest(testDispatcher) {
        advanceUntilIdle()

        // Create and mark an order as paid + dispatched
        viewModel.createReservation(
            CreateReservationRequest(
                inventoryItemId = "item_1",
                itemTitle = "1887 Double Florin",
                sku = "COIN-10001",
                agreedPrice = 120.0,
                postageAmount = 4.50,
                paymentMethod = "BACS",
                holdDurationDays = 7,
                buyerName = "Arthur Pendelton",
                buyerEmail = "arthur@example.com",
            ),
        )
        advanceUntilIdle()
        val res = repository.getAllReservations().first()
        viewModel.markReservationSold(res.toDomain())
        advanceUntilIdle()
        val paidRes = repository.getReservation(res.reservation_id)!!
        viewModel.markOrderDispatched(paidRes.toDomain(), "RM123456GB", "Royal Mail")
        advanceUntilIdle()

        // Refund with relistItems = true
        val dispatchedRes = repository.getReservation(res.reservation_id)!!
        viewModel.refundOrCancelPaidOrder(
            reservation = dispatchedRes.toDomain(),
            reason = "Buyer return",
            relistItems = true,
        )
        advanceUntilIdle()

        val cancelledRes = repository.getReservation(res.reservation_id)!!
        assertEquals("CANCELLED", cancelledRes.status)
        assertEquals(null, cancelledRes.dispatched_at)
        assertEquals(null, cancelledRes.tracking_number)
        assertTrue(cancelledRes.notes?.contains("Buyer return") == true)
        assertEquals("ACTIVE", repository.getListing("item_1")?.listing_status)
        assertTrue(fakeWarehouse.activeItems.contains("item_1"))

        // Verify excluded from completed orders (Sales Reports)
        val completedOrders = org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator(repository)
            .aggregateStorefrontOrders(completedOnly = true, includeArchiveFile = false)
        assertTrue(completedOrders.none { it.orderNumber.contains(res.reservation_id) })

        // Test refund with relistItems = false -> listing becomes ENDED
        repository.saveListing(
            inventoryItemId = "item_2",
            storefrontListingId = "lst_item_2",
            sku = "COIN-10002",
            listingStatus = "SOLD",
            askingPrice = 60.0,
            payloadJson = "{}",
        )
        repository.saveReservation(
            reservationId = "res_paid_2",
            inventoryItemId = "item_2",
            storefrontListingId = "lst_item_2",
            sku = "COIN-10002",
            itemTitle = "1902 Crown",
            buyerName = "Clara Oswald",
            buyerEmail = "clara@example.com",
            buyerPostalAddress = "10 Downing St",
            paymentMethod = "CHEQUE",
            agreedPrice = 60.0,
            postageAmount = 0.0,
            currency = "GBP",
            paymentReference = "ORD-2026-999",
            status = "PAID_SOLD",
            reservedAt = "2026-11-10T10:00:00Z",
            holdExpiresAt = "2026-11-17T10:00:00Z",
            notes = null,
            sourceInquiryId = null,
        )
        viewModel.loadData()
        advanceUntilIdle()

        val res2 = repository.getReservation("res_paid_2")!!
        viewModel.refundOrCancelPaidOrder(
            reservation = res2.toDomain(),
            reason = "Lost in post",
            relistItems = false,
        )
        advanceUntilIdle()

        assertEquals("CANCELLED", repository.getReservation("res_paid_2")?.status)
        assertEquals("ENDED", repository.getListing("item_2")?.listing_status)
    }

    @Test
    fun testCreateManualMultiItemFairOrderPaidAndDispatched() = runTest(testDispatcher) {
        advanceUntilIdle()

        repository.saveListing(
            inventoryItemId = "item_fair_2",
            storefrontListingId = "lst_fair_2",
            sku = "COIN-10099",
            listingStatus = "ACTIVE",
            askingPrice = 45.0,
            payloadJson = "{}",
        )

        viewModel.openManualOrderDialog()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showManualOrderDialog)
        assertTrue(viewModel.uiState.value.manualOrderCandidates.any { it.inventoryItemId == "item_1" })
        assertTrue(viewModel.uiState.value.manualOrderCandidates.any { it.inventoryItemId == "item_fair_2" })

        viewModel.createManualOrder(
            CreateManualOrderRequest(
                items = listOf(
                    ManualOrderLineRequest("item_1", "COIN-10001", "1887 Double Florin", 110.0, "GBP"),
                    ManualOrderLineRequest("item_fair_2", "COIN-10099", "1902 Shilling", 40.0, "GBP"),
                ),
                buyerName = "London Fair Buyer",
                paymentMethod = "OTHER",
                postageAmount = 0.0,
                markPaidImmediately = true,
                markDispatchedImmediately = true,
                notes = "London Coin Fair",
            ),
        )
        advanceUntilIdle()

        assertTrue(!viewModel.uiState.value.showManualOrderDialog)
        val reservations = repository.getAllReservations()
        assertEquals(2, reservations.size)
        assertTrue(reservations.all { it.status == "PAID_SOLD" })
        assertTrue(reservations.all { it.payment_reference?.startsWith("MAN-") == true })
        assertTrue(reservations.all { !it.dispatched_at.isNullOrBlank() })
        assertEquals("SOLD", repository.getListing("item_1")?.listing_status)
        assertEquals("SOLD", repository.getListing("item_fair_2")?.listing_status)
        assertTrue(fakeWarehouse.soldItems.containsAll(listOf("item_1", "item_fair_2")))

        // Grouped into a single multi-item basket order
        val group = viewModel.uiState.value.reservationGroups.first()
        assertTrue(group.isBasketOrder)
        assertEquals(2, group.itemCount)
        assertEquals(150.0, group.itemsSubtotal, 0.001)
        assertTrue(group.isDispatched)
    }

    @Test
    fun testReleaseAllExpiredHoldsOnlyReleasesOverdueHolds() = runTest(testDispatcher) {
        advanceUntilIdle()

        repository.saveListing(
            inventoryItemId = "item_overdue",
            storefrontListingId = "lst_overdue",
            sku = "COIN-OVR-1",
            listingStatus = "RESERVED",
            askingPrice = 30.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "item_future",
            storefrontListingId = "lst_future",
            sku = "COIN-FUT-1",
            listingStatus = "RESERVED",
            askingPrice = 40.0,
            payloadJson = "{}",
        )
        repository.saveReservation(
            reservationId = "res_overdue",
            inventoryItemId = "item_overdue",
            storefrontListingId = "lst_overdue",
            sku = "COIN-OVR-1",
            itemTitle = "Overdue Coin",
            buyerName = "Late Buyer",
            buyerEmail = "late@example.com",
            buyerPostalAddress = null,
            paymentMethod = "CHEQUE",
            agreedPrice = 30.0,
            postageAmount = 0.0,
            currency = "GBP",
            paymentReference = "REF-OVR-1",
            status = "PENDING_PAYMENT",
            reservedAt = "2020-01-01T10:00:00Z",
            holdExpiresAt = "2020-01-15T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )
        repository.saveReservation(
            reservationId = "res_future",
            inventoryItemId = "item_future",
            storefrontListingId = "lst_future",
            sku = "COIN-FUT-1",
            itemTitle = "Future Coin",
            buyerName = "Active Buyer",
            buyerEmail = "active@example.com",
            buyerPostalAddress = null,
            paymentMethod = "BACS",
            agreedPrice = 40.0,
            postageAmount = 0.0,
            currency = "GBP",
            paymentReference = "REF-FUT-1",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-01T10:00:00Z",
            holdExpiresAt = "2099-12-31T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )

        viewModel.loadData()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.expiredHoldsCount)

        viewModel.releaseAllExpiredHolds()
        advanceUntilIdle()

        assertEquals("EXPIRED_RELEASED", repository.getReservation("res_overdue")?.status)
        assertEquals("ACTIVE", repository.getListing("item_overdue")?.listing_status)
        assertEquals("PENDING_PAYMENT", repository.getReservation("res_future")?.status)
        assertEquals("RESERVED", repository.getListing("item_future")?.listing_status)
        assertEquals(0, viewModel.uiState.value.expiredHoldsCount)
    }

    @Test
    fun testRefundMultiItemMirroredOrderRelistsAllItemsAndCancelsMirror() = runTest(testDispatcher) {
        advanceUntilIdle()
        repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL, "https://shop.example.co.uk")
        repository.saveListing(inventoryItemId = "item_m1", storefrontListingId = "lst_m1", sku = "COIN-M1", listingStatus = "SOLD", askingPrice = 50.0, payloadJson = "{}")
        repository.saveListing(inventoryItemId = "item_m2", storefrontListingId = "lst_m2", sku = "COIN-M2", listingStatus = "SOLD", askingPrice = 75.0, payloadJson = "{}")
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_mir_1",
                    orderNumber = "ORD-2026-501",
                    customerId = "cust_1",
                    customerEmail = "buyer@example.com",
                    customerName = "Mirrored Buyer",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 125.0,
                    shippingOptionId = "std",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 5.0,
                    totalAmount = 130.0,
                    currency = "GBP",
                    createdAt = "2026-11-10T10:00:00Z",
                    updatedAt = "2026-11-10T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto("oi_1", "ord_mir_1", "item_m1", "lst_m1", "COIN-M1", "Coin 1", 50.0, "GBP"),
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto("oi_2", "ord_mir_1", "item_m2", "lst_m2", "COIN-M2", "Coin 2", 75.0, "GBP"),
                    ),
                ),
            ),
        )
        viewModel.loadData()
        advanceUntilIdle()

        val mirroredGroup = viewModel.uiState.value.reservationGroups.first { it.orderRef == "ORD-2026-501" }
        assertEquals(2, mirroredGroup.itemCount)

        viewModel.refundOrCancelPaidOrder(mirroredGroup.primaryReservation, "Returned", relistItems = true)
        advanceUntilIdle()

        assertEquals("ACTIVE", repository.getListing("item_m1")?.listing_status)
        assertEquals("ACTIVE", repository.getListing("item_m2")?.listing_status)
        assertEquals("CANCELLED", repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-501" }.status)
    }

    @Test
    fun testReleaseExpiredMirroredHoldUpdatesLocalMirrorAndClearsOverdueCount() = runTest(testDispatcher) {
        advanceUntilIdle()
        repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL, "https://shop.example.co.uk")
        repository.saveListing(inventoryItemId = "item_mh1", storefrontListingId = "lst_mh1", sku = "COIN-MH1", listingStatus = "RESERVED", askingPrice = 35.0, payloadJson = "{}")
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_mir_hold",
                    orderNumber = "ORD-2026-601",
                    customerId = "cust_2",
                    customerEmail = "hold@example.com",
                    customerName = "Mirrored Hold Buyer",
                    status = "AWAITING_INVOICE_PAYMENT",
                    paymentMethod = "INVOICE",
                    subtotalAmount = 35.0,
                    shippingOptionId = "std",
                    shippingLabel = "Royal Mail",
                    shippingAmount = 0.0,
                    totalAmount = 35.0,
                    currency = "GBP",
                    expiresAt = "2020-01-10T23:59:59Z",
                    createdAt = "2020-01-01T10:00:00Z",
                    updatedAt = "2020-01-01T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto("oi_h1", "ord_mir_hold", "item_mh1", "lst_mh1", "COIN-MH1", "Hold Coin", 35.0, "GBP"),
                    ),
                ),
            ),
        )
        viewModel.loadData()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.expiredHoldsCount)

        viewModel.releaseAllExpiredHolds()
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.expiredHoldsCount)
        assertEquals("ACTIVE", repository.getListing("item_mh1")?.listing_status)
        assertEquals("EXPIRED_RELEASED", repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-601" }.status)
    }

    @Test
    fun testCreateManualOrderWithMultipleUnlistedItemsMintsUniqueSkus() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.createManualOrder(
            CreateManualOrderRequest(
                items = listOf(
                    ManualOrderLineRequest("unlisted_1", "", "Unlisted Coin A", 20.0, "GBP"),
                    ManualOrderLineRequest("unlisted_2", "", "Unlisted Coin B", 25.0, "GBP"),
                ),
                buyerName = "Fair Buyer",
                paymentMethod = "OTHER",
                postageAmount = 0.0,
                markPaidImmediately = true,
                markDispatchedImmediately = true,
            ),
        )
        advanceUntilIdle()

        val reservations = repository.getAllReservations()
        assertEquals(2, reservations.size)
        val skus = reservations.map { it.sku }.toSet()
        assertEquals(2, skus.size)
        assertTrue(fakeWarehouse.soldItems.containsAll(listOf("unlisted_1", "unlisted_2")))
    }

    @Test
    fun testInquiryFilteringAndEnquiryFeedbackMessages() = runTest(testDispatcher) {
        advanceUntilIdle()

        // 1. Initial state has inq_1001 (UNREAD)
        assertEquals(1, viewModel.uiState.value.filteredInquiries.size)

        // 2. Save notes -> feedback should be UK English 'Enquiry'
        viewModel.saveInquiryNotes("inq_1001", "Followed up by telephone")
        advanceUntilIdle()
        assertEquals("Enquiry notes saved.", viewModel.uiState.value.feedbackMessage)

        // 3. Update status -> feedback should be UK English 'Enquiry'
        viewModel.updateInquiryStatus("inq_1001", "REPLIED")
        advanceUntilIdle()
        assertEquals("Enquiry status updated to REPLIED.", viewModel.uiState.value.feedbackMessage)

        // 4. Reserve inquiry
        viewModel.createReservation(
            CreateReservationRequest(
                inventoryItemId = "item_1",
                itemTitle = "1887 Double Florin",
                sku = "COIN-10001",
                agreedPrice = 115.0,
                postageAmount = 5.0,
                paymentMethod = "CHEQUE",
                holdDurationDays = 14,
                buyerName = "Lord Sterling",
                buyerEmail = "sterling@numis.org",
                sourceInquiryId = "inq_1001",
            ),
        )
        advanceUntilIdle()

        // 5. Test filter 'RESERVED' matches CONVERTED_TO_HOLD
        viewModel.setInquiryFilter("RESERVED")
        assertEquals(1, viewModel.uiState.value.filteredInquiries.size)
        assertEquals("inq_1001", viewModel.uiState.value.filteredInquiries.first().inquiryId)

        // 6. Test filter 'UNREAD' now returns 0
        viewModel.setInquiryFilter("UNREAD")
        assertEquals(0, viewModel.uiState.value.filteredInquiries.size)
    }

    @Test
    fun testReleasedItemsExcludedFromDefaultCustomerHoldsAndBasketOrdersGrouped() = runTest(testDispatcher) {
        advanceUntilIdle()

        // Default filter must be ACTIVE so released holds are hidden by default while active orders/holds are shown
        assertEquals("ACTIVE", viewModel.uiState.value.reservationFilter)

        // Seed a 3-item basket order sharing paymentReference = "REF-res_basket1"
        val items = listOf(
            Triple("res_basket1", "item_b1", "COIN-20001"),
            Triple("res_basket1_2", "item_b2", "COIN-20002"),
            Triple("res_basket1_3", "item_b3", "COIN-20003"),
        )
        items.forEachIndexed { index, (resId, itemId, sku) ->
            repository.saveListing(
                inventoryItemId = itemId,
                storefrontListingId = "lst_$itemId",
                sku = sku,
                listingStatus = "RESERVED",
                askingPrice = 10.0 * (index + 1),
                payloadJson = "{}",
            )
            repository.saveReservation(
                reservationId = resId,
                inventoryItemId = itemId,
                storefrontListingId = "lst_$itemId",
                sku = sku,
                itemTitle = "Basket Coin ${index + 1}",
                buyerName = "Evelyn Vance",
                buyerEmail = "evelyn@example.com",
                buyerPostalAddress = "10 High Street",
                paymentMethod = "BACS",
                agreedPrice = 10.0 * (index + 1),
                postageAmount = if (index == 0) 2.50 else 0.0,
                currency = "GBP",
                paymentReference = "REF-res_basket1",
                status = "PENDING_PAYMENT",
                reservedAt = "2026-11-06T12:00:00Z",
                holdExpiresAt = "2026-11-13T23:59:59",
                notes = "Basket order",
                sourceInquiryId = null,
            )
        }

        viewModel.loadData()
        advanceUntilIdle()

        // All 3 basket items must be grouped into 1 ReservationOrderGroup
        val activeGroups = viewModel.uiState.value.filteredReservationGroups
        assertEquals(1, activeGroups.size)
        val group = activeGroups.first()
        assertTrue(group.isBasketOrder)
        assertEquals(3, group.itemCount)
        assertEquals(60.0, group.itemsSubtotal, 0.001)
        assertEquals(2.50, group.postageAmount, 0.001)
        assertEquals(62.50, group.totalAmount, 0.001)

        // Releasing the basket hold releases all 3 items and removes them from the default PENDING_PAYMENT filter
        viewModel.releaseHold(group.primaryReservation)
        advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.filteredReservationGroups.size)
        assertEquals(0, viewModel.uiState.value.filteredReservations.size)
        assertTrue(fakeWarehouse.activeItems.containsAll(listOf("item_b1", "item_b2", "item_b3")))

        // Switching filter to EXPIRED_RELEASED shows the released basket group
        viewModel.setReservationFilter("EXPIRED_RELEASED")
        assertEquals(1, viewModel.uiState.value.filteredReservationGroups.size)
        assertEquals(3, viewModel.uiState.value.filteredReservationGroups.first().itemCount)
    }

    @Test
    fun testActiveFilterIncludesBothHoldsAndPaidOrders() = runTest(testDispatcher) {
        advanceUntilIdle()

        // Seed listings first for foreign key constraints
        repository.saveListing(
            inventoryItemId = "item_hold_1",
            storefrontListingId = "store_hold_1",
            sku = "COIN-HOLD-1",
            listingStatus = "RESERVED",
            askingPrice = 50.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "item_paid_1",
            storefrontListingId = "store_paid_1",
            sku = "COIN-PAID-1",
            listingStatus = "SOLD",
            askingPrice = 75.0,
            payloadJson = "{}",
        )

        // 1. Seed a PENDING_PAYMENT hold
        repository.saveReservation(
            reservationId = "res_hold_1",
            inventoryItemId = "item_hold_1",
            storefrontListingId = "store_hold_1",
            sku = "COIN-HOLD-1",
            itemTitle = "Hold Coin",
            buyerName = "Hold Buyer",
            buyerEmail = "buyer@hold.com",
            buyerPostalAddress = "1 Hold St",
            paymentMethod = "CHEQUE",
            agreedPrice = 50.0,
            postageAmount = 2.0,
            currency = "GBP",
            paymentReference = "REF-HOLD-1",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-07T10:00:00Z",
            holdExpiresAt = "2026-11-21T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )

        // 2. Seed a PAID_SOLD order
        repository.saveReservation(
            reservationId = "res_paid_1",
            inventoryItemId = "item_paid_1",
            storefrontListingId = "store_paid_1",
            sku = "COIN-PAID-1",
            itemTitle = "Paid Coin",
            buyerName = "Paid Buyer",
            buyerEmail = "buyer@paid.com",
            buyerPostalAddress = "2 Paid Way",
            paymentMethod = "PAYPAL_INVOICE",
            agreedPrice = 75.0,
            postageAmount = 3.0,
            currency = "GBP",
            paymentReference = "ORD-2026-9999",
            status = "PAID_SOLD",
            reservedAt = "2026-11-07T12:00:00Z",
            holdExpiresAt = "2026-11-21T23:59:59",
            notes = "[Online Payment Confirmed]",
            sourceInquiryId = null,
        )

        viewModel.loadData()
        advanceUntilIdle()

        // Default filter is ACTIVE: both PENDING_PAYMENT and PAID_SOLD are visible
        assertEquals("ACTIVE", viewModel.uiState.value.reservationFilter)
        assertEquals(2, viewModel.uiState.value.filteredReservationGroups.size)
        assertEquals(2, viewModel.uiState.value.filteredReservations.size)

        // PAID_SOLD filter: only the paid order is visible
        viewModel.setReservationFilter("PAID_SOLD")
        assertEquals(1, viewModel.uiState.value.filteredReservationGroups.size)
        assertEquals("res_paid_1", viewModel.uiState.value.filteredReservationGroups.first().primaryReservation.reservationId)

        // PENDING_PAYMENT filter: only the customer hold is visible
        viewModel.setReservationFilter("PENDING_PAYMENT")
        assertEquals(1, viewModel.uiState.value.filteredReservationGroups.size)
        assertEquals("res_hold_1", viewModel.uiState.value.filteredReservationGroups.first().primaryReservation.reservationId)
    }

    @Test
    fun testMarkOrderDispatchedAndUndo() = runTest {
        repository.saveReservation(
            reservationId = "res_paid_test",
            inventoryItemId = "item_paid_test",
            storefrontListingId = "store_paid_test",
            sku = "COIN-TEST-1",
            itemTitle = "Victoria Crown",
            buyerName = "Arthur Pendelton",
            buyerEmail = "arthur@example.com",
            buyerPostalAddress = "10 Down St, London",
            paymentMethod = "PAYPAL_INVOICE",
            agreedPrice = 100.0,
            postageAmount = 4.5,
            currency = "GBP",
            paymentReference = "ORD-2026-1111",
            status = "PAID_SOLD",
            reservedAt = "2026-11-08T10:00:00Z",
            holdExpiresAt = "2026-11-22T23:59:59",
            notes = "Paid via PayPal",
            sourceInquiryId = null,
        )

        viewModel.loadData()
        advanceUntilIdle()

        val reservation = repository.getReservation("res_paid_test")!!
        assertEquals(false, reservation.notes?.contains("[Dispatched") == true)
        assertEquals(1, viewModel.uiState.value.needsDispatchCount)
        assertEquals(1, viewModel.uiState.value.actionableOrdersCount)
        assertEquals(1, viewModel.uiState.value.unreadInquiriesCount)
        assertEquals(2, viewModel.uiState.value.totalActionableCount)

        // 1. Mark as dispatched
        viewModel.markOrderDispatched(
            reservation.toDomain(),
            trackingNumber = "RM123456789GB",
            trackingCarrier = "Royal Mail",
        )
        advanceUntilIdle()

        val dispatched = repository.getReservation("res_paid_test")!!
        assertEquals(true, dispatched.notes?.contains("[Dispatched - Royal Mail: RM123456789GB]") == true)
        assertEquals(true, viewModel.uiState.value.feedbackMessage?.contains("Dispatched") == true)
        assertEquals(0, viewModel.uiState.value.needsDispatchCount)
        assertEquals(0, viewModel.uiState.value.actionableOrdersCount)
        assertEquals(1, viewModel.uiState.value.totalActionableCount)

        // 2. Undo dispatch
        viewModel.undoOrderDispatched(dispatched.toDomain())
        advanceUntilIdle()

        val undone = repository.getReservation("res_paid_test")!!
        assertEquals(false, undone.notes?.contains("[Dispatched") == true)
        assertEquals("Paid via PayPal", undone.notes)
        assertEquals(true, viewModel.uiState.value.feedbackMessage?.contains("Dispatch status undone") == true)
        assertEquals(1, viewModel.uiState.value.needsDispatchCount)
        assertEquals(1, viewModel.uiState.value.actionableOrdersCount)
    }

    @Test
    fun testPrintPickingListResolvesStorageLocation() = runTest(testDispatcher) {
        repository.saveReservation(
            reservationId = "res_pick_1",
            inventoryItemId = "item_1",
            storefrontListingId = "store_list_1",
            sku = "COIN-10001",
            itemTitle = "1887 Double Florin",
            buyerName = "Arthur Pendelton",
            buyerEmail = "arthur@example.com",
            buyerPostalAddress = "221B Baker St, London",
            paymentMethod = "CHEQUE",
            agreedPrice = 120.0,
            postageAmount = 4.5,
            currency = "GBP",
            paymentReference = "ORD-2026-9999",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-08T10:00:00Z",
            holdExpiresAt = "2026-11-22T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )

        viewModel.loadData()
        advanceUntilIdle()

        val res = repository.getReservation("res_pick_1")!!
        viewModel.printPickingList(res.toDomain())
        advanceUntilIdle()

        assertEquals(1, fakePrinter.printedPickingLists.size)
        val slipData = fakePrinter.printedPickingLists[0]
        assertEquals("ORD-2026-9999", slipData.orderRef)
        assertEquals("Arthur Pendelton", slipData.buyerName)
        assertEquals(1, slipData.lineItems.size)
        assertEquals("Vault Box B-14 / Tray 3", slipData.lineItems[0].storageLocation)
    }

    @Test
    fun testPrintBatchPickingListIncludesAllActiveOrders() = runTest(testDispatcher) {
        repository.saveReservation(
            reservationId = "res_batch_1",
            inventoryItemId = "item_1",
            storefrontListingId = "store_list_1",
            sku = "COIN-10001",
            itemTitle = "1887 Double Florin",
            buyerName = "Arthur Pendelton",
            buyerEmail = "arthur@example.com",
            buyerPostalAddress = "221B Baker St, London",
            paymentMethod = "CHEQUE",
            agreedPrice = 120.0,
            postageAmount = 4.5,
            currency = "GBP",
            paymentReference = "ORD-2026-9001",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-08T10:00:00Z",
            holdExpiresAt = "2026-11-22T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )
        repository.saveReservation(
            reservationId = "res_batch_2",
            inventoryItemId = "item_2",
            storefrontListingId = "store_list_2",
            sku = "COIN-10002",
            itemTitle = "1902 Crown",
            buyerName = "Beatrice Potter",
            buyerEmail = "beatrice@example.com",
            buyerPostalAddress = "Hill Top, Near Sawrey",
            paymentMethod = "PAYPAL_INVOICE",
            agreedPrice = 85.0,
            postageAmount = 3.5,
            currency = "GBP",
            paymentReference = "ORD-2026-9002",
            status = "PAID_SOLD",
            reservedAt = "2026-11-08T10:00:00Z",
            holdExpiresAt = "2026-11-22T23:59:59",
            notes = null,
            sourceInquiryId = null,
        )

        viewModel.loadData()
        advanceUntilIdle()

        viewModel.printBatchPickingList()
        advanceUntilIdle()

        assertEquals(1, fakePrinter.printedBatchPickingLists.size)
        val ordersInBatch = fakePrinter.printedBatchPickingLists[0]
        assertEquals(2, ordersInBatch.size)
        assertTrue(ordersInBatch.any { it.orderRef == "ORD-2026-9001" })
        assertTrue(ordersInBatch.any { it.orderRef == "ORD-2026-9002" })
    }

    @Test
    fun testMirroredInvoiceOrderUpdatesImmediatelyOnMarkPaidAndDispatch() = runTest(testDispatcher) {
        advanceUntilIdle()
        // Configure non-loopback Storefront URL (no token so no remote network call is made)
        repository.setSetting(
            org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL,
            "https://shop.example.com",
        )
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_inv_1",
                    orderNumber = "ORD-2026-7777",
                    customerId = "cust_1",
                    customerEmail = "buyer@example.com",
                    customerName = "Jane Collector",
                    status = "PENDING_PAYMENT",
                    paymentMethod = "INVOICE",
                    subtotalAmount = 120.0,
                    shippingOptionId = "uk_sd",
                    shippingLabel = "Special Delivery",
                    shippingAmount = 8.95,
                    totalAmount = 128.95,
                    currency = "GBP",
                    createdAt = "2026-11-28T10:00:00Z",
                    updatedAt = "2026-11-28T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_1",
                            orderId = "ord_inv_1",
                            listingId = "lst_item_1",
                            inventoryItemId = "item_1",
                            sku = "COIN-10001",
                            title = "1887 Double Florin",
                            price = 120.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        viewModel.loadData()
        advanceUntilIdle()

        val initialGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-7777" }
        assertNotNull(initialGroup)
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PENDING_PAYMENT,
            initialGroup.typedStatus,
        )

        // Mark Paid should immediately update the local mirrored order & UI state without waiting for sync
        viewModel.markReservationSold(initialGroup.primaryReservation)
        advanceUntilIdle()

        val paidGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-7777" }
        assertNotNull(paidGroup)
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PAID_SOLD,
            paidGroup.typedStatus,
        )
        assertFalse(paidGroup.isDispatched)
        assertEquals(null, viewModel.uiState.value.dispatchingReservationId)
        assertEquals("PAID", repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-7777" }.status)

        // Dispatch should also immediately update the local mirrored order & UI state
        viewModel.markOrderDispatched(paidGroup.primaryReservation, "RM999999GB", "Royal Mail")
        advanceUntilIdle()

        val dispatchedGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-7777" }
        assertNotNull(dispatchedGroup)
        assertTrue(dispatchedGroup.isDispatched)
        assertEquals("DISPATCHED", repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-7777" }.status)

        // Undo dispatch should immediately revert the local mirrored order back to PAID
        viewModel.undoOrderDispatched(dispatchedGroup.primaryReservation)
        advanceUntilIdle()

        val undoneGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-7777" }
        assertNotNull(undoneGroup)
        assertFalse(undoneGroup.isDispatched)
        assertEquals("PAID", repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-7777" }.status)
    }

    @Test
    fun testAddItemsToMirroredPendingInvoiceOrderPreservesOriginalAndReservesNewItem() = runTest(testDispatcher) {
        advanceUntilIdle()
        repository.setSetting(
            org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL,
            "https://shop.example.com",
        )
        repository.saveListing(
            inventoryItemId = "item_2",
            storefrontListingId = "lst_item_2",
            sku = "COIN-10002",
            listingStatus = "ACTIVE",
            askingPrice = 45.0,
            payloadJson = "{}",
        )
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_inv_add",
                    orderNumber = "ORD-2026-8888",
                    customerId = "cust_1",
                    customerEmail = "buyer@example.com",
                    customerName = "Jane Collector",
                    status = "PENDING_PAYMENT",
                    paymentMethod = "INVOICE",
                    subtotalAmount = 120.0,
                    shippingOptionId = "uk_sd",
                    shippingLabel = "Special Delivery",
                    shippingAmount = 8.95,
                    totalAmount = 128.95,
                    currency = "GBP",
                    createdAt = "2026-11-28T10:00:00Z",
                    updatedAt = "2026-11-28T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_1",
                            orderId = "ord_inv_add",
                            listingId = "lst_item_1",
                            inventoryItemId = "item_1",
                            sku = "COIN-10001",
                            title = "1887 Double Florin",
                            price = 120.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        viewModel.loadData()
        advanceUntilIdle()

        val initialGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-8888" }
        assertNotNull(initialGroup)
        assertEquals(1, initialGroup.itemCount)

        viewModel.openAddItemsToOrderDialog(initialGroup)
        advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.addItemsOrderGroup)
        assertTrue(viewModel.uiState.value.manualOrderCandidates.any { it.inventoryItemId == "item_2" })
        assertFalse(viewModel.uiState.value.manualOrderCandidates.any { it.inventoryItemId == "item_1" })

        viewModel.addItemsToOrder(
            group = initialGroup,
            items = listOf(
                ManualOrderLineRequest(
                    inventoryItemId = "item_2",
                    sku = "COIN-10002",
                    itemTitle = "1902 Crown",
                    agreedPrice = 45.0,
                    currency = "GBP",
                ),
            ),
        )
        advanceUntilIdle()

        assertEquals(null, viewModel.uiState.value.addItemsOrderGroup)
        val updatedGroup = viewModel.uiState.value.reservationGroups.firstOrNull { it.orderRef == "ORD-2026-8888" }
        assertNotNull(updatedGroup)
        assertEquals(2, updatedGroup.itemCount)
        assertEquals(165.0, updatedGroup.itemsSubtotal, 0.001)
        assertEquals(8.95, updatedGroup.postageAmount, 0.001)
        assertEquals(173.95, updatedGroup.totalAmount, 0.001)
        assertEquals("RESERVED", repository.getListing("item_2")?.listing_status)
        assertTrue(fakeWarehouse.reservedItems.contains("item_2"))
        val updatedMirror = repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-8888" }
        assertEquals(2, updatedMirror.items.size)
        assertEquals("lst_item_2", updatedMirror.items.last().listingId)
        assertEquals(173.95, updatedMirror.totalAmount, 0.001)

        // Updating postage and releasing a single item should keep the mirrored order in sync
        viewModel.updateReservationPostage(updatedGroup.primaryReservation, 12.0)
        advanceUntilIdle()
        val afterPostageMirror = repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-8888" }
        assertEquals(12.0, afterPostageMirror.shippingAmount, 0.001)
        assertEquals(177.0, afterPostageMirror.totalAmount, 0.001)

        val addedReservation = viewModel.uiState.value.reservationGroups
            .first { it.orderRef == "ORD-2026-8888" }
            .items
            .first { it.inventoryItemId == "item_2" }
        viewModel.releaseSingleItemHold(addedReservation)
        advanceUntilIdle()
        val afterReleaseMirror = repository.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-8888" }
        assertEquals(1, afterReleaseMirror.items.size)
        assertEquals(120.0, afterReleaseMirror.subtotalAmount, 0.001)
        assertEquals(132.0, afterReleaseMirror.totalAmount, 0.001)
    }

    @Test
    fun testAddItemsToNumericIdMirroredOrderDoesNotCollideWithAdjacentOrder() = runTest(testDispatcher) {
        advanceUntilIdle()
        repository.setSetting(
            org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL,
            "https://shop.example.com",
        )
        repository.saveListing(
            inventoryItemId = "item_3",
            storefrontListingId = "lst_item_3",
            sku = "COIN-10003",
            listingStatus = "ACTIVE",
            askingPrice = 60.0,
            payloadJson = "{}",
        )
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_1",
                    orderNumber = "ORD-2026-0001",
                    customerId = "cust_1",
                    customerEmail = "buyer1@example.com",
                    customerName = "Alice",
                    status = "PENDING_PAYMENT",
                    paymentMethod = "INVOICE",
                    subtotalAmount = 100.0,
                    shippingOptionId = "uk_sd",
                    shippingLabel = "Special Delivery",
                    shippingAmount = 5.0,
                    totalAmount = 105.0,
                    currency = "GBP",
                    createdAt = "2026-11-28T10:00:00Z",
                    updatedAt = "2026-11-28T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_1",
                            orderId = "ord_1",
                            listingId = "lst_1",
                            inventoryItemId = "item_1",
                            sku = "COIN-10001",
                            title = "First Coin",
                            price = 100.0,
                            currency = "GBP",
                        ),
                    ),
                ),
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_2",
                    orderNumber = "ORD-2026-0002",
                    customerId = "cust_2",
                    customerEmail = "buyer2@example.com",
                    customerName = "Bob",
                    status = "PENDING_PAYMENT",
                    paymentMethod = "INVOICE",
                    subtotalAmount = 80.0,
                    shippingOptionId = "uk_sd",
                    shippingLabel = "Special Delivery",
                    shippingAmount = 5.0,
                    totalAmount = 85.0,
                    currency = "GBP",
                    createdAt = "2026-11-28T10:05:00Z",
                    updatedAt = "2026-11-28T10:05:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_2",
                            orderId = "ord_2",
                            listingId = "lst_2",
                            inventoryItemId = "item_2",
                            sku = "COIN-10002",
                            title = "Second Coin",
                            price = 80.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        viewModel.loadData()
        advanceUntilIdle()

        val ord1 = viewModel.uiState.value.reservationGroups.first { it.orderRef == "ORD-2026-0001" }
        viewModel.addItemsToOrder(
            group = ord1,
            items = listOf(
                ManualOrderLineRequest(
                    inventoryItemId = "item_3",
                    sku = "COIN-10003",
                    itemTitle = "Third Coin",
                    agreedPrice = 60.0,
                    currency = "GBP",
                ),
            ),
        )
        advanceUntilIdle()

        val updatedOrd1 = viewModel.uiState.value.reservationGroups.first { it.orderRef == "ORD-2026-0001" }
        val untouchedOrd2 = viewModel.uiState.value.reservationGroups.first { it.orderRef == "ORD-2026-0002" }
        assertEquals(2, updatedOrd1.itemCount)
        assertEquals(1, untouchedOrd2.itemCount)
        assertTrue(updatedOrd1.items.none { it.reservationId == "res_ord_2" })
        assertEquals("res_ord_1_2", updatedOrd1.items.first { it.inventoryItemId == "item_3" }.reservationId)

        // Newly reserved item_3 must be excluded from candidates when opening Add Items on another order
        viewModel.openAddItemsToOrderDialog(untouchedOrd2)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.manualOrderCandidates.any { it.inventoryItemId == "item_3" })
    }

    private class FakeDocumentPrinter : DocumentPrinter {
        val printedPickingLists = mutableListOf<OrderSlipData>()
        val printedBatchPickingLists = mutableListOf<List<OrderSlipData>>()

        override suspend fun printOrderSlipHtml(html: String): Boolean = true
        override suspend fun generateOrderSlipPdf(orderData: OrderSlipData, outputPath: String?): Boolean = true
        override suspend fun printPickingListPdf(
            orderData: OrderSlipData,
            printerName: String?,
            directPrint: Boolean,
            outputPath: String?,
        ): Boolean {
            printedPickingLists.add(orderData)
            return true
        }
        override suspend fun printBatchPickingListPdf(
            orders: List<OrderSlipData>,
            printerName: String?,
            directPrint: Boolean,
            outputPath: String?,
        ): Boolean {
            printedBatchPickingLists.add(orders)
            return true
        }
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val reservedItems = mutableSetOf<String>()
        val soldItems = mutableSetOf<String>()
        val activeItems = mutableSetOf<String>()

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary {
            return WarehouseItemSummary(
                inventoryItemId = inventoryItemId,
                title = "1887 Double Florin",
                askingPrice = 120.0,
                storageLocation = "Vault Box B-14 / Tray 3",
            )
        }
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean {
            soldItems.add(inventoryItemId)
            return true
        }
        override suspend fun markItemReserved(inventoryItemId: String): Boolean {
            reservedItems.add(inventoryItemId)
            return true
        }
        override suspend fun markItemActive(inventoryItemId: String): Boolean {
            activeItems.add(inventoryItemId)
            return true
        }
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
