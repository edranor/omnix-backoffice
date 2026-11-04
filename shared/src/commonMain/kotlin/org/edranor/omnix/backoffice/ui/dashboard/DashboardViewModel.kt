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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

data class DashboardUiState(
    val isLoading: Boolean = false,
    val isDaemonRunning: Boolean = true,
    val daemonPort: Int = 8090,
    val databaseName: String = "omnix.db",
    val isWarehouseConnected: Boolean = false,
    val isStorefrontConnected: Boolean = false,
    val isEbayConfigured: Boolean = false,
    val exceptionsCount: Int = 0,
    val activeCount: Int = 0,
    val activeTotalValue: Double = 0.0,
    val pendingReservationsCount: Int = 0,
    val expiringReservationsCount: Int = 0,
    val unreadInquiriesCount: Int = 0,
    val recentSalesCount: Int = 0,
    val recentSalesRevenue: Double = 0.0,
    val recentEvents: List<Sync_event_log> = emptyList(),
    val statusMessage: String? = null,
)

class DashboardViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            try {
                val configuredPath = repository.getSetting("warehouse_db_path")
                if (!configuredPath.isNullOrBlank()) {
                    warehouseGateway.setDatabasePath(configuredPath.trim())
                }
                val warehouseAvailable = warehouseGateway.isAvailable()

                val dbNames = warehouseGateway.getResolvedDatabaseNames()
                val effectiveDbName = when {
                    dbNames.isEmpty() -> {
                        val fallback = configuredPath?.takeIf { it.isNotBlank() } ?: warehouseGateway.getResolvedDatabasePath()
                        fallback?.replace('\\', '/')
                            ?.substringAfterLast('/')
                            ?.takeIf { it.isNotBlank() }
                            ?: "omnix.db"
                    }
                    dbNames.size == 1 -> dbNames.first()
                    dbNames.size == 2 -> "${dbNames[0]}, ${dbNames[1]}"
                    else -> "${dbNames.size} databases (${dbNames.take(2).joinToString(", ")}, +${dbNames.size - 2} more)"
                }

                val sfUrl = repository.getSetting("storefront_url")
                val sfToken = repository.getSetting("storefront_token")
                val sfOnline = if (!sfUrl.isNullOrBlank()) {
                    apiClient.getHealth(sfUrl, sfToken?.ifBlank { null }).isSuccess
                } else false

                // Query BackOffice listings
                val allListings = repository.getAllListings()
                val activeListings = allListings.filter { it.listing_status == "ACTIVE" }
                val activeCount = activeListings.size
                val activeVal = activeListings.sumOf { it.asking_price ?: 0.0 }

                val activeIds = activeListings.map { it.inventory_item_id }.toSet()
                val exceptionsInWarehouse = if (warehouseAvailable) {
                    try {
                        warehouseGateway.getItemsForSale().count {
                            it.status == "FOR_SALE_VALIDATION" &&
                                !activeIds.contains(it.inventoryItemId) &&
                                it.storefrontStatus != "ACTIVE"
                        }
                    } catch (_: Exception) {
                        0
                    }
                } else 0

                // Inquiries & Reservations
                val unreadInquiries = repository.getUnreadInquiriesCount().toInt()
                val pendingReservations = repository.getPendingReservations()

                // Events & Sales
                val events = repository.getRecentSyncEvents(30L)
                val soldEvents = events.filter { it.event_type == "ITEM_SOLD" }
                val soldCount = soldEvents.size
                val soldRevenue = allListings.filter { it.listing_status == "SOLD" }.sumOf { it.asking_price ?: 0.0 }

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    databaseName = effectiveDbName,
                    isWarehouseConnected = warehouseAvailable,
                    isStorefrontConnected = sfOnline,
                    exceptionsCount = exceptionsInWarehouse,
                    activeCount = activeCount,
                    activeTotalValue = activeVal,
                    pendingReservationsCount = pendingReservations.size,
                    expiringReservationsCount = 0,
                    unreadInquiriesCount = unreadInquiries,
                    recentSalesCount = soldCount,
                    recentSalesRevenue = soldRevenue,
                    recentEvents = events,
                )
            } catch (e: Exception) {
                val dbAvail = try { warehouseGateway.isAvailable() } catch (_: Exception) { false }
                val dbNames = try { warehouseGateway.getResolvedDatabaseNames() } catch (_: Exception) { emptyList() }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isWarehouseConnected = dbAvail,
                    databaseName = dbNames.firstOrNull() ?: "omnix.db",
                    statusMessage = "Refresh error: ${e.message}",
                )
            }
        }
    }

    fun triggerSyncNow() {
        viewModelScope.launch {
            val sfUrl = repository.getSetting("storefront_url")
            val sfToken = repository.getSetting("storefront_token")
            if (sfUrl.isNullOrBlank() || sfToken.isNullOrBlank()) {
                _uiState.value = _uiState.value.copy(statusMessage = "Storefront connection not configured.")
                return@launch
            }

            _uiState.value = _uiState.value.copy(isLoading = true, statusMessage = "Sync in progress...")
            val result = orchestrator.runSyncCycle(sfUrl, sfToken, reconcileCatalog = false)
            if (result.isSuccess) {
                val syncResult = result.getOrThrow()
                val msg = buildString {
                    append("Sync completed: ")
                    if (syncResult.revisionsCount > 0) {
                        append("${syncResult.revisionsCount} warehouse updates pushed, ")
                    }
                    if (syncResult.drainedCount > 0) {
                        append("${syncResult.drainedCount} queued items activated, ")
                    }
                    append("${syncResult.polledCount} updates received.")
                }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statusMessage = msg,
                )
                refresh()
            } else {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statusMessage = "Sync failed: ${result.exceptionOrNull()?.message}",
                )
            }
        }
    }
}
