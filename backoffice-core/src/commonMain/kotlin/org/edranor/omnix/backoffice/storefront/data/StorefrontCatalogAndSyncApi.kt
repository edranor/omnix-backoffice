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

internal suspend fun StorefrontApiClient.checkImagesImpl(baseUrl: String, token: String, hashes: List<String>): Result<List<String>> {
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
        ) {
            timeout {
                requestTimeoutMillis = 30_000L
                socketTimeoutMillis = 30_000L
            }
        }.map { it.missing }
    }

internal suspend fun StorefrontApiClient.uploadImageImpl(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): Result<Unit> {
        val parsedMime = try {
            ContentType.parse(mimeType)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontCatalogApi", "Invalid MIME type '$mimeType', falling back to octet-stream: ${e.message ?: e::class.simpleName}", e)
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
            timeout {
                requestTimeoutMillis = 60_000L
                socketTimeoutMillis = 60_000L
            }
            header("X-Image-Hash", hash)
            header("X-Image-Sha256", hash)
            contentType(parsedMime)
            setBody(bytes)
        }
    }

internal suspend fun StorefrontApiClient.fetchImageBytesImpl(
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

internal suspend fun StorefrontApiClient.publishListingImpl(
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

internal suspend fun StorefrontApiClient.updateListingImpl(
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

internal suspend fun StorefrontApiClient.getListingsImpl(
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

internal suspend fun StorefrontApiClient.endListingImpl(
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

internal suspend fun StorefrontApiClient.purgeAllListingsImpl(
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

internal suspend fun StorefrontApiClient.purgeAllOrdersImpl(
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
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontCatalogApi", "Failed to decode purge orders response count: ${e.message ?: e::class.simpleName}", e)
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

internal suspend fun StorefrontApiClient.purgeAllCustomersImpl(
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
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontCatalogApi", "Failed to decode purge customers response count: ${e.message ?: e::class.simpleName}", e)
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

internal suspend fun StorefrontApiClient.publishListingsBatchImpl(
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
        ) {
            timeout {
                requestTimeoutMillis = 60_000L
                socketTimeoutMillis = 60_000L
            }
        }
    }

internal suspend fun StorefrontApiClient.pullUpdatesImpl(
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

internal suspend fun StorefrontApiClient.ackUpdatesImpl(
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


internal suspend fun StorefrontApiClient.postSyncHeartbeatImpl(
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


internal suspend fun StorefrontApiClient.listenToSyncStreamImpl(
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
