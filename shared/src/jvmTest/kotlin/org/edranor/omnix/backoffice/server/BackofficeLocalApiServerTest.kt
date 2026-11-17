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

package org.edranor.omnix.backoffice.server

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingImageHash
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BackofficeLocalApiServerTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var warehouseGateway: TestWarehouseGateway
    private lateinit var server: BackofficeLocalApiServer
    private lateinit var client: HttpClient
    private var testPort: Int = 0
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        warehouseGateway = TestWarehouseGateway()

        // Allocate a free port
        val socket = ServerSocket(0)
        testPort = socket.localPort
        socket.close()

        server = BackofficeLocalApiServer(
            port = testPort,
            host = "127.0.0.1",
            repository = repository,
            warehouseGateway = warehouseGateway,
        )
        server.start(wait = false)
        client = HttpClient()
    }

    @After
    fun tearDown() {
        server.stop()
        client.close()
        driver.close()
    }

    @Test
    fun testHealthEndpoint() = runTest {
        val resp = client.get("http://127.0.0.1:$testPort/api/v1/health")
        assertEquals(HttpStatusCode.OK, resp.status)
        val health = json.decodeFromString(HealthResponse.serializer(), resp.bodyAsText())
        assertEquals("ok", health.status)
        assertEquals("BACKOFFICE", health.role)

        repository.setSetting("sync_daemon_paused", "true")
        val pausedResp = client.get("http://127.0.0.1:$testPort/api/v1/health")
        assertEquals(HttpStatusCode.ServiceUnavailable, pausedResp.status)
    }

    @Test
    fun testPublishListingAssignsSkuAndSavesInDb() = runTest {
        val payload = ListingPayload(
            inventoryItemId = "inv_coin_101",
            targetChannel = "DIRECT",
            pricing = ListingPricing(askingPrice = 250.0),
            item = ListingItemDetails(
                title = "1887 Double Florin",
                categoryCode = "COIN",
                countryCode = "GB",
                countryName = "United Kingdom",
                imageHashes = listOf(ListingImageHash(hash = "hash_101", role = "PRIMARY_OBVERSE")),
            ),
        )

        val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
        val resp = client.post("http://127.0.0.1:$testPort/api/v1/listings") {
            contentType(ContentType.Application.Json)
            setBody(bodyPayload)
        }

        assertEquals(HttpStatusCode.Created, resp.status)
        val listingResp = json.decodeFromString(ListingResponse.serializer(), resp.bodyAsText())
        assertEquals("inv_coin_101", listingResp.inventoryItemId)
        assertEquals("COIN-10001", listingResp.sku)
        assertEquals("ACTIVE", listingResp.status)

        // Verify stored in backoffice.db
        val dbRow = repository.getListing("inv_coin_101")
        assertNotNull(dbRow)
        assertEquals("COIN-10001", dbRow.sku)
        assertEquals("ACTIVE", dbRow.listing_status)

        // Verify warehouse tracking updated
        assertEquals("COIN-10001", warehouseGateway.trackedSkus["inv_coin_101"])
        assertEquals("ACTIVE", warehouseGateway.trackedStatuses["inv_coin_101"])
    }

    @Test
    fun testEndListingWithdrawsItem() = runTest {
        // Pre-save listing
        repository.saveListing(
            inventoryItemId = "inv_coin_end",
            storefrontListingId = "lst_local_end",
            sku = "COIN-10002",
            listingStatus = "ACTIVE",
            payloadJson = "{}",
        )

        val resp = client.delete("http://127.0.0.1:$testPort/api/v1/listings/inv_coin_end")
        assertEquals(HttpStatusCode.OK, resp.status)

        val updated = repository.getListing("inv_coin_end")
        assertEquals("ENDED", updated?.listing_status)
        assertEquals("ENDED", warehouseGateway.trackedStatuses["inv_coin_end"])
        assertEquals("OWNED", warehouseGateway.itemStatuses["inv_coin_end"])
    }

    @Test
    fun testEndListingWithdrawsByStorefrontIdWhenOnlyInWarehouse() = runTest {
        warehouseGateway.storefrontIdToItemId["lst_orphan_123"] = "inv_orphan_item"

        val resp = client.delete("http://127.0.0.1:$testPort/api/v1/listings/lst_orphan_123")
        assertEquals(HttpStatusCode.OK, resp.status)

        assertEquals("OWNED", warehouseGateway.itemStatuses["inv_orphan_item"])
        assertEquals("ENDED", warehouseGateway.trackedStatuses["inv_orphan_item"])
    }

    @Test
    fun testEndListingWithdrawsByInventoryItemIdWhenOnlyInWarehouse() = runTest {
        val resp = client.delete("http://127.0.0.1:$testPort/api/v1/listings/inv_warehouse_only")
        assertEquals(HttpStatusCode.OK, resp.status)

        assertEquals("OWNED", warehouseGateway.itemStatuses["inv_warehouse_only"])
        assertEquals("ENDED", warehouseGateway.trackedStatuses["inv_warehouse_only"])
    }

    @Test
    fun testPublishZeroPriceListingRejectedWhenPolicyDisallowed() = runTest {
        repository.setSetting("allow_zero_price_items", "false")
        val payload = ListingPayload(
            inventoryItemId = "inv_coin_zero",
            targetChannel = "DIRECT",
            pricing = ListingPricing(askingPrice = 0.0),
            item = ListingItemDetails(
                title = "Unpriced Specimen",
                categoryCode = "COIN",
            ),
        )

        val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
        val resp = client.post("http://127.0.0.1:$testPort/api/v1/listings") {
            contentType(ContentType.Application.Json)
            setBody(bodyPayload)
        }

        assertEquals(HttpStatusCode.UnprocessableEntity, resp.status)
        assertEquals(null, repository.getListing("inv_coin_zero"))
        assertEquals("FOR_SALE_INVALID", warehouseGateway.itemStatuses["inv_coin_zero"])
    }

    @Test
    fun testPublishListingWithoutImagesRejected() = runTest {
        val payload = ListingPayload(
            inventoryItemId = "inv_coin_no_img",
            targetChannel = "DIRECT",
            pricing = ListingPricing(askingPrice = 25.0),
            item = ListingItemDetails(
                title = "1887 Shilling without Photo",
                categoryCode = "COIN",
                imageHashes = emptyList(),
            ),
        )

        val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
        val resp = client.post("http://127.0.0.1:$testPort/api/v1/listings") {
            contentType(ContentType.Application.Json)
            setBody(bodyPayload)
        }

        assertEquals(HttpStatusCode.UnprocessableEntity, resp.status)
        assertEquals(null, repository.getListing("inv_coin_no_img"))
        assertEquals("FOR_SALE_INVALID", warehouseGateway.itemStatuses["inv_coin_no_img"])
    }

    @Test
    fun testShowWindowRequestCallback() = runTest {
        var callbackFired = false
        server.onShowWindowRequest = {
            callbackFired = true
        }

        val resp = client.post("http://127.0.0.1:$testPort/api/v1/local/show-window")
        assertEquals(HttpStatusCode.OK, resp.status)
        assertTrue(callbackFired)
    }

    @Test
    fun testRejectsBrowserOriginAndSecFetchHeaders() = runTest {
        val originResp = client.get("http://127.0.0.1:$testPort/api/v1/health") {
            header(HttpHeaders.Origin, "https://evil.example")
        }
        assertEquals(HttpStatusCode.Forbidden, originResp.status)

        val secFetchResp = client.get("http://127.0.0.1:$testPort/api/v1/listings") {
            header("Sec-Fetch-Site", "cross-site")
        }
        assertEquals(HttpStatusCode.Forbidden, secFetchResp.status)
    }

    @Test
    fun testRejectsNonLoopbackHostHeader() = runTest {
        val resp = client.get("http://127.0.0.1:$testPort/api/v1/health") {
            header(HttpHeaders.Host, "evil.rebind.attacker:$testPort")
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
    }

    @Test
    fun testEnforcesOptionalLocalIpcTokenWhileExemptingHealthAndShowWindow() = runTest {
        repository.setSetting("local_ipc_token", "secret-ipc-123")

        val healthResp = client.get("http://127.0.0.1:$testPort/api/v1/health")
        assertEquals(HttpStatusCode.OK, healthResp.status)

        val showWindowResp = client.post("http://127.0.0.1:$testPort/api/v1/local/show-window")
        assertEquals(HttpStatusCode.OK, showWindowResp.status)

        val noTokenResp = client.get("http://127.0.0.1:$testPort/api/v1/listings")
        assertEquals(HttpStatusCode.Unauthorized, noTokenResp.status)

        val wrongTokenResp = client.get("http://127.0.0.1:$testPort/api/v1/listings") {
            header(HttpHeaders.Authorization, "Bearer wrong-token")
        }
        assertEquals(HttpStatusCode.Unauthorized, wrongTokenResp.status)

        val validTokenResp = client.get("http://127.0.0.1:$testPort/api/v1/listings") {
            header(HttpHeaders.Authorization, "Bearer secret-ipc-123")
        }
        assertEquals(HttpStatusCode.OK, validTokenResp.status)
    }

    @Test
    fun testPostListingPersistsIsoTimestampForLastSyncedAt() = runTest {
        val payload = ListingPayload(
            inventoryItemId = "inv_iso_sync_1",
            targetChannel = "showcase",
            pricing = ListingPricing(askingPrice = 42.0, currency = "GBP"),
            item = ListingItemDetails(
                title = "1887 Queen Victoria Shilling",
                imageHashes = listOf(ListingImageHash(hash = "abc123def456")),
            ),
        )
        val resp = client.post("http://127.0.0.1:$testPort/api/v1/listings") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ListingPayload.serializer(), payload))
        }
        assertEquals(HttpStatusCode.Created, resp.status)
        val listingResp = json.decodeFromString(ListingResponse.serializer(), resp.bodyAsText())
        val saved = repository.getListing("inv_iso_sync_1")
        assertNotNull(saved)
        val syncedAt = saved.last_synced_at
        assertNotNull(syncedAt)
        assertTrue(syncedAt != listingResp.storefrontListingId)
        assertTrue(Regex("""\d{4}-\d{2}-\d{2}T.*""").matches(syncedAt))
    }

    @Test
    fun testStorefrontApiClientUpgradesNonLoopbackHttpToHttpsAndKeepsLoopback() {
        val apiClient = StorefrontApiClient()
        assertEquals("https://shop.example.com", apiClient.resolveBaseUrl("http://shop.example.com/"))
        assertEquals("http://127.0.0.1:8090", apiClient.resolveBaseUrl("http://127.0.0.1:8090/"))
        assertEquals("http://localhost:3000", apiClient.resolveBaseUrl("http://localhost:3000"))
    }

    private class TestWarehouseGateway : WarehouseGateway {
        val trackedSkus = mutableMapOf<String, String>()
        val trackedStatuses = mutableMapOf<String, String>()
        val itemStatuses = mutableMapOf<String, String>()
        val storefrontIdToItemId = mutableMapOf<String, String>()

        override suspend fun findItemIdByStorefrontOrSku(identifier: String): String? = storefrontIdToItemId[identifier]

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean {
            itemStatuses[inventoryItemId] = status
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
        ): Boolean {
            if (sku != null) trackedSkus[inventoryItemId] = sku
            trackedStatuses[inventoryItemId] = status
            return true
        }
    }
}
