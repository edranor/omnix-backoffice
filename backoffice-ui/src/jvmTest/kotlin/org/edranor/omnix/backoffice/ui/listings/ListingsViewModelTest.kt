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

package org.edranor.omnix.backoffice.ui.listings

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
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import org.edranor.omnix.backoffice.warehouse.validationIssues
import org.junit.After
import org.junit.Before
import org.junit.Test
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.utils.io.toByteArray
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ListingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var viewModel: ListingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        val apiClient = StorefrontApiClient()

        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_val_1",
                categoryCode = "COIN",
                title = "1887 Double Florin",
                status = "FOR_SALE_INVALID",
                askingPrice = 120.0,
                images = listOf(WarehouseImageInfo(hash = "hash_val_1", isPrimary = true)),
            )
        )

        viewModel = ListingsViewModel(repository, fakeWarehouse, apiClient, ioDispatcher = testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testPublishExceptionItemAssignsSkuAndSavesListing() = runTest(testDispatcher) {
        advanceUntilIdle()

        val item = viewModel.uiState.value.exceptionItems.first()
        viewModel.retryPublish(item)
        advanceUntilIdle()

        val saved = repository.getListing("item_val_1")
        assertNotNull(saved)
        assertEquals("COIN-10001", saved.sku)
        assertEquals("ACTIVE", saved.listing_status)
        assertEquals(120.0, saved.asking_price)
        assertEquals("COIN-10001", fakeWarehouse.trackedSkus["item_val_1"])
        assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["item_val_1"])
    }

    @Test
    fun testTabSwitchingAndSelection() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertEquals(ListingsTab.ACTIVE_HISTORICAL, viewModel.uiState.value.currentTab)
        viewModel.setTab(ListingsTab.EXCEPTIONS)
        assertEquals(ListingsTab.EXCEPTIONS, viewModel.uiState.value.currentTab)

        viewModel.toggleItemSelection("item_val_1")
        assertTrue(viewModel.uiState.value.selectedItemIds.contains("item_val_1"))

        viewModel.clearSelection()
        assertTrue(viewModel.uiState.value.selectedItemIds.isEmpty())
    }

    @Test
    fun testExceptionItemWithHistoricalEndedListingAppearsInExceptions() = runTest(testDispatcher) {
        // Given an item that was previously listed but is now ENDED in Backoffice repository
        repository.saveListing(
            inventoryItemId = "item_ended_val",
            storefrontListingId = "lst_ended",
            sku = "COIN-9999",
            targetChannel = "EBAY",
            listingStatus = "ENDED",
            askingPrice = 0.0,
            payloadJson = "{}",
        )
        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_ended_val",
                categoryCode = "COIN",
                title = "Ended Sovereign",
                status = "FOR_SALE_INVALID",
                askingPrice = 0.0,
                storefrontStatus = "ENDED",
            )
        )
        viewModel.loadData()
        advanceUntilIdle()

        // It must appear in exceptionItems, not filtered out!
        val exceptions = viewModel.uiState.value.exceptionItems
        assertTrue(exceptions.any { it.inventoryItemId == "item_ended_val" })
    }

    @Test
    fun testItemWithMissingImagesAppearsInExceptionsAndExcludedFromActiveListings() = runTest(testDispatcher) {
        // Given an item in repository marked ACTIVE, but lacking images in warehouse
        repository.saveListing(
            inventoryItemId = "item_no_img",
            storefrontListingId = "lst_no_img",
            sku = "COIN-8888",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 45.0,
            payloadJson = "{}",
        )
        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_no_img",
                categoryCode = "COIN",
                title = "Coin Without Photo",
                status = "FOR_SALE_INVALID",
                askingPrice = 45.0,
                storefrontStatus = "ERROR",
                images = emptyList(),
            )
        )
        viewModel.loadData()
        advanceUntilIdle()

        // 1. Must appear in Exceptions tab
        val exceptions = viewModel.uiState.value.exceptionItems
        val exc = exceptions.find { it.inventoryItemId == "item_no_img" }
        assertNotNull(exc)
        assertTrue(exc.validationIssues().contains("Missing Image(s)"))

        // 2. Must NOT appear in Active Listings tab
        val active = viewModel.uiState.value.activeListings
        assertFalse(active.any { it.inventoryItemId == "item_no_img" })
    }

    @Test
    fun testSoldTabAlwaysVisibleAndConfigurableArchiveWindow() = runTest(testDispatcher) {
        advanceUntilIdle()

        // 1. Defaults
        assertEquals(ListingsTab.ACTIVE, viewModel.uiState.value.currentTab)
        assertTrue(viewModel.uiState.value.showSoldTab)
        assertEquals("90", viewModel.uiState.value.archiveWindow)

        // 2. Add an ACTIVE listing and a SOLD listing
        repository.saveListing(
            inventoryItemId = "item_active_1",
            storefrontListingId = "lst_act_1",
            sku = "COIN-2001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 50.0,
            payloadJson = "{}",
            lastSyncedAt = "2026-11-10T10:00:00",
        )
        repository.saveListing(
            inventoryItemId = "item_sold_recent",
            storefrontListingId = "lst_sold_1",
            sku = "COIN-2002",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 75.0,
            payloadJson = "{}",
            lastSyncedAt = "2026-11-10T10:00:00",
        )
        repository.saveListing(
            inventoryItemId = "item_sold_old",
            storefrontListingId = "lst_sold_2",
            sku = "COIN-2003",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 120.0,
            payloadJson = "{}",
            lastSyncedAt = "2025-01-01T10:00:00",
        )

        viewModel.loadData()
        advanceUntilIdle()

        // Active listings should only include active items
        val activeIds = viewModel.uiState.value.activeListings.map { it.inventoryItemId }
        assertTrue(activeIds.contains("item_active_1"))
        assertFalse(activeIds.contains("item_sold_recent"))
        assertFalse(activeIds.contains("item_sold_old"))

        // Sold archive listings (default 90 days) should include recent sold, but exclude old sold
        val soldIds = viewModel.uiState.value.soldArchiveListings.map { it.inventoryItemId }
        assertTrue(soldIds.contains("item_sold_recent"))
        assertFalse(soldIds.contains("item_sold_old"))

        // Switch to SOLD_ARCHIVE tab
        viewModel.setTab(ListingsTab.SOLD_ARCHIVE)
        assertEquals(ListingsTab.SOLD_ARCHIVE, viewModel.uiState.value.currentTab)
        assertEquals("ALL", viewModel.uiState.value.statusFilter)

        // Setting archive window to ALL includes old sold listings
        viewModel.setArchiveWindow("ALL")
        advanceUntilIdle()
        assertEquals("ALL", viewModel.uiState.value.archiveWindow)
        val allSoldIds = viewModel.uiState.value.soldArchiveListings.map { it.inventoryItemId }
        assertTrue(allSoldIds.contains("item_sold_recent"))
        assertTrue(allSoldIds.contains("item_sold_old"))
    }

    @Test
    fun testDismissToOwnedSetsStatusAndNote() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.dismissToOwned("item_val_1")
        advanceUntilIdle()

        assertEquals("OWNED", fakeWarehouse.itemStatuses["item_val_1"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.first == "item_val_1" && it.second.contains("Validation exception dismissed") })
    }

    @Test
    fun testRetryPublishWithPriceResolvesValidationException() = runTest(testDispatcher) {
        val zeroItem = WarehouseItemSummary(
            inventoryItemId = "item_zero_val",
            categoryCode = "COIN",
            title = "1920 Penny",
            status = "FOR_SALE_INVALID",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_zero_val", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(zeroItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.retryPublish(zeroItem, newPrice = 15.0)
        advanceUntilIdle()

        val saved = repository.getListing("item_zero_val")
        assertNotNull(saved)
        assertEquals(15.0, saved.asking_price)
        assertEquals("ACTIVE", saved.listing_status)
        assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["item_zero_val"])
    }

    @Test
    fun testPublishItemDefaultsToItemTargetChannel() = runTest(testDispatcher) {
        val item = WarehouseItemSummary(
            inventoryItemId = "item_1",
            categoryCode = "COIN",
            title = "1887 Double Florin",
            status = "FOR_SALE_INVALID",
            targetChannel = "DIRECT",
            askingPrice = 120.0,
            images = listOf(WarehouseImageInfo(hash = "hash_1", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(item)
        viewModel.publishItem(item)
        advanceUntilIdle()

        val saved = repository.getListing("item_1")
        assertNotNull(saved)
        assertEquals("direct", saved.target_channel.lowercase())
    }

    @Test
    fun testBulkPublishWithCountryDefault() = runTest(testDispatcher) {
        val itemUk = WarehouseItemSummary(
            inventoryItemId = "item_uk",
            categoryCode = "COIN",
            title = "1902 Sovereign",
            status = "FOR_SALE_INVALID",
            targetChannel = "DIRECT",
            askingPrice = 450.0,
            images = listOf(WarehouseImageInfo(hash = "hash_uk", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(itemUk)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.toggleItemSelection("item_uk")
        viewModel.bulkPublish()
        advanceUntilIdle()

        val saved = repository.getListing("item_uk")
        assertNotNull(saved)
        assertEquals("direct", saved.target_channel.lowercase())
    }

    @Test
    fun testBulkPublishSkipsZeroPriceItemsByDefault() = runTest(testDispatcher) {
        val zeroPriceItem = WarehouseItemSummary(
            inventoryItemId = "item_zero",
            categoryCode = "COIN",
            title = "1980 Italy 10 Lire",
            status = "FOR_SALE_INVALID",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_zero", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(zeroPriceItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.toggleItemSelection("item_zero")
        viewModel.bulkPublish(skipZeroPrice = true)
        advanceUntilIdle()

        // Should NOT have published because price is 0.0 and skipZeroPrice = true
        val saved = repository.getListing("item_zero")
        assertNull(saved)
    }

    @Test
    fun testBulkPublishAllowsZeroPriceWhenExplicitlyRequested() = runTest(testDispatcher) {
        repository.setSetting("allow_zero_price_items", "true")
        val zeroPriceItem = WarehouseItemSummary(
            inventoryItemId = "item_zero_override",
            categoryCode = "COIN",
            title = "1980 Italy 10 Lire Override",
            status = "FOR_SALE_INVALID",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_zero_ov", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(zeroPriceItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.toggleItemSelection("item_zero_override")
        viewModel.bulkPublish(skipZeroPrice = false)
        advanceUntilIdle()

        // Should be published when skipZeroPrice is explicitly false and setting is enabled
        val saved = repository.getListing("item_zero_override")
        assertNotNull(saved)
        assertEquals(0.0, saved.asking_price)
    }

    @Test
    fun testPublishZeroPriceItemWithoutFlagTransitionsToForSaleValidation() = runTest(testDispatcher) {
        repository.setSetting("allow_zero_price_items", "false")
        val zeroPriceItem = WarehouseItemSummary(
            inventoryItemId = "item_val_test",
            categoryCode = "COIN",
            title = "1970 Coin Free",
            status = "FOR_SALE",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_val_test", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(zeroPriceItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.publishItem(zeroPriceItem)
        advanceUntilIdle()

        // Listing must NOT be saved as active
        assertNull(repository.getListing("item_val_test"))
        // Inventory status in warehouse must transition to FOR_SALE_INVALID
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["item_val_test"])
    }

    @Test
    fun testPublishZeroPriceItemWithFlagPermitted() = runTest(testDispatcher) {
        repository.setSetting("allow_zero_price_items", "true")
        val zeroPriceItem = WarehouseItemSummary(
            inventoryItemId = "item_permitted",
            categoryCode = "COIN",
            title = "1970 Coin Permitted Free",
            status = "FOR_SALE",
            askingPrice = 0.0,
            images = listOf(WarehouseImageInfo(hash = "hash_perm", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(zeroPriceItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.publishItem(zeroPriceItem)
        advanceUntilIdle()

        // Listing must be saved as active when flag is enabled
        val saved = repository.getListing("item_permitted")
        assertNotNull(saved)
        assertEquals(0.0, saved.asking_price)
    }

    @Test
    fun testPublishItemWithoutImagesTransitionsToForSaleValidation() = runTest(testDispatcher) {
        val noImageItem = WarehouseItemSummary(
            inventoryItemId = "item_no_img",
            categoryCode = "COIN",
            title = "1920 Penny No Photo",
            status = "FOR_SALE",
            askingPrice = 25.0,
            images = emptyList(),
        )
        fakeWarehouse.itemsForSale.add(noImageItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.publishItem(noImageItem)
        advanceUntilIdle()

        assertNull(repository.getListing("item_no_img"))
        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["item_no_img"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.first == "item_no_img" && it.second.contains("no images attached") })
    }

    @Test
    fun testFormatItemDescriptionPlacesGradeAfterYear() {
        // Coin with year present in title, additional text, and grade -> <country> <year> <face value>
        val coinDesc = formatItemDescription("Great Britain 1/- 1817", "George III", 1817L, "EF")
        assertEquals("Great Britain 1817 1/- [George III] Grade:EF", coinDesc)

        // Coin where title already had suffix " - George III"
        val coinDescSuffix = formatItemDescription("Great Britain 1/- 1817 - George III", "George III", 1817L, "EF")
        assertEquals("Great Britain 1817 1/- [George III] Grade:EF", coinDescSuffix)

        // Without additional text, only grade
        val noAddTextDesc = formatItemDescription("South Korea 500 Won 1996", null, 1996L, "BU")
        assertEquals("South Korea 1996 500 Won Grade:BU", noAddTextDesc)

        // Stamp with year, additional text, and grade
        val stampDesc = formatItemDescription("Great Britain 1d 1840 Penny Black", "Penny Black", 1840L, "MNH")
        assertEquals("Great Britain 1840 1d [Penny Black] Grade:MNH", stampDesc)

        // Card with year, additional text, and grade
        val cardDesc = formatItemDescription("John Player Film Stars 1938 #12 Clark Gable", "Clark Gable", 1938L, "VG")
        assertEquals("John Player Film Stars 1938 [Clark Gable] Grade:VG #12", cardDesc)

        // Without year in title
        val noYearDesc = formatItemDescription("Victorian Commemorative Card", "Queen Victoria", null, "EX")
        assertEquals("Victorian Commemorative Card [Queen Victoria] Grade:EX", noYearDesc)

        // Without grade
        val noGradeDesc = formatItemDescription("France 5 Francs 1873", "Napoleon III", 1873L, null)
        assertEquals("France 1873 5 Francs [Napoleon III]", noGradeDesc)

        // Without grade and without additional text
        val plainDesc = formatItemDescription("France 5 Francs 1873", null, 1873L, null)
        assertEquals("France 1873 5 Francs", plainDesc)
    }

    @Test
    fun testActiveListingsItemDescriptionsDerived() = runTest(testDispatcher) {
        val summary = WarehouseItemSummary(
            inventoryItemId = "item_coin_desc",
            categoryCode = "COIN",
            title = "Great Britain 1/- 1817",
            issueYear = 1817L,
            conditionCode = "EF",
            additionalText = "George III",
            status = "FOR_SALE",
        )
        fakeWarehouse.itemsForSale.add(summary)
        repository.saveListing(
            inventoryItemId = "item_coin_desc",
            storefrontListingId = "lst_desc",
            sku = "COIN-20001",
            listingStatus = "ACTIVE",
            askingPrice = 65.0,
            payloadJson = "{}",
        )
        viewModel.loadData()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("Great Britain 1817 1/- [George III] Grade:EF", state.itemDescriptions["item_coin_desc"])
    }

    @Test
    fun testUnreserveItemRestoresActiveStatusAndReleasesHold() = runTest(testDispatcher) {
        // Given an active listing
        repository.saveListing(
            inventoryItemId = "item_res_test",
            storefrontListingId = "lst_res_test",
            sku = "COIN-50001",
            listingStatus = "ACTIVE",
            askingPrice = 100.0,
            payloadJson = "{}",
        )
        fakeWarehouse.itemsForSale.add(
            WarehouseItemSummary(
                inventoryItemId = "item_res_test",
                categoryCode = "COIN",
                title = "1887 Double Florin",
                status = "FOR_SALE",
                askingPrice = 100.0,
            )
        )
        viewModel.loadData()
        advanceUntilIdle()

        // 1. Reserve the item
        viewModel.markReserved("item_res_test")
        advanceUntilIdle()

        assertEquals("RESERVED", repository.getListing("item_res_test")?.listing_status)
        assertEquals("RESERVED", fakeWarehouse.itemStatuses["item_res_test"])

        // Also add an active reservation in repository to ensure it gets released
        repository.saveReservation(
            reservationId = "res_test_1",
            inventoryItemId = "item_res_test",
            storefrontListingId = "lst_res_test",
            sku = "COIN-50001",
            itemTitle = "1887 Double Florin",
            buyerName = "Collector",
            buyerEmail = null,
            buyerPostalAddress = null,
            paymentMethod = "CHEQUE",
            agreedPrice = 100.0,
            postageAmount = 0.0,
            currency = "GBP",
            paymentReference = "REF-res_test_1",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-05T08:00:00",
            holdExpiresAt = "2026-11-19T08:00:00",
            notes = "Pending payment",
        )

        // 2. Unreserve the item
        viewModel.unreserveItem("item_res_test")
        advanceUntilIdle()

        // Listing and warehouse must be restored to ACTIVE / FOR_SALE
        assertEquals("ACTIVE", repository.getListing("item_res_test")?.listing_status)
        assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["item_res_test"])

        // Reservation must be released
        val res = repository.getReservation("res_test_1")
        assertEquals("EXPIRED_RELEASED", res?.status)
        assertTrue(res?.notes?.contains("Hold Released from Listings") == true)
        assertTrue(fakeWarehouse.provenanceNotes.any { it.first == "item_res_test" && it.second.contains("Restored to Active") })
    }

    @Test
    fun testPublishNormalizesLegacyNonDirectItemChannelsToDirect() = runTest(testDispatcher) {
        val legacyColnectItem = WarehouseItemSummary(
            inventoryItemId = "item_legacy_colnect",
            categoryCode = "COIN",
            title = "1940 Farthing",
            status = "FOR_SALE",
            targetChannel = "COLNECT",
            askingPrice = 0.85,
            images = listOf(WarehouseImageInfo(hash = "hash_farthing", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(legacyColnectItem)
        viewModel.loadData()
        advanceUntilIdle()

        viewModel.publishItem(legacyColnectItem)
        advanceUntilIdle()

        val saved = repository.getListing("item_legacy_colnect")
        assertNotNull(saved)
        assertEquals("DIRECT", saved.target_channel)
    }

    @Test
    fun testApplyValidationFixesUpdatesOmnixAndPublishesWhenRequested() = runTest(testDispatcher) {
        val invalidItem = WarehouseItemSummary(
            inventoryItemId = "item_missing_country",
            categoryCode = "COIN",
            title = "Mixed Coin Lot",
            countryName = "Unknown Country",
            issueYear = null,
            faceValue = "Various",
            status = "FOR_SALE_INVALID",
            askingPrice = 0.0,
            details = mapOf("Drupal NID" to "1001"),
            images = listOf(WarehouseImageInfo(hash = "hash_lot_1", isPrimary = true)),
        )
        fakeWarehouse.itemsForSale.add(invalidItem)
        viewModel.loadData()
        advanceUntilIdle()

        val fix = WarehouseValidationFix(
            inventoryItemId = "item_missing_country",
            countryName = "Various",
            issueYear = 1960L,
            askingPrice = 25.0,
        )
        viewModel.applyValidationFixes(
            item = invalidItem,
            fix = fix,
            publishAfterFix = true,
        )
        advanceUntilIdle()

        val updatedWhItem = fakeWarehouse.getItemById("item_missing_country")
        assertNotNull(updatedWhItem)
        assertEquals("Various", updatedWhItem.countryName)
        assertEquals(1960L, updatedWhItem.issueYear)
        assertEquals(25.0, updatedWhItem.askingPrice)

        val savedListing = repository.getListing("item_missing_country")
        assertNotNull(savedListing)
        assertEquals("ACTIVE", savedListing.listing_status)
        assertEquals(25.0, savedListing.asking_price)
    }

    @Test
    fun testRelistItemRestoresItemToActiveStatusAndLogsEvent() = runTest(testDispatcher) {
        repository.saveListing(
            inventoryItemId = "item_sold_1",
            storefrontListingId = "lst_sold_1",
            sku = "COIN-20001",
            listingStatus = "SOLD",
            askingPrice = 75.0,
            payloadJson = "{}",
        )
        fakeWarehouse.itemStatuses["item_sold_1"] = "SOLD"

        viewModel.relistItem("item_sold_1")
        advanceUntilIdle()

        val updated = repository.getListing("item_sold_1")
        assertNotNull(updated)
        assertEquals("ACTIVE", updated.listing_status)
        assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["item_sold_1"])

        val recentEvents = repository.getRecentSyncEvents(10L)
        val relistEvent = recentEvents.find { it.inventory_item_id == "item_sold_1" }
        assertNotNull(relistEvent)
        assertEquals("ITEM_RELISTED", relistEvent.event_type)
    }

    @Test
    fun testMarkSoldPersistsAskingPriceAndUpdatesStatusMessage() = runTest(testDispatcher) {
        repository.saveListing(
            inventoryItemId = "item_sell_test",
            storefrontListingId = "lst_sell_1",
            sku = "COIN-20002",
            listingStatus = "ACTIVE",
            askingPrice = null,
            payloadJson = "{}",
        )
        fakeWarehouse.itemStatuses["item_sell_test"] = "FOR_SALE"

        viewModel.markSold("item_sell_test", 45.0)
        advanceUntilIdle()

        val updated = repository.getListing("item_sell_test")
        assertNotNull(updated)
        assertEquals("SOLD", updated.listing_status)
        assertEquals(45.0, updated.asking_price)
        assertEquals("Marked COIN-20002 as SOLD (£45.00).", viewModel.uiState.value.statusMessage)
    }

    @Test
    fun testPublishItemUploadsMissingImagesBeforeStorefrontPublish() = runTest(testDispatcher) {
        val sfPort = ServerSocket(0).use { it.localPort }
        val callSequence = java.util.Collections.synchronizedList(mutableListOf<String>())

        val fakeStorefront = embeddedServer(CIO, port = sfPort, host = "127.0.0.1") {
            routing {
                post("/api/v1/images/check") {
                    callSequence += "check_images"
                    call.respondText(
                        """{"missing":["hash_val_1"]}""",
                        ContentType.Application.Json,
                        HttpStatusCode.OK,
                    )
                }
                post("/api/v1/images") {
                    val hash = call.request.headers["X-Image-Hash"].orEmpty()
                    call.receiveChannel().toByteArray()
                    callSequence += "upload_image:$hash"
                    call.respondText("""{"status":"ok"}""", ContentType.Application.Json, HttpStatusCode.Created)
                }
                post("/api/v1/listings") {
                    callSequence += "publish_listing"
                    call.respondText(
                        """{"storefrontListingId":"lst_ui_pub_1","inventoryItemId":"item_val_1","sku":"COIN-10001","status":"ACTIVE","showcaseUrl":"https://shop.example/p/COIN-10001"}""",
                        ContentType.Application.Json,
                        HttpStatusCode.Created,
                    )
                }
            }
        }.start(wait = false)

        try {
            repository.setSetting("storefront_url", "http://127.0.0.1:$sfPort")
            repository.setSetting("storefront_token", "ui-test-token")
            fakeWarehouse.imageBytes["hash_val_1"] = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

            advanceUntilIdle()
            val item = viewModel.uiState.value.exceptionItems.first { it.inventoryItemId == "item_val_1" }
            viewModel.publishItem(item)

            val deadline = System.currentTimeMillis() + 3_000L
            while ((repository.getListing("item_val_1") == null || viewModel.uiState.value.isLoading) &&
                System.currentTimeMillis() < deadline
            ) {
                advanceUntilIdle()
                Thread.sleep(15L)
            }
            advanceUntilIdle()

            assertEquals(
                listOf("check_images", "upload_image:hash_val_1", "publish_listing"),
                callSequence.toList(),
            )
            val saved = repository.getListing("item_val_1")
            assertNotNull(saved)
            assertEquals("lst_ui_pub_1", saved.storefront_listing_id)
            assertEquals("ACTIVE", saved.listing_status)
        } finally {
            fakeStorefront.stop(100, 200)
        }
    }

    @Test
    fun testOpenItemInOmnixUpdatesStatusOnSuccessAndFailure() = runTest(testDispatcher) {
        val mockOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        mockOmnix.createContext("/api/open-item") { exchange ->
            val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val (code, resp) = if (body.contains("inv_found")) {
                200 to """{"success":true,"inventoryItemId":"inv_found","title":"1901 Penny"}"""
            } else {
                404 to """{"success":false,"error":"Item not found in the active Omnix database"}"""
            }
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockOmnix.start()
        try {
            repository.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT,
                mockOmnix.address.port.toString(),
            )
            viewModel.openItemInOmnix(inventoryItemId = "inv_found", sku = "COIN-10001")
            val successDeadline = System.currentTimeMillis() + 3_000L
            while (viewModel.uiState.value.statusMessage == null && System.currentTimeMillis() < successDeadline) {
                advanceUntilIdle()
                Thread.sleep(15L)
            }
            advanceUntilIdle()
            assertEquals("Opened \"1901 Penny\" in Omnix Desktop.", viewModel.uiState.value.statusMessage)
            assertNull(viewModel.uiState.value.errorMessage)

            viewModel.dismissStatusMessage()
            viewModel.openItemInOmnix(inventoryItemId = "inv_missing")
            val failureDeadline = System.currentTimeMillis() + 3_000L
            while (viewModel.uiState.value.statusMessage == null && System.currentTimeMillis() < failureDeadline) {
                advanceUntilIdle()
                Thread.sleep(15L)
            }
            advanceUntilIdle()
            assertEquals("Item not found in the active Omnix database", viewModel.uiState.value.statusMessage)
            assertEquals("Item not found in the active Omnix database", viewModel.uiState.value.errorMessage)
        } finally {
            mockOmnix.stop(0)
        }
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val itemsForSale = mutableListOf<WarehouseItemSummary>()
        val trackedSkus = mutableMapOf<String, String>()
        val itemStatuses = mutableMapOf<String, String>()
        val provenanceNotes = mutableListOf<Pair<String, String>>()
        val imageBytes = mutableMapOf<String, ByteArray>()

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? =
            itemsForSale.find { it.inventoryItemId == inventoryItemId }
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = itemsForSale
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = imageBytes[hash]
        override suspend fun applyValidationFixes(fix: WarehouseValidationFix): Boolean {
            val idx = itemsForSale.indexOfFirst { it.inventoryItemId == fix.inventoryItemId }
            if (idx < 0) return false
            val current = itemsForSale[idx]
            itemsForSale[idx] = current.copy(
                title = fix.title ?: current.title,
                countryName = fix.countryName ?: current.countryName,
                issueYear = fix.issueYear ?: current.issueYear,
                faceValue = fix.faceValue ?: current.faceValue,
                askingPrice = fix.askingPrice ?: current.askingPrice,
            )
            return true
        }
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean {
            itemStatuses[inventoryItemId] = "RESERVED"
            return true
        }
        override suspend fun markItemActive(inventoryItemId: String): Boolean {
            itemStatuses[inventoryItemId] = "FOR_SALE"
            return true
        }
        override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean {
            itemStatuses[inventoryItemId] = status
            return true
        }
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean {
            provenanceNotes.add(inventoryItemId to note)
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
            return true
        }
    }
}
