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

package org.edranor.omnix.backoffice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.storefront.domain.ListingImageHash
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethod
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.buildReservationGroups
import org.edranor.omnix.backoffice.ui.fulfillment.isReservationDispatched
import org.edranor.omnix.backoffice.ui.fulfillment.reservationStatus
import org.edranor.omnix.backoffice.ui.fulfillment.resolvedDeliveryMethod
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ListingAndOrderSyncRegressionTest : DecompositionRegressionTestBase() {

    @Test
    fun `ListingLifecycleCoordinator synchronizes BackOffice DB and Omnix Warehouse DB and preserves payload metadata`() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("INSERT INTO inventory_item (id, status) VALUES ('inv_sync_1', 'FOR_SALE')")
            }
        }

        val richPayload = ListingPayload(
            inventoryItemId = "inv_sync_1",
            targetChannel = "DIRECT",
            pricing = ListingPricing(askingPrice = 140.0, currency = "GBP"),
            item = ListingItemDetails(
                title = "1887 Victoria Double Florin",
                countryName = "United Kingdom",
                issueYear = 1887L,
                sku = "COIN-0140",
                attributes = mapOf("grade" to "EF", "metal" to "Silver"),
                imageHashes = listOf(ListingImageHash(hash = "hash_obv_1234567890", role = "OBVERSE")),
            ),
            sku = "COIN-0140",
            storefrontListingId = "lst_sync_1",
            status = "ACTIVE",
        )
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        repository.saveListing(
            inventoryItemId = "inv_sync_1",
            storefrontListingId = "lst_sync_1",
            sku = "COIN-0140",
            targetChannel = "DIRECT",
            showcaseUrl = "https://store.example.com/p/COIN-0140",
            listingStatus = "ACTIVE",
            askingPrice = 140.0,
            currency = "GBP",
            listingTitleOverride = "1887 Victoria Double Florin",
            payloadJson = json.encodeToString(ListingPayload.serializer(), richPayload),
        )
        repository.saveReservation(
            reservationId = "res_sync_1",
            inventoryItemId = "inv_sync_1",
            storefrontListingId = "lst_sync_1",
            sku = "COIN-0140",
            itemTitle = "1887 Victoria Double Florin",
            buyerName = "Collector Jane",
            buyerEmail = "jane@example.com",
            buyerPostalAddress = "1 Coin Lane",
            paymentMethod = "BACS",
            agreedPrice = 140.0,
            postageAmount = 3.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0140",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-18T10:00:00Z",
            holdExpiresAt = "2026-11-25T10:00:00Z",
            notes = null,
            sourceInquiryId = null,
        )

        val coordinator = ListingLifecycleCoordinator(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
        )

        val rebuiltPayload = coordinator.buildStatusPayload(
            org.edranor.omnix.backoffice.storefront.domain.BuildStatusPayloadRequest(
                inventoryItemId = "inv_sync_1",
                targetStatus = "RESERVED",
                fallbackPrice = 135.0,
            ),
        )
        assertEquals("RESERVED", rebuiltPayload.status)
        assertEquals(135.0, rebuiltPayload.pricing.askingPrice)
        assertEquals("United Kingdom", rebuiltPayload.item.countryName)
        assertEquals(1887L, rebuiltPayload.item.issueYear)
        assertEquals("EF", rebuiltPayload.item.attributes["grade"])
        assertEquals(1, rebuiltPayload.item.imageHashes.size)

        coordinator.transitionToReserved(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-18T11:00:00Z",
                syncRemote = false,
            ),
        )
        assertEquals("RESERVED", repository.getListing("inv_sync_1")?.listing_status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("RESERVED", rs1.getString("status"))
                val rs2 = stmt.executeQuery("SELECT listing_status, sku, storefront_listing_id FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("RESERVED", rs2.getString("listing_status"))
                assertEquals("COIN-0140", rs2.getString("sku"))
                assertEquals("lst_sync_1", rs2.getString("storefront_listing_id"))
            }
        }

        coordinator.transitionToSold(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                inventoryItemId = "inv_sync_1",
                soldPrice = 135.0,
                soldDate = "2026-11-19T09:00:00Z",
                soldTo = "Collector Jane",
                updateListingAskingPrice = true,
                syncRemote = false,
            ),
        )
        assertEquals("SOLD", repository.getListing("inv_sync_1")?.listing_status)
        assertEquals(135.0, repository.getListing("inv_sync_1")?.asking_price)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status, sold_to FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("SOLD", rs1.getString("status"))
                assertEquals("Collector Jane", rs1.getString("sold_to"))
                val rs2 = stmt.executeQuery("SELECT listing_status, asking_price FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("SOLD", rs2.getString("listing_status"))
                assertEquals(135.0, rs2.getDouble("asking_price"), 0.001)
                val rs3 = stmt.executeQuery("SELECT sold_price FROM inventory_item_financial WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs3.next())
                assertEquals(135.0, rs3.getDouble("sold_price"), 0.001)
            }
        }

        coordinator.transitionToActive(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-19T09:30:00Z",
                expirePendingReservationNotesSuffix = "[Hold Released]",
                syncRemote = false,
            ),
        )
        assertEquals("ACTIVE", repository.getListing("inv_sync_1")?.listing_status)
        assertEquals("EXPIRED_RELEASED", repository.getReservation("res_sync_1")?.status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status, sold_to FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("FOR_SALE", rs1.getString("status"))
                assertNull(rs1.getString("sold_to"))
                val rs2 = stmt.executeQuery("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("ACTIVE", rs2.getString("listing_status"))
            }
        }

        coordinator.transitionToEnded(
            org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                inventoryItemId = "inv_sync_1",
                timestamp = "2026-11-19T10:00:00Z",
                syncRemote = false,
            ),
        )
        assertEquals("ENDED", repository.getListing("inv_sync_1")?.listing_status)
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                val rs1 = stmt.executeQuery("SELECT status FROM inventory_item WHERE id = 'inv_sync_1'")
                assertTrue(rs1.next())
                assertEquals("OWNED", rs1.getString("status"))
                val rs2 = stmt.executeQuery("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sync_1'")
                assertTrue(rs2.next())
                assertEquals("ENDED", rs2.getString("listing_status"))
            }
        }
    }

    @Test
    fun `UnifiedOrderAggregator unifies mirrored orders local reservations sold listings and OCF archives without duplicate counting`() = runTest {
        repository.setSetting("storefront_url", "https://storefront.example.com")

        repository.upsertStorefrontOrders(
            listOf(
                StorefrontOrderDto(
                    id = "ord_mirror_100",
                    orderNumber = "ORD-2026-0100",
                    customerId = "cust_100",
                    customerEmail = "alice@example.com",
                    customerName = "Alice Collector",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 125.0,
                    shippingOptionId = "uk_signed",
                    shippingLabel = "Signed For",
                    shippingAmount = 4.5,
                    totalAmount = 129.5,
                    currency = "GBP",
                    createdAt = "2026-11-18T10:00:00Z",
                    updatedAt = "2026-11-18T10:00:00Z",
                    items = listOf(
                        StorefrontOrderItemDto(
                            id = "oi_100_1",
                            orderId = "ord_mirror_100",
                            inventoryItemId = "inv_100",
                            listingId = "lst_100",
                            sku = "COIN-0100",
                            title = "1887 Victoria Crown",
                            price = 125.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        repository.saveReservation(
            reservationId = "res_100",
            inventoryItemId = "inv_100",
            storefrontListingId = "lst_100",
            sku = "COIN-0100",
            itemTitle = "1887 Victoria Crown",
            buyerName = "Alice Collector",
            buyerEmail = "alice@example.com",
            buyerPostalAddress = "10 High St",
            paymentMethod = "OTHER",
            agreedPrice = 125.0,
            postageAmount = 4.5,
            currency = "GBP",
            paymentReference = "REF-ord-2026-0100",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T10:00:00Z",
            holdExpiresAt = "2026-11-25T10:00:00Z",
            completedAt = "2026-11-18T10:05:00Z",
            notes = "Paid online",
            sourceInquiryId = null,
        )

        repository.saveReservation(
            reservationId = "res_200",
            inventoryItemId = "inv_201",
            storefrontListingId = "lst_201",
            sku = "COIN-0201",
            itemTitle = "1889 Crown",
            buyerName = "Bob Buyer",
            buyerEmail = "bob@example.com",
            buyerPostalAddress = "20 Low St",
            paymentMethod = "BACS",
            agreedPrice = 80.0,
            postageAmount = 3.0,
            currency = "GBP",
            paymentReference = "ORD-2026-0200",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T11:00:00Z",
            holdExpiresAt = "2026-11-25T11:00:00Z",
            completedAt = "2026-11-18T11:30:00Z",
            notes = "[Dispatched]",
            sourceInquiryId = null,
        )
        repository.saveReservation(
            reservationId = "res_200_2",
            inventoryItemId = "inv_202",
            storefrontListingId = "lst_202",
            sku = "COIN-0202",
            itemTitle = "1890 Crown",
            buyerName = "Bob Buyer",
            buyerEmail = "bob@example.com",
            buyerPostalAddress = "20 Low St",
            paymentMethod = "BACS",
            agreedPrice = 70.0,
            postageAmount = 1.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0200",
            status = "PAID_SOLD",
            reservedAt = "2026-11-18T11:00:00Z",
            holdExpiresAt = "2026-11-25T11:00:00Z",
            completedAt = "2026-11-18T11:30:00Z",
            notes = "[Dispatched]",
            sourceInquiryId = null,
        )

        val ocfFile = File(tempDir, "archive_orders.json")
        ocfFile.writeText(
            """
            {
              "format": "omnix_common_v1",
              "orders": [
                {
                  "orderNumber": "LEGACY-500",
                  "customerEmail": "charlie@example.com",
                  "customerName": "Charlie Legacy",
                  "status": "DISPATCHED",
                  "paymentMethod": "ARCHIVE",
                  "shippingAmount": 5.0,
                  "totalAmount": 0.0,
                  "currency": "GBP",
                  "createdAt": "2026-10-01T12:00:00Z",
                  "items": [
                    {
                      "inventoryItemId": "inv_500",
                      "sku": "COIN-0500",
                      "title": "1847 Gothic Crown",
                      "price": 90.0,
                      "currency": "GBP"
                    }
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        repository.setSetting("ocf_import_path", ocfFile.absolutePath)

        repository.saveListing(
            inventoryItemId = "inv_100",
            storefrontListingId = "lst_100",
            sku = "COIN-0100",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 125.0,
            payloadJson = "{}",
        )
        repository.saveListing(
            inventoryItemId = "inv_500",
            storefrontListingId = "lst_500",
            sku = "COIN-0500",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 90.0,
            payloadJson = "{}",
        )

        val aggregator = UnifiedOrderAggregator(repository)

        val unifiedOrders = aggregator.aggregateStorefrontOrders(
            completedOnly = true,
            includeSoldListings = true,
            includeArchiveFile = true,
            truncateDatesToIsoDay = true,
        )
        assertEquals(3, unifiedOrders.size)
        val ord100 = unifiedOrders.first { it.orderNumber == "ORD-2026-0100" }
        assertEquals(129.5, ord100.totalAmount, 0.001)

        val ord200 = unifiedOrders.first { it.orderNumber == "ORD-2026-0200" }
        assertEquals(150.0, ord200.subtotalAmount, 0.001)
        assertEquals(4.5, ord200.shippingAmount, 0.001)
        assertEquals(154.5, ord200.totalAmount, 0.001)

        val ord500 = unifiedOrders.first { it.orderNumber == "LEGACY-500" }
        assertEquals(90.0, ord500.subtotalAmount, 0.001)
        assertEquals(5.0, ord500.shippingAmount, 0.001)
        assertEquals(95.0, ord500.totalAmount, 0.001)

        val mergedReservations = aggregator.mergeReservationsWithMirrorAndArchive()
        val refSet = mergedReservations.mapNotNull { UnifiedOrderAggregator.normalizeOrderReferenceKey(it.payment_reference) }.toSet()
        assertEquals(setOf("ORD-2026-0100", "ORD-2026-0200", "LEGACY-500"), refSet)

        val lookup = aggregator.buildOrderReferenceLookup()
        assertEquals("ord-2026-0100", lookup.resolveForListing(repository.getListing("inv_100")!!.toDomain())?.lowercase())
        assertEquals("LEGACY-500", lookup.resolveForListing(repository.getListing("inv_500")!!.toDomain()))

        val reconciledListings = aggregator.mergeListingsWithCompletedOrderItems()
        val soldSkus = reconciledListings.filter { it.listing_status == "SOLD" }.map { it.sku }.toSet()
        assertEquals(setOf("COIN-0100", "COIN-0201", "COIN-0202", "COIN-0500"), soldSkus)
    }

    @Test
    fun `Structured fulfillment columns and typed domain enums replace stringly-typed notes parsing`() = runTest {
        assertEquals(ReservationStatus.PENDING_PAYMENT, ReservationStatus.fromRaw("pending_payment"))
        assertEquals(ReservationStatus.PAID_SOLD, ReservationStatus.fromRaw("DISPATCHED"))
        assertEquals(ReservationStatus.EXPIRED_RELEASED, ReservationStatus.fromRaw("RELEASED"))
        assertEquals("PAYPAL_INVOICE", PaymentMethod.normalizeDbCode("PayPal"))
        assertEquals("BACS", PaymentMethod.normalizeDbCode("bank_transfer"))

        repository.saveReservation(
            reservationId = "res_struct_1",
            inventoryItemId = "inv_struct_1",
            storefrontListingId = "lst_struct_1",
            sku = "COIN-0777",
            itemTitle = "1902 Edward VII Sovereign",
            buyerName = "Structured Buyer",
            buyerEmail = "struct@example.com",
            buyerPostalAddress = "77 Mint Road",
            paymentMethod = "BACS",
            agreedPrice = 420.0,
            postageAmount = 6.5,
            currency = "GBP",
            paymentReference = "ORD-2026-0777",
            status = "PAID_SOLD",
            reservedAt = "2026-11-19T10:00:00Z",
            holdExpiresAt = "2026-11-26T10:00:00Z",
            completedAt = "2026-11-19T10:05:00Z",
            notes = null,
            sourceInquiryId = null,
            deliveryMethod = "Royal Mail Special Delivery",
        )

        val initial = repository.getReservation("res_struct_1")!!.toDomain()
        assertEquals(ReservationStatus.PAID_SOLD, initial.reservationStatus)
        assertFalse(initial.isReservationDispatched)
        assertEquals("Royal Mail Special Delivery", initial.resolvedDeliveryMethod)

        repository.updateReservationDispatch(
            reservationId = "res_struct_1",
            status = "PAID_SOLD",
            completedAt = "2026-11-19T10:05:00Z",
            dispatchedAt = "2026-11-19T12:00:00Z",
            trackingNumber = "SD999888777GB",
            trackingCarrier = "Royal Mail",
            notes = "Packed in double capsule",
        )

        val dispatched = repository.getReservation("res_struct_1")!!.toDomain()
        assertTrue(dispatched.isReservationDispatched)
        assertEquals("2026-11-19T12:00:00Z", dispatched.dispatchedAt)
        assertEquals("SD999888777GB", dispatched.trackingNumber)
        assertEquals("Royal Mail", dispatched.trackingCarrier)

        val group = buildReservationGroups(listOf(dispatched)).first()
        assertTrue(group.isDispatched)
        assertFalse(group.isActionable)
        assertEquals("SD999888777GB", group.trackingNumber)
        assertEquals("Royal Mail", group.trackingCarrier)
        assertEquals("Royal Mail Special Delivery", group.deliveryMethod)

        repository.updateReservationDispatch(
            reservationId = "res_struct_1",
            status = "PAID_SOLD",
            completedAt = "2026-11-19T10:05:00Z",
            dispatchedAt = null,
            trackingNumber = null,
            trackingCarrier = null,
            notes = "Packed in double capsule",
        )
        val undone = repository.getReservation("res_struct_1")!!.toDomain()
        assertFalse(undone.isReservationDispatched)
        assertNull(undone.dispatchedAt)
        assertNull(undone.trackingNumber)
        assertNull(undone.trackingCarrier)
    }

    @Test
    fun `Remote sync failures surface warnings instead of being silently swallowed and repository writes are serialized`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        try {
            repository.setSetting("storefront_url", "http://127.0.0.1:1")
            repository.setSetting("storefront_token", "tok_test_warn")

            repository.saveListing(
                inventoryItemId = "inv_warn_1",
                storefrontListingId = "sf_warn_1",
                sku = "COIN-0888",
                targetChannel = "DIRECT",
                listingStatus = "RESERVED",
                askingPrice = 150.0,
                listingTitleOverride = "1889 Victoria Crown",
                payloadJson = "{}",
            )
            repository.saveReservation(
                reservationId = "res_warn_1",
                inventoryItemId = "inv_warn_1",
                storefrontListingId = "sf_warn_1",
                sku = "COIN-0888",
                itemTitle = "1889 Victoria Crown",
                buyerName = "Warning Buyer",
                buyerEmail = "warn@example.com",
                buyerPostalAddress = "1 Test Road",
                paymentMethod = "CHEQUE",
                agreedPrice = 150.0,
                postageAmount = 4.5,
                currency = "GBP",
                paymentReference = "ORD-2026-0888",
                status = "PENDING_PAYMENT",
                reservedAt = "2026-11-19T09:00:00Z",
                holdExpiresAt = "2026-11-26T09:00:00Z",
            )

            val warnings = mutableListOf<String>()
            val coordinator = ListingLifecycleCoordinator(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
            )
            coordinator.transitionToSold(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                    inventoryItemId = "inv_warn_1",
                    soldPrice = 150.0,
                    soldDate = "2026-11-19T10:00:00Z",
                    soldTo = "Warning Buyer",
                    onRemoteWarning = { warnings += it },
                ),
            )
            assertTrue(warnings.isNotEmpty(), "Expected remote sync failure warning to be reported instead of swallowed")

            val vm = FulfillmentViewModel(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
                scope = testScope,
            )
            val res = repository.getReservation("res_warn_1")!!.toDomain()
            vm.markOrderDispatched(res, trackingNumber = "RM000111222GB", trackingCarrier = "Royal Mail")
            val deadline = System.currentTimeMillis() + 3_000L
            while (vm.uiState.value.feedbackMessage == null && System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(15L)
            }
            val msg = vm.uiState.value.feedbackMessage.orEmpty()
            assertTrue(msg.contains("Order ORD-2026-0888 marked as Dispatched"), "Expected dispatch confirmation in '$msg'")
            assertTrue(msg.contains("Storefront sync warning:"), "Expected Storefront sync warning in '$msg'")

            repository.withWriteLock {
                repository.setSetting("atomic_key_1", "v1")
                repository.setSetting("atomic_key_2", "v2")
            }
            assertEquals("v1", repository.getSetting("atomic_key_1"))
            assertEquals("v2", repository.getSetting("atomic_key_2"))
        } finally {
            testJob.cancelAndJoin()
        }
    }

    @Test
    fun `Sold and Archive listings avoid N+1 warehouse lookups and lazily enrich visible pages`() = runTest {
        var singleItemLookups = 0
        var batchLookups = 0
        val countingGateway = object : org.edranor.omnix.backoffice.warehouse.WarehouseGateway by warehouseGateway {
            override suspend fun isAvailable(): Boolean = true
            override suspend fun getItemsForSale(): List<org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> = emptyList()
            override suspend fun getItemById(inventoryItemId: String): org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary? {
                singleItemLookups++
                return null
            }
            override suspend fun getItemsByIds(
                inventoryItemIds: Collection<String>,
            ): Map<String, org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary> {
                batchLookups++
                return emptyMap()
            }
        }

        repository.setSetting("listings_archive_window", "ALL")

        for (i in 1..120) {
            val idxStr = i.toString().padStart(4, '0')
            val payloadJson = """{"inventoryItemId":"inv_sold_$idxStr","targetChannel":"direct","pricing":{"askingPrice":45.0,"currency":"GBP"},"item":{"title":"Archived Coin #$idxStr","countryName":"Great Britain","issueYear":1900}}"""
            repository.saveListing(
                inventoryItemId = "inv_sold_$idxStr",
                storefrontListingId = "sf_sold_$idxStr",
                sku = "COIN-S$idxStr",
                targetChannel = "DIRECT",
                listingStatus = "SOLD",
                askingPrice = 45.0,
                listingTitleOverride = null,
                payloadJson = payloadJson,
            )
        }

        val vm = org.edranor.omnix.backoffice.ui.listings.ListingsViewModel(
            repository = repository,
            warehouseGateway = countingGateway,
            apiClient = apiClient,
        )
        val deadline = System.currentTimeMillis() + 3_000L
        while ((vm.uiState.value.isLoading || vm.uiState.value.soldArchiveListings.size < 120) && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(15L)
        }

        val stateAfterLoad = vm.uiState.value
        assertEquals(120, stateAfterLoad.soldArchiveListings.size)
        assertEquals(0, singleItemLookups, "Expected 0 N+1 getItemById calls when loading Sold & Archive items")

        val firstPageItem = stateAfterLoad.soldArchiveListings.first()
        val secondPageItem = stateAfterLoad.soldArchiveListings[75]
        assertNotNull(
            stateAfterLoad.itemDescriptions[firstPageItem.inventoryItemId],
            "First page item description should be available immediately",
        )
        assertNull(
            stateAfterLoad.itemDescriptions[secondPageItem.inventoryItemId],
            "Off-screen second page item payload should be deferred until scrolled into view",
        )

        val secondPageSlice = stateAfterLoad.soldArchiveListings.subList(50, 100)
        vm.ensureListingsEnriched(secondPageSlice)
        val enrichDeadline = System.currentTimeMillis() + 2_000L
        while (vm.uiState.value.itemDescriptions[secondPageItem.inventoryItemId] == null && System.currentTimeMillis() < enrichDeadline) {
            kotlinx.coroutines.delay(15L)
        }

        assertNotNull(
            vm.uiState.value.itemDescriptions[secondPageItem.inventoryItemId],
            "Second page item description should be lazily populated after ensureListingsEnriched",
        )
        assertEquals(0, singleItemLookups, "Lazy page enrichment must never fall back to N+1 getItemById calls")
    }

    @Test
    fun `runCatchingNonFatal rethrows CancellationException and logs non-fatal exceptions`() {
        val captured = mutableListOf<org.edranor.omnix.backoffice.util.BackofficeLogEntry>()
        val previousListener = org.edranor.omnix.backoffice.util.BackofficeLogger.listener
        org.edranor.omnix.backoffice.util.BackofficeLogger.listener = { captured.add(it) }
        try {
            val fallback = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                tag = "TestTag",
                context = "Parsing config",
                fallback = "default",
            ) {
                throw IllegalStateException("corrupt data")
            }
            assertEquals("default", fallback)
            assertEquals(1, captured.size)
            assertEquals("TestTag", captured.single().tag)
            assertTrue(captured.single().message.contains("Parsing config"))
            assertTrue(captured.single().message.contains("corrupt data"))

            captured.clear()
            var cancellationRethrown = false
            try {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    tag = "TestTag",
                    context = "Cancelled job",
                    fallback = "default",
                ) {
                    throw kotlinx.coroutines.CancellationException("cancelled")
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                cancellationRethrown = true
            }
            assertTrue(cancellationRethrown, "CancellationException must always be rethrown")
            assertTrue(captured.isEmpty(), "CancellationException must not be logged as a warning")
        } finally {
            org.edranor.omnix.backoffice.util.BackofficeLogger.listener = previousListener
        }
    }

    @Test
    fun `BackofficeRepository logs malformed JSON snapshots instead of silently swallowing`() {
        val captured = mutableListOf<org.edranor.omnix.backoffice.util.BackofficeLogEntry>()
        val previousListener = org.edranor.omnix.backoffice.util.BackofficeLogger.listener
        org.edranor.omnix.backoffice.util.BackofficeLogger.listener = { captured.add(it) }
        try {
            repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON, "{not-valid-json")
            repository.setSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, "{not-valid-json")
            repository.setSetting("shipping_rate_options_json", "{not-valid-json")

            assertTrue(repository.getPluginsSnapshot().isEmpty())
            assertNull(repository.getStorefrontConfigSnapshot())
            assertTrue(repository.getShippingRateOptions().isNotEmpty())
            assertEquals(3, captured.size, "All three malformed JSON reads should emit structured warnings")
            assertTrue(captured.all { it.tag == "BackofficeRepository" })
        } finally {
            org.edranor.omnix.backoffice.util.BackofficeLogger.listener = previousListener
        }
    }

    @Test
    fun `ListingsViewModel dispatches loadData onto injected ioDispatcher`() {
        val dispatched = java.util.concurrent.atomic.AtomicBoolean(false)
        val mainDispatcher = kotlinx.coroutines.test.StandardTestDispatcher()
        val trackingDispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                dispatched.set(true)
                mainDispatcher.dispatch(context, block)
            }
        }
        kotlinx.coroutines.Dispatchers.setMain(mainDispatcher)
        try {
            runTest(mainDispatcher) {
                val vm = org.edranor.omnix.backoffice.ui.listings.ListingsViewModel(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                    ioDispatcher = trackingDispatcher,
                )
                vm.loadData()
                mainDispatcher.scheduler.advanceUntilIdle()
                assertTrue(dispatched.get(), "ListingsViewModel.loadData() must dispatch onto ioDispatcher")
                vm.close()
            }
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun `BackofficeRepository SaveListingParams and SaveReservationParams round-trip cleanly`() {
        repository.saveListing(
            org.edranor.omnix.backoffice.storefront.data.SaveListingParams(
                inventoryItemId = "inv_param_1",
                storefrontListingId = "sf_param_1",
                sku = "COIN-P001",
                listingStatus = "ACTIVE",
                askingPrice = 42.50,
                payloadJson = "{}",
            ),
        )
        val savedListing = repository.getListing("inv_param_1")
        assertNotNull(savedListing)
        assertEquals("COIN-P001", savedListing.sku)
        assertEquals(42.50, savedListing.asking_price)

        repository.saveReservation(
            org.edranor.omnix.backoffice.storefront.data.SaveReservationParams(
                reservationId = "res_param_1",
                inventoryItemId = "inv_param_1",
                storefrontListingId = "sf_param_1",
                sku = "COIN-P001",
                itemTitle = "1902 Crown",
                buyerName = "Alex Collector",
                buyerEmail = "alex@example.com",
                buyerPostalAddress = "10 Sample Street",
                agreedPrice = 42.50,
                reservedAt = "2026-11-21T10:00:00Z",
                holdExpiresAt = "2026-11-28T10:00:00Z",
            ),
        )
        val savedRes = repository.getReservation("res_param_1")
        assertNotNull(savedRes)
        assertEquals("1902 Crown", savedRes.item_title)
        assertEquals(ReservationStatus.PENDING_PAYMENT.name, savedRes.status)

        repository.saveInquiry(
            org.edranor.omnix.backoffice.storefront.data.SaveInquiryParams(
                inquiryId = "inq_param_1",
                inventoryItemId = "inv_param_1",
                sku = "COIN-P001",
                itemTitle = "1902 Crown",
                senderName = "Alex Collector",
                senderEmail = "alex@example.com",
                message = "Is this toned?",
                receivedAt = "2026-11-21T09:00:00Z",
            ),
        )
        val savedInq = repository.getInquiry("inq_param_1")
        assertNotNull(savedInq)
        assertEquals("Is this toned?", savedInq.message)
        assertEquals("UNREAD", savedInq.status)
    }
}
