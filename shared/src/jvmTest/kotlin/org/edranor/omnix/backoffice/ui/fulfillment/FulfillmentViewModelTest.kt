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
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FulfillmentViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var viewModel: FulfillmentViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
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
        assertEquals("Lord Sterling", state.inquiries.first().sender_name)
        assertEquals("inq_1001", state.selectedInquiry?.inquiry_id)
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
    fun testMarkReservationSold() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.createReservation(
            inventoryItemId = "item_1",
            itemTitle = "1887 Double Florin",
            sku = "COIN-10001",
            agreedPrice = 120.0,
            postageAmount = 0.0,
            paymentMethod = "BACS",
            holdDurationDays = 7,
            buyerName = "Arthur Pendelton",
            buyerEmail = null,
            buyerPostalAddress = null,
            notes = null,
            sourceInquiryId = null,
        )
        advanceUntilIdle()

        val reservation = repository.getAllReservations().first()
        viewModel.markReservationSold(reservation)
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
            inventoryItemId = "item_1",
            itemTitle = "1887 Double Florin",
            sku = "COIN-10001",
            agreedPrice = 120.0,
            postageAmount = 0.0,
            paymentMethod = "CHEQUE",
            holdDurationDays = 7,
            buyerName = "Arthur Pendelton",
            buyerEmail = null,
            buyerPostalAddress = null,
            notes = null,
            sourceInquiryId = null,
        )
        advanceUntilIdle()

        val reservation = repository.getAllReservations().first()
        viewModel.releaseHold(reservation)
        advanceUntilIdle()

        val updatedRes = repository.getReservation(reservation.reservation_id)
        assertEquals("EXPIRED_RELEASED", updatedRes?.status)

        val listing = repository.getListing("item_1")
        assertEquals("ACTIVE", listing?.listing_status)
        assertTrue(fakeWarehouse.activeItems.contains("item_1"))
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
            inventoryItemId = "item_1",
            itemTitle = "1887 Double Florin",
            sku = "COIN-10001",
            agreedPrice = 115.0,
            postageAmount = 5.0,
            paymentMethod = "CHEQUE",
            holdDurationDays = 14,
            buyerName = "Lord Sterling",
            buyerEmail = "sterling@numis.org",
            buyerPostalAddress = null,
            notes = null,
            sourceInquiryId = "inq_1001",
        )
        advanceUntilIdle()

        // 5. Test filter 'RESERVED' matches CONVERTED_TO_HOLD
        viewModel.setInquiryFilter("RESERVED")
        assertEquals(1, viewModel.uiState.value.filteredInquiries.size)
        assertEquals("inq_1001", viewModel.uiState.value.filteredInquiries.first().inquiry_id)

        // 6. Test filter 'UNREAD' now returns 0
        viewModel.setInquiryFilter("UNREAD")
        assertEquals(0, viewModel.uiState.value.filteredInquiries.size)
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
