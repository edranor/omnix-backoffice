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

import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_cms_asset
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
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
    val status: String = "UNREAD",
    val sellerReplyNotes: String? = null,
    val receivedAt: String,
)

data class SaveReservationParams(
    val reservationId: String,
    val inventoryItemId: String,
    val storefrontListingId: String?,
    val sku: String,
    val itemTitle: String,
    val buyerName: String,
    val buyerEmail: String?,
    val buyerPostalAddress: String?,
    val paymentMethod: String = "CHEQUE",
    val agreedPrice: Double,
    val postageAmount: Double = 0.0,
    val currency: String = "GBP",
    val paymentReference: String? = null,
    val status: String = ReservationStatus.PENDING_PAYMENT.name,
    val reservedAt: String,
    val holdExpiresAt: String,
    val completedAt: String? = null,
    val notes: String? = null,
    val sourceInquiryId: String? = null,
    val dispatchedAt: String? = null,
    val trackingNumber: String? = null,
    val trackingCarrier: String? = null,
    val deliveryMethod: String? = null,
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
    private val writeLock = java.util.concurrent.locks.ReentrantLock()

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

    fun <T> withWriteLock(block: () -> T): T {
        writeLock.lock()
        try {
            return block()
        } finally {
            writeLock.unlock()
        }
    }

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

    private fun normalizeChannel(@Suppress("UNUSED_PARAMETER") channel: String?): String = "DIRECT"

    fun saveListing(params: SaveListingParams) {
        val effectiveChannel = normalizeChannel(params.targetChannel)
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

    @Deprecated("Use saveListing(SaveListingParams) instead.")
    fun saveListing(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String,
        targetChannel: String = "DIRECT",
        channelCustomName: String? = null,
        externalListingId: String? = null,
        externalListingUrl: String? = null,
        showcaseUrl: String? = null,
        listingStatus: String = "DRAFT",
        askingPrice: Double? = null,
        currency: String = "GBP",
        allowBestOffer: Boolean = false,
        autoAcceptPrice: Double? = null,
        minimumOfferPrice: Double? = null,
        listingTitleOverride: String? = null,
        sellerNotes: String? = null,
        payloadJson: String,
        lastErrorMessage: String? = null,
        lastSyncedAt: String? = null,
        createdAt: String? = null,
    ) = saveListing(
        SaveListingParams(
            inventoryItemId = inventoryItemId,
            storefrontListingId = storefrontListingId,
            sku = sku,
            targetChannel = targetChannel,
            channelCustomName = channelCustomName,
            externalListingId = externalListingId,
            externalListingUrl = externalListingUrl,
            showcaseUrl = showcaseUrl,
            listingStatus = listingStatus,
            askingPrice = askingPrice,
            currency = currency,
            allowBestOffer = allowBestOffer,
            autoAcceptPrice = autoAcceptPrice,
            minimumOfferPrice = minimumOfferPrice,
            listingTitleOverride = listingTitleOverride,
            sellerNotes = sellerNotes,
            payloadJson = payloadJson,
            lastErrorMessage = lastErrorMessage,
            lastSyncedAt = lastSyncedAt,
            createdAt = createdAt,
        ),
    )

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
        }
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

    @Deprecated("Use saveInquiry(SaveInquiryParams) instead.")
    fun saveInquiry(
        inquiryId: String,
        inventoryItemId: String?,
        sku: String?,
        itemTitle: String?,
        channel: String = "showcase",
        senderName: String,
        senderEmail: String?,
        message: String,
        status: String = "UNREAD",
        sellerReplyNotes: String? = null,
        receivedAt: String,
    ) = saveInquiry(
        SaveInquiryParams(
            inquiryId = inquiryId,
            inventoryItemId = inventoryItemId,
            sku = sku,
            itemTitle = itemTitle,
            channel = channel,
            senderName = senderName,
            senderEmail = senderEmail,
            message = message,
            status = status,
            sellerReplyNotes = sellerReplyNotes,
            receivedAt = receivedAt,
        ),
    )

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
        queries.getAllReservations().executeAsList().filter { it.status in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") }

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

    @Deprecated("Use saveReservation(SaveReservationParams) instead.")
    fun saveReservation(
        reservationId: String,
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String,
        itemTitle: String,
        buyerName: String,
        buyerEmail: String?,
        buyerPostalAddress: String?,
        paymentMethod: String = "CHEQUE",
        agreedPrice: Double,
        postageAmount: Double = 0.0,
        currency: String = "GBP",
        paymentReference: String? = null,
        status: String = ReservationStatus.PENDING_PAYMENT.name,
        reservedAt: String,
        holdExpiresAt: String,
        completedAt: String? = null,
        notes: String? = null,
        sourceInquiryId: String? = null,
        dispatchedAt: String? = null,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
        deliveryMethod: String? = null,
    ) = saveReservation(
        SaveReservationParams(
            reservationId = reservationId,
            inventoryItemId = inventoryItemId,
            storefrontListingId = storefrontListingId,
            sku = sku,
            itemTitle = itemTitle,
            buyerName = buyerName,
            buyerEmail = buyerEmail,
            buyerPostalAddress = buyerPostalAddress,
            paymentMethod = paymentMethod,
            agreedPrice = agreedPrice,
            postageAmount = postageAmount,
            currency = currency,
            paymentReference = paymentReference,
            status = status,
            reservedAt = reservedAt,
            holdExpiresAt = holdExpiresAt,
            completedAt = completedAt,
            notes = notes,
            sourceInquiryId = sourceInquiryId,
            dispatchedAt = dispatchedAt,
            trackingNumber = trackingNumber,
            trackingCarrier = trackingCarrier,
            deliveryMethod = deliveryMethod,
        ),
    )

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
    fun recordExternalEncryptedBackupEpochMs(epochMs: Long = System.currentTimeMillis()) =
        settingsStore.recordExternalEncryptedBackupEpochMs(epochMs)
    fun getVaultLastUploadedEpochMs(): Long? = settingsStore.getVaultLastUploadedEpochMs()
    fun recordVaultLastUploadedEpochMs(epochMs: Long = System.currentTimeMillis()) =
        settingsStore.recordVaultLastUploadedEpochMs(epochMs)

    // Storefront Customer & Order Mirrors (delegated to BackofficeCustomerOrderStore)
    fun upsertStorefrontCustomers(customers: List<StorefrontCustomerDto>, syncedAt: Long = System.currentTimeMillis()) =
        customerOrderStore.upsertStorefrontCustomers(customers, syncedAt)
    fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> = customerOrderStore.getAllStorefrontCustomers()
    fun countStorefrontCustomers(): Long = customerOrderStore.countStorefrontCustomers()
    fun deleteStorefrontCustomer(customerId: String) = customerOrderStore.deleteStorefrontCustomer(customerId)
    fun upsertStorefrontOrders(orders: List<StorefrontOrderDto>, syncedAt: Long = System.currentTimeMillis()) =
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
        updatedAt: Long = System.currentTimeMillis(),
    ) = cmsMirrorStore.saveCmsAsset(hash, contentType, data, updatedAt)
    fun getCmsAsset(hash: String): Storefront_cms_asset? = cmsMirrorStore.getCmsAsset(hash)
    fun getCmsAssetBytes(hash: String): ByteArray? = cmsMirrorStore.getCmsAssetBytes(hash)
    fun listCmsAssets(): List<Storefront_cms_asset> = cmsMirrorStore.listCmsAssets()
    fun listCmsAssetHashes(): List<String> = cmsMirrorStore.listCmsAssetHashes()
    fun countCmsAssets(): Long = cmsMirrorStore.countCmsAssets()
}
