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
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ChannelListingResult
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.JurisdictionPolicy
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingResponse
import org.edranor.omnix.backoffice.storefront.domain.SkuGenerator
import org.edranor.omnix.backoffice.storefront.domain.StoreCapabilities
import org.edranor.omnix.backoffice.storefront.domain.SyncAckRequest
import org.edranor.omnix.backoffice.storefront.domain.SyncEvent
import org.edranor.omnix.backoffice.storefront.domain.SyncUpdatesResponse
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.security.MessageDigest
import java.util.UUID

class BackofficeLocalApiServer(
    val port: Int = 8090,
    val host: String = "127.0.0.1",
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient = StorefrontApiClient(),
    private val storefrontBaseUrlProvider: () -> String? = { null },
    private val storefrontTokenProvider: () -> String? = { null },
    var onShowWindowRequest: (() -> Unit)? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var server: EmbeddedServer<*, *>? = null

    fun start(wait: Boolean = false) {
        if (server != null) return

        server = embeddedServer(CIO, port = port, host = host) {
            install(ContentNegotiation) {
                json(json)
            }
            intercept(ApplicationCallPipeline.Plugins) {
                val hostHeader = call.request.headers[HttpHeaders.Host]?.trim().orEmpty()
                val normalizedHost = normalizeLoopbackHostHeader(hostHeader)
                if (normalizedHost !in ALLOWED_LOOPBACK_HOSTS) {
                    call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden Host header"))
                    finish()
                    return@intercept
                }

                val hasBrowserHeader = FORBIDDEN_BROWSER_HEADERS.any { headerName ->
                    !call.request.headers[headerName].isNullOrBlank()
                }
                if (hasBrowserHeader) {
                    call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Browser cross-origin requests are not allowed"))
                    finish()
                    return@intercept
                }

                val configuredToken = repository.getSetting("local_ipc_token")?.trim().orEmpty()
                val requestPath = call.request.path()
                if (configuredToken.isNotEmpty() &&
                    requestPath != "/api/v1/health" &&
                    requestPath != "/api/v1/local/show-window"
                ) {
                    val authHeader = call.request.headers[HttpHeaders.Authorization]?.trim().orEmpty()
                    val providedToken = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                        authHeader.substring(7).trim()
                    } else {
                        ""
                    }
                    val authorized = providedToken.isNotEmpty() && MessageDigest.isEqual(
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
            routing {
                get("/api/v1/health") {
                    val isPaused = repository.isDaemonPaused()
                    if (isPaused) {
                        call.respond(
                            HttpStatusCode.ServiceUnavailable,
                            HealthResponse(
                                status = "inactive",
                                role = "BACKOFFICE",
                                version = "1.0.0",
                            ),
                        )
                        return@get
                    }
                    call.respond(
                        HttpStatusCode.OK,
                        HealthResponse(
                            status = "ok",
                            role = "BACKOFFICE",
                            version = "1.0.0",
                        ),
                    )
                }

                get("/api/v1/adapters/capabilities") {
                    val sfUrl = storefrontBaseUrlProvider()
                    val sfToken = storefrontTokenProvider()
                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                        val capsResult = apiClient.getCapabilities(sfUrl, sfToken)
                        if (capsResult.isSuccess) {
                            call.respond(HttpStatusCode.OK, capsResult.getOrThrow())
                            return@get
                        }
                    }
                    call.respond(
                        HttpStatusCode.OK,
                        listOf(
                            StoreCapabilities(
                                adapterId = "direct",
                                displayName = "Direct Showcase",
                                isConfigured = true,
                            ),
                            StoreCapabilities(
                                adapterId = "ebay",
                                displayName = "eBay Gateway",
                                isConfigured = false,
                            ),
                        ),
                    )
                }

                post("/api/v1/local/show-window") {
                    onShowWindowRequest?.invoke()
                    call.respond(HttpStatusCode.OK, mapOf("status" to "ok", "action" to "window_focused"))
                }

                post("/api/v1/listings") {
                    val payload = try {
                        call.receive<ListingPayload>()
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid JSON", "message" to (e.message ?: "")))
                        return@post
                    }

                    val inventoryItemId = payload.inventoryItemId
                    val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
                    if ((payload.pricing.askingPrice ?: 0.0) <= 0.0 && !allowZeroPrice) {
                        warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                        warehouseGateway.addProvenanceNote(
                            inventoryItemId = inventoryItemId,
                            note = "Publishing validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                            title = "Validation Failed: £0.00 Price",
                        )
                        call.respond(
                            HttpStatusCode.UnprocessableEntity,
                            mapOf(
                                "error" to "VALIDATION_FAILED",
                                "message" to "Zero-price (£0.00) listings are not permitted by BackOffice policy.",
                            ),
                        )
                        return@post
                    }

                    if (payload.item.imageHashes.isEmpty()) {
                        warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                        warehouseGateway.addProvenanceNote(
                            inventoryItemId = inventoryItemId,
                            note = "Publishing validation failed: Specimen has no images attached. At least one image is required.",
                            title = "Validation Failed: Missing Images",
                        )
                        call.respond(
                            HttpStatusCode.UnprocessableEntity,
                            mapOf(
                                "error" to "VALIDATION_FAILED",
                                "message" to "Specimen has no images attached. At least one image is required by BackOffice policy.",
                            ),
                        )
                        return@post
                    }

                    val prefix = SkuGenerator.resolveCategoryPrefix(
                        categoryCode = payload.item.categoryCode,
                        categoryName = null,
                    )

                    // Resolve or generate immutable specimen SKU
                    val existingListing = repository.getListing(inventoryItemId)
                    val highestSeq = repository.getMaxSkuNumber(prefix)
                    val assignedSku = SkuGenerator.resolveOrGenerateSku(
                        inventoryItemId = inventoryItemId,
                        categoryPrefix = prefix,
                        existingSkuForThisItem = existingListing?.sku ?: payload.sku,
                        highestSequenceNumberForPrefix = highestSeq,
                    )

                    // Enforce OFAC/Sanctions policy & Minimum eBay Item Value threshold
                    val eval = JurisdictionPolicy.evaluateChannel(
                        requestedChannel = payload.targetChannel,
                        countryCode = payload.item.countryCode,
                        countryName = payload.item.countryName,
                    )
                    val whItem = if (warehouseGateway.isAvailable()) {
                        try { warehouseGateway.getItemById(inventoryItemId) } catch (_: Exception) { null }
                    } else null
                    val hasExplicitEbayOverride = whItem?.channelOverride?.equals("EBAY", ignoreCase = true) == true
                    val minEbayVal = repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: 2.50
                    val itemPrice = payload.pricing.askingPrice ?: 0.0
                    val routedChannel = if (eval.effectiveChannel.equals("EBAY", ignoreCase = true) &&
                        !hasExplicitEbayOverride &&
                        minEbayVal > 0.0 &&
                        itemPrice + 0.0001 < minEbayVal
                    ) {
                        "DIRECT"
                    } else {
                        eval.effectiveChannel
                    }

                    val updatedItem = payload.item.copy(sku = assignedSku)
                    val effectivePayload = payload.copy(
                        sku = assignedSku,
                        targetChannel = routedChannel,
                        item = updatedItem,
                    )

                    val sfUrl = storefrontBaseUrlProvider()
                    val sfToken = storefrontTokenProvider()

                    var remoteListingId = existingListing?.storefront_listing_id
                    var showcaseUrl = existingListing?.showcase_url
                    var channelResult = ChannelListingResult(channel = routedChannel)

                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                        // Check & upload missing images
                        val hashes = effectivePayload.item.imageHashes.map { it.hash }
                        if (hashes.isNotEmpty()) {
                            val missing = apiClient.checkImages(sfUrl, sfToken, hashes).getOrDefault(emptyList())
                            for (mHash in missing) {
                                val bytes = warehouseGateway.getImageBytes(mHash)
                                if (bytes != null) {
                                    apiClient.uploadImage(sfUrl, sfToken, mHash, bytes)
                                }
                            }
                        }

                        // Call Storefront API
                        val pubRes = apiClient.publishListing(sfUrl, sfToken, effectivePayload)
                        if (pubRes.isSuccess) {
                            val resp = pubRes.getOrThrow()
                            remoteListingId = resp.storefrontListingId
                            showcaseUrl = resp.showcaseUrl
                            channelResult = resp.channelResult ?: channelResult
                        } else {
                            val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                            warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE_INVALID")
                            warehouseGateway.addProvenanceNote(
                                inventoryItemId = inventoryItemId,
                                note = "Storefront publishing rejected: $errorDetail",
                                title = "Publishing Error",
                            )
                            call.respond(
                                HttpStatusCode.BadGateway,
                                mapOf(
                                    "error" to "STOREFRONT_REJECTED",
                                    "message" to "Publishing failed: $errorDetail",
                                ),
                            )
                            return@post
                        }
                    }

                    if (remoteListingId.isNullOrBlank()) {
                        remoteListingId = "lst_local_${UUID.randomUUID().toString().take(12)}"
                    }

                    val payloadJson = json.encodeToString(ListingPayload.serializer(), effectivePayload)
                    repository.saveListing(
                        inventoryItemId = inventoryItemId,
                        storefrontListingId = remoteListingId,
                        sku = assignedSku,
                        targetChannel = routedChannel,
                        showcaseUrl = showcaseUrl,
                        listingStatus = "ACTIVE",
                        askingPrice = effectivePayload.pricing.askingPrice,
                        currency = effectivePayload.pricing.currency,
                        allowBestOffer = effectivePayload.pricing.bestOffer?.enabled == true,
                        autoAcceptPrice = effectivePayload.pricing.bestOffer?.autoAcceptPrice,
                        minimumOfferPrice = effectivePayload.pricing.bestOffer?.minimumOfferPrice,
                        listingTitleOverride = effectivePayload.item.title,
                        sellerNotes = effectivePayload.item.sellerNotes,
                        payloadJson = payloadJson,
                        lastSyncedAt = BackofficeRepository.currentIsoTimestamp(),
                    )

                    warehouseGateway.markItemStatus(inventoryItemId, "FOR_SALE")
                    warehouseGateway.updateStorefrontTracking(
                        inventoryItemId = inventoryItemId,
                        storefrontListingId = remoteListingId,
                        sku = assignedSku,
                        status = "ACTIVE",
                        askingPrice = effectivePayload.pricing.askingPrice,
                        showcaseUrl = showcaseUrl,
                        targetChannel = routedChannel,
                    )

                    val resp = ListingResponse(
                        storefrontListingId = remoteListingId,
                        inventoryItemId = inventoryItemId,
                        sku = assignedSku,
                        status = "ACTIVE",
                        showcaseUrl = showcaseUrl,
                        channelResult = channelResult,
                    )
                    call.respond(HttpStatusCode.Created, resp)
                }

                put("/api/v1/listings/{id}") {
                    val id = call.parameters["id"] ?: ""
                    val payload = try {
                        call.receive<ListingPayload>()
                    } catch (e: Exception) {
                        call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid JSON", "message" to (e.message ?: "")))
                        return@put
                    }

                    val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
                    if ((payload.pricing.askingPrice ?: 0.0) <= 0.0 && !allowZeroPrice) {
                        warehouseGateway.markItemStatus(payload.inventoryItemId, "FOR_SALE_INVALID")
                        warehouseGateway.addProvenanceNote(
                            inventoryItemId = payload.inventoryItemId,
                            note = "Listing update validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                            title = "Validation Failed: £0.00 Price",
                        )
                        call.respond(
                            HttpStatusCode.UnprocessableEntity,
                            mapOf(
                                "error" to "VALIDATION_FAILED",
                                "message" to "Zero-price (£0.00) listings are not permitted by BackOffice policy.",
                            ),
                        )
                        return@put
                    }

                    if (payload.item.imageHashes.isEmpty()) {
                        warehouseGateway.markItemStatus(payload.inventoryItemId, "FOR_SALE_INVALID")
                        warehouseGateway.addProvenanceNote(
                            inventoryItemId = payload.inventoryItemId,
                            note = "Listing update validation failed: Specimen has no images attached. At least one image is required.",
                            title = "Validation Failed: Missing Images",
                        )
                        call.respond(
                            HttpStatusCode.UnprocessableEntity,
                            mapOf(
                                "error" to "VALIDATION_FAILED",
                                "message" to "Specimen has no images attached. At least one image is required by BackOffice policy.",
                            ),
                        )
                        return@put
                    }

                    val existing = repository.getListing(payload.inventoryItemId)
                        ?: repository.getListingByStorefrontId(id)

                    val immutableSku = existing?.sku ?: payload.sku ?: ""
                    val updatedItem = payload.item.copy(sku = immutableSku)
                    val effectivePayload = payload.copy(sku = immutableSku, item = updatedItem)

                    val sfUrl = storefrontBaseUrlProvider()
                    val sfToken = storefrontTokenProvider()
                    var showcaseUrl = existing?.showcase_url
                    var channelResult = ChannelListingResult(channel = effectivePayload.targetChannel)

                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && existing?.storefront_listing_id != null) {
                        val updRes = apiClient.updateListing(sfUrl, sfToken, existing.storefront_listing_id, effectivePayload)
                        if (updRes.isSuccess) {
                            val r = updRes.getOrThrow()
                            showcaseUrl = r.showcaseUrl ?: showcaseUrl
                            channelResult = r.channelResult ?: channelResult
                        }
                    }

                    val payloadJson = json.encodeToString(ListingPayload.serializer(), effectivePayload)
                    repository.saveListing(
                        inventoryItemId = effectivePayload.inventoryItemId,
                        storefrontListingId = existing?.storefront_listing_id,
                        sku = immutableSku,
                        targetChannel = effectivePayload.targetChannel,
                        showcaseUrl = showcaseUrl,
                        listingStatus = "ACTIVE",
                        askingPrice = effectivePayload.pricing.askingPrice,
                        currency = effectivePayload.pricing.currency,
                        allowBestOffer = effectivePayload.pricing.bestOffer?.enabled == true,
                        autoAcceptPrice = effectivePayload.pricing.bestOffer?.autoAcceptPrice,
                        minimumOfferPrice = effectivePayload.pricing.bestOffer?.minimumOfferPrice,
                        listingTitleOverride = effectivePayload.item.title,
                        sellerNotes = effectivePayload.item.sellerNotes,
                        payloadJson = payloadJson,
                        lastSyncedAt = BackofficeRepository.currentIsoTimestamp(),
                    )

                    warehouseGateway.updateStorefrontTracking(
                        inventoryItemId = effectivePayload.inventoryItemId,
                        storefrontListingId = existing?.storefront_listing_id,
                        sku = immutableSku,
                        status = "ACTIVE",
                        askingPrice = effectivePayload.pricing.askingPrice,
                        showcaseUrl = showcaseUrl,
                    )

                    call.respond(
                        HttpStatusCode.OK,
                        ListingResponse(
                            storefrontListingId = existing?.storefront_listing_id ?: id,
                            inventoryItemId = effectivePayload.inventoryItemId,
                            sku = immutableSku,
                            status = "ACTIVE",
                            showcaseUrl = showcaseUrl,
                            channelResult = channelResult,
                        ),
                    )
                }

                delete("/api/v1/listings/{id?}") {
                    val id = call.parameters["id"]
                        ?: call.request.queryParameters["id"]
                        ?: call.request.queryParameters["inventoryItemId"]
                        ?: ""
                    val purge = call.request.queryParameters["purge"] == "true"
                    var existing = if (id.isNotBlank()) {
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

                    val sfUrl = storefrontBaseUrlProvider()
                    val sfToken = storefrontTokenProvider()
                    val remoteListingIdToEnd = effectiveStorefrontListingId ?: id.takeIf { it.startsWith("lst_") }
                    if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && remoteListingIdToEnd != null) {
                        apiClient.endListing(sfUrl, sfToken, remoteListingIdToEnd, purge)
                    }

                    if (resolvedInventoryItemId != null) {
                        warehouseGateway.markItemStatus(resolvedInventoryItemId, "OWNED")
                        if (purge) {
                            repository.deleteListing(resolvedInventoryItemId)
                            warehouseGateway.updateStorefrontTracking(
                                inventoryItemId = resolvedInventoryItemId,
                                storefrontListingId = null,
                                sku = existing?.sku,
                                status = "DRAFT",
                                askingPrice = null,
                                showcaseUrl = null,
                            )
                        } else {
                            repository.updateListingStatus(resolvedInventoryItemId, "ENDED")
                            warehouseGateway.updateStorefrontTracking(
                                inventoryItemId = resolvedInventoryItemId,
                                storefrontListingId = existing?.storefront_listing_id,
                                sku = existing?.sku,
                                status = "ENDED",
                                askingPrice = existing?.asking_price,
                                showcaseUrl = existing?.showcase_url,
                            )
                        }
                    }

                    call.respond(HttpStatusCode.OK, mapOf("status" to if (purge) "DELETED" else "ENDED"))
                }

                get("/api/v1/listings") {
                    val status = call.request.queryParameters["status"]?.uppercase()
                    val listings = if (status.isNullOrBlank() || status == "ALL") {
                        repository.getAllListings()
                    } else {
                        repository.getListingsByStatus(status)
                    }
                    call.respond(HttpStatusCode.OK, mapOf("listings" to listings))
                }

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
                    val cursor = repository.getSetting("storefront_sync_cursor")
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
                    } catch (_: Exception) {
                        call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid cursor payload"))
                        return@post
                    }
                    repository.setSetting("storefront_sync_cursor", req.cursor)
                    call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
                }
            }
        }.start(wait = wait)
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
    }
}
