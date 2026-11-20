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
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.BatchListingRequest
import org.edranor.omnix.backoffice.storefront.domain.BatchListingResponse
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckRequest
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.OcfDocument
import org.edranor.omnix.backoffice.storefront.domain.OcfMigrationResponse
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.PluginsListResponse
import org.edranor.omnix.backoffice.storefront.domain.PurgeListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.RestoreCustomersRequest
import org.edranor.omnix.backoffice.storefront.domain.RestoreCustomersResponse
import org.edranor.omnix.backoffice.storefront.domain.RestoreOrdersRequest
import org.edranor.omnix.backoffice.storefront.domain.RestoreOrdersResponse
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyRequest
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyResponse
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
import java.util.concurrent.ConcurrentHashMap

@Serializable
private data class TestEmailRequest(
    val recipient: String,
)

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

    private val upgradedBaseUrls = ConcurrentHashMap<String, String>()

    fun resolveBaseUrl(url: String): String {
        val raw = url.trim().removeSuffix("/")
        upgradedBaseUrls[raw]?.let { return it }
        if (raw.startsWith("http://", ignoreCase = true)) {
            val host = extractHost(raw)
            if (host != null && !isLoopbackHost(host)) {
                val upgraded = "https://" + raw.substring(7)
                upgradedBaseUrls.putIfAbsent(raw, upgraded)
                return upgradedBaseUrls[raw] ?: upgraded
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
        host in LOOPBACK_HOSTS

    private fun normalizeBaseUrl(url: String): String = resolveBaseUrl(url)

    private suspend inline fun <T> runApiCall(block: suspend () -> Result<T>): Result<T> {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend inline fun executeWithRedirectRetry(
        baseUrl: String,
        crossinline requestBlock: suspend (resolvedBaseUrl: String) -> HttpResponse,
    ): HttpResponse {
        val raw = baseUrl.trim().removeSuffix("/")
        val initialBase = normalizeBaseUrl(raw)
        val response = requestBlock(initialBase)
        if (response.status.value in REDIRECT_STATUS_CODES) {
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
                    upgradedBaseUrls[raw] = originBase
                }
                return requestBlock(originBase)
            }
        }
        return response
    }

    private suspend fun executeRequest(
        baseUrl: String,
        httpMethod: HttpMethod,
        path: String,
        token: String? = null,
        noCache: Boolean = false,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        return executeWithRedirectRetry(baseUrl) { resolvedBase ->
            client.request("$resolvedBase$path") {
                method = httpMethod
                if (!token.isNullOrBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
                if (noCache) {
                    header(HttpHeaders.CacheControl, "no-cache")
                }
                configure()
            }
        }
    }

    private suspend fun safeBodyAsText(response: HttpResponse): String {
        return try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
    }

    internal fun extractErrorMessage(status: HttpStatusCode, body: String): String {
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

    private fun buildHttpFailure(
        operation: String?,
        status: HttpStatusCode,
        body: String,
    ): IllegalStateException {
        val detail = extractErrorMessage(status, body)
        if (operation == null) {
            return IllegalStateException(detail)
        }
        val formatted = if (detail.startsWith("HTTP ") ||
            detail.startsWith("Endpoint not found") ||
            detail.startsWith("Server returned HTTP")
        ) {
            "$operation failed: $detail"
        } else {
            "$operation failed with HTTP ${status.value}: $detail"
        }
        return IllegalStateException(formatted)
    }

    private suspend fun <Res> requestDecoded(
        baseUrl: String,
        httpMethod: HttpMethod,
        path: String,
        token: String?,
        deserializer: DeserializationStrategy<Res>,
        expectedStatuses: Set<HttpStatusCode> = STATUS_OK_ONLY,
        operation: String? = null,
        noCache: Boolean = false,
        blankFallback: (() -> Res)? = null,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Result<Res> = runApiCall {
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = httpMethod,
            path = path,
            token = token,
            noCache = noCache,
            configure = configure,
        )
        val bodyText = safeBodyAsText(response)
        if (response.status in expectedStatuses) {
            if (bodyText.isBlank() && blankFallback != null) {
                Result.success(blankFallback())
            } else {
                Result.success(json.decodeFromString(deserializer, bodyText))
            }
        } else {
            Result.failure(buildHttpFailure(operation, response.status, bodyText))
        }
    }

    private suspend fun <Req, Res> requestJson(
        baseUrl: String,
        httpMethod: HttpMethod,
        path: String,
        token: String,
        requestSerializer: SerializationStrategy<Req>,
        requestBody: Req,
        responseDeserializer: DeserializationStrategy<Res>,
        expectedStatuses: Set<HttpStatusCode> = STATUS_OK_ONLY,
        operation: String? = null,
        noCache: Boolean = false,
        blankFallback: (() -> Res)? = null,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Result<Res> {
        val encodedBody = try {
            json.encodeToString(requestSerializer, requestBody)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return requestDecoded(
            baseUrl = baseUrl,
            httpMethod = httpMethod,
            path = path,
            token = token,
            deserializer = responseDeserializer,
            expectedStatuses = expectedStatuses,
            operation = operation,
            noCache = noCache,
            blankFallback = blankFallback,
        ) {
            contentType(ContentType.Application.Json)
            setBody(encodedBody)
            configure()
        }
    }

    private suspend fun requestUnit(
        baseUrl: String,
        httpMethod: HttpMethod,
        path: String,
        token: String,
        expectedStatuses: Set<HttpStatusCode> = STATUS_OK_OR_NO_CONTENT,
        operation: String? = null,
        noCache: Boolean = false,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): Result<Unit> = runApiCall {
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = httpMethod,
            path = path,
            token = token,
            noCache = noCache,
            configure = configure,
        )
        if (response.status in expectedStatuses) {
            Result.success(Unit)
        } else {
            Result.failure(buildHttpFailure(operation, response.status, safeBodyAsText(response)))
        }
    }

    private suspend fun <Req> requestUnitJson(
        baseUrl: String,
        httpMethod: HttpMethod,
        path: String,
        token: String,
        requestSerializer: SerializationStrategy<Req>,
        requestBody: Req,
        expectedStatuses: Set<HttpStatusCode> = STATUS_OK_OR_NO_CONTENT,
        operation: String? = null,
        noCache: Boolean = false,
    ): Result<Unit> {
        val encodedBody = try {
            json.encodeToString(requestSerializer, requestBody)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }
        return requestUnit(
            baseUrl = baseUrl,
            httpMethod = httpMethod,
            path = path,
            token = token,
            expectedStatuses = expectedStatuses,
            operation = operation,
            noCache = noCache,
        ) {
            contentType(ContentType.Application.Json)
            setBody(encodedBody)
        }
    }

    suspend fun getHealth(baseUrl: String, token: String? = null): Result<HealthResponse> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/health",
            token = token,
            deserializer = HealthResponse.serializer(),
            operation = "Health check",
            noCache = true,
        ) {
            timeout {
                requestTimeoutMillis = 4_000L
                connectTimeoutMillis = 3_000L
                socketTimeoutMillis = 4_000L
            }
        }

    suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/storefront",
            token = token,
            deserializer = StorefrontConfigPayload.serializer(),
            operation = "Get storefront config",
        )

    suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        config: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Put,
            path = "/api/v1/storefront",
            token = token,
            requestSerializer = StorefrontConfigPayload.serializer(),
            requestBody = config,
            responseDeserializer = StorefrontConfigPayload.serializer(),
            expectedStatuses = STATUS_OK_OR_NO_CONTENT,
            operation = "Update storefront config",
            blankFallback = { config },
        )

    suspend fun checkImages(baseUrl: String, token: String, hashes: List<String>): Result<List<String>> {
        if (hashes.isEmpty()) return Result.success(emptyList())
        return requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/images/check",
            token = token,
            requestSerializer = ImagesCheckRequest.serializer(),
            requestBody = ImagesCheckRequest(hashes),
            responseDeserializer = ImagesCheckResponse.serializer(),
            operation = "Check images",
        ).map { it.missing }
    }

    suspend fun uploadImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit> {
        val parsedMime = try {
            ContentType.parse(mimeType)
        } catch (_: Exception) {
            ContentType.Application.OctetStream
        }
        return requestUnit(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/images",
            token = token,
            expectedStatuses = STATUS_OK_OR_CREATED,
            operation = "Upload image",
        ) {
            header("X-Image-Hash", hash)
            header("X-Image-Sha256", hash)
            contentType(parsedMime)
            setBody(bytes)
        }
    }

    suspend fun fetchImageBytes(
        baseUrl: String,
        pathOrUrl: String,
    ): Result<ByteArray> = runApiCall {
        val trimmed = pathOrUrl.trim()
        val response = executeWithRedirectRetry(baseUrl) { resolvedBase ->
            val fullUrl = when {
                trimmed.startsWith("http://", ignoreCase = true) ||
                    trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("/") -> "$resolvedBase$trimmed"
                else -> "$resolvedBase/api/v1/images/$trimmed"
            }
            client.request(fullUrl) { method = HttpMethod.Get }
        }
        if (response.status == HttpStatusCode.OK) {
            Result.success(response.body<ByteArray>())
        } else {
            Result.failure(buildHttpFailure("Fetch image", response.status, safeBodyAsText(response)))
        }
    }

    suspend fun publishListing(
        baseUrl: String,
        token: String,
        payload: ListingPayload,
        queueMode: Boolean = false,
    ): Result<ListingResponse> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = if (queueMode) "/api/v1/listings?mode=queue" else "/api/v1/listings",
            token = token,
            requestSerializer = ListingPayload.serializer(),
            requestBody = payload,
            responseDeserializer = ListingResponse.serializer(),
            expectedStatuses = STATUS_OK_OR_CREATED,
            operation = "Publish listing",
        )

    suspend fun updateListing(
        baseUrl: String,
        token: String,
        listingId: String,
        payload: ListingPayload,
    ): Result<ListingResponse> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Put,
            path = "/api/v1/listings/$listingId",
            token = token,
            requestSerializer = ListingPayload.serializer(),
            requestBody = payload,
            responseDeserializer = ListingResponse.serializer(),
            operation = "Update listing",
        )

    suspend fun getListings(
        baseUrl: String,
        token: String,
        status: String? = null,
    ): Result<List<StorefrontRemoteListing>> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/listings",
            token = token,
            deserializer = StorefrontRemoteListingsResponse.serializer(),
            operation = "Fetch listings",
        ) {
            if (!status.isNullOrBlank() && !status.equals("all", ignoreCase = true)) {
                parameter("status", status)
            }
        }.map { it.listings }

    suspend fun endListing(
        baseUrl: String,
        token: String,
        listingId: String,
        purge: Boolean = false,
    ): Result<Unit> =
        requestUnit(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Delete,
            path = "/api/v1/listings/$listingId",
            token = token,
            operation = "End listing",
        ) {
            contentType(ContentType.Application.Json)
            if (purge) {
                parameter("purge", "true")
            }
        }

    suspend fun purgeAllListings(
        baseUrl: String,
        token: String,
        purge: Boolean = true,
        purgeOrders: Boolean = false,
        purgeCustomers: Boolean = false,
    ): Result<PurgeListingsResponse> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Delete,
            path = "/api/v1/listings",
            token = token,
            deserializer = PurgeListingsResponse.serializer(),
            expectedStatuses = STATUS_OK_OR_NO_CONTENT,
            operation = "Purge listings",
            blankFallback = { PurgeListingsResponse() },
        ) {
            contentType(ContentType.Application.Json)
            if (purge) parameter("purge", "true")
            if (purgeOrders) parameter("purgeOrders", "true")
            if (purgeCustomers) parameter("purgeCustomers", "true")
        }

    suspend fun purgeAllOrders(
        baseUrl: String,
        token: String,
    ): Result<Int> = runApiCall {
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Delete,
            path = "/api/v1/orders?purge=true",
            token = token,
        ) {
            contentType(ContentType.Application.Json)
        }
        val bodyText = safeBodyAsText(response)
        if (response.status in STATUS_OK_OR_NO_CONTENT) {
            val cleared = if (bodyText.isNotBlank()) {
                try {
                    json.decodeFromString(PurgeListingsResponse.serializer(), bodyText).clearedOrdersCount
                } catch (_: Exception) {
                    0
                }
            } else {
                0
            }
            Result.success(cleared)
        } else {
            Result.failure(buildHttpFailure("Purge orders", response.status, bodyText))
        }
    }

    suspend fun purgeAllCustomers(
        baseUrl: String,
        token: String,
    ): Result<Int> = runApiCall {
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Delete,
            path = "/api/v1/customers?purge=true",
            token = token,
        ) {
            contentType(ContentType.Application.Json)
        }
        val bodyText = safeBodyAsText(response)
        if (response.status in STATUS_OK_OR_NO_CONTENT) {
            val cleared = if (bodyText.isNotBlank()) {
                try {
                    json.decodeFromString(PurgeListingsResponse.serializer(), bodyText).clearedCustomersCount
                } catch (_: Exception) {
                    0
                }
            } else {
                0
            }
            Result.success(cleared)
        } else {
            Result.failure(buildHttpFailure("Purge customers", response.status, bodyText))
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
        return requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/listings/batch",
            token = token,
            requestSerializer = BatchListingRequest.serializer(),
            requestBody = BatchListingRequest(listings = payloads),
            responseDeserializer = BatchListingResponse.serializer(),
            expectedStatuses = STATUS_OK_OR_CREATED,
            operation = "Batch publish",
        )
    }

    suspend fun pullUpdates(
        baseUrl: String,
        token: String,
        sinceCursor: String? = null,
    ): Result<SyncUpdatesResponse> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/sync/updates",
            token = token,
            deserializer = SyncUpdatesResponse.serializer(),
            operation = "Pull updates",
        ) {
            if (!sinceCursor.isNullOrBlank()) {
                parameter("since", sinceCursor)
            }
        }

    suspend fun ackUpdates(
        baseUrl: String,
        token: String,
        cursor: String,
    ): Result<Unit> =
        requestUnitJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/sync/ack",
            token = token,
            requestSerializer = SyncAckRequest.serializer(),
            requestBody = SyncAckRequest(cursor),
            operation = "Ack updates",
        )

    suspend fun getCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/customers",
            token = token,
            deserializer = StorefrontCustomersResponse.serializer(),
            operation = "Get customers",
        ).map { it.customers }

    suspend fun updateCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit> =
        requestUnitJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Patch,
            path = "/api/v1/customers",
            token = token,
            requestSerializer = UpdateStorefrontCustomerRequest.serializer(),
            requestBody = request,
            operation = "Update customer",
        )

    suspend fun getOrders(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontOrderDto>> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/orders",
            token = token,
            deserializer = StorefrontOrdersResponse.serializer(),
            operation = "Get orders",
        ).map { it.orders }

    suspend fun updateOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit> =
        requestUnitJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Patch,
            path = "/api/v1/orders",
            token = token,
            requestSerializer = UpdateStorefrontOrderRequest.serializer(),
            requestBody = request,
            operation = "Update order",
        )

    suspend fun restoreCustomers(
        baseUrl: String,
        token: String,
        customers: List<StorefrontCustomerDto>,
    ): Result<RestoreCustomersResponse> {
        if (customers.isEmpty()) {
            return Result.success(RestoreCustomersResponse(upsertedCount = 0, addressCount = 0, status = "OK"))
        }
        return runApiCall {
            var totalUpserted = 0
            var totalAddresses = 0
            for (chunk in customers.chunked(50)) {
                val res = requestJson(
                    baseUrl = baseUrl,
                    httpMethod = HttpMethod.Post,
                    path = "/api/v1/customers",
                    token = token,
                    requestSerializer = RestoreCustomersRequest.serializer(),
                    requestBody = RestoreCustomersRequest(customers = chunk),
                    responseDeserializer = RestoreCustomersResponse.serializer(),
                    expectedStatuses = STATUS_OK_OR_CREATED,
                    operation = "Restore customers",
                )
                val parsed = res.getOrElse { return@runApiCall Result.failure(it) }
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
        return runApiCall {
            var totalUpserted = 0
            var totalItems = 0
            for (chunk in orders.chunked(50)) {
                val res = requestJson(
                    baseUrl = baseUrl,
                    httpMethod = HttpMethod.Post,
                    path = "/api/v1/orders",
                    token = token,
                    requestSerializer = RestoreOrdersRequest.serializer(),
                    requestBody = RestoreOrdersRequest(orders = chunk),
                    responseDeserializer = RestoreOrdersResponse.serializer(),
                    expectedStatuses = STATUS_OK_OR_CREATED,
                    operation = "Restore orders",
                )
                val parsed = res.getOrElse { return@runApiCall Result.failure(it) }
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
        }
    }

    private suspend fun postOcfChunkWithFallback(
        baseUrl: String,
        token: String,
        body: String,
    ): HttpResponse {
        val primary = executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/migration/ocf",
            token = token,
        ) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        if (primary.status != HttpStatusCode.NotFound) {
            return primary
        }
        // Fallback for older Storefront instances that only expose the legacy endpoint
        return executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/migration/drupal",
            token = token,
        ) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }

    suspend fun importOcfArchive(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse> = runApiCall {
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
                val bodyText = safeBodyAsText(response)
                if (response.status !in STATUS_OK_OR_CREATED) {
                    return@runApiCall Result.failure(buildHttpFailure("OCF import", response.status, bodyText))
                }
                val resObj = json.decodeFromString(OcfMigrationResponse.serializer(), bodyText)
                totalCust += resObj.importedCustomers
                totalOrd += resObj.importedOrders
                totalItems += resObj.importedItems
                anyPagesUpdated = anyPagesUpdated || resObj.updatedPages
            }
            return@runApiCall Result.success(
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
        val bodyText = safeBodyAsText(response)
        if (response.status in STATUS_OK_OR_CREATED) {
            Result.success(json.decodeFromString(OcfMigrationResponse.serializer(), bodyText))
        } else {
            Result.failure(buildHttpFailure("OCF import", response.status, bodyText))
        }
    }

    suspend fun getPlugins(
        baseUrl: String,
        token: String,
    ): Result<List<PluginStateDto>> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/plugins",
            token = token,
            deserializer = PluginsListResponse.serializer(),
            operation = "GET /api/v1/plugins",
        ).map { it.plugins }

    suspend fun updatePlugin(
        baseUrl: String,
        token: String,
        request: UpdatePluginRequest,
    ): Result<PluginStateDto> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Put,
            path = "/api/v1/plugins",
            token = token,
            requestSerializer = UpdatePluginRequest.serializer(),
            requestBody = request,
            responseDeserializer = UpdatePluginResponse.serializer(),
            operation = "PUT /api/v1/plugins",
        ).mapCatching { parsed ->
            if (parsed.success && parsed.plugin != null) {
                parsed.plugin
            } else {
                throw IllegalStateException(parsed.message ?: "Failed to update plugin.")
            }
        }

    suspend fun sendTestEmail(
        baseUrl: String,
        token: String,
        recipient: String,
    ): Result<String> = runApiCall {
        val encodedBody = json.encodeToString(
            TestEmailRequest.serializer(),
            TestEmailRequest(recipient = recipient.trim()),
        )
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/system/test-email",
            token = token,
        ) {
            contentType(ContentType.Application.Json)
            setBody(encodedBody)
        }
        val body = safeBodyAsText(response)
        if (response.status == HttpStatusCode.OK) {
            val msg = try {
                json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content ?: body
            } catch (_: Exception) {
                body
            }
            Result.success(msg)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(response.status, body)))
        }
    }

    suspend fun getApiKeysStatus(
        baseUrl: String,
        token: String,
        ensurePulseKey: Boolean = true,
    ): Result<ApiKeysStatusResponse> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/auth/keys",
            token = token,
            deserializer = ApiKeysStatusResponse.serializer(),
            noCache = true,
        ) {
            parameter("ensurePulseKey", ensurePulseKey.toString())
        }

    suspend fun rotateApiKey(
        baseUrl: String,
        token: String,
        target: String,
        newKey: String? = null,
    ): Result<RotateApiKeyResponse> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/auth/keys",
            token = token,
            requestSerializer = RotateApiKeyRequest.serializer(),
            requestBody = RotateApiKeyRequest(target = target, newKey = newKey),
            responseDeserializer = RotateApiKeyResponse.serializer(),
            noCache = true,
        )

    suspend fun postSyncHeartbeat(
        baseUrl: String,
        token: String,
        request: SyncHeartbeatRequest,
    ): Result<SyncHeartbeatResponse> =
        requestJson(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Post,
            path = "/api/v1/sync/heartbeat",
            token = token,
            requestSerializer = SyncHeartbeatRequest.serializer(),
            requestBody = request,
            responseDeserializer = SyncHeartbeatResponse.serializer(),
            noCache = true,
        )

    suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto> {
        if (!hasValidVaultMagic(encryptedBytes)) {
            return Result.failure(
                IllegalArgumentException("Storefront Vault only accepts client-side encrypted .omnixbak archives."),
            )
        }
        return requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Put,
            path = "/api/v1/backup/vault",
            token = token,
            deserializer = VaultUploadResponseDto.serializer(),
            expectedStatuses = STATUS_OK_OR_CREATED,
            noCache = true,
            blankFallback = {
                VaultUploadResponseDto(
                    status = "ok",
                    sizeBytes = encryptedBytes.size.toLong(),
                    sha256 = sha256Hex,
                )
            },
        ) {
            timeout {
                requestTimeoutMillis = 60_000L
                socketTimeoutMillis = 60_000L
            }
            header("X-Backup-Sha256", sha256Hex)
            header("X-Backup-Key-Fingerprint", keyFingerprint)
            contentType(ContentType.Application.OctetStream)
            setBody(encryptedBytes)
        }
    }

    suspend fun getVaultStatus(
        baseUrl: String,
        token: String,
    ): Result<VaultSnapshotStatusDto> =
        requestDecoded(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/backup/vault/status",
            token = token,
            deserializer = VaultSnapshotStatusDto.serializer(),
            noCache = true,
        )

    suspend fun downloadLatestVaultBackup(
        baseUrl: String,
        token: String,
    ): Result<ByteArray> = runApiCall {
        val response = executeRequest(
            baseUrl = baseUrl,
            httpMethod = HttpMethod.Get,
            path = "/api/v1/backup/vault/latest",
            token = token,
            noCache = true,
        ) {
            timeout {
                requestTimeoutMillis = 60_000L
                socketTimeoutMillis = 60_000L
            }
        }
        if (response.status == HttpStatusCode.OK) {
            val bytes = response.body<ByteArray>()
            if (!hasValidVaultMagic(bytes)) {
                return@runApiCall Result.failure(
                    IllegalStateException("Downloaded vault payload is not a valid encrypted .omnixbak archive."),
                )
            }
            Result.success(bytes)
        } else {
            Result.failure(IllegalStateException(extractErrorMessage(response.status, safeBodyAsText(response))))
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

    private fun hasValidVaultMagic(bytes: ByteArray): Boolean =
        bytes.size >= VAULT_MAGIC.size && bytes.copyOfRange(0, VAULT_MAGIC.size).contentEquals(VAULT_MAGIC)

    private companion object {
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")
        val REDIRECT_STATUS_CODES = setOf(301, 302, 307, 308)
        val STATUS_OK_ONLY = setOf(HttpStatusCode.OK)
        val STATUS_OK_OR_CREATED = setOf(HttpStatusCode.OK, HttpStatusCode.Created)
        val STATUS_OK_OR_NO_CONTENT = setOf(HttpStatusCode.OK, HttpStatusCode.NoContent)
        val VAULT_MAGIC = "OMNIXBAK".encodeToByteArray()
    }
}
