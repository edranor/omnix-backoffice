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

package org.edranor.omnix.backoffice.storefront.data

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.storefront.domain.SyncHeartbeatRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorefrontApiClientTest {

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var apiClient: StorefrontApiClient

    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
        apiClient = StorefrontApiClient()
    }

    @After
    fun tearDown() {
        apiClient.close()
        server.stop(0)
    }

    private class CancellingEngine : HttpClientEngineBase("cancelling-test-engine") {
        override val config: HttpClientEngineConfig = HttpClientEngineConfig()
        override val dispatcher: CoroutineDispatcher = Dispatchers.Unconfined
        override val supportedCapabilities: Set<HttpClientEngineCapability<*>> = setOf(HttpTimeoutCapability)

        @InternalAPI
        override suspend fun execute(data: HttpRequestData): HttpResponseData {
            throw CancellationException("Simulated coroutine cancellation for ${data.url}")
        }
    }

    @Test
    fun testAll32EndpointsPropagateCancellationExceptionInsteadOfSwallowingIntoResultFailure() = runTest {
        val cancellingClient = StorefrontApiClient(
            HttpClient(CancellingEngine()) {
                install(HttpTimeout)
            },
        )
        try {
            val sampleConfig = StorefrontConfigPayload(
                branding = StorefrontBranding(storeName = "Test Shop"),
                contactPage = StorefrontContactPage(),
                termsPage = StorefrontTermsPage(),
            )
            val sampleListing = ListingPayload(
                inventoryItemId = "inv_1",
                pricing = ListingPricing(askingPrice = 10.0),
                item = ListingItemDetails(title = "Test Coin"),
            )
            val sampleCustomer = StorefrontCustomerDto(id = "c1", email = "buyer@example.com")
            val sampleOrder = StorefrontOrderDto(
                id = "o1",
                orderNumber = "ORD-1",
                customerId = "c1",
                customerEmail = "buyer@example.com",
                customerName = "Buyer",
                status = "PAID",
                paymentMethod = "BACS",
                subtotalAmount = 10.0,
                shippingOptionId = "uk_1st",
                shippingLabel = "1st Class",
                shippingAmount = 1.25,
                totalAmount = 11.25,
                createdAt = "2026-11-20T00:00:00Z",
                updatedAt = "2026-11-20T00:00:00Z",
            )
            val validVaultBytes = "OMNIXBAK0123456789".encodeToByteArray()

            val endpoints: List<Pair<String, suspend () -> Any>> = listOf(
                "getHealth" to { cancellingClient.getHealth(baseUrl, "tok") },
                "getStorefrontConfig" to { cancellingClient.getStorefrontConfig(baseUrl, "tok") },
                "updateStorefrontConfig" to { cancellingClient.updateStorefrontConfig(baseUrl, "tok", sampleConfig) },
                "checkImages" to { cancellingClient.checkImages(baseUrl, "tok", listOf("hash1")) },
                "uploadImage" to { cancellingClient.uploadImage(baseUrl, "tok", "hash1", byteArrayOf(1, 2, 3)) },
                "fetchImageBytes" to { cancellingClient.fetchImageBytes(baseUrl, "hash1") },
                "publishListing" to { cancellingClient.publishListing(baseUrl, "tok", sampleListing) },
                "updateListing" to { cancellingClient.updateListing(baseUrl, "tok", "lst_1", sampleListing) },
                "getListings" to { cancellingClient.getListings(baseUrl, "tok") },
                "endListing" to { cancellingClient.endListing(baseUrl, "tok", "lst_1") },
                "purgeAllListings" to { cancellingClient.purgeAllListings(baseUrl, "tok") },
                "purgeAllOrders" to { cancellingClient.purgeAllOrders(baseUrl, "tok") },
                "purgeAllCustomers" to { cancellingClient.purgeAllCustomers(baseUrl, "tok") },
                "publishListingsBatch" to { cancellingClient.publishListingsBatch(baseUrl, "tok", listOf(sampleListing)) },
                "pullUpdates" to { cancellingClient.pullUpdates(baseUrl, "tok") },
                "ackUpdates" to { cancellingClient.ackUpdates(baseUrl, "tok", "cur_1") },
                "getCustomers" to { cancellingClient.getCustomers(baseUrl, "tok") },
                "updateCustomer" to { cancellingClient.updateCustomer(baseUrl, "tok", UpdateStorefrontCustomerRequest(customerId = "c1")) },
                "getOrders" to { cancellingClient.getOrders(baseUrl, "tok") },
                "updateOrder" to { cancellingClient.updateOrder(baseUrl, "tok", UpdateStorefrontOrderRequest(orderId = "o1")) },
                "restoreCustomers" to { cancellingClient.restoreCustomers(baseUrl, "tok", listOf(sampleCustomer)) },
                "restoreOrders" to { cancellingClient.restoreOrders(baseUrl, "tok", listOf(sampleOrder)) },
                "importOcfArchive" to { cancellingClient.importOcfArchive(baseUrl, "tok", """{"format":"omnix_common_v1"}""") },
                "getPlugins" to { cancellingClient.getPlugins(baseUrl, "tok") },
                "updatePlugin" to { cancellingClient.updatePlugin(baseUrl, "tok", UpdatePluginRequest(pluginId = "ship_uk", isEnabled = true)) },
                "sendTestEmail" to { cancellingClient.sendTestEmail(baseUrl, "tok", "test@example.com") },
                "getApiKeysStatus" to { cancellingClient.getApiKeysStatus(baseUrl, "tok") },
                "rotateApiKey" to { cancellingClient.rotateApiKey(baseUrl, "tok", "admin") },
                "postSyncHeartbeat" to { cancellingClient.postSyncHeartbeat(baseUrl, "tok", SyncHeartbeatRequest(syncedAt = "2026-11-20T00:00:00Z")) },
                "uploadVaultBackup" to { cancellingClient.uploadVaultBackup(baseUrl, "tok", validVaultBytes, "sha", "fp") },
                "getVaultStatus" to { cancellingClient.getVaultStatus(baseUrl, "tok") },
                "downloadLatestVaultBackup" to { cancellingClient.downloadLatestVaultBackup(baseUrl, "tok") },
            )

            assertEquals(32, endpoints.size, "Expected all 32 Result-returning endpoints to be verified")
            for ((name, call) in endpoints) {
                assertFailsWith<CancellationException>("Endpoint $name swallowed CancellationException") {
                    call()
                }
            }
        } finally {
            cancellingClient.close()
        }
    }

    @Test
    fun testSendTestEmailSerializesRecipientSafelyWithoutJsonInjection() = runTest {
        val capturedBody = AtomicReference<String>("")
        server.createContext("/api/v1/system/test-email") { ex ->
            capturedBody.set(ex.requestBody.bufferedReader().readText())
            val resp = """{"message":"Test email sent"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }

        val trickyRecipient = """  user"injected":true\test@example.com  """
        val res = apiClient.sendTestEmail(baseUrl, "secret-token", trickyRecipient)
        assertTrue(res.isSuccess, "Expected success, got: ${res.exceptionOrNull()}")
        assertEquals("Test email sent", res.getOrThrow())

        val parsed = json.parseToJsonElement(capturedBody.get()).jsonObject
        assertEquals(setOf("recipient"), parsed.keys, "No injected JSON keys must be present")
        assertEquals("""user"injected":true\test@example.com""", parsed["recipient"]?.jsonPrimitive?.content)
    }

    @Test
    fun testUnifiedErrorFormattingSanitizesHtmlAndExtractsJsonMessages() = runTest {
        server.createContext("/api/v1/listings") { ex ->
            when (ex.requestMethod) {
                "POST" -> {
                    val resp = """{"error":"Duplicate SKU COIN-001"}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(409, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                else -> {
                    val html = "<!DOCTYPE html><html><body><h1>502 Bad Gateway</h1></body></html>".toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/html")
                    ex.sendResponseHeaders(502, html.size.toLong())
                    ex.responseBody.use { it.write(html) }
                }
            }
        }
        server.createContext("/api/v1/customers") { ex ->
            val resp = """{"message":"Invalid bearer token"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(401, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/api/v1/system/test-email") { ex ->
            val html404 = "<html><body>Not Found</body></html>".toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html")
            ex.sendResponseHeaders(404, html404.size.toLong())
            ex.responseBody.use { it.write(html404) }
        }

        val publishErr = apiClient.publishListing(
            baseUrl,
            "tok",
            ListingPayload(
                inventoryItemId = "inv_1",
                pricing = ListingPricing(askingPrice = 10.0),
                item = ListingItemDetails(title = "Coin"),
            ),
        ).exceptionOrNull()?.message.orEmpty()
        assertTrue(publishErr.contains("HTTP 409"), "Expected HTTP 409 in: $publishErr")
        assertTrue(publishErr.contains("Duplicate SKU COIN-001"), "Expected extracted error in: $publishErr")

        val listingsErr = apiClient.getListings(baseUrl, "tok").exceptionOrNull()?.message.orEmpty()
        assertFalse(listingsErr.contains("<html", ignoreCase = true), "Raw HTML must not leak into error: $listingsErr")
        assertTrue(listingsErr.contains("HTTP 502"), "Expected HTTP 502 in: $listingsErr")

        val customersErr = apiClient.getCustomers(baseUrl, "tok").exceptionOrNull()?.message.orEmpty()
        assertTrue(customersErr.contains("HTTP 401"), "Expected HTTP 401 in: $customersErr")
        assertTrue(customersErr.contains("Invalid bearer token"), "Expected server message in: $customersErr")

        val emailErr = apiClient.sendTestEmail(baseUrl, "tok", "a@b.com").exceptionOrNull()?.message.orEmpty()
        assertTrue(emailErr.contains("Endpoint not found (HTTP 404)"), "Expected clean 404 message, got: $emailErr")
        assertFalse(emailErr.contains("<html", ignoreCase = true))
    }

    @Test
    fun testResolveBaseUrlUpgradesNonLoopbackToHttpsConcurrently() = runBlocking {
        assertEquals("http://127.0.0.1:3000", apiClient.resolveBaseUrl("http://127.0.0.1:3000/"))
        assertEquals("http://localhost:8080", apiClient.resolveBaseUrl("http://localhost:8080/"))

        val results = (1..32).map { idx ->
            async(Dispatchers.Default) {
                apiClient.resolveBaseUrl("http://shop-$idx.example.com/")
            }
        }.awaitAll()

        results.forEachIndexed { idx, resolved ->
            assertEquals("https://shop-${idx + 1}.example.com", resolved)
        }
    }

    @Test
    fun testImportOcfArchiveFallsBackToLegacyEndpointOn404() = runTest {
        val legacyHit = AtomicReference(false)
        server.createContext("/api/v1/migration/ocf") { ex ->
            ex.sendResponseHeaders(404, -1)
            ex.close()
        }
        server.createContext("/api/v1/migration/drupal") { ex ->
            legacyHit.set(true)
            val resp = """{"status":"IMPORTED","importedCustomers":2,"importedOrders":3,"importedItems":4,"updatedPages":true}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }

        val res = apiClient.importOcfArchive(baseUrl, "tok", """{"format":"omnix_common_v1"}""")
        assertTrue(res.isSuccess, "Expected fallback success, got: ${res.exceptionOrNull()}")
        assertTrue(legacyHit.get())
        assertEquals(3, res.getOrThrow().importedOrders)
    }

    @Test
    fun testVaultUploadAndDownloadEnforceOmnixbakMagicHeader() = runTest {
        val badUpload = apiClient.uploadVaultBackup(baseUrl, "tok", "NOT_VAULT".encodeToByteArray(), "sha", "fp")
        assertTrue(badUpload.isFailure)
        assertTrue(badUpload.exceptionOrNull() is IllegalArgumentException)

        server.createContext("/api/v1/backup/vault/latest") { ex ->
            val badBytes = "PLAINTEXT_DATA".encodeToByteArray()
            ex.sendResponseHeaders(200, badBytes.size.toLong())
            ex.responseBody.use { it.write(badBytes) }
        }
        val badDownload = apiClient.downloadLatestVaultBackup(baseUrl, "tok")
        assertTrue(badDownload.isFailure)
        assertTrue(badDownload.exceptionOrNull()?.message?.contains(".omnixbak") == true)
    }
}
