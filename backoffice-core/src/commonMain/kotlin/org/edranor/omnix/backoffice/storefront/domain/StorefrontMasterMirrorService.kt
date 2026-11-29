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

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

class StorefrontMasterMirrorService(
    private val apiClient: StorefrontApiClient,
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val backupController: DatabaseBackupController?,
    private val syncGeneration: MutableStateFlow<Long>,
    private val customers: MutableStateFlow<List<StorefrontCustomerDto>>,
    private val orders: MutableStateFlow<List<StorefrontOrderDto>>,
    private val isSyncLoopActive: () -> Boolean,
    private val currentLoopIntervalSeconds: () -> Int,
    private val onNotification: () -> ((StorefrontNotification) -> Unit)?,
) {
    private var lastAutoBackupCheckMark: kotlin.time.TimeMark? = null
    private var lastKeyRotationCheckMark: kotlin.time.TimeMark? = null
    private var lastPulseCheckTime = kotlin.time.TimeSource.Monotonic.markNow()
    private var hasDoneFirstPulseCheck = false
    private var lastEmailErrorAlertCount = 0
    private var lastMissingImagesAlerted = 0
    private var lastDriftSummaryAlerted: String? = null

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
                runCatchingNonFatal("StorefrontMasterMirror", "Failed to restore ${missingOnRemote.size} local customer(s) to Storefront", Unit) {
                    apiClient.restoreCustomers(baseUrl, token, missingOnRemote)
                }
            }
            customers.value = merged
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
                runCatchingNonFatal("StorefrontMasterMirror", "Failed to restore ${missingOnRemote.size} local order(s) to Storefront", Unit) {
                    apiClient.restoreOrders(baseUrl, token, missingOnRemote)
                }
            }
            orders.value = merged
            return Result.success(merged)
        }
        return res
    }

    fun extractCmsImageHashes(payload: StorefrontConfigPayload): Set<String> {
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
                val customizedExisting = existing?.takeIf {
                    it.branding.storeName != "Omnix Storefront" ||
                        it.aboutPage.bodyMarkdown.isNotBlank() ||
                        it.termsPage.termsMarkdown.isNotBlank()
                }
                val activeCfg = if (isRemoteFactoryDefault && customizedExisting != null) {
                    customizedExisting
                } else {
                    repository.saveStorefrontConfigSnapshot(remoteCfg)
                    remoteCfg
                }
                for (hash in extractCmsImageHashes(activeCfg)) {
                    if (repository.getCmsAssetBytes(hash) == null) {
                        val bytes = apiClient.fetchImageBytes(baseUrl, hash)
                            .getOrWarn("StorefrontMasterMirror", "Failed to fetch CMS image $hash")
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
        reconcileCatalog: suspend (String, String, List<WarehouseItemSummary>?) -> Result<Int>,
        publishStagedWarehouseItems: suspend (String, String, List<WarehouseItemSummary>?) -> Result<Int>,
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
            runCatchingNonFatal("StorefrontMasterMirror", "Failed to load warehouse items during storefront restore", emptyList()) {
                warehouseGateway.getItemsForSale()
            }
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

        syncGeneration.update { it + 1L }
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

    suspend fun maybeRunScheduledAutoBackup(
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
            val customDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim().orEmpty()
            controller.setAutoBackupDirectory(customDir.ifBlank { null })

            val enabled = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED)
                ?.trim()
                ?.toBooleanStrictOrNull() ?: true
            if (enabled && (customDir.isEmpty() || encCfg != null)) {
                val intervalHours = (repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS)
                    ?.trim()
                    ?.toIntOrNull() ?: 24).coerceIn(1, 720)
                val maxRetained = (repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED)
                    ?.trim()
                    ?.toIntOrNull() ?: 14).coerceIn(1, 365)
                val includeWarehouse = repository.isBackupIncludeWarehouseEnabled()
                val res = controller.ensureScheduledAutoBackup(
                    intervalHours = intervalHours,
                    maxRetained = maxRetained,
                    includeWarehouseDatabases = includeWarehouse,
                )
                val info = res.getOrWarn("StorefrontMasterMirror", "Scheduled auto-backup failed")
                if (info != null && info.isEncrypted) {
                    val topo = controller.classifyDirectoryTopology(customDir.ifBlank { null })
                    if (
                        topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                        topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                    ) {
                        val writtenParent = org.edranor.omnix.backoffice.platform.PlatformFiles.parentCanonicalPath(info.path)
                        val defaultParent = org.edranor.omnix.backoffice.platform.PlatformFiles.canonicalPath(controller.defaultAutoBackupDirectoryPath)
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
                val nowMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
                if ((nowMs - lastVaultMs) >= 24L * 3_600_000L) {
                    val tempVaultPath = PlatformFiles.createTempFile("omnix-vault-", ".omnixbak")
                    try {
                        val snapRes = controller.createBackup(
                            destinationPath = tempVaultPath,
                            encrypt = true,
                            includeWarehouseDatabases = false,
                        )
                        if (snapRes.isSuccess && PlatformFiles.exists(tempVaultPath)) {
                            val bytes = PlatformFiles.readBytes(tempVaultPath)
                            val upRes = apiClient.uploadVaultBackup(
                                baseUrl = baseUrl,
                                token = token,
                                encryptedBytes = bytes,
                                sha256Hex = sha256Hex(bytes),
                                keyFingerprint = encCfg.keyFingerprint,
                            )
                            if (upRes.isSuccess) {
                                val doneMs = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis()
                                repository.recordVaultLastUploadedEpochMs(doneMs)
                                repository.recordExternalEncryptedBackupEpochMs(doneMs)
                            }
                        }
                    } finally {
                        PlatformFiles.deleteIfExists(tempVaultPath)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("StorefrontMasterMirror", "Scheduled auto-backup or vault upload failed: ${e.message ?: e::class.simpleName}", e)
        }
    }

    suspend fun maybeRunScheduledApiKeyRotation(
        baseUrl: String,
        token: String,
        forceCheck: Boolean = false,
    ): String? {
        val cleanUrl = baseUrl.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) return null

        val intervalDays = repository.getSetting(BackofficeSettingKeys.STOREFRONT_KEY_AUTO_ROTATE_DAYS)
            ?.trim()
            ?.toIntOrNull()
            ?: 0
        if (intervalDays <= 0) return null

        val lastCheck = lastKeyRotationCheckMark
        if (!forceCheck && lastCheck != null && lastCheck.elapsedNow().inWholeMinutes < 60) {
            return null
        }
        lastKeyRotationCheckMark = kotlin.time.TimeSource.Monotonic.markNow()

        return try {
            val status = apiClient.getApiKeysStatus(cleanUrl, cleanToken, ensurePulseKey = false)
                .getOrWarn("StorefrontMasterMirror", "Scheduled API key status check failed")
                ?: return null

            val serverRotatedAt = status.storefrontKeyRotatedAt?.trim()?.takeIf { it.isNotEmpty() }
            val localRotatedAt = repository.getSetting(BackofficeSettingKeys.STOREFRONT_KEY_LAST_ROTATED_AT)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val effectiveRotatedAt = serverRotatedAt ?: localRotatedAt
            val isDue = when {
                status.storefrontKeySource != "database" -> true
                effectiveRotatedAt == null -> true
                else -> {
                    val rotatedDate = effectiveRotatedAt.take(10)
                    val ageDays = PlatformTime.daysBetweenLocalDates(rotatedDate, PlatformTime.currentLocalDateIso())
                    ageDays != null && ageDays >= intervalDays
                }
            }
            if (!isDue) return null

            val randomBytes = PlatformCrypto.secureRandomBytes(32)
            val candidateKey = "omnix_sk_" + randomBytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
            val rotateRes = apiClient.rotateApiKey(
                baseUrl = cleanUrl,
                token = cleanToken,
                target = "storefront",
                newKey = candidateKey,
                graceSeconds = AUTO_ROTATION_GRACE_SECONDS,
            )

            val committedKey = if (rotateRes.isSuccess) {
                rotateRes.getOrThrow().storefrontApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
            } else {
                val probeRes = apiClient.getApiKeysStatus(cleanUrl, candidateKey, ensurePulseKey = false)
                if (probeRes.isSuccess) {
                    candidateKey
                } else {
                    BackofficeLogger.warn(
                        "StorefrontMasterMirror",
                        "Scheduled Storefront API key auto-rotation failed: ${rotateRes.exceptionOrNull()?.message}",
                    )
                    return null
                }
            }

            val rotatedTimestamp = (if (rotateRes.isSuccess) rotateRes.getOrThrow().rotatedAt else null)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: PlatformTime.currentIsoTimestamp()
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, committedKey)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_KEY_LAST_ROTATED_AT, rotatedTimestamp)
            BackofficeLogger.debug(
                "StorefrontMasterMirror",
                "Auto-rotated Storefront API key (interval=${intervalDays}d, grace=${AUTO_ROTATION_GRACE_SECONDS}s).",
            )
            committedKey
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn(
                "StorefrontMasterMirror",
                "Scheduled Storefront API key auto-rotation failed: ${e.message ?: e::class.simpleName}",
                e,
            )
            null
        }
    }

    companion object {
        const val AUTO_ROTATION_GRACE_SECONDS = 300
    }

    suspend fun pushSyncHeartbeat(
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
                when (BackofficeListingStatus.fromRaw(listing.listing_status)) {
                    BackofficeListingStatus.ACTIVE -> activeCount++
                    BackofficeListingStatus.RESERVED -> reservedCount++
                    BackofficeListingStatus.SOLD -> soldCount++
                    else -> Unit
                }
            }
            val customersCount = repository.getAllStorefrontCustomers().size
            val ordersCount = repository.getAllStorefrontOrders()
                .count { !it.status.equals("CHECKOUT_LOCK", ignoreCase = true) }
            val cmsDirty = repository.isStorefrontConfigDirty()
            val pollIntervalSeconds = (repository.getSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL)?.toIntOrNull()
                ?: currentLoopIntervalSeconds()).coerceIn(5, 3600)
            val daemonActive = repository.isDaemonServiceActive() || isSyncLoopActive()
            val lastBackupAt = runCatchingNonFatal("StorefrontMasterMirror", "Failed to read local backup list for sync heartbeat", null) {
                backupController?.listLocalBackups()
                    ?.maxByOrNull { it.modifiedAtEpochMillis }
                    ?.modifiedAtEpochMillis
                    ?.takeIf { it > 0L }
                    ?.let { org.edranor.omnix.backoffice.platform.PlatformTime.formatEpochMillisIso(it) }
            }
            val backupHealth = runCatchingNonFatal("StorefrontMasterMirror", "Failed to compute backup health for sync heartbeat", null) {
                backupController?.computeBackupHealth(
                    lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
                    vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
                )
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
                        org.edranor.omnix.backoffice.platform.PlatformTime.formatEpochMillisIso(it)
                    },
                    backupEncrypted = backupHealth?.isEncryptionConfigured,
                ),
            )
            if (res.isSuccess && notifyGeneration) {
                syncGeneration.update { it + 1L }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("StorefrontMasterMirror", "Failed to push sync heartbeat: ${e.message ?: e::class.simpleName}", e)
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
                val metrics = healthRes.getOrThrow().metrics
                if (metrics != null) {
                    if (metrics.integrity.email.status == "error" && metrics.integrity.email.failedCount > lastEmailErrorAlertCount) {
                        lastEmailErrorAlertCount = metrics.integrity.email.failedCount
                        onNotification()?.invoke(
                            StorefrontNotification(
                                title = "Storefront Email Alert",
                                message = "Email relay error detected (${metrics.integrity.email.failedCount} failures). Check SMTP settings.",
                                type = StorefrontNotificationType.WARNING,
                            )
                        )
                    }
                    if (metrics.integrity.listingsMissingImages > 0 && metrics.integrity.listingsMissingImages != lastMissingImagesAlerted) {
                        lastMissingImagesAlerted = metrics.integrity.listingsMissingImages
                        onNotification()?.invoke(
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
                            onNotification()?.invoke(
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("StorefrontMasterMirror", "Storefront pulse integrity check failed: ${e.message ?: e::class.simpleName}", e)
        }
    }
}
