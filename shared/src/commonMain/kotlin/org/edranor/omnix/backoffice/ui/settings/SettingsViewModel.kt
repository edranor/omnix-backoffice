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

package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

enum class AuditIssueType {
    ORPHAN_LISTING,
    PRICE_DRIFT,
    GHOST_HOLD,
}

data class AuditIssue(
    val issueType: AuditIssueType,
    val storefrontListingId: String,
    val inventoryItemId: String?,
    val sku: String?,
    val title: String,
    val remotePrice: Double?,
    val localPrice: Double?,
    val remoteStatus: String,
    val description: String,
)

data class SettingsUiState(
    val isDaemonRunning: Boolean = true,
    val isAutostartSupported: Boolean = false,
    val isAutostartEnabled: Boolean = false,
    val autostartCommand: String? = null,
    val warehouseDbPath: String = "~/.local/share/omnix/warehouse.db",
    val isWarehouseConnected: Boolean = true,
    val connectedDatabases: List<String> = emptyList(),
    val storefrontUrl: String = "https://storefront.example.com",
    val storefrontToken: String = "",
    val syncIntervalSeconds: Int = 30,
    val connectionStatus: String = "IDLE", // IDLE, TESTING, ONLINE, ERROR
    val connectionError: String? = null,
    val isAuditing: Boolean = false,
    val auditIssues: List<AuditIssue> = emptyList(),
    val allowZeroPriceItems: Boolean = false,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
)

class SettingsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val autostartController: BackgroundServiceController? = null,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
) {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadSettings()
    }

    fun loadSettings() {
        scope.launch {
            val url = repository.getSetting("storefront_url") ?: "https://storefront.example.com"
            val token = repository.getSetting("storefront_token") ?: ""
            val interval = repository.getSetting("storefront_sync_interval")?.toIntOrNull() ?: 30
            val savedPath = repository.getSetting("warehouse_db_path")
            val resolved = warehouseGateway.getResolvedDatabasePath()
            val dbPath = savedPath?.takeIf { it.isNotBlank() } ?: resolved ?: "~/.local/share/omnix/omnix.db"

            warehouseGateway.setDatabasePath(dbPath)
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = warehouseGateway.getResolvedDatabaseNames()

            val autostartSupported = autostartController?.isAutostartSupported ?: false
            val autostartEnabled = autostartController?.isAutostartEnabled() ?: false
            val command = autostartController?.getAutostartCommand()
            val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false

            _uiState.update {
                it.copy(
                    storefrontUrl = url,
                    storefrontToken = token,
                    syncIntervalSeconds = interval,
                    warehouseDbPath = dbPath,
                    isAutostartSupported = autostartSupported,
                    isAutostartEnabled = autostartEnabled,
                    autostartCommand = command,
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    allowZeroPriceItems = allowZeroPrice,
                )
            }
        }
    }

    fun validateAndSetDbPath(newPath: String) {
        scope.launch {
            warehouseGateway.setDatabasePath(newPath.trim())
            val available = warehouseGateway.isAvailable()
            val dbNames = warehouseGateway.getResolvedDatabaseNames()
            _uiState.update {
                it.copy(
                    warehouseDbPath = newPath.trim(),
                    isWarehouseConnected = available,
                    connectedDatabases = dbNames,
                    feedbackMessage = if (available) {
                        if (dbNames.isNotEmpty()) "Omnix Database connected (${dbNames.joinToString(", ")})."
                        else "Omnix Database connected successfully."
                    } else "Database file or directory not accessible at specified path.",
                    isError = !available,
                )
            }
            if (available) {
                repository.setSetting("warehouse_db_path", newPath.trim())
            }
        }
    }

    fun toggleAutostart(enabled: Boolean) {
        val success = autostartController?.setAutostartEnabled(enabled) ?: false
        if (success) {
            _uiState.update {
                it.copy(
                    isAutostartEnabled = enabled,
                    feedbackMessage = if (enabled) "Autostart at system login enabled." else "Autostart disabled.",
                    isError = false,
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    feedbackMessage = "Failed to update system autostart configuration.",
                    isError = true,
                )
            }
        }
    }

    fun toggleDaemon(running: Boolean) {
        if (running) {
            orchestrator?.startSyncLoop(
                baseUrlProvider = { repository.getSetting("storefront_url") },
                tokenProvider = { repository.getSetting("storefront_token") },
                intervalMs = (_uiState.value.syncIntervalSeconds * 1000L),
            )
            _uiState.update { it.copy(isDaemonRunning = true, feedbackMessage = "Daemon sync engine started.") }
        } else {
            orchestrator?.stopSyncLoop()
            _uiState.update { it.copy(isDaemonRunning = false, feedbackMessage = "Daemon sync engine stopped.") }
        }
    }

    fun toggleAllowZeroPriceItems(allow: Boolean) {
        scope.launch {
            repository.setSetting("allow_zero_price_items", allow.toString())
            _uiState.update {
                it.copy(
                    allowZeroPriceItems = allow,
                    feedbackMessage = if (allow) "Zero-price listings permitted." else "Zero-price listings prohibited.",
                    isError = false,
                )
            }
        }
    }

    fun saveConnectivitySettings(
        url: String,
        token: String,
        intervalSeconds: Int,
        dbPath: String,
    ) {
        scope.launch {
            repository.setSetting("storefront_url", url.trim())
            repository.setSetting("storefront_token", token.trim())
            repository.setSetting("storefront_sync_interval", intervalSeconds.toString())
            repository.setSetting("warehouse_db_path", dbPath.trim())

            warehouseGateway.setDatabasePath(dbPath.trim())
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = warehouseGateway.getResolvedDatabaseNames()

            // Restart orchestrator loop if daemon running
            if (_uiState.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { url.trim() },
                    tokenProvider = { token.trim() },
                    intervalMs = (intervalSeconds * 1000L),
                )
            }

            _uiState.update {
                it.copy(
                    storefrontUrl = url.trim(),
                    storefrontToken = token.trim(),
                    syncIntervalSeconds = intervalSeconds,
                    warehouseDbPath = dbPath.trim(),
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                    feedbackMessage = "Settings saved successfully.",
                    isError = false,
                )
            }
        }
    }

    fun testStorefrontConnection() {
        scope.launch {
            _uiState.update { it.copy(connectionStatus = "TESTING", connectionError = null) }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            val res = apiClient.getHealth(url, token)
            if (res.isSuccess) {
                _uiState.update {
                    it.copy(
                        connectionStatus = "ONLINE",
                        connectionError = null,
                        feedbackMessage = "Connection verified: Storefront API is ONLINE and authenticated.",
                        isError = false,
                    )
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown connection error"
                _uiState.update {
                    it.copy(
                        connectionStatus = "ERROR",
                        connectionError = err,
                        feedbackMessage = "Connection test failed: $err",
                        isError = true,
                    )
                }
            }
        }
    }

    fun runDriftAudit() {
        scope.launch {
            _uiState.update { it.copy(isAuditing = true, auditIssues = emptyList()) }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            val res = apiClient.getListings(url, token, status = "all")
            if (res.isFailure) {
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Audit failed: Could not retrieve listings from storefront (${res.exceptionOrNull()?.message})",
                        isError = true,
                    )
                }
                return@launch
            }

            val remoteListings = res.getOrThrow()
            val issues = mutableListOf<AuditIssue>()

            for (remote in remoteListings) {
                val itemId = remote.inventoryItemId
                if (itemId.isNullOrBlank()) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.ORPHAN_LISTING,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = null,
                            sku = remote.sku,
                            title = remote.item?.title ?: "Unknown Listing",
                            remotePrice = remote.pricing?.askingPrice,
                            localPrice = null,
                            remoteStatus = remote.status,
                            description = "Listing on storefront is missing local inventoryItemId binding.",
                        ),
                    )
                    continue
                }

                // Check local warehouse
                val warehouseItem = warehouseGateway.getItemById(itemId)
                if (warehouseItem == null) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.ORPHAN_LISTING,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = itemId,
                            sku = remote.sku,
                            title = remote.item?.title ?: "Orphan Specimen",
                            remotePrice = remote.pricing?.askingPrice,
                            localPrice = null,
                            remoteStatus = remote.status,
                            description = "Remote listing exists for itemId '$itemId', but item is not found in warehouse DB.",
                        ),
                    )
                    continue
                }

                // Check price drift
                val remPrice = remote.pricing?.askingPrice
                val locPrice = warehouseItem.askingPrice
                if (remPrice != null && locPrice != null && kotlin.math.abs(remPrice - locPrice) > 0.01) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.PRICE_DRIFT,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = itemId,
                            sku = remote.sku ?: warehouseItem.sku,
                            title = warehouseItem.title,
                            remotePrice = remPrice,
                            localPrice = locPrice,
                            remoteStatus = remote.status,
                            description = "Price mismatch: Remote £%.2f vs Warehouse £%.2f".format(remPrice, locPrice),
                        ),
                    )
                }

                // Check Ghost Holds
                if (remote.status.equals("RESERVED", ignoreCase = true)) {
                    val activeReservation = repository.getReservationForInventoryItem(itemId)
                    if (activeReservation == null || activeReservation.status != "PENDING_PAYMENT") {
                        issues.add(
                            AuditIssue(
                                issueType = AuditIssueType.GHOST_HOLD,
                                storefrontListingId = remote.storefrontListingId,
                                inventoryItemId = itemId,
                                sku = remote.sku ?: warehouseItem.sku,
                                title = warehouseItem.title,
                                remotePrice = remPrice,
                                localPrice = locPrice,
                                remoteStatus = remote.status,
                                description = "Specimen marked RESERVED on storefront without an active backoffice hold.",
                            ),
                        )
                    }
                }
            }

            _uiState.update {
                it.copy(
                    isAuditing = false,
                    auditIssues = issues,
                    feedbackMessage = "Audit complete. Found ${issues.size} integrity issues.",
                    isError = false,
                )
            }
        }
    }

    fun reconcileCatalog() {
        if (orchestrator == null) return
        scope.launch {
            _uiState.update { it.copy(isAuditing = true, feedbackMessage = "Reconciling catalog with Storefront & Warehouse...") }
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken
            val result = orchestrator.reconcileCatalog(url, token)
            if (result.isSuccess) {
                val count = result.getOrThrow()
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Catalog reconciliation complete: $count listings synchronized.",
                        isError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isAuditing = false,
                        feedbackMessage = "Reconciliation failed: ${result.exceptionOrNull()?.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun resolveAuditIssue(issue: AuditIssue, action: String) {
        scope.launch {
            val url = _uiState.value.storefrontUrl
            val token = _uiState.value.storefrontToken

            when (action) {
                "RE_SYNC_PRICE" -> {
                    if (issue.localPrice != null && issue.inventoryItemId != null) {
                        val payload = ListingPayload(
                            inventoryItemId = issue.inventoryItemId,
                            targetChannel = "DIRECT",
                            pricing = ListingPricing(askingPrice = issue.localPrice),
                            item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                            sku = issue.sku ?: "SKU",
                            storefrontListingId = issue.storefrontListingId,
                            status = issue.remoteStatus,
                        )
                        val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                        if (res.isSuccess) {
                            _uiState.update { current ->
                                current.copy(
                                    auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                    feedbackMessage = "Price re-synced to £%.2f for ${issue.title}.".format(issue.localPrice),
                                )
                            }
                        }
                    }
                }
                "FORCE_TAKEDOWN" -> {
                    val payload = ListingPayload(
                        inventoryItemId = issue.inventoryItemId ?: "ORPHAN",
                        targetChannel = "DIRECT",
                        pricing = ListingPricing(askingPrice = issue.remotePrice ?: 0.0),
                        item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                        sku = issue.sku ?: "SKU",
                        storefrontListingId = issue.storefrontListingId,
                        status = "INACTIVE",
                    )
                    val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                    if (res.isSuccess) {
                        _uiState.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                feedbackMessage = "Listing ${issue.storefrontListingId} forced inactive.",
                            )
                        }
                    }
                }
                "RELEASE_GHOST_HOLD" -> {
                    val payload = ListingPayload(
                        inventoryItemId = issue.inventoryItemId ?: "",
                        targetChannel = "DIRECT",
                        pricing = ListingPricing(askingPrice = issue.localPrice ?: issue.remotePrice ?: 0.0),
                        item = ListingItemDetails(title = issue.title, sku = issue.sku ?: "SKU"),
                        sku = issue.sku ?: "SKU",
                        storefrontListingId = issue.storefrontListingId,
                        status = "ACTIVE",
                    )
                    val res = apiClient.updateListing(url, token, issue.storefrontListingId, payload)
                    if (res.isSuccess) {
                        _uiState.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                feedbackMessage = "Ghost hold released: Listing restored to ACTIVE.",
                            )
                        }
                    }
                }
            }
        }
    }

    fun dismissFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }
}
