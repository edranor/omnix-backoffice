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
import org.edranor.omnix.backoffice.storefront.domain.BatchListingRequest
import org.edranor.omnix.backoffice.storefront.domain.BatchListingResponse
import org.edranor.omnix.backoffice.storefront.domain.CapabilitiesListResponse
import org.edranor.omnix.backoffice.storefront.domain.DrupalMigrationResponse
import org.edranor.omnix.backoffice.storefront.domain.EbayAdapterConfig
import org.edranor.omnix.backoffice.storefront.domain.EbayVerifyResponse
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckRequest
import org.edranor.omnix.backoffice.storefront.domain.ImagesCheckResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.storefront.domain.PurgeListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomersResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrdersResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListingsResponse
import org.edranor.omnix.backoffice.storefront.domain.SyncAckRequest
import org.edranor.omnix.backoffice.storefront.domain.SyncUpdatesResponse
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontCustomerRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest

class StorefrontApiClient(
    private val client: HttpClient = HttpClient(),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun normalizeBaseUrl(url: String): String = url.trim().removeSuffix("/")

    suspend fun getHealth(baseUrl: String, token: String? = null): Result<HealthResponse> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/health"
            val response: HttpResponse = client.get(url) {
                if (!token.isNullOrBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/adapters/capabilities"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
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

    suspend fun getEbayConfig(baseUrl: String, token: String): Result<EbayAdapterConfig> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/adapters/ebay/config"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(EbayAdapterConfig.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Get eBay config failed with HTTP ${response.status.value}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateEbayConfig(
        baseUrl: String,
        token: String,
        config: EbayAdapterConfig,
    ): Result<EbayAdapterConfig> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/adapters/ebay/config"
            val bodyPayload = json.encodeToString(EbayAdapterConfig.serializer(), config)
            val response: HttpResponse = client.put(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                if (bodyText.isNotBlank()) {
                    Result.success(json.decodeFromString(EbayAdapterConfig.serializer(), bodyText))
                } else {
                    Result.success(config)
                }
            } else {
                Result.failure(IllegalStateException("Update eBay config failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun verifyEbayConfig(
        baseUrl: String,
        token: String,
        config: EbayAdapterConfig,
    ): Result<EbayVerifyResponse> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/adapters/ebay/verify"
            val bodyPayload = json.encodeToString(EbayAdapterConfig.serializer(), config)
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
            }
            if (response.status == HttpStatusCode.OK) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(EbayVerifyResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Verify eBay config failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/storefront"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/storefront"
            val bodyPayload = json.encodeToString(StorefrontConfigPayload.serializer(), config)
            val response: HttpResponse = client.put(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/images/check"
            val reqPayload = json.encodeToString(ImagesCheckRequest.serializer(), ImagesCheckRequest(hashes))
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(reqPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/images"
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                header("X-Image-Hash", hash)
                contentType(
                    try {
                        ContentType.parse(mimeType)
                    } catch (_: Exception) {
                        ContentType.Application.OctetStream
                    }
                )
                setBody(bytes)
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

    suspend fun publishListing(
        baseUrl: String,
        token: String,
        payload: ListingPayload,
        queueMode: Boolean = false,
    ): Result<ListingResponse> {
        return try {
            val endpoint = if (queueMode) "/api/v1/listings?mode=queue" else "/api/v1/listings"
            val url = "${normalizeBaseUrl(baseUrl)}$endpoint"
            val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/listings/$listingId"
            val bodyPayload = json.encodeToString(ListingPayload.serializer(), payload)
            val response: HttpResponse = client.put(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/listings"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                if (!status.isNullOrBlank() && !status.equals("all", ignoreCase = true)) {
                    parameter("status", status)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/listings/$listingId"
            val response: HttpResponse = client.delete(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                if (purge) {
                    parameter("purge", "true")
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
    ): Result<Int> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/listings"
            val response: HttpResponse = client.delete(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                if (purge) {
                    parameter("purge", "true")
                }
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.NoContent) {
                val bodyText = response.bodyAsText()
                if (bodyText.isNotBlank()) {
                    val decoded = json.decodeFromString(PurgeListingsResponse.serializer(), bodyText)
                    Result.success(decoded.clearedCount)
                } else {
                    Result.success(0)
                }
            } else {
                Result.failure(IllegalStateException("Purge listings failed with HTTP ${response.status.value}"))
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/listings/batch"
            val req = BatchListingRequest(listings = payloads)
            val bodyPayload = json.encodeToString(BatchListingRequest.serializer(), req)
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/sync/updates"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                if (!sinceCursor.isNullOrBlank()) {
                    parameter("since", sinceCursor)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/sync/ack"
            val reqPayload = json.encodeToString(SyncAckRequest.serializer(), SyncAckRequest(cursor))
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(reqPayload)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/customers"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/customers"
            val bodyStr = json.encodeToString(UpdateStorefrontCustomerRequest.serializer(), request)
            val response: HttpResponse = client.patch(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyStr)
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/orders"
            val response: HttpResponse = client.get(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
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
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/orders"
            val bodyStr = json.encodeToString(UpdateStorefrontOrderRequest.serializer(), request)
            val response: HttpResponse = client.patch(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(bodyStr)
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

    suspend fun importDrupalArchive(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<DrupalMigrationResponse> {
        return try {
            val url = "${normalizeBaseUrl(baseUrl)}/api/v1/migration/drupal"
            val response: HttpResponse = client.post(url) {
                header(HttpHeaders.Authorization, "Bearer $token")
                contentType(ContentType.Application.Json)
                setBody(rawJson)
            }
            if (response.status == HttpStatusCode.OK || response.status == HttpStatusCode.Created) {
                val bodyText = response.bodyAsText()
                Result.success(json.decodeFromString(DrupalMigrationResponse.serializer(), bodyText))
            } else {
                Result.failure(IllegalStateException("Drupal archive import failed with HTTP ${response.status.value}: ${response.bodyAsText()}"))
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
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "text/event-stream")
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
}
