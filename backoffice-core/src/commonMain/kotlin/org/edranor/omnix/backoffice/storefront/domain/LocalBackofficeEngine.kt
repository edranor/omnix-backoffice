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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.export.ShopDataExporter
import org.edranor.omnix.backoffice.export.ShopExportBytesResult
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.export.ShopExportResult
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupExportPayload
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DaemonBackupConfigInfo
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.warehouse.OmnixDesktopApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest
import org.edranor.omnix.backoffice.plugins.BackofficePluginHook
import org.edranor.omnix.backoffice.plugins.BackofficePluginHookCoordinator
import org.edranor.omnix.backoffice.plugins.BackofficePluginRegistry
import org.edranor.omnix.backoffice.plugins.BackofficePluginResponse
import org.edranor.omnix.backoffice.plugins.LocalPluginExecutionRuntime
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

/**
 * In-process [BackofficeEngine] implementation backed by SQLDelight, [WarehouseGateway],
 * [StorefrontApiClient], [StorefrontSyncOrchestrator], and [DatabaseBackupController].
 */
class LocalBackofficeEngine(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway? = null,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val backupController: DatabaseBackupController? = null,
    private val json: Json = BackofficeJson.Default,
    private val omnixDesktopApiClient: OmnixDesktopApiClient = OmnixDesktopApiClient(),
    private val documentPrinter: DocumentPrinter? = null,
    private val localPluginRuntime: LocalPluginExecutionRuntime? = null,
) : BackofficeEngine, BackofficeCloseable {

    private var previousOrderCreatedListener: ((String, String, Double, String) -> Unit)? = null
    private var installedOrderCreatedListener: ((String, String, Double, String) -> Unit)? = null

    override fun close() {
        orchestrator?.let { activeOrchestrator ->
            if (activeOrchestrator.onOrderCreated === installedOrderCreatedListener) {
                activeOrchestrator.onOrderCreated = previousOrderCreatedListener
            }
        }
        installedOrderCreatedListener = null
        previousOrderCreatedListener = null
        pluginHookCoordinator.close()
        omnixDesktopApiClient.close()
    }

    private val lifecycleCoordinator: ListingLifecycleCoordinator? by lazy {
        warehouseGateway?.let { gateway ->
            ListingLifecycleCoordinator(
                repository = repository,
                warehouseGateway = gateway,
                apiClient = apiClient,
                json = json,
            )
        }
    }
    private val orderAggregator = UnifiedOrderAggregator(repository)
    private val pluginRegistry = BackofficePluginRegistry(
        repository = repository,
        localPluginRuntime = localPluginRuntime,
        json = json,
    )
    internal val pluginHookCoordinator = BackofficePluginHookCoordinator(
        registry = pluginRegistry,
    )

    init {
        orchestrator?.let { activeOrchestrator ->
            val previousListener = activeOrchestrator.onOrderCreated
            val listener: (String, String, Double, String) -> Unit = { orderId, orderNumber, totalAmount, currency ->
                previousListener?.invoke(orderId, orderNumber, totalAmount, currency)
                pluginHookCoordinator.emitOrderCreated(
                    orderId = orderId,
                    orderNumber = orderNumber,
                    totalAmount = totalAmount,
                    currency = currency,
                )
            }
            previousOrderCreatedListener = previousListener
            installedOrderCreatedListener = listener
            activeOrchestrator.onOrderCreated = listener
        }
    }
    private val backupAndVaultDelegate = LocalBackupAndVaultDelegate(
        repository = repository,
        apiClient = apiClient,
        backupController = backupController,
        orchestrator = orchestrator,
        warehouseGateway = warehouseGateway,
        startSyncLoop = { intervalMs -> startSyncLoop(intervalMs) },
    )
    private val fallbackSyncGeneration = MutableStateFlow(0L)
    private val fallbackSyncProgress = MutableStateFlow(SyncProgressState())
    private val fallbackCustomers = MutableStateFlow<List<StorefrontCustomerDto>>(emptyList())

    override val syncGeneration: StateFlow<Long>
        get() = orchestrator?.syncGeneration ?: fallbackSyncGeneration.asStateFlow()

    override val syncProgress: StateFlow<SyncProgressState>
        get() = orchestrator?.syncProgress ?: fallbackSyncProgress.asStateFlow()

    override val customers: StateFlow<List<StorefrontCustomerDto>>
        get() = orchestrator?.customers ?: fallbackCustomers.asStateFlow()

    override suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean,
    ): Result<SyncCycleResult> {
        val activeOrchestrator = orchestrator ?: return Result.failure(
            IllegalStateException("StorefrontSyncOrchestrator is not configured."),
        )
        return activeOrchestrator.runSyncCycle(baseUrl, token, reconcileCatalog = reconcileCatalog).also { res ->
            if (res.isSuccess) {
                val summary = res.getOrThrow()
                pluginHookCoordinator.emitSyncCompleted(
                    eventsProcessed = summary.polledCount,
                    ordersPulled = summary.reconciledCount,
                )
            }
        }
    }

    override suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int> {
        val activeOrchestrator = orchestrator ?: return Result.success(0)
        return activeOrchestrator.eventProcessor.pollSyncUpdates(baseUrl, token)
    }

    override suspend fun reloadLocalMirrors() {
        orchestrator?.reloadLocalMirrors()
    }

    override suspend fun stopSyncLoop() {
        orchestrator?.stopSyncLoop()
    }

    override suspend fun stopSyncLoopAndAwait() {
        orchestrator?.stopSyncLoopAndAwait()
    }

    override suspend fun startSyncLoop(intervalMs: Long) {
        orchestrator?.startSyncLoop(
            baseUrlProvider = { repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL) },
            tokenProvider = { repository.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_TOKEN) },
            intervalMs = intervalMs,
        )
    }

    override suspend fun reconcileCatalog(baseUrl: String, token: String): Result<Int> {
        val activeOrchestrator = orchestrator ?: return Result.failure(
            IllegalStateException("StorefrontSyncOrchestrator is not configured."),
        )
        return activeOrchestrator.catalogSyncService.reconcileCatalog(baseUrl, token)
    }

    override suspend fun pushSyncHeartbeat(
        baseUrl: String,
        token: String,
        syncStatus: String,
        lastSummary: String,
    ) {
        orchestrator?.pushSyncHeartbeat(
            baseUrl = baseUrl,
            token = token,
            syncStatus = syncStatus,
            lastSummary = lastSummary,
        )
    }

    override suspend fun restoreStorefrontFromLocalMaster(
        baseUrl: String,
        token: String,
    ): Result<MasterRestoreSummary> {
        val activeOrchestrator = orchestrator
        if (activeOrchestrator != null) {
            return activeOrchestrator.restoreStorefrontFromLocalMaster(baseUrl, token)
        }
        val gateway = warehouseGateway ?: return Result.failure(
            IllegalStateException("WarehouseGateway is not configured."),
        )
        val transientOrchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = gateway,
        )
        return try {
            transientOrchestrator.restoreStorefrontFromLocalMaster(baseUrl, token)
        } finally {
            transientOrchestrator.close()
        }
    }

    override suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse> =
        apiClient.getHealth(baseUrl, token)

    override suspend fun getAllListings(): List<BackofficeListing> =
        repository.getAllListings().map { it.toDomain() }

    override suspend fun getListing(inventoryItemId: String): BackofficeListing? =
        repository.getListing(inventoryItemId)?.toDomain()

    override suspend fun getListingBySku(sku: String): BackofficeListing? =
        repository.getListingBySku(sku)?.toDomain()

    override suspend fun getMergedListingsWithCompletedOrderItems(): List<BackofficeListing> =
        orderAggregator.mergeListingsWithCompletedOrderItems(
            existingListings = repository.getAllListings(),
        ).map { it.toDomain() }

    override suspend fun buildOrderReferenceLookup(): OrderReferenceLookup =
        orderAggregator.buildOrderReferenceLookup()

    override suspend fun updateListingStatus(
        inventoryItemId: String,
        listingStatus: String,
        askingPrice: Double,
        lastSyncedAt: String,
    ) = repository.updateListingStatus(
        inventoryItemId = inventoryItemId,
        listingStatus = listingStatus,
        askingPrice = askingPrice,
        lastSyncedAt = lastSyncedAt,
    )

    override suspend fun getRemoteListings(
        baseUrl: String,
        token: String,
        status: String?,
    ): Result<List<StorefrontRemoteListing>> =
        apiClient.getListings(baseUrl, token, status = status)

    override suspend fun pushRemoteStatusUpdate(request: PushRemoteStatusUpdateRequest): Result<ListingResponse>? =
        lifecycleCoordinator?.pushRemoteStatusUpdate(request)

    override suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing? =
        lifecycleCoordinator?.transitionToSold(request)?.toDomain()

    override suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing? =
        lifecycleCoordinator?.transitionToReserved(request)?.toDomain()

    override suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing? =
        lifecycleCoordinator?.transitionToActive(request)?.toDomain()

    override suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing? =
        lifecycleCoordinator?.transitionToEnded(request)?.toDomain()

    override suspend fun isWarehouseAvailable(): Boolean = warehouseGateway?.isAvailable() ?: false

    override suspend fun getWarehouseDatabaseNames(): List<String> =
        warehouseGateway?.getResolvedDatabaseNames().orEmpty()

    override suspend fun getWarehouseDatabasePath(): String? = warehouseGateway?.getResolvedDatabasePath()

    override suspend fun setWarehouseDatabasePath(path: String) {
        warehouseGateway?.setDatabasePath(path)
    }

    override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> =
        warehouseGateway?.getItemsForSale().orEmpty()

    override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? =
        warehouseGateway?.getItemById(inventoryItemId)

    override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> =
        warehouseGateway?.getItemsByIds(inventoryItemIds).orEmpty()

    override suspend fun getWarehouseAvailableCountries(): List<String> =
        warehouseGateway?.getAvailableCountries().orEmpty()

    override suspend fun getWarehouseImageBytes(hash: String): ByteArray? =
        warehouseGateway?.getImageBytes(hash)

    override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean =
        warehouseGateway?.addProvenanceNote(inventoryItemId, note, title) ?: false

    override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int =
        warehouseGateway?.clearSystemNotes(inventoryItemId) ?: 0

    override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean =
        warehouseGateway?.applyValidationFixes(fix) ?: false

    override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {
        warehouseGateway?.markItemStatus(inventoryItemId, status)
    }

    override suspend fun updateWarehouseStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
    ) {
        warehouseGateway?.updateStorefrontTracking(
            inventoryItemId = inventoryItemId,
            storefrontListingId = storefrontListingId,
            sku = sku,
            status = status,
            askingPrice = askingPrice,
            showcaseUrl = showcaseUrl,
        )
    }

    override suspend fun clearAllWarehouseStorefrontTracking(): Int =
        warehouseGateway?.clearAllStorefrontTracking() ?: 0

    override suspend fun isZeroPriceAllowed(): Boolean = lifecycleCoordinator?.isZeroPriceAllowed() ?: false

    override suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome =
        lifecycleCoordinator?.publishWarehouseItem(request)
            ?: ListingPublishOutcome.RemoteRejected("WarehouseGateway is not configured.", isConnectivityFailure = false)

    override suspend fun openItemInOmnix(
        inventoryItemId: String?,
        referenceItemId: String?,
        sku: String?,
        edit: Boolean,
    ): Result<OpenInOmnixResult> {
        val configuredPort = repository
            .getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT)
            ?.trim()
            ?.toIntOrNull()
            ?.takeIf { it in 1024..65535 }
        val resolvedPort = configuredPort
            ?: warehouseGateway?.getOmnixDesktopApiPort()
            ?: OmnixDesktopApiClient.DEFAULT_PORT
        return omnixDesktopApiClient.openItem(
            port = resolvedPort,
            inventoryItemId = inventoryItemId,
            referenceItemId = referenceItemId,
            sku = sku,
            edit = edit,
        )
    }

    override suspend fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> =
        repository.getRecentSyncEvents(limit).map { it.toDomain() }

    override suspend fun logSyncEvent(request: LogSyncEventRequest) {
        repository.logSyncEvent(
            eventId = request.eventId,
            timestamp = request.timestamp,
            eventType = request.eventType,
            inventoryItemId = request.inventoryItemId,
            channel = request.channel,
            summary = request.summary,
            rawPayloadJson = request.rawPayloadJson,
        )
    }

    override suspend fun getAllInquiries(): List<BackofficeInquiry> =
        repository.getAllInquiries().map { it.toDomain() }

    override suspend fun getInquiry(inquiryId: String): BackofficeInquiry? =
        repository.getInquiry(inquiryId)?.toDomain()

    override suspend fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) =
        repository.updateInquiryStatus(inquiryId, status, sellerReplyNotes)

    override suspend fun getAllReservations(): List<BackofficeReservation> =
        repository.getAllReservations().map { it.toDomain() }

    override suspend fun getReservationForInventoryItem(inventoryItemId: String): BackofficeReservation? =
        repository.getReservationForInventoryItem(inventoryItemId)?.toDomain()

    override suspend fun saveReservation(params: SaveReservationParams) {
        val isNewReservation = repository.getReservation(params.reservationId) == null
        repository.saveReservation(params)
        if (isNewReservation) {
            pluginHookCoordinator.emitOrderCreated(
                orderId = params.reservationId,
                orderNumber = params.paymentReference?.takeIf { it.isNotBlank() } ?: params.reservationId,
                totalAmount = params.agreedPrice + params.postageAmount,
                currency = params.currency,
            )
        }
    }

    override suspend fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String?,
        notes: String?,
    ) = repository.updateReservationStatus(reservationId, status, completedAt, notes)

    override suspend fun updateReservationDispatch(
        reservationId: String,
        status: String,
        completedAt: String?,
        dispatchedAt: String?,
        trackingNumber: String?,
        trackingCarrier: String?,
        notes: String?,
    ) = repository.updateReservationDispatch(
        reservationId = reservationId,
        status = status,
        completedAt = completedAt,
        dispatchedAt = dispatchedAt,
        trackingNumber = trackingNumber,
        trackingCarrier = trackingCarrier,
        notes = notes,
    )

    override suspend fun extendReservationHold(reservationId: String, holdExpiresAt: String) =
        repository.extendReservationHold(reservationId, holdExpiresAt)

    override suspend fun updateReservationPostage(reservationId: String, postageAmount: Double) =
        repository.updateReservationPostage(reservationId, postageAmount)

    override suspend fun getMergedReservationsWithMirrorAndArchive(): List<BackofficeReservation> =
        orderAggregator.mergeReservationsWithMirrorAndArchive(
            localReservations = repository.getAllReservations(),
            mirroredOrders = repository.getAllStorefrontOrders(),
        ).map { it.toDomain() }

    override suspend fun getStorefrontConfig(baseUrl: String, token: String): Result<StorefrontConfigPayload> =
        apiClient.getStorefrontConfig(baseUrl, token)

    override suspend fun refreshRemoteOrders(baseUrl: String, token: String): Result<List<StorefrontOrderDto>> {
        val activeOrchestrator = orchestrator
        if (activeOrchestrator != null) {
            return activeOrchestrator.masterMirrorService.refreshOrders(baseUrl, token)
        }
        return apiClient.getOrders(baseUrl, token).also { res ->
            if (res.isSuccess) {
                repository.upsertStorefrontOrders(res.getOrThrow())
            }
        }
    }

    override suspend fun updateRemoteOrder(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontOrderRequest,
    ): Result<Unit> = apiClient.updateOrder(baseUrl, token, request).also { res ->
        val orderId = request.orderId?.takeIf { it.isNotBlank() }
        if (res.isSuccess && orderId != null) {
            val normalizedStatus = request.status?.trim()?.uppercase()
            when {
                normalizedStatus == "DISPATCHED" || normalizedStatus == "SHIPPED" ->
                    pluginHookCoordinator.emitOrderDispatched(
                        orderId = orderId,
                        trackingNumber = request.trackingNumber,
                    )
                ReservationStatus.fromRaw(request.status) == ReservationStatus.PAID_SOLD ->
                    pluginHookCoordinator.emitOrderPaid(orderId = orderId)
            }
        }
    }

    override suspend fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> =
        repository.getAllStorefrontCustomers()

    override suspend fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>) =
        repository.upsertStorefrontCustomers(customers)

    override suspend fun refreshRemoteCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> {
        val activeOrchestrator = orchestrator
        if (activeOrchestrator != null) {
            return activeOrchestrator.masterMirrorService.refreshCustomers(baseUrl, token)
        }
        return apiClient.getCustomers(baseUrl, token).also { res ->
            if (res.isSuccess) {
                repository.upsertStorefrontCustomers(res.getOrThrow())
            }
        }
    }

    override suspend fun updateRemoteCustomer(
        baseUrl: String,
        token: String,
        request: UpdateStorefrontCustomerRequest,
    ): Result<Unit> = apiClient.updateCustomer(baseUrl, token, request)

    override suspend fun importOcfArchiveToLocalMirror(
        rawJson: String,
    ): LocalMirrorImportSummary {
        val existingListingsBySku = repository.getAllListings().associateBy { it.sku }
        val summary = OcfArchiveParser.applyToLocalMirror(
            rawJson = rawJson,
            warehouseGateway = warehouseGateway,
            existingListingsBySku = existingListingsBySku,
            existingConfig = repository.getStorefrontConfigSnapshot(),
            upsertCustomers = { repository.upsertStorefrontCustomers(it) },
            upsertOrders = { repository.upsertStorefrontOrders(it) },
            saveConfig = { repository.saveStorefrontConfigSnapshot(it) },
        )
        orchestrator?.reloadLocalMirrors()
        return summary
    }

    override suspend fun importOcfArchiveRemote(
        baseUrl: String,
        token: String,
        rawJson: String,
    ): Result<OcfMigrationResponse> = apiClient.importOcfArchive(baseUrl, token, rawJson)

    override suspend fun getAllStorefrontOrders(): List<StorefrontOrderDto> =
        repository.getAllStorefrontOrders()

    override suspend fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) =
        repository.upsertStorefrontOrders(orders)

    override suspend fun countStorefrontCustomers(): Long = repository.countStorefrontCustomers()

    override suspend fun countStorefrontOrders(): Long = repository.countStorefrontOrders()

    override suspend fun countCmsAssets(): Long = repository.countCmsAssets()

    override suspend fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? =
        repository.getStorefrontConfigSnapshot()

    override suspend fun aggregateStorefrontOrders(
        mirroredOrders: List<StorefrontOrderDto>?,
        completedOnly: Boolean,
        requireBuyerEmailForReservations: Boolean,
        includeSoldListings: Boolean,
        includeArchiveFile: Boolean,
        truncateDatesToIsoDay: Boolean,
        baseUrl: String,
    ): List<StorefrontOrderDto> = orderAggregator.aggregateStorefrontOrders(
        mirroredOrders = mirroredOrders ?: repository.getAllStorefrontOrders(),
        completedOnly = completedOnly,
        requireBuyerEmailForReservations = requireBuyerEmailForReservations,
        includeSoldListings = includeSoldListings,
        includeArchiveFile = includeArchiveFile,
        truncateDatesToIsoDay = truncateDatesToIsoDay,
        baseUrl = baseUrl,
    )

    override suspend fun getSetting(key: String): String? = repository.getSetting(key)

    override suspend fun getStringSetting(key: String, defaultValue: String): String =
        repository.getStringSetting(key, defaultValue)

    override suspend fun getIntSetting(key: String, defaultValue: Int): Int =
        repository.getIntSetting(key, defaultValue)

    override suspend fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean =
        repository.getBooleanSetting(key, defaultValue)

    override suspend fun setSetting(key: String, value: String) = repository.setSetting(key, value)

    override suspend fun saveSettingsBatch(entries: Map<String, String>) {
        repository.transaction {
            entries.forEach { (key, value) -> repository.setSetting(key, value) }
        }
    }

    override suspend fun isDaemonPaused(): Boolean = repository.isDaemonPaused()

    override suspend fun isDaemonServiceActive(): Boolean = repository.isDaemonServiceActive()

    override fun currentIsoTimestamp(): String = BackofficeRepository.currentIsoTimestamp()

    override suspend fun getMinimumBundleValue(): Double = repository.getMinimumBundleValue()

    override suspend fun setMinimumBundleValue(value: Double) = repository.setMinimumBundleValue(value)

    override suspend fun loadEmailTemplatesConfig(): EmailTemplatesConfig = repository.loadEmailTemplatesConfig()

    override suspend fun saveEmailTemplatesConfig(config: EmailTemplatesConfig) =
        repository.saveEmailTemplatesConfig(config)

    override suspend fun getShippingRateOptions(): List<ShippingRateOption> = repository.getShippingRateOptions()

    override suspend fun setShippingRateOptions(options: List<ShippingRateOption>) =
        repository.setShippingRateOptions(options)

    override suspend fun hasStorefrontConfigSnapshot(): Boolean = repository.hasStorefrontConfigSnapshot()

    override suspend fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) =
        repository.saveStorefrontConfigSnapshot(payload)

    override suspend fun isStorefrontConfigDirty(): Boolean = repository.isStorefrontConfigDirty()

    override suspend fun setStorefrontConfigDirty(dirty: Boolean) = repository.setStorefrontConfigDirty(dirty)

    override suspend fun updateStorefrontConfig(
        baseUrl: String,
        token: String,
        payload: StorefrontConfigPayload,
    ): Result<StorefrontConfigPayload> = apiClient.updateStorefrontConfig(baseUrl, token, payload)

    override suspend fun sendTestEmail(baseUrl: String, token: String, recipient: String): Result<String> =
        apiClient.sendTestEmail(baseUrl, token, recipient)

    override suspend fun getCmsAssetBytes(hash: String): ByteArray? = repository.getCmsAssetBytes(hash)

    override suspend fun saveCmsAsset(hash: String, contentType: String, data: ByteArray) =
        repository.saveCmsAsset(hash = hash, contentType = contentType, data = data)

    override suspend fun fetchRemoteImageBytes(baseUrl: String, pathOrUrl: String): Result<ByteArray> =
        apiClient.fetchImageBytes(baseUrl, pathOrUrl)

    override suspend fun uploadRemoteImage(
        baseUrl: String,
        token: String,
        hash: String,
        bytes: ByteArray,
        mimeType: String,
    ): Result<Unit> = apiClient.uploadImage(baseUrl, token, hash, bytes, mimeType)

    override suspend fun getPluginsSnapshot(): List<PluginStateDto> = repository.getPluginsSnapshot()

    override suspend fun savePluginsSnapshot(plugins: List<PluginStateDto>) = repository.savePluginsSnapshot(plugins)

    override suspend fun getRemotePlugins(baseUrl: String, token: String): Result<List<PluginStateDto>> =
        apiClient.getPlugins(baseUrl, token)

    override suspend fun updateRemotePlugin(
        baseUrl: String,
        token: String,
        request: UpdatePluginRequest,
    ): Result<PluginStateDto> = apiClient.updatePlugin(baseUrl, token, request)

    override suspend fun getRemoteVaultStatus(baseUrl: String, token: String): Result<VaultSnapshotStatusDto> =
        apiClient.getVaultStatus(baseUrl, token)

    override suspend fun uploadVaultBackup(
        baseUrl: String,
        token: String,
        encryptedBytes: ByteArray,
        sha256Hex: String,
        keyFingerprint: String,
    ): Result<VaultUploadResponseDto> = apiClient.uploadVaultBackup(
        baseUrl = baseUrl,
        token = token,
        encryptedBytes = encryptedBytes,
        sha256Hex = sha256Hex,
        keyFingerprint = keyFingerprint,
    )

    override suspend fun downloadLatestVaultBackup(baseUrl: String, token: String): Result<ByteArray> =
        apiClient.downloadLatestVaultBackup(baseUrl, token)

    override suspend fun getApiKeysStatus(
        baseUrl: String,
        token: String,
        ensurePulseKey: Boolean,
    ): Result<ApiKeysStatusResponse> = apiClient.getApiKeysStatus(baseUrl, token, ensurePulseKey)

    override suspend fun rotateApiKey(
        baseUrl: String,
        token: String,
        target: String,
        newKey: String?,
        graceSeconds: Int?,
    ): Result<RotateApiKeyResponse> = apiClient.rotateApiKey(baseUrl, token, target, newKey, graceSeconds)

    override suspend fun purgeAllRemoteListings(
        baseUrl: String,
        token: String,
        purge: Boolean,
        purgeOrders: Boolean,
        purgeCustomers: Boolean,
    ): Result<PurgeListingsResponse> = apiClient.purgeAllListings(
        baseUrl = baseUrl,
        token = token,
        purge = purge,
        purgeOrders = purgeOrders,
        purgeCustomers = purgeCustomers,
    )

    override suspend fun clearAllStorefrontRecords() {
        repository.clearAllStorefrontRecords()
        UnifiedOrderAggregator.clearArchiveCache()
        orchestrator?.reloadLocalMirrors()
    }

    override suspend fun exportShopData(options: ShopExportOptions): ShopExportResult {
        val gateway = warehouseGateway
            ?: throw IllegalStateException("WarehouseGateway is not configured.")
        val exporter = ShopDataExporter(repository = repository, warehouseGateway = gateway)
        return exporter.export(options)
    }

    override suspend fun loadBackupEncryptionConfig(): BackupEncryptionConfig? =
        repository.loadBackupEncryptionConfig()

    override suspend fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) {
        repository.saveBackupEncryptionConfig(config)
        backupController?.setEncryptionConfig(config)
    }

    override suspend fun setEncryptLocalSnapshots(enabled: Boolean) {
        repository.setEncryptLocalSnapshots(enabled)
        repository.loadBackupEncryptionConfig()?.let { cfg ->
            backupController?.setEncryptionConfig(cfg.copy(encryptLocalSnapshots = enabled))
        }
    }

    override suspend fun isBackupIncludeWarehouseEnabled(): Boolean =
        repository.isBackupIncludeWarehouseEnabled()

    override suspend fun setBackupIncludeWarehouseEnabled(enabled: Boolean) =
        repository.setBackupIncludeWarehouseEnabled(enabled)

    override suspend fun isStorefrontVaultEnabled(): Boolean = repository.isStorefrontVaultEnabled()

    override suspend fun setStorefrontVaultEnabled(enabled: Boolean) =
        repository.setStorefrontVaultEnabled(enabled)

    override suspend fun getVaultLastUploadedEpochMs(): Long? = repository.getVaultLastUploadedEpochMs()

    override suspend fun recordVaultLastUploadedEpochMs(epochMs: Long) =
        repository.recordVaultLastUploadedEpochMs(epochMs)

    override suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long) =
        repository.recordExternalEncryptedBackupEpochMs(epochMs)

    override suspend fun computeCurrentBackupHealth(): BackupHealthSummary? =
        computeCurrentBackupHealthOrNull(repository, backupController)

    override suspend fun computeDetailedBackupHealth(): BackupHealthSummary =
        computeCurrentBackupHealth(repository, backupController)

    override suspend fun getDaemonBackupConfigInfo(): DaemonBackupConfigInfo =
        backupAndVaultDelegate.getDaemonBackupConfigInfo()

    override suspend fun setDaemonAutoBackupDirectory(directoryPath: String?): Result<DaemonBackupConfigInfo> =
        backupAndVaultDelegate.setDaemonAutoBackupDirectory(directoryPath)

    override suspend fun listDaemonBackups(): List<BackupFileInfo> =
        backupAndVaultDelegate.listDaemonBackups()

    override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> =
        backupAndVaultDelegate.createSafetySnapshot(prefix).also { res ->
            if (res.isSuccess) {
                val info = res.getOrThrow()
                pluginHookCoordinator.emitBackupCompleted(
                    fileName = info.fileName,
                    sizeBytes = info.sizeBytes,
                    isEncrypted = info.isEncrypted,
                )
            }
        }

    override suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo?> =
        backupAndVaultDelegate.ensureScheduledAutoBackup(intervalHours, maxRetained, includeWarehouseDatabases).also { res ->
            if (res.isSuccess) {
                res.getOrThrow()?.let { info ->
                    pluginHookCoordinator.emitBackupCompleted(
                        fileName = info.fileName,
                        sizeBytes = info.sizeBytes,
                        isEncrypted = info.isEncrypted,
                    )
                }
            }
        }

    override suspend fun exportBackupBytes(
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupExportPayload> =
        backupAndVaultDelegate.exportBackupBytes(encrypt, includeWarehouseDatabases)

    override suspend fun validateDaemonBackup(backupPath: String): Result<BackupValidationResult> =
        backupAndVaultDelegate.validateDaemonBackup(backupPath)

    override suspend fun restoreFromDaemonBackup(
        backupPath: String,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> = backupAndVaultDelegate.restoreFromDaemonBackup(
        backupPath = backupPath,
        passphrase = passphrase,
        restoreWarehouseDatabases = restoreWarehouseDatabases,
        warehouseRestoreTargetDir = warehouseRestoreTargetDir,
    )

    override suspend fun validateBackupBytes(
        fileName: String,
        bytes: ByteArray,
    ): Result<BackupValidationResult> =
        backupAndVaultDelegate.validateBackupBytes(fileName, bytes)

    override suspend fun restoreFromBackupBytes(
        fileName: String,
        bytes: ByteArray,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> = backupAndVaultDelegate.restoreFromBackupBytes(
        fileName = fileName,
        bytes = bytes,
        passphrase = passphrase,
        restoreWarehouseDatabases = restoreWarehouseDatabases,
        warehouseRestoreTargetDir = warehouseRestoreTargetDir,
    )

    override suspend fun uploadBackupToStorefrontVault(
        baseUrl: String,
        token: String,
    ): Result<VaultUploadExecutionResult> =
        backupAndVaultDelegate.uploadBackupToStorefrontVault(baseUrl, token)

    override suspend fun restoreFromStorefrontVault(
        baseUrl: String,
        token: String,
        passphrase: String,
    ): Result<BackupValidationResult> =
        backupAndVaultDelegate.restoreFromStorefrontVault(baseUrl, token, passphrase)

    override suspend fun exportShopDataZipBytes(includeImages: Boolean): Result<ShopExportBytesResult> =
        backupAndVaultDelegate.exportShopDataZipBytes(includeImages)

    // --- PrintingPort ---
    private inline fun renderWithBackend(
        operation: String,
        render: (DocumentPrinter) -> ByteArray?,
    ): Result<ByteArray> {
        val backend = documentPrinter
            ?: return Result.failure(IllegalStateException("PDF renderer is not configured on this BackOffice host."))
        return try {
            val bytes = render(backend)
            if (bytes != null && bytes.isNotEmpty()) {
                Result.success(bytes)
            } else {
                Result.failure(IllegalStateException("$operation produced an empty PDF payload."))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        renderWithBackend("renderOrderSlipPdfBytes") { it.renderOrderSlipPdfBytes(orderData) }

    override suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        renderWithBackend("renderShippingLabelPdfBytes") { it.renderShippingLabelPdfBytes(orderData) }

    override suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        renderWithBackend("renderPickingListPdfBytes") { it.renderPickingListPdfBytes(orderData) }

    override suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): Result<ByteArray> {
        if (orders.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cannot render batch picking list for an empty order list."))
        }
        return renderWithBackend("renderBatchPickingListPdfBytes") { it.renderBatchPickingListPdfBytes(orders) }
    }

    override suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): Result<ByteArray> =
        renderWithBackend("renderInvoicePdfBytes") { it.renderInvoicePdfBytes(orderData) }

    override suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): Result<ByteArray> =
        renderWithBackend("renderRecoverySheetPdfBytes") { it.renderRecoverySheetPdfBytes(data) }

    override suspend fun renderTestPagePdfBytes(
        printerName: String?,
        labelMode: Boolean,
    ): Result<ByteArray> =
        renderWithBackend("renderTestPagePdfBytes") { it.renderTestPagePdfBytes(printerName, labelMode) }

    override suspend fun getDaemonPrinters(): List<String> =
        documentPrinter?.getAvailablePrinters()?.filter { it.isNotBlank() }?.distinct() ?: emptyList()

    override suspend fun printPdfOnDaemon(
        pdfBytes: ByteArray,
        printerName: String?,
        jobName: String,
    ): Result<Boolean> {
        if (pdfBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("PDF payload is empty."))
        }
        val backend = documentPrinter
            ?: return Result.failure(IllegalStateException("Host print spooling is not configured on this BackOffice host."))
        return try {
            Result.success(backend.spoolPdfBytes(pdfBytes, printerName, jobName))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getBackofficePlugins(): List<BackofficePluginDescriptor> =
        pluginRegistry.getPlugins()

    override suspend fun saveBackofficePluginConfig(
        update: BackofficePluginConfigUpdate,
    ): Result<BackofficePluginDescriptor> =
        pluginRegistry.savePluginConfig(update)

    override suspend fun registerCustomBackofficePlugin(
        descriptor: BackofficePluginDescriptor,
    ): Result<BackofficePluginDescriptor> =
        pluginRegistry.registerCustomPlugin(descriptor)

    override suspend fun removeCustomBackofficePlugin(pluginId: String): Result<Unit> =
        pluginRegistry.removeCustomPlugin(pluginId)

    override suspend fun executeBackofficePlugin(
        request: BackofficePluginExecutionRequest,
    ): Result<BackofficePluginResponse> =
        pluginRegistry.executePlugin(request).also { res ->
            if (request.hook == BackofficePluginHook.REPORT_EXPORTER && res.isSuccess) {
                val response = res.getOrThrow()
                pluginHookCoordinator.emitReportCompleted(
                    pluginId = request.pluginId,
                    suggestedFileName = response.suggestedFileName,
                    success = response.success,
                )
            }
        }
}
