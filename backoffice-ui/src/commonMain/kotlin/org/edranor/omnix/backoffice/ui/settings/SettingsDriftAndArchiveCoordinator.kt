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

import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformFiles

internal class SettingsDriftAndArchiveCoordinator(
    private val engine: BackofficeEngine,
    private val capabilities: ClientCapabilities = ClientCapabilities(),
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<DriftAndArchiveState>,
    private val connectivityState: StateFlow<ConnectivitySettingsState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val onMirrorCountsUpdated: (customerCount: Long, orderCount: Long) -> Unit,
) {
    fun runDriftAudit() {
        scope.launch {
            state.update { it.copy(isAuditing = true, auditIssues = emptyList()) }
            val url = connectivityState.value.storefrontUrl
            val token = connectivityState.value.storefrontToken

            val res = engine.getRemoteListings(url, token, status = "all")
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
            val warehouseById = if (remoteItemIds.isNotEmpty() && engine.isWarehouseAvailable()) {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "SettingsDriftAudit",
                    "Failed to batch-load ${remoteItemIds.size} warehouse item(s) for drift audit",
                    emptyMap(),
                ) {
                    engine.getWarehouseItemsByIds(remoteItemIds)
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
                    val activeReservation = engine.getReservationForInventoryItem(itemId)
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

    fun openItemInOmnix(inventoryItemId: String?, sku: String? = null) {
        scope.launch {
            val res = engine.openItemInOmnix(
                inventoryItemId = inventoryItemId,
                sku = sku,
                edit = true,
            )
            if (res.isSuccess) {
                val label = res.getOrThrow().title?.takeIf { it.isNotBlank() }?.let { "\"$it\"" } ?: "item"
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Opened $label in Omnix Desktop.",
                    isError = false,
                )
            } else {
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = res.exceptionOrNull()?.message ?: "Failed to open item in Omnix Desktop.",
                    isError = true,
                )
            }
        }
    }

    fun reconcileCatalog() {
        scope.launch {
            state.update { it.copy(isAuditing = true) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Reconciling catalog with Storefront & Omnix DB...",
                isError = false,
            )
            val url = connectivityState.value.storefrontUrl
            val token = connectivityState.value.storefrontToken
            val result = engine.reconcileCatalog(url, token)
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
                        val res = engine.pushRemoteStatusUpdate(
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
                            engine.updateListingStatus(
                                inventoryItemId = issue.inventoryItemId,
                                listingStatus = issue.remoteStatus,
                                askingPrice = issue.localPrice,
                                lastSyncedAt = engine.currentIsoTimestamp(),
                            )
                            engine.updateWarehouseStorefrontTracking(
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
                    val res = engine.pushRemoteStatusUpdate(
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
                            engine.transitionToEnded(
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
                    val res = engine.pushRemoteStatusUpdate(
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
                            engine.transitionToActive(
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
                val mirrorSummary = engine.importOcfArchiveToLocalMirror(rawJson)
                val parsed = mirrorSummary.parsed
                if (!capabilities.isRemoteEngine) {
                    engine.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, absPath)
                }

                val custCount = engine.countStorefrontCustomers()
                val ordCount = engine.countStorefrontOrders()
                onMirrorCountsUpdated(custCount, ordCount)

                val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.trim().orEmpty()
                val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)?.trim().orEmpty()
                val canPushRemote = baseUrl.isNotBlank() &&
                    !baseUrl.contains("example.com", ignoreCase = true) &&
                    token.isNotBlank()

                if (canPushRemote) {
                    val remoteRes = engine.importOcfArchiveRemote(baseUrl, token, rawJson)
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
                    engine.pushSyncHeartbeat(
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
            } catch (e: CancellationException) {
                throw e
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
                if (capabilities.isRemoteEngine) {
                    val isZipFileTarget = expandedDir.endsWith(".zip", ignoreCase = true)
                    if (!isZipFileTarget && PlatformFiles.exists(expandedDir) && !PlatformFiles.isDirectory(expandedDir)) {
                        state.update { it.copy(isExportingShopData = false) }
                        feedbackState.value = SettingsFeedbackState(
                            feedbackMessage = "Export destination must be a .zip file or folder, not an existing file.",
                            isError = true,
                        )
                        return@launch
                    }
                    val payload = engine.exportShopDataZipBytes(
                        includeImages = stateSnapshot.shopExportIncludeImages,
                    ).getOrThrow()
                    val outputFilePath = if (isZipFileTarget) {
                        expandedDir
                    } else {
                        if (!PlatformFiles.exists(expandedDir)) {
                            PlatformFiles.mkdirs(expandedDir)
                        }
                        PlatformFiles.resolveChild(expandedDir, payload.fileName)
                    }
                    PlatformFiles.writeBytes(outputFilePath, payload.zipBytes)
                    val savedPath = PlatformFiles.absolutePath(outputFilePath)
                    val imgPart = if (payload.imageCount > 0) ", ${payload.imageCount} image(s)" else ""
                    state.update { it.copy(isExportingShopData = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Open Shop Data exported to $savedPath (${payload.productCount} item(s), ${payload.customerCount} customer(s), ${payload.orderCount} order(s), ${payload.pageCount} page(s)$imgPart).",
                        isError = false,
                    )
                } else {
                    val result = engine.exportShopData(
                        ShopExportOptions(
                            outputDirectory = expandedDir,
                            includeImages = stateSnapshot.shopExportIncludeImages,
                            createZipArchive = stateSnapshot.shopExportCreateZip,
                        ),
                    )
                    engine.setSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH, expandedDir)
                    val imgPart = if (result.imageCount > 0) ", ${result.imageCount} image(s)" else ""
                    state.update { it.copy(isExportingShopData = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Open Shop Data exported to ${result.outputPath} (${result.productCount} item(s), ${result.customerCount} customer(s), ${result.orderCount} order(s), ${result.pageCount} page(s)$imgPart).",
                        isError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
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
