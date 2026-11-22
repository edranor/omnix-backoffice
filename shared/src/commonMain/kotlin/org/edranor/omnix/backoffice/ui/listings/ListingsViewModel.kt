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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPublishOutcome
import org.edranor.omnix.backoffice.storefront.domain.ListingValidationFailureKind
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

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
    val showSoldTab: Boolean = true,
    val archiveWindow: String = "90", // "30", "60", "90", "365", "ALL"
    val exceptionItems: List<WarehouseItemSummary> = emptyList(),
    val historicalListings: List<Storefront_listing> = emptyList(),
    val activeListings: List<Storefront_listing> = emptyList(),
    val soldArchiveListings: List<Storefront_listing> = emptyList(),
    val itemDescriptions: Map<String, String> = emptyMap(),
    val itemPrices: Map<String, Double> = emptyMap(),
    val orderRefByItemId: Map<String, String> = emptyMap(),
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default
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
    private val attemptedWarehouseEnrichmentIds = org.edranor.omnix.backoffice.platform.PlatformCollections.createConcurrentSet<String>()

    override fun close() {
        scope.cancel()
    }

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
        repository.setSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, newShow.toString())
        _uiState.update { current ->
            current.copy(
                showSoldTab = newShow,
                currentTab = if (!newShow && current.currentTab == ListingsTab.SOLD_ARCHIVE) ListingsTab.ACTIVE else current.currentTab,
                statusFilter = "ALL",
            )
        }
    }

    fun setArchiveWindow(window: String) {
        repository.setSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, window)
        loadData()
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setStatusFilter(status: String) {
        _uiState.update { it.copy(statusFilter = status) }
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
        scope.launch(ioDispatcher) {
            _uiState.update { it.copy(isLoading = true) }
            attemptedWarehouseEnrichmentIds.clear()

            val boListings = orderAggregator.mergeListingsWithCompletedOrderItems(
                existingListings = repository.getAllListings(),
            )
            val boActiveItemIds = boListings
                .filter { it.listing_status == BackofficeListingStatus.ACTIVE.name }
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
                (it.status == WarehouseItemStatus.FOR_SALE_INVALID.name || it.images.isEmpty() || it.storefrontStatus == BackofficeListingStatus.ERROR.name) &&
                    (isFatalIssue || (!boActiveItemIds.contains(it.inventoryItemId) && it.storefrontStatus != BackofficeListingStatus.ACTIVE.name))
            }

            val descriptions = mutableMapOf<String, String>()
            for (item in warehouseItems) {
                descriptions[item.inventoryItemId] = item.toDerivedDescription()
            }

            val configuredArchiveWin = repository.getSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW)?.trim('\'', '"', ' ')
            var archiveWin = configuredArchiveWin ?: "90"

            val activeCandidates = boListings.filter {
                it.listing_status != BackofficeListingStatus.SOLD.name &&
                    it.listing_status != BackofficeListingStatus.ENDED.name &&
                    it.listing_status != BackofficeListingStatus.ERROR.name
            }
            val soldAndEnded = boListings.filter {
                it.listing_status == BackofficeListingStatus.SOLD.name ||
                    it.listing_status == BackofficeListingStatus.ENDED.name
            }

            fun filterByWindow(windowCode: String): List<Storefront_listing> {
                if (windowCode.equals("ALL", ignoreCase = true)) return soldAndEnded
                val days = windowCode.toLongOrNull() ?: 90L
                val cutoff = org.edranor.omnix.backoffice.platform.PlatformTime.minusDaysToLocalDateTimeIso(days)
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
                    org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                        "ListingsViewModel",
                        "Failed to batch-load ${missingActiveIds.size} missing active warehouse item(s)",
                        Unit,
                    ) {
                        whById.putAll(warehouseGateway.getItemsByIds(missingActiveIds))
                    }
                }
            }

            val orderRefLookup = orderAggregator.buildOrderReferenceLookup()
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
                    exceptionItems = exceptions,
                    historicalListings = boListings,
                    activeListings = active,
                    soldArchiveListings = filteredSold,
                    itemDescriptions = descriptions,
                    itemPrices = prices,
                    orderRefByItemId = orderRefs,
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
        scope.launch(ioDispatcher) {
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
                val fetched = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "ListingsViewModel",
                    "Failed to enrich ${idsNeedingWarehouse.size} historical listing(s) from warehouse",
                    emptyMap(),
                ) {
                    warehouseGateway.getItemsByIds(idsNeedingWarehouse)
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
            _uiState.update { it.copy(isLoading = true) }
        }

        try {
            val outcome = lifecycleCoordinator.publishWarehouseItem(
                item = item,
                askingPriceOverride = askingPrice,
                markInvalidOnConnectivityFailure = false,
                eventId = "evt_pub_${item.inventoryItemId}_${System.currentTimeMillis()}",
                eventSummaryBuilder = { payload, assignedSku, _ ->
                    "Published item ${item.title} with SKU $assignedSku on ${payload.targetChannel}."
                },
            )
            when (outcome) {
                is ListingPublishOutcome.Published -> {
                    if (reloadAfter) {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                statusMessage = "Item published successfully with SKU ${outcome.response.sku}!",
                            )
                        }
                        loadData()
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
                        _uiState.update { current ->
                            current.copy(
                                isLoading = false,
                                errorMessage = uiError,
                            )
                        }
                        loadData()
                    }
                    false
                }
                is ListingPublishOutcome.RemoteRejected -> {
                    if (reloadAfter) {
                        _uiState.update { current ->
                            current.copy(
                                isLoading = false,
                                errorMessage = "Publishing failed for ${item.title}: ${outcome.errorDetail}",
                            )
                        }
                        loadData()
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
        scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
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
        skipZeroPrice: Boolean = true,
    ) {
        scope.launch(ioDispatcher) {
            _uiState.update { it.copy(isLoading = true) }

            val stateSnapshot = _uiState.value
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

    fun markSold(inventoryItemId: String, price: Double?) {
        scope.launch(ioDispatcher) {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val listing = repository.getListing(inventoryItemId)
            val whItem = if (warehouseGateway.isAvailable()) {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "ListingsViewModel",
                    "Failed to load warehouse item $inventoryItemId while marking sold",
                    null,
                ) {
                    warehouseGateway.getItemById(inventoryItemId)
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
        scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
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
        scope.launch(ioDispatcher) {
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
            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "ListingsViewModel",
                "Failed to load warehouse item $inventoryItemId for display reference",
                null,
            ) {
                warehouseGateway.getItemById(inventoryItemId)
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
