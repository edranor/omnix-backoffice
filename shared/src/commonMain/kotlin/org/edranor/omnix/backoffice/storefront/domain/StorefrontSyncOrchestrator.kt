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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

data class SyncProgressState(
    val isSyncing: Boolean = false,
    val phase: String = "",
    val detail: String = "",
    val currentItem: Int = 0,
    val totalItems: Int = 0,
    val lastSyncedAt: String? = null,
    val lastSummary: String? = null,
    val isError: Boolean = false,
) {
    val fraction: Float?
        get() = if (totalItems > 0) (currentItem.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f) else null
}

class StorefrontSyncOrchestrator(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO + kotlinx.coroutines.SupervisorJob()),
    private val backupController: DatabaseBackupController? = null,
) : org.edranor.omnix.backoffice.platform.BackofficeCloseable {
    override fun close() {
        stopSyncLoop()
        scope.coroutineContext[Job]?.cancel()
    }
    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default
    private var syncJob: Job? = null
    private var sseJob: Job? = null
    private var sseWorkerJob: Job? = null
    private var currentLoopIntervalSeconds: Int = 15
    private val syncMutex = Mutex()
    @Volatile
    private var isStopped: Boolean = false
    @Volatile
    private var hasReconciledThisSession: Boolean = false
    var onNotification: ((StorefrontNotification) -> Unit)? = null
    private val _syncGeneration = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val syncGeneration: kotlinx.coroutines.flow.StateFlow<Long> = _syncGeneration
    private val _syncProgress = kotlinx.coroutines.flow.MutableStateFlow(SyncProgressState())
    val syncProgress: kotlinx.coroutines.flow.StateFlow<SyncProgressState> = _syncProgress
    private val _customers = kotlinx.coroutines.flow.MutableStateFlow<List<StorefrontCustomerDto>>(emptyList())
    val customers: kotlinx.coroutines.flow.StateFlow<List<StorefrontCustomerDto>> = _customers
    private val _orders = kotlinx.coroutines.flow.MutableStateFlow<List<StorefrontOrderDto>>(emptyList())
    val orders: kotlinx.coroutines.flow.StateFlow<List<StorefrontOrderDto>> = _orders

    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )

    internal val masterMirrorService = StorefrontMasterMirrorService(
        apiClient = apiClient,
        repository = repository,
        warehouseGateway = warehouseGateway,
        backupController = backupController,
        syncGeneration = _syncGeneration,
        customers = _customers,
        orders = _orders,
        isSyncLoopActive = { syncJob?.isActive == true },
        currentLoopIntervalSeconds = { currentLoopIntervalSeconds },
        onNotification = { onNotification },
    )

    internal val eventProcessor = StorefrontEventProcessor(
        apiClient = apiClient,
        repository = repository,
        warehouseGateway = warehouseGateway,
        json = json,
        syncGeneration = _syncGeneration,
        onNotification = { onNotification },
        lifecycleCoordinator = lifecycleCoordinator,
    )

    internal val catalogSyncService = StorefrontCatalogSyncService(
        apiClient = apiClient,
        repository = repository,
        warehouseGateway = warehouseGateway,
        json = json,
        syncGeneration = _syncGeneration,
        isStopped = { isStopped },
        updateProgress = ::updateProgress,
        resolveHumanItemLabel = eventProcessor::resolveHumanItemLabel,
        lifecycleCoordinator = lifecycleCoordinator,
    )

    init {
        runCatchingNonFatal("StorefrontSyncOrchestrator", "Failed to preload local customer/order mirrors during init", Unit) {
            _customers.value = repository.getAllStorefrontCustomers()
            _orders.value = repository.getAllStorefrontOrders()
        }
    }

    fun reloadLocalMirrors() {
        _customers.value = repository.getAllStorefrontCustomers()
        _orders.value = repository.getAllStorefrontOrders()
        _syncGeneration.update { it + 1L }
    }

    private fun updateProgress(
        phase: String,
        detail: String = "",
        currentItem: Int = 0,
        totalItems: Int = 0,
    ) {
        _syncProgress.update {
            it.copy(
                isSyncing = true,
                phase = phase,
                detail = detail,
                currentItem = currentItem,
                totalItems = totalItems,
                isError = false,
            )
        }
    }

    suspend fun refreshCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> =
        masterMirrorService.refreshCustomers(baseUrl, token)

    suspend fun refreshOrders(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontOrderDto>> =
        masterMirrorService.refreshOrders(baseUrl, token)

    internal fun extractCmsImageHashes(payload: StorefrontConfigPayload): Set<String> =
        masterMirrorService.extractCmsImageHashes(payload)

    suspend fun pullStorefrontConfigIfNeeded(
        baseUrl: String,
        token: String,
    ) = masterMirrorService.pullStorefrontConfigIfNeeded(baseUrl, token)

    suspend fun restoreStorefrontFromLocalMaster(
        baseUrl: String,
        token: String,
    ): Result<MasterRestoreSummary> = masterMirrorService.restoreStorefrontFromLocalMaster(
        baseUrl = baseUrl,
        token = token,
        reconcileCatalog = ::reconcileCatalog,
        publishStagedWarehouseItems = ::publishStagedWarehouseItems,
    )

    suspend fun drainHoldingQueue(
        baseUrl: String,
        token: String,
    ): Result<Int> = eventProcessor.drainHoldingQueue(baseUrl, token)

    suspend fun pollSyncUpdates(
        baseUrl: String,
        token: String,
    ): Result<Int> = eventProcessor.pollSyncUpdates(baseUrl, token)

    suspend fun reconcileCatalog(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> = catalogSyncService.reconcileCatalog(baseUrl, token, preloadedWarehouseItems)

    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> = catalogSyncService.propagateWarehouseRevisions(baseUrl, token, preloadedWarehouseItems)

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> = catalogSyncService.publishStagedWarehouseItems(baseUrl, token, preloadedWarehouseItems)

    internal fun isConnectivityFailure(errorMessage: String): Boolean =
        catalogSyncService.isConnectivityFailure(errorMessage)

    suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean = false,
    ): Result<SyncCycleResult> = syncMutex.withLock {
        val cleanUrl = baseUrl.trim()
        val lastSyncedUrl = repository.getSetting(BackofficeSettingKeys.LAST_SYNCED_STOREFRONT_URL)?.trim()
        val urlChanged = !lastSyncedUrl.isNullOrBlank() && !lastSyncedUrl.equals(cleanUrl, ignoreCase = true)
        if (urlChanged) {
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, "")
            hasReconciledThisSession = false
        }

        updateProgress(
            phase = "Checking Storefront updates...",
            detail = "Polling orders, holds & enquiries",
        )

        // 1. Process customer orders, holds, and inquiries FIRST for immediate responsiveness
        val pollRes = pollSyncUpdates(cleanUrl, token)
        val polled = pollRes.getOrDefault(0)
        var syncError: String? = pollRes.exceptionOrNull()?.message

        // If Storefront is offline / timed out during initial poll, gracefully report offline without error
        if (pollRes.isFailure && syncError != null && isConnectivityFailure(syncError)) {
            val nowTime = BackofficeRepository.currentIsoTimestamp().substringAfter('T').take(8)
            _syncProgress.value = SyncProgressState(
                isSyncing = false,
                phase = "Idle",
                detail = "",
                currentItem = 0,
                totalItems = 0,
                lastSyncedAt = nowTime,
                lastSummary = "Storefront offline",
                isError = false,
            )
            return Result.success(SyncCycleResult())
        }

        runCatchingNonFatal("StorefrontSyncOrchestrator", "Failed to refresh customer/order mirrors at start of sync cycle", Unit) {
            refreshCustomers(cleanUrl, token)
            refreshOrders(cleanUrl, token)
        }

        // 2. Reconcile or auto-publish listings
        val warehouseItems = if (warehouseGateway.isAvailable()) {
            runCatchingNonFatal("StorefrontSyncOrchestrator", "Failed to load warehouse items for sync cycle", emptyList()) {
                warehouseGateway.getItemsForSale()
            }
        } else emptyList()

        val shouldReconcile = reconcileCatalog ||
            urlChanged ||
            !hasReconciledThisSession ||
            repository.getAllListings().isEmpty()
        val reconciled = if (shouldReconcile) {
            runCatchingNonFatal("StorefrontSyncOrchestrator", "Failed to sync storefront config snapshot", Unit) {
                pullStorefrontConfigIfNeeded(cleanUrl, token)
            }
            val recRes = reconcileCatalog(cleanUrl, token, warehouseItems)
            val resolvedUrl = apiClient.resolveBaseUrl(cleanUrl)
            if (resolvedUrl != cleanUrl) {
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, resolvedUrl)
            }
            if (recRes.isSuccess) {
                hasReconciledThisSession = true
                repository.setSetting(BackofficeSettingKeys.LAST_SYNCED_STOREFRONT_URL, resolvedUrl)
                recRes.getOrDefault(0)
            } else {
                if (syncError == null) {
                    syncError = recRes.exceptionOrNull()?.message
                }
                0
            }
        } else 0

        updateProgress(
            phase = "Checking local warehouse inventory...",
            detail = "Scanning for staged & revised items",
        )
        val autoPublished = publishStagedWarehouseItems(cleanUrl, token, warehouseItems).getOrDefault(0)
        val drained = drainHoldingQueue(cleanUrl, token).getOrDefault(0)
        val revisions = propagateWarehouseRevisions(cleanUrl, token, warehouseItems).getOrDefault(0)
        runCatchingNonFatal("StorefrontSyncOrchestrator", "Failed to refresh customer/order mirrors at end of sync cycle", Unit) {
            refreshCustomers(cleanUrl, token)
            refreshOrders(cleanUrl, token)
        }

        val nowTime = BackofficeRepository.currentIsoTimestamp().substringAfter('T').take(8)
        val summaryParts = mutableListOf<String>()
        if (reconciled > 0) summaryParts.add("$reconciled reconciled")
        if (autoPublished + drained > 0) summaryParts.add("${autoPublished + drained} published")
        if (revisions > 0) summaryParts.add("$revisions revised")
        if (polled > 0) summaryParts.add("$polled event(s) received")

        val isConnError = syncError != null && isConnectivityFailure(syncError)
        val finalSummary = if (isConnError && summaryParts.isEmpty()) {
            "Storefront offline"
        } else if (syncError != null && summaryParts.isEmpty()) {
            "Sync error: $syncError"
        } else if (summaryParts.isNotEmpty()) {
            summaryParts.joinToString(", ")
        } else {
            "Up to date"
        }

        _syncProgress.value = SyncProgressState(
            isSyncing = false,
            phase = "Idle",
            detail = "",
            currentItem = 0,
            totalItems = 0,
            lastSyncedAt = nowTime,
            lastSummary = finalSummary,
            isError = syncError != null && summaryParts.isEmpty() && !isConnError,
        )
        masterMirrorService.maybeRunScheduledAutoBackup(cleanUrl, token)
        val hasHardError = syncError != null && !isConnError
        if (!isConnError) {
            pushSyncHeartbeat(
                baseUrl = cleanUrl,
                token = token,
                syncStatus = if (hasHardError) "error" else "ok",
                lastSummary = finalSummary,
                lastError = if (hasHardError) syncError else null,
                notifyGeneration = false,
            )
        }
        _syncGeneration.update { it + 1L }
        checkStorefrontPulseIntegrity(cleanUrl, token)
        Result.success(
            SyncCycleResult(
                drainedCount = drained + autoPublished,
                polledCount = polled,
                reconciledCount = reconciled,
                revisionsCount = revisions,
            ),
        )
    }

    internal suspend fun pushSyncHeartbeat(
        baseUrl: String,
        token: String,
        syncStatus: String = "ok",
        lastSummary: String? = null,
        lastError: String? = null,
        notifyGeneration: Boolean = true,
    ) = masterMirrorService.pushSyncHeartbeat(
        baseUrl = baseUrl,
        token = token,
        syncStatus = syncStatus,
        lastSummary = lastSummary,
        lastError = lastError,
        notifyGeneration = notifyGeneration,
    )

    suspend fun checkStorefrontPulseIntegrity(
        baseUrl: String,
        token: String,
        force: Boolean = false,
    ) = masterMirrorService.checkStorefrontPulseIntegrity(baseUrl, token, force)

    fun startSyncLoop(
        baseUrlProvider: () -> String?,
        tokenProvider: () -> String?,
        intervalMs: Long = 10_000L,
    ) {
        stopSyncLoop()
        isStopped = false
        hasReconciledThisSession = false
        currentLoopIntervalSeconds = (intervalMs / 1000L).toInt().coerceIn(5, 3600)
        syncJob = scope.launch {
            while (isActive && !isStopped) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank() && !isStopped) {
                    try {
                        runSyncCycle(baseUrl, token)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        BackofficeLogger.warn("StorefrontSyncOrchestrator", "Background sync tick failed: ${t.message ?: t::class.simpleName}", t)
                    }
                }
                delay(intervalMs)
            }
        }
        val sseTrigger = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        sseWorkerJob = scope.launch {
            for (signal in sseTrigger) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank() && isActive && !isStopped) {
                    try {
                        runSyncCycle(baseUrl, token)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        BackofficeLogger.warn("StorefrontSyncOrchestrator", "SSE-triggered sync cycle failed: ${t.message ?: t::class.simpleName}", t)
                    }
                }
            }
        }
        sseJob = scope.launch {
            while (isActive && !isStopped) {
                val baseUrl = baseUrlProvider()
                val token = tokenProvider()
                if (!baseUrl.isNullOrBlank() && !token.isNullOrBlank() && !isStopped) {
                    try {
                        apiClient.listenToSyncStream(baseUrl, token) {
                            if (!isStopped) {
                                // Immediately notify UI observers (e.g. Dashboard health / checkout pulse)
                                // before the full sync cycle completes.
                                _syncGeneration.update { it + 1L }
                                sseTrigger.trySend(Unit)
                            }
                        }
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        BackofficeLogger.warn("StorefrontSyncOrchestrator", "SSE sync stream disconnected: ${t.message ?: t::class.simpleName}", t)
                    }
                }
                delay(3_000L)
            }
        }
    }

    fun stopSyncLoop() {
        isStopped = true
        syncJob?.cancel()
        syncJob = null
        sseJob?.cancel()
        sseJob = null
        sseWorkerJob?.cancel()
        sseWorkerJob = null
    }

    suspend fun stopSyncLoopAndAwait() {
        isStopped = true
        val job = syncJob
        val sJob = sseJob
        val wJob = sseWorkerJob
        syncJob = null
        sseJob = null
        sseWorkerJob = null
        job?.cancel()
        sJob?.cancel()
        wJob?.cancel()
        job?.join()
        sJob?.join()
        wJob?.join()
    }
}
