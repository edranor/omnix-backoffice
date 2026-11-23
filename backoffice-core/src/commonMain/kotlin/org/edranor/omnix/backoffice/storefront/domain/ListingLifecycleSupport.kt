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
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.validationIssues
import kotlin.random.Random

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
    val timestamp: String = BackofficeRepository.currentIsoTimestamp(),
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
    val timestamp: String = BackofficeRepository.currentIsoTimestamp(),
    val validationNotePrefix: String = "Listing update validation failed",
    val eventType: String? = "LISTING_REVISED",
    val eventId: String? = null,
    val eventSummaryBuilder: (suspend (effectivePayload: ListingPayload, immutableSku: String, payloadJson: String) -> String)? = null,
)

/**
 * Validates listing inputs against BackOffice publishing policies and records warehouse
 * provenance notes when items fail validation.
 */
internal class ListingInputValidator(
    private val warehouseGateway: WarehouseGateway,
    private val isZeroPriceAllowed: () -> Boolean,
) {
    suspend fun validateListingInput(
        inventoryItemId: String,
        askingPrice: Double?,
        hasImages: Boolean,
        warehouseItemForMetadataCheck: WarehouseItemSummary? = null,
        requireCatalogMetadata: Boolean = false,
        currentItemStatus: String? = null,
        skipDuplicateInvalidMarking: Boolean = false,
        validationNotePrefix: String = "Publishing validation failed",
    ): ListingPublishOutcome.ValidationFailed? {
        val allowZeroPrice = isZeroPriceAllowed()
        val effectivePrice = askingPrice ?: 0.0

        if (effectivePrice <= 0.0 && !allowZeroPrice) {
            if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = inventoryItemId,
                    note = "$validationNotePrefix: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                    title = "Validation Failed: £0.00 Price",
                )
            }
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.ZERO_PRICE,
                message = "Zero-price (£0.00) listings are not permitted by BackOffice policy.",
            )
        }

        if (!hasImages) {
            if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = inventoryItemId,
                    note = "$validationNotePrefix: Item has no images attached. At least one image is required.",
                    title = "Validation Failed: Missing Images",
                )
            }
            return ListingPublishOutcome.ValidationFailed(
                kind = ListingValidationFailureKind.MISSING_IMAGES,
                message = "Item has no images attached. At least one image is required by BackOffice policy.",
            )
        }

        if (requireCatalogMetadata && warehouseItemForMetadataCheck != null) {
            val metadataIssues = warehouseItemForMetadataCheck.validationIssues(allowZeroPrice = allowZeroPrice)
                .filterNot {
                    it == "Missing Image(s)" ||
                        it == "£0.00 Asking Price" ||
                        it == warehouseItemForMetadataCheck.lastErrorMessage?.trim()
                }
            if (metadataIssues.isNotEmpty()) {
                val reasonStr = metadataIssues.joinToString(", ")
                if (!skipDuplicateInvalidMarking || currentItemStatus != WarehouseItemStatus.FOR_SALE_INVALID.name) {
                    warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = inventoryItemId,
                        note = "$validationNotePrefix: Item is missing required catalog data ($reasonStr).",
                        title = "Validation Failed: $reasonStr",
                    )
                }
                return ListingPublishOutcome.ValidationFailed(
                    kind = ListingValidationFailureKind.MISSING_CATALOG_METADATA,
                    message = "Item is missing required catalog data ($reasonStr).",
                    details = metadataIssues,
                )
            }
        }

        return null
    }
}

internal object ListingLifecycleSupport {
    private const val HEX_CHARS = "0123456789abcdef"

    fun randomHexId(length: Int): String =
        CharArray(length) { HEX_CHARS[Random.nextInt(HEX_CHARS.length)] }.concatToString()

    fun isConnectivityFailure(errorMessage: String): Boolean {
        val lower = errorMessage.lowercase()
        return lower.contains("failed to connect") ||
            lower.contains("connection refused") ||
            lower.contains("connectexception") ||
            lower.contains("sockettimeoutexception") ||
            lower.contains("socket timeout") ||
            lower.contains("connect timeout") ||
            lower.contains("timed out") ||
            lower.contains("timeout") ||
            lower.contains("unresolvedaddressexception") ||
            lower.contains("connection reset") ||
            lower.contains("eofexception") ||
            lower.contains("network is unreachable") ||
            lower.contains("no route to host") ||
            lower.contains("storefront offline")
    }
}
