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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.SkuGenerator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontPayloadBuilder
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import java.util.UUID

enum class ListingsTab {
    ACTIVE_HISTORICAL,
    EXCEPTIONS,
}

data class ListingsUiState(
    val currentTab: ListingsTab = ListingsTab.ACTIVE_HISTORICAL,
    val searchQuery: String = "",
    val statusFilter: String = "ALL",
    val channelFilter: String = "ALL",
    val exceptionItems: List<WarehouseItemSummary> = emptyList(),
    val historicalListings: List<Storefront_listing> = emptyList(),
    val selectedItemIds: Set<String> = emptySet(),
    val isBulkDialogOpen: Boolean = false,
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class ListingsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val _uiState = MutableStateFlow(ListingsUiState())
    val uiState: StateFlow<ListingsUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    fun setTab(tab: ListingsTab) {
        _uiState.value = _uiState.value.copy(currentTab = tab)
    }

    fun setSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    fun setStatusFilter(status: String) {
        _uiState.value = _uiState.value.copy(statusFilter = status)
    }

    fun setChannelFilter(channel: String) {
        _uiState.value = _uiState.value.copy(channelFilter = channel)
    }

    fun toggleItemSelection(id: String) {
        val current = _uiState.value.selectedItemIds.toMutableSet()
        if (current.contains(id)) current.remove(id) else current.add(id)
        _uiState.value = _uiState.value.copy(selectedItemIds = current)
    }

    fun selectAllExceptions() {
        val allIds = _uiState.value.exceptionItems.map { it.inventoryItemId }.toSet()
        _uiState.value = _uiState.value.copy(selectedItemIds = allIds)
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selectedItemIds = emptySet())
    }

    fun setBulkDialogOpen(open: Boolean) {
        _uiState.value = _uiState.value.copy(isBulkDialogOpen = open)
    }

    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            val boListings = repository.getAllListings()
            val boItemIds = boListings.map { it.inventory_item_id }.toSet()
            val warehouseItems = if (warehouseGateway.isAvailable()) {
                warehouseGateway.getItemsForSale()
            } else emptyList()

            val exceptions = warehouseItems.filter {
                it.status == "FOR_SALE_VALIDATION" &&
                    !boItemIds.contains(it.inventoryItemId) &&
                    it.storefrontStatus != "ACTIVE"
            }

            _uiState.value = _uiState.value.copy(
                isLoading = false,
                exceptionItems = exceptions,
                historicalListings = boListings,
            )
        }
    }

    fun publishItem(
        item: WarehouseItemSummary,
        channel: String? = null,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            val resolvedChannel = channel?.takeIf { it != "COUNTRY_DEFAULT" }
                ?: item.targetChannel
                ?: "EBAY"

            val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
            val effectivePrice = askingPrice ?: item.askingPrice ?: item.purchasePrice ?: 0.0

            // Pre-publish Validation: Zero Asking Price check
            if (effectivePrice <= 0.0 && !allowZeroPrice) {
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Publishing validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                    title = "Validation Failed: £0.00 Price",
                )
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Validation failed for ${item.title}: £0.00 asking price is not permitted.",
                )
                loadData()
                return@launch
            }

            // Pre-publish Validation: Mandatory Images check
            if (item.images.isEmpty()) {
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Publishing validation failed: Specimen has no images attached. At least one image is required.",
                    title = "Validation Failed: Missing Images",
                )
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Validation failed for ${item.title}: Specimen has no images attached. At least one image is required.",
                )
                loadData()
                return@launch
            }

            try {
                val prefix = SkuGenerator.resolveCategoryPrefix(categoryCode = item.categoryCode, categoryName = item.categoryName)
                val existing = repository.getListing(item.inventoryItemId)
                val highestSeq = repository.getMaxSkuNumber(prefix)
                val assignedSku = SkuGenerator.resolveOrGenerateSku(
                    inventoryItemId = item.inventoryItemId,
                    categoryPrefix = prefix,
                    existingSkuForThisItem = existing?.sku ?: item.sku,
                    highestSequenceNumberForPrefix = highestSeq,
                )

                val payload = StorefrontPayloadBuilder.buildListingPayload(
                    item = item,
                    sku = assignedSku,
                    targetChannel = resolvedChannel,
                    askingPrice = askingPrice,
                )

                val sfUrl = repository.getSetting("storefront_url")
                val sfToken = repository.getSetting("storefront_token")
                var remoteId = existing?.storefront_listing_id
                var showcaseUrl = existing?.showcase_url

                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                    val pubRes = apiClient.publishListing(sfUrl, sfToken, payload)
                    if (pubRes.isSuccess) {
                        val resp = pubRes.getOrThrow()
                        remoteId = resp.storefrontListingId
                        showcaseUrl = resp.showcaseUrl
                    } else {
                        // Storefront rejected listing -> transition status to FOR_SALE_VALIDATION
                        val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                        warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                        warehouseGateway.addProvenanceNote(
                            inventoryItemId = item.inventoryItemId,
                            note = "Storefront publishing rejected: $errorDetail",
                            title = "Publishing Error",
                        )
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = "Publishing failed for ${item.title}: $errorDetail",
                        )
                        loadData()
                        return@launch
                    }
                }

                if (remoteId.isNullOrBlank()) {
                    remoteId = "lst_${UUID.randomUUID().toString().take(10)}"
                }

                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)
                repository.saveListing(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    targetChannel = payload.targetChannel,
                    showcaseUrl = showcaseUrl,
                    listingStatus = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    currency = payload.pricing.currency,
                    payloadJson = payloadJson,
                )

                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    status = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    showcaseUrl = showcaseUrl,
                )

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statusMessage = "Specimen published successfully with SKU $assignedSku!",
                )
                loadData()
            } catch (e: Exception) {
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Publishing error: ${e.message}",
                    title = "Publishing Pipeline Error",
                )
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "Error publishing ${item.title}: ${e.message}",
                )
                loadData()
            }
        }
    }

    fun retryPublish(
        item: WarehouseItemSummary,
        newPrice: Double? = null,
        channel: String? = null,
    ) {
        val targetPrice = newPrice ?: item.askingPrice ?: item.purchasePrice ?: 0.0
        publishItem(item = item.copy(askingPrice = targetPrice), channel = channel, askingPrice = targetPrice)
    }

    fun dismissToOwned(inventoryItemId: String) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            warehouseGateway.markItemStatus(inventoryItemId, "OWNED")
            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Validation exception dismissed: Specimen returned to Owned inventory status.",
                title = "Validation Exception Dismissed",
            )
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                selectedItemIds = _uiState.value.selectedItemIds - inventoryItemId,
                statusMessage = "Item dismissed back to Owned inventory.",
            )
            loadData()
        }
    }

    fun dismissSelectedToOwned() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedItemIds
            if (ids.isEmpty()) return@launch
            _uiState.value = _uiState.value.copy(isLoading = true)
            for (id in ids) {
                warehouseGateway.markItemStatus(id, "OWNED")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = id,
                    note = "Validation exception dismissed in bulk: Specimen returned to Owned inventory status.",
                    title = "Validation Exception Dismissed",
                )
            }
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                selectedItemIds = emptySet(),
                statusMessage = "Dismissed ${ids.size} items back to Owned inventory.",
            )
            loadData()
        }
    }

    fun bulkPublish(targetChannel: String = "COUNTRY_DEFAULT", skipZeroPrice: Boolean = true) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            val selectedItems = _uiState.value.exceptionItems.filter {
                _uiState.value.selectedItemIds.contains(it.inventoryItemId)
            }

            val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
            var count = 0
            var skipped = 0
            for (item in selectedItems) {
                if (item.images.isEmpty()) {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Publishing validation failed: Specimen has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                    skipped++
                    continue
                }
                val price = item.askingPrice ?: item.purchasePrice ?: 0.0
                if (price <= 0.0 && !allowZeroPrice) {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_VALIDATION")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Publishing validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                        title = "Validation Failed: £0.00 Price",
                    )
                    skipped++
                    continue
                }
                if (skipZeroPrice && price <= 0.0) {
                    skipped++
                    continue
                }
                val itemChannel = if (targetChannel == "COUNTRY_DEFAULT") {
                    item.targetChannel ?: "EBAY"
                } else {
                    targetChannel
                }
                publishItem(item, itemChannel)
                count++
            }

            val msg = if (skipped > 0) {
                "Successfully published $count items ($skipped unpriced items skipped)!"
            } else {
                "Successfully published $count items!"
            }

            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isBulkDialogOpen = false,
                selectedItemIds = emptySet(),
                statusMessage = msg,
            )
            loadData()
        }
    }

    fun markSold(inventoryItemId: String, price: Double?) {
        viewModelScope.launch {
            repository.updateListingStatus(inventoryItemId, "SOLD")
            warehouseGateway.markItemSold(inventoryItemId, price, "CURRENT_TIMESTAMP", "BackOffice Manual Sale")
            loadData()
        }
    }

    fun markReserved(inventoryItemId: String) {
        viewModelScope.launch {
            repository.updateListingStatus(inventoryItemId, "RESERVED")
            warehouseGateway.markItemReserved(inventoryItemId)
            loadData()
        }
    }

    fun endListing(inventoryItemId: String) {
        viewModelScope.launch {
            val listing = repository.getListing(inventoryItemId)
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && listing?.storefront_listing_id != null) {
                apiClient.endListing(sfUrl, sfToken, listing.storefront_listing_id)
            }
            repository.updateListingStatus(inventoryItemId, "ENDED")
            warehouseGateway.markItemStatus(inventoryItemId, "OWNED")
            warehouseGateway.updateStorefrontTracking(
                inventoryItemId = inventoryItemId,
                storefrontListingId = listing?.storefront_listing_id,
                sku = listing?.sku,
                status = "ENDED",
                askingPrice = listing?.asking_price,
                showcaseUrl = listing?.showcase_url,
            )
            loadData()
        }
    }
}
