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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.SkuGenerator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontPayloadBuilder
import org.edranor.omnix.backoffice.storefront.domain.ThresholdDriftEvaluation
import org.edranor.omnix.backoffice.storefront.domain.ThresholdDriftType
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import java.util.UUID

enum class ListingsTab {
    ACTIVE,
    EXCEPTIONS,
    SOLD_ARCHIVE;

    companion object {
        val ACTIVE_HISTORICAL: ListingsTab = ACTIVE
    }
}

data class ListingsUiState(
    val currentTab: ListingsTab = ListingsTab.ACTIVE,
    val searchQuery: String = "",
    val statusFilter: String = "ALL",
    val channelFilter: String = "ALL",
    val showSoldTab: Boolean = true,
    val archiveWindow: String = "90", // "30", "60", "90", "365", "ALL"
    val minEbayItemValue: Double = ChannelPolicy.DEFAULT_MIN_EBAY_VALUE,
    val exceptionItems: List<WarehouseItemSummary> = emptyList(),
    val historicalListings: List<Storefront_listing> = emptyList(),
    val activeListings: List<Storefront_listing> = emptyList(),
    val soldArchiveListings: List<Storefront_listing> = emptyList(),
    val itemDescriptions: Map<String, String> = emptyMap(),
    val itemPrices: Map<String, Double> = emptyMap(),
    val orderRefByItemId: Map<String, String> = emptyMap(),
    val thresholdDriftByItemId: Map<String, ThresholdDriftEvaluation> = emptyMap(),
    val availableCountries: List<String> = listOf("Various"),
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

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )
    internal val orderAggregator = UnifiedOrderAggregator(repository)
    private val _uiState = MutableStateFlow(ListingsUiState())
    val uiState: StateFlow<ListingsUiState> = _uiState.asStateFlow()
    private val publishMutex = Mutex()
    private val attemptedWarehouseEnrichmentIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    companion object {
        const val HISTORICAL_PAGE_SIZE = 50
    }

    init {
        loadData()
    }

    fun setTab(tab: ListingsTab) {
        _uiState.update { it.copy(currentTab = tab, statusFilter = "ALL") }
    }

    fun toggleSoldTab() {
        val newShow = !_uiState.value.showSoldTab
        repository.setSetting("listings_show_sold_tab", newShow.toString())
        _uiState.update { current ->
            current.copy(
                showSoldTab = newShow,
                currentTab = if (!newShow && current.currentTab == ListingsTab.SOLD_ARCHIVE) ListingsTab.ACTIVE else current.currentTab,
                statusFilter = "ALL",
            )
        }
    }

    fun setArchiveWindow(window: String) {
        repository.setSetting("listings_archive_window", window)
        loadData()
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setStatusFilter(status: String) {
        _uiState.update { it.copy(statusFilter = status) }
    }

    fun setChannelFilter(channel: String) {
        _uiState.update { it.copy(channelFilter = channel) }
    }

    fun toggleItemSelection(id: String) {
        _uiState.update { current ->
            val next = current.selectedItemIds.toMutableSet()
            if (next.contains(id)) next.remove(id) else next.add(id)
            current.copy(selectedItemIds = next)
        }
    }

    fun selectAllExceptions() {
        _uiState.update { current ->
            val allIds = current.exceptionItems.map { it.inventoryItemId }.toSet()
            current.copy(selectedItemIds = allIds)
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedItemIds = emptySet()) }
    }

    fun dismissStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    suspend fun getImageBytes(hash: String): ByteArray? =
        warehouseGateway.getImageBytes(hash)

    fun setBulkDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isBulkDialogOpen = open) }
    }

    fun loadData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            attemptedWarehouseEnrichmentIds.clear()

            val minEbayVal = repository.getSetting("min_ebay_item_value")
                ?.trim('\'', '"', ' ')
                ?.toDoubleOrNull()
                ?: ChannelPolicy.DEFAULT_MIN_EBAY_VALUE

            val boListings = orderAggregator.mergeListingsWithCompletedOrderItems(
                existingListings = repository.getAllListings(),
            )
            val boActiveItemIds = boListings
                .filter { it.listing_status == "ACTIVE" }
                .map { it.inventory_item_id }
                .toSet()
            val warehouseAvailable = warehouseGateway.isAvailable()
            val warehouseItems = if (warehouseAvailable) {
                warehouseGateway.getItemsForSale()
            } else emptyList()
            val availableCountries = if (warehouseAvailable) {
                warehouseGateway.getAvailableCountries().ifEmpty { listOf("Various") }
            } else {
                listOf("Various")
            }

            val whById = warehouseItems.associateBy { it.inventoryItemId }.toMutableMap()

            val exceptions = warehouseItems.filter {
                val isFatalIssue = it.images.isEmpty() || (it.askingPrice ?: it.purchasePrice ?: 0.0) <= 0.0
                (it.status == "FOR_SALE_INVALID" || it.images.isEmpty() || it.storefrontStatus == "ERROR") &&
                    (isFatalIssue || (!boActiveItemIds.contains(it.inventoryItemId) && it.storefrontStatus != "ACTIVE"))
            }

            val descriptions = mutableMapOf<String, String>()
            for (item in warehouseItems) {
                descriptions[item.inventoryItemId] = item.toDerivedDescription()
            }

            val configuredArchiveWin = repository.getSetting("listings_archive_window")?.trim('\'', '"', ' ')
            var archiveWin = configuredArchiveWin ?: "90"

            val activeCandidates = boListings.filter {
                it.listing_status != "SOLD" &&
                    it.listing_status != "ENDED" &&
                    it.listing_status != "ERROR"
            }
            val soldAndEnded = boListings.filter { it.listing_status == "SOLD" || it.listing_status == "ENDED" }

            fun filterByWindow(windowCode: String): List<Storefront_listing> {
                if (windowCode.equals("ALL", ignoreCase = true)) return soldAndEnded
                val days = windowCode.toLongOrNull() ?: 90L
                val cutoff = try {
                    java.time.LocalDateTime.now().minusDays(days)
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
                } catch (_: Exception) {
                    "2000-01-01T00:00:00"
                }
                return soldAndEnded.filter { listing ->
                    val raw = listing.last_synced_at?.takeIf { it.isNotBlank() }
                        ?: listing.updated_at.takeIf { it.isNotBlank() }
                        ?: listing.created_at
                    val clean = raw.replace(" ", "T")
                    clean >= cutoff
                }
            }

            var filteredSold = filterByWindow(archiveWin)
            if (filteredSold.isEmpty() && soldAndEnded.isNotEmpty() && configuredArchiveWin == null) {
                archiveWin = "ALL"
                filteredSold = soldAndEnded
            }
            filteredSold = filteredSold.sortedByDescending { listing ->
                (
                    listing.last_synced_at?.takeIf { it.isNotBlank() }
                        ?: listing.updated_at.takeIf { it.isNotBlank() }
                        ?: listing.created_at
                    ).replace(" ", "T")
            }

            // Batch-fetch any active/reserved items missing from getItemsForSale() in one query instead of N+1
            if (warehouseAvailable) {
                val missingActiveIds = activeCandidates
                    .map { it.inventory_item_id }
                    .filter { id ->
                        !whById.containsKey(id) &&
                            !id.startsWith("ocf_") &&
                            !id.startsWith("ord_item_")
                    }
                if (missingActiveIds.isNotEmpty()) {
                    try {
                        whById.putAll(warehouseGateway.getItemsByIds(missingActiveIds))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }

            val orderRefLookup = orderAggregator.buildOrderReferenceLookup()
            val driftMap = mutableMapOf<String, ThresholdDriftEvaluation>()
            val prices = mutableMapOf<String, Double>()
            val orderRefs = mutableMapOf<String, String>()

            // 1. Enrich active/reserved candidates
            for (listing in activeCandidates) {
                val resolvedOrderRef = orderRefLookup.resolveForListing(listing)
                if (resolvedOrderRef != null) {
                    orderRefs[listing.inventory_item_id] = resolvedOrderRef
                }
                val whItem = whById[listing.inventory_item_id]
                val p = listing.asking_price?.takeIf { it > 0.0 }
                    ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                    ?: 0.0
                prices[listing.inventory_item_id] = p
                if (!descriptions.containsKey(listing.inventory_item_id)) {
                    val desc = whItem?.toDerivedDescription()
                        ?: listing.toDerivedDescription(json)
                    if (desc != null) {
                        descriptions[listing.inventory_item_id] = desc
                    }
                }
                if (listing.listing_status in listOf("ACTIVE", "RESERVED")) {
                    val drift = ChannelPolicy.evaluateListingThresholdDrift(
                        currentListingChannel = listing.target_channel,
                        askingPrice = p,
                        countryDefaultChannel = whItem?.countryDefaultChannel ?: whItem?.targetChannel ?: "EBAY",
                        channelOverride = whItem?.channelOverride,
                        countryCode = whItem?.countryCode,
                        countryName = whItem?.countryName,
                        minEbayItemValue = minEbayVal,
                    )
                    if (drift.driftType != ThresholdDriftType.NONE) {
                        driftMap[listing.inventory_item_id] = drift
                    }
                }
            }

            val active = activeCandidates.filter { listing ->
                val whItem = whById[listing.inventory_item_id]
                val hasFatalIssue = whItem?.images?.isEmpty() == true
                !hasFatalIssue
            }

            // 2. Fast in-memory index for filtered Sold & Archive items (no N+1 warehouse queries; JSON payload parsed only for initial page)
            filteredSold.forEachIndexed { index, listing ->
                val itemId = listing.inventory_item_id
                val resolvedOrderRef = orderRefLookup.resolveForListing(listing)
                if (resolvedOrderRef != null) {
                    orderRefs[itemId] = resolvedOrderRef
                }
                val whItem = whById[itemId]
                val p = listing.asking_price?.takeIf { it > 0.0 }
                    ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                    ?: 0.0
                prices[itemId] = p
                if (!descriptions.containsKey(itemId)) {
                    val fastDesc = whItem?.toDerivedDescription()
                        ?: if (listing.payload_json.isBlank() || listing.payload_json == "{}") {
                            listing.listing_title_override?.takeIf { it.isNotBlank() }
                        } else if (index < HISTORICAL_PAGE_SIZE) {
                            listing.toDerivedDescription(json)
                        } else {
                            listing.listing_title_override?.takeIf { it.isNotBlank() }
                        }
                    if (fastDesc != null) {
                        descriptions[itemId] = fastDesc
                    }
                }
            }

            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    currentTab = current.currentTab,
                    showSoldTab = true,
                    archiveWindow = archiveWin,
                    minEbayItemValue = minEbayVal,
                    exceptionItems = exceptions,
                    historicalListings = boListings,
                    activeListings = active,
                    soldArchiveListings = filteredSold,
                    itemDescriptions = descriptions,
                    itemPrices = prices,
                    orderRefByItemId = orderRefs,
                    thresholdDriftByItemId = driftMap,
                    availableCountries = availableCountries,
                )
            }

            // Lazily enrich the initial page of Sold & Archive items if any need warehouse metadata
            if (filteredSold.isNotEmpty()) {
                ensureListingsEnriched(filteredSold.take(HISTORICAL_PAGE_SIZE))
            }
        }
    }

    /**
     * Lazily enriches a visible page slice of [Storefront_listing] items (e.g., as the user scrolls
     * or filters the Sold & Archive table), parsing deferred `payload_json` descriptions and batch-fetching
     * any missing warehouse metadata in a single SQL query without blocking initial screen load.
     */
    fun ensureListingsEnriched(visibleListings: List<Storefront_listing>) {
        if (visibleListings.isEmpty()) return
        viewModelScope.launch {
            val currentState = _uiState.value
            val newDescriptions = mutableMapOf<String, String>()
            val newPrices = mutableMapOf<String, Double>()
            val idsNeedingWarehouse = mutableListOf<String>()

            for (listing in visibleListings) {
                val itemId = listing.inventory_item_id
                val existingDesc = currentState.itemDescriptions[itemId]
                val existingPrice = currentState.itemPrices[itemId] ?: listing.asking_price ?: 0.0
                var resolvedDesc = existingDesc
                if (resolvedDesc.isNullOrBlank()) {
                    resolvedDesc = listing.toDerivedDescription(json)
                    if (!resolvedDesc.isNullOrBlank() && resolvedDesc != existingDesc) {
                        newDescriptions[itemId] = resolvedDesc
                    }
                }
                val needsWarehouseLookup = (resolvedDesc.isNullOrBlank() || existingPrice <= 0.0) &&
                    !itemId.startsWith("ocf_") &&
                    !itemId.startsWith("ord_item_") &&
                    attemptedWarehouseEnrichmentIds.add(itemId)
                if (needsWarehouseLookup) {
                    idsNeedingWarehouse.add(itemId)
                }
            }

            if (idsNeedingWarehouse.isNotEmpty() && warehouseGateway.isAvailable()) {
                val fetched = try {
                    warehouseGateway.getItemsByIds(idsNeedingWarehouse)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyMap()
                }
                for ((id, whItem) in fetched) {
                    val desc = whItem.toDerivedDescription()
                    if (desc.isNotBlank()) {
                        newDescriptions[id] = desc
                    }
                    val p = whItem.askingPrice?.takeIf { it > 0.0 }
                        ?: whItem.purchasePrice?.takeIf { it > 0.0 }
                    if (p != null && (currentState.itemPrices[id] ?: 0.0) <= 0.0) {
                        newPrices[id] = p
                    }
                }
            }

            if (newDescriptions.isNotEmpty() || newPrices.isNotEmpty()) {
                _uiState.update { state ->
                    state.copy(
                        itemDescriptions = if (newDescriptions.isNotEmpty()) state.itemDescriptions + newDescriptions else state.itemDescriptions,
                        itemPrices = if (newPrices.isNotEmpty()) state.itemPrices + newPrices else state.itemPrices,
                    )
                }
            }
        }
    }

    fun setItemChannelOverride(
        inventoryItemId: String,
        channelOverride: String?,
    ) {
        viewModelScope.launch {
            val norm = ChannelPolicy.normalizeChannel(channelOverride)
            warehouseGateway.setItemChannelOverride(inventoryItemId, norm)
            val label = when (norm) {
                "EBAY" -> "eBay (Explicit Override)"
                "DIRECT" -> "Direct (Explicit Override)"
                null -> "Default (Country & Price Threshold)"
                else -> norm
            }
            _uiState.update {
                it.copy(
                    statusMessage = "Updated channel preference to $label.",
                )
            }
            loadData()
        }
    }

    fun publishItem(
        item: WarehouseItemSummary,
        channel: String? = null,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
    ) {
        viewModelScope.launch {
            publishSingleItemInternal(item, channel, askingPrice, reloadAfter = true)
        }
    }

    private suspend fun publishSingleItemInternal(
        item: WarehouseItemSummary,
        channel: String? = null,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
        reloadAfter: Boolean = true,
    ): Boolean = publishMutex.withLock {
        if (reloadAfter) {
            _uiState.update { it.copy(isLoading = true) }
        }

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false
        val effectivePrice = askingPrice ?: item.askingPrice ?: item.purchasePrice ?: 0.0
        val minEbayVal = repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: ChannelPolicy.DEFAULT_MIN_EBAY_VALUE

        val explicitOverride = ChannelPolicy.normalizeChannel(channel)
        if (explicitOverride != null) {
            warehouseGateway.setItemChannelOverride(item.inventoryItemId, explicitOverride)
        }
        val channelRes = ChannelPolicy.resolveForItem(
            item = item,
            minEbayItemValue = minEbayVal,
            explicitOverrideParam = explicitOverride,
            askingPriceOverride = effectivePrice,
        )
        val resolvedChannel = channelRes.effectiveChannel

        // Pre-publish Validation: Zero Asking Price check
        if (effectivePrice <= 0.0 && !allowZeroPrice) {
            warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
            warehouseGateway.addProvenanceNote(
                inventoryItemId = item.inventoryItemId,
                note = "Publishing validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                title = "Validation Failed: £0.00 Price",
            )
            _uiState.update { current ->
                current.copy(
                    isLoading = if (reloadAfter) false else current.isLoading,
                    errorMessage = "Validation failed for ${item.title}: £0.00 asking price is not permitted.",
                )
            }
            if (reloadAfter) loadData()
            return@withLock false
        }

        // Pre-publish Validation: Mandatory Images check
        if (item.images.isEmpty()) {
            warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
            warehouseGateway.addProvenanceNote(
                inventoryItemId = item.inventoryItemId,
                note = "Publishing validation failed: Item has no images attached. At least one image is required.",
                title = "Validation Failed: Missing Images",
            )
            _uiState.update { current ->
                current.copy(
                    isLoading = if (reloadAfter) false else current.isLoading,
                    errorMessage = "Validation failed for ${item.title}: Item has no images attached. At least one image is required.",
                )
            }
            if (reloadAfter) loadData()
            return@withLock false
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
                    // Storefront rejected listing -> transition status to FOR_SALE_INVALID
                    val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Storefront publishing rejected: $errorDetail",
                        title = "Publishing Error",
                    )
                    _uiState.update { current ->
                        current.copy(
                            isLoading = if (reloadAfter) false else current.isLoading,
                            errorMessage = "Publishing failed for ${item.title}: $errorDetail",
                        )
                    }
                    if (reloadAfter) loadData()
                    return@withLock false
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
                listingTitleOverride = item.title,
                sellerNotes = item.sellerNotes,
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
                targetChannel = payload.targetChannel,
            )

            repository.logSyncEvent(
                eventId = "evt_pub_${item.inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = BackofficeRepository.currentIsoTimestamp(),
                eventType = "ITEM_PUBLISHED",
                inventoryItemId = item.inventoryItemId,
                channel = payload.targetChannel,
                summary = "Published item ${item.title} with SKU $assignedSku on ${payload.targetChannel}.",
                rawPayloadJson = payloadJson,
            )

            if (reloadAfter) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Item published successfully with SKU $assignedSku!",
                    )
                }
                loadData()
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
            warehouseGateway.addProvenanceNote(
                inventoryItemId = item.inventoryItemId,
                note = "Publishing error: ${e.message}",
                title = "Publishing Pipeline Error",
            )
            _uiState.update { current ->
                current.copy(
                    isLoading = if (reloadAfter) false else current.isLoading,
                    errorMessage = "Error publishing ${item.title}: ${e.message}",
                )
            }
            if (reloadAfter) loadData()
            false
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

    fun applyValidationFixes(
        item: WarehouseItemSummary,
        fix: WarehouseValidationFix,
        publishAfterFix: Boolean = false,
        channel: String? = null,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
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
                    channel = channel ?: refreshed.channelOverride,
                    askingPrice = targetPrice,
                )
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Saved validation fixes to Omnix database.",
                    )
                }
                loadData()
            }
        }
    }

    fun dismissToOwned(inventoryItemId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            warehouseGateway.markItemStatus(inventoryItemId, "OWNED")
            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Validation exception dismissed: Item returned to Owned inventory status.",
                title = "Validation Exception Dismissed",
            )
            _uiState.update { current ->
                current.copy(
                    isLoading = false,
                    selectedItemIds = current.selectedItemIds - inventoryItemId,
                    statusMessage = "Item dismissed back to Owned inventory.",
                )
            }
            loadData()
        }
    }

    fun dismissSelectedToOwned() {
        viewModelScope.launch {
            val ids = _uiState.value.selectedItemIds
            if (ids.isEmpty()) return@launch
            _uiState.update { it.copy(isLoading = true) }
            for (id in ids) {
                warehouseGateway.markItemStatus(id, "OWNED")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = id,
                    note = "Validation exception dismissed in bulk: Item returned to Owned inventory status.",
                    title = "Validation Exception Dismissed",
                )
            }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    selectedItemIds = emptySet(),
                    statusMessage = "Dismissed ${ids.size} items back to Owned inventory.",
                )
            }
            loadData()
        }
    }

    fun bulkPublish(
        targetChannel: String = "COUNTRY_DEFAULT",
        skipZeroPrice: Boolean = true,
        routeBelowThresholdToDirect: Boolean = true,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }

            val stateSnapshot = _uiState.value
            val selectedItems = stateSnapshot.exceptionItems.filter {
                stateSnapshot.selectedItemIds.contains(it.inventoryItemId)
            }

            val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.trim('\'', '"', ' ')?.toBooleanStrictOrNull() ?: false
            val minEbayVal = repository.getSetting("min_ebay_item_value")?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: ChannelPolicy.DEFAULT_MIN_EBAY_VALUE
            var count = 0
            var skipped = 0
            for (item in selectedItems) {
                if (item.images.isEmpty()) {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Publishing validation failed: Item has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                    skipped++
                    continue
                }
                val price = item.askingPrice ?: item.purchasePrice ?: 0.0
                if (price <= 0.0 && !allowZeroPrice) {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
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
                val itemChannel = when {
                    targetChannel == "COUNTRY_DEFAULT" || targetChannel == "DEFAULT" -> null
                    else -> targetChannel
                }
                val published = publishSingleItemInternal(
                    item = item,
                    channel = itemChannel,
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

            _uiState.update {
                it.copy(
                    isLoading = false,
                    isBulkDialogOpen = false,
                    selectedItemIds = emptySet(),
                    statusMessage = msg,
                )
            }
            loadData()
        }
    }

    fun keepListingCurrentChannel(inventoryItemId: String) {
        viewModelScope.launch {
            val listing = repository.getListing(inventoryItemId) ?: return@launch
            val norm = ChannelPolicy.normalizeChannel(listing.target_channel) ?: "DIRECT"
            warehouseGateway.setItemChannelOverride(inventoryItemId, norm)
            _uiState.update {
                it.copy(
                    statusMessage = "Pinned ${listing.sku} to $norm (threshold drift dismissed).",
                )
            }
            loadData()
        }
    }

    fun migrateListingChannel(
        inventoryItemId: String,
        newChannel: String,
    ) {
        viewModelScope.launch {
            val listing = repository.getListing(inventoryItemId) ?: return@launch
            val normChannel = ChannelPolicy.normalizeChannel(newChannel) ?: return@launch
            _uiState.update { it.copy(isLoading = true) }
            val nowStr = BackofficeRepository.currentIsoTimestamp()

            val whItem = if (warehouseGateway.isAvailable()) {
                try {
                    warehouseGateway.getItemById(inventoryItemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else null

            val existingPayload = listing.payload_json.let { raw ->
                try { json.decodeFromString(ListingPayload.serializer(), raw) } catch (_: Exception) { null }
            }
            val updatedPayload = if (whItem != null) {
                StorefrontPayloadBuilder.buildListingPayload(
                    item = whItem,
                    sku = listing.sku,
                    targetChannel = normChannel,
                    askingPrice = listing.asking_price ?: whItem.askingPrice,
                ).copy(
                    storefrontListingId = listing.storefront_listing_id,
                    status = listing.listing_status,
                )
            } else {
                (existingPayload ?: ListingPayload(
                    inventoryItemId = inventoryItemId,
                    targetChannel = normChannel,
                    pricing = ListingPricing(askingPrice = listing.asking_price, currency = listing.currency ?: "GBP"),
                    item = ListingItemDetails(title = listing.listing_title_override ?: "Item Listing", sku = listing.sku),
                    sku = listing.sku,
                    storefrontListingId = listing.storefront_listing_id,
                    status = listing.listing_status,
                )).copy(targetChannel = normChannel)
            }

            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            val remoteId = listing.storefront_listing_id?.takeIf { it.isNotBlank() } ?: inventoryItemId
            var showcaseUrl = listing.showcase_url
            var remoteWarning: String? = null
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank()) {
                try {
                    val updRes = apiClient.updateListing(sfUrl, sfToken, remoteId, updatedPayload)
                    if (updRes.isSuccess) {
                        showcaseUrl = updRes.getOrThrow().showcaseUrl ?: showcaseUrl
                    } else {
                        remoteWarning = updRes.exceptionOrNull()?.message ?: "Storefront channel sync failed"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    remoteWarning = e.message ?: "Storefront channel sync failed"
                }
            }

            val payloadJson = json.encodeToString(ListingPayload.serializer(), updatedPayload)
            repository.saveListing(
                inventoryItemId = inventoryItemId,
                storefrontListingId = listing.storefront_listing_id,
                sku = listing.sku,
                targetChannel = normChannel,
                showcaseUrl = showcaseUrl,
                listingStatus = listing.listing_status,
                askingPrice = listing.asking_price,
                currency = listing.currency ?: "GBP",
                listingTitleOverride = listing.listing_title_override,
                sellerNotes = listing.seller_notes,
                payloadJson = payloadJson,
                lastSyncedAt = nowStr,
            )

            warehouseGateway.updateStorefrontTracking(
                inventoryItemId = inventoryItemId,
                storefrontListingId = listing.storefront_listing_id,
                sku = listing.sku,
                status = listing.listing_status,
                askingPrice = listing.asking_price,
                showcaseUrl = showcaseUrl,
                targetChannel = normChannel,
            )

            repository.logSyncEvent(
                eventId = "evt_ch_mig_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "LISTING_REVISED",
                inventoryItemId = inventoryItemId,
                channel = normChannel,
                summary = "Migrated listing ${listing.sku} channel from ${listing.target_channel} to $normChannel.",
                rawPayloadJson = payloadJson,
            )

            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    statusMessage = "Migrated ${listing.sku} to $normChannel.$warnSuffix",
                )
            }
            loadData()
        }
    }

    fun markSold(inventoryItemId: String, price: Double?) {
        viewModelScope.launch {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val listing = repository.getListing(inventoryItemId)
            val whItem = if (warehouseGateway.isAvailable()) {
                try {
                    warehouseGateway.getItemById(inventoryItemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else null
            val effectivePrice = price?.takeIf { it > 0.0 }
                ?: listing?.asking_price?.takeIf { it > 0.0 }
                ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                ?: 0.0

            var remoteWarning: String? = null
            lifecycleCoordinator.transitionToSold(
                inventoryItemId = inventoryItemId,
                soldPrice = effectivePrice,
                soldDate = nowStr,
                soldTo = "BackOffice Manual Sale",
                fallbackSku = listing?.sku ?: whItem?.sku,
                fallbackTitle = listing?.listing_title_override ?: whItem?.title,
                updateListingAskingPrice = true,
                onRemoteWarning = { remoteWarning = it },
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            repository.logSyncEvent(
                eventId = "evt_sold_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "ITEM_SOLD",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Marked $displayRef as SOLD (£%.2f).".format(effectivePrice),
            )
            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    statusMessage = "Marked $displayRef as SOLD (£%.2f).$warnSuffix".format(effectivePrice),
                )
            }
            loadData()
        }
    }

    fun markReserved(inventoryItemId: String) {
        viewModelScope.launch {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            var remoteWarning: String? = null
            val listing = lifecycleCoordinator.transitionToReserved(
                inventoryItemId = inventoryItemId,
                timestamp = nowStr,
                onRemoteWarning = { remoteWarning = it },
            )

            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item placed on hold in BackOffice Listings.",
                title = "Item Placed on Hold",
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            repository.logSyncEvent(
                eventId = "evt_hold_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "ITEM_RESERVED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Placed $displayRef on hold.",
            )
            if (remoteWarning != null) {
                _uiState.update {
                    it.copy(statusMessage = "Placed $displayRef on hold locally (Storefront sync warning: $remoteWarning).")
                }
            }
            loadData()
        }
    }

    fun releaseHold(inventoryItemId: String) = unreserveItem(inventoryItemId)

    fun unreserveItem(inventoryItemId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val nowStr = BackofficeRepository.currentIsoTimestamp()

            var remoteWarning: String? = null
            val listing = lifecycleCoordinator.transitionToActive(
                inventoryItemId = inventoryItemId,
                timestamp = nowStr,
                expirePendingReservationNotesSuffix = "[Hold Released from Listings]",
                onRemoteWarning = { remoteWarning = it },
            )

            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item hold released: Restored to Active for-sale listing.",
                title = "Hold Released",
            )

            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            repository.logSyncEvent(
                eventId = "evt_rel_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "HOLD_RELEASED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Released hold on $displayRef; restored to Active status.",
            )

            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    statusMessage = "Hold released. Item restored to Active status.$warnSuffix",
                )
            }
            loadData()
        }
    }

    fun relistItem(inventoryItemId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val nowStr = BackofficeRepository.currentIsoTimestamp()

            var remoteWarning: String? = null
            val listing = lifecycleCoordinator.transitionToActive(
                inventoryItemId = inventoryItemId,
                timestamp = nowStr,
                onRemoteWarning = { remoteWarning = it },
            )

            warehouseGateway.addProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item relisted: Sale reversed and returned to Active for-sale inventory.",
                title = "Item Relisted",
            )

            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            repository.logSyncEvent(
                eventId = "evt_relist_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "ITEM_RELISTED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Relisted $displayRef; returned to Active status.",
            )

            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    statusMessage = "Item relisted and returned to Active inventory.$warnSuffix",
                )
            }
            loadData()
        }
    }

    fun endListing(inventoryItemId: String) {
        viewModelScope.launch {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            var remoteWarning: String? = null
            val listing = lifecycleCoordinator.transitionToEnded(
                inventoryItemId = inventoryItemId,
                timestamp = nowStr,
                onRemoteWarning = { remoteWarning = it },
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            repository.logSyncEvent(
                eventId = "evt_end_${inventoryItemId}_${System.currentTimeMillis()}",
                timestamp = nowStr,
                eventType = "LISTING_ENDED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Ended listing $displayRef and returned item to Owned status.",
            )
            if (remoteWarning != null) {
                _uiState.update {
                    it.copy(statusMessage = "Ended listing locally (Storefront sync warning: $remoteWarning).")
                }
            }
            loadData()
        }
    }

    fun clearSystemNotes(inventoryItemId: String? = null) {
        viewModelScope.launch {
            val cleared = warehouseGateway.clearSystemNotes(inventoryItemId)
            val msg = if (!inventoryItemId.isNullOrBlank()) {
                "Cleared $cleared system note(s) for item."
            } else {
                "Cleared $cleared system-generated note(s) across Omnix inventory (user notes preserved)."
            }
            _uiState.update {
                it.copy(
                    statusMessage = msg,
                    errorMessage = null,
                )
            }
            loadData()
        }
    }

    private suspend fun resolveListingDisplayRef(
        inventoryItemId: String,
        listing: Storefront_listing? = repository.getListing(inventoryItemId),
    ): String {
        listing?.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val whItem = if (warehouseGateway.isAvailable()) {
            try {
                warehouseGateway.getItemById(inventoryItemId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        return whItem?.toDerivedDescription()?.takeIf { it.isNotBlank() }
            ?: whItem?.title?.takeIf { it.isNotBlank() }
            ?: listing?.toDerivedDescription(json)
            ?: "item"
    }
}
