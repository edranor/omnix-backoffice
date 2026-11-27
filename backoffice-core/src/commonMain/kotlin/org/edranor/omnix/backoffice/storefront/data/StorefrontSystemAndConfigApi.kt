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

import io.ktor.client.plugins.timeout
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.PluginsListResponse
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyRequest
import org.edranor.omnix.backoffice.storefront.domain.RotateApiKeyResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginRequest
import org.edranor.omnix.backoffice.storefront.domain.UpdatePluginResponse

@Serializable
private data class TestEmailRequest(
    val recipient: String,
)

internal suspend fun StorefrontApiClient.getHealthImpl(
    baseUrl: String,
    token: String? = null,
): Result<HealthResponse> =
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

internal suspend fun StorefrontApiClient.getStorefrontConfigImpl(
    baseUrl: String,
    token: String,
): Result<StorefrontConfigPayload> =
    requestDecoded(
        baseUrl = baseUrl,
        httpMethod = HttpMethod.Get,
        path = "/api/v1/storefront",
        token = token,
        deserializer = StorefrontConfigPayload.serializer(),
        operation = "Get storefront config",
    )

internal suspend fun StorefrontApiClient.updateStorefrontConfigImpl(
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

internal suspend fun StorefrontApiClient.getPluginsImpl(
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

internal suspend fun StorefrontApiClient.updatePluginImpl(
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
        val plugin = parsed.plugin
        if (parsed.success && plugin != null) {
            plugin
        } else {
            throw IllegalStateException(parsed.message ?: "Failed to update plugin.")
        }
    }

internal suspend fun StorefrontApiClient.sendTestEmailImpl(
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
        } catch (e: CancellationException) {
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

internal suspend fun StorefrontApiClient.getApiKeysStatusImpl(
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

internal suspend fun StorefrontApiClient.rotateApiKeyImpl(
    baseUrl: String,
    token: String,
    target: String,
    newKey: String? = null,
    graceSeconds: Int? = null,
): Result<RotateApiKeyResponse> =
    requestJson(
        baseUrl = baseUrl,
        httpMethod = HttpMethod.Post,
        path = "/api/v1/auth/keys",
        token = token,
        requestSerializer = RotateApiKeyRequest.serializer(),
        requestBody = RotateApiKeyRequest(target = target, newKey = newKey, graceSeconds = graceSeconds),
        responseDeserializer = RotateApiKeyResponse.serializer(),
        noCache = true,
    )
