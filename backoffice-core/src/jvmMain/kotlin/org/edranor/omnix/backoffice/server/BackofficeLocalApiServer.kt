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

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.BackofficeAppInfo
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.storefront.domain.ListingUpdateOutcome
import org.edranor.omnix.backoffice.storefront.domain.SyncAckRequest
import org.edranor.omnix.backoffice.storefront.domain.SyncEvent
import org.edranor.omnix.backoffice.storefront.domain.SyncUpdatesResponse
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

@Serializable
data class LocalListingDto(
    val inventoryItemId: String,
    val storefrontListingId: String? = null,
    val sku: String,
    val targetChannel: String,
    val listingStatus: String,
    val askingPrice: Double? = null,
    val currency: String,
    val showcaseUrl: String? = null,
    val lastErrorMessage: String? = null,
    val lastSyncedAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class LocalListingsResponse(
    val listings: List<LocalListingDto>,
)

class BackofficeLocalApiServer(
    val port: Int = 8090,
    val host: String = "127.0.0.1",
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient = StorefrontApiClient(),
    private val storefrontBaseUrlProvider: () -> String? = { null },
    private val storefrontTokenProvider: () -> String? = { null },
    var onShowWindowRequest: (() -> Unit)? = null,
    private val engine: BackofficeEngine? = null,
) {
    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default

    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )

    private var server: EmbeddedServer<*, *>? = null

    var allowSameOriginBrowserRequests: Boolean = false

    val isRunning: Boolean
        get() = server != null

    fun ensureLocalIpcToken(): String {
        val existing = repository.getSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN)?.trim().orEmpty()
        if (existing.isNotEmpty()) return existing
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes)
        repository.setSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN, generated)
        return generated
    }

    fun start(wait: Boolean = false) {
        if (server != null) return
        ensureLocalIpcToken()

        server = embeddedServer(CIO, port = port, host = host) {
            install(ContentNegotiation) {
                json(json)
            }
            installLoopbackAndAuthGuard()
            routing {
                registerSystemRoutes()
                registerListingRoutes()
                registerSyncRoutes()
                this@BackofficeLocalApiServer.engine?.let { registerEngineRpcRoutes(it, json) }
            }
        }.start(wait = wait)
    }

    fun startIfAvailable(wait: Boolean = false): Result<Int> {
        return try {
            // Probe port availability synchronously before launching Ktor CIO coroutines
            // so a port collision fails cleanly without spawning an uncaught background BindException.
            ServerSocket().use { probe ->
                probe.reuseAddress = true
                probe.bind(InetSocketAddress(host, port))
            }
            start(wait = wait)
            Result.success(port)
        } catch (e: Exception) {
            try {
                server?.stop(50L, 100L)
            } catch (stopErr: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeLocalApiServer", "Failed to stop local API server after startup error: ${stopErr.message ?: stopErr::class.simpleName}", stopErr)
            }
            server = null
            Result.failure(e)
        }
    }

    private fun Application.installLoopbackAndAuthGuard() {
        val enforceLoopbackHostHeader = host.trim().lowercase() in ALLOWED_LOOPBACK_HOSTS
        intercept(ApplicationCallPipeline.Plugins) {
            if (enforceLoopbackHostHeader) {
                val hostHeader = call.request.headers[HttpHeaders.Host]?.trim().orEmpty()
                val normalizedHost = normalizeLoopbackHostHeader(hostHeader)
                if (normalizedHost !in ALLOWED_LOOPBACK_HOSTS) {
                    call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden Host header"))
                    finish()
                    return@intercept
                }
            }

            val hasBrowserHeader = FORBIDDEN_BROWSER_HEADERS.any { headerName ->
                !call.request.headers[headerName].isNullOrBlank()
            }
            if (hasBrowserHeader) {
                val allowedSameOrigin = allowSameOriginBrowserRequests && isSameOriginBrowserRequest(
                    hostHeader = call.request.headers[HttpHeaders.Host],
                    originHeader = call.request.headers[HttpHeaders.Origin],
                    refererHeader = call.request.headers[HttpHeaders.Referrer],
                    secFetchSiteHeader = call.request.headers["Sec-Fetch-Site"],
                )
                if (!allowedSameOrigin) {
                    call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Browser cross-origin requests are not allowed"))
                    finish()
                    return@intercept
                }
            }

            val requestPath = call.request.path()
            val allowUnauthenticatedShowWindow = enforceLoopbackHostHeader &&
                requestPath == "/api/v1/local/show-window"
            if (requestPath != "/api/v1/health" && !allowUnauthenticatedShowWindow) {
                val configuredToken = repository.getSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN)?.trim().orEmpty()
                val authHeader = call.request.headers[HttpHeaders.Authorization]?.trim().orEmpty()
                val providedToken = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                    authHeader.substring(7).trim()
                } else {
                    ""
                }
                val authorized = configuredToken.isNotEmpty() &&
                    providedToken.isNotEmpty() &&
                    MessageDigest.isEqual(
                        providedToken.toByteArray(Charsets.UTF_8),
                        configuredToken.toByteArray(Charsets.UTF_8),
                    )
                if (!authorized) {
                    call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Unauthorized"))
                    finish()
                    return@intercept
                }
            }
        }
    }

    private fun Route.registerSystemRoutes() {
        get("/api/v1/health") {
            if (repository.isDaemonPaused()) {
                call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    HealthResponse(status = "inactive", role = "BACKOFFICE", version = BackofficeAppInfo.APP_VERSION),
                )
                return@get
            }
            call.respond(
                HttpStatusCode.OK,
                HealthResponse(status = "ok", role = "BACKOFFICE", version = BackofficeAppInfo.APP_VERSION),
            )
        }

        post("/api/v1/local/show-window") {
            val handler = onShowWindowRequest
            if (handler != null) {
                handler.invoke()
                call.respond(HttpStatusCode.OK, mapOf("status" to "ok", "action" to "window_focused"))
            } else {
                call.respond(HttpStatusCode.OK, mapOf("status" to "ok", "action" to "headless_no_window"))
            }
        }
    }

    private fun Route.registerListingRoutes() {
        post("/api/v1/listings") {
            val payload = try {
                call.receive<ListingPayload>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid JSON", "message" to (e.message ?: "")))
                return@post
            }

            val outcome = lifecycleCoordinator.publishListingPayload(
                payload = payload,
                baseUrlOverride = storefrontBaseUrlProvider(),
                tokenOverride = storefrontTokenProvider(),
            )
            when (outcome) {
                is ListingPublishOutcome.Published -> {
                    call.respond(HttpStatusCode.Created, outcome.response)
                }
                is ListingPublishOutcome.ValidationFailed -> {
                    call.respond(
                        HttpStatusCode.UnprocessableEntity,
                        mapOf("error" to "VALIDATION_FAILED", "message" to outcome.message),
                    )
                }
                is ListingPublishOutcome.RemoteRejected -> {
                    call.respond(
                        HttpStatusCode.BadGateway,
                        mapOf("error" to "STOREFRONT_REJECTED", "message" to "Publishing failed: ${outcome.errorDetail}"),
                    )
                }
            }
        }

        put("/api/v1/listings/{id}") {
            val id = call.parameters["id"] ?: ""
            val payload = try {
                call.receive<ListingPayload>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid JSON", "message" to (e.message ?: "")))
                return@put
            }

            val outcome = lifecycleCoordinator.updateListingPayload(
                org.edranor.omnix.backoffice.storefront.domain.UpdateListingPayloadRequest(
                    payload = payload,
                    storefrontListingIdHint = id,
                    validateInput = true,
                    syncImages = true,
                    failOnRemoteError = true,
                    baseUrlOverride = storefrontBaseUrlProvider(),
                    tokenOverride = storefrontTokenProvider(),
                ),
            )
            when (outcome) {
                is ListingUpdateOutcome.Updated -> {
                    call.respond(HttpStatusCode.OK, outcome.response)
                }
                is ListingUpdateOutcome.ValidationFailed -> {
                    call.respond(
                        HttpStatusCode.UnprocessableEntity,
                        mapOf("error" to "VALIDATION_FAILED", "message" to outcome.message),
                    )
                }
                is ListingUpdateOutcome.RemoteRejected -> {
                    call.respond(
                        HttpStatusCode.BadGateway,
                        mapOf("error" to "STOREFRONT_REJECTED", "message" to "Listing update failed: ${outcome.errorDetail}"),
                    )
                }
            }
        }

        delete("/api/v1/listings/{id?}") {
            val id = call.parameters["id"]
                ?: call.request.queryParameters["id"]
                ?: call.request.queryParameters["inventoryItemId"]
                ?: ""
            val purge = call.request.queryParameters["purge"] == "true"
            val existing = if (id.isNotBlank()) {
                repository.getListing(id)
                    ?: repository.getListingByStorefrontId(id)
                    ?: repository.getListingBySku(id)
            } else null

            val resolvedInventoryItemId = existing?.inventory_item_id
                ?: if (id.startsWith("inv_")) id
                else if (id.isNotBlank() && warehouseGateway.isAvailable()) warehouseGateway.findItemIdByStorefrontOrSku(id)
                else null

            val effectiveStorefrontListingId = existing?.storefront_listing_id
                ?: if (id.startsWith("lst_")) id else null

            if (existing == null && resolvedInventoryItemId == null && effectiveStorefrontListingId == null) {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Listing not found"))
                return@delete
            }

            val remoteListingIdToEnd = effectiveStorefrontListingId ?: id.takeIf { it.startsWith("lst_") }
            lifecycleCoordinator.transitionToEnded(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                    inventoryItemId = resolvedInventoryItemId,
                    storefrontListingIdOverride = remoteListingIdToEnd,
                    purge = purge,
                    baseUrlOverride = storefrontBaseUrlProvider(),
                    tokenOverride = storefrontTokenProvider(),
                ),
            )

            call.respond(
                HttpStatusCode.OK,
                mapOf("status" to if (purge) "DELETED" else org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.ENDED.name),
            )
        }

        get("/api/v1/listings") {
            val status = call.request.queryParameters["status"]?.uppercase()
            val listings = if (status.isNullOrBlank() || status == "ALL") {
                repository.getAllListings()
            } else {
                repository.getListingsByStatus(status)
            }
            call.respond(HttpStatusCode.OK, LocalListingsResponse(listings.map { it.toLocalListingDto() }))
        }
    }

    private fun Storefront_listing.toLocalListingDto(): LocalListingDto = LocalListingDto(
        inventoryItemId = inventory_item_id,
        storefrontListingId = storefront_listing_id,
        sku = sku,
        targetChannel = target_channel,
        listingStatus = listing_status,
        askingPrice = asking_price,
        currency = currency,
        showcaseUrl = showcase_url,
        lastErrorMessage = last_error_message,
        lastSyncedAt = last_synced_at,
        updatedAt = updated_at,
    )

    private fun Route.registerSyncRoutes() {
        get("/api/v1/sync/updates") {
            val limit = call.request.queryParameters["limit"]?.toLongOrNull() ?: 50L
            val events = repository.getRecentSyncEvents(limit).map { row ->
                SyncEvent(
                    eventId = row.event_id,
                    timestamp = row.timestamp,
                    type = row.event_type,
                    inventoryItemId = row.inventory_item_id,
                    channel = row.channel,
                    error = if (row.event_type == "LISTING_ERROR") row.summary else null,
                )
            }
            val cursor = repository.getSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR)
            call.respond(
                HttpStatusCode.OK,
                SyncUpdatesResponse(
                    cursor = cursor,
                    hasMore = false,
                    events = events,
                ),
            )
        }

        post("/api/v1/sync/ack") {
            val req = try {
                call.receive<SyncAckRequest>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeLocalApiServer", "Invalid /api/v1/sync/ack payload: ${e.message ?: e::class.simpleName}", e)
                call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid cursor payload"))
                return@post
            }
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, req.cursor)
            call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
        }
    }

    fun stop(gracePeriodMillis: Long = 1000L, timeoutMillis: Long = 2000L) {
        server?.stop(gracePeriodMillis, timeoutMillis)
        server = null
    }

    companion object {
        private val ALLOWED_LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
        private val FORBIDDEN_BROWSER_HEADERS = listOf(
            HttpHeaders.Origin,
            HttpHeaders.Referrer,
            "Sec-Fetch-Site",
            "Sec-Fetch-Mode",
            "Sec-Fetch-Dest",
        )

        internal fun normalizeLoopbackHostHeader(rawHostHeader: String): String {
            val trimmed = rawHostHeader.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx <= 1) return ""
                val hostOnly = trimmed.substring(1, closeIdx).lowercase()
                val remainder = trimmed.substring(closeIdx + 1)
                return if (remainder.isEmpty() || remainder.startsWith(":")) hostOnly else ""
            }
            if (trimmed.equals("::1", ignoreCase = true)) return "::1"
            val firstColon = trimmed.indexOf(':')
            val lastColon = trimmed.lastIndexOf(':')
            if (firstColon != lastColon) return ""
            return (if (firstColon >= 0) trimmed.substring(0, firstColon) else trimmed).lowercase()
        }

        internal fun isSameOriginBrowserRequest(
            hostHeader: String?,
            originHeader: String?,
            refererHeader: String?,
            secFetchSiteHeader: String?,
        ): Boolean {
            val normalizedRequestAuthority = normalizeHostAuthority(hostHeader) ?: return false
            var hasVerifiedSignal = false
            val secFetch = secFetchSiteHeader?.trim()?.lowercase()
            if (!secFetch.isNullOrEmpty()) {
                if (secFetch != "same-origin" && secFetch != "none") {
                    return false
                }
                hasVerifiedSignal = true
            }
            if (!originHeader.isNullOrBlank()) {
                val originAuthority = extractUriAuthority(originHeader) ?: return false
                if (originAuthority != normalizedRequestAuthority) return false
                hasVerifiedSignal = true
            }
            if (!refererHeader.isNullOrBlank()) {
                val refererAuthority = extractUriAuthority(refererHeader) ?: return false
                if (refererAuthority != normalizedRequestAuthority) return false
                hasVerifiedSignal = true
            }
            return hasVerifiedSignal
        }

        private fun normalizeHostAuthority(rawHost: String?): String? {
            val trimmed = rawHost?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return if (trimmed.endsWith(":80")) {
                trimmed.removeSuffix(":80")
            } else if (trimmed.endsWith(":443")) {
                trimmed.removeSuffix(":443")
            } else {
                trimmed
            }
        }

        private fun extractUriAuthority(rawUri: String): String? {
            return try {
                val uri = java.net.URI(rawUri.trim())
                val scheme = uri.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") return null
                val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
                val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
                val port = uri.port
                val isDefaultPort = (scheme == "http" && port == 80) ||
                    (scheme == "https" && port == 443) ||
                    port <= 0
                if (isDefaultPort) formattedHost else "$formattedHost:$port"
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.debug(
                    "BackofficeLocalApiServer",
                    "Ignoring malformed Origin/Referer URI: ${e.message ?: e::class.simpleName}",
                )
                null
            }
        }
    }
}
