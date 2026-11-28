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

package org.edranor.omnix.backoffice.storefront.domain

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.export.ShopExportBytesResult
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.export.ShopExportResult
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupExportPayload
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest
import org.edranor.omnix.backoffice.plugins.BackofficePluginResponse
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DaemonBackupConfigInfo
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.warehouse.OmnixDesktopApiClient
import org.edranor.omnix.backoffice.warehouse.OmnixDesktopUnreachableException
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Pure KMP remote [BackofficeEngine] implementation communicating with a headless
 * `:backoffice-daemon` over authenticated JSON-RPC (`/api/v1/engine/rpc`) and live state
 * polling (`/api/v1/engine/state`).
 */
@OptIn(ExperimentalEncodingApi::class)
class RemoteBackofficeEngine(
    baseUrl: String,
    private val token: String,
    private val httpClient: HttpClient = createDefaultHttpClient(),
    private val ownsHttpClient: Boolean = true,
    private val json: Json = BackofficeJson.Default,
    private val statePollIntervalMs: Long = 2_000L,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    startStatePolling: Boolean = true,
    val preferLocalOmnixDesktop: Boolean = false,
    private val localOmnixDesktopPortProvider: (() -> Int?)? = null,
    private val localOmnixDesktopApiClient: OmnixDesktopApiClient? = null,
) : BackofficeEngine, BackofficeCloseable {

    private val ownedLocalOmnixDesktopClient: Lazy<OmnixDesktopApiClient> = lazy {
        OmnixDesktopApiClient(json = json)
    }

    companion object {
        private const val TRANSFER_RPC_TIMEOUT_MS = 300_000L

        fun createDefaultHttpClient(): HttpClient = HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000L
                requestTimeoutMillis = 60_000L
                socketTimeoutMillis = 60_000L
            }
        }
    }

    private val cleanBaseUrl = baseUrl.trim().trimEnd('/')
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private var lastStateEtag: String? = null

    private val _syncGeneration = MutableStateFlow(0L)
    override val syncGeneration: StateFlow<Long> = _syncGeneration.asStateFlow()

    private val _syncProgress = MutableStateFlow(SyncProgressState())
    override val syncProgress: StateFlow<SyncProgressState> = _syncProgress.asStateFlow()

    private val _customers = MutableStateFlow<List<StorefrontCustomerDto>>(emptyList())
    override val customers: StateFlow<List<StorefrontCustomerDto>> = _customers.asStateFlow()

    init {
        if (startStatePolling) {
            scope.launch {
                while (isActive) {
                    refreshLiveStateNow()
                    delay(statePollIntervalMs)
                }
            }
        }
    }

    suspend fun refreshLiveStateNow(): Boolean {
        return try {
            val response = httpClient.get("$cleanBaseUrl/api/v1/engine/state") {
                if (token.isNotBlank()) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                }
                lastStateEtag?.let { etag ->
                    header(HttpHeaders.IfNoneMatch, etag)
                }
            }
            if (response.status == HttpStatusCode.NotModified) return true
            if (!response.status.isSuccess()) return false
            val snapshot = json.decodeFromString<EngineLiveStateSnapshot>(response.bodyAsText())
            lastStateEtag = response.headers[HttpHeaders.ETag]
            _syncGeneration.value = snapshot.syncGeneration
            _syncProgress.value = snapshot.syncProgress
            _customers.value = snapshot.customers
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.debug(
                "RemoteBackofficeEngine",
                "Failed to poll daemon live state: ${e.message ?: e::class.simpleName}",
            )
            false
        }
    }

    override fun close() {
        scope.cancel()
        if (ownsHttpClient) {
            httpClient.close()
        }
        if (ownedLocalOmnixDesktopClient.isInitialized()) {
            ownedLocalOmnixDesktopClient.value.close()
        }
    }

    private suspend fun rpcRaw(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long? = null,
    ): JsonElement? {
        val bodyText = json.encodeToString(EngineRpcRequest.serializer(), EngineRpcRequest(method, params))
        val response = httpClient.post("$cleanBaseUrl/api/v1/engine/rpc") {
            contentType(ContentType.Application.Json)
            if (token.isNotBlank()) {
                header(HttpHeaders.Authorization, "Bearer $token")
            }
            if (timeoutMs != null) {
                timeout {
                    requestTimeoutMillis = timeoutMs
                    socketTimeoutMillis = timeoutMs
                }
            }
            setBody(bodyText)
        }
        val rawText = response.bodyAsText()
        if (!response.status.isSuccess()) {
            val errMsg = try {
                json.decodeFromString<EngineRpcResponse>(rawText).error
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                rawText.ifBlank { "HTTP ${response.status.value}" }
            }
            throw IllegalStateException(errMsg ?: "HTTP ${response.status.value} calling $method")
        }
        val envelope = json.decodeFromString<EngineRpcResponse>(rawText)
        if (envelope.error != null) {
            throw IllegalStateException(envelope.error)
        }
        return envelope.result?.takeUnless { it is JsonNull }
    }

    private suspend inline fun <reified T> rpc(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long? = null,
    ): T {
        val el = rpcRaw(method, params, timeoutMs) ?: throw IllegalStateException("Missing RPC result for $method")
        return json.decodeFromJsonElement(el)
    }

    private suspend inline fun <reified T> rpcOrNull(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long? = null,
    ): T? {
        val el = rpcRaw(method, params, timeoutMs) ?: return null
        return json.decodeFromJsonElement(el)
    }

    private suspend inline fun <reified T> rpcResult(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long? = null,
    ): Result<T> = try {
        Result.success(rpc(method, params, timeoutMs))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun rpcUnitResult(
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
    ): Result<Unit> = try {
        rpcRaw(method, params)
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    // --- SyncStatusPort ---
    override suspend fun runSyncCycle(baseUrl: String, token: String, reconcileCatalog: Boolean): Result<SyncCycleResult> =
        rpcResult("runSyncCycle", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
            put("reconcileCatalog", reconcileCatalog)
        })

    override suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int> =
        rpcResult("pollSyncUpdates", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun reloadLocalMirrors() {
        rpcRaw("reloadLocalMirrors")
    }

    override suspend fun stopSyncLoop() {
        rpcRaw("stopSyncLoop")
    }

    override suspend fun stopSyncLoopAndAwait() {
        rpcRaw("stopSyncLoopAndAwait")
    }

    override suspend fun startSyncLoop(intervalMs: Long) {
        rpcRaw("startSyncLoop", buildJsonObject { put("intervalMs", intervalMs) })
    }

    override suspend fun reconcileCatalog(baseUrl: String, token: String): Result<Int> =
        rpcResult("reconcileCatalog", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun pushSyncHeartbeat(baseUrl: String, token: String, syncStatus: String, lastSummary: String) {
        rpcRaw("pushSyncHeartbeat", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
            put("syncStatus", syncStatus)
            put("lastSummary", lastSummary)
        })
    }

    override suspend fun restoreStorefrontFromLocalMaster(baseUrl: String, token: String): Result<MasterRestoreSummary> =
        rpcResult("restoreStorefrontFromLocalMaster", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse> =
        rpcResult("getStorefrontHealth", buildJsonObject {
            put("baseUrl", baseUrl)
            if (token != null) put("token", token)
        })

    // --- ListingCatalogPort ---
    override suspend fun getAllListings(): List<BackofficeListing> = rpc("getAllListings")

    override suspend fun getListing(inventoryItemId: String): BackofficeListing? =
        rpcOrNull("getListing", buildJsonObject { put("inventoryItemId", inventoryItemId) })

    override suspend fun getListingBySku(sku: String): BackofficeListing? =
        rpcOrNull("getListingBySku", buildJsonObject { put("sku", sku) })

    override suspend fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing> =
        rpc("getMergedListingsWithCompletedOrderItems")

    override suspend fun buildOrderReferenceLookup(): OrderReferenceLookup =
        rpc("buildOrderReferenceLookup")

    override suspend fun updateListingStatus(
        inventoryItemId: String,
        listingStatus: String,
        askingPrice: Double,
        lastSyncedAt: String,
    ) {
        rpcRaw("updateListingStatus", buildJsonObject {
            put("inventoryItemId", inventoryItemId)
            put("listingStatus", listingStatus)
            put("askingPrice", askingPrice)
            put("lastSyncedAt", lastSyncedAt)
        })
    }

    override suspend fun getRemoteListings(
        baseUrl: String,
        token: String,
        status: String?,
    ): Result<List<StorefrontRemoteListing>> = rpcResult("getRemoteListings", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        if (status != null) put("status", status)
    })

    override suspend fun pushRemoteStatusUpdate(request: PushRemoteStatusUpdateRequest): Result<ListingResponse>? = try {
        val resp: ListingResponse? = rpcOrNull(
            "pushRemoteStatusUpdate",
            buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) },
        )
        resp?.let { Result.success(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing? =
        rpcOrNull("transitionToSold", buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) })

    override suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing? =
        rpcOrNull("transitionToReserved", buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) })

    override suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing? =
        rpcOrNull("transitionToActive", buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) })

    override suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing? =
        rpcOrNull("transitionToEnded", buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) })

    override suspend fun isWarehouseAvailable(): Boolean = rpc("isWarehouseAvailable")
    override suspend fun getWarehouseDatabaseNames(): List<String> = rpc("getWarehouseDatabaseNames")
    override suspend fun getWarehouseDatabasePath(): String? = rpcOrNull("getWarehouseDatabasePath")
    override suspend fun setWarehouseDatabasePath(path: String) {
        rpcRaw("setWarehouseDatabasePath", buildJsonObject { put("path", path) })
    }

    override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> = rpc("getWarehouseItemsForSale")
    override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? =
        rpcOrNull("getWarehouseItemById", buildJsonObject { put("inventoryItemId", inventoryItemId) })

    override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> =
        rpc("getWarehouseItemsByIds", buildJsonObject {
            put("inventoryItemIds", json.encodeToJsonElement(inventoryItemIds.toList()))
        })

    override suspend fun getWarehouseAvailableCountries(): List<String> = rpc("getWarehouseAvailableCountries")
    override suspend fun getWarehouseImageBytes(hash: String): ByteArray? =
        rpcOrNull<String>("getWarehouseImageBytes", buildJsonObject { put("hash", hash) })?.let { Base64.decode(it) }

    override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean =
        rpc("addWarehouseProvenanceNote", buildJsonObject {
            put("inventoryItemId", inventoryItemId)
            put("note", note)
            put("title", title)
        })

    override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int =
        rpc("clearWarehouseSystemNotes", buildJsonObject {
            if (inventoryItemId != null) put("inventoryItemId", inventoryItemId)
        })

    override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean =
        rpc("applyWarehouseValidationFixes", buildJsonObject { put("fix", json.encodeToJsonElement(fix)) })

    override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {
        rpcRaw("markWarehouseItemStatus", buildJsonObject {
            put("inventoryItemId", inventoryItemId)
            put("status", status)
        })
    }

    override suspend fun updateWarehouseStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
    ) {
        rpcRaw("updateWarehouseStorefrontTracking", buildJsonObject {
            put("inventoryItemId", inventoryItemId)
            put("storefrontListingId", storefrontListingId)
            if (sku != null) put("sku", sku)
            put("status", status)
            if (askingPrice != null) put("askingPrice", askingPrice)
            if (showcaseUrl != null) put("showcaseUrl", showcaseUrl)
        })
    }

    override suspend fun clearAllWarehouseStorefrontTracking(): Int = rpc("clearAllWarehouseStorefrontTracking")
    override suspend fun isZeroPriceAllowed(): Boolean = rpc("isZeroPriceAllowed")
    override suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome =
        rpc("publishWarehouseItem", buildJsonObject { put("request", json.encodeToJsonElement(request.toWire())) })

    override suspend fun openItemInOmnix(
        inventoryItemId: String?,
        referenceItemId: String?,
        sku: String?,
        edit: Boolean,
    ): Result<OpenInOmnixResult> {
        if (!preferLocalOmnixDesktop) {
            return openItemInOmnixViaDaemonRpc(inventoryItemId, referenceItemId, sku, edit)
        }

        val localClient = localOmnixDesktopApiClient ?: ownedLocalOmnixDesktopClient.value
        val localPort = localOmnixDesktopPortProvider?.invoke()?.takeIf { it in 1024..65535 }
        var primaryLocalResult: Result<OpenInOmnixResult>? = null

        if (localPort != null) {
            val localAttempt = localClient.openItem(
                port = localPort,
                inventoryItemId = inventoryItemId,
                referenceItemId = referenceItemId,
                sku = sku,
                edit = edit,
            )
            if (localAttempt.isSuccess || localAttempt.exceptionOrNull() !is OmnixDesktopUnreachableException) {
                return localAttempt
            }
            primaryLocalResult = localAttempt
        }

        val configuredPort = try {
            getSetting(BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT)
                ?.trim()
                ?.toIntOrNull()
                ?.takeIf { it in 1024..65535 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.debug(
                "RemoteBackofficeEngine",
                "Could not read omnix_desktop_api_port from daemon; using local fallback: ${e.message ?: e::class.simpleName}",
            )
            null
        }
        val secondaryPort = when {
            configuredPort != null && configuredPort != localPort -> configuredPort
            localPort == null -> OmnixDesktopApiClient.DEFAULT_PORT
            else -> null
        }

        if (secondaryPort != null) {
            val secondaryAttempt = localClient.openItem(
                port = secondaryPort,
                inventoryItemId = inventoryItemId,
                referenceItemId = referenceItemId,
                sku = sku,
                edit = edit,
            )
            if (secondaryAttempt.isSuccess || secondaryAttempt.exceptionOrNull() !is OmnixDesktopUnreachableException) {
                return secondaryAttempt
            }
            if (primaryLocalResult == null) {
                primaryLocalResult = secondaryAttempt
            }
        }

        val daemonResult = openItemInOmnixViaDaemonRpc(inventoryItemId, referenceItemId, sku, edit)
        if (daemonResult.isSuccess) {
            return daemonResult
        }
        val daemonMessage = daemonResult.exceptionOrNull()?.message.orEmpty()
        return if (primaryLocalResult != null && daemonMessage.contains("Cannot reach Omnix Desktop", ignoreCase = true)) {
            primaryLocalResult
        } else {
            daemonResult
        }
    }

    private suspend fun openItemInOmnixViaDaemonRpc(
        inventoryItemId: String?,
        referenceItemId: String?,
        sku: String?,
        edit: Boolean,
    ): Result<OpenInOmnixResult> = rpcResult("openItemInOmnix", buildJsonObject {
        if (inventoryItemId != null) put("inventoryItemId", inventoryItemId)
        if (referenceItemId != null) put("referenceItemId", referenceItemId)
        if (sku != null) put("sku", sku)
        put("edit", edit)
    })

    // --- FulfillmentPort ---
    override suspend fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> =
        rpc("getRecentSyncEvents", buildJsonObject { put("limit", limit) })

    override suspend fun logSyncEvent(request: LogSyncEventRequest) {
        rpcRaw("logSyncEvent", buildJsonObject { put("request", json.encodeToJsonElement(request)) })
    }

    override suspend fun getAllInquiries(): List<BackofficeInquiry> = rpc("getAllInquiries")
    override suspend fun getInquiry(inquiryId: String): BackofficeInquiry? =
        rpcOrNull("getInquiry", buildJsonObject { put("inquiryId", inquiryId) })

    override suspend fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) {
        rpcRaw("updateInquiryStatus", buildJsonObject {
            put("inquiryId", inquiryId)
            put("status", status)
            if (sellerReplyNotes != null) put("sellerReplyNotes", sellerReplyNotes)
        })
    }

    override suspend fun getAllReservations(): List<BackofficeReservation> = rpc("getAllReservations")
    override suspend fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation? =
        rpcOrNull("getReservationForInventoryItem", buildJsonObject { put("inventoryItemId", inventoryItemId) })

    override suspend fun saveReservation(params: SaveReservationParams) {
        rpcRaw("saveReservation", buildJsonObject { put("params", json.encodeToJsonElement(params)) })
    }

    override suspend fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String?,
        notes: String?,
    ) {
        rpcRaw("updateReservationStatus", buildJsonObject {
            put("reservationId", reservationId)
            put("status", status)
            if (completedAt != null) put("completedAt", completedAt)
            if (notes != null) put("notes", notes)
        })
    }

    override suspend fun updateReservationDispatch(
        reservationId: String,
        status: String,
        completedAt: String?,
        dispatchedAt: String?,
        trackingNumber: String?,
        trackingCarrier: String?,
        notes: String?,
    ) {
        rpcRaw("updateReservationDispatch", buildJsonObject {
            put("reservationId", reservationId)
            put("status", status)
            if (completedAt != null) put("completedAt", completedAt)
            if (dispatchedAt != null) put("dispatchedAt", dispatchedAt)
            if (trackingNumber != null) put("trackingNumber", trackingNumber)
            if (trackingCarrier != null) put("trackingCarrier", trackingCarrier)
            if (notes != null) put("notes", notes)
        })
    }

    override suspend fun extendReservationHold(reservationId: String, holdExpiresAt: String) {
        rpcRaw("extendReservationHold", buildJsonObject {
            put("reservationId", reservationId)
            put("holdExpiresAt", holdExpiresAt)
        })
    }

    override suspend fun updateReservationPostage(reservationId: String, postageAmount: Double) {
        rpcRaw("updateReservationPostage", buildJsonObject {
            put("reservationId", reservationId)
            put("postageAmount", postageAmount)
        })
    }

    override suspend fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation> =
        rpc("getMergedReservationsWithMirrorAndArchive")

    override suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> =
        rpcResult("getStorefrontConfig", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>> =
        rpcResult("refreshRemoteOrders", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun updateRemoteOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit> = rpcUnitResult("updateRemoteOrder", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("request", json.encodeToJsonElement(request))
    })

    // --- CustomerOrderPort ---
    override suspend fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = rpc("getAllStorefrontCustomers")
    override suspend fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>) {
        rpcRaw("upsertStorefrontCustomers", buildJsonObject { put("customers", json.encodeToJsonElement(customers)) })
    }

    override suspend fun refreshRemoteCustomers(baseUrl: String, token: String): Result<List<StorefrontCustomerDto>> =
        rpcResult("refreshRemoteCustomers", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun updateRemoteCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit> = rpcUnitResult("updateRemoteCustomer", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("request", json.encodeToJsonElement(request))
    })

    override suspend fun importOcfArchiveToLocalMirror(rawJson: String): LocalMirrorImportSummary =
        rpc("importOcfArchiveToLocalMirror", buildJsonObject { put("rawJson", rawJson) })

    override suspend fun importOcfArchiveRemote(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse> = rpcResult("importOcfArchiveRemote", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("rawJson", rawJson)
    })

    override suspend fun getAllStorefrontOrders(): List<StorefrontOrderDto> = rpc("getAllStorefrontOrders")
    override suspend fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) {
        rpcRaw("upsertStorefrontOrders", buildJsonObject { put("orders", json.encodeToJsonElement(orders)) })
    }

    override suspend fun countStorefrontCustomers(): Long = rpc("countStorefrontCustomers")
    override suspend fun countStorefrontOrders(): Long = rpc("countStorefrontOrders")
    override suspend fun countCmsAssets(): Long = rpc("countCmsAssets")
    override suspend fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? =
        rpcOrNull("getStorefrontConfigSnapshot")

    override suspend fun aggregateStorefrontOrders(
        mirroredOrders: List<StorefrontOrderDto>?,
        completedOnly: Boolean,
        requireBuyerEmailForReservations: Boolean,
        includeSoldListings: Boolean,
        includeArchiveFile: Boolean,
        truncateDatesToIsoDay: Boolean,
        baseUrl: String,
    ): List<StorefrontOrderDto> = rpc("aggregateStorefrontOrders", buildJsonObject {
        if (mirroredOrders != null) put("mirroredOrders", json.encodeToJsonElement(mirroredOrders))
        put("completedOnly", completedOnly)
        put("requireBuyerEmailForReservations", requireBuyerEmailForReservations)
        put("includeSoldListings", includeSoldListings)
        put("includeArchiveFile", includeArchiveFile)
        put("truncateDatesToIsoDay", truncateDatesToIsoDay)
        put("baseUrl", baseUrl)
    })

    // --- SettingsAndBackupPort ---
    override suspend fun getSetting(key: String): String? =
        rpcOrNull("getSetting", buildJsonObject { put("key", key) })

    override suspend fun getStringSetting(key: String, defaultValue: String): String =
        rpc("getStringSetting", buildJsonObject {
            put("key", key)
            put("defaultValue", defaultValue)
        })

    override suspend fun getIntSetting(key: String, defaultValue: Int): Int =
        rpc("getIntSetting", buildJsonObject {
            put("key", key)
            put("defaultValue", defaultValue)
        })

    override suspend fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean =
        rpc("getBooleanSetting", buildJsonObject {
            put("key", key)
            put("defaultValue", defaultValue)
        })

    override suspend fun setSetting(key: String, value: String) {
        rpcRaw("setSetting", buildJsonObject {
            put("key", key)
            put("value", value)
        })
    }

    override suspend fun saveSettingsBatch(entries: Map<String, String>) {
        rpcRaw("saveSettingsBatch", buildJsonObject { put("entries", json.encodeToJsonElement(entries)) })
    }

    override suspend fun isDaemonPaused(): Boolean = rpc("isDaemonPaused")
    override suspend fun isDaemonServiceActive(): Boolean = rpc("isDaemonServiceActive")
    override fun currentIsoTimestamp(): String = PlatformTime.currentIsoTimestamp()
    override suspend fun getMinimumBundleValue(): Double = rpc("getMinimumBundleValue")
    override suspend fun setMinimumBundleValue(value: Double) {
        rpcRaw("setMinimumBundleValue", buildJsonObject { put("value", value) })
    }

    override suspend fun loadEmailTemplatesConfig(): EmailTemplatesConfig = rpc("loadEmailTemplatesConfig")
    override suspend fun saveEmailTemplatesConfig(config: EmailTemplatesConfig) {
        rpcRaw("saveEmailTemplatesConfig", buildJsonObject { put("config", json.encodeToJsonElement(config)) })
    }

    override suspend fun getShippingRateOptions(): List<ShippingRateOption> = rpc("getShippingRateOptions")
    override suspend fun setShippingRateOptions(options: List<ShippingRateOption>) {
        rpcRaw("setShippingRateOptions", buildJsonObject { put("options", json.encodeToJsonElement(options)) })
    }

    override suspend fun hasStorefrontConfigSnapshot(): Boolean = rpc("hasStorefrontConfigSnapshot")
    override suspend fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {
        rpcRaw("saveStorefrontConfigSnapshot", buildJsonObject { put("payload", json.encodeToJsonElement(payload)) })
    }

    override suspend fun isStorefrontConfigDirty(): Boolean = rpc("isStorefrontConfigDirty")
    override suspend fun setStorefrontConfigDirty(dirty: Boolean) {
        rpcRaw("setStorefrontConfigDirty", buildJsonObject { put("dirty", dirty) })
    }

    override suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        payload: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload> = rpcResult("updateStorefrontConfig", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("payload", json.encodeToJsonElement(payload))
    })

    override suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String> =
        rpcResult("sendTestEmail", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
            put("recipient", recipient)
        })

    override suspend fun getCmsAssetBytes(hash: String): ByteArray? =
        rpcOrNull<String>("getCmsAssetBytes", buildJsonObject { put("hash", hash) })?.let { Base64.decode(it) }

    override suspend fun saveCmsAsset(hash: String, contentType: String, data: ByteArray) {
        rpcRaw("saveCmsAsset", buildJsonObject {
            put("hash", hash)
            put("contentType", contentType)
            put("dataBase64", Base64.encode(data))
        })
    }

    override suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray> =
        rpcResult<String>("fetchRemoteImageBytes", buildJsonObject {
            put("baseUrl", baseUrl)
            put("pathOrUrl", pathOrUrl)
        }).map { Base64.decode(it) }

    override suspend fun uploadRemoteImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String,
    ): Result<Unit> = rpcUnitResult("uploadRemoteImage", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("hash", hash)
        put("dataBase64", Base64.encode(bytes))
        put("mimeType", mimeType)
    })

    override suspend fun getPluginsSnapshot(): List<PluginStateDto> = rpc("getPluginsSnapshot")
    override suspend fun savePluginsSnapshot(plugins: List<PluginStateDto>) {
        rpcRaw("savePluginsSnapshot", buildJsonObject { put("plugins", json.encodeToJsonElement(plugins)) })
    }

    override suspend fun getRemotePlugins(baseUrl: String, token: String): Result<List<PluginStateDto>> =
        rpcResult("getRemotePlugins", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun updateRemotePlugin(
        baseUrl: String,
        token: String,
        request: UpdatePluginRequest,
    ): Result<PluginStateDto> = rpcResult("updateRemotePlugin", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("request", json.encodeToJsonElement(request))
    })

    override suspend fun getRemoteVaultStatus(baseUrl: String, token: String): Result<VaultSnapshotStatusDto> =
        rpcResult("getRemoteVaultStatus", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        })

    override suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto> = rpcResult("uploadVaultBackup", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("dataBase64", Base64.encode(encryptedBytes))
        put("sha256Hex", sha256Hex)
        put("keyFingerprint", keyFingerprint)
    })

    override suspend fun downloadLatestVaultBackup(baseUrl: String, token: String): Result<ByteArray> =
        rpcResult<String>("downloadLatestVaultBackup", buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        }).map { Base64.decode(it) }

    override suspend fun getApiKeysStatus(
        baseUrl: String,
        token: String,
        ensurePulseKey: Boolean,
    ): Result<ApiKeysStatusResponse> = rpcResult("getApiKeysStatus", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("ensurePulseKey", ensurePulseKey)
    })

    override suspend fun rotateApiKey(
        baseUrl: String,
        token: String,
        target: String,
        newKey: String?,
        graceSeconds: Int?,
    ): Result<RotateApiKeyResponse> = rpcResult("rotateApiKey", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("target", target)
        if (newKey != null) put("newKey", newKey)
        if (graceSeconds != null) put("graceSeconds", graceSeconds)
    })

    override suspend fun purgeAllRemoteListings(
        baseUrl: String,
        token: String,
        purge: Boolean,
        purgeOrders: Boolean,
        purgeCustomers: Boolean,
    ): Result<PurgeListingsResponse> = rpcResult("purgeAllRemoteListings", buildJsonObject {
        put("baseUrl", baseUrl)
        put("token", token)
        put("purge", purge)
        put("purgeOrders", purgeOrders)
        put("purgeCustomers", purgeCustomers)
    })

    override suspend fun clearAllStorefrontRecords() {
        rpcRaw("clearAllStorefrontRecords")
    }

    override suspend fun exportShopData(options: ShopExportOptions): ShopExportResult =
        rpc("exportShopData", buildJsonObject { put("options", json.encodeToJsonElement(options)) })

    override suspend fun loadBackupEncryptionConfig(): BackupEncryptionConfig? =
        rpcOrNull("loadBackupEncryptionConfig")

    override suspend fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) {
        rpcRaw("saveBackupEncryptionConfig", buildJsonObject { put("config", json.encodeToJsonElement(config)) })
    }

    override suspend fun setEncryptLocalSnapshots(enabled: Boolean) {
        rpcRaw("setEncryptLocalSnapshots", buildJsonObject { put("enabled", enabled) })
    }

    override suspend fun isBackupIncludeWarehouseEnabled(): Boolean = rpc("isBackupIncludeWarehouseEnabled")
    override suspend fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {
        rpcRaw("setBackupIncludeWarehouseEnabled", buildJsonObject { put("enabled", enabled) })
    }

    override suspend fun isStorefrontVaultEnabled(): Boolean = rpc("isStorefrontVaultEnabled")
    override suspend fun setStorefrontVaultEnabled(enabled: Boolean) {
        rpcRaw("setStorefrontVaultEnabled", buildJsonObject { put("enabled", enabled) })
    }

    override suspend fun getVaultLastUploadedEpochMs(): Long? = rpcOrNull("getVaultLastUploadedEpochMs")
    override suspend fun recordVaultLastUploadedEpochMs(epochMs: Long) {
        rpcRaw("recordVaultLastUploadedEpochMs", buildJsonObject { put("epochMs", epochMs) })
    }

    override suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long) {
        rpcRaw("recordExternalEncryptedBackupEpochMs", buildJsonObject { put("epochMs", epochMs) })
    }

    override suspend fun computeCurrentBackupHealth(): BackupHealthSummary? = rpcOrNull("computeCurrentBackupHealth")
    override suspend fun computeDetailedBackupHealth(): BackupHealthSummary = rpc("computeDetailedBackupHealth")

    override suspend fun getDaemonBackupConfigInfo(): DaemonBackupConfigInfo = rpc("getDaemonBackupConfigInfo")

    override suspend fun setDaemonAutoBackupDirectory(directoryPath: String?): Result<DaemonBackupConfigInfo> =
        rpcResult(
            "setDaemonAutoBackupDirectory",
            buildJsonObject {
                if (directoryPath != null) put("directoryPath", directoryPath)
            },
        )

    override suspend fun listDaemonBackups(): List<BackupFileInfo> = rpc("listDaemonBackups")

    override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> =
        rpcResult(
            "createSafetySnapshot",
            buildJsonObject { put("prefix", prefix) },
            timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
        )

    override suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo?> = try {
        Result.success(
            rpcOrNull<BackupFileInfo>(
                "ensureScheduledAutoBackup",
                buildJsonObject {
                    put("intervalHours", intervalHours)
                    put("maxRetained", maxRetained)
                    put("includeWarehouseDatabases", includeWarehouseDatabases)
                },
                timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    override suspend fun exportBackupBytes(
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupExportPayload> = rpcResult<WireBackupExportPayload>(
        "exportBackupBytes",
        buildJsonObject {
            put("encrypt", encrypt)
            put("includeWarehouseDatabases", includeWarehouseDatabases)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    ).map { it.toDomain() }

    override suspend fun validateDaemonBackup(backupPath: String): Result<BackupValidationResult> =
        rpcResult(
            "validateDaemonBackup",
            buildJsonObject { put("backupPath", backupPath) },
            timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
        )

    override suspend fun restoreFromDaemonBackup(
        backupPath: String,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> = rpcResult(
        "restoreFromDaemonBackup",
        buildJsonObject {
            put("backupPath", backupPath)
            if (passphrase != null) put("passphrase", passphrase)
            put("restoreWarehouseDatabases", restoreWarehouseDatabases)
            if (warehouseRestoreTargetDir != null) put("warehouseRestoreTargetDir", warehouseRestoreTargetDir)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    )

    override suspend fun validateBackupBytes(
        fileName: String,
        bytes: ByteArray,
    ): Result<BackupValidationResult> = rpcResult(
        "validateBackupBytes",
        buildJsonObject {
            put("fileName", fileName)
            put("dataBase64", Base64.encode(bytes))
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    )

    override suspend fun restoreFromBackupBytes(
        fileName: String,
        bytes: ByteArray,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> = rpcResult(
        "restoreFromBackupBytes",
        buildJsonObject {
            put("fileName", fileName)
            put("dataBase64", Base64.encode(bytes))
            if (passphrase != null) put("passphrase", passphrase)
            put("restoreWarehouseDatabases", restoreWarehouseDatabases)
            if (warehouseRestoreTargetDir != null) put("warehouseRestoreTargetDir", warehouseRestoreTargetDir)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    )

    override suspend fun uploadBackupToStorefrontVault(
        baseUrl: String,
        token: String,
    ): Result<VaultUploadExecutionResult> = rpcResult(
        "uploadBackupToStorefrontVault",
        buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    )

    override suspend fun restoreFromStorefrontVault(
        baseUrl: String,
        token: String,
        passphrase: String,
    ): Result<BackupValidationResult> = rpcResult(
        "restoreFromStorefrontVault",
        buildJsonObject {
            put("baseUrl", baseUrl)
            put("token", token)
            put("passphrase", passphrase)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    )

    override suspend fun exportShopDataZipBytes(
        includeImages: Boolean,
    ): Result<ShopExportBytesResult> = rpcResult<WireShopExportBytesResult>(
        "exportShopDataZipBytes",
        buildJsonObject {
            put("includeImages", includeImages)
        },
        timeoutMs = TRANSFER_RPC_TIMEOUT_MS,
    ).map { it.toDomain() }

    // --- PrintingPort ---
    override suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        rpcResult<String>(
            "renderOrderSlipPdfBytes",
            buildJsonObject { put("orderData", json.encodeToJsonElement(orderData)) },
        ).map { Base64.decode(it) }

    override suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        rpcResult<String>(
            "renderShippingLabelPdfBytes",
            buildJsonObject { put("orderData", json.encodeToJsonElement(orderData)) },
        ).map { Base64.decode(it) }

    override suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        rpcResult<String>(
            "renderPickingListPdfBytes",
            buildJsonObject { put("orderData", json.encodeToJsonElement(orderData)) },
        ).map { Base64.decode(it) }

    override suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): Result<ByteArray> =
        rpcResult<String>(
            "renderBatchPickingListPdfBytes",
            buildJsonObject { put("orders", json.encodeToJsonElement(orders)) },
        ).map { Base64.decode(it) }

    override suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        rpcResult<String>(
            "renderInvoicePdfBytes",
            buildJsonObject { put("orderData", json.encodeToJsonElement(orderData)) },
        ).map { Base64.decode(it) }

    override suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): Result<ByteArray> =
        rpcResult<String>(
            "renderRecoverySheetPdfBytes",
            buildJsonObject { put("data", json.encodeToJsonElement(data)) },
        ).map { Base64.decode(it) }

    override suspend fun renderTestPagePdfBytes(
        printerName: String?,
        labelMode: Boolean,
    ): Result<ByteArray> = rpcResult<String>(
        "renderTestPagePdfBytes",
        buildJsonObject {
            if (printerName != null) put("printerName", printerName)
            put("labelMode", labelMode)
        },
    ).map { Base64.decode(it) }

    override suspend fun getDaemonPrinters(): List<String> = try {
        rpc("getDaemonPrinters")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        BackofficeLogger.warn(
            "RemoteBackofficeEngine",
            "Failed to query daemon host printers: ${e.message ?: e::class.simpleName}",
            e,
        )
        emptyList()
    }

    override suspend fun printPdfOnDaemon(
        pdfBytes: ByteArray,
        printerName: String?,
        jobName: String,
    ): Result<Boolean> = rpcResult(
        "printPdfOnDaemon",
        buildJsonObject {
            put("pdfBase64", Base64.encode(pdfBytes))
            if (printerName != null) put("printerName", printerName)
            put("jobName", jobName)
        },
    )

    override suspend fun getBackofficePlugins(): List<BackofficePluginDescriptor> = try {
        rpc("getBackofficePlugins")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        BackofficeLogger.warn(
            "RemoteBackofficeEngine",
            "Failed to query BackOffice plugins from daemon: ${e.message ?: e::class.simpleName}",
            e,
        )
        emptyList()
    }

    override suspend fun saveBackofficePluginConfig(
        update: BackofficePluginConfigUpdate,
    ): Result<BackofficePluginDescriptor> = rpcResult(
        "saveBackofficePluginConfig",
        buildJsonObject { put("update", json.encodeToJsonElement(update)) },
    )

    override suspend fun registerCustomBackofficePlugin(
        descriptor: BackofficePluginDescriptor,
    ): Result<BackofficePluginDescriptor> = rpcResult(
        "registerCustomBackofficePlugin",
        buildJsonObject { put("descriptor", json.encodeToJsonElement(descriptor)) },
    )

    override suspend fun removeCustomBackofficePlugin(pluginId: String): Result<Unit> = rpcUnitResult(
        "removeCustomBackofficePlugin",
        buildJsonObject { put("pluginId", pluginId) },
    )

    override suspend fun executeBackofficePlugin(
        request: BackofficePluginExecutionRequest,
    ): Result<BackofficePluginResponse> = rpcResult(
        "executeBackofficePlugin",
        buildJsonObject { put("request", json.encodeToJsonElement(request)) },
    )
}
