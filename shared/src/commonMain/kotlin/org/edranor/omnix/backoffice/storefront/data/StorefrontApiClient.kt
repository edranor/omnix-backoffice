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
import org.edranor.omnix.backoffice.platform.PlatformCollections
import org.edranor.omnix.backoffice.util.BackofficeJson

@Serializable
private data class TestEmailRequest(
    val recipient: String,
)

class StorefrontApiClient(
    internal val client: HttpClient = HttpClient {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000L
            connectTimeoutMillis = 5_000L
            socketTimeoutMillis = 15_000L
        }
    },
) {
    internal val json = BackofficeJson.Default

    private val upgradedBaseUrls = PlatformCollections.createConcurrentMap<String, String>()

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

    internal fun normalizeBaseUrl(url: String): String = resolveBaseUrl(url)

    internal suspend inline fun <T> runApiCall(block: suspend () -> Result<T>): Result<T> {
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal suspend inline fun executeWithRedirectRetry(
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

    internal suspend fun executeRequest(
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

    internal suspend fun safeBodyAsText(response: HttpResponse): String {
        return try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontApiClient", "Failed to read HTTP response body: ${e.message ?: e::class.simpleName}", e)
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
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("StorefrontApiClient", "Non-JSON error response body for HTTP ${status.value}: ${e.message ?: e::class.simpleName}")
            if (body.isBlank()) {
                "HTTP ${status.value}: ${status.description}"
            } else {
                "HTTP ${status.value}: ${body.take(200)}"
            }
        }
    }

    internal fun buildHttpFailure(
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

    internal suspend fun <Res> requestDecoded(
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

    internal suspend fun <Req, Res> requestJson(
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

    internal suspend fun requestUnit(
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

    internal suspend fun <Req> requestUnitJson(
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
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.debug("StorefrontApiClient", "Non-JSON test-email response body: ${e.message ?: e::class.simpleName}")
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



    suspend fun checkImages(baseUrl: String, token: String, hashes: List<String>): Result<List<String>> =
        checkImagesImpl(baseUrl, token, hashes)

    suspend fun uploadImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit> =
        uploadImageImpl(baseUrl, token, hash, bytes, mimeType)

    suspend fun fetchImageBytes(
        baseUrl: String,
        pathOrUrl: String,
    ): Result<ByteArray> =
        fetchImageBytesImpl(baseUrl, pathOrUrl)

    suspend fun publishListing(
        baseUrl: String,
        token: String,
        payload: ListingPayload,
        queueMode: Boolean = false,
    ): Result<ListingResponse> =
        publishListingImpl(baseUrl, token, payload, queueMode)

    suspend fun updateListing(
        baseUrl: String,
        token: String,
        listingId: String,
        payload: ListingPayload,
    ): Result<ListingResponse> =
        updateListingImpl(baseUrl, token, listingId, payload)

    suspend fun getListings(
        baseUrl: String,
        token: String,
        status: String? = null,
    ): Result<List<StorefrontRemoteListing>> =
        getListingsImpl(baseUrl, token, status)

    suspend fun endListing(
        baseUrl: String,
        token: String,
        listingId: String,
        purge: Boolean = false,
    ): Result<Unit> =
        endListingImpl(baseUrl, token, listingId, purge)

    suspend fun purgeAllListings(
        baseUrl: String,
        token: String,
        purge: Boolean = true,
        purgeOrders: Boolean = false,
        purgeCustomers: Boolean = false,
    ): Result<PurgeListingsResponse> =
        purgeAllListingsImpl(baseUrl, token, purge, purgeOrders, purgeCustomers)

    suspend fun purgeAllOrders(
        baseUrl: String,
        token: String,
    ): Result<Int> =
        purgeAllOrdersImpl(baseUrl, token)

    suspend fun purgeAllCustomers(
        baseUrl: String,
        token: String,
    ): Result<Int> =
        purgeAllCustomersImpl(baseUrl, token)

    suspend fun publishListingsBatch(
        baseUrl: String,
        token: String,
        payloads: List<ListingPayload>,
    ): Result<BatchListingResponse> =
        publishListingsBatchImpl(baseUrl, token, payloads)

    suspend fun pullUpdates(
        baseUrl: String,
        token: String,
        sinceCursor: String? = null,
    ): Result<SyncUpdatesResponse> =
        pullUpdatesImpl(baseUrl, token, sinceCursor)

    suspend fun ackUpdates(
        baseUrl: String,
        token: String,
        cursor: String,
    ): Result<Unit> =
        ackUpdatesImpl(baseUrl, token, cursor)

    suspend fun postSyncHeartbeat(
        baseUrl: String,
        token: String,
        request: SyncHeartbeatRequest,
    ): Result<SyncHeartbeatResponse> =
        postSyncHeartbeatImpl(baseUrl, token, request)

    suspend fun listenToSyncStream(
        baseUrl: String,
        token: String,
        onSyncSignal: suspend () -> Unit,
    ) = listenToSyncStreamImpl(baseUrl, token, onSyncSignal)

    suspend fun getCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> =
        getCustomersImpl(baseUrl, token)

    suspend fun updateCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit> =
        updateCustomerImpl(baseUrl, token, request)

    suspend fun getOrders(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontOrderDto>> =
        getOrdersImpl(baseUrl, token)

    suspend fun updateOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit> =
        updateOrderImpl(baseUrl, token, request)

    suspend fun restoreCustomers(
        baseUrl: String,
        token: String,
        customers: List<StorefrontCustomerDto>,
    ): Result<RestoreCustomersResponse> =
        restoreCustomersImpl(baseUrl, token, customers)

    suspend fun restoreOrders(
        baseUrl: String,
        token: String,
        orders: List<StorefrontOrderDto>,
    ): Result<RestoreOrdersResponse> =
        restoreOrdersImpl(baseUrl, token, orders)

    suspend fun importOcfArchive(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse> =
        importOcfArchiveImpl(baseUrl, token, rawJson)

    suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto> =
        uploadVaultBackupImpl(baseUrl, token, encryptedBytes, sha256Hex, keyFingerprint)

    suspend fun getVaultStatus(
        baseUrl: String,
        token: String,
    ): Result<VaultSnapshotStatusDto> =
        getVaultStatusImpl(baseUrl, token)

    suspend fun downloadLatestVaultBackup(
        baseUrl: String,
        token: String,
    ): Result<ByteArray> =
        downloadLatestVaultBackupImpl(baseUrl, token)

    fun close() {
        client.close()
    }

    internal fun hasValidVaultMagic(bytes: ByteArray): Boolean =
        bytes.size >= VAULT_MAGIC.size && bytes.copyOfRange(0, VAULT_MAGIC.size).contentEquals(VAULT_MAGIC)

    internal companion object {
        val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "::1", "10.0.2.2")
        val REDIRECT_STATUS_CODES = setOf(301, 302, 307, 308)
    }
}


internal val STATUS_OK_ONLY = setOf(HttpStatusCode.OK)
internal val STATUS_OK_OR_CREATED = setOf(HttpStatusCode.OK, HttpStatusCode.Created)
internal val STATUS_OK_OR_NO_CONTENT = setOf(HttpStatusCode.OK, HttpStatusCode.NoContent)
internal val VAULT_MAGIC = "OMNIXBAK".encodeToByteArray()
