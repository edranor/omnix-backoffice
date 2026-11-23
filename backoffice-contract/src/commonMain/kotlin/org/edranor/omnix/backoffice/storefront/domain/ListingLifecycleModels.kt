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
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

data class PublishWarehouseItemRequest(
    val item: WarehouseItemSummary,
    val askingPriceOverride: Double? = null,
    val requireCatalogMetadata: Boolean = false,
    val skipDuplicateInvalidMarking: Boolean = false,
    val markInvalidOnConnectivityFailure: Boolean = false,
    val validationNotePrefix: String = "Publishing validation failed",
    val rejectionNotePrefix: String = "Storefront publishing rejected",
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val timestamp: String = PlatformTime.currentIsoTimestamp(),
    val eventId: String? = null,
    val eventSummaryBuilder: (suspend (payload: ListingPayload, assignedSku: String, payloadJson: String) -> String)? = null,
    val onBeforeUploadImages: ((assignedSku: String, missingCount: Int) -> Unit)? = null,
    val onBeforePublish: ((assignedSku: String) -> Unit)? = null,
)

@Serializable
enum class ListingValidationFailureKind {
    ZERO_PRICE,
    MISSING_IMAGES,
    MISSING_CATALOG_METADATA,
}

@Serializable
sealed class ListingPublishOutcome {
    @Serializable
    data class Published(
        val response: ListingResponse,
        val payload: ListingPayload,
        val payloadJson: String,
    ) : ListingPublishOutcome()

    @Serializable
    data class ValidationFailed(
        val kind: ListingValidationFailureKind,
        val message: String,
        val details: List<String> = emptyList(),
    ) : ListingPublishOutcome()

    @Serializable
    data class RemoteRejected(
        val errorDetail: String,
        val isConnectivityFailure: Boolean,
    ) : ListingPublishOutcome()
}

sealed class ListingUpdateOutcome {
    data class Updated(
        val response: ListingResponse,
        val payload: ListingPayload,
        val payloadJson: String,
        val remoteWarning: String? = null,
    ) : ListingUpdateOutcome()

    data class ValidationFailed(
        val kind: ListingValidationFailureKind,
        val message: String,
    ) : ListingUpdateOutcome()

    data class RemoteRejected(
        val errorDetail: String,
        val isConnectivityFailure: Boolean,
    ) : ListingUpdateOutcome()
}

data class UpdateListingPayloadRequest(
    val payload: ListingPayload,
    val storefrontListingIdHint: String? = null,
    val validateInput: Boolean = true,
    val syncImages: Boolean = true,
    val failOnRemoteError: Boolean = true,
    val listingTitleOverride: String? = payload.item.title,
    val fallbackShowcaseUrl: String? = null,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val timestamp: String = PlatformTime.currentIsoTimestamp(),
    val validationNotePrefix: String = "Listing update validation failed",
    val eventType: String? = "LISTING_REVISED",
    val eventId: String? = null,
    val eventSummaryBuilder: (suspend (effectivePayload: ListingPayload, immutableSku: String, payloadJson: String) -> String)? = null,
)

data class TransitionToReservedRequest(
    val inventoryItemId: String,
    val timestamp: String = PlatformTime.currentIsoTimestamp(),
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val agreedPrice: Double? = null,
    val currency: String? = null,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)

data class TransitionToEndedRequest(
    val inventoryItemId: String?,
    val storefrontListingIdOverride: String? = null,
    val purge: Boolean = false,
    val warehouseStatusOnEnd: String? = WarehouseItemStatus.OWNED.name,
    val askingPriceOverride: Double? = null,
    val timestamp: String = PlatformTime.currentIsoTimestamp(),
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)

data class PushRemoteStatusUpdateRequest(
    val inventoryItemId: String,
    val targetStatus: String,
    val existingListing: BackofficeListing? = null,
    val fallbackStorefrontId: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val fallbackPrice: Double? = null,
    val fallbackCurrency: String? = null,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
)

data class TransitionToSoldRequest(
    val inventoryItemId: String,
    val soldPrice: Double?,
    val soldDate: String = PlatformTime.currentIsoTimestamp(),
    val soldTo: String?,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val currency: String? = null,
    val updateListingAskingPrice: Boolean = false,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)

data class TransitionToActiveRequest(
    val inventoryItemId: String,
    val timestamp: String = PlatformTime.currentIsoTimestamp(),
    val fallbackStorefrontId: String? = null,
    val fallbackSku: String? = null,
    val fallbackTitle: String? = null,
    val fallbackPrice: Double? = null,
    val currency: String? = null,
    val expirePendingReservationNotesSuffix: String? = null,
    val syncRemote: Boolean = true,
    val baseUrlOverride: String? = null,
    val tokenOverride: String? = null,
    val onRemoteWarning: ((String) -> Unit)? = null,
)
