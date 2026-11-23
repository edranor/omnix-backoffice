package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.export.ShopDataExporter
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.ListingPricing
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class SettingsDriftAndArchiveCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<DriftAndArchiveState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val onMirrorCountsUpdated: (customerCount: Long, orderCount: Long) -> Unit,
) {
    internal val lifecycleCoordinator = ListingLifecycleCoordinator(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
    )

    fun runDriftAudit() {
        scope.launch {
            state.update { it.copy(isAuditing = true, auditIssues = emptyList()) }
            val url = connectivityState.value.storefrontUrl
            val token = connectivityState.value.storefrontToken

            val res = apiClient.getListings(url, token, status = "all")
            if (res.isFailure) {
                state.update { it.copy(isAuditing = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Audit failed: Could not retrieve listings from storefront (${res.exceptionOrNull()?.message})",
                    isError = true,
                )
                return@launch
            }

            val remoteListings = res.getOrThrow()
            val issues = mutableListOf<AuditIssue>()
            val remoteItemIds = remoteListings.mapNotNull { it.inventoryItemId?.takeIf(String::isNotBlank) }.distinct()
            val warehouseById = if (remoteItemIds.isNotEmpty() && warehouseGateway.isAvailable()) {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "SettingsDriftAudit",
                    "Failed to batch-load ${remoteItemIds.size} warehouse item(s) for drift audit",
                    emptyMap(),
                ) {
                    warehouseGateway.getItemsByIds(remoteItemIds)
                }
            } else {
                emptyMap()
            }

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
                            description = "Listing on storefront is missing a local item link.",
                        ),
                    )
                    continue
                }

                // Check local warehouse (batch-loaded)
                val warehouseItem = warehouseById[itemId]
                if (warehouseItem == null) {
                    issues.add(
                        AuditIssue(
                            issueType = AuditIssueType.ORPHAN_LISTING,
                            storefrontListingId = remote.storefrontListingId,
                            inventoryItemId = itemId,
                            sku = remote.sku,
                            title = remote.item?.title ?: "Orphan Item",
                            remotePrice = remote.pricing?.askingPrice,
                            localPrice = null,
                            remoteStatus = remote.status,
                            description = "Remote listing (${remote.sku ?: remote.item?.title ?: "unassigned"}) is not found in Omnix DB.",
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
                            description = "Price mismatch: Remote ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(remPrice)} vs Local ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(locPrice)}",
                        ),
                    )
                }

                // Check Ghost Holds
                if (BackofficeListingStatus.fromRaw(remote.status) == BackofficeListingStatus.RESERVED) {
                    val activeReservation = repository.getReservationForInventoryItem(itemId)
                    if (activeReservation == null || activeReservation.status != ReservationStatus.PENDING_PAYMENT.name) {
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
                                description = "Item marked ON HOLD on storefront without an active backoffice hold.",
                            ),
                        )
                    }
                }
            }

            state.update { it.copy(isAuditing = false, auditIssues = issues) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Audit complete. Found ${issues.size} integrity issues.",
                isError = false,
            )
        }
    }

    fun reconcileCatalog() {
        if (orchestrator == null) return
        scope.launch {
            state.update { it.copy(isAuditing = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Reconciling catalog with Storefront & Omnix DB...",
                isError = false,
            )
            val url = connectivityState.value.storefrontUrl
            val token = connectivityState.value.storefrontToken
            val result = orchestrator.catalogSyncService.reconcileCatalog(url, token)
            if (result.isSuccess) {
                val count = result.getOrThrow()
                state.update { it.copy(isAuditing = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Catalog reconciliation complete: $count listings synchronized.",
                    isError = false,
                )
            } else {
                state.update { it.copy(isAuditing = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Reconciliation failed: ${result.exceptionOrNull()?.message}",
                    isError = true,
                )
            }
        }
    }

    fun resolveAuditIssue(issue: AuditIssue, action: String) {
        scope.launch {
            val url = connectivityState.value.storefrontUrl
            val token = connectivityState.value.storefrontToken

            when (action) {
                "RE_SYNC_PRICE" -> {
                    if (issue.localPrice != null && issue.inventoryItemId != null) {
                        val res = lifecycleCoordinator.pushRemoteStatusUpdate(
                            org.edranor.omnix.backoffice.storefront.domain.PushRemoteStatusUpdateRequest(
                                inventoryItemId = issue.inventoryItemId,
                                targetStatus = issue.remoteStatus,
                                fallbackStorefrontId = issue.storefrontListingId,
                                fallbackSku = issue.sku ?: "SKU",
                                fallbackTitle = issue.title,
                                fallbackPrice = issue.localPrice,
                                baseUrlOverride = url,
                                tokenOverride = token,
                            ),
                        )
                        if (res?.isSuccess == true) {
                            repository.updateListingStatus(
                                inventoryItemId = issue.inventoryItemId,
                                listingStatus = issue.remoteStatus,
                                askingPrice = issue.localPrice,
                                lastSyncedAt = BackofficeRepository.currentIsoTimestamp(),
                            )
                            warehouseGateway.updateStorefrontTracking(
                                inventoryItemId = issue.inventoryItemId,
                                storefrontListingId = issue.storefrontListingId,
                                sku = issue.sku,
                                status = issue.remoteStatus,
                                askingPrice = issue.localPrice,
                                showcaseUrl = null,
                            )
                            state.update { current ->
                                current.copy(
                                    auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                                )
                            }
                            feedbackState.value = SettingsFeedbackState(
                                feedbackMessage = "Price re-synced to ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(issue.localPrice)} for ${issue.title}.",
                                isError = false,
                            )
                        }
                    }
                }
                "FORCE_TAKEDOWN" -> {
                    val res = lifecycleCoordinator.pushRemoteStatusUpdate(
                        org.edranor.omnix.backoffice.storefront.domain.PushRemoteStatusUpdateRequest(
                            inventoryItemId = issue.inventoryItemId ?: "ORPHAN",
                            targetStatus = "INACTIVE",
                            fallbackStorefrontId = issue.storefrontListingId,
                            fallbackSku = issue.sku ?: "SKU",
                            fallbackTitle = issue.title,
                            fallbackPrice = issue.remotePrice ?: 0.0,
                            baseUrlOverride = url,
                            tokenOverride = token,
                        ),
                    )
                    if (res?.isSuccess == true) {
                        if (!issue.inventoryItemId.isNullOrBlank()) {
                            lifecycleCoordinator.transitionToEnded(
                                org.edranor.omnix.backoffice.storefront.domain.TransitionToEndedRequest(
                                    inventoryItemId = issue.inventoryItemId,
                                    storefrontListingIdOverride = issue.storefrontListingId,
                                    syncRemote = false,
                                ),
                            )
                        }
                        state.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                            )
                        }
                        feedbackState.value = SettingsFeedbackState(
                            feedbackMessage = "Listing ${issue.sku?.takeIf { it.isNotBlank() } ?: issue.title} forced inactive.",
                            isError = false,
                        )
                    }
                }
                "RELEASE_GHOST_HOLD" -> {
                    val itemId = issue.inventoryItemId
                    val res = lifecycleCoordinator.pushRemoteStatusUpdate(
                        org.edranor.omnix.backoffice.storefront.domain.PushRemoteStatusUpdateRequest(
                            inventoryItemId = itemId ?: "",
                            targetStatus = BackofficeListingStatus.ACTIVE.name,
                            fallbackStorefrontId = issue.storefrontListingId,
                            fallbackSku = issue.sku ?: "SKU",
                            fallbackTitle = issue.title,
                            fallbackPrice = issue.localPrice ?: issue.remotePrice ?: 0.0,
                            baseUrlOverride = url,
                            tokenOverride = token,
                        ),
                    )
                    if (res?.isSuccess == true) {
                        if (!itemId.isNullOrBlank()) {
                            lifecycleCoordinator.transitionToActive(
                                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                                    inventoryItemId = itemId,
                                    fallbackStorefrontId = issue.storefrontListingId,
                                    fallbackSku = issue.sku,
                                    fallbackTitle = issue.title,
                                    fallbackPrice = issue.localPrice ?: issue.remotePrice,
                                    syncRemote = false,
                                ),
                            )
                        }
                        state.update { current ->
                            current.copy(
                                auditIssues = current.auditIssues.filter { it.storefrontListingId != issue.storefrontListingId },
                            )
                        }
                        feedbackState.value = SettingsFeedbackState(
                            feedbackMessage = "Ghost hold released: Listing restored to ACTIVE.",
                            isError = false,
                        )
                    }
                }
            }
        }
    }

    fun importOcfArchive(customPath: String? = null, onImported: (() -> Unit)? = null) {
        scope.launch {
            val rawInput = (customPath ?: state.value.ocfImportPath).trim()
            val targetPath = expandUserHomePath(rawInput)
            if (targetPath.isBlank() || !PlatformFiles.exists(targetPath) || !PlatformFiles.isFile(targetPath)) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "OCF import file not found at: ${targetPath.ifBlank { "(none)" }}",
                    isError = true,
                )
                return@launch
            }

            val absPath = PlatformFiles.absolutePath(targetPath)
            state.update {
                it.copy(
                    isImportingArchive = true,
                    ocfImportPath = absPath,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Importing Omnix Common Format (OCF) commerce data...",
                isError = false,
            )

            try {
                val rawJson = PlatformFiles.readText(targetPath)
                val existingListingsBySku = repository.getAllListings().associateBy { it.sku }
                val mirrorSummary = OcfArchiveParser.applyToLocalMirror(
                    rawJson = rawJson,
                    warehouseGateway = warehouseGateway,
                    existingListingsBySku = existingListingsBySku,
                    existingConfig = repository.getStorefrontConfigSnapshot(),
                    upsertCustomers = { repository.upsertStorefrontCustomers(it) },
                    upsertOrders = { repository.upsertStorefrontOrders(it) },
                    saveConfig = { repository.saveStorefrontConfigSnapshot(it) },
                )
                val parsed = mirrorSummary.parsed
                orchestrator?.reloadLocalMirrors()
                repository.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, absPath)

                val custCount = repository.countStorefrontCustomers()
                val ordCount = repository.countStorefrontOrders()
                onMirrorCountsUpdated(custCount, ordCount)

                val baseUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.trim().orEmpty()
                val token = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)?.trim().orEmpty()
                val canPushRemote = baseUrl.isNotBlank() &&
                    !baseUrl.contains("example.com", ignoreCase = true) &&
                    token.isNotBlank()

                if (canPushRemote) {
                    val remoteRes = apiClient.importOcfArchive(baseUrl, token, rawJson)
                    if (remoteRes.isFailure) {
                        state.update { it.copy(isImportingArchive = false) }
                        feedbackState.value = SettingsFeedbackState(
                            feedbackMessage = "Imported +${parsed.customers.size} customer(s) and +${parsed.orders.size} order(s) into local BackOffice mirror, but Storefront push failed: ${remoteRes.exceptionOrNull()?.message}",
                            isError = false,
                        )
                        onImported?.invoke()
                        return@launch
                    }
                    val summary = remoteRes.getOrThrow()
                    orchestrator?.pushSyncHeartbeat(
                        baseUrl = baseUrl,
                        token = token,
                        syncStatus = "ok",
                        lastSummary = "Imported OCF archive",
                    )
                    val pageSuffix = if (summary.updatedPages || mirrorSummary.updatedLocalPages) ", updated CMS pages" else ""
                    state.update { it.copy(isImportingArchive = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "OCF imported! Local mirror: +${parsed.customers.size} customer(s), +${parsed.orders.size} order(s). Storefront: +${summary.importedCustomers} customer(s), +${summary.importedOrders} order(s) (${summary.importedItems} items)$pageSuffix.",
                        isError = false,
                    )
                } else {
                    val pageSuffix = if (mirrorSummary.updatedLocalPages) ", updated local CMS pages" else ""
                    state.update { it.copy(isImportingArchive = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "OCF imported offline into local BackOffice mirror (+${parsed.customers.size} customer(s), +${parsed.orders.size} order(s)$pageSuffix).",
                        isError = false,
                    )
                }
                onImported?.invoke()
            } catch (e: Exception) {
                state.update { it.copy(isImportingArchive = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to import OCF archive: ${e.message}",
                    isError = true,
                )
            }
        }
    }

    fun exportShopData(customDirectory: String? = null) {
        scope.launch {
            val rawDir = (customDirectory ?: state.value.shopExportPath).trim()
            val expandedDir = expandUserHomePath(rawDir)
            if (expandedDir.isBlank()) {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Choose an export destination folder before exporting shop data.",
                    isError = true,
                )
                return@launch
            }

            val stateSnapshot = state.value
            state.update {
                it.copy(
                    isExportingShopData = true,
                    shopExportPath = expandedDir,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Exporting Open Shop Data (OCF, CSVs, and Markdown pages)...",
                isError = false,
            )

            try {
                val exporter = ShopDataExporter(repository = repository, warehouseGateway = warehouseGateway)
                val result = exporter.export(
                    ShopExportOptions(
                        outputDirectory = expandedDir,
                        includeImages = stateSnapshot.shopExportIncludeImages,
                        createZipArchive = stateSnapshot.shopExportCreateZip,
                    ),
                )
                repository.setSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH, expandedDir)
                val imgPart = if (result.imageCount > 0) ", ${result.imageCount} image(s)" else ""
                state.update { it.copy(isExportingShopData = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Open Shop Data exported to ${result.outputPath} (${result.productCount} item(s), ${result.customerCount} customer(s), ${result.orderCount} order(s), ${result.pageCount} page(s)$imgPart).",
                    isError = false,
                )
            } catch (e: Exception) {
                state.update { it.copy(isExportingShopData = false) }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Failed to export shop data: ${e.message}",
                    isError = true,
                )
            }
        }
    }
}
