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
import org.edranor.omnix.backoffice.storefront.data.SkuReservationRequest
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.ListingImageHash
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StorefrontCatalogSyncTest : StorefrontSyncOrchestratorTestBase() {

    @Test
    fun testReconcileCatalogImportsRemoteListingsAndLinksWarehouse() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        assertTrue(repository.getAllListings().isEmpty())

        val count = orchestrator.catalogSyncService.reconcileCatalog(baseUrl, token).getOrThrow()
        assertEquals(1, count)

        val listing = repository.getListing("inv_remote_01")
        assertNotNull(listing)
        assertEquals("COIN-20001", listing.sku)
        assertEquals("ACTIVE", listing.listing_status)
        assertEquals("DIRECT", listing.target_channel)
        assertEquals(18.5, listing.asking_price)
        assertEquals("1887 Shilling", listing.listing_title_override)
        assertEquals("lst_remote_active_01", listing.storefront_listing_id)
        assertEquals("https://coins.example.co.uk/item/1887-shilling", listing.showcase_url)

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

        val updated = repository.getListing("inv_active_01")
        assertNotNull(updated)
        assertEquals(125.0, updated.asking_price)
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

        fakeWarehouse.items["inv_active_01"] = WarehouseItemSummary(
            inventoryItemId = "inv_active_01",
            title = "1887 Double Florin",
            categoryCode = "COIN",
            status = "OWNED",
            askingPrice = 100.0,
        )

        val revisions = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(1, revisions)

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

        val updated = repository.getListing("inv_active_01")
        assertNotNull(updated)
        assertEquals("ENDED", updated.listing_status)

        assertEquals("FOR_SALE_INVALID", fakeWarehouse.itemStatuses["inv_active_01"])
        assertTrue(fakeWarehouse.provenanceNotes.any { it.contains("Asking price reduced to £0.00") })
    }

    @Test
    fun testPublishStagedWarehouseItemsAutoPublishesValidAndFlagsZeroPrice() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        repository.setSetting("allow_zero_price_items", "false")

        fakeWarehouse.items["inv_staged_valid"] = WarehouseItemSummary(
            inventoryItemId = "inv_staged_valid",
            title = "1902 Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 420.0,
            images = listOf(WarehouseImageInfo(hash = "hash_staged_valid", isPrimary = true)),
        )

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

        val cycleRes = orchestrator.runSyncCycle(baseUrl, token, reconcileCatalog = false).getOrThrow()
        assertTrue(cycleRes.reconciledCount >= 2)
        assertTrue(publishedListingPayloads.any { it.contains("COIN-10099") && it.contains("inv_local_only_1") })
        assertEquals(baseUrl, repository.getSetting("last_synced_storefront_url"))
        assertEquals("new_cursor_1", repository.getSetting("storefront_sync_cursor"))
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

        val rev2 = orchestrator.catalogSyncService.propagateWarehouseRevisions(baseUrl, token).getOrThrow()
        assertEquals(0, rev2)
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

    @Test
    fun testPublishStagedWarehouseItemsRetriesOnceOnTransientConnectivityFailure() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        fakeWarehouse.items["inv_retry_1"] = WarehouseItemSummary(
            inventoryItemId = "inv_retry_1",
            title = "1901 Victoria Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 450.0,
            images = listOf(WarehouseImageInfo(hash = "hash_retry_1", isPrimary = true)),
        )
        fakeWarehouse.items["inv_retry_2"] = WarehouseItemSummary(
            inventoryItemId = "inv_retry_2",
            title = "1902 Edward Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 460.0,
            images = listOf(WarehouseImageInfo(hash = "hash_retry_2", isPrimary = true)),
        )

        // Single transient connectivity error on first publish should retry once and publish both items
        remainingPublishConnectivityFailures = 1

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(2, published)
        assertEquals(0, remainingPublishConnectivityFailures)
        assertNotNull(repository.getListing("inv_retry_1"))
        assertNotNull(repository.getListing("inv_retry_2"))
    }

    @Test
    fun testPublishStagedWarehouseItemsAbortsWhenRetryAlsoFailsConnectivity() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        fakeWarehouse.items["inv_down_1"] = WarehouseItemSummary(
            inventoryItemId = "inv_down_1",
            title = "1903 Edward Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 450.0,
            images = listOf(WarehouseImageInfo(hash = "hash_down_1", isPrimary = true)),
        )
        fakeWarehouse.items["inv_down_2"] = WarehouseItemSummary(
            inventoryItemId = "inv_down_2",
            title = "1904 Edward Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 460.0,
            images = listOf(WarehouseImageInfo(hash = "hash_down_2", isPrimary = true)),
        )
        fakeWarehouse.items["inv_down_3"] = WarehouseItemSummary(
            inventoryItemId = "inv_down_3",
            title = "1905 Edward Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 470.0,
            images = listOf(WarehouseImageInfo(hash = "hash_down_3", isPrimary = true)),
        )

        // Both initial attempt and retry fail on item 1 -> abort loop immediately without attempting items 2 or 3
        remainingPublishConnectivityFailures = 5

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(0, published)
        assertEquals(3, remainingPublishConnectivityFailures)
        assertEquals(null, repository.getListing("inv_down_1"))
        assertEquals(null, repository.getListing("inv_down_2"))
        assertEquals(null, repository.getListing("inv_down_3"))
    }

    @Test
    fun testPublishStagedWarehouseItemsUsesBatchEndpointAndRetriesTransientFailure() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        enableBatchPublishEndpoint = true

        for (i in 1..5) {
            fakeWarehouse.items["inv_batch_$i"] = WarehouseItemSummary(
                inventoryItemId = "inv_batch_$i",
                title = "190$i Sovereign",
                categoryCode = "COIN",
                status = "FOR_SALE",
                askingPrice = 400.0 + i * 10.0,
                images = listOf(WarehouseImageInfo(hash = "hash_batch_$i", isPrimary = true)),
            )
        }

        // Simulate a single transient keep-alive reset on the batch call -> should retry once and publish all 5 in 1 batch
        remainingPublishConnectivityFailures = 1

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(5, published)
        assertEquals(1, batchPublishCallCount)
        assertEquals(0, remainingPublishConnectivityFailures)
        for (i in 1..5) {
            val saved = repository.getListing("inv_batch_$i")
            assertNotNull(saved)
            assertEquals("ACTIVE", saved.listing_status)
            assertEquals("ACTIVE", fakeWarehouse.trackedStatuses["inv_batch_$i"])
        }
    }

    @Test
    fun testReconcileCatalogPreservesImmutableLocalSkuWhenRemoteSkuDiffers() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"

        repository.saveListing(
            inventoryItemId = "inv_immut_1",
            storefrontListingId = "lst_immut_1",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 50.0,
            payloadJson = "{}",
        )

        // Storefront returns a different SKU for inv_immut_1 AND a second listing trying to reuse COIN-10001
        listingsGetResponseOverride = """
            {
                "listings": [
                    {
                        "storefrontListingId": "lst_immut_1",
                        "inventoryItemId": "inv_immut_1",
                        "sku": "COIN-99999",
                        "status": "ACTIVE",
                        "targetChannel": "direct",
                        "pricing": { "askingPrice": 55.0, "currency": "GBP" },
                        "item": { "title": "1902 Sovereign", "sku": "COIN-99999" }
                    },
                    {
                        "storefrontListingId": "lst_conflict_2",
                        "inventoryItemId": "inv_other_2",
                        "sku": "COIN-10001",
                        "status": "ACTIVE",
                        "targetChannel": "direct",
                        "pricing": { "askingPrice": 20.0, "currency": "GBP" },
                        "item": { "title": "Conflicting SKU Item", "sku": "COIN-10001" }
                    }
                ]
            }
        """.trimIndent()

        val reconciled = orchestrator.catalogSyncService.reconcileCatalog(baseUrl, token).getOrThrow()
        assertEquals(1, reconciled)
        val saved = repository.getListing("inv_immut_1")
        assertNotNull(saved)
        assertEquals("COIN-10001", saved.sku)
        assertEquals(55.0, saved.asking_price)
        assertEquals(null, repository.getListing("inv_other_2"))
    }

    @Test
    fun testFailedBatchPublishDoesNotBurnSkuSequenceOnNextCycle() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        enableBatchPublishEndpoint = true

        fakeWarehouse.items["inv_seq_1"] = WarehouseItemSummary(
            inventoryItemId = "inv_seq_1",
            title = "1901 Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 410.0,
            images = listOf(WarehouseImageInfo(hash = "hash_seq_1", isPrimary = true)),
        )
        fakeWarehouse.items["inv_seq_2"] = WarehouseItemSummary(
            inventoryItemId = "inv_seq_2",
            title = "1902 Sovereign",
            categoryCode = "COIN",
            status = "FOR_SALE",
            askingPrice = 420.0,
            images = listOf(WarehouseImageInfo(hash = "hash_seq_2", isPrimary = true)),
        )

        // First cycle: both initial attempt and retry fail -> aborts without persisting
        remainingPublishConnectivityFailures = 2
        val genBefore = orchestrator.syncGeneration.value
        val firstRun = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(0, firstRun)
        assertEquals(genBefore, orchestrator.syncGeneration.value)

        // Second cycle: succeeds and reuses COIN-10001 / COIN-10002 (no burned sequence numbers) and bumps syncGeneration
        val secondRun = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(2, secondRun)
        assertTrue(orchestrator.syncGeneration.value > genBefore)
        assertEquals("COIN-10001", repository.getListing("inv_seq_1")?.sku)
        assertEquals("COIN-10002", repository.getListing("inv_seq_2")?.sku)
    }

    @Test
    fun testReserveOrResolveSkusBatchHandlesMixedPrefixesAndCollisions() {
        val reserved = repository.reserveOrResolveSkusBatch(
            listOf(
                SkuReservationRequest(inventoryItemId = "inv_c1", categoryPrefix = "COIN"),
                SkuReservationRequest(inventoryItemId = "inv_c2", categoryPrefix = "COIN", existingSkuForThisItem = "COIN-10001"),
                SkuReservationRequest(inventoryItemId = "inv_c3", categoryPrefix = "COIN", existingSkuForThisItem = "COIN-10010"),
                SkuReservationRequest(inventoryItemId = "inv_c4", categoryPrefix = "COIN"),
                SkuReservationRequest(inventoryItemId = "inv_n1", categoryPrefix = "NOTE"),
            ),
        )
        assertEquals("COIN-10001", reserved["inv_c1"])
        assertEquals("COIN-10002", reserved["inv_c2"])
        assertEquals("COIN-10010", reserved["inv_c3"])
        assertEquals("COIN-10011", reserved["inv_c4"])
        assertEquals("NOTE-10001", reserved["inv_n1"])
        assertEquals("10011", repository.getSetting("sku_seq_COIN"))
        assertEquals("10001", repository.getSetting("sku_seq_NOTE"))
    }

    @Test
    fun testBatchPublishLogsDisplayLabelsWithoutPerItemWarehouseLookups() = runTest {
        val baseUrl = "http://127.0.0.1:$port"
        val token = "test_token"
        enableBatchPublishEndpoint = true

        for (i in 1..4) {
            fakeWarehouse.items["inv_fast_$i"] = WarehouseItemSummary(
                inventoryItemId = "inv_fast_$i",
                title = "190$i Crown",
                categoryCode = "COIN",
                status = "FOR_SALE",
                askingPrice = 80.0 + i,
                images = listOf(WarehouseImageInfo(hash = "hash_fast_$i", isPrimary = true)),
            )
        }

        val published = orchestrator.catalogSyncService.publishStagedWarehouseItems(baseUrl, token).getOrThrow()
        assertEquals(4, published)
        assertEquals(0, fakeWarehouse.getItemByIdCallCount)
        for (i in 1..4) {
            assertEquals("FOR_SALE", fakeWarehouse.itemStatuses["inv_fast_$i"])
            val evt = repository.getRecentSyncEvents(20).find { it.event_id == "evt_autopub_inv_fast_$i" }
            assertNotNull(evt)
            assertTrue(evt.summary.contains("190$i Crown"), "Expected display label in sync event: ${evt.summary}")
        }
    }
}
