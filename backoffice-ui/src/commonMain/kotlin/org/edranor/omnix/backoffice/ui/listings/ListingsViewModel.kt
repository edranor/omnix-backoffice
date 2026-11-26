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
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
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
    val historicalListings: List<BackofficeListing> = emptyList(),
    val activeListings: List<BackofficeListing> = emptyList(),
    val soldArchiveListings: List<BackofficeListing> = emptyList(),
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
    private val engine: BackofficeEngine,
    private val ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default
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
        _uiState.update { current ->
            current.copy(
                showSoldTab = newShow,
                currentTab = if (!newShow && current.currentTab == ListingsTab.SOLD_ARCHIVE) ListingsTab.ACTIVE else current.currentTab,
                statusFilter = "ALL",
            )
        }
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.LISTINGS_SHOW_SOLD_TAB, newShow.toString())
        }
    }

    fun setArchiveWindow(window: String) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW, window)
            loadData()
        }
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
        engine.getWarehouseImageBytes(hash)

    fun setBulkDialogOpen(open: Boolean) {
        _uiState.update { it.copy(isBulkDialogOpen = open) }
    }

    fun loadData() {
        scope.launch(ioDispatcher) {
            _uiState.update { it.copy(isLoading = true) }
            attemptedWarehouseEnrichmentIds.clear()

            val boListings = engine.getMergedListingsWithCompletedOrderItems()
            val boActiveItemIds = boListings
                .filter { it.listingStatus == BackofficeListingStatus.ACTIVE.name }
                .map { it.inventoryItemId }
                .toSet()
            val warehouseAvailable = engine.isWarehouseAvailable()
            val warehouseItems = if (warehouseAvailable) {
                engine.getWarehouseItemsForSale()
            } else emptyList()
            val availableCountries = if (warehouseAvailable) {
                engine.getWarehouseAvailableCountries().ifEmpty { listOf("Various") }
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

            val configuredArchiveWin = engine.getSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW)?.trim('\'', '"', ' ')
            var archiveWin = configuredArchiveWin ?: "90"

            val activeCandidates = boListings.filter {
                it.listingStatus != BackofficeListingStatus.SOLD.name &&
                    it.listingStatus != BackofficeListingStatus.ENDED.name &&
                    it.listingStatus != BackofficeListingStatus.ERROR.name
            }
            val soldAndEnded = boListings.filter {
                it.listingStatus == BackofficeListingStatus.SOLD.name ||
                    it.listingStatus == BackofficeListingStatus.ENDED.name
            }

            fun filterByWindow(windowCode: String): List<BackofficeListing> {
                if (windowCode.equals("ALL", ignoreCase = true)) return soldAndEnded
                val days = windowCode.toLongOrNull() ?: 90L
                val cutoff = org.edranor.omnix.backoffice.platform.PlatformTime.minusDaysToLocalDateTimeIso(days)
                return soldAndEnded.filter { listing ->
                    val raw = listing.lastSyncedAt?.takeIf { it.isNotBlank() }
                        ?: listing.updatedAt.takeIf { it.isNotBlank() }
                        ?: listing.createdAt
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
                    listing.lastSyncedAt?.takeIf { it.isNotBlank() }
                        ?: listing.updatedAt.takeIf { it.isNotBlank() }
                        ?: listing.createdAt
                    ).replace(" ", "T")
            }

            // Batch-fetch any active/reserved items missing from getItemsForSale() in one query instead of N+1
            if (warehouseAvailable) {
                val missingActiveIds = activeCandidates
                    .map { it.inventoryItemId }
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
                        whById.putAll(engine.getWarehouseItemsByIds(missingActiveIds))
                    }
                }
            }

            val orderRefLookup = engine.buildOrderReferenceLookup()
            val prices = mutableMapOf<String, Double>()
            val orderRefs = mutableMapOf<String, String>()

            // 1. Enrich active/reserved candidates
            for (listing in activeCandidates) {
                val resolvedOrderRef = orderRefLookup.resolveForListing(listing)
                if (resolvedOrderRef != null) {
                    orderRefs[listing.inventoryItemId] = resolvedOrderRef
                }
                val whItem = whById[listing.inventoryItemId]
                val p = listing.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                    ?: 0.0
                prices[listing.inventoryItemId] = p
                if (!descriptions.containsKey(listing.inventoryItemId)) {
                    val desc = whItem?.toDerivedDescription()
                        ?: listing.toDerivedDescription(json)
                    if (desc != null) {
                        descriptions[listing.inventoryItemId] = desc
                    }
                }
            }

            val active = activeCandidates.filter { listing ->
                val whItem = whById[listing.inventoryItemId]
                val hasFatalIssue = whItem?.images?.isEmpty() == true
                !hasFatalIssue
            }

            // 2. Fast in-memory index for filtered Sold & Archive items (no N+1 warehouse queries; JSON payload parsed only for initial page)
            filteredSold.forEachIndexed { index, listing ->
                val itemId = listing.inventoryItemId
                val resolvedOrderRef = orderRefLookup.resolveForListing(listing)
                if (resolvedOrderRef != null) {
                    orderRefs[itemId] = resolvedOrderRef
                }
                val whItem = whById[itemId]
                val p = listing.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                    ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                    ?: 0.0
                prices[itemId] = p
                if (!descriptions.containsKey(itemId)) {
                    val fastDesc = whItem?.toDerivedDescription()
                        ?: if (listing.payloadJson.isBlank() || listing.payloadJson == "{}") {
                            listing.listingTitleOverride?.takeIf { it.isNotBlank() }
                        } else if (index < HISTORICAL_PAGE_SIZE) {
                            listing.toDerivedDescription(json)
                        } else {
                            listing.listingTitleOverride?.takeIf { it.isNotBlank() }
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
     * Lazily enriches a visible page slice of [BackofficeListing] items (e.g., as the user scrolls
     * or filters the Sold & Archive table), parsing deferred `payloadJson` descriptions and batch-fetching
     * any missing warehouse metadata in a single SQL query without blocking initial screen load.
     */
    fun ensureListingsEnriched(visibleListings: List<BackofficeListing>) {
        if (visibleListings.isEmpty()) return
        scope.launch(ioDispatcher) {
            val currentState = _uiState.value
            val newDescriptions = mutableMapOf<String, String>()
            val newPrices = mutableMapOf<String, Double>()
            val idsNeedingWarehouse = mutableListOf<String>()

            for (listing in visibleListings) {
                val itemId = listing.inventoryItemId
                val existingDesc = currentState.itemDescriptions[itemId]
                val existingPrice = currentState.itemPrices[itemId] ?: listing.askingPrice ?: 0.0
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

            if (idsNeedingWarehouse.isNotEmpty() && engine.isWarehouseAvailable()) {
                val fetched = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "ListingsViewModel",
                    "Failed to enrich ${idsNeedingWarehouse.size} historical listing(s) from warehouse",
                    emptyMap(),
                ) {
                    engine.getWarehouseItemsByIds(idsNeedingWarehouse)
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

    internal val publishCoordinator = ListingsPublishCoordinator(
        engine = engine,
        uiState = _uiState,
        ioDispatcher = ioDispatcher,
        scope = scope,
        onReloadData = ::loadData,
    )

    fun publishItem(
        item: WarehouseItemSummary,
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
    ) = publishCoordinator.publishItem(item, askingPrice)

    fun retryPublish(
        item: WarehouseItemSummary,
        newPrice: Double? = null,
    ) = publishCoordinator.retryPublish(item, newPrice)

    fun applyValidationFixes(
        item: WarehouseItemSummary,
        fix: WarehouseValidationFix,
        publishAfterFix: Boolean = false,
    ) = publishCoordinator.applyValidationFixes(item, fix, publishAfterFix)

    fun dismissToOwned(inventoryItemId: String) =
        publishCoordinator.dismissToOwned(inventoryItemId)

    fun dismissSelectedToOwned() =
        publishCoordinator.dismissSelectedToOwned()

    fun bulkPublish(
        skipZeroPrice: Boolean = true,
    ) = publishCoordinator.bulkPublish(skipZeroPrice)

    fun markSold(inventoryItemId: String, price: Double?) {
        scope.launch(ioDispatcher) {
            val nowStr = engine.currentIsoTimestamp()
            val listing = engine.getListing(inventoryItemId)
            val whItem = if (engine.isWarehouseAvailable()) {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "ListingsViewModel",
                    "Failed to load warehouse item $inventoryItemId while marking sold",
                    null,
                ) {
                    engine.getWarehouseItemById(inventoryItemId)
                }
            } else null
            val effectivePrice = price?.takeIf { it > 0.0 }
                ?: listing?.askingPrice?.takeIf { it > 0.0 }
                ?: whItem?.askingPrice?.takeIf { it > 0.0 }
                ?: whItem?.purchasePrice?.takeIf { it > 0.0 }
                ?: 0.0

            var remoteWarning: String? = null
            engine.transitionToSold(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                    inventoryItemId = inventoryItemId,
                    soldPrice = effectivePrice,
                    soldDate = nowStr,
                    soldTo = "BackOffice Manual Sale",
                    fallbackSku = listing?.sku ?: whItem?.sku,
                    fallbackTitle = listing?.listingTitleOverride ?: whItem?.title,
                    updateListingAskingPrice = true,
                    onRemoteWarning = { remoteWarning = it },
                ),
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_sold_${inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    timestamp = nowStr,
                    eventType = "ITEM_SOLD",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Marked $displayRef as SOLD (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(effectivePrice, listing?.currency)}).",
                ),
            )
            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            _uiState.update {
                it.copy(
                    statusMessage = "Marked $displayRef as SOLD (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(effectivePrice, listing?.currency)}).$warnSuffix",
                )
            }
            loadData()
        }
    }

    fun markReserved(inventoryItemId: String) {
        scope.launch(ioDispatcher) {
            val nowStr = engine.currentIsoTimestamp()
            var remoteWarning: String? = null
            val listing = engine.transitionToReserved(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    onRemoteWarning = { remoteWarning = it },
                ),
            )

            engine.addWarehouseProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item placed on hold in BackOffice Listings.",
                title = "Item Placed on Hold",
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_hold_${inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    timestamp = nowStr,
                    eventType = "ITEM_RESERVED",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Placed $displayRef on hold.",
                ),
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
            val nowStr = engine.currentIsoTimestamp()

            var remoteWarning: String? = null
            val listing = engine.transitionToActive(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    expirePendingReservationNotesSuffix = "[Hold Released from Listings]",
                    onRemoteWarning = { remoteWarning = it },
                ),
            )

            engine.addWarehouseProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item hold released: Restored to Active for-sale listing.",
                title = "Hold Released",
            )

            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_rel_${inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    timestamp = nowStr,
                    eventType = "HOLD_RELEASED",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Released hold on $displayRef; restored to Active status.",
                ),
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
            val nowStr = engine.currentIsoTimestamp()

            var remoteWarning: String? = null
            val listing = engine.transitionToActive(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    onRemoteWarning = { remoteWarning = it },
                ),
            )

            engine.addWarehouseProvenanceNote(
                inventoryItemId = inventoryItemId,
                note = "Item relisted: Sale reversed and returned to Active for-sale inventory.",
                title = "Item Relisted",
            )

            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_relist_${inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    timestamp = nowStr,
                    eventType = "ITEM_RELISTED",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Relisted $displayRef; returned to Active status.",
                ),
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
            val nowStr = engine.currentIsoTimestamp()
            var remoteWarning: String? = null
            val listing = engine.transitionToEnded(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    onRemoteWarning = { remoteWarning = it },
                ),
            )
            val displayRef = resolveListingDisplayRef(inventoryItemId, listing)
            engine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_end_${inventoryItemId}_${org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()}",
                    timestamp = nowStr,
                    eventType = "LISTING_ENDED",
                    inventoryItemId = inventoryItemId,
                    channel = listing?.targetChannel ?: "DIRECT",
                    summary = "Ended listing $displayRef and returned item to Owned status.",
                ),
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
            val cleared = engine.clearWarehouseSystemNotes(inventoryItemId)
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

    fun openItemInOmnix(
        inventoryItemId: String? = null,
        referenceItemId: String? = null,
        sku: String? = null,
    ) {
        scope.launch(ioDispatcher) {
            val res = engine.openItemInOmnix(inventoryItemId, referenceItemId, sku, edit = true)
            if (res.isSuccess) {
                val label = res.getOrThrow().title?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "item"
                _uiState.update { it.copy(statusMessage = "Opened $label in Omnix Desktop.", errorMessage = null) }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Failed to open item in Omnix Desktop."
                _uiState.update { it.copy(statusMessage = err, errorMessage = err) }
            }
        }
    }

    private suspend fun resolveListingDisplayRef(
        inventoryItemId: String,
        listing: BackofficeListing? = null,
    ): String {
        val resolvedListing = listing ?: engine.getListing(inventoryItemId)
        resolvedListing?.sku?.takeIf { it.isNotBlank() }?.let { return it }
        val whItem = if (engine.isWarehouseAvailable()) {
            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "ListingsViewModel",
                "Failed to load warehouse item $inventoryItemId for display reference",
                null,
            ) {
                engine.getWarehouseItemById(inventoryItemId)
            }
        } else {
            null
        }
        return whItem?.toDerivedDescription()?.takeIf { it.isNotBlank() }
            ?: whItem?.title?.takeIf { it.isNotBlank() }
            ?: resolvedListing?.toDerivedDescription(json)
            ?: "item"
    }
}
