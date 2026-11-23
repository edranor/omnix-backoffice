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
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.edranor.omnix.backoffice.storefront.data.toSqlDelightRow
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix

/**
 * In-process [BackofficeEngine] implementation backed by SQLDelight, [WarehouseGateway],
 * [StorefrontApiClient], [StorefrontSyncOrchestrator], and [DatabaseBackupController].
 */
class LocalBackofficeEngine(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator? = null,
    private val backupController: DatabaseBackupController? = null,
    private val json: Json = BackofficeJson.Default,
) : BackofficeEngine {

    private val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        json = json,
    )
    private val orderAggregator = UnifiedOrderAggregator(repository)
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
        return activeOrchestrator.runSyncCycle(baseUrl, token, reconcileCatalog = reconcileCatalog)
    }

    override suspend fun pollSyncUpdates(baseUrl: String, token: String): Result<Int> {
        val activeOrchestrator = orchestrator ?: return Result.success(0)
        return activeOrchestrator.eventProcessor.pollSyncUpdates(baseUrl, token)
    }

    override suspend fun reloadLocalMirrors() {
        orchestrator?.reloadLocalMirrors()
    }

    override suspend fun stopSyncLoopAndAwait() {
        orchestrator?.stopSyncLoopAndAwait()
    }

    override fun startSyncLoop(
        baseUrlProvider: () -> String?,
        tokenProvider: () -> String?,
        intervalMs: Long,
    ) {
        orchestrator?.startSyncLoop(baseUrlProvider, tokenProvider, intervalMs)
    }

    override suspend fun restoreStorefrontFromLocalMaster(
        baseUrl: String,
        token: String,
    ): Result<MasterRestoreSummary> {
        val activeOrchestrator = orchestrator ?: return Result.failure(
            IllegalStateException("StorefrontSyncOrchestrator is not configured."),
        )
        return activeOrchestrator.restoreStorefrontFromLocalMaster(baseUrl, token)
    }

    override suspend fun getStorefrontHealth(baseUrl: String, token: String?): Result<HealthResponse> =
        apiClient.getHealth(baseUrl, token)

    override fun getAllListings(): List<BackofficeListing> =
        repository.getAllListings().map { it.toDomain() }

    override fun getListing(inventoryItemId: String): BackofficeListing? =
        repository.getListing(inventoryItemId)?.toDomain()

    override fun getListingBySku(sku: String): BackofficeListing? =
        repository.getListingBySku(sku)?.toDomain()

    override fun mergeListingsWithCompletedOrderItems(existingListings: List<BackofficeListing>): List<BackofficeListing> =
        orderAggregator.mergeListingsWithCompletedOrderItems(
            existingListings = existingListings.map { it.toSqlDelightRow() },
        ).map { it.toDomain() }

    override fun buildOrderReferenceLookup(): UnifiedOrderAggregator.OrderReferenceLookup =
        orderAggregator.buildOrderReferenceLookup()

    override suspend fun transitionToSold(request: TransitionToSoldRequest): BackofficeListing? =
        lifecycleCoordinator.transitionToSold(request)?.toDomain()

    override suspend fun transitionToReserved(request: TransitionToReservedRequest): BackofficeListing? =
        lifecycleCoordinator.transitionToReserved(request)?.toDomain()

    override suspend fun transitionToActive(request: TransitionToActiveRequest): BackofficeListing? =
        lifecycleCoordinator.transitionToActive(request)?.toDomain()

    override suspend fun transitionToEnded(request: TransitionToEndedRequest): BackofficeListing? =
        lifecycleCoordinator.transitionToEnded(request)?.toDomain()

    override suspend fun isWarehouseAvailable(): Boolean = warehouseGateway.isAvailable()

    override suspend fun getWarehouseDatabaseNames(): List<String> = warehouseGateway.getResolvedDatabaseNames()

    override suspend fun getWarehouseDatabasePath(): String? = warehouseGateway.getResolvedDatabasePath()

    override suspend fun setWarehouseDatabasePath(path: String) = warehouseGateway.setDatabasePath(path)

    override suspend fun getWarehouseItemsForSale(): List<WarehouseItemSummary> = warehouseGateway.getItemsForSale()

    override suspend fun getWarehouseItemById(inventoryItemId: String): WarehouseItemSummary? =
        warehouseGateway.getItemById(inventoryItemId)

    override suspend fun getWarehouseItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> =
        warehouseGateway.getItemsByIds(inventoryItemIds)

    override suspend fun getWarehouseAvailableCountries(): List<String> = warehouseGateway.getAvailableCountries()

    override suspend fun getWarehouseImageBytes(hash: String): ByteArray? = warehouseGateway.getImageBytes(hash)

    override suspend fun addWarehouseProvenanceNote(inventoryItemId: String, note: String, title: String): Boolean =
        warehouseGateway.addProvenanceNote(inventoryItemId, note, title)

    override suspend fun clearWarehouseSystemNotes(inventoryItemId: String?): Int =
        warehouseGateway.clearSystemNotes(inventoryItemId)

    override suspend fun updateWarehouseValidationFixes(inventoryItemId: String, fix: WarehouseValidationFix): Boolean =
        warehouseGateway.applyValidationFixes(fix)

    override suspend fun applyWarehouseValidationFixes(fix: WarehouseValidationFix): Boolean =
        warehouseGateway.applyValidationFixes(fix)

    override suspend fun markWarehouseItemStatus(inventoryItemId: String, status: String) {
        warehouseGateway.markItemStatus(inventoryItemId, status)
    }

    override suspend fun dismissWarehouseItemToOwned(inventoryItemId: String) {
        warehouseGateway.markItemStatus(inventoryItemId, WarehouseItemStatus.OWNED.name)
    }

    override suspend fun isZeroPriceAllowed(): Boolean = lifecycleCoordinator.isZeroPriceAllowed()

    override suspend fun publishWarehouseItem(request: PublishWarehouseItemRequest): ListingPublishOutcome =
        lifecycleCoordinator.publishWarehouseItem(request)

    override fun getRecentSyncEvents(limit: Long): List<BackofficeSyncEvent> =
        repository.getRecentSyncEvents(limit).map { it.toDomain() }

    override fun logSyncEvent(request: LogSyncEventRequest) {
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

    override fun getAllInquiries(): List<BackofficeInquiry> =
        repository.getAllInquiries().map { it.toDomain() }

    override fun getInquiry(inquiryId: String): BackofficeInquiry? =
        repository.getInquiry(inquiryId)?.toDomain()

    override fun updateInquiryStatus(inquiryId: String, status: String, sellerReplyNotes: String?) =
        repository.updateInquiryStatus(inquiryId, status, sellerReplyNotes)

    override fun getAllReservations(): List<BackofficeReservation> =
        repository.getAllReservations().map { it.toDomain() }

    override fun saveReservation(params: SaveReservationParams) =
        repository.saveReservation(params)

    override fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String?,
        notes: String?,
    ) = repository.updateReservationStatus(reservationId, status, completedAt, notes)

    override fun updateReservationDispatch(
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

    override fun extendReservationHold(reservationId: String, holdExpiresAt: String) =
        repository.extendReservationHold(reservationId, holdExpiresAt)

    override fun updateReservationPostage(reservationId: String, postageAmount: Double) =
        repository.updateReservationPostage(reservationId, postageAmount)

    override fun mergeReservationsWithMirrorAndArchive(
        localReservations: List<BackofficeReservation>,
        mirroredOrders: List<StorefrontOrderDto>,
    ): List<BackofficeReservation> = orderAggregator.mergeReservationsWithMirrorAndArchive(
        localReservations = localReservations.map { it.toSqlDelightRow() },
        mirroredOrders = mirroredOrders,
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
    ): Result<Unit> = apiClient.updateOrder(baseUrl, token, request)

    override fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> =
        repository.getAllStorefrontCustomers()

    override fun getAllStorefrontOrders(): List<StorefrontOrderDto> =
        repository.getAllStorefrontOrders()

    override fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>) =
        repository.upsertStorefrontOrders(orders)

    override fun countStorefrontCustomers(): Long = repository.countStorefrontCustomers()

    override fun countStorefrontOrders(): Long = repository.countStorefrontOrders()

    override fun countCmsAssets(): Long = repository.countCmsAssets()

    override fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? =
        repository.getStorefrontConfigSnapshot()

    override fun aggregateStorefrontOrders(
        completedOnly: Boolean,
        requireBuyerEmailForReservations: Boolean,
        includeSoldListings: Boolean,
        includeArchiveFile: Boolean,
        truncateDatesToIsoDay: Boolean,
    ): List<StorefrontOrderDto> = orderAggregator.aggregateStorefrontOrders(
        completedOnly = completedOnly,
        requireBuyerEmailForReservations = requireBuyerEmailForReservations,
        includeSoldListings = includeSoldListings,
        includeArchiveFile = includeArchiveFile,
        truncateDatesToIsoDay = truncateDatesToIsoDay,
    )

    override fun getSetting(key: String): String? = repository.getSetting(key)

    override fun getBooleanSetting(key: String, defaultValue: Boolean): Boolean =
        repository.getBooleanSetting(key, defaultValue)

    override fun setSetting(key: String, value: String) = repository.setSetting(key, value)

    override fun isDaemonPaused(): Boolean = repository.isDaemonPaused()

    override fun isDaemonServiceActive(): Boolean = repository.isDaemonServiceActive()

    override fun currentIsoTimestamp(): String = BackofficeRepository.currentIsoTimestamp()

    override fun loadEmailTemplatesConfig(): EmailTemplatesConfig = repository.loadEmailTemplatesConfig()

    override fun getShippingRateOptions(): List<ShippingRateOption> = repository.getShippingRateOptions()

    override fun loadBackupEncryptionConfig(): BackupEncryptionConfig? = repository.loadBackupEncryptionConfig()

    override fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) =
        repository.saveBackupEncryptionConfig(config)

    override suspend fun computeCurrentBackupHealth(): BackupHealthSummary =
        computeCurrentBackupHealth(repository, backupController)
}
