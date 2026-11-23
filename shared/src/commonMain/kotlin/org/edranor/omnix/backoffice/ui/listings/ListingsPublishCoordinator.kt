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

package org.edranor.omnix.backoffice.ui.listings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.storefront.domain.ListingValidationFailureKind
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

internal class ListingsPublishCoordinator(
    private val warehouseGateway: WarehouseGateway,
    private val lifecycleCoordinator: ListingLifecycleCoordinator,
    private val uiState: MutableStateFlow<ListingsUiState>,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val onReloadData: () -> Unit,
) {
    private val publishMutex = Mutex()

    fun publishItem(
        item: WarehouseItemSummary,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
    ) {
        scope.launch(ioDispatcher) {
            publishSingleItemInternal(item, askingPrice, reloadAfter = true)
        }
    }

    private suspend fun publishSingleItemInternal(
        item: WarehouseItemSummary,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
        reloadAfter: Boolean = true,
    ): Boolean = publishMutex.withLock {
        if (reloadAfter) {
            uiState.update { it.copy(isLoading = true) }
        }

        try {
            val outcome = lifecycleCoordinator.publishWarehouseItem(
                org.edranor.omnix.backoffice.storefront.domain.PublishWarehouseItemRequest(
                    item = item,
                    askingPriceOverride = askingPrice,
                    markInvalidOnConnectivityFailure = false,
                    eventId = "evt_pub_${item.inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    eventSummaryBuilder = { payload, assignedSku, _ ->
                        "Published item ${item.title} with SKU $assignedSku on ${payload.targetChannel}."
                    },
                ),
            )
            when (outcome) {
                is ListingPublishOutcome.Published -> {
                    if (reloadAfter) {
                        uiState.update {
                            it.copy(
                                isLoading = false,
                                statusMessage = "Item published successfully with SKU ${outcome.response.sku}!",
                            )
                        }
                        onReloadData()
                    }
                    true
                }
                is ListingPublishOutcome.ValidationFailed -> {
                    if (reloadAfter) {
                        val uiError = when (outcome.kind) {
                            ListingValidationFailureKind.ZERO_PRICE ->
                                "Validation failed for ${item.title}: £0.00 asking price is not permitted."
                            ListingValidationFailureKind.MISSING_IMAGES ->
                                "Validation failed for ${item.title}: Item has no images attached. At least one image is required."
                            ListingValidationFailureKind.MISSING_CATALOG_METADATA ->
                                "Validation failed for ${item.title}: ${outcome.message}"
                        }
                        uiState.update { current ->
                            current.copy(
                                isLoading = false,
                                errorMessage = uiError,
                            )
                        }
                        onReloadData()
                    }
                    false
                }
                is ListingPublishOutcome.RemoteRejected -> {
                    if (reloadAfter) {
                        uiState.update { current ->
                            current.copy(
                                isLoading = false,
                                errorMessage = "Publishing failed for ${item.title}: ${outcome.errorDetail}",
                            )
                        }
                        onReloadData()
                    }
                    false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warehouseGateway.markItemStatus(item.inventoryItemId, WarehouseItemStatus.FOR_SALE_INVALID.name)
            warehouseGateway.addProvenanceNote(
                inventoryItemId = item.inventoryItemId,
                note = "Publishing error: ${e.message}",
                title = "Publishing Pipeline Error",
            )
            uiState.update { current ->
                current.copy(
                    isLoading = if (reloadAfter) false else current.isLoading,
                    errorMessage = "Error publishing ${item.title}: ${e.message}",
                )
            }
            if (reloadAfter) onReloadData()
            false
        }
    }

    fun retryPublish(
        item: WarehouseItemSummary,
        newPrice: Double? = null,
    ) {
        val targetPrice = newPrice ?: item.askingPrice ?: item.purchasePrice ?: 0.0
        publishItem(item = item.copy(askingPrice = targetPrice), askingPrice = targetPrice)
    }

    fun applyValidationFixes(
        item: WarehouseItemSummary,
        fix: WarehouseValidationFix,
        publishAfterFix: Boolean = false,
    ) {
        scope.launch(ioDispatcher) {
            uiState.update { it.copy(isLoading = true) }
            warehouseGateway.applyValidationFixes(fix)
            val refreshed = warehouseGateway.getItemById(item.inventoryItemId)
                ?: item.copy(
                    title = fix.title?.takeIf { it.isNotBlank() } ?: item.title,
                    countryName = fix.countryName?.takeIf { it.isNotBlank() } ?: item.countryName,
                    issueYear = fix.issueYear ?: item.issueYear,
                    faceValue = fix.faceValue?.takeIf { it.isNotBlank() } ?: item.faceValue,
                    askingPrice = fix.askingPrice ?: item.askingPrice,
                )
            if (publishAfterFix) {
                val targetPrice = fix.askingPrice ?: refreshed.askingPrice ?: refreshed.purchasePrice ?: 0.0
                publishItem(
                    item = refreshed.copy(askingPrice = targetPrice),
                    askingPrice = targetPrice,
                )
            } else {
                uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Saved validation fixes to Omnix database.",
                    )
                }
                onReloadData()
            }
        }
    }

    fun dismissToOwned(inventoryItemId: String) {
        scope.launch(ioDispatcher) {
            uiState.update { it.copy(isLoading = true) }
            warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.OWNED.name)
            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Validation exception dismissed: Item returned to Owned inventory status.",
                title = "Validation Exception Dismissed",
            )
            uiState.update { current ->
                current.copy(
                    isLoading = false,
                    selectedItemIds = current.selectedItemIds - inventoryItemId,
                    statusMessage = "Item dismissed back to Owned inventory.",
                )
            }
            onReloadData()
        }
    }

    fun dismissSelectedToOwned() {
        scope.launch(ioDispatcher) {
            val ids = uiState.value.selectedItemIds
            if (ids.isEmpty()) return@launch
            uiState.update { it.copy(isLoading = true) }
            for (id in ids) {
                warehouseGateway.markItemStatus(id, WarehouseItemStatus.OWNED.name)
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = id,
                    note = "Validation exception dismissed in bulk: Item returned to Owned inventory status.",
                    title = "Validation Exception Dismissed",
                )
            }
            uiState.update {
                it.copy(
                    isLoading = false,
                    selectedItemIds = emptySet(),
                    statusMessage = "Dismissed ${ids.size} items back to Owned inventory.",
                )
            }
            onReloadData()
        }
    }

    fun bulkPublish(
        skipZeroPrice: Boolean = true,
    ) {
        scope.launch(ioDispatcher) {
            uiState.update { it.copy(isLoading = true) }

            val stateSnapshot = uiState.value
            val selectedItems = stateSnapshot.exceptionItems.filter {
                stateSnapshot.selectedItemIds.contains(it.inventoryItemId)
            }

            val allowZeroPrice = lifecycleCoordinator.isZeroPriceAllowed()
            var count = 0
            var skipped = 0
            for (item in selectedItems) {
                val price = item.askingPrice ?: item.purchasePrice ?: 0.0
                if (skipZeroPrice && allowZeroPrice && price <= 0.0) {
                    skipped++
                    continue
                }
                val published = publishSingleItemInternal(
                    item = item,
                    askingPrice = item.askingPrice ?: item.purchasePrice,
                    reloadAfter = false,
                )
                if (published) count++ else skipped++
            }

            val msg = if (skipped > 0) {
                "Successfully published $count items ($skipped unpriced items skipped)!"
            } else {
                "Successfully published $count items!"
            }

            uiState.update {
                it.copy(
                    isLoading = false,
                    isBulkDialogOpen = false,
                    selectedItemIds = emptySet(),
                    statusMessage = msg,
                )
            }
            onReloadData()
        }
    }
}
