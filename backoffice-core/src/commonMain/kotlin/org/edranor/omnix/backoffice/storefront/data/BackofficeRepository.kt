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

package org.edranor.omnix.backoffice.storefront.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_cms_asset
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.PlatformLock
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.SkuGenerator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger

data class SaveListingParams(
    val inventoryItemId: String,
    val storefrontListingId: String?,
    val sku: String,
    val targetChannel: String = "DIRECT",
    val channelCustomName: String? = null,
    val externalListingId: String? = null,
    val externalListingUrl: String? = null,
    val showcaseUrl: String? = null,
    val listingStatus: String = "DRAFT",
    val askingPrice: Double? = null,
    val currency: String = "GBP",
    val allowBestOffer: Boolean = false,
    val autoAcceptPrice: Double? = null,
    val minimumOfferPrice: Double? = null,
    val listingTitleOverride: String? = null,
    val sellerNotes: String? = null,
    val payloadJson: String,
    val lastErrorMessage: String? = null,
    val lastSyncedAt: String? = null,
    val createdAt: String? = null,
)

data class SaveInquiryParams(
    val inquiryId: String,
    val inventoryItemId: String?,
    val sku: String?,
    val itemTitle: String?,
    val channel: String = "showcase",
    val senderName: String,
    val senderEmail: String?,
    val message: String,
    val status: String = InquiryStatus.UNREAD.name,
    val sellerReplyNotes: String? = null,
    val receivedAt: String,
)

data class SkuReservationRequest(
    val inventoryItemId: String,
    val categoryPrefix: String,
    val existingSkuForThisItem: String? = null,
)

/**
 * Facade over local BackOffice SQLite persistence, delegating settings, customer/order mirrors,
 * and CMS config/asset storage to focused internal store classes.
 */
class BackofficeRepository(
    private val db: BackofficeDatabase,
) {
    private val queries = db.backofficeDatabaseQueries
    private val json = BackofficeJson.Default
    private val writeLock = PlatformLock()
    private val itemLifecycleMutexStripes = Array(64) { Mutex() }

    private val settingsStore = BackofficeSettingsStore(
        db = db,
        json = json,
        withWriteLock = { block -> withWriteLock(block) },
        transaction = { block -> transaction(block) },
    )
    private val customerOrderStore = BackofficeCustomerOrderStore(
        db = db,
        json = json,
        withWriteLock = { block -> withWriteLock(block) },
        transaction = { block -> transaction(block) },
    )
    private val cmsMirrorStore = BackofficeCmsMirrorStore(
        db = db,
        json = json,
        settingsStore = settingsStore,
        withWriteLock = { block -> withWriteLock(block) },
    )

    init {
        withWriteLock {
            try {
                queries.repairSyncEventTimestamps()
            } catch (e: Exception) {
                BackofficeLogger.warn("BackofficeRepository", "Failed to repair sync event timestamps during init: ${e.message}", e)
            }
            try {
                settingsStore.migratePlaintextSecretSettings()
            } catch (e: Exception) {
                BackofficeLogger.error("BackofficeRepository", "Failed to migrate plaintext secret settings during init: ${e.message}", e)
            }
        }
    }

    fun <T> withWriteLock(block: () -> T): T = writeLock.withLock(block)

    fun transaction(block: () -> Unit) {
        withWriteLock {
            db.transaction {
                block()
            }
        }
    }

    // Listings
    fun getListing(inventoryItemId: String): Storefront_listing? =
        queries.getListingByInventoryItemId(inventoryItemId).executeAsOneOrNull()

    fun getListingByStorefrontId(storefrontListingId: String): Storefront_listing? =
        queries.getListingByStorefrontId(storefrontListingId).executeAsOneOrNull()

    fun getListingBySku(sku: String): Storefront_listing? =
        queries.getListingBySku(sku).executeAsOneOrNull()

    fun getAllListings(): List<Storefront_listing> =
        queries.getAllListings().executeAsList()

    fun getListingsByStatus(status: String): List<Storefront_listing> =
        queries.getListingsByStatus(status).executeAsList()

    fun getMaxSkuNumber(prefix: String): Long? =
        queries.getMaxSkuNumber(prefix).executeAsOneOrNull()?.MAX

    /**
     * Serializes async lifecycle operations (publish, update) for a given [inventoryItemId]
     * across all [org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator]
     * instances sharing this repository.
     */
    suspend fun <T> withItemLifecycleLock(inventoryItemId: String, block: suspend () -> T): T {
        val idx = (inventoryItemId.hashCode() and 0x7fffffff) % itemLifecycleMutexStripes.size
        return itemLifecycleMutexStripes[idx].withLock { block() }
    }

    /**
     * Atomically resolves an existing SKU for [inventoryItemId] or reserves the next unique
     * sequential SKU for [categoryPrefix] inside a write-locked SQLite transaction, preventing
     * check-then-act SKU collisions across concurrent publishers.
     */
    fun reserveOrResolveSku(
        inventoryItemId: String,
        categoryPrefix: String,
        existingSkuForThisItem: String? = null,
    ): String = reserveOrResolveSkusBatch(
        listOf(
            SkuReservationRequest(
                inventoryItemId = inventoryItemId,
                categoryPrefix = categoryPrefix,
                existingSkuForThisItem = existingSkuForThisItem,
            ),
        ),
    ).getValue(inventoryItemId)

    /**
     * Batch variant of [reserveOrResolveSku] that resolves/reserves SKUs for an entire chunk
     * inside a single write-locked SQLite transaction, querying `getMaxSkuNumber` at most once
     * per category prefix.
     */
    fun reserveOrResolveSkusBatch(
        requests: List<SkuReservationRequest>,
    ): Map<String, String> {
        if (requests.isEmpty()) return emptyMap()
        val resolvedByItemId = LinkedHashMap<String, String>(requests.size)
        transaction {
            val highestByPrefix = HashMap<String, Long?>()
            val dirtyPrefixes = HashSet<String>()
            val assignedSkuOwners = HashMap<String, String>()

            fun highestForPrefix(prefix: String): Long? {
                if (highestByPrefix.containsKey(prefix)) return highestByPrefix[prefix]
                val seqKey = "sku_seq_$prefix"
                val maxReserved = queries.getSetting(seqKey).executeAsOneOrNull()?.toLongOrNull()
                val maxInListings = queries.getMaxSkuNumber(prefix).executeAsOneOrNull()?.MAX
                val highest = listOfNotNull(maxInListings, maxReserved).maxOrNull()
                highestByPrefix[prefix] = highest
                return highest
            }

            for (req in requests) {
                val itemId = req.inventoryItemId
                val existingResolved = resolvedByItemId[itemId]
                if (existingResolved != null) continue

                val persistedSku = queries.getListingByInventoryItemId(itemId)
                    .executeAsOneOrNull()
                    ?.sku
                    ?.takeIf { it.isNotBlank() }
                if (persistedSku != null) {
                    resolvedByItemId[itemId] = persistedSku
                    assignedSkuOwners[persistedSku.uppercase()] = itemId
                    continue
                }

                val prefix = req.categoryPrefix
                val candidate = req.existingSkuForThisItem?.trim()?.takeIf { it.isNotBlank() }
                if (candidate != null) {
                    val inBatchOwner = assignedSkuOwners[candidate.uppercase()]
                    val dbOwner = if (inBatchOwner == null) {
                        queries.getListingBySku(candidate).executeAsOneOrNull()?.inventory_item_id
                    } else {
                        null
                    }
                    val owner = inBatchOwner ?: dbOwner
                    if (owner == null || owner == itemId) {
                        val candidateSeq = if (candidate.startsWith("$prefix-")) {
                            SkuGenerator.extractSequenceNumber(candidate)
                        } else {
                            null
                        }
                        if (candidateSeq != null) {
                            val currentHighest = highestForPrefix(prefix)
                            if (currentHighest == null || candidateSeq > currentHighest) {
                                highestByPrefix[prefix] = candidateSeq
                                dirtyPrefixes.add(prefix)
                            }
                        }
                        resolvedByItemId[itemId] = candidate
                        assignedSkuOwners[candidate.uppercase()] = itemId
                        continue
                    }
                }

                val nextSku = SkuGenerator.computeNextSku(prefix, highestForPrefix(prefix))
                val nextSeq = SkuGenerator.extractSequenceNumber(nextSku)
                if (nextSeq != null) {
                    highestByPrefix[prefix] = nextSeq
                    dirtyPrefixes.add(prefix)
                }
                resolvedByItemId[itemId] = nextSku
                assignedSkuOwners[nextSku.uppercase()] = itemId
            }

            for (prefix in dirtyPrefixes) {
                val highest = highestByPrefix[prefix] ?: continue
                val seqKey = "sku_seq_$prefix"
                queries.setSetting(seqKey, highest.toString())
            }
        }
        return resolvedByItemId
    }

    fun saveListing(params: SaveListingParams) {
        val effectiveChannel = org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy.normalizeChannel(params.targetChannel)
        withWriteLock {
            queries.insertOrReplaceListing(
                inventory_item_id = params.inventoryItemId,
                storefront_listing_id = params.storefrontListingId,
                sku = params.sku,
                target_channel = effectiveChannel,
                channel_custom_name = params.channelCustomName,
                external_listing_id = params.externalListingId,
                external_listing_url = params.externalListingUrl,
                showcase_url = params.showcaseUrl,
                listing_status = params.listingStatus,
                asking_price = params.askingPrice,
                currency = params.currency,
                allow_best_offer = if (params.allowBestOffer) 1L else 0L,
                auto_accept_price = params.autoAcceptPrice,
                minimum_offer_price = params.minimumOfferPrice,
                listing_title_override = params.listingTitleOverride,
                seller_notes = params.sellerNotes,
                payload_json = params.payloadJson,
                last_error_message = params.lastErrorMessage,
                last_synced_at = params.lastSyncedAt,
                created_at = params.createdAt,
            )
        }
    }

    fun updateListingStatus(
        inventoryItemId: String,
        listingStatus: String,
        askingPrice: Double? = null,
        lastErrorMessage: String? = null,
        lastSyncedAt: String? = null,
    ) {
        withWriteLock {
            queries.updateListingStatus(
                listing_status = listingStatus,
                asking_price = askingPrice,
                last_error_message = lastErrorMessage,
                last_synced_at = lastSyncedAt,
                inventory_item_id = inventoryItemId,
            )
        }
    }

    fun updateListingRemoteDetails(
        inventoryItemId: String,
        storefrontListingId: String?,
        showcaseUrl: String?,
        externalListingId: String?,
        externalListingUrl: String?,
        listingStatus: String,
        lastSyncedAt: String?,
    ) {
        withWriteLock {
            queries.updateListingRemoteDetails(
                storefront_listing_id = storefrontListingId,
                showcase_url = showcaseUrl,
                external_listing_id = externalListingId,
                external_listing_url = externalListingUrl,
                listing_status = listingStatus,
                last_synced_at = lastSyncedAt,
                inventory_item_id = inventoryItemId,
            )
        }
    }

    fun deleteListing(inventoryItemId: String) {
        withWriteLock {
            queries.deleteListing(inventoryItemId)
        }
    }

    fun clearAllStorefrontRecords() {
        transaction {
            queries.deleteAllReservations()
            queries.deleteAllInquiries()
            queries.deleteAllListings()
            queries.deleteAllSyncEvents()
            queries.clearStorefrontCustomers()
            queries.clearStorefrontOrders()
            queries.clearStorefrontCmsAssets()
            queries.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, "")
            queries.setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, "")
            queries.setSetting(BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON, "")
            queries.setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_DIRTY, "false")
            queries.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, "")
            queries.setSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH, "")
        }
        UnifiedOrderAggregator.clearArchiveCache()
    }

    // Inquiries
    fun getInquiry(inquiryId: String): Storefront_inquiry? =
        queries.getInquiryById(inquiryId).executeAsOneOrNull()

    fun getAllInquiries(): List<Storefront_inquiry> =
        queries.getAllInquiries().executeAsList()

    fun getInquiriesByStatus(status: String): List<Storefront_inquiry> =
        queries.getInquiriesByStatus(status).executeAsList()

    fun getInquiriesForInventoryItem(inventoryItemId: String): List<Storefront_inquiry> =
        queries.getInquiriesForInventoryItem(inventoryItemId).executeAsList()

    fun getUnreadInquiriesCount(): Long =
        queries.getUnreadInquiriesCount().executeAsOne()

    fun saveInquiry(params: SaveInquiryParams) {
        withWriteLock {
            queries.insertInquiry(
                inquiry_id = params.inquiryId,
                inventory_item_id = params.inventoryItemId,
                sku = params.sku,
                item_title = params.itemTitle,
                channel = params.channel,
                sender_name = params.senderName,
                sender_email = params.senderEmail,
                message = params.message,
                status = params.status,
                seller_reply_notes = params.sellerReplyNotes,
                received_at = params.receivedAt,
            )
        }
    }

    fun updateInquiryStatus(
        inquiryId: String,
        status: String,
        sellerReplyNotes: String? = null,
    ) {
        withWriteLock {
            queries.updateInquiryStatus(
                status = status,
                seller_reply_notes = sellerReplyNotes,
                inquiry_id = inquiryId,
            )
        }
    }

    // Reservations
    fun getReservation(reservationId: String): Storefront_reservation? =
        queries.getReservationById(reservationId).executeAsOneOrNull()

    fun getAllReservations(): List<Storefront_reservation> =
        queries.getAllReservations().executeAsList()

    fun getReservationsByStatus(status: String): List<Storefront_reservation> =
        queries.getReservationsByStatus(status).executeAsList()

    fun getReservationForInventoryItem(inventoryItemId: String): Storefront_reservation? =
        queries.getReservationForInventoryItem(inventoryItemId).executeAsOneOrNull()

    fun getPendingReservations(): List<Storefront_reservation> =
        queries.getPendingReservations().executeAsList()

    fun getActiveReservations(): List<Storefront_reservation> =
        queries.getAllReservations().executeAsList().filter {
            it.status in listOf(ReservationStatus.PENDING_PAYMENT.name, ReservationStatus.PAID_SOLD.name)
        }

    fun saveReservation(params: SaveReservationParams) {
        val resolvedDispatchedAt = params.dispatchedAt
            ?: if (params.notes?.contains("[Dispatched", ignoreCase = true) == true) (params.completedAt ?: params.reservedAt) else null
        withWriteLock {
            queries.insertOrReplaceReservation(
                reservation_id = params.reservationId,
                inventory_item_id = params.inventoryItemId,
                storefront_listing_id = params.storefrontListingId,
                sku = params.sku,
                item_title = params.itemTitle,
                buyer_name = params.buyerName,
                buyer_email = params.buyerEmail,
                buyer_postal_address = params.buyerPostalAddress,
                payment_method = params.paymentMethod,
                agreed_price = params.agreedPrice,
                postage_amount = params.postageAmount,
                currency = params.currency,
                payment_reference = params.paymentReference,
                status = params.status,
                reserved_at = params.reservedAt,
                hold_expires_at = params.holdExpiresAt,
                completed_at = params.completedAt,
                notes = params.notes,
                source_inquiry_id = params.sourceInquiryId,
                dispatched_at = resolvedDispatchedAt,
                tracking_number = params.trackingNumber,
                tracking_carrier = params.trackingCarrier,
                delivery_method = params.deliveryMethod,
            )
        }
    }

    fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String? = null,
        notes: String? = null,
    ) {
        withWriteLock {
            queries.updateReservationStatus(
                status = status,
                completed_at = completedAt,
                notes = notes,
                reservation_id = reservationId,
            )
        }
    }

    fun updateReservationDispatch(
        reservationId: String,
        status: String,
        completedAt: String?,
        dispatchedAt: String?,
        trackingNumber: String?,
        trackingCarrier: String?,
        notes: String?,
    ) {
        withWriteLock {
            queries.updateReservationDispatch(
                status = status,
                completed_at = completedAt,
                dispatched_at = dispatchedAt,
                tracking_number = trackingNumber,
                tracking_carrier = trackingCarrier,
                notes = notes,
                reservation_id = reservationId,
            )
        }
    }

    fun extendReservationHold(reservationId: String, holdExpiresAt: String) {
        withWriteLock {
            queries.extendReservationHold(hold_expires_at = holdExpiresAt, reservation_id = reservationId)
        }
    }

    fun updateReservationPostage(reservationId: String, postageAmount: Double) {
        withWriteLock {
            queries.updateReservationPostage(postage_amount = postageAmount, reservation_id = reservationId)
        }
    }

    // Sync Log
    fun logSyncEvent(
        eventId: String,
        timestamp: String = currentIsoTimestamp(),
        eventType: String,
        inventoryItemId: String?,
        channel: String?,
        summary: String,
        rawPayloadJson: String = "{}",
    ) {
        val resolvedTimestamp = if (timestamp.isBlank() || timestamp.equals("CURRENT_TIMESTAMP", ignoreCase = true)) {
            currentIsoTimestamp()
        } else {
            timestamp
        }
        withWriteLock {
            queries.insertSyncEvent(
                event_id = eventId,
                timestamp = resolvedTimestamp,
                event_type = eventType,
                inventory_item_id = inventoryItemId,
                channel = channel,
                summary = summary,
                raw_payload_json = rawPayloadJson,
            )
        }
    }

    companion object {
        fun currentIsoTimestamp(): String =
            org.edranor.omnix.backoffice.platform.PlatformTime.currentLocalDateTimeIso()
    }

    fun getRecentSyncEvents(limit: Long = 50L): List<Sync_event_log> =
        queries.getRecentSyncEvents(limit).executeAsList()

    fun getAllSyncEvents(): List<Sync_event_log> =
        queries.getAllSyncEvents().executeAsList()

    // Settings (delegated to BackofficeSettingsStore)
    fun getRawSetting(key: String): String? = settingsStore.getRawSetting(key)
    fun getSetting(key: String): String? = settingsStore.getSetting(key)
    fun getStringSetting(key: String, default: String = ""): String = settingsStore.getStringSetting(key, default)
    fun getIntSetting(key: String, default: Int): Int = settingsStore.getIntSetting(key, default)
    fun getDoubleSetting(key: String, default: Double): Double = settingsStore.getDoubleSetting(key, default)
    fun getBooleanSetting(key: String, default: Boolean): Boolean = settingsStore.getBooleanSetting(key, default)
    fun setSetting(key: String, value: String) = settingsStore.setSetting(key, value)
    fun getMinimumBundleValue(): Double = settingsStore.getMinimumBundleValue()
    fun setMinimumBundleValue(value: Double) = settingsStore.setMinimumBundleValue(value)
    fun loadEmailTemplatesConfig(): EmailTemplatesConfig = settingsStore.loadEmailTemplatesConfig()
    fun saveEmailTemplatesConfig(templates: EmailTemplatesConfig) = settingsStore.saveEmailTemplatesConfig(templates)
    fun isDaemonPaused(): Boolean = settingsStore.isDaemonPaused()
    fun isDaemonServiceActive(): Boolean = settingsStore.isDaemonServiceActive()
    fun getShippingRateOptions(): List<ShippingRateOption> = settingsStore.getShippingRateOptions()
    fun setShippingRateOptions(options: List<ShippingRateOption>) = settingsStore.setShippingRateOptions(options)
    fun loadBackupEncryptionConfig(): BackupEncryptionConfig? = settingsStore.loadBackupEncryptionConfig()
    fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) = settingsStore.saveBackupEncryptionConfig(config)
    fun setEncryptLocalSnapshots(enabled: Boolean) = settingsStore.setEncryptLocalSnapshots(enabled)
    fun isBackupIncludeWarehouseEnabled(): Boolean = settingsStore.isBackupIncludeWarehouseEnabled()
    fun setBackupIncludeWarehouseEnabled(enabled: Boolean) = settingsStore.setBackupIncludeWarehouseEnabled(enabled)
    fun isStorefrontVaultEnabled(): Boolean = settingsStore.isStorefrontVaultEnabled()
    fun setStorefrontVaultEnabled(enabled: Boolean) = settingsStore.setStorefrontVaultEnabled(enabled)
    fun getLastExternalEncryptedBackupEpochMs(): Long? = settingsStore.getLastExternalEncryptedBackupEpochMs()
    fun recordExternalEncryptedBackupEpochMs(epochMs: Long = PlatformTime.currentEpochMillis()) =
        settingsStore.recordExternalEncryptedBackupEpochMs(epochMs)
    fun getVaultLastUploadedEpochMs(): Long? = settingsStore.getVaultLastUploadedEpochMs()
    fun recordVaultLastUploadedEpochMs(epochMs: Long = PlatformTime.currentEpochMillis()) =
        settingsStore.recordVaultLastUploadedEpochMs(epochMs)

    // Storefront Customer & Order Mirrors (delegated to BackofficeCustomerOrderStore)
    fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>, syncedAt: Long = PlatformTime.currentEpochMillis()) =
        customerOrderStore.upsertStorefrontCustomers(customers, syncedAt)
    fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = customerOrderStore.getAllStorefrontCustomers()
    fun countStorefrontCustomers(): Long = customerOrderStore.countStorefrontCustomers()
    fun deleteStorefrontCustomer(customerId: String) = customerOrderStore.deleteStorefrontCustomer(customerId)
    fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>, syncedAt: Long = PlatformTime.currentEpochMillis()) =
        customerOrderStore.upsertStorefrontOrders(orders, syncedAt)
    fun getAllStorefrontOrders(): List<StorefrontOrderDto> = customerOrderStore.getAllStorefrontOrders()
    fun getStorefrontOrdersByCustomer(customerId: String): List<StorefrontOrderDto> =
        customerOrderStore.getStorefrontOrdersByCustomer(customerId)
    fun countStorefrontOrders(): Long = customerOrderStore.countStorefrontOrders()
    fun deleteStorefrontOrder(orderId: String) = customerOrderStore.deleteStorefrontOrder(orderId)

    // Storefront CMS Config, Plugins & Binary Assets Mirror (delegated to BackofficeCmsMirrorStore)
    fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) = cmsMirrorStore.saveStorefrontConfigSnapshot(payload)
    fun hasStorefrontConfigSnapshot(): Boolean = cmsMirrorStore.hasStorefrontConfigSnapshot()
    fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? = cmsMirrorStore.getStorefrontConfigSnapshot()
    fun updateStorefrontConfigSnapshot(
        transform: (StorefrontConfigPayload) -> StorefrontConfigPayload,
    ): StorefrontConfigPayload {
        return withWriteLock {
            val existing = cmsMirrorStore.getStorefrontConfigSnapshot() ?: cmsMirrorStore.buildBaselineConfigSnapshot()
            val updated = transform(existing)
            cmsMirrorStore.saveStorefrontConfigSnapshot(updated)
            updated
        }
    }
    fun savePluginsSnapshot(plugins: List<PluginStateDto>) = cmsMirrorStore.savePluginsSnapshot(plugins)
    fun getPluginsSnapshot(): List<PluginStateDto> = cmsMirrorStore.getPluginsSnapshot()
    fun isStorefrontConfigDirty(): Boolean = cmsMirrorStore.isStorefrontConfigDirty()
    fun setStorefrontConfigDirty(dirty: Boolean) = cmsMirrorStore.setStorefrontConfigDirty(dirty)
    fun saveCmsAsset(
        hash: String,
        contentType: String = "image/jpeg",
        data: ByteArray,
        updatedAt: Long = PlatformTime.currentEpochMillis(),
    ) = cmsMirrorStore.saveCmsAsset(hash, contentType, data, updatedAt)
    fun getCmsAsset(hash: String): Storefront_cms_asset? = cmsMirrorStore.getCmsAsset(hash)
    fun getCmsAssetBytes(hash: String): ByteArray? = cmsMirrorStore.getCmsAssetBytes(hash)
    fun listCmsAssets(): List<Storefront_cms_asset> = cmsMirrorStore.listCmsAssets()
    fun listCmsAssetHashes(): List<String> = cmsMirrorStore.listCmsAssetHashes()
    fun countCmsAssets(): Long = cmsMirrorStore.countCmsAssets()
}
