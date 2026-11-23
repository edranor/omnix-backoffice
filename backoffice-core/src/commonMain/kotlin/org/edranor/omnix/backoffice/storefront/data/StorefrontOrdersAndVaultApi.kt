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

internal suspend fun StorefrontApiClient.getCustomersImpl(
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

internal suspend fun StorefrontApiClient.updateCustomerImpl(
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

internal suspend fun StorefrontApiClient.getOrdersImpl(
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

internal suspend fun StorefrontApiClient.updateOrderImpl(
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

internal suspend fun StorefrontApiClient.restoreCustomersImpl(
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

internal suspend fun StorefrontApiClient.restoreOrdersImpl(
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

private suspend fun StorefrontApiClient.postOcfChunkWithFallback(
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

internal suspend fun StorefrontApiClient.importOcfArchiveImpl(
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("StorefrontOrdersApi", "Failed to pre-parse large OCF archive for chunked upload; sending raw payload: ${e.message ?: e::class.simpleName}", e)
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


internal suspend fun StorefrontApiClient.uploadVaultBackupImpl(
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

internal suspend fun StorefrontApiClient.getVaultStatusImpl(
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

internal suspend fun StorefrontApiClient.downloadLatestVaultBackupImpl(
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
