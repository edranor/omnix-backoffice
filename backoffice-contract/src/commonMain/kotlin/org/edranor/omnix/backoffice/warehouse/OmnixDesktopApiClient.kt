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

package org.edranor.omnix.backoffice.warehouse

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.domain.OpenInOmnixResult
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger

@Serializable
internal data class OmnixOpenItemRequest(
    val inventoryItemId: String? = null,
    val referenceItemId: String? = null,
    val sku: String? = null,
    val edit: Boolean = true,
)

/**
 * Thrown (wrapped in [Result.failure]) when no Omnix Desktop Embedded API Server is reachable
 * on the local loopback address (`127.0.0.1:<port>`), as opposed to Omnix Desktop responding
 * with a domain/HTTP error (e.g. 404 item not found).
 */
class OmnixDesktopUnreachableException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Pure KMP HTTP client for communicating with the local Omnix Desktop Embedded API Server
 * (`POST http://127.0.0.1:<port>/api/open-item`), matching the browser extension bridge contract.
 */
class OmnixDesktopApiClient(
    private val injectedHttpClient: HttpClient? = null,
    private val ownsHttpClient: Boolean = injectedHttpClient == null,
    private val json: Json = BackofficeJson.Default,
) {
    private val lazyHttpClient: Lazy<HttpClient> = lazy {
        injectedHttpClient ?: createDefaultHttpClient()
    }

    private val httpClient: HttpClient
        get() = lazyHttpClient.value

    companion object {
        const val DEFAULT_PORT: Int = 8765
        private const val LOOPBACK_HOST: String = "127.0.0.1"

        fun createDefaultHttpClient(): HttpClient = HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 3_000L
                requestTimeoutMillis = 5_000L
                socketTimeoutMillis = 5_000L
            }
        }

        /**
         * Strips optional `<dbKey>::<rawItemId>` multi-database namespace prefix used by
         * multi-warehouse scanning so Omnix Desktop receives its native row ID.
         */
        fun stripWarehouseNamespace(rawId: String?): String? {
            val trimmed = rawId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val sepIdx = trimmed.indexOf("::")
            return if (sepIdx >= 0 && sepIdx + 2 < trimmed.length) {
                trimmed.substring(sepIdx + 2).trim().takeIf { it.isNotEmpty() }
            } else {
                trimmed
            }
        }
    }

    fun close() {
        if (ownsHttpClient && lazyHttpClient.isInitialized()) {
            lazyHttpClient.value.close()
        }
    }

    suspend fun openItem(
        port: Int = DEFAULT_PORT,
        inventoryItemId: String? = null,
        referenceItemId: String? = null,
        sku: String? = null,
        edit: Boolean = true,
    ): Result<OpenInOmnixResult> {
        val cleanInvId = stripWarehouseNamespace(inventoryItemId)
        val cleanRefId = stripWarehouseNamespace(referenceItemId)
        val cleanSku = sku?.trim()?.takeIf { it.isNotEmpty() }

        if (cleanInvId == null && cleanRefId == null && cleanSku == null) {
            return Result.failure(IllegalArgumentException("Provide inventoryItemId, referenceItemId, or sku."))
        }

        val targetPort = port.takeIf { it in 1024..65535 } ?: DEFAULT_PORT
        val url = "http://$LOOPBACK_HOST:$targetPort/api/open-item"
        val requestBody = json.encodeToString(
            OmnixOpenItemRequest.serializer(),
            OmnixOpenItemRequest(
                inventoryItemId = cleanInvId,
                referenceItemId = cleanRefId,
                sku = cleanSku,
                edit = edit,
            ),
        )

        return try {
            val response = httpClient.post(url) {
                contentType(ContentType.Application.Json)
                setBody(requestBody)
            }
            val rawText = response.bodyAsText()
            val parsed = try {
                json.decodeFromString(OpenInOmnixResult.serializer(), rawText)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }

            if (!response.status.isSuccess() || parsed == null || !parsed.success) {
                val errMsg = parsed?.error?.takeIf { it.isNotBlank() }
                    ?: "Omnix Desktop returned HTTP ${response.status.value}"
                Result.failure(IllegalStateException(errMsg))
            } else {
                Result.success(parsed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.debug(
                "OmnixDesktopApiClient",
                "Could not reach Omnix Desktop at $url: ${e.message ?: e::class.simpleName}",
            )
            Result.failure(
                OmnixDesktopUnreachableException(
                    "Cannot reach Omnix Desktop on $LOOPBACK_HOST:$targetPort. " +
                        "Make sure Omnix Desktop is running with Local API Server enabled.",
                    e,
                ),
            )
        }
    }
}
