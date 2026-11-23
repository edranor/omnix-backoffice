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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

@Serializable
data class EngineRpcRequest(
    val method: String,
    val params: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class EngineRpcResponse(
    val result: JsonElement? = null,
    val error: String? = null,
)

@Serializable
data class EngineLiveStateSnapshot(
    val syncGeneration: Long = 0L,
    val syncProgress: SyncProgressState = SyncProgressState(),
    val customers: List<StorefrontCustomerDto> = emptyList(),
)

@Serializable
data class WireTransitionToSoldRequest(
    val inventoryItemId: String,
    val soldPrice: Double? = null,
    val soldDate: String,
    val soldTo: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val currency: String? = null,
    val updateListingAskingPrice: Boolean = false,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

@Serializable
data class WireTransitionToReservedRequest(
    val inventoryItemId: String,
    val timestamp: String,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val agreedPrice: Double? = null,
    val currency: String? = null,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

@Serializable
data class WireTransitionToActiveRequest(
    val inventoryItemId: String,
    val timestamp: String,
    val fallbackStorefrontId: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val fallbackPrice: Double? = null,
    val currency: String? = null,
    val expirePendingReservationNotesSuffix: String? = null,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

@Serializable
data class WireTransitionToEndedRequest(
    val inventoryItemId: String? = null,
    val storefrontListingIdOverride: String? = null,
    val purge: Boolean = false,
    val warehouseStatusOnEnd: String? = null,
    val askingPriceOverride: Double? = null,
    val timestamp: String,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

@Serializable
data class WirePushRemoteStatusUpdateRequest(
    val inventoryItemId: String,
    val targetStatus: String,
    val fallbackStorefrontId: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val fallbackPrice: Double? = null,
    val fallbackCurrency: String? = null,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

@Serializable
data class WirePublishWarehouseItemRequest(
    val item: WarehouseItemSummary,
    val askingPriceOverride: Double? = null,
    val requireCatalogMetadata: Boolean = false,
    val skipDuplicateInvalidMarking: Boolean = false,
    val markInvalidOnConnectivityFailure: Boolean = false,
    val validationNotePrefix: String = "Publishing validation failed",
    val rejectionNotePrefix: String = "Storefront publishing rejected",
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val timestamp: String,
    val eventId: String? = null,
)

internal fun TransitionToSoldRequest.toWire() = WireTransitionToSoldRequest(
    inventoryItemId = inventoryItemId,
    soldPrice = soldPrice,
    soldDate = soldDate,
    soldTo = soldTo,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    currency = currency,
    updateListingAskingPrice = updateListingAskingPrice,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun WireTransitionToSoldRequest.toDomain() = TransitionToSoldRequest(
    inventoryItemId = inventoryItemId,
    soldPrice = soldPrice,
    soldDate = soldDate,
    soldTo = soldTo,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    currency = currency,
    updateListingAskingPrice = updateListingAskingPrice,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun TransitionToReservedRequest.toWire() = WireTransitionToReservedRequest(
    inventoryItemId = inventoryItemId,
    timestamp = timestamp,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    agreedPrice = agreedPrice,
    currency = currency,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun WireTransitionToReservedRequest.toDomain() = TransitionToReservedRequest(
    inventoryItemId = inventoryItemId,
    timestamp = timestamp,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    agreedPrice = agreedPrice,
    currency = currency,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun TransitionToActiveRequest.toWire() = WireTransitionToActiveRequest(
    inventoryItemId = inventoryItemId,
    timestamp = timestamp,
    fallbackStorefrontId = fallbackStorefrontId,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    fallbackPrice = fallbackPrice,
    currency = currency,
    expirePendingReservationNotesSuffix = expirePendingReservationNotesSuffix,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun WireTransitionToActiveRequest.toDomain() = TransitionToActiveRequest(
    inventoryItemId = inventoryItemId,
    timestamp = timestamp,
    fallbackStorefrontId = fallbackStorefrontId,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    fallbackPrice = fallbackPrice,
    currency = currency,
    expirePendingReservationNotesSuffix = expirePendingReservationNotesSuffix,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun TransitionToEndedRequest.toWire() = WireTransitionToEndedRequest(
    inventoryItemId = inventoryItemId,
    storefrontListingIdOverride = storefrontListingIdOverride,
    purge = purge,
    warehouseStatusOnEnd = warehouseStatusOnEnd,
    askingPriceOverride = askingPriceOverride,
    timestamp = timestamp,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun WireTransitionToEndedRequest.toDomain() = TransitionToEndedRequest(
    inventoryItemId = inventoryItemId,
    storefrontListingIdOverride = storefrontListingIdOverride,
    purge = purge,
    warehouseStatusOnEnd = warehouseStatusOnEnd,
    askingPriceOverride = askingPriceOverride,
    timestamp = timestamp,
    syncRemote = syncRemote,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun PushRemoteStatusUpdateRequest.toWire() = WirePushRemoteStatusUpdateRequest(
    inventoryItemId = inventoryItemId,
    targetStatus = targetStatus,
    fallbackStorefrontId = fallbackStorefrontId,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    fallbackPrice = fallbackPrice,
    fallbackCurrency = fallbackCurrency,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun WirePushRemoteStatusUpdateRequest.toDomain() = PushRemoteStatusUpdateRequest(
    inventoryItemId = inventoryItemId,
    targetStatus = targetStatus,
    fallbackStorefrontId = fallbackStorefrontId,
    fallbackSku = fallbackSku,
    fallbackTitle = fallbackTitle,
    fallbackPrice = fallbackPrice,
    fallbackCurrency = fallbackCurrency,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
)

internal fun PublishWarehouseItemRequest.toWire() = WirePublishWarehouseItemRequest(
    item = item,
    askingPriceOverride = askingPriceOverride,
    requireCatalogMetadata = requireCatalogMetadata,
    skipDuplicateInvalidMarking = skipDuplicateInvalidMarking,
    markInvalidOnConnectivityFailure = markInvalidOnConnectivityFailure,
    validationNotePrefix = validationNotePrefix,
    rejectionNotePrefix = rejectionNotePrefix,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
    timestamp = timestamp,
    eventId = eventId,
)

internal fun WirePublishWarehouseItemRequest.toDomain() = PublishWarehouseItemRequest(
    item = item,
    askingPriceOverride = askingPriceOverride,
    requireCatalogMetadata = requireCatalogMetadata,
    skipDuplicateInvalidMarking = skipDuplicateInvalidMarking,
    markInvalidOnConnectivityFailure = markInvalidOnConnectivityFailure,
    validationNotePrefix = validationNotePrefix,
    rejectionNotePrefix = rejectionNotePrefix,
    baseUrlOverride = baseUrlOverride,
    tokenOverride = tokenOverride,
    timestamp = timestamp,
    eventId = eventId,
)
