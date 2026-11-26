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

package org.edranor.omnix.backoffice.ui.dashboard

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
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
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent
import org.edranor.omnix.backoffice.storefront.domain.HealthResponse
import org.edranor.omnix.backoffice.storefront.domain.SyncProgressState
import org.edranor.omnix.backoffice.storefront.domain.extractPayloadDescription
import org.edranor.omnix.backoffice.storefront.domain.extractPayloadSku
import org.edranor.omnix.backoffice.storefront.domain.formatActivityEventSummary
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.ui.fulfillment.buildReservationGroups
import org.edranor.omnix.backoffice.ui.fulfillment.isInquiryActionableUnread
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

data class DashboardUiState(
    val isLoading: Boolean = false,
    val isDaemonRunning: Boolean = true,
    val daemonPort: Int = 8090,
    val databaseName: String = "omnix.db",
    val isWarehouseConnected: Boolean = false,
    val isStorefrontConnected: Boolean = false,
    val storefrontHealth: HealthResponse? = null,
    val exceptionsCount: Int = 0,
    val activeCount: Int = 0,
    val activeTotalValue: Double = 0.0,
    val pendingReservationsCount: Int = 0,
    val pendingHoldsCount: Int = 0,
    val needsDispatchCount: Int = 0,
    val expiringReservationsCount: Int = 0,
    val unreadInquiriesCount: Int = 0,
    val recentSalesCount: Int = 0,
    val recentSalesOrdersCount: Int = 0,
    val recentSalesItemsCount: Int = 0,
    val recentSalesRevenue: Double = 0.0,
    val recentSalesWindow: String = "90",
    val recentEvents: List<BackofficeSyncEvent> = emptyList(),
    val itemDescriptions: Map<String, String> = emptyMap(),
    val backupHealth: BackupHealthSummary? = null,
    val hasLoadedOnce: Boolean = false,
    val isOnboardingChecklistDismissed: Boolean = false,
    val statusMessage: String? = null,
) {
    val recentSalesCardTitle: String
        get() = when (recentSalesWindow.trim().uppercase()) {
            "30" -> "Recent Sales (30d)"
            "60" -> "Recent Sales (60d)"
            "90" -> "Recent Sales (90d)"
            "365" -> "Recent Sales (1y)"
            "ALL" -> "Total Sales (All)"
            else -> "Recent Sales (${recentSalesWindow}d)"
        }

    val isOffPcBackupReady: Boolean
        get() = backupHealth?.offPcStatus == "GREEN"

    val completedSetupStepsCount: Int
        get() = (if (isWarehouseConnected) 1 else 0) +
            (if (isStorefrontConnected) 1 else 0) +
            (if (isOffPcBackupReady) 1 else 0)

    val showOnboardingChecklist: Boolean
        get() = hasLoadedOnce && !isOnboardingChecklistDismissed && completedSetupStepsCount < 3
}

class DashboardViewModel(
    private val engine: BackofficeEngine,
    private val ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default
    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()
    val syncProgress: StateFlow<SyncProgressState> = engine.syncProgress
    @kotlin.concurrent.Volatile
    private var refreshJob: kotlinx.coroutines.Job? = null
    @kotlin.concurrent.Volatile
    private var lastHealthCheckMs: Long = 0L
    @kotlin.concurrent.Volatile
    private var lastBackupHealthCheckMs: Long = 0L

    init {
        refresh()
    }

    override fun close() {
        scope.cancel()
    }

    private suspend fun computeBackupHealthSafe(): BackupHealthSummary? {
        return runCatchingNonFatal("DashboardViewModel", "Failed to compute backup health", null) {
            val result = engine.computeCurrentBackupHealth()
            lastBackupHealthCheckMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
            result
        }
    }

    fun refreshLocalStatus(includeBackupHealth: Boolean = false) {
        scope.launch(ioDispatcher) {
            val daemonPaused = runCatchingNonFatal("DashboardViewModel", "Failed to read daemon pause state", false) {
                engine.isDaemonPaused()
            }
            try {
                val configuredPath = engine.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH)
                if (!configuredPath.isNullOrBlank()) {
                    engine.setWarehouseDatabasePath(configuredPath.trim())
                }
                val warehouseAvailable = engine.isWarehouseAvailable()
                val dbNames = engine.getWarehouseDatabaseNames()
                val effectiveDbName = when {
                    dbNames.isEmpty() -> {
                        val fallback = configuredPath?.takeIf { it.isNotBlank() } ?: engine.getWarehouseDatabasePath()
                        fallback?.replace('\\', '/')
                            ?.substringAfterLast('/')
                            ?.takeIf { it.isNotBlank() }
                            ?: "omnix.db"
                    }
                    dbNames.size == 1 -> dbNames.first()
                    dbNames.size == 2 -> "${dbNames[0]}, ${dbNames[1]}"
                    else -> "${dbNames.size} databases (${dbNames.take(2).joinToString(", ")}, +${dbNames.size - 2} more)"
                }

                val nowMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
                val shouldScanBackup = includeBackupHealth || (nowMs - lastBackupHealthCheckMs >= BACKUP_HEALTH_TTL_MS)
                val bHealth = if (shouldScanBackup) computeBackupHealthSafe() else null
                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                if (!sfUrl.isNullOrBlank() && nowMs - lastHealthCheckMs >= HEALTH_CHECK_TTL_MS) {
                    lastHealthCheckMs = nowMs
                    val healthRes = engine.getStorefrontHealth(sfUrl, sfToken?.ifBlank { null })
                    val sfHealth = healthRes.getOrWarn("DashboardViewModel", "Storefront health check failed")
                    _uiState.update { current ->
                        current.copy(
                            isDaemonRunning = !daemonPaused,
                            isWarehouseConnected = warehouseAvailable,
                            databaseName = effectiveDbName,
                            isStorefrontConnected = healthRes.isSuccess,
                            storefrontHealth = sfHealth ?: current.storefrontHealth,
                            backupHealth = bHealth ?: current.backupHealth,
                        )
                    }
                } else {
                    _uiState.update { current ->
                        current.copy(
                            isDaemonRunning = !daemonPaused,
                            isWarehouseConnected = warehouseAvailable,
                            databaseName = effectiveDbName,
                            backupHealth = bHealth ?: current.backupHealth,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn("DashboardViewModel", "Local status refresh failed: ${e.message ?: e::class.simpleName}", e)
                _uiState.update { current ->
                    current.copy(
                        isDaemonRunning = !daemonPaused,
                        isWarehouseConnected = false,
                    )
                }
            }
        }
    }

    fun refresh() {
        _uiState.update { current ->
            current.copy(isLoading = true)
        }
        refreshJob?.cancel()
        refreshJob = scope.launch(ioDispatcher) {
            try {
                val isSyncingNow = syncProgress.value.isSyncing
                val daemonPaused = engine.isDaemonPaused()
                val configuredPath = engine.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH)
                if (!configuredPath.isNullOrBlank()) {
                    engine.setWarehouseDatabasePath(configuredPath.trim())
                }
                val warehouseAvailable = engine.isWarehouseAvailable()

                val dbNames = engine.getWarehouseDatabaseNames()
                val effectiveDbName = when {
                    dbNames.isEmpty() -> {
                        val fallback = configuredPath?.takeIf { it.isNotBlank() } ?: engine.getWarehouseDatabasePath()
                        fallback?.replace('\\', '/')
                            ?.substringAfterLast('/')
                            ?.takeIf { it.isNotBlank() }
                            ?: "omnix.db"
                    }
                    dbNames.size == 1 -> dbNames.first()
                    dbNames.size == 2 -> "${dbNames[0]}, ${dbNames[1]}"
                    else -> "${dbNames.size} databases (${dbNames.take(2).joinToString(", ")}, +${dbNames.size - 2} more)"
                }

                val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val nowMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
                val shouldCheckHealth = !sfUrl.isNullOrBlank() &&
                    (!isSyncingNow || nowMs - lastHealthCheckMs >= HEALTH_CHECK_TTL_MS)
                val healthResult = if (shouldCheckHealth) {
                    lastHealthCheckMs = nowMs
                    engine.getStorefrontHealth(sfUrl, sfToken?.ifBlank { null })
                } else null
                val sfOnline = when {
                    sfUrl.isNullOrBlank() -> false
                    healthResult != null -> healthResult.isSuccess
                    else -> _uiState.value.isStorefrontConnected
                }
                val sfHealth = healthResult?.getOrWarn("DashboardViewModel", "Storefront health check failed during refresh")
                    ?: if (isSyncingNow) _uiState.value.storefrontHealth else null

                // Query BackOffice listings
                val allListings = engine.getAllListings()
                val listingsById = allListings.associateBy { it.inventoryItemId }
                val activeListings = allListings.filter { it.listingStatus == BackofficeListingStatus.ACTIVE.name }
                val activeCount = activeListings.size
                val soldListings = allListings.filter { it.listingStatus == BackofficeListingStatus.SOLD.name }
                val events = engine.getRecentSyncEvents(30L)
                val eventItemIds = events.mapNotNull { it.inventoryItemId?.takeIf { id -> id.isNotBlank() } }.distinct()

                val localEventDescriptions = mutableMapOf<String, String>()
                val missingEventDescIds = mutableListOf<String>()
                for (itemId in eventItemIds) {
                    val localDesc = listingsById[itemId]?.toDerivedDescription(json)
                    if (localDesc != null) {
                        localEventDescriptions[itemId] = localDesc
                    } else {
                        missingEventDescIds.add(itemId)
                    }
                }

                val missingPriceIds = (activeListings + soldListings)
                    .filter { (it.askingPrice ?: 0.0) <= 0.0 }
                    .map { it.inventoryItemId }
                val batchLookupIds = (missingPriceIds + missingEventDescIds).distinct()
                val batchWhItems = if (warehouseAvailable && batchLookupIds.isNotEmpty()) {
                    runCatchingNonFatal("DashboardViewModel", "Failed to batch-load warehouse items for dashboard", emptyMap()) {
                        engine.getWarehouseItemsByIds(batchLookupIds)
                    }
                } else {
                    emptyMap()
                }

                val activeVal = activeListings.sumOf { listing ->
                    val p = listing.askingPrice
                    if (p != null && p > 0.0) p else (batchWhItems[listing.inventoryItemId]?.askingPrice ?: 0.0)
                }

                val activeIds = activeListings.map { it.inventoryItemId }.toSet()
                val exceptionsInWarehouse = if (warehouseAvailable && !isSyncingNow) {
                    runCatchingNonFatal("DashboardViewModel", "Failed to count warehouse validation exceptions", 0) {
                        engine.getWarehouseItemsForSale().count {
                            it.status == WarehouseItemStatus.FOR_SALE_INVALID.name &&
                                !activeIds.contains(it.inventoryItemId) &&
                                it.storefrontStatus != BackofficeListingStatus.ACTIVE.name
                        }
                    }
                } else {
                    if (warehouseAvailable) _uiState.value.exceptionsCount else 0
                }

                // Inquiries & Reservations (include mirrored Storefront & migrated holds/orders)
                val allInquiries = engine.getAllInquiries()
                val allReservations = engine.getMergedReservationsWithMirrorAndArchive()
                val unreadInquiries = allInquiries.count { isInquiryActionableUnread(it, allReservations) }
                val orderGroups = buildReservationGroups(allReservations)
                val pendingHolds = orderGroups.count { it.typedStatus == ReservationStatus.PENDING_PAYMENT }
                val needsDispatch = orderGroups.count { it.typedStatus == ReservationStatus.PAID_SOLD && !it.isDispatched }
                val activeOrdersCount = pendingHolds + needsDispatch

                // Events & Sales (synced with Sold & Archive window preference)
                val configuredSalesWindow = engine.getSetting(BackofficeSettingKeys.LISTINGS_ARCHIVE_WINDOW)
                    ?.trim('\'', '"', ' ')
                    ?.uppercase()
                    ?.takeIf { it.isNotBlank() }
                    ?: "90"
                val salesCutoff = if (configuredSalesWindow == "ALL") {
                    null
                } else {
                    val days = configuredSalesWindow.toLongOrNull() ?: 90L
                    org.edranor.omnix.backoffice.platform.PlatformTime.minusDaysToLocalDateTimeIso(days)
                }
                val recentSoldListings = soldListings.filter { listing ->
                    if (salesCutoff == null) return@filter true
                    val raw = listing.lastSyncedAt?.takeIf { it.isNotBlank() }
                        ?: listing.updatedAt.takeIf { it.isNotBlank() }
                        ?: listing.createdAt
                    raw.isBlank() || raw.replace(" ", "T") >= salesCutoff
                }
                val recentPaidOrderGroups = orderGroups.filter { grp ->
                    if (grp.typedStatus != ReservationStatus.PAID_SOLD) return@filter false
                    if (salesCutoff == null) return@filter true
                    val raw = grp.primaryReservation.completedAt?.takeIf { it.isNotBlank() }
                        ?: grp.reservedAt
                    raw.isBlank() || raw.replace(" ", "T") >= salesCutoff
                }
                val localSoldOrdersCount = recentPaidOrderGroups.size
                val pulseFallbackOrders30d = sfHealth?.metrics?.shopFloor?.soldOrdersLast30Days?.takeIf { it > 0 }
                    ?: sfHealth?.metrics?.shopFloor?.soldLast30Days ?: 0
                val usedPulse30dFallback = localSoldOrdersCount == 0 && recentSoldListings.isEmpty() && pulseFallbackOrders30d > 0
                val soldOrdersCount = if (usedPulse30dFallback) pulseFallbackOrders30d else localSoldOrdersCount
                val effectiveSalesWindow = if (usedPulse30dFallback) "30" else configuredSalesWindow
                val soldItemsCount = maxOf(recentSoldListings.size, recentPaidOrderGroups.sumOf { it.itemCount })
                val soldListingsRevenue = recentSoldListings.sumOf { listing ->
                    val p = listing.askingPrice
                    if (p != null && p > 0.0) p else (batchWhItems[listing.inventoryItemId]?.askingPrice ?: 0.0)
                }
                val soldRevenue = maxOf(soldListingsRevenue, recentPaidOrderGroups.sumOf { it.itemsSubtotal })

                val descriptions = mutableMapOf<String, String>()
                for (itemId in eventItemIds) {
                    val desc = localEventDescriptions[itemId]
                        ?: batchWhItems[itemId]?.toDerivedDescription()
                    if (desc != null) {
                        descriptions[itemId] = desc
                    }
                }
                val sanitizedEvents = events.map { event ->
                    val itemId = event.inventoryItemId
                    val listing = itemId?.let { listingsById[it] }
                    val itemDesc = itemId?.let { descriptions[it] }
                        ?: extractPayloadDescription(event.rawPayloadJson, json)
                    val sku = listing?.sku ?: extractPayloadSku(event.rawPayloadJson, json)
                    val cleanSummary = formatActivityEventSummary(
                        summary = event.summary,
                        inventoryItemId = itemId,
                        itemDescription = itemDesc,
                        sku = sku,
                        listingId = listing?.storefrontListingId,
                    )
                    if (cleanSummary == event.summary) event else event.copy(summary = cleanSummary)
                }

                val bHealth = if (!isSyncingNow) computeBackupHealthSafe() else null
                val onboardingDismissed = engine.getBooleanSetting(BackofficeSettingKeys.ONBOARDING_CHECKLIST_DISMISSED, false)
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        isDaemonRunning = !daemonPaused,
                        databaseName = effectiveDbName,
                        isWarehouseConnected = warehouseAvailable,
                        isStorefrontConnected = sfOnline,
                        storefrontHealth = sfHealth,
                        backupHealth = bHealth ?: current.backupHealth,
                        isOnboardingChecklistDismissed = onboardingDismissed,
                        exceptionsCount = exceptionsInWarehouse,
                        activeCount = activeCount,
                        activeTotalValue = activeVal,
                        pendingReservationsCount = activeOrdersCount,
                        pendingHoldsCount = pendingHolds,
                        needsDispatchCount = needsDispatch,
                        expiringReservationsCount = 0,
                        unreadInquiriesCount = unreadInquiries,
                        recentSalesCount = soldItemsCount,
                        recentSalesOrdersCount = soldOrdersCount,
                        recentSalesItemsCount = soldItemsCount,
                        recentSalesRevenue = soldRevenue,
                        recentSalesWindow = effectiveSalesWindow,
                        recentEvents = sanitizedEvents,
                        itemDescriptions = descriptions,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn("DashboardViewModel", "Dashboard refresh failed: ${e.message ?: e::class.simpleName}", e)
                val daemonPaused = runCatchingNonFatal("DashboardViewModel", "Failed to read daemon pause setting after refresh error", false) {
                    engine.getSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED)?.trim()?.toBooleanStrictOrNull() ?: false
                }
                val dbAvail = runCatchingNonFatal("DashboardViewModel", "Failed to check warehouse availability after refresh error", false) {
                    engine.isWarehouseAvailable()
                }
                val dbNames = runCatchingNonFatal("DashboardViewModel", "Failed to list warehouse DB names after refresh error", emptyList()) {
                    engine.getWarehouseDatabaseNames()
                }
                _uiState.update { current ->
                    current.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        isDaemonRunning = !daemonPaused,
                        isWarehouseConnected = dbAvail,
                        databaseName = dbNames.firstOrNull() ?: "omnix.db",
                        statusMessage = "Refresh error: ${e.message}",
                    )
                }
            }
        }
    }

    fun dismissOnboardingChecklist() {
        _uiState.update { it.copy(isOnboardingChecklistDismissed = true) }
        scope.launch(ioDispatcher) {
            runCatchingNonFatal("DashboardViewModel", "Failed to save onboarding dismissal", Unit) {
                engine.setSetting(BackofficeSettingKeys.ONBOARDING_CHECKLIST_DISMISSED, "true")
            }
        }
    }

    fun triggerSyncNow() {
        scope.launch {
            val sfUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (sfUrl.isNullOrBlank() || sfToken.isNullOrBlank()) {
                _uiState.update { it.copy(statusMessage = "Storefront connection not configured.") }
                return@launch
            }

            _uiState.update { it.copy(isLoading = true, statusMessage = "Sync in progress...") }
            val result = engine.runSyncCycle(sfUrl, sfToken, reconcileCatalog = true)
            if (result.isSuccess) {
                val syncResult = result.getOrThrow()
                val isOffline = engine.syncProgress.value.lastSummary == "Storefront offline"
                val msg = if (isOffline) {
                    "Storefront is currently offline."
                } else {
                    buildString {
                        append("Sync completed: ")
                        if (syncResult.reconciledCount > 0) {
                            append("${syncResult.reconciledCount} listings reconciled, ")
                        }
                        if (syncResult.revisionsCount > 0) {
                            append("${syncResult.revisionsCount} item updates pushed, ")
                        }
                        if (syncResult.drainedCount > 0) {
                            append("${syncResult.drainedCount} queued items activated, ")
                        }
                        append("${syncResult.polledCount} updates received.")
                    }
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = msg,
                    )
                }
                refresh()
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusMessage = "Sync failed: ${result.exceptionOrNull()?.message}",
                    )
                }
            }
        }
    }

    private companion object {
        const val HEALTH_CHECK_TTL_MS = 15_000L
        const val BACKUP_HEALTH_TTL_MS = 60_000L
    }
}
