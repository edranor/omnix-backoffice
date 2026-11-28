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
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.EngineLiveStateSnapshot
import org.edranor.omnix.backoffice.storefront.domain.EngineRpcRequest
import org.edranor.omnix.backoffice.storefront.domain.EngineRpcResponse
import org.edranor.omnix.backoffice.storefront.domain.WirePublishWarehouseItemRequest
import org.edranor.omnix.backoffice.storefront.domain.WirePushRemoteStatusUpdateRequest
import org.edranor.omnix.backoffice.storefront.domain.WireTransitionToActiveRequest
import org.edranor.omnix.backoffice.storefront.domain.WireTransitionToEndedRequest
import org.edranor.omnix.backoffice.storefront.domain.WireTransitionToReservedRequest
import org.edranor.omnix.backoffice.storefront.domain.WireTransitionToSoldRequest
import org.edranor.omnix.backoffice.storefront.domain.toDomain
import org.edranor.omnix.backoffice.storefront.domain.toWire
import org.edranor.omnix.backoffice.util.BackofficeLogger
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
internal fun Route.registerEngineRpcRoutes(
    engine: BackofficeEngine,
    json: Json,
) {
    get("/api/v1/engine/state") {
        val syncGen = engine.syncGeneration.value
        val syncProg = engine.syncProgress.value
        val customers = engine.customers.value
        val etag = "\"$syncGen:${syncProg.hashCode()}:${customers.size}:${customers.hashCode()}\""
        if (call.request.headers[HttpHeaders.IfNoneMatch]?.trim() == etag) {
            call.response.headers.append(HttpHeaders.ETag, etag)
            call.respond(HttpStatusCode.NotModified)
            return@get
        }
        val snapshot = EngineLiveStateSnapshot(
            syncGeneration = syncGen,
            syncProgress = syncProg,
            customers = customers,
        )
        call.response.headers.append(HttpHeaders.ETag, etag)
        call.respond(HttpStatusCode.OK, snapshot)
    }

    post("/api/v1/engine/rpc") {
        val req = try {
            call.receive<EngineRpcRequest>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            call.respond(HttpStatusCode.BadRequest, EngineRpcResponse(error = "Invalid RPC payload: ${e.message}"))
            return@post
        }

        try {
            val result = dispatchEngineRpc(engine, json, req.method, req.params)
            call.respond(HttpStatusCode.OK, EngineRpcResponse(result = result))
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownEngineRpcMethodException) {
            call.respond(HttpStatusCode.NotFound, EngineRpcResponse(error = e.message))
        } catch (e: Exception) {
            BackofficeLogger.warn(
                "BackofficeEngineRpcRoutes",
                "RPC method '${req.method}' failed: ${e.message ?: e::class.simpleName}",
                e,
            )
            call.respond(
                HttpStatusCode.OK,
                EngineRpcResponse(error = e.message ?: e::class.simpleName ?: "RPC execution failed"),
            )
        }
    }
}

private class UnknownEngineRpcMethodException(method: String) : IllegalArgumentException("Unknown engine RPC method: $method")

private object UnhandledRpc

private fun JsonObject.reqStr(key: String): String =
    this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
        ?: throw IllegalArgumentException("Missing required string param '$key'")

private fun JsonObject.optStr(key: String): String? =
    this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

private fun JsonObject.optBool(key: String, default: Boolean = false): Boolean =
    this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.booleanOrNull ?: default

private fun JsonObject.reqLong(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull ?: throw IllegalArgumentException("Missing required long param '$key'")

private fun JsonObject.optInt(key: String, default: Int = 0): Int =
    this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.intOrNull ?: default

private fun JsonObject.reqDouble(key: String): Double =
    this[key]?.jsonPrimitive?.doubleOrNull ?: throw IllegalArgumentException("Missing required double param '$key'")

private fun JsonObject.optDouble(key: String): Double? =
    this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.doubleOrNull

private inline fun <reified T> JsonObject.reqObj(json: Json, key: String): T {
    val el = this[key] ?: throw IllegalArgumentException("Missing required param '$key'")
    return json.decodeFromJsonElement(el)
}

private inline fun <reified T> JsonObject.optObj(json: Json, key: String): T? {
    val el = this[key]?.takeUnless { it is JsonNull } ?: return null
    return json.decodeFromJsonElement(el)
}

private suspend fun dispatchEngineRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): JsonElement {
    val r1 = dispatchSyncAndListingRpc(engine, json, method, p)
    if (r1 !== UnhandledRpc) return r1 as JsonElement
    val r2 = dispatchFulfillmentAndCustomerRpc(engine, json, method, p)
    if (r2 !== UnhandledRpc) return r2 as JsonElement
    val r3 = dispatchSettingsAndBackupRpc(engine, json, method, p)
    if (r3 !== UnhandledRpc) return r3 as JsonElement
    val r4 = dispatchPrintingRpc(engine, json, method, p)
    if (r4 !== UnhandledRpc) return r4 as JsonElement
    val r5 = dispatchPluginRpc(engine, json, method, p)
    if (r5 !== UnhandledRpc) return r5 as JsonElement
    throw UnknownEngineRpcMethodException(method)
}

@OptIn(ExperimentalEncodingApi::class)
private suspend fun dispatchSyncAndListingRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): Any = when (method) {
    "runSyncCycle" -> json.encodeToJsonElement(
        engine.runSyncCycle(p.reqStr("baseUrl"), p.reqStr("token"), p.optBool("reconcileCatalog", true)).getOrThrow(),
    )
    "pollSyncUpdates" -> JsonPrimitive(engine.pollSyncUpdates(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "reloadLocalMirrors" -> { engine.reloadLocalMirrors(); JsonNull }
    "stopSyncLoop" -> { engine.stopSyncLoop(); JsonNull }
    "stopSyncLoopAndAwait" -> { engine.stopSyncLoopAndAwait(); JsonNull }
    "startSyncLoop" -> { engine.startSyncLoop(p.reqLong("intervalMs")); JsonNull }
    "reconcileCatalog" -> JsonPrimitive(engine.reconcileCatalog(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "pushSyncHeartbeat" -> {
        engine.pushSyncHeartbeat(p.reqStr("baseUrl"), p.reqStr("token"), p.reqStr("syncStatus"), p.reqStr("lastSummary"))
        JsonNull
    }
    "restoreStorefrontFromLocalMaster" -> json.encodeToJsonElement(
        engine.restoreStorefrontFromLocalMaster(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow(),
    )
    "getStorefrontHealth" -> json.encodeToJsonElement(
        engine.getStorefrontHealth(p.reqStr("baseUrl"), p.optStr("token")).getOrThrow(),
    )
    "getAllListings" -> json.encodeToJsonElement(engine.getAllListings())
    "getListing" -> engine.getListing(p.reqStr("inventoryItemId"))?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "getListingBySku" -> engine.getListingBySku(p.reqStr("sku"))?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "getMergedListingsWithCompletedOrderItems" -> json.encodeToJsonElement(engine.getMergedListingsWithCompletedOrderItems())
    "buildOrderReferenceLookup" -> json.encodeToJsonElement(engine.buildOrderReferenceLookup())
    "updateListingStatus" -> {
        engine.updateListingStatus(p.reqStr("inventoryItemId"), p.reqStr("listingStatus"), p.reqDouble("askingPrice"), p.reqStr("lastSyncedAt"))
        JsonNull
    }
    "getRemoteListings" -> json.encodeToJsonElement(
        engine.getRemoteListings(p.reqStr("baseUrl"), p.reqStr("token"), p.optStr("status")).getOrThrow(),
    )
    "pushRemoteStatusUpdate" -> {
        val wire: WirePushRemoteStatusUpdateRequest = p.reqObj(json, "request")
        val res = engine.pushRemoteStatusUpdate(wire.toDomain())
        res?.let { json.encodeToJsonElement(it.getOrThrow()) } ?: JsonNull
    }
    "transitionToSold" -> {
        val wire: WireTransitionToSoldRequest = p.reqObj(json, "request")
        engine.transitionToSold(wire.toDomain())?.let { json.encodeToJsonElement(it) } ?: JsonNull
    }
    "transitionToReserved" -> {
        val wire: WireTransitionToReservedRequest = p.reqObj(json, "request")
        engine.transitionToReserved(wire.toDomain())?.let { json.encodeToJsonElement(it) } ?: JsonNull
    }
    "transitionToActive" -> {
        val wire: WireTransitionToActiveRequest = p.reqObj(json, "request")
        engine.transitionToActive(wire.toDomain())?.let { json.encodeToJsonElement(it) } ?: JsonNull
    }
    "transitionToEnded" -> {
        val wire: WireTransitionToEndedRequest = p.reqObj(json, "request")
        engine.transitionToEnded(wire.toDomain())?.let { json.encodeToJsonElement(it) } ?: JsonNull
    }
    "isWarehouseAvailable" -> JsonPrimitive(engine.isWarehouseAvailable())
    "getWarehouseDatabaseNames" -> json.encodeToJsonElement(engine.getWarehouseDatabaseNames())
    "getWarehouseDatabasePath" -> engine.getWarehouseDatabasePath()?.let { JsonPrimitive(it) } ?: JsonNull
    "setWarehouseDatabasePath" -> { engine.setWarehouseDatabasePath(p.reqStr("path")); JsonNull }
    "getWarehouseItemsForSale" -> json.encodeToJsonElement(engine.getWarehouseItemsForSale())
    "getWarehouseItemById" -> engine.getWarehouseItemById(p.reqStr("inventoryItemId"))?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "getWarehouseItemsByIds" -> json.encodeToJsonElement(engine.getWarehouseItemsByIds(p.reqObj<List<String>>(json, "inventoryItemIds")))
    "getWarehouseAvailableCountries" -> json.encodeToJsonElement(engine.getWarehouseAvailableCountries())
    "getWarehouseImageBytes" -> engine.getWarehouseImageBytes(p.reqStr("hash"))?.let { JsonPrimitive(Base64.encode(it)) } ?: JsonNull
    "addWarehouseProvenanceNote" -> JsonPrimitive(engine.addWarehouseProvenanceNote(p.reqStr("inventoryItemId"), p.reqStr("note"), p.reqStr("title")))
    "clearWarehouseSystemNotes" -> JsonPrimitive(engine.clearWarehouseSystemNotes(p.optStr("inventoryItemId")))
    "applyWarehouseValidationFixes" -> JsonPrimitive(engine.applyWarehouseValidationFixes(p.reqObj(json, "fix")))
    "markWarehouseItemStatus" -> { engine.markWarehouseItemStatus(p.reqStr("inventoryItemId"), p.reqStr("status")); JsonNull }
    "updateWarehouseStorefrontTracking" -> {
        engine.updateWarehouseStorefrontTracking(
            inventoryItemId = p.reqStr("inventoryItemId"),
            storefrontListingId = p.reqStr("storefrontListingId"),
            sku = p.optStr("sku"),
            status = p.reqStr("status"),
            askingPrice = p.optDouble("askingPrice"),
            showcaseUrl = p.optStr("showcaseUrl"),
        )
        JsonNull
    }
    "clearAllWarehouseStorefrontTracking" -> JsonPrimitive(engine.clearAllWarehouseStorefrontTracking())
    "isZeroPriceAllowed" -> JsonPrimitive(engine.isZeroPriceAllowed())
    "publishWarehouseItem" -> {
        val wire: WirePublishWarehouseItemRequest = p.reqObj(json, "request")
        json.encodeToJsonElement(engine.publishWarehouseItem(wire.toDomain()))
    }
    "openItemInOmnix" -> json.encodeToJsonElement(
        engine.openItemInOmnix(
            inventoryItemId = p.optStr("inventoryItemId"),
            referenceItemId = p.optStr("referenceItemId"),
            sku = p.optStr("sku"),
            edit = p.optBool("edit", true),
        ).getOrThrow(),
    )
    else -> UnhandledRpc
}

private suspend fun dispatchFulfillmentAndCustomerRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): Any = when (method) {
    "getRecentSyncEvents" -> json.encodeToJsonElement(engine.getRecentSyncEvents(p.reqLong("limit")))
    "logSyncEvent" -> { engine.logSyncEvent(p.reqObj(json, "request")); JsonNull }
    "getAllInquiries" -> json.encodeToJsonElement(engine.getAllInquiries())
    "getInquiry" -> engine.getInquiry(p.reqStr("inquiryId"))?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "updateInquiryStatus" -> { engine.updateInquiryStatus(p.reqStr("inquiryId"), p.reqStr("status"), p.optStr("sellerReplyNotes")); JsonNull }
    "getAllReservations" -> json.encodeToJsonElement(engine.getAllReservations())
    "getReservationForInventoryItem" -> engine.getReservationForInventoryItem(p.reqStr("inventoryItemId"))?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "saveReservation" -> { engine.saveReservation(p.reqObj(json, "params")); JsonNull }
    "updateReservationStatus" -> {
        engine.updateReservationStatus(p.reqStr("reservationId"), p.reqStr("status"), p.optStr("completedAt"), p.optStr("notes"))
        JsonNull
    }
    "updateReservationDispatch" -> {
        engine.updateReservationDispatch(
            reservationId = p.reqStr("reservationId"),
            status = p.reqStr("status"),
            completedAt = p.optStr("completedAt"),
            dispatchedAt = p.optStr("dispatchedAt"),
            trackingNumber = p.optStr("trackingNumber"),
            trackingCarrier = p.optStr("trackingCarrier"),
            notes = p.optStr("notes"),
        )
        JsonNull
    }
    "extendReservationHold" -> { engine.extendReservationHold(p.reqStr("reservationId"), p.reqStr("holdExpiresAt")); JsonNull }
    "updateReservationPostage" -> { engine.updateReservationPostage(p.reqStr("reservationId"), p.reqDouble("postageAmount")); JsonNull }
    "getMergedReservationsWithMirrorAndArchive" -> json.encodeToJsonElement(engine.getMergedReservationsWithMirrorAndArchive())
    "getStorefrontConfig" -> json.encodeToJsonElement(engine.getStorefrontConfig(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "refreshRemoteOrders" -> json.encodeToJsonElement(engine.refreshRemoteOrders(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "updateRemoteOrder" -> {
        engine.updateRemoteOrder(p.reqStr("baseUrl"), p.reqStr("token"), p.reqObj(json, "request")).getOrThrow()
        JsonNull
    }
    "getAllStorefrontCustomers" -> json.encodeToJsonElement(engine.getAllStorefrontCustomers())
    "upsertStorefrontCustomers" -> { engine.upsertStorefrontCustomers(p.reqObj(json, "customers")); JsonNull }
    "refreshRemoteCustomers" -> json.encodeToJsonElement(engine.refreshRemoteCustomers(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "updateRemoteCustomer" -> {
        engine.updateRemoteCustomer(p.reqStr("baseUrl"), p.reqStr("token"), p.reqObj(json, "request")).getOrThrow()
        JsonNull
    }
    "importOcfArchiveToLocalMirror" -> json.encodeToJsonElement(engine.importOcfArchiveToLocalMirror(p.reqStr("rawJson")))
    "importOcfArchiveRemote" -> json.encodeToJsonElement(
        engine.importOcfArchiveRemote(p.reqStr("baseUrl"), p.reqStr("token"), p.reqStr("rawJson")).getOrThrow(),
    )
    "getAllStorefrontOrders" -> json.encodeToJsonElement(engine.getAllStorefrontOrders())
    "upsertStorefrontOrders" -> { engine.upsertStorefrontOrders(p.reqObj(json, "orders")); JsonNull }
    "countStorefrontCustomers" -> JsonPrimitive(engine.countStorefrontCustomers())
    "countStorefrontOrders" -> JsonPrimitive(engine.countStorefrontOrders())
    "countCmsAssets" -> JsonPrimitive(engine.countCmsAssets())
    "getStorefrontConfigSnapshot" -> engine.getStorefrontConfigSnapshot()?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "aggregateStorefrontOrders" -> json.encodeToJsonElement(
        engine.aggregateStorefrontOrders(
            mirroredOrders = p.optObj(json, "mirroredOrders"),
            completedOnly = p.optBool("completedOnly"),
            requireBuyerEmailForReservations = p.optBool("requireBuyerEmailForReservations"),
            includeSoldListings = p.optBool("includeSoldListings"),
            includeArchiveFile = p.optBool("includeArchiveFile", true),
            truncateDatesToIsoDay = p.optBool("truncateDatesToIsoDay"),
            baseUrl = p.optStr("baseUrl").orEmpty(),
        ),
    )
    else -> UnhandledRpc
}

@OptIn(ExperimentalEncodingApi::class)
private suspend fun dispatchSettingsAndBackupRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): Any = when (method) {
    "getSetting" -> engine.getSetting(p.reqStr("key"))?.let { JsonPrimitive(it) } ?: JsonNull
    "getStringSetting" -> JsonPrimitive(engine.getStringSetting(p.reqStr("key"), p.reqStr("defaultValue")))
    "getIntSetting" -> JsonPrimitive(engine.getIntSetting(p.reqStr("key"), p.optInt("defaultValue")))
    "getBooleanSetting" -> JsonPrimitive(engine.getBooleanSetting(p.reqStr("key"), p.optBool("defaultValue")))
    "setSetting" -> { engine.setSetting(p.reqStr("key"), p.reqStr("value")); JsonNull }
    "saveSettingsBatch" -> { engine.saveSettingsBatch(p.reqObj(json, "entries")); JsonNull }
    "isDaemonPaused" -> JsonPrimitive(engine.isDaemonPaused())
    "isDaemonServiceActive" -> JsonPrimitive(engine.isDaemonServiceActive())
    "getMinimumBundleValue" -> JsonPrimitive(engine.getMinimumBundleValue())
    "setMinimumBundleValue" -> { engine.setMinimumBundleValue(p.reqDouble("value")); JsonNull }
    "loadEmailTemplatesConfig" -> json.encodeToJsonElement(engine.loadEmailTemplatesConfig())
    "saveEmailTemplatesConfig" -> { engine.saveEmailTemplatesConfig(p.reqObj(json, "config")); JsonNull }
    "getShippingRateOptions" -> json.encodeToJsonElement(engine.getShippingRateOptions())
    "setShippingRateOptions" -> { engine.setShippingRateOptions(p.reqObj(json, "options")); JsonNull }
    "hasStorefrontConfigSnapshot" -> JsonPrimitive(engine.hasStorefrontConfigSnapshot())
    "saveStorefrontConfigSnapshot" -> { engine.saveStorefrontConfigSnapshot(p.reqObj(json, "payload")); JsonNull }
    "isStorefrontConfigDirty" -> JsonPrimitive(engine.isStorefrontConfigDirty())
    "setStorefrontConfigDirty" -> { engine.setStorefrontConfigDirty(p.optBool("dirty")); JsonNull }
    "updateStorefrontConfig" -> json.encodeToJsonElement(
        engine.updateStorefrontConfig(p.reqStr("baseUrl"), p.reqStr("token"), p.reqObj(json, "payload")).getOrThrow(),
    )
    "sendTestEmail" -> JsonPrimitive(engine.sendTestEmail(p.reqStr("baseUrl"), p.reqStr("token"), p.reqStr("recipient")).getOrThrow())
    "getCmsAssetBytes" -> engine.getCmsAssetBytes(p.reqStr("hash"))?.let { JsonPrimitive(Base64.encode(it)) } ?: JsonNull
    "saveCmsAsset" -> {
        engine.saveCmsAsset(p.reqStr("hash"), p.optStr("contentType") ?: "image/jpeg", Base64.decode(p.reqStr("dataBase64")))
        JsonNull
    }
    "fetchRemoteImageBytes" -> JsonPrimitive(
        Base64.encode(engine.fetchRemoteImageBytes(p.reqStr("baseUrl"), p.reqStr("pathOrUrl")).getOrThrow()),
    )
    "uploadRemoteImage" -> {
        engine.uploadRemoteImage(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
            hash = p.reqStr("hash"),
            bytes = Base64.decode(p.reqStr("dataBase64")),
            mimeType = p.optStr("mimeType") ?: "image/jpeg",
        ).getOrThrow()
        JsonNull
    }
    "getPluginsSnapshot" -> json.encodeToJsonElement(engine.getPluginsSnapshot())
    "savePluginsSnapshot" -> { engine.savePluginsSnapshot(p.reqObj(json, "plugins")); JsonNull }
    "getRemotePlugins" -> json.encodeToJsonElement(engine.getRemotePlugins(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "updateRemotePlugin" -> json.encodeToJsonElement(
        engine.updateRemotePlugin(p.reqStr("baseUrl"), p.reqStr("token"), p.reqObj(json, "request")).getOrThrow(),
    )
    "getRemoteVaultStatus" -> json.encodeToJsonElement(engine.getRemoteVaultStatus(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow())
    "uploadVaultBackup" -> json.encodeToJsonElement(
        engine.uploadVaultBackup(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
            encryptedBytes = Base64.decode(p.reqStr("dataBase64")),
            sha256Hex = p.reqStr("sha256Hex"),
            keyFingerprint = p.reqStr("keyFingerprint"),
        ).getOrThrow(),
    )
    "downloadLatestVaultBackup" -> JsonPrimitive(
        Base64.encode(engine.downloadLatestVaultBackup(p.reqStr("baseUrl"), p.reqStr("token")).getOrThrow()),
    )
    "getApiKeysStatus" -> json.encodeToJsonElement(
        engine.getApiKeysStatus(p.reqStr("baseUrl"), p.reqStr("token"), p.optBool("ensurePulseKey", true)).getOrThrow(),
    )
    "rotateApiKey" -> json.encodeToJsonElement(
        engine.rotateApiKey(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
            target = p.reqStr("target"),
            newKey = p.optStr("newKey"),
            graceSeconds = p["graceSeconds"]?.jsonPrimitive?.intOrNull,
        ).getOrThrow(),
    )
    "purgeAllRemoteListings" -> json.encodeToJsonElement(
        engine.purgeAllRemoteListings(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
            purge = p.optBool("purge", true),
            purgeOrders = p.optBool("purgeOrders"),
            purgeCustomers = p.optBool("purgeCustomers"),
        ).getOrThrow(),
    )
    "clearAllStorefrontRecords" -> { engine.clearAllStorefrontRecords(); JsonNull }
    "exportShopData" -> json.encodeToJsonElement(engine.exportShopData(p.reqObj(json, "options")))
    "loadBackupEncryptionConfig" -> engine.loadBackupEncryptionConfig()?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "saveBackupEncryptionConfig" -> { engine.saveBackupEncryptionConfig(p.reqObj(json, "config")); JsonNull }
    "setEncryptLocalSnapshots" -> { engine.setEncryptLocalSnapshots(p.optBool("enabled")); JsonNull }
    "isBackupIncludeWarehouseEnabled" -> JsonPrimitive(engine.isBackupIncludeWarehouseEnabled())
    "setBackupIncludeWarehouseEnabled" -> { engine.setBackupIncludeWarehouseEnabled(p.optBool("enabled")); JsonNull }
    "isStorefrontVaultEnabled" -> JsonPrimitive(engine.isStorefrontVaultEnabled())
    "setStorefrontVaultEnabled" -> { engine.setStorefrontVaultEnabled(p.optBool("enabled")); JsonNull }
    "getVaultLastUploadedEpochMs" -> engine.getVaultLastUploadedEpochMs()?.let { JsonPrimitive(it) } ?: JsonNull
    "recordVaultLastUploadedEpochMs" -> { engine.recordVaultLastUploadedEpochMs(p.reqLong("epochMs")); JsonNull }
    "recordExternalEncryptedBackupEpochMs" -> { engine.recordExternalEncryptedBackupEpochMs(p.reqLong("epochMs")); JsonNull }
    "computeCurrentBackupHealth" -> engine.computeCurrentBackupHealth()?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "computeDetailedBackupHealth" -> json.encodeToJsonElement(engine.computeDetailedBackupHealth())
    "getDaemonBackupConfigInfo" -> json.encodeToJsonElement(engine.getDaemonBackupConfigInfo())
    "setDaemonAutoBackupDirectory" -> json.encodeToJsonElement(
        engine.setDaemonAutoBackupDirectory(p.optStr("directoryPath")).getOrThrow(),
    )
    "listDaemonBackups" -> json.encodeToJsonElement(engine.listDaemonBackups())
    "createSafetySnapshot" -> json.encodeToJsonElement(
        engine.createSafetySnapshot(p.optStr("prefix") ?: "backoffice-safety").getOrThrow(),
    )
    "ensureScheduledAutoBackup" -> engine.ensureScheduledAutoBackup(
        intervalHours = p.optInt("intervalHours", 24),
        maxRetained = p.optInt("maxRetained", 14),
        includeWarehouseDatabases = p.optBool("includeWarehouseDatabases"),
    ).getOrThrow()?.let { json.encodeToJsonElement(it) } ?: JsonNull
    "exportBackupBytes" -> json.encodeToJsonElement(
        engine.exportBackupBytes(
            encrypt = p.optBool("encrypt"),
            includeWarehouseDatabases = p.optBool("includeWarehouseDatabases"),
        ).getOrThrow().toWire(),
    )
    "validateDaemonBackup" -> json.encodeToJsonElement(
        engine.validateDaemonBackup(p.reqStr("backupPath")).getOrThrow(),
    )
    "restoreFromDaemonBackup" -> json.encodeToJsonElement(
        engine.restoreFromDaemonBackup(
            backupPath = p.reqStr("backupPath"),
            passphrase = p.optStr("passphrase"),
            restoreWarehouseDatabases = p.optBool("restoreWarehouseDatabases"),
            warehouseRestoreTargetDir = p.optStr("warehouseRestoreTargetDir"),
        ).getOrThrow(),
    )
    "validateBackupBytes" -> json.encodeToJsonElement(
        engine.validateBackupBytes(
            fileName = p.reqStr("fileName"),
            bytes = Base64.decode(p.reqStr("dataBase64")),
        ).getOrThrow(),
    )
    "restoreFromBackupBytes" -> json.encodeToJsonElement(
        engine.restoreFromBackupBytes(
            fileName = p.reqStr("fileName"),
            bytes = Base64.decode(p.reqStr("dataBase64")),
            passphrase = p.optStr("passphrase"),
            restoreWarehouseDatabases = p.optBool("restoreWarehouseDatabases"),
            warehouseRestoreTargetDir = p.optStr("warehouseRestoreTargetDir"),
        ).getOrThrow(),
    )
    "uploadBackupToStorefrontVault" -> json.encodeToJsonElement(
        engine.uploadBackupToStorefrontVault(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
        ).getOrThrow(),
    )
    "restoreFromStorefrontVault" -> json.encodeToJsonElement(
        engine.restoreFromStorefrontVault(
            baseUrl = p.reqStr("baseUrl"),
            token = p.reqStr("token"),
            passphrase = p.reqStr("passphrase"),
        ).getOrThrow(),
    )
    "exportShopDataZipBytes" -> json.encodeToJsonElement(
        engine.exportShopDataZipBytes(
            includeImages = p.optBool("includeImages", true),
        ).getOrThrow().toWire(),
    )
    else -> UnhandledRpc
}

@OptIn(ExperimentalEncodingApi::class)
private suspend fun dispatchPrintingRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): Any = when (method) {
    "renderOrderSlipPdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderOrderSlipPdfBytes(p.reqObj(json, "orderData")).getOrThrow()),
    )
    "renderShippingLabelPdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderShippingLabelPdfBytes(p.reqObj(json, "orderData")).getOrThrow()),
    )
    "renderPickingListPdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderPickingListPdfBytes(p.reqObj(json, "orderData")).getOrThrow()),
    )
    "renderBatchPickingListPdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderBatchPickingListPdfBytes(p.reqObj(json, "orders")).getOrThrow()),
    )
    "renderInvoicePdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderInvoicePdfBytes(p.reqObj(json, "orderData")).getOrThrow()),
    )
    "renderRecoverySheetPdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderRecoverySheetPdfBytes(p.reqObj(json, "data")).getOrThrow()),
    )
    "renderTestPagePdfBytes" -> JsonPrimitive(
        Base64.encode(engine.renderTestPagePdfBytes(p.optStr("printerName"), p.optBool("labelMode")).getOrThrow()),
    )
    "getDaemonPrinters" -> json.encodeToJsonElement(engine.getDaemonPrinters())
    "printPdfOnDaemon" -> JsonPrimitive(
        engine.printPdfOnDaemon(
            pdfBytes = Base64.decode(p.reqStr("pdfBase64")),
            printerName = p.optStr("printerName"),
            jobName = p.optStr("jobName") ?: "omnix_document",
        ).getOrThrow(),
    )
    else -> UnhandledRpc
}

private suspend fun dispatchPluginRpc(
    engine: BackofficeEngine,
    json: Json,
    method: String,
    p: JsonObject,
): Any = when (method) {
    "getBackofficePlugins" -> json.encodeToJsonElement(engine.getBackofficePlugins())
    "saveBackofficePluginConfig" -> json.encodeToJsonElement(
        engine.saveBackofficePluginConfig(p.reqObj(json, "update")).getOrThrow(),
    )
    "registerCustomBackofficePlugin" -> json.encodeToJsonElement(
        engine.registerCustomBackofficePlugin(p.reqObj(json, "descriptor")).getOrThrow(),
    )
    "removeCustomBackofficePlugin" -> {
        engine.removeCustomBackofficePlugin(p.reqStr("pluginId")).getOrThrow()
        JsonPrimitive(true)
    }
    "executeBackofficePlugin" -> {
        val rawReq: org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest = p.reqObj(json, "request")
        // Remote thin clients must not direct daemon-side plugins to arbitrary host filesystem paths.
        json.encodeToJsonElement(
            engine.executeBackofficePlugin(rawReq.copy(outputPath = null)).getOrThrow(),
        )
    }
    else -> UnhandledRpc
}
