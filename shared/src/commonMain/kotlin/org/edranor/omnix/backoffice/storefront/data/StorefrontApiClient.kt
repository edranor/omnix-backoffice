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

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.BatchListingRequest
import org.edranor.omnix.backoffice.storefront.domain.BatchListingResponse
import org.edranor.omnix.backoffice.storefront.domain.CapabilitiesListResponse
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.OcfDocument
import org.edranor.omnix.backoffice.storefront.domain.OcfMigrationResponse
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckRequest
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.PluginsListResponse
import org.edranor.omnix.backoffice.storefront.domain.PurgeListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.RestoreCustomersRequest
import org.edranor.omnix.backoffice.storefront.domain.RestoreCustomersResponse
import org.edranor.omnix.backoffice.storefront.domain.RestoreOrdersRequest
import org.edranor.omnix.backoffice.storefront.domain.RestoreOrdersResponse
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyRequest
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyResponse
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomersResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrdersResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.SyncAckRequest
import org.edranor.omnix.backoffice.storefront.domain.SyncHeartbeatRequest
import org.edranor.omnix.backoffice.storefront.domain.SyncHeartbeatResponse
import org.edranor.omnix.backoffice.storefront.domain.SyncUpdatesResponse
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginResponse
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto
import org.edranor.omnix.backoffice.storefront.domain.VaultUploadResponseDto

class StorefrontApiClient(
    private val client: HttpClient = HttpClient {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000L
            connectTimeoutMillis = 5_000L
            socketTimeoutMillis = 15_000L
        }
    },
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @kotlin.concurrent.Volatile
    private var upgradedBaseUrls: Map<String, String> = emptyMap()

    fun resolveBaseUrl(url: String): String {
        val raw = url.trim().removeSuffix("/")
        upgradedBaseUrls[raw]?.let { return it }
        if (raw.startsWith("http://", ignoreCase = true)) {
            val host = extractHost(raw)
            if (host != null && !isLoopbackHost(host)) {
                val upgraded = "https://" + raw.substring(7)
                upgradedBaseUrls = upgradedBaseUrls + (raw to upgraded)
                return upgraded
            }
        }
        return raw
    }

    private fun extractScheme(url: String): String? {
        val trimmed = url.trim()
        val idx = trimmed.indexOf("://")
        return if (idx > 0) trimmed.substring(0, idx).lowercase() else null
    }

    private fun extractHost(url: String): String? {
        val trimmed = url.trim()
        val schemeIdx = trimmed.indexOf("://")
        val afterScheme = if (schemeIdx >= 0) trimmed.substring(schemeIdx + 3) else trimmed
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isBlank()) return null
        val hostPart = authority.substringAfterLast('@')
        return if (hostPart.startsWith("[")) {
            hostPart.substringAfter('[').substringBefore(']').lowercase().takeIf { it.isNotBlank() }
        } else {
            hostPart.substringBefore(':').lowercase().takeIf { it.isNotBlank() }
        }
    }

    private fun isLoopbackHost(host: String?): Boolean =
        host in setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")

    private fun normalizeBaseUrl(url: String): String = resolveBaseUrl(url)

    private suspend inline fun executeWithRedirectRetry(
        baseUrl: String,
        crossinline requestBlock: suspend (resolvedBaseUrl: String) -> HttpResponse,
    ): HttpResponse {
        val raw = baseUrl.trim().removeSuffix("/")
        val initialBase = normalizeBaseUrl(raw)
        val response = requestBlock(initialBase)
        if (response.status.value in listOf(301, 302, 307, 308)) {
            val loc = response.headers[HttpHeaders.Location]?.trim().orEmpty()
            val locScheme = extractScheme(loc)
            val initialHost = extractHost(initialBase)
            val locHost = extractHost(loc)
            val isSameHost = initialHost != null && locHost != null && initialHost.equals(locHost, ignoreCase = true)
            val isAllowedProtocol =
                locScheme == "https" ||
                    (locScheme == "http" && isLoopbackHost(initialHost) && extractScheme(initialBase) == "http")
            if (isSameHost && isAllowedProtocol) {
                val schemeEnd = loc.indexOf("://")
                val pathStart = loc.indexOf('/', startIndex = schemeEnd + 3)
                val originBase = (if (pathStart >= 0) loc.substring(0, pathStart) else loc).removeSuffix("/")
                if (locScheme == "https") {
                    upgradedBaseUrls = upgradedBaseUrls + (raw to originBase)
                }
                return requestBlock(originBase)
            }
        }
        return response
    }

    suspend fun getHealth(baseUrl: String, token: String? = null): Result<HealthResponse> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/health") {
                    timeout {
                        requestTimeoutMillis = 4_000L
                        connectTimeoutMillis = 3_000L
                        socketTimeoutMillis = 4_000L
                    }
                    header(HttpHeaders.CacheControl, "no-cache")
                    if (!token.isNullOrBlank()) {
                        header(HttpHeaders.Authorization, "Bearer $token")
                    }
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(HealthResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Health check returned HTTP ${response.status.value}: ${response.status.description}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getCapabilities(baseUrl: String, token: String): Result<List<StoreCapabilities>> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/adapters/capabilities") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText().trim()
                val list = if (bodyText.startsWith("[")) {
                    json.decodeFromString(ListSerializer(StoreCapabilities.serializer()), bodyText)
                } else {
                    val wrapped = json.decodeFromString(CapabilitiesListResponse.serializer(), bodyText)
                    wrapped.adapters.ifEmpty { wrapped.capabilities }
                }
                Result.success(list)
            } else {
                Result.failure(IllegalStateException("Get capabilities failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/storefront") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(StorefrontConfigPayload.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Get storefront config failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        config: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload> {
        return try {
            val bodyPayload = json.encodeToString(StorefrontConfigPayload.serializer(), config)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.put("$resolvedBase/api/v1/storefront") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyPayload)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                if (bodyText.isNotBlank()) {
                    Result.success(json.decodeFromString(StorefrontConfigPayload.serializer(), bodyText))
                } else {
                    Result.success(config)
                }
            } else {
                Result.failure(IllegalStateException("Update storefront config failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkImages(baseUrl: String, token: String, hashes: List<String>): Result<List<String>> {
        if (hashes.isEmpty()) return Result.success(emptyList())
        return try {
            val reqPayload = json.encodeToString(ImagesCheckRequest.serializer(), ImagesCheckRequest(hashes))
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/images/check") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(reqPayload)
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                val resp = json.decodeFromString(ImagesCheckResponse.serializer(), bodyText)
                Result.success(resp.missing)
            } else {
                Result.failure(IllegalStateException("Check images failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit> {
        return try {
            val parsedMime = try {
                ContentType.parse(mimeType)
            } catch (_: Exception) {
                ContentType.Application.OctetStream
            }
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/images") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header("X-Image-Hash", hash)
                    header("X-Image-Sha256", hash)
                    contentType(parsedMime)
                    setBody(bytes)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Upload image failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchImageBytes(
        baseUrl: String,
        pathOrUrl: String,
    ): Result<ByteArray> {
        return try {
            val trimmed = pathOrUrl.trim()
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                val fullUrl = when {
                    trimmed.startsWith("http://", ignoreCase = true) ||
                        trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                    trimmed.startsWith("/") -> "$resolvedBase$trimmed"
                    else -> "$resolvedBase/api/v1/images/$trimmed"
                }
                client.get(fullUrl)
            }
            if (response.status == HttpStatusCode.OK) {
                Result.success(response.body<ByteArray>())
            } else {
                Result.failure(IllegalStateException("Fetch image failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishListing(
        baseUrl: String,
        token: String,
        payload: ListingPayload,
        queueMode: Boolean = false,
    ): Result<ListingResponse> {
        return try {
            val endpoint = if (queueMode) "/api/v1/listings?mode=queue" else "/api/v1/listings"
            val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase$endpoint") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyPayload)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(ListingResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Publish listing failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateListing(
        baseUrl: String,
        token: String,
        listingId: String,
        payload: ListingPayload,
    ): Result<ListingResponse> {
        return try {
            val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.put("$resolvedBase/api/v1/listings/$listingId") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyPayload)
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(ListingResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Update listing failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getListings(
        baseUrl: String,
        token: String,
        status: String? = null,
    ): Result<List<StorefrontRemoteListing>> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/listings") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    if (!status.isNullOrBlank() && !status.equals("all", ignoreCase = true)) {
                        parameter("status", status)
                    }
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                val resp = json.decodeFromString(StorefrontRemoteListingsResponse.serializer(), bodyText)
                Result.success(resp.listings)
            } else {
                Result.failure(IllegalStateException("Fetch listings failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun endListing(
        baseUrl: String,
        token: String,
        listingId: String,
        purge: Boolean = false,
    ): Result<Unit> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.delete("$resolvedBase/api/v1/listings/$listingId") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    if (purge) {
                        parameter("purge", "true")
                    }
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("End listing failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun purgeAllListings(
        baseUrl: String,
        token: String,
        purge: Boolean = true,
        purgeOrders: Boolean = false,
        purgeCustomers: Boolean = false,
    ): Result<PurgeListingsResponse> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.delete("$resolvedBase/api/v1/listings") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    if (purge) {
                        parameter("purge", "true")
                    }
                    if (purgeOrders) {
                        parameter("purgeOrders", "true")
                    }
                    if (purgeCustomers) {
                        parameter("purgeCustomers", "true")
                    }
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                if (bodyText.isNotBlank()) {
                    val decoded = json.decodeFromString(PurgeListingsResponse.serializer(), bodyText)
                    Result.success(decoded)
                } else {
                    Result.success(PurgeListingsResponse())
                }
            } else {
                Result.failure(IllegalStateException("Purge listings failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun purgeAllOrders(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.delete("$resolvedBase/api/v1/orders?purge=true") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                val cleared = if (bodyText.isNotBlank()) {
                    try {
                        val parsed = json.decodeFromString(PurgeListingsResponse.serializer(), bodyText)
                        parsed.clearedOrdersCount
                    } catch (_: Exception) {
                        0
                    }
                } else 0
                Result.success(cleared)
            } else {
                Result.failure(IllegalStateException("Purge orders failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun purgeAllCustomers(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.delete("$resolvedBase/api/v1/customers?purge=true") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                val cleared = if (bodyText.isNotBlank()) {
                    try {
                        val parsed = json.decodeFromString(PurgeListingsResponse.serializer(), bodyText)
                        parsed.clearedCustomersCount
                    } catch (_: Exception) {
                        0
                    }
                } else 0
                Result.success(cleared)
            } else {
                Result.failure(IllegalStateException("Purge customers failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun publishListingsBatch(
        baseUrl: String,
        token: String,
        payloads: List<ListingPayload>,
    ): Result<BatchListingResponse> {
        if (payloads.isEmpty()) {
            return Result.success(BatchListingResponse(total = 0, successful = 0, failed = 0))
        }
        return try {
            val req = BatchListingRequest(listings = payloads)
            val bodyPayload = json.encodeToString(BatchListingRequest.serializer(), req)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/listings/batch") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyPayload)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(BatchListingResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Batch publish failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun pullUpdates(
        baseUrl: String,
        token: String,
        sinceCursor: String? = null,
    ): Result<SyncUpdatesResponse> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/sync/updates") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    if (!sinceCursor.isNullOrBlank()) {
                        parameter("since", sinceCursor)
                    }
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(SyncUpdatesResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Pull updates failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun ackUpdates(
        baseUrl: String,
        token: String,
        cursor: String,
    ): Result<Unit> {
        return try {
            val reqPayload = json.encodeToString(SyncAckRequest.serializer(), SyncAckRequest(cursor))
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/sync/ack") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(reqPayload)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Ack updates failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/customers") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                val resp = json.decodeFromString(StorefrontCustomersResponse.serializer(), bodyText)
                Result.success(resp.customers)
            } else {
                Result.failure(IllegalStateException("Get customers failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit> {
        return try {
            val bodyStr = json.encodeToString(UpdateStorefrontCustomerRequest.serializer(), request)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.patch("$resolvedBase/api/v1/customers") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyStr)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Update customer failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getOrders(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontOrderDto>> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/orders") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                val resp = json.decodeFromString(StorefrontOrdersResponse.serializer(), bodyText)
                Result.success(resp.orders)
            } else {
                Result.failure(IllegalStateException("Get orders failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit> {
        return try {
            val bodyStr = json.encodeToString(UpdateStorefrontOrderRequest.serializer(), request)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.patch("$resolvedBase/api/v1/orders") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(bodyStr)
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Update order failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun restoreCustomers(
        baseUrl: String,
        token: String,
        customers: List<StorefrontCustomerDto>,
    ): Result<RestoreCustomersResponse> {
        if (customers.isEmpty()) {
            return Result.success(RestoreCustomersResponse(upsertedCount = 0, addressCount = 0, status = "OK"))
        }
        return try {
            var totalUpserted = 0
            var totalAddresses = 0
            for (chunk in customers.chunked(50)) {
                val bodyStr = json.encodeToString(
                    RestoreCustomersRequest.serializer(),
                    RestoreCustomersRequest(customers = chunk),
                )
                val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                    client.post("$resolvedBase/api/v1/customers") {
                        header(HttpHeaders.Authorization, "Bearer $token")
                        contentType(ContentType.Application.Json)
                        setBody(bodyStr)
                    }
                }
                if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.Created) {
                    return Result.failure(
                        IllegalStateException("Restore customers failed with HTTP ${response.status.value}: ${response.bodyAsText()}"),
                    )
                }
                val parsed = json.decodeFromString(RestoreCustomersResponse.serializer(), response.bodyAsText())
                totalUpserted += parsed.upsertedCount
                totalAddresses += parsed.addressCount
            }
            Result.success(
                RestoreCustomersResponse(
                    upsertedCount = totalUpserted,
                    addressCount = totalAddresses,
                    status = "OK",
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun restoreOrders(
        baseUrl: String,
        token: String,
        orders: List<StorefrontOrderDto>,
    ): Result<RestoreOrdersResponse> {
        if (orders.isEmpty()) {
            return Result.success(RestoreOrdersResponse(upsertedCount = 0, itemCount = 0, status = "OK"))
        }
        return try {
            var totalUpserted = 0
            var totalItems = 0
            for (chunk in orders.chunked(50)) {
                val bodyStr = json.encodeToString(
                    RestoreOrdersRequest.serializer(),
                    RestoreOrdersRequest(orders = chunk),
                )
                val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                    client.post("$resolvedBase/api/v1/orders") {
                        header(HttpHeaders.Authorization, "Bearer $token")
                        contentType(ContentType.Application.Json)
                        setBody(bodyStr)
                    }
                }
                if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.Created) {
                    return Result.failure(
                        IllegalStateException("Restore orders failed with HTTP ${response.status.value}: ${response.bodyAsText()}"),
                    )
                }
                val parsed = json.decodeFromString(RestoreOrdersResponse.serializer(), response.bodyAsText())
                totalUpserted += parsed.upsertedCount
                totalItems += parsed.itemCount
            }
            Result.success(
                RestoreOrdersResponse(
                    upsertedCount = totalUpserted,
                    itemCount = totalItems,
                    status = "OK",
                ),
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun postOcfChunkWithFallback(
        baseUrl: String,
        token: String,
        body: String,
    ): HttpResponse {
        val primary = executeWithRedirectRetry(baseUrl) { resolvedBase ->
            client.post("$resolvedBase/api/v1/migration/ocf") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
        if (primary.status != HttpStatusCode.NotFound) {
            return primary
        }
        // Fallback for older Storefront instances that only expose the legacy endpoint
        return executeWithRedirectRetry(baseUrl) { resolvedBase ->
            client.post("$resolvedBase/api/v1/migration/drupal") {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }
    }

    suspend fun importOcfArchive(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse> {
        return try {
            val parsed = try {
                if (rawJson.length > 200_000) {
                    OcfArchiveParser.parse(rawJson)
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
            val allOrders = parsed?.orders.orEmpty()
            if (parsed != null && allOrders.size > 15) {
                var totalCust = 0
                var totalOrd = 0
                var totalItems = 0
                var anyPagesUpdated = false
                val chunks = allOrders.chunked(15)
                for ((idx, chunk) in chunks.withIndex()) {
                    val chunkPayload = OcfDocument(
                        format = parsed.format ?: "omnix_common_v1",
                        version = parsed.version ?: "1.0",
                        source = parsed.source,
                        exportedAt = parsed.exportedAt,
                        items = if (idx == 0) parsed.items else emptyList(),
                        customers = if (idx == 0) parsed.customers.filter { it.email.isNotBlank() } else emptyList(),
                        orders = chunk,
                        pages = if (idx == 0) parsed.pages else null,
                    )
                    val chunkBody = json.encodeToString(OcfDocument.serializer(), chunkPayload)
                    val response = postOcfChunkWithFallback(baseUrl, token, chunkBody)
                    if (response.status != HttpStatusCode.OK && response.status != HttpStatusCode.Created) {
                        return Result.failure(
                            IllegalStateException("OCF import failed with HTTP ${response.status.value}: ${response.bodyAsText()}"),
                        )
                    }
                    val resObj = json.decodeFromString(OcfMigrationResponse.serializer(), response.bodyAsText())
                    totalCust += resObj.importedCustomers
                    totalOrd += resObj.importedOrders
                    totalItems += resObj.importedItems
                    anyPagesUpdated = anyPagesUpdated || resObj.updatedPages
                }
                return Result.success(
                    OcfMigrationResponse(
                        status = "IMPORTED",
                        format = parsed.format ?: "omnix_common_v1",
                        importedCustomers = totalCust,
                        importedOrders = totalOrd,
                        importedItems = totalItems,
                        updatedPages = anyPagesUpdated,
                    ),
                )
            }

            val response = postOcfChunkWithFallback(baseUrl, token, rawJson)
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                Result.success(json.decodeFromString(OcfMigrationResponse.serializer(), response.bodyAsText()))
            } else {
                Result.failure(
                    IllegalStateException("OCF import failed with HTTP ${response.status.value}: ${response.bodyAsText()}"),
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPlugins(
        baseUrl: String,
        token: String,
    ): Result<List<PluginStateDto>> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/plugins") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val body = response.bodyAsText()
                val parsed = json.decodeFromString(PluginsListResponse.serializer(), body)
                Result.success(parsed.plugins)
            } else {
                Result.failure(IllegalStateException("GET /api/v1/plugins failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updatePlugin(
        baseUrl: String,
        token: String,
        request: UpdatePluginRequest,
    ): Result<PluginStateDto> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.put("$resolvedBase/api/v1/plugins") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(UpdatePluginRequest.serializer(), request))
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val body = response.bodyAsText()
                val parsed = json.decodeFromString(UpdatePluginResponse.serializer(), body)
                if (parsed.success && parsed.plugin != null) {
                    Result.success(parsed.plugin)
                } else {
                    Result.failure(IllegalStateException(parsed.message ?: "Failed to update plugin."))
                }
            } else {
                Result.failure(IllegalStateException("PUT /api/v1/plugins failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun sendTestEmail(
        baseUrl: String,
        token: String,
        recipient: String,
    ): Result<String> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/system/test-email") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody("""{"recipient":"${recipient.trim()}"}""")
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK) {
                val msg = try {
                    json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content ?: body
                } catch (_: Exception) {
                    body
                }
                Result.success(msg)
            } else {
                val errMsg = if (body.contains("<html", ignoreCase = true) || body.contains("<!doctype", ignoreCase = true)) {
                    if (response.status == HttpStatusCode.NotFound) {
                        "Endpoint not found (HTTP 404). Storefront changes are not deployed yet."
                    } else {
                        "Server returned HTTP ${response.status.value} (${response.status.description})."
                    }
                } else {
                    try {
                        val elem = json.parseToJsonElement(body).jsonObject
                        elem["message"]?.jsonPrimitive?.content
                            ?: elem["error"]?.jsonPrimitive?.content
                            ?: "HTTP ${response.status.value}: ${body.take(200)}"
                    } catch (_: Exception) {
                        if (body.isBlank()) {
                            "HTTP ${response.status.value}: ${response.status.description}"
                        } else {
                            "HTTP ${response.status.value}: ${body.take(200)}"
                        }
                    }
                }
                Result.failure(IllegalStateException(errMsg))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractErrorMessage(status: HttpStatusCode, body: String): String {
        if (body.contains("<html", ignoreCase = true) || body.contains("<!doctype", ignoreCase = true)) {
            return if (status == HttpStatusCode.NotFound) {
                "Endpoint not found (HTTP 404). Storefront changes may not be deployed yet."
            } else {
                "Server returned HTTP ${status.value} (${status.description})."
            }
        }
        return try {
            val elem = json.parseToJsonElement(body).jsonObject
            elem["message"]?.jsonPrimitive?.content
                ?: elem["error"]?.jsonPrimitive?.content
                ?: "HTTP ${status.value}: ${body.take(200)}"
        } catch (_: Exception) {
            if (body.isBlank()) {
                "HTTP ${status.value}: ${status.description}"
            } else {
                "HTTP ${status.value}: ${body.take(200)}"
            }
        }
    }

    suspend fun getApiKeysStatus(
        baseUrl: String,
        token: String,
        ensurePulseKey: Boolean = true,
    ): Result<ApiKeysStatusResponse> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/auth/keys") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                    parameter("ensurePulseKey", ensurePulseKey.toString())
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK) {
                Result.success(json.decodeFromString(ApiKeysStatusResponse.serializer(), body))
            } else {
                Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rotateApiKey(
        baseUrl: String,
        token: String,
        target: String,
        newKey: String? = null,
    ): Result<RotateApiKeyResponse> {
        return try {
            val payload = json.encodeToString(
                RotateApiKeyRequest.serializer(),
                RotateApiKeyRequest(target = target, newKey = newKey),
            )
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/auth/keys") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK) {
                Result.success(json.decodeFromString(RotateApiKeyResponse.serializer(), body))
            } else {
                Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun postSyncHeartbeat(
        baseUrl: String,
        token: String,
        request: SyncHeartbeatRequest,
    ): Result<SyncHeartbeatResponse> {
        return try {
            val payload = json.encodeToString(SyncHeartbeatRequest.serializer(), request)
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.post("$resolvedBase/api/v1/sync/heartbeat") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK) {
                Result.success(json.decodeFromString(SyncHeartbeatResponse.serializer(), body))
            } else {
                Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto> {
        val magic = "OMNIXBAK".encodeToByteArray()
        if (encryptedBytes.size < magic.size || !encryptedBytes.copyOfRange(0, magic.size).contentEquals(magic)) {
            return Result.failure(
                IllegalArgumentException("Storefront Vault only accepts client-side encrypted .omnixbak archives."),
            )
        }
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.put("$resolvedBase/api/v1/backup/vault") {
                    timeout {
                        requestTimeoutMillis = 60_000L
                        socketTimeoutMillis = 60_000L
                    }
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                    header("X-Backup-Sha256", sha256Hex)
                    header("X-Backup-Key-Fingerprint", keyFingerprint)
                    contentType(ContentType.Application.OctetStream)
                    setBody(encryptedBytes)
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                if (body.isBlank()) {
                    Result.success(
                        VaultUploadResponseDto(
                            status = "ok",
                            sizeBytes = encryptedBytes.size.toLong(),
                            sha256 = sha256Hex,
                        ),
                    )
                } else {
                    Result.success(json.decodeFromString(VaultUploadResponseDto.serializer(), body))
                }
            } else {
                Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getVaultStatus(
        baseUrl: String,
        token: String,
    ): Result<VaultSnapshotStatusDto> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/backup/vault/status") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                }
            }
            val body = response.bodyAsText()
            if (response.status == HttpStatusCode.OK) {
                Result.success(json.decodeFromString(VaultSnapshotStatusDto.serializer(), body))
            } else {
                Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadLatestVaultBackup(
        baseUrl: String,
        token: String,
    ): Result<ByteArray> {
        return try {
            val response: HttpResponse = executeWithRedirectRetry(baseUrl) { resolvedBase ->
                client.get("$resolvedBase/api/v1/backup/vault/latest") {
                    timeout {
                        requestTimeoutMillis = 60_000L
                        socketTimeoutMillis = 60_000L
                    }
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header(HttpHeaders.CacheControl, "no-cache")
                }
            }
            if (response.status == HttpStatusCode.OK) {
                val bytes = response.body<ByteArray>()
                val magic = "OMNIXBAK".encodeToByteArray()
                if (bytes.size < magic.size || !bytes.copyOfRange(0, magic.size).contentEquals(magic)) {
                    return Result.failure(
                        IllegalStateException("Downloaded vault payload is not a valid encrypted .omnixbak archive."),
                    )
                }
                Result.success(bytes)
            } else {
                val errBody = try { response.bodyAsText() } catch (_: Exception) { "" }
                Result.failure(IllegalStateException(extractErrorMessage(response.status, errBody)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listenToSyncStream(
        baseUrl: String,
        token: String,
        onSyncSignal: suspend () -> Unit,
    ) {
        val url = "${normalizeBaseUrl(baseUrl)}/api/v1/sync/stream"
        client.prepareGet(url) {
            timeout {
                requestTimeoutMillis = Long.MAX_VALUE
                connectTimeoutMillis = 5_000L
                socketTimeoutMillis = 60_000L
            }
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "text/event-stream")
            header(HttpHeaders.CacheControl, "no-cache")
        }.execute { response ->
            if (response.status == HttpStatusCode.OK) {
                val channel = response.bodyAsChannel()
                while (!channel.isClosedForRead) {
                    val line = channel.readUTF8Line() ?: break
                    if (line.startsWith("data:") && !line.contains("\"PING\"")) {
                        onSyncSignal()
                    }
                }
            }
        }
    }

    fun close() {
        client.close()
    }
}
