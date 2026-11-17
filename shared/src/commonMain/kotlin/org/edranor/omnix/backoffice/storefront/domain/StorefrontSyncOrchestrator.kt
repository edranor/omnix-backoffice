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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseTrackingUpdate
import org.edranor.omnix.backoffice.warehouse.validationIssues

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
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + kotlinx.coroutines.SupervisorJob()),
    private val backupController: DatabaseBackupController? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private var syncJob: Job? = null
    private var sseJob: Job? = null
    private var sseWorkerJob: Job? = null
    private var currentLoopIntervalSeconds: Int = 15
    private var lastAutoBackupCheckMark: kotlin.time.TimeMark? = null
    private val syncMutex = Mutex()
    @Volatile
    private var isStopped: Boolean = false
    @Volatile
    private var hasReconciledThisSession: Boolean = false
    var onNotification: ((StorefrontNotification) -> Unit)? = null
    private var lastPulseCheckTime = kotlin.time.TimeSource.Monotonic.markNow()
    private var hasDoneFirstPulseCheck = false
    private var lastEmailErrorAlertCount = 0
    private var lastMissingImagesAlerted = 0
    private var lastDriftSummaryAlerted: String? = null
    private val _syncGeneration = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val syncGeneration: kotlinx.coroutines.flow.StateFlow<Long> = _syncGeneration
    private val _syncProgress = kotlinx.coroutines.flow.MutableStateFlow(SyncProgressState())
    val syncProgress: kotlinx.coroutines.flow.StateFlow<SyncProgressState> = _syncProgress
    private val _customers = kotlinx.coroutines.flow.MutableStateFlow<List<StorefrontCustomerDto>>(emptyList())
    val customers: kotlinx.coroutines.flow.StateFlow<List<StorefrontCustomerDto>> = _customers
    private val _orders = kotlinx.coroutines.flow.MutableStateFlow<List<StorefrontOrderDto>>(emptyList())
    val orders: kotlinx.coroutines.flow.StateFlow<List<StorefrontOrderDto>> = _orders

    init {
        try {
            _customers.value = repository.getAllStorefrontCustomers()
            _orders.value = repository.getAllStorefrontOrders()
        } catch (_: Exception) {
        }
    }

    fun reloadLocalMirrors() {
        _customers.value = repository.getAllStorefrontCustomers()
        _orders.value = repository.getAllStorefrontOrders()
        _syncGeneration.value += 1L
    }

    private fun updateProgress(
        phase: String,
        detail: String = "",
        currentItem: Int = 0,
        totalItems: Int = 0,
    ) {
        _syncProgress.value = _syncProgress.value.copy(
            isSyncing = true,
            phase = phase,
            detail = detail,
            currentItem = currentItem,
            totalItems = totalItems,
            isError = false,
        )
    }

    suspend fun refreshCustomers(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontCustomerDto>> {
        val res = apiClient.getCustomers(baseUrl, token)
        if (res.isSuccess) {
            val remote = res.getOrThrow()
            repository.upsertStorefrontCustomers(remote)
            val merged = repository.getAllStorefrontCustomers()
            val remoteIds = remote.map { it.id }.toSet()
            val remoteEmails = remote
                .mapNotNull { it.email.trim().lowercase().takeIf(String::isNotEmpty) }
                .toSet()
            val missingOnRemote = merged.filter { local ->
                local.email.isNotBlank() &&
                    local.id !in remoteIds &&
                    local.email.trim().lowercase() !in remoteEmails
            }
            if (missingOnRemote.isNotEmpty()) {
                try {
                    apiClient.restoreCustomers(baseUrl, token, missingOnRemote)
                } catch (_: Exception) {
                }
            }
            _customers.value = merged
            return Result.success(merged)
        }
        return res
    }

    suspend fun refreshOrders(
        baseUrl: String,
        token: String,
    ): Result<List<StorefrontOrderDto>> {
        val res = apiClient.getOrders(baseUrl, token)
        if (res.isSuccess) {
            val remote = res.getOrThrow()
            repository.upsertStorefrontOrders(remote)
            val merged = repository.getAllStorefrontOrders()
            val remoteIds = remote.map { it.id }.toSet()
            val remoteOrderNumbers = remote
                .mapNotNull { it.orderNumber.trim().takeIf(String::isNotEmpty) }
                .toSet()
            val missingOnRemote = merged.filter { local ->
                !local.status.equals("CHECKOUT_LOCK", ignoreCase = true) &&
                    local.id !in remoteIds &&
                    (local.orderNumber.isBlank() || local.orderNumber.trim() !in remoteOrderNumbers)
            }
            if (missingOnRemote.isNotEmpty()) {
                try {
                    apiClient.restoreOrders(baseUrl, token, missingOnRemote)
                } catch (_: Exception) {
                }
            }
            _orders.value = merged
            return Result.success(merged)
        }
        return res
    }

    internal fun extractCmsImageHashes(payload: StorefrontConfigPayload): Set<String> {
        val hashes = linkedSetOf<String>()
        fun addNormalized(raw: String?) {
            val cleaned = raw?.trim()
                ?.removePrefix("/api/v1/images/")
                ?.substringBefore("?")
                ?.trim()
                ?: return
            if (cleaned.isNotBlank() && !cleaned.contains('/')) {
                hashes.add(cleaned)
            }
        }
        addNormalized(payload.branding.logoImageHash)
        addNormalized(payload.branding.heroBannerImageHash)
        val regex = Regex("/api/v1/images/([A-Za-z0-9_-]{16,128})")
        listOf(
            payload.aboutPage.bodyMarkdown,
            payload.termsPage.termsMarkdown,
            payload.termsPage.shippingAndReturnsMarkdown,
            payload.contactPage.bodyMarkdown,
        ).forEach { md ->
            regex.findAll(md).forEach { m ->
                addNormalized(m.groupValues[1])
            }
        }
        return hashes
    }

    suspend fun pullStorefrontConfigIfNeeded(
        baseUrl: String,
        token: String,
    ) {
        if (repository.isStorefrontConfigDirty()) {
            val localCfg = repository.getStorefrontConfigSnapshot()
            if (localCfg != null) {
                val pushRes = apiClient.updateStorefrontConfig(baseUrl, token, localCfg)
                if (pushRes.isSuccess) {
                    repository.setStorefrontConfigDirty(false)
                }
            }
        } else {
            val cfgRes = apiClient.getStorefrontConfig(baseUrl, token)
            if (cfgRes.isSuccess) {
                val remoteCfg = cfgRes.getOrThrow()
                val existing = repository.getStorefrontConfigSnapshot()
                val isRemoteFactoryDefault = remoteCfg.branding.storeName == "Omnix Storefront" &&
                    remoteCfg.aboutPage.bodyMarkdown.isBlank() &&
                    remoteCfg.termsPage.termsMarkdown.isBlank()
                val isLocalCustomized = existing != null && (
                    existing.branding.storeName != "Omnix Storefront" ||
                        existing.aboutPage.bodyMarkdown.isNotBlank() ||
                        existing.termsPage.termsMarkdown.isNotBlank()
                    )
                val activeCfg = if (isRemoteFactoryDefault && isLocalCustomized) {
                    existing!!
                } else {
                    repository.saveStorefrontConfigSnapshot(remoteCfg)
                    remoteCfg
                }
                for (hash in extractCmsImageHashes(activeCfg)) {
                    if (repository.getCmsAssetBytes(hash) == null) {
                        val bytes = apiClient.fetchImageBytes(baseUrl, hash).getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            repository.saveCmsAsset(hash = hash, data = bytes)
                        }
                    }
                }
            }
        }

        val pluginsRes = apiClient.getPlugins(baseUrl, token)
        if (pluginsRes.isSuccess) {
            val plugins = pluginsRes.getOrThrow()
            if (repository.getPluginsSnapshot().isEmpty() || plugins.any { it.isEnabled || it.config != null }) {
                repository.savePluginsSnapshot(plugins)
            }
        }
    }

    suspend fun restoreStorefrontFromLocalMaster(
        baseUrl: String,
        token: String,
    ): Result<MasterRestoreSummary> {
        val rawUrl = baseUrl.trim().removeSuffix("/")
        val cleanUrl = apiClient.resolveBaseUrl(rawUrl)
        val healthRes = apiClient.getHealth(cleanUrl, token)
        if (healthRes.isFailure) {
            return Result.failure(
                healthRes.exceptionOrNull()
                    ?: IllegalStateException("Storefront unreachable at $cleanUrl"),
            )
        }

        val warnings = mutableListOf<String>()

        // 1. Upload missing CMS binary assets
        var cmsAssetsUploaded = 0
        val assets = repository.listCmsAssets()
        if (assets.isNotEmpty()) {
            val hashes = assets.map { it.hash }
            val missingHashes = apiClient.checkImages(cleanUrl, token, hashes).getOrDefault(hashes).toSet()
            for (asset in assets) {
                if (asset.hash in missingHashes) {
                    val upRes = apiClient.uploadImage(
                        baseUrl = cleanUrl,
                        token = token,
                        hash = asset.hash,
                        bytes = asset.data_,
                        mimeType = asset.content_type,
                    )
                    if (upRes.isSuccess) {
                        cmsAssetsUploaded++
                    } else {
                        warnings.add("CMS image ${asset.hash.take(12)} upload failed: ${upRes.exceptionOrNull()?.message}")
                    }
                }
            }
        }

        // 2. Restore Storefront CMS configuration & branding
        var configRestored = false
        val savedCfg = repository.getStorefrontConfigSnapshot()
        if (savedCfg != null) {
            val cfgRes = apiClient.updateStorefrontConfig(cleanUrl, token, savedCfg)
            if (cfgRes.isSuccess) {
                configRestored = true
                repository.setStorefrontConfigDirty(false)
            } else {
                warnings.add("Storefront config push failed: ${cfgRes.exceptionOrNull()?.message}")
            }
        }

        // 3. Restore shipping & tax plugin states
        var pluginsRestored = 0
        val savedPlugins = repository.getPluginsSnapshot()
        for (plugin in savedPlugins) {
            val pRes = apiClient.updatePlugin(
                baseUrl = cleanUrl,
                token = token,
                request = UpdatePluginRequest(
                    pluginId = plugin.pluginId,
                    isEnabled = plugin.isEnabled,
                    isDefault = plugin.isDefault,
                    config = plugin.config,
                ),
            )
            if (pRes.isSuccess) {
                pluginsRestored++
            } else {
                warnings.add("Plugin '${plugin.pluginId}' restore failed: ${pRes.exceptionOrNull()?.message}")
            }
        }

        // 4. Push local active/reserved/queued catalog listings + warehouse images
        val warehouseItems = if (warehouseGateway.isAvailable()) {
            try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
        } else emptyList()
        val recRes = reconcileCatalog(cleanUrl, token, warehouseItems)
        var listingsPushed = recRes.getOrDefault(0)
        if (recRes.isFailure) {
            warnings.add("Catalog restore warning: ${recRes.exceptionOrNull()?.message}")
        }
        val stagedRes = publishStagedWarehouseItems(cleanUrl, token, warehouseItems)
        listingsPushed += stagedRes.getOrDefault(0)

        // 5. Restore customer accounts, password hashes & delivery addresses
        var customersRestored = 0
        var addressesRestored = 0
        val localCustomers = repository.getAllStorefrontCustomers()
        if (localCustomers.isNotEmpty()) {
            val custRes = apiClient.restoreCustomers(cleanUrl, token, localCustomers)
            if (custRes.isSuccess) {
                val r = custRes.getOrThrow()
                customersRestored = r.upsertedCount
                addressesRestored = r.addressCount
            } else {
                warnings.add("Customers restore failed: ${custRes.exceptionOrNull()?.message}")
            }
        }

        // 6. Restore order history & line items
        var ordersRestored = 0
        val localOrders = repository.getAllStorefrontOrders()
        if (localOrders.isNotEmpty()) {
            val ordRes = apiClient.restoreOrders(cleanUrl, token, localOrders)
            if (ordRes.isSuccess) {
                ordersRestored = ordRes.getOrThrow().upsertedCount
            } else {
                warnings.add("Orders restore failed: ${ordRes.exceptionOrNull()?.message}")
            }
        }

        _syncGeneration.value += 1L
        pushSyncHeartbeat(
            baseUrl = cleanUrl,
            token = token,
            syncStatus = if (warnings.isEmpty()) "ok" else "error",
            lastSummary = "Rebuilt storefront from BackOffice master ($listingsPushed listings, $customersRestored customers, $ordersRestored orders)",
            lastError = warnings.firstOrNull(),
        )
        return Result.success(
            MasterRestoreSummary(
                configRestored = configRestored,
                pluginsRestored = pluginsRestored,
                cmsAssetsUploaded = cmsAssetsUploaded,
                listingsQueued = listingsPushed,
                customersRestored = customersRestored,
                addressesRestored = addressesRestored,
                ordersRestored = ordersRestored,
                warnings = warnings,
            ),
        )
    }

    suspend fun drainHoldingQueue(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        val result = apiClient.getListings(baseUrl, token, status = "QUEUED")
        val queuedListings = result.getOrElse { return Result.failure(it) }

        var activatedCount = 0
        for (remote in queuedListings) {
            val inventoryItemId = remote.inventoryItemId ?: continue
            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = remote.item?.categoryCode,
                categoryName = null,
            )

            // 1. Resolve or generate immutable item SKU
            val existingListing = repository.getListing(inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existingListing?.sku ?: remote.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            // 2. Prepare updated payload with ACTIVE status and assigned SKU
            val itemDetails = (remote.item ?: ListingItemDetails(title = "Item")).copy(sku = assignedSku)
            val payload = ListingPayload(
                inventoryItemId = inventoryItemId,
                targetChannel = remote.targetChannel,
                pricing = remote.pricing ?: ListingPricing(askingPrice = 0.0),
                item = itemDetails,
                sku = assignedSku,
                storefrontListingId = remote.storefrontListingId,
                status = "ACTIVE",
            )

            // 3. Check and upload any missing images from warehouse if available
            val imageHashes = itemDetails.imageHashes.map { it.hash }
            if (imageHashes.isNotEmpty()) {
                val missing = apiClient.checkImages(baseUrl, token, imageHashes).getOrDefault(emptyList())
                for (missingHash in missing) {
                    val bytes = warehouseGateway.getImageBytes(missingHash)
                    if (bytes != null) {
                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                    }
                }
            }

            // 4. Update listing on Storefront to ACTIVE with assigned SKU
            val updateRes = apiClient.updateListing(baseUrl, token, remote.storefrontListingId, payload)
            if (updateRes.isSuccess) {
                val updated = updateRes.getOrThrow()
                // Persist in backoffice.db
                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)
                repository.saveListing(
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = remote.storefrontListingId,
                    sku = assignedSku,
                    targetChannel = remote.targetChannel,
                    showcaseUrl = updated.showcaseUrl ?: remote.showcaseUrl,
                    listingStatus = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    currency = payload.pricing.currency,
                    allowBestOffer = payload.pricing.bestOffer?.enabled == true,
                    autoAcceptPrice = payload.pricing.bestOffer?.autoAcceptPrice,
                    minimumOfferPrice = payload.pricing.bestOffer?.minimumOfferPrice,
                    listingTitleOverride = null,
                    sellerNotes = payload.item.sellerNotes,
                    payloadJson = payloadJson,
                    lastSyncedAt = BackofficeRepository.currentIsoTimestamp(),
                )

                // Update omnix.db warehouse tracking
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = remote.storefrontListingId,
                    sku = assignedSku,
                    status = "ACTIVE",
                    askingPrice = payload.pricing.askingPrice,
                    showcaseUrl = updated.showcaseUrl ?: remote.showcaseUrl,
                )

                val drainedLabel = resolveHumanItemLabel(
                    inventoryItemId = inventoryItemId,
                    payloadJson = payloadJson,
                    sku = assignedSku,
                )
                repository.logSyncEvent(
                    eventId = "evt_drain_${remote.storefrontListingId}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "QUEUE_DRAINED",
                    inventoryItemId = inventoryItemId,
                    channel = remote.targetChannel,
                    summary = "Drained queued listing $drainedLabel, assigned SKU $assignedSku and activated.",
                    rawPayloadJson = payloadJson,
                )

                activatedCount++
            }
        }

        return Result.success(activatedCount)
    }

    suspend fun pollSyncUpdates(
        baseUrl: String,
        token: String,
    ): Result<Int> {
        val cursor = repository.getSetting("storefront_sync_cursor")
        val updatesRes = apiClient.pullUpdates(baseUrl, token, sinceCursor = cursor)
        val updateData = updatesRes.getOrElse { return Result.failure(it) }

        var processedCount = 0
        for (event in updateData.events) {
            val itemId = event.inventoryItemId
            val rawJson = json.encodeToString(SyncEvent.serializer(), event)

            when (event.type) {
                "ITEM_SOLD" -> {
                    if (!itemId.isNullOrBlank()) {
                        repository.updateListingStatus(itemId, "SOLD", lastSyncedAt = event.timestamp)
                        warehouseGateway.markItemSold(
                            inventoryItemId = itemId,
                            soldPrice = event.saleDetails?.soldPrice,
                            soldDate = event.timestamp,
                            soldTo = event.saleDetails?.buyerHandle,
                        )
                    }
                    val soldLabel = resolveHumanItemLabel(itemId)
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "ITEM_SOLD",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "$soldLabel sold on channel ${event.channel} for ${event.saleDetails?.soldPrice} ${event.saleDetails?.currency}",
                        rawPayloadJson = rawJson,
                    )
                }
                "INQUIRY_RECEIVED" -> {
                    val inquiry = event.inquiryDetails
                    val isPurchaseOrder = inquiry?.inquiryType?.uppercase() in listOf("PURCHASE", "ORDER", "HOLD", "RESERVE") ||
                        !inquiry?.postalAddress.isNullOrBlank() ||
                        !inquiry?.paymentMethod.isNullOrBlank()

                    if (isPurchaseOrder && !itemId.isNullOrBlank()) {
                        handleAutoHoldFromOrderEvent(baseUrl, token, event, itemId, rawJson)
                    } else {
                        val listing = if (!itemId.isNullOrBlank()) {
                            repository.getListing(itemId)
                                ?: repository.getListingByStorefrontId(itemId)
                                ?: repository.getListingBySku(itemId)
                        } else null
                        val resolvedItemId = listing?.inventory_item_id ?: itemId
                        if (inquiry != null) {
                            repository.saveInquiry(
                                inquiryId = event.eventId,
                                inventoryItemId = resolvedItemId,
                                sku = listing?.sku,
                                itemTitle = listing?.listing_title_override,
                                channel = event.channel ?: "showcase",
                                senderName = inquiry.senderName,
                                senderEmail = inquiry.senderEmail,
                                message = inquiry.message,
                                status = "UNREAD",
                                receivedAt = event.timestamp,
                            )
                            if (!resolvedItemId.isNullOrBlank()) {
                                warehouseGateway.addProvenanceNote(
                                    inventoryItemId = resolvedItemId,
                                    note = "Enquiry received from ${inquiry.senderName} (${inquiry.senderEmail ?: "no email"}): ${inquiry.message}",
                                    title = "Storefront Enquiry",
                                )
                            }
                            val sender = inquiry.senderName.takeIf { it.isNotBlank() } ?: inquiry.senderEmail ?: "Buyer"
                            onNotification?.invoke(
                                StorefrontNotification(
                                    title = "New Buyer Enquiry",
                                    message = "Enquiry from $sender regarding ${listing?.sku ?: "catalog item"}",
                                    type = StorefrontNotificationType.INFO,
                                )
                            )
                        }
                        val inquirySubject = if (!resolvedItemId.isNullOrBlank()) {
                            resolveHumanItemLabel(resolvedItemId, sku = listing?.sku)
                        } else {
                            listing?.sku?.takeIf { it.isNotBlank() } ?: "general"
                        }
                        repository.logSyncEvent(
                            eventId = event.eventId,
                            timestamp = event.timestamp,
                            eventType = "INQUIRY_RECEIVED",
                            inventoryItemId = resolvedItemId,
                            channel = event.channel,
                            summary = "Enquiry received from ${inquiry?.senderName} regarding $inquirySubject",
                            rawPayloadJson = rawJson,
                        )
                    }
                }
                "ITEM_RESERVED", "ORDER_RECEIVED" -> {
                    if (!itemId.isNullOrBlank()) {
                        handleAutoHoldFromOrderEvent(baseUrl, token, event, itemId, rawJson)
                    } else {
                        repository.logSyncEvent(
                            eventId = event.eventId,
                            timestamp = event.timestamp,
                            eventType = "ITEM_RESERVED",
                            inventoryItemId = null,
                            channel = event.channel,
                            summary = "Item placed on hold",
                            rawPayloadJson = rawJson,
                        )
                    }
                }
                "LISTING_ERROR" -> {
                    if (!itemId.isNullOrBlank()) {
                        repository.updateListingStatus(
                            inventoryItemId = itemId,
                            listingStatus = "ERROR",
                            lastErrorMessage = event.error,
                            lastSyncedAt = event.timestamp,
                        )
                        warehouseGateway.updateStorefrontTracking(
                            inventoryItemId = itemId,
                            storefrontListingId = null,
                            sku = null,
                            status = "ERROR",
                            askingPrice = null,
                            showcaseUrl = null,
                            lastErrorMessage = event.error,
                        )
                    }
                    val errorLabel = resolveHumanItemLabel(itemId)
                    repository.logSyncEvent(
                        eventId = event.eventId,
                        timestamp = event.timestamp,
                        eventType = "LISTING_ERROR",
                        inventoryItemId = itemId,
                        channel = event.channel,
                        summary = "Listing error on $errorLabel: ${event.error}",
                        rawPayloadJson = rawJson,
                    )
                }
            }
            processedCount++
        }

        if (!updateData.cursor.isNullOrBlank()) {
            apiClient.ackUpdates(baseUrl, token, updateData.cursor)
            repository.setSetting("storefront_sync_cursor", updateData.cursor)
        }

        if (processedCount > 0) {
            _syncGeneration.value += 1L
        }

        return Result.success(processedCount)
    }

    private suspend fun handleAutoHoldFromOrderEvent(
        baseUrl: String,
        token: String,
        event: SyncEvent,
        rawItemId: String,
        rawJson: String,
    ) {
        val inquiry = event.inquiryDetails
        val bundleItems = inquiry?.bundleItems.orEmpty()

        val targetItems = if (bundleItems.isNotEmpty()) {
            bundleItems
        } else {
            val singleListing = repository.getListing(rawItemId)
                ?: repository.getListingByStorefrontId(rawItemId)
                ?: repository.getListingBySku(rawItemId)
            listOf(
                BundleItemSummary(
                    inventoryItemId = singleListing?.inventory_item_id ?: rawItemId,
                    sku = singleListing?.sku,
                    title = singleListing?.listing_title_override ?: "Item Hold",
                    askingPrice = inquiry?.agreedPrice ?: singleListing?.asking_price ?: 0.0,
                ),
            )
        }

        val primaryBundleItem = targetItems.first()
        val primaryListing = repository.getListing(primaryBundleItem.inventoryItemId)
            ?: repository.getListingByStorefrontId(primaryBundleItem.inventoryItemId)
            ?: repository.getListingBySku(primaryBundleItem.inventoryItemId)
        val resolvedPrimaryId = primaryListing?.inventory_item_id ?: primaryBundleItem.inventoryItemId

        val resId = "res_${event.eventId.removePrefix("evt_")}"
        val holdDays = (inquiry?.holdDurationDays ?: 14).coerceAtLeast(1)
        val holdExpiresAt = try {
            val baseDate = java.time.LocalDate.parse(event.timestamp.take(10))
            baseDate.plusDays(holdDays.toLong()).toString() + "T23:59:59"
        } catch (_: Exception) {
            java.time.LocalDateTime.now()
                .plusDays(holdDays.toLong())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }

        val buyerName = inquiry?.senderName?.takeIf { it.isNotBlank() } ?: "Buyer Reservation"
        val rawPaymentMethod = inquiry?.paymentMethod?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: "CHEQUE"
        val paymentMethod = when (rawPaymentMethod) {
            "CHEQUE", "POSTAL_ORDER", "PAYPAL_INVOICE", "BACS", "OTHER" -> rawPaymentMethod
            "PAYPAL" -> "PAYPAL_INVOICE"
            "BANK_TRANSFER", "WIRE" -> "BACS"
            else -> "OTHER"
        }
        val isOnlinePaid = inquiry?.orderStatus?.equals("PAID", ignoreCase = true) == true
        val configuredRates = repository.getShippingRateOptions()
        val zoneKey = inquiry?.shippingZone?.trim()
        val orderPostageAmount = inquiry?.postageAmount ?: if (!zoneKey.isNullOrBlank()) {
            configuredRates.firstOrNull {
                it.id.equals(zoneKey, ignoreCase = true) ||
                    it.label.equals(zoneKey, ignoreCase = true) ||
                    it.label.contains(zoneKey, ignoreCase = true)
            }?.amount ?: when (zoneKey.uppercase()) {
                "EUROPE", "EU" -> repository.getSetting("shipping_rate_europe")?.toDoubleOrNull() ?: 4.00
                "ROW", "REST_OF_WORLD", "WORLD" -> repository.getSetting("shipping_rate_row")?.toDoubleOrNull() ?: 6.00
                "FREE", "NONE" -> 0.0
                else -> configuredRates.firstOrNull()?.amount ?: 1.25
            }
        } else {
            configuredRates.firstOrNull()?.amount ?: 1.25
        }

        val sourceInquiryId = if (repository.getInquiry(event.eventId) != null) event.eventId else null
        val sharedPaymentRef = inquiry?.orderNumber?.takeIf { it.isNotBlank() } ?: "REF-$resId"
        val targetListingStatus = if (isOnlinePaid) "SOLD" else "RESERVED"
        val targetReservationStatus = if (isOnlinePaid) "PAID_SOLD" else "PENDING_PAYMENT"
        val orderNotes = buildList {
            inquiry?.message?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (isOnlinePaid) {
                val pRef = inquiry?.paymentReference?.takeIf { it.isNotBlank() }
                add(if (pRef != null) "[Online Payment Confirmed: $pRef]" else "[Online Payment Confirmed]")
            }
        }.joinToString(" ").ifBlank { null }
        var totalAgreedPrice = 0.0

        for ((index, bItem) in targetItems.withIndex()) {
            val itemListing = repository.getListing(bItem.inventoryItemId)
                ?: repository.getListingByStorefrontId(bItem.inventoryItemId)
                ?: repository.getListingBySku(bItem.inventoryItemId)
            val resolvedItemId = itemListing?.inventory_item_id ?: bItem.inventoryItemId
            val resolvedSku = bItem.sku ?: itemListing?.sku ?: "UNKNOWN"
            val itemTitle = bItem.title.takeIf { it.isNotBlank() }
                ?: itemListing?.listing_title_override
                ?: "Item Hold"
            val itemPrice = if (targetItems.size == 1) {
                inquiry?.agreedPrice ?: itemListing?.asking_price ?: bItem.askingPrice
            } else {
                bItem.askingPrice.takeIf { it > 0.0 } ?: itemListing?.asking_price ?: 0.0
            }
            totalAgreedPrice += itemPrice

            repository.updateListingStatus(resolvedItemId, targetListingStatus, lastSyncedAt = event.timestamp)
            if (isOnlinePaid) {
                warehouseGateway.markItemSold(
                    inventoryItemId = resolvedItemId,
                    soldPrice = itemPrice,
                    soldDate = event.timestamp,
                    soldTo = buyerName,
                )
            } else {
                warehouseGateway.markItemReserved(resolvedItemId)
            }
            warehouseGateway.updateStorefrontTracking(
                inventoryItemId = resolvedItemId,
                storefrontListingId = itemListing?.storefront_listing_id,
                sku = itemListing?.sku ?: bItem.sku,
                status = targetListingStatus,
                askingPrice = itemListing?.asking_price ?: itemPrice,
                showcaseUrl = itemListing?.showcase_url,
            )

            val itemResId = if (index == 0) resId else "${resId}_${index + 1}"
            val itemPostage = if (index == 0) orderPostageAmount else 0.0

            repository.saveReservation(
                reservationId = itemResId,
                inventoryItemId = resolvedItemId,
                storefrontListingId = itemListing?.storefront_listing_id,
                sku = resolvedSku,
                itemTitle = itemTitle,
                buyerName = buyerName,
                buyerEmail = inquiry?.senderEmail,
                buyerPostalAddress = inquiry?.postalAddress,
                paymentMethod = paymentMethod,
                agreedPrice = itemPrice,
                postageAmount = itemPostage,
                currency = itemListing?.currency ?: "GBP",
                paymentReference = sharedPaymentRef,
                status = targetReservationStatus,
                reservedAt = event.timestamp,
                holdExpiresAt = holdExpiresAt,
                notes = orderNotes,
                sourceInquiryId = sourceInquiryId,
            )
            if (isOnlinePaid) {
                repository.updateReservationStatus(
                    reservationId = itemResId,
                    status = "PAID_SOLD",
                    completedAt = event.timestamp,
                    notes = orderNotes,
                )
            }

            val orderNumberText = inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
            warehouseGateway.addProvenanceNote(
                inventoryItemId = resolvedItemId,
                note = if (isOnlinePaid) {
                    "Order$orderNumberText paid online by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
                } else {
                    "Order hold$orderNumberText placed by $buyerName (${inquiry?.senderEmail ?: "no email"}) via $paymentMethod."
                },
                title = if (isOnlinePaid) "Order Paid Online" else "Order Placed on Hold",
            )

            val remoteListingId = itemListing?.storefront_listing_id
            if (!remoteListingId.isNullOrBlank()) {
                try {
                    val existingPayload = itemListing.payload_json.let { raw ->
                        try {
                            json.decodeFromString(ListingPayload.serializer(), raw)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    val payload = (existingPayload ?: ListingPayload(
                        inventoryItemId = resolvedItemId,
                        targetChannel = itemListing.target_channel,
                        pricing = ListingPricing(askingPrice = itemPrice, currency = itemListing.currency),
                        item = ListingItemDetails(title = itemTitle, sku = resolvedSku),
                        sku = resolvedSku,
                        storefrontListingId = remoteListingId,
                        status = targetListingStatus,
                    )).copy(status = targetListingStatus)
                    apiClient.updateListing(baseUrl, token, remoteListingId, payload)
                } catch (_: Exception) {
                }
            }
        }

        val orderNumberTag = inquiry?.orderNumber?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        val summaryDesc = if (isOnlinePaid) {
            "Order$orderNumberTag (${targetItems.size} item(s)) paid online by $buyerName (£%.2f).".format(totalAgreedPrice)
        } else if (targetItems.size > 1) {
            "Basket order placed on hold$orderNumberTag (${targetItems.size} items) for $buyerName (£%.2f).".format(totalAgreedPrice)
        } else {
            val primaryLabel = resolveHumanItemLabel(
                inventoryItemId = primaryListing?.inventory_item_id ?: resolvedPrimaryId,
                sku = primaryListing?.sku ?: primaryBundleItem.sku,
            )
            "Order placed on hold$orderNumberTag for $buyerName ($primaryLabel, £%.2f).".format(totalAgreedPrice)
        }

        repository.logSyncEvent(
            eventId = event.eventId,
            timestamp = event.timestamp,
            eventType = if (isOnlinePaid) "ITEM_SOLD" else "ITEM_RESERVED",
            inventoryItemId = resolvedPrimaryId,
            channel = event.channel,
            summary = summaryDesc,
            rawPayloadJson = rawJson,
        )

        onNotification?.invoke(
            StorefrontNotification(
                title = if (isOnlinePaid) "New Order Received" else "New Order Hold",
                message = summaryDesc,
                type = StorefrontNotificationType.INFO,
            )
        )
    }

    suspend fun reconcileCatalog(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        return try {
            var reconciledCount = 0

            val whAvailable = warehouseGateway.isAvailable()
            val warehouseItems = preloadedWarehouseItems ?: if (whAvailable) {
                try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
            } else emptyList()
            val whById = warehouseItems.associateBy { it.inventoryItemId }
            val existingById = repository.getAllListings().associateBy { it.inventory_item_id }.toMutableMap()

            // 1. Ingest all listings from Storefront API
            updateProgress(phase = "Reconciling catalog...", detail = "Fetching listings from Storefront")
            val remoteRes = apiClient.getListings(baseUrl, token, status = null)
            if (remoteRes.isFailure) {
                return Result.failure(remoteRes.exceptionOrNull() ?: Exception("Failed to fetch remote listings"))
            }
            val remoteListings = remoteRes.getOrThrow()
            val remoteItemIds = remoteListings.mapNotNull { it.inventoryItemId?.takeIf { id -> id.isNotBlank() } }.toSet()
            val warehouseUpdates = mutableListOf<WarehouseTrackingUpdate>()

            if (remoteListings.isNotEmpty()) {
                updateProgress(
                    phase = "Importing Storefront items...",
                    detail = "${remoteListings.size} remote item(s)",
                    currentItem = 0,
                    totalItems = remoteListings.size,
                )
            }

            repository.transaction {
                for (remote in remoteListings) {
                    val itemId = remote.inventoryItemId
                    if (itemId.isNullOrBlank()) continue

                    val existing = existingById[itemId]
                    val sku = remote.sku ?: remote.item?.sku ?: existing?.sku
                    if (sku.isNullOrBlank()) continue

                    val rawChannel = remote.targetChannel.ifBlank { existing?.target_channel ?: "DIRECT" }
                    val channel = if (rawChannel.equals("COLNECT", ignoreCase = true)) "COLNECT" else "DIRECT"
                    val rawStatus = remote.status.uppercase()
                    val whItem = whById[itemId]
                    val hasNoImages = whItem != null && whItem.images.isEmpty()
                    val status = if (hasNoImages && rawStatus in listOf("ACTIVE", "QUEUED", "FOR_SALE")) {
                        "ERROR"
                    } else {
                        when (rawStatus) {
                            "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                            else -> "ACTIVE"
                        }
                    }
                    val price = whItem?.askingPrice ?: remote.pricing?.askingPrice ?: existing?.asking_price
                    val title = whItem?.title?.takeIf { it.isNotBlank() } ?: remote.item?.title ?: existing?.listing_title_override
                    val extListingId = remote.channelResult?.externalListingId ?: existing?.external_listing_id
                    val extListingUrl = remote.channelResult?.externalUrl ?: existing?.external_listing_url

                    val sellerNotes = if (hasNoImages && (remote.item?.sellerNotes.isNullOrBlank() && existing?.seller_notes.isNullOrBlank())) {
                        "Missing Image(s)"
                    } else {
                        remote.item?.sellerNotes ?: existing?.seller_notes
                    }

                    val existingPayload = existing?.payload_json
                        ?.takeIf { it.isNotBlank() && it != "{}" }
                        ?.let { raw ->
                            try {
                                json.decodeFromString(ListingPayload.serializer(), raw)
                            } catch (_: Exception) {
                                null
                            }
                        }
                    val normalizedPayload = when {
                        whItem != null -> {
                            StorefrontPayloadBuilder.buildListingPayload(
                                item = whItem,
                                sku = sku,
                                targetChannel = channel,
                                askingPrice = price ?: 0.0,
                            ).copy(
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                        existingPayload != null -> {
                            existingPayload.copy(
                                inventoryItemId = itemId,
                                targetChannel = channel.lowercase(),
                                pricing = remote.pricing ?: existingPayload.pricing.copy(
                                    askingPrice = price ?: existingPayload.pricing.askingPrice,
                                ),
                                item = remote.item ?: existingPayload.item,
                                sku = sku,
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                        else -> {
                            ListingPayload(
                                inventoryItemId = itemId,
                                targetChannel = channel.lowercase(),
                                pricing = remote.pricing ?: ListingPricing(
                                    askingPrice = price ?: 0.0,
                                    currency = remote.pricing?.currency ?: "GBP",
                                ),
                                item = remote.item ?: ListingItemDetails(
                                    title = title ?: sku,
                                    sku = sku,
                                    sellerNotes = sellerNotes,
                                ),
                                sku = sku,
                                storefrontListingId = remote.storefrontListingId,
                                status = status,
                            )
                        }
                    }
                    val normalizedPayloadJson = json.encodeToString(ListingPayload.serializer(), normalizedPayload)

                    repository.saveListing(
                        inventoryItemId = itemId,
                        storefrontListingId = remote.storefrontListingId,
                        sku = sku,
                        targetChannel = channel,
                        channelCustomName = existing?.channel_custom_name,
                        externalListingId = extListingId,
                        externalListingUrl = extListingUrl,
                        showcaseUrl = remote.showcaseUrl ?: existing?.showcase_url,
                        listingStatus = status,
                        askingPrice = price,
                        currency = remote.pricing?.currency ?: "GBP",
                        listingTitleOverride = title,
                        sellerNotes = sellerNotes,
                        payloadJson = normalizedPayloadJson,
                        lastSyncedAt = remote.updatedAt,
                        createdAt = remote.createdAt,
                    )

                    if (whAvailable) {
                        warehouseUpdates.add(
                            WarehouseTrackingUpdate(
                                inventoryItemId = itemId,
                                storefrontListingId = remote.storefrontListingId,
                                sku = sku,
                                status = status,
                                askingPrice = price,
                                showcaseUrl = remote.showcaseUrl,
                            ),
                        )
                    }
                    reconciledCount++
                }
            }

            if (whAvailable && warehouseUpdates.isNotEmpty()) {
                try {
                    warehouseGateway.updateStorefrontTrackingBatch(warehouseUpdates)
                } catch (_: Exception) {}
            }

            // 2. Backfill any missing image binaries on Storefront for active listings
            if (whAvailable) {
                val activeHashes = remoteListings
                    .filter { it.status.equals("ACTIVE", ignoreCase = true) }
                    .flatMap { it.item?.imageHashes ?: emptyList() }
                    .map { it.hash.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()

                if (activeHashes.isNotEmpty()) {
                    val missingOnStorefront = apiClient.checkImages(baseUrl, token, activeHashes).getOrDefault(emptyList())
                    if (missingOnStorefront.isNotEmpty()) {
                        updateProgress(
                            phase = "Backfilling missing Storefront images...",
                            detail = "${missingOnStorefront.size} image(s)",
                            currentItem = 0,
                            totalItems = missingOnStorefront.size,
                        )
                        val bytesByHash = try {
                            warehouseGateway.getImageBytesBatch(missingOnStorefront)
                        } catch (_: Exception) {
                            emptyMap()
                        }
                        for (missingHash in missingOnStorefront) {
                            val bytes = bytesByHash[missingHash] ?: continue
                            try {
                                apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                            } catch (_: Exception) {}
                        }
                    }
                }
            }

            // 3. Also ensure warehouse inventory items with pre-existing storefront tracking are ingested
            if (whAvailable) {
                val updatedBoIds = repository.getAllListings().map { it.inventory_item_id }.toSet()
                repository.transaction {
                    for (wh in warehouseItems) {
                        val itemId = wh.inventoryItemId
                        if (itemId.isBlank()) continue
                        if (!updatedBoIds.contains(itemId) && !wh.sku.isNullOrBlank() && wh.storefrontListingId != null) {
                            val hasNoImages = wh.images.isEmpty()
                            val rawStatus = wh.storefrontStatus?.uppercase() ?: "ACTIVE"
                            val status = if (hasNoImages && rawStatus in listOf("ACTIVE", "QUEUED", "FOR_SALE")) {
                                "ERROR"
                            } else {
                                when (rawStatus) {
                                    "ACTIVE", "RESERVED", "SOLD", "ENDED", "QUEUED", "ERROR" -> rawStatus
                                    else -> "ACTIVE"
                                }
                            }
                            val rawChannel = wh.targetChannel?.uppercase() ?: "DIRECT"
                            val channel = if (rawChannel == "COLNECT") "COLNECT" else "DIRECT"
                            val sellerNotes = if (hasNoImages && wh.sellerNotes.isNullOrBlank()) "Missing Image(s)" else wh.sellerNotes
                            repository.saveListing(
                                inventoryItemId = itemId,
                                storefrontListingId = wh.storefrontListingId,
                                sku = wh.sku,
                                targetChannel = channel,
                                listingStatus = status,
                                askingPrice = wh.askingPrice,
                                listingTitleOverride = wh.title,
                                sellerNotes = sellerNotes,
                                payloadJson = "{}",
                            )
                            reconciledCount++
                        }
                    }
                }
            }

            // 3. Push any local ACTIVE or RESERVED listings that are missing on the remote Storefront
            // (e.g., after switching Storefront URL or pointing at a freshly deployed Storefront server)
            val localActiveOrReserved = repository.getAllListings().filter {
                it.listing_status.uppercase() in listOf("ACTIVE", "RESERVED") &&
                    !remoteItemIds.contains(it.inventory_item_id)
            }
            val totalToPush = localActiveOrReserved.size
            var failedPushCount = 0
            var lastPushError: String? = null

            data class PreparedLocalPush(
                val itemNum: Int,
                val local: org.edranor.omnix.backoffice.database.Storefront_listing,
                val effectivePrice: Double,
                val payload: ListingPayload,
            )

            for (chunk in localActiveOrReserved.withIndex().chunked(25)) {
                if (isStopped || kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                    break
                }

                val preparedChunk = chunk.map { (index, local) ->
                    val itemNum = index + 1
                    val itemId = local.inventory_item_id
                    val whItem = whById[itemId] ?: if (whAvailable) {
                        try { warehouseGateway.getItemById(itemId) } catch (_: Exception) { null }
                    } else null

                    val effectivePrice = local.asking_price ?: whItem?.askingPrice ?: whItem?.purchasePrice ?: 0.0
                    val payload = if (whItem != null) {
                        StorefrontPayloadBuilder.buildListingPayload(
                            item = whItem,
                            sku = local.sku,
                            targetChannel = local.target_channel,
                            askingPrice = effectivePrice,
                        ).copy(
                            storefrontListingId = local.storefront_listing_id,
                            status = local.listing_status.uppercase(),
                        )
                    } else {
                        val decoded = try {
                            if (local.payload_json.isNotBlank() && local.payload_json != "{}") {
                                json.decodeFromString(ListingPayload.serializer(), local.payload_json)
                            } else null
                        } catch (_: Exception) {
                            null
                        }
                        (decoded ?: ListingPayload(
                            inventoryItemId = itemId,
                            targetChannel = local.target_channel,
                            pricing = ListingPricing(askingPrice = effectivePrice, currency = local.currency),
                            item = ListingItemDetails(
                                title = local.listing_title_override ?: local.sku,
                                sku = local.sku,
                                sellerNotes = local.seller_notes,
                            ),
                            sku = local.sku,
                            storefrontListingId = local.storefront_listing_id,
                            status = local.listing_status.uppercase(),
                        )).copy(
                            sku = local.sku,
                            storefrontListingId = local.storefront_listing_id,
                            status = local.listing_status.uppercase(),
                        )
                    }
                    PreparedLocalPush(
                        itemNum = itemNum,
                        local = local,
                        effectivePrice = effectivePrice,
                        payload = payload,
                    )
                }

                val chunkEndItemNum = preparedChunk.last().itemNum
                val chunkHashes = preparedChunk
                    .flatMap { it.payload.item.imageHashes.map { img -> img.hash } }
                    .filter { it.isNotBlank() }
                    .distinct()

                if (chunkHashes.isNotEmpty() && whAvailable) {
                    val missing = apiClient.checkImages(baseUrl, token, chunkHashes).getOrDefault(emptyList())
                    if (missing.isNotEmpty()) {
                        updateProgress(
                            phase = "Uploading images to Storefront ($chunkEndItemNum/$totalToPush)",
                            detail = "${missing.size} image(s)",
                            currentItem = chunkEndItemNum,
                            totalItems = totalToPush,
                        )
                        val bytesByHash = try {
                            warehouseGateway.getImageBytesBatch(missing)
                        } catch (_: Exception) {
                            emptyMap()
                        }
                        coroutineScope {
                            for (uploadGroup in missing.chunked(6)) {
                                uploadGroup.mapNotNull { missingHash ->
                                    val bytes = bytesByHash[missingHash] ?: return@mapNotNull null
                                    async {
                                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                                    }
                                }.awaitAll()
                            }
                        }
                    }
                }

                // Use batch publishing for multi-item chunks (>= 5 items), with fallback to single-item publish
                val useBatch = preparedChunk.size >= 5
                var handledByBatch = false
                if (useBatch) {
                    updateProgress(
                        phase = "Publishing items to Storefront ($chunkEndItemNum/$totalToPush)",
                        detail = "${preparedChunk.first().local.sku} .. ${preparedChunk.last().local.sku}",
                        currentItem = chunkEndItemNum,
                        totalItems = totalToPush,
                    )
                    val batchRes = apiClient.publishListingsBatch(baseUrl, token, preparedChunk.map { it.payload })
                    if (batchRes.isSuccess) {
                        val batchBody = batchRes.getOrThrow()
                        if (batchBody.results.isNotEmpty() || batchBody.errors.isNotEmpty()) {
                            handledByBatch = true
                            val resultByItemId = batchBody.results.associateBy { it.inventoryItemId }
                            val whTrackBatch = mutableListOf<WarehouseTrackingUpdate>()

                            repository.transaction {
                                for (prep in preparedChunk) {
                                    val local = prep.local
                                    val itemId = local.inventory_item_id
                                    val resItem = resultByItemId[itemId] ?: continue
                                    val remoteId = resItem.storefrontListingId.ifBlank {
                                        local.storefront_listing_id ?: "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                                    }
                                    val updatedPayloadJson = json.encodeToString(
                                        ListingPayload.serializer(),
                                        prep.payload.copy(storefrontListingId = remoteId),
                                    )
                                    repository.saveListing(
                                        inventoryItemId = itemId,
                                        storefrontListingId = remoteId,
                                        sku = local.sku,
                                        targetChannel = local.target_channel,
                                        channelCustomName = local.channel_custom_name,
                                        externalListingId = resItem.channelResult?.externalListingId ?: local.external_listing_id,
                                        externalListingUrl = resItem.channelResult?.externalUrl ?: local.external_listing_url,
                                        showcaseUrl = resItem.showcaseUrl ?: local.showcase_url,
                                        listingStatus = local.listing_status,
                                        askingPrice = prep.effectivePrice,
                                        currency = local.currency,
                                        allowBestOffer = local.allow_best_offer == 1L,
                                        autoAcceptPrice = local.auto_accept_price,
                                        minimumOfferPrice = local.minimum_offer_price,
                                        listingTitleOverride = local.listing_title_override,
                                        sellerNotes = local.seller_notes,
                                        payloadJson = updatedPayloadJson,
                                        createdAt = local.created_at,
                                    )
                                    if (whAvailable) {
                                        whTrackBatch.add(
                                            WarehouseTrackingUpdate(
                                                inventoryItemId = itemId,
                                                storefrontListingId = remoteId,
                                                sku = local.sku,
                                                status = local.listing_status,
                                                askingPrice = prep.effectivePrice,
                                                showcaseUrl = resItem.showcaseUrl ?: local.showcase_url,
                                            ),
                                        )
                                    }
                                    reconciledCount++
                                }
                            }

                            for (prep in preparedChunk) {
                                val resItem = resultByItemId[prep.local.inventory_item_id] ?: continue
                                if (prep.local.listing_status.equals("RESERVED", ignoreCase = true)) {
                                    try {
                                        apiClient.updateListing(
                                            baseUrl,
                                            token,
                                            resItem.storefrontListingId,
                                            prep.payload.copy(storefrontListingId = resItem.storefrontListingId, status = "RESERVED"),
                                        )
                                    } catch (_: Exception) {}
                                }
                            }

                            if (whAvailable && whTrackBatch.isNotEmpty()) {
                                try {
                                    warehouseGateway.updateStorefrontTrackingBatch(whTrackBatch)
                                } catch (_: Exception) {}
                            }
                            if (batchBody.errors.isNotEmpty()) {
                                failedPushCount += batchBody.errors.size
                                lastPushError = batchBody.errors.first().error
                            }
                            _syncGeneration.value += 1L
                        }
                    }
                }

                if (!handledByBatch) {
                    var abortAll = false
                    for (prep in preparedChunk) {
                        if (isStopped || kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                            abortAll = true
                            break
                        }
                        val local = prep.local
                        val itemId = local.inventory_item_id
                        val payload = prep.payload
                        val effectivePrice = prep.effectivePrice

                        updateProgress(
                            phase = "Publishing items to Storefront (${prep.itemNum}/$totalToPush)",
                            detail = "${local.sku} — ${payload.item.title}",
                            currentItem = prep.itemNum,
                            totalItems = totalToPush,
                        )
                        val pubRes = apiClient.publishListing(baseUrl, token, payload)
                        if (pubRes.isSuccess) {
                            val resp = pubRes.getOrThrow()
                            val remoteId = resp.storefrontListingId.ifBlank {
                                local.storefront_listing_id ?: "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                            }
                            if (local.listing_status.equals("RESERVED", ignoreCase = true)) {
                                try {
                                    apiClient.updateListing(
                                        baseUrl,
                                        token,
                                        remoteId,
                                        payload.copy(storefrontListingId = remoteId, status = "RESERVED"),
                                    )
                                } catch (_: Exception) {}
                            }
                            val updatedPayloadJson = json.encodeToString(
                                ListingPayload.serializer(),
                                payload.copy(storefrontListingId = remoteId),
                            )
                            repository.saveListing(
                                inventoryItemId = itemId,
                                storefrontListingId = remoteId,
                                sku = local.sku,
                                targetChannel = local.target_channel,
                                channelCustomName = local.channel_custom_name,
                                externalListingId = local.external_listing_id,
                                externalListingUrl = local.external_listing_url,
                                showcaseUrl = resp.showcaseUrl ?: local.showcase_url,
                                listingStatus = local.listing_status,
                                askingPrice = effectivePrice,
                                currency = local.currency,
                                allowBestOffer = local.allow_best_offer == 1L,
                                autoAcceptPrice = local.auto_accept_price,
                                minimumOfferPrice = local.minimum_offer_price,
                                listingTitleOverride = local.listing_title_override,
                                sellerNotes = local.seller_notes,
                                payloadJson = updatedPayloadJson,
                                createdAt = local.created_at,
                            )
                            if (whAvailable) {
                                try {
                                    warehouseGateway.updateStorefrontTracking(
                                        inventoryItemId = itemId,
                                        storefrontListingId = remoteId,
                                        sku = local.sku,
                                        status = local.listing_status,
                                        askingPrice = effectivePrice,
                                        showcaseUrl = resp.showcaseUrl ?: local.showcase_url,
                                        targetChannel = local.target_channel,
                                    )
                                } catch (_: Exception) {}
                            }
                            reconciledCount++
                            if (prep.itemNum % 5 == 0) {
                                _syncGeneration.value += 1L
                            }
                        } else {
                            failedPushCount++
                            val err = pubRes.exceptionOrNull()?.message ?: "Publish failed"
                            lastPushError = err
                            if (isConnectivityFailure(err) ||
                                err.contains("HTTP 401") ||
                                err.contains("HTTP 403") ||
                                err.contains("HTTP 301") ||
                                err.contains("HTTP 302") ||
                                err.contains("HTTP 307") ||
                                err.contains("HTTP 308")
                            ) {
                                abortAll = true
                                break
                            }
                        }
                    }
                    if (abortAll) break
                }
            }

            if (totalToPush > 0 && reconciledCount == 0 && lastPushError != null) {
                return Result.failure(IllegalStateException(lastPushError))
            }

            Result.success(reconciledCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun propagateWarehouseRevisions(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val activeListings = repository.getAllListings().filter {
            it.listing_status in listOf("ACTIVE", "RESERVED")
        }
        if (activeListings.isEmpty()) return Result.success(0)

        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (_: Exception) {
            emptyList()
        }
        val whById = warehouseItems.associateBy { it.inventoryItemId }

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        var revisionsCount = 0

        for (listing in activeListings) {
            val whItem = whById[listing.inventory_item_id]
                ?: warehouseGateway.getItemById(listing.inventory_item_id)
                ?: continue

            // 1. If merchant marked the item as OWNED, DISPOSAL, or anything other than FOR_SALE / RESERVED
            if (whItem.status !in listOf("FOR_SALE", "RESERVED")) {
                val displayStatus = if (whItem.status.equals("RESERVED", ignoreCase = true)) "HELD" else whItem.status
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_delist_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ENDED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} because item status changed to $displayStatus.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 2. If price was reduced to <= 0.0 and zero-price listings are not permitted
            val currentPrice = whItem.askingPrice ?: whItem.purchasePrice ?: 0.0
            if (currentPrice <= 0.0 && !allowZeroPrice) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = 0.0,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Asking price reduced to £0.00 and zero-price listings are not permitted by policy.",
                    title = "Listing Withdrawn: £0.00 Price",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_val_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: price reduced to £0.00.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 3. If item has no images attached (at least one image required)
            if (whItem.images.isEmpty()) {
                if (listing.storefront_listing_id != null) {
                    apiClient.endListing(baseUrl, token, listing.storefront_listing_id)
                }
                repository.updateListingStatus(listing.inventory_item_id, "ENDED")
                warehouseGateway.markItemStatus(listing.inventory_item_id, "FOR_SALE_INVALID")
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = "ENDED",
                    askingPrice = listing.asking_price,
                    showcaseUrl = listing.showcase_url,
                )
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = listing.inventory_item_id,
                    note = "Listing withdrawn: Item has no images attached. At least one image is required by validation policy.",
                    title = "Listing Withdrawn: Missing Images",
                )
                repository.logSyncEvent(
                    eventId = "evt_wh_noimg_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_ERROR",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = "Withdrew listing ${listing.sku} to Exceptions: item has no images attached.",
                    rawPayloadJson = "{}",
                )
                revisionsCount++
                continue
            }

            // 4. If asking price or attached images in warehouse were modified
            val priceDiffers = whItem.askingPrice != null &&
                whItem.askingPrice > 0.0 &&
                (listing.asking_price == null || kotlin.math.abs(whItem.askingPrice - listing.asking_price) >= 0.01)

            val existingPayload = if (listing.payload_json.isNotBlank() && listing.payload_json != "{}") {
                try {
                    json.decodeFromString(ListingPayload.serializer(), listing.payload_json)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            val existingImageHashes = existingPayload?.item?.imageHashes?.map { it.hash }
            val currentImageHashes = whItem.images.map { it.hash }
            val imagesDiffer = existingImageHashes != null &&
                currentImageHashes.isNotEmpty() &&
                currentImageHashes != existingImageHashes

            if (priceDiffers || imagesDiffer) {
                val effectiveAskingPrice = whItem.askingPrice?.takeIf { it > 0.0 }
                    ?: listing.asking_price
                    ?: whItem.purchasePrice
                val updatedPayload = StorefrontPayloadBuilder.buildListingPayload(
                    item = whItem,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    askingPrice = effectiveAskingPrice,
                )
                if (imagesDiffer) {
                    val missingHashes = apiClient.checkImages(baseUrl, token, currentImageHashes).getOrDefault(emptyList())
                    for (missingHash in missingHashes) {
                        val bytes = warehouseGateway.getImageBytes(missingHash)
                        if (bytes != null) {
                            apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                        }
                    }
                }
                if (listing.storefront_listing_id != null) {
                    val updRes = apiClient.updateListing(baseUrl, token, listing.storefront_listing_id, updatedPayload)
                    if (!updRes.isSuccess) {
                        continue
                    }
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), updatedPayload)
                repository.saveListing(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    targetChannel = listing.target_channel,
                    showcaseUrl = listing.showcase_url,
                    listingStatus = listing.listing_status,
                    askingPrice = effectiveAskingPrice,
                    currency = updatedPayload.pricing.currency,
                    listingTitleOverride = listing.listing_title_override,
                    sellerNotes = listing.seller_notes,
                    payloadJson = payloadJson,
                )
                warehouseGateway.updateStorefrontTracking(
                    inventoryItemId = listing.inventory_item_id,
                    storefrontListingId = listing.storefront_listing_id,
                    sku = listing.sku,
                    status = listing.listing_status,
                    askingPrice = effectiveAskingPrice,
                    showcaseUrl = listing.showcase_url,
                )
                val revisionSummary = when {
                    priceDiffers && imagesDiffer -> {
                        val itemRef = listing.sku.takeIf { it.isNotBlank() }
                            ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                        "Revised asking price (£${listing.asking_price} -> £${whItem.askingPrice}) and synced ${currentImageHashes.size} image(s) for $itemRef."
                    }
                    imagesDiffer -> {
                        val itemRef = listing.sku.takeIf { it.isNotBlank() }
                            ?: resolveHumanItemLabel(listing.inventory_item_id, payloadJson, listing.sku)
                        "Synced ${currentImageHashes.size} image(s) for $itemRef."
                    }
                    else -> "Revised asking price for ${listing.sku} from £${listing.asking_price} to £${whItem.askingPrice}."
                }
                repository.logSyncEvent(
                    eventId = "evt_wh_rev_${listing.inventory_item_id}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "LISTING_REVISED",
                    inventoryItemId = listing.inventory_item_id,
                    channel = listing.target_channel,
                    summary = revisionSummary,
                    rawPayloadJson = payloadJson,
                )
                revisionsCount++
            }
        }

        return Result.success(revisionsCount)
    }

    suspend fun publishStagedWarehouseItems(
        baseUrl: String,
        token: String,
        preloadedWarehouseItems: List<WarehouseItemSummary>? = null,
    ): Result<Int> {
        if (!warehouseGateway.isAvailable()) return Result.success(0)

        val existingBoIds = repository.getAllListings()
            .filter { it.listing_status in listOf("ACTIVE", "RESERVED", "SOLD", "ENDED") }
            .map { it.inventory_item_id }
            .toSet()

        val allowZeroPrice = repository.getSetting("allow_zero_price_items")?.toBooleanStrictOrNull() ?: false
        val warehouseItems = preloadedWarehouseItems ?: try {
            warehouseGateway.getItemsForSale()
        } catch (_: Exception) {
            emptyList()
        }

        val candidates = warehouseItems.filter {
            !existingBoIds.contains(it.inventoryItemId) &&
                it.storefrontStatus != "ACTIVE" &&
                it.storefrontStatus != "ENDED" &&
                it.storefrontStatus != "SOLD"
        }

        var publishedCount = 0
        val totalCandidates = candidates.size
        for ((index, item) in candidates.withIndex()) {
            if (isStopped || kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) {
                return Result.success(publishedCount)
            }
            val itemNum = index + 1
            val effectivePrice = item.askingPrice ?: item.purchasePrice ?: 0.0

            // 1. Validate zero asking price policy
            if (effectivePrice <= 0.0 && !allowZeroPrice) {
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item asking price is £0.00 and zero-price listings are not permitted by policy.",
                        title = "Validation Failed: £0.00 Price",
                    )
                }
                continue
            }

            // 2. Validate mandatory images policy
            if (item.images.isEmpty()) {
                if (item.status != "FOR_SALE_INVALID") {
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item has no images attached. At least one image is required.",
                        title = "Validation Failed: Missing Images",
                    )
                }
                continue
            }

            // 3. Validate mandatory catalog metadata (Year, Country, Denomination/Title)
            val metadataIssues = item.validationIssues(allowZeroPrice = allowZeroPrice)
                .filterNot { it == "Missing Image(s)" || it == "£0.00 Asking Price" || it == item.lastErrorMessage?.trim() }
            if (metadataIssues.isNotEmpty()) {
                if (item.status != "FOR_SALE_INVALID") {
                    val reasonStr = metadataIssues.joinToString(", ")
                    warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                    warehouseGateway.addProvenanceNote(
                        inventoryItemId = item.inventoryItemId,
                        note = "Auto-publish validation failed: Item is missing required catalog data ($reasonStr).",
                        title = "Validation Failed: $reasonStr",
                    )
                }
                continue
            }

            if (item.status == "FOR_SALE_INVALID") {
                continue
            }

            val prefix = SkuGenerator.resolveCategoryPrefix(
                categoryCode = item.categoryCode,
                categoryName = item.categoryName,
            )
            val existing = repository.getListing(item.inventoryItemId)
            val highestSeq = repository.getMaxSkuNumber(prefix)
            val assignedSku = SkuGenerator.resolveOrGenerateSku(
                inventoryItemId = item.inventoryItemId,
                categoryPrefix = prefix,
                existingSkuForThisItem = existing?.sku ?: item.sku,
                highestSequenceNumberForPrefix = highestSeq,
            )

            val channelRes = ChannelPolicy.resolveForItem(
                item = item,
                askingPriceOverride = effectivePrice,
            )
            val resolvedChannel = channelRes.effectiveChannel
            val payload = StorefrontPayloadBuilder.buildListingPayload(
                item = item,
                sku = assignedSku,
                targetChannel = resolvedChannel,
                askingPrice = effectivePrice,
            )

            val imageHashes = payload.item.imageHashes.map { it.hash }
            if (imageHashes.isNotEmpty()) {
                val missing = apiClient.checkImages(baseUrl, token, imageHashes).getOrDefault(emptyList())
                if (missing.isNotEmpty()) {
                    updateProgress(
                        phase = "Uploading images to Storefront ($itemNum/$totalCandidates)",
                        detail = "$assignedSku — ${missing.size} image(s)",
                        currentItem = itemNum,
                        totalItems = totalCandidates,
                    )
                }
                for (missingHash in missing) {
                    val bytes = warehouseGateway.getImageBytes(missingHash)
                    if (bytes != null) {
                        apiClient.uploadImage(baseUrl, token, missingHash, bytes)
                    }
                }
            }

            updateProgress(
                phase = "Publishing items to Storefront ($itemNum/$totalCandidates)",
                detail = "$assignedSku — ${item.title}",
                currentItem = itemNum,
                totalItems = totalCandidates,
            )
            val pubRes = apiClient.publishListing(baseUrl, token, payload)
            if (pubRes.isSuccess) {
                val resp = pubRes.getOrThrow()
                val remoteId = resp.storefrontListingId.ifBlank {
                    "lst_${java.util.UUID.randomUUID().toString().take(10)}"
                }
                val payloadJson = json.encodeToString(ListingPayload.serializer(), payload)

                repository.saveListing(
                    inventoryItemId = item.inventoryItemId,
                    storefrontListingId = remoteId,
                    sku = assignedSku,
                    targetChannel = payload.targetChannel,
                    showcaseUrl = resp.showcaseUrl,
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
                    showcaseUrl = resp.showcaseUrl,
                    targetChannel = payload.targetChannel,
                )

                val itemLabel = resolveHumanItemLabel(
                    inventoryItemId = item.inventoryItemId,
                    payloadJson = payloadJson,
                    sku = assignedSku,
                )
                repository.logSyncEvent(
                    eventId = "evt_autopub_${item.inventoryItemId}",
                    timestamp = BackofficeRepository.currentIsoTimestamp(),
                    eventType = "ITEM_PUBLISHED",
                    inventoryItemId = item.inventoryItemId,
                    channel = payload.targetChannel,
                    summary = "Auto-published item $itemLabel with SKU $assignedSku.",
                    rawPayloadJson = payloadJson,
                )
                publishedCount++
            } else {
                val errorDetail = pubRes.exceptionOrNull()?.message ?: "Marketplace rejected listing"
                if (isConnectivityFailure(errorDetail)) {
                    // Storefront is unreachable/offline: do not mark item as validation exception or spam Publishing Error notes
                    break
                }
                warehouseGateway.markItemStatus(item.inventoryItemId, "FOR_SALE_INVALID")
                warehouseGateway.addProvenanceNote(
                    inventoryItemId = item.inventoryItemId,
                    note = "Auto-publish rejected by storefront: $errorDetail",
                    title = "Publishing Error",
                )
            }
        }

        return Result.success(publishedCount)
    }

    internal fun isConnectivityFailure(errorMessage: String): Boolean {
        val lower = errorMessage.lowercase()
        return lower.contains("failed to connect") ||
            lower.contains("connection refused") ||
            lower.contains("connectexception") ||
            lower.contains("sockettimeoutexception") ||
            lower.contains("socket timeout") ||
            lower.contains("connect timeout") ||
            lower.contains("timed out") ||
            lower.contains("timeout") ||
            lower.contains("unresolvedaddressexception") ||
            lower.contains("connection reset") ||
            lower.contains("eofexception") ||
            lower.contains("network is unreachable") ||
            lower.contains("no route to host") ||
            lower.contains("storefront offline")
    }

    suspend fun runSyncCycle(
        baseUrl: String,
        token: String,
        reconcileCatalog: Boolean = false,
    ): Result<SyncCycleResult> = syncMutex.withLock {
        val cleanUrl = baseUrl.trim()
        val lastSyncedUrl = repository.getSetting("last_synced_storefront_url")?.trim()
        val urlChanged = !lastSyncedUrl.isNullOrBlank() && !lastSyncedUrl.equals(cleanUrl, ignoreCase = true)
        if (urlChanged) {
            repository.setSetting("storefront_sync_cursor", "")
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

        try {
            refreshCustomers(cleanUrl, token)
            refreshOrders(cleanUrl, token)
        } catch (_: Exception) {
        }

        // 2. Reconcile or auto-publish listings
        val warehouseItems = if (warehouseGateway.isAvailable()) {
            try { warehouseGateway.getItemsForSale() } catch (_: Exception) { emptyList() }
        } else emptyList()

        val shouldReconcile = reconcileCatalog ||
            urlChanged ||
            !hasReconciledThisSession ||
            repository.getAllListings().isEmpty()
        val reconciled = if (shouldReconcile) {
            try {
                pullStorefrontConfigIfNeeded(cleanUrl, token)
            } catch (_: Exception) {
            }
            val recRes = reconcileCatalog(cleanUrl, token, warehouseItems)
            val resolvedUrl = apiClient.resolveBaseUrl(cleanUrl)
            if (resolvedUrl != cleanUrl) {
                repository.setSetting("storefront_url", resolvedUrl)
            }
            if (recRes.isSuccess) {
                hasReconciledThisSession = true
                repository.setSetting("last_synced_storefront_url", resolvedUrl)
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
        try {
            refreshCustomers(cleanUrl, token)
            refreshOrders(cleanUrl, token)
        } catch (_: Exception) {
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
        maybeRunScheduledAutoBackup(cleanUrl, token)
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
        _syncGeneration.value += 1L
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

    private suspend fun maybeRunScheduledAutoBackup(
        baseUrl: String? = null,
        token: String? = null,
    ) {
        val controller = backupController ?: return
        val lastCheck = lastAutoBackupCheckMark
        if (lastCheck != null && lastCheck.elapsedNow().inWholeMinutes < 15) return
        lastAutoBackupCheckMark = kotlin.time.TimeSource.Monotonic.markNow()
        try {
            val encCfg = repository.loadBackupEncryptionConfig()
            controller.setEncryptionConfig(encCfg)
            val customDir = repository.getSetting("auto_backup_dir")?.trim().orEmpty()
            controller.setAutoBackupDirectory(customDir.ifBlank { null })

            val enabled = repository.getSetting("auto_backup_enabled")
                ?.trim()
                ?.toBooleanStrictOrNull() ?: true
            if (enabled && (customDir.isEmpty() || encCfg != null)) {
                val intervalHours = (repository.getSetting("auto_backup_interval_hours")
                    ?.trim()
                    ?.toIntOrNull() ?: 24).coerceIn(1, 720)
                val maxRetained = (repository.getSetting("auto_backup_max_retained")
                    ?.trim()
                    ?.toIntOrNull() ?: 14).coerceIn(1, 365)
                val includeWarehouse = repository.isBackupIncludeWarehouseEnabled()
                val res = controller.ensureScheduledAutoBackup(
                    intervalHours = intervalHours,
                    maxRetained = maxRetained,
                    includeWarehouseDatabases = includeWarehouse,
                )
                val info = res.getOrNull()
                if (info != null && info.isEncrypted) {
                    val topo = controller.classifyDirectoryTopology(customDir.ifBlank { null })
                    if (
                        topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                        topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                    ) {
                        val writtenParent = java.io.File(info.path).parentFile?.canonicalFile
                        val defaultParent = java.io.File(controller.defaultAutoBackupDirectoryPath).canonicalFile
                        if (writtenParent != defaultParent) {
                            repository.recordExternalEncryptedBackupEpochMs(info.modifiedAtEpochMillis)
                        }
                    }
                }
            }

            if (
                repository.isStorefrontVaultEnabled() &&
                encCfg != null &&
                !baseUrl.isNullOrBlank() &&
                !token.isNullOrBlank()
            ) {
                val lastVaultMs = repository.getVaultLastUploadedEpochMs() ?: 0L
                val nowMs = System.currentTimeMillis()
                if ((nowMs - lastVaultMs) >= 24L * 3_600_000L) {
                    val tempVaultFile = java.nio.file.Files.createTempFile("omnix-vault-", ".omnixbak").toFile()
                    try {
                        val snapRes = controller.createBackup(
                            destinationPath = tempVaultFile.absolutePath,
                            encrypt = true,
                            includeWarehouseDatabases = false,
                        )
                        if (snapRes.isSuccess && tempVaultFile.exists()) {
                            val bytes = tempVaultFile.readBytes()
                            val upRes = apiClient.uploadVaultBackup(
                                baseUrl = baseUrl,
                                token = token,
                                encryptedBytes = bytes,
                                sha256Hex = sha256Hex(bytes),
                                keyFingerprint = encCfg.keyFingerprint,
                            )
                            if (upRes.isSuccess) {
                                val doneMs = System.currentTimeMillis()
                                repository.recordVaultLastUploadedEpochMs(doneMs)
                                repository.recordExternalEncryptedBackupEpochMs(doneMs)
                            }
                        }
                    } finally {
                        tempVaultFile.delete()
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    internal suspend fun pushSyncHeartbeat(
        baseUrl: String,
        token: String,
        syncStatus: String = "ok",
        lastSummary: String? = null,
        lastError: String? = null,
        notifyGeneration: Boolean = true,
    ) {
        try {
            val listings = repository.getAllListings()
            var activeCount = 0
            var reservedCount = 0
            var soldCount = 0
            for (listing in listings) {
                when (listing.listing_status.uppercase()) {
                    "ACTIVE" -> activeCount++
                    "RESERVED" -> reservedCount++
                    "SOLD" -> soldCount++
                }
            }
            val customersCount = repository.getAllStorefrontCustomers().size
            val ordersCount = repository.getAllStorefrontOrders()
                .count { !it.status.equals("CHECKOUT_LOCK", ignoreCase = true) }
            val cmsDirty = repository.isStorefrontConfigDirty()
            val pollIntervalSeconds = (repository.getSetting("storefront_sync_interval")?.toIntOrNull()
                ?: currentLoopIntervalSeconds).coerceIn(5, 3600)
            val daemonActive = repository.isDaemonServiceActive() || (syncJob?.isActive == true)
            val lastBackupAt = try {
                backupController?.listLocalBackups()
                    ?.maxByOrNull { it.modifiedAtEpochMillis }
                    ?.modifiedAtEpochMillis
                    ?.takeIf { it > 0L }
                    ?.let { java.time.Instant.ofEpochMilli(it).toString() }
            } catch (_: Exception) {
                null
            }
            val backupHealth = try {
                backupController?.computeBackupHealth(
                    lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
                    vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
                )
            } catch (_: Exception) {
                null
            }

            val res = apiClient.postSyncHeartbeat(
                baseUrl = baseUrl,
                token = token,
                request = SyncHeartbeatRequest(
                    syncedAt = BackofficeRepository.currentIsoTimestamp(),
                    pollIntervalSeconds = pollIntervalSeconds,
                    daemonActive = daemonActive,
                    syncStatus = if (syncStatus.equals("error", ignoreCase = true)) "error" else "ok",
                    lastSummary = lastSummary,
                    lastError = lastError,
                    cmsDirty = cmsDirty,
                    activeListings = activeCount,
                    reservedListings = reservedCount,
                    soldListings = soldCount,
                    customersCount = customersCount,
                    ordersCount = ordersCount,
                    lastBackupAt = lastBackupAt,
                    localBackupStatus = backupHealth?.localSnapshotStatus,
                    offPcBackupStatus = backupHealth?.offPcStatus,
                    lastOffPcBackupAt = backupHealth?.offPcLastBackupAtEpochMs?.let {
                        java.time.Instant.ofEpochMilli(it).toString()
                    },
                    backupEncrypted = backupHealth?.isEncryptionConfigured,
                ),
            )
            if (res.isSuccess && notifyGeneration) {
                _syncGeneration.value += 1L
            }
        } catch (_: Exception) {
        }
    }

    suspend fun checkStorefrontPulseIntegrity(
        baseUrl: String,
        token: String,
        force: Boolean = false,
    ) {
        if (!force && hasDoneFirstPulseCheck && lastPulseCheckTime.elapsedNow().inWholeSeconds < 30) return
        hasDoneFirstPulseCheck = true
        lastPulseCheckTime = kotlin.time.TimeSource.Monotonic.markNow()
        try {
            val healthRes = apiClient.getHealth(baseUrl, token)
            if (healthRes.isSuccess) {
                val metrics = healthRes.getOrNull()?.metrics
                if (metrics != null) {
                    if (metrics.integrity.email.status == "error" && metrics.integrity.email.failedCount > lastEmailErrorAlertCount) {
                        lastEmailErrorAlertCount = metrics.integrity.email.failedCount
                        onNotification?.invoke(
                            StorefrontNotification(
                                title = "Storefront Email Alert",
                                message = "Email relay error detected (${metrics.integrity.email.failedCount} failures). Check SMTP settings.",
                                type = StorefrontNotificationType.WARNING,
                            )
                        )
                    }
                    if (metrics.integrity.listingsMissingImages > 0 && metrics.integrity.listingsMissingImages != lastMissingImagesAlerted) {
                        lastMissingImagesAlerted = metrics.integrity.listingsMissingImages
                        onNotification?.invoke(
                            StorefrontNotification(
                                title = "Storefront Integrity Alert",
                                message = "${metrics.integrity.listingsMissingImages} active listings are missing image files on Storefront.",
                                type = StorefrontNotificationType.WARNING,
                            )
                        )
                    }
                    val syncMetrics = metrics.backofficeSync
                    if (syncMetrics?.status == "drift_detected") {
                        val summary = syncMetrics.driftSummary?.takeIf { it.isNotBlank() }
                            ?: "Storefront and BackOffice entity counts differ."
                        if (summary != lastDriftSummaryAlerted) {
                            lastDriftSummaryAlerted = summary
                            onNotification?.invoke(
                                StorefrontNotification(
                                    title = "Storefront Parity Drift",
                                    message = summary,
                                    type = StorefrontNotificationType.WARNING,
                                )
                            )
                        }
                    } else if (syncMetrics != null) {
                        lastDriftSummaryAlerted = null
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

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
                        // Resilient polling continues on next tick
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
                                _syncGeneration.value += 1L
                                sseTrigger.trySend(Unit)
                            }
                        }
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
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

    private suspend fun resolveHumanItemLabel(
        inventoryItemId: String?,
        payloadJson: String? = null,
        sku: String? = null,
    ): String {
        val listing = inventoryItemId?.takeIf { it.isNotBlank() }?.let { repository.getListing(it) }
        val whItem = inventoryItemId?.takeIf { it.isNotBlank() }?.let {
            try {
                warehouseGateway.getItemById(it)
            } catch (_: Exception) {
                null
            }
        }
        return whItem?.toDisplayLabel(fallbackSku = sku ?: listing?.sku)
            ?: extractPayloadDescription(payloadJson, json)
            ?: listing?.toDerivedDescription(json)
            ?: sku?.takeIf { it.isNotBlank() }
            ?: listing?.sku?.takeIf { it.isNotBlank() }
            ?: "item"
    }
}
