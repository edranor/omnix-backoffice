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

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.ManagedBackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ListingLifecycleConcurrencyTest {

    private lateinit var tempDir: File
    private lateinit var managedDb: ManagedBackofficeDatabase
    private lateinit var repository: BackofficeRepository
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var apiClient: StorefrontApiClient

    private val publishedSkusSeenByServer = Collections.synchronizedList(mutableListOf<String>())
    private val listingSeq = AtomicInteger(0)

    private class StubWarehouseGateway : WarehouseGateway {
        override suspend fun isAvailable(): Boolean = false
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean = true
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

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("omnix-lifecycle-concurrency-").toFile()
        val dbFile = File(tempDir, "backoffice.db")
        managedDb = BackofficeDatabaseFactory.createManagedDatabase(dbFile)
        repository = BackofficeRepository(managedDb.database)

        publishedSkusSeenByServer.clear()
        listingSeq.set(0)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/api/v1/listings") { exchange ->
            val reqBody = exchange.requestBody.readBytes().decodeToString()
            val skuMatch = Regex(""""sku"\s*:\s*"([^"]+)"""").find(reqBody)?.groupValues?.get(1) ?: ""
            val itemMatch = Regex(""""inventoryItemId"\s*:\s*"([^"]+)"""").find(reqBody)?.groupValues?.get(1) ?: ""
            publishedSkusSeenByServer.add(skuMatch)
            // Introduce network latency so concurrent publishers overlap across I/O
            Thread.sleep(40L)
            val lstId = "lst_${listingSeq.incrementAndGet()}"
            val resp = """{"storefrontListingId":"$lstId","inventoryItemId":"$itemMatch","sku":"$skuMatch","status":"ACTIVE","showcaseUrl":"http://127.0.0.1/items/$skuMatch"}"""
            val bytes = resp.encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(201, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v1/images/check") { exchange ->
            val bytes = """{"missing":[]}""".encodeToByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        apiClient = StorefrontApiClient()
    }

    @After
    fun tearDown() {
        apiClient.close()
        server.stop(0)
        managedDb.close()
        tempDir.deleteRecursively()
    }

    private fun sampleCoinItem(id: String): WarehouseItemSummary = WarehouseItemSummary(
        inventoryItemId = id,
        referenceItemId = "ref_$id",
        title = "1902 Half Sovereign ($id)",
        categoryCode = "COIN",
        categoryName = "Coins",
        countryCode = "GB",
        countryName = "United Kingdom",
        issueYear = 1902L,
        faceValue = "Half Sovereign",
        askingPrice = 250.0,
        status = "FOR_SALE",
        images = listOf(WarehouseImageInfo(hash = "img_hash_$id", isPrimary = true)),
    )

    @Test
    fun testConcurrentMultiCoordinatorPublishAssignsDistinctSequentialSkus() = runBlocking {
        val warehouseGateway = StubWarehouseGateway()
        val itemCount = 8

        // Simulate independent ListingLifecycleCoordinator instances (e.g. UI, sync loop, IPC server)
        val outcomes = (1..itemCount).map { idx ->
            async(Dispatchers.IO) {
                val coordinator = ListingLifecycleCoordinator(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                )
                coordinator.publishWarehouseItem(
                    org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest(
                        item = sampleCoinItem("inv_concurrent_$idx"),
                        baseUrlOverride = baseUrl,
                        tokenOverride = "tok_test",
                    ),
                )
            }
        }.awaitAll()

        val published = outcomes.filterIsInstance<ListingPublishOutcome.Published>()
        assertEquals(itemCount, published.size, "Expected all $itemCount publishes to succeed, got: $outcomes")

        val assignedSkus = published.mapNotNull { it.response.sku }.sorted()
        val expectedSkus = (10001L..10008L).map { "COIN-$it" }
        assertEquals(expectedSkus, assignedSkus)
        assertEquals(expectedSkus, publishedSkusSeenByServer.toList().sorted())
        assertEquals(itemCount, repository.getAllListings().size)
    }

    @Test
    fun testConcurrentMultiCoordinatorPublishOfSameItemSerializesAndRetainsSingleSku() = runBlocking {
        val warehouseGateway = StubWarehouseGateway()
        val sameItem = sampleCoinItem("inv_same_race")

        val outcomes = (1..4).map {
            async(Dispatchers.IO) {
                val coordinator = ListingLifecycleCoordinator(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                )
                coordinator.publishWarehouseItem(
                    org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest(
                        item = sameItem,
                        baseUrlOverride = baseUrl,
                        tokenOverride = "tok_test",
                    ),
                )
            }
        }.awaitAll()

        val published = outcomes.filterIsInstance<ListingPublishOutcome.Published>()
        assertEquals(4, published.size, "All serialized publishes of same item should succeed: $outcomes")
        assertEquals(setOf("COIN-10001"), published.map { it.response.sku }.toSet())
        assertEquals(1, repository.getAllListings().size)

        // Subsequent new item must get COIN-10002, proving sequence did not advance 4 times
        val nextCoordinator = ListingLifecycleCoordinator(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
        )
        val nextOutcome = nextCoordinator.publishWarehouseItem(
            org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest(
                item = sampleCoinItem("inv_after_same"),
                baseUrlOverride = baseUrl,
                tokenOverride = "tok_test",
            ),
        )
        assertTrue(nextOutcome is ListingPublishOutcome.Published)
        assertEquals("COIN-10002", nextOutcome.response.sku)
    }

    @Test
    fun testReserveOrResolveSkuRespectsPreexistingListingsAndConcurrentCalls() = runBlocking {
        repository.saveListing(
            inventoryItemId = "inv_preexisting",
            storefrontListingId = "lst_pre",
            sku = "COIN-10005",
            payloadJson = "{}",
        )

        val secondRepoWrapper = BackofficeRepository(managedDb.database)
        val skus = (1..10).map { idx ->
            async(Dispatchers.IO) {
                val repo = if (idx % 2 == 0) repository else secondRepoWrapper
                repo.reserveOrResolveSku(
                    inventoryItemId = "inv_batch_$idx",
                    categoryPrefix = "COIN",
                )
            }
        }.awaitAll()

        assertEquals(10, skus.toSet().size, "Concurrent SKU reservations produced duplicates: $skus")
        assertEquals((10006L..10015L).map { "COIN-$it" }, skus.sorted())
    }
}
