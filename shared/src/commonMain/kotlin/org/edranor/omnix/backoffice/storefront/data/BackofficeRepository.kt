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

import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_cms_asset
import org.edranor.omnix.backoffice.database.Storefront_customer
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_order
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackofficeSecretVault
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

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

class BackofficeRepository(
    private val db: BackofficeDatabase,
) {
    private val queries = db.backofficeDatabaseQueries
    private val json = Json { ignoreUnknownKeys = true }
    private val encodeJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val writeLock = java.util.concurrent.locks.ReentrantLock()

    init {
        withWriteLock {
            try {
                queries.repairSyncEventTimestamps()
            } catch (e: Exception) {
                BackofficeLogger.warn("BackofficeRepository", "Failed to repair sync event timestamps during init: ${e.message}", e)
            }
            try {
                migratePlaintextSecretSettings()
            } catch (e: Exception) {
                BackofficeLogger.error("BackofficeRepository", "Failed to migrate plaintext secret settings during init: ${e.message}", e)
            }
        }
    }

    private fun migratePlaintextSecretSettings() {
        db.transaction {
            for (secretKey in BackofficeSecretVault.SECRET_SETTING_KEYS) {
                val stored = queries.getSetting(secretKey).executeAsOneOrNull() ?: continue
                if (stored.isEmpty()) continue
                if (!stored.startsWith("enc:bo1:")) {
                    val encrypted = BackofficeSecretVault.encryptSettingValue(db, secretKey, stored)
                    queries.setSetting(secretKey, encrypted)
                } else {
                    val res = BackofficeSecretVault.decryptSettingValue(db, secretKey, stored)
                    if (res != null && res.needsRewrap && res.plaintext.isNotEmpty()) {
                        queries.setSetting(secretKey, BackofficeSecretVault.encryptSettingValue(db, secretKey, res.plaintext))
                    }
                }
            }
        }
    }

    private fun readDecryptedSetting(key: String): String? {
        val stored = queries.getSetting(key).executeAsOneOrNull() ?: return null
        if (!BackofficeSecretVault.isSecretSettingKey(key)) return stored
        val res = BackofficeSecretVault.decryptSettingValue(db, key, stored) ?: return null
        if (res.needsRewrap && res.plaintext.isNotEmpty()) {
            withWriteLock {
                try {
                    queries.setSetting(key, BackofficeSecretVault.encryptSettingValue(db, key, res.plaintext))
                } catch (e: Exception) {
                    BackofficeLogger.warn("BackofficeRepository", "Failed to rewrap secret setting '$key': ${e.message}", e)
                }
            }
        }
        return res.plaintext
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
    fun getListing(inventoryItemId: String): Storefront_listing? {
        return queries.getListingByInventoryItemId(inventoryItemId).executeAsOneOrNull()
    }

    fun getListingByStorefrontId(storefrontListingId: String): Storefront_listing? {
        return queries.getListingByStorefrontId(storefrontListingId).executeAsOneOrNull()
    }

    fun getListingBySku(sku: String): Storefront_listing? {
        return queries.getListingBySku(sku).executeAsOneOrNull()
    }

    fun getAllListings(): List<Storefront_listing> {
        return queries.getAllListings().executeAsList()
    }

    fun getListingsByStatus(status: String): List<Storefront_listing> {
        return queries.getListingsByStatus(status).executeAsList()
    }

    fun getMaxSkuNumber(prefix: String): Long? {
        return queries.getMaxSkuNumber(prefix).executeAsOneOrNull()?.MAX
    }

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
    fun getInquiry(inquiryId: String): Storefront_inquiry? {
        return queries.getInquiryById(inquiryId).executeAsOneOrNull()
    }

    fun getAllInquiries(): List<Storefront_inquiry> {
        return queries.getAllInquiries().executeAsList()
    }

    fun getInquiriesByStatus(status: String): List<Storefront_inquiry> {
        return queries.getInquiriesByStatus(status).executeAsList()
    }

    fun getInquiriesForInventoryItem(inventoryItemId: String): List<Storefront_inquiry> {
        return queries.getInquiriesForInventoryItem(inventoryItemId).executeAsList()
    }

    fun getUnreadInquiriesCount(): Long {
        return queries.getUnreadInquiriesCount().executeAsOne()
    }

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
    ) {
        withWriteLock {
            queries.insertInquiry(
                inquiry_id = inquiryId,
                inventory_item_id = inventoryItemId,
                sku = sku,
                item_title = itemTitle,
                channel = channel,
                sender_name = senderName,
                sender_email = senderEmail,
                message = message,
                status = status,
                seller_reply_notes = sellerReplyNotes,
                received_at = receivedAt,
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
    fun getReservation(reservationId: String): Storefront_reservation? {
        return queries.getReservationById(reservationId).executeAsOneOrNull()
    }

    fun getAllReservations(): List<Storefront_reservation> {
        return queries.getAllReservations().executeAsList()
    }

    fun getReservationsByStatus(status: String): List<Storefront_reservation> {
        return queries.getReservationsByStatus(status).executeAsList()
    }

    fun getReservationForInventoryItem(inventoryItemId: String): Storefront_reservation? {
        return queries.getReservationForInventoryItem(inventoryItemId).executeAsOneOrNull()
    }

    fun getPendingReservations(): List<Storefront_reservation> {
        return queries.getPendingReservations().executeAsList()
    }

    fun getActiveReservations(): List<Storefront_reservation> {
        return queries.getAllReservations().executeAsList().filter { it.status in listOf(ReservationStatus.PENDING_PAYMENT.name, "PAID_SOLD") }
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

    fun extendReservationHold(
        reservationId: String,
        holdExpiresAt: String,
    ) {
        withWriteLock {
            queries.extendReservationHold(
                hold_expires_at = holdExpiresAt,
                reservation_id = reservationId,
            )
        }
    }

    fun updateReservationPostage(
        reservationId: String,
        postageAmount: Double,
    ) {
        withWriteLock {
            queries.updateReservationPostage(
                postage_amount = postageAmount,
                reservation_id = reservationId,
            )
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
        fun currentIsoTimestamp(): String {
            return java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }
    }

    fun getRecentSyncEvents(limit: Long = 50L): List<Sync_event_log> {
        return queries.getRecentSyncEvents(limit).executeAsList()
    }

    fun getAllSyncEvents(): List<Sync_event_log> {
        return queries.getAllSyncEvents().executeAsList()
    }

    // Settings
    fun getSetting(key: String): String? {
        val stored = readDecryptedSetting(key) ?: return null
        if (key == BackofficeSettingKeys.SMTP_PASS || key.endsWith("_json")) {
            return stored
        }
        val raw = stored.trim()
        if (key in setOf(BackofficeSettingKeys.STOREFRONT_TOKEN, BackofficeSettingKeys.PULSE_API_KEY, BackofficeSettingKeys.LOCAL_IPC_TOKEN)) {
            return raw
        }
        return if (raw.length >= 2 && ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith("\"") && raw.endsWith("\"")))) {
            raw.substring(1, raw.length - 1).trim()
        } else {
            raw
        }
    }

    fun getStringSetting(key: String, default: String = ""): String =
        getSetting(key)?.takeIf { it.isNotBlank() } ?: default

    fun getIntSetting(key: String, default: Int): Int =
        getSetting(key)?.trim('\'', '"', ' ')?.toIntOrNull() ?: default

    fun getDoubleSetting(key: String, default: Double): Double =
        getSetting(key)?.trim('\'', '"', ' ')?.toDoubleOrNull() ?: default

    fun getBooleanSetting(key: String, default: Boolean): Boolean =
        getSetting(key)?.trim('\'', '"', ' ')?.lowercase()?.toBooleanStrictOrNull() ?: default

    fun setSetting(key: String, value: String) {
        withWriteLock {
            val storedValue = if (BackofficeSecretVault.isSecretSettingKey(key) && value.isNotEmpty()) {
                BackofficeSecretVault.encryptSettingValue(db, key, value)
            } else {
                value
            }
            queries.setSetting(key, storedValue)
        }
    }

    fun getMinimumBundleValue(): Double =
        getDoubleSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, 5.00).coerceAtLeast(0.0)

    fun setMinimumBundleValue(value: Double) {
        setSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, value.coerceAtLeast(0.0).toString())
    }

    fun loadEmailTemplatesConfig(): EmailTemplatesConfig {
        val defaults = MerchantDefaults.EMAIL_TEMPLATES
        return EmailTemplatesConfig(
            dispatchedSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_SUBJECT) ?: defaults.dispatchedSubject,
            dispatchedBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_BODY) ?: defaults.dispatchedBody,
            invoiceSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_SUBJECT) ?: defaults.invoiceSubject,
            invoiceBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_BODY) ?: defaults.invoiceBody,
            paymentSubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_SUBJECT) ?: defaults.paymentSubject,
            paymentBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_BODY) ?: defaults.paymentBody,
            enquiryReplySubject = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_SUBJECT) ?: defaults.enquiryReplySubject,
            enquiryReplyBody = getSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_BODY) ?: defaults.enquiryReplyBody,
        )
    }

    fun saveEmailTemplatesConfig(templates: EmailTemplatesConfig) {
        transaction {
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_SUBJECT, templates.dispatchedSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_DISPATCHED_BODY, templates.dispatchedBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_SUBJECT, templates.invoiceSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_INVOICE_BODY, templates.invoiceBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_SUBJECT, templates.paymentSubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_PAYMENT_BODY, templates.paymentBody)
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_SUBJECT, templates.enquiryReplySubject.trim())
            setSetting(BackofficeSettingKeys.TEMPLATE_EMAIL_ENQUIRY_BODY, templates.enquiryReplyBody)
        }
    }

    fun isDaemonPaused(): Boolean =
        getBooleanSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, false)

    fun isDaemonServiceActive(): Boolean = !isDaemonPaused()

    fun getShippingRateOptions(): List<ShippingRateOption> {
        val raw = getSetting(BackofficeSettingKeys.SHIPPING_RATE_OPTIONS_JSON)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatchingNonFatal("BackofficeRepository", "Decode shipping_rate_options_json", emptyList()) {
                json.decodeFromString(ListSerializer(ShippingRateOption.serializer()), raw)
            }
            if (parsed.isNotEmpty()) return parsed
        }
        return ShippingRateConfig.defaultShippingRateOptions()
    }

    fun setShippingRateOptions(options: List<ShippingRateOption>) {
        val encoded = json.encodeToString(ListSerializer(ShippingRateOption.serializer()), options)
        setSetting(BackofficeSettingKeys.SHIPPING_RATE_OPTIONS_JSON, encoded)
    }

    fun loadBackupEncryptionConfig(): BackupEncryptionConfig? {
        val pub = getSetting(BackofficeSettingKeys.BACKUP_PUBLIC_KEY)?.takeIf { it.isNotBlank() } ?: return null
        val wrapped = getSetting(BackofficeSettingKeys.BACKUP_PRIVKEY_WRAPPED)?.takeIf { it.isNotBlank() } ?: return null
        val salt = getSetting(BackofficeSettingKeys.BACKUP_KDF_SALT)?.takeIf { it.isNotBlank() } ?: return null
        val iterations = getSetting(BackofficeSettingKeys.BACKUP_KDF_ITERATIONS)?.toIntOrNull()?.coerceAtLeast(100_000) ?: 600_000
        val fingerprint = getSetting(BackofficeSettingKeys.BACKUP_KEY_FINGERPRINT)?.takeIf { it.isNotBlank() } ?: "UNKNOWN"
        val encryptLocal = getSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL)?.toBooleanStrictOrNull() ?: false
        return BackupEncryptionConfig(
            publicKeyBase64 = pub,
            wrappedPrivateKeyBase64 = wrapped,
            kdfSaltBase64 = salt,
            kdfIterations = iterations,
            keyFingerprint = fingerprint,
            encryptLocalSnapshots = encryptLocal,
        )
    }

    fun saveBackupEncryptionConfig(config: BackupEncryptionConfig) {
        transaction {
            queries.setSetting(BackofficeSettingKeys.BACKUP_PUBLIC_KEY, config.publicKeyBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_PRIVKEY_WRAPPED, config.wrappedPrivateKeyBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_KDF_SALT, config.kdfSaltBase64)
            queries.setSetting(BackofficeSettingKeys.BACKUP_KDF_ITERATIONS, config.kdfIterations.toString())
            queries.setSetting(BackofficeSettingKeys.BACKUP_KEY_FINGERPRINT, config.keyFingerprint)
            queries.setSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL, config.encryptLocalSnapshots.toString())
        }
    }

    fun setEncryptLocalSnapshots(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.BACKUP_ENCRYPT_LOCAL, enabled.toString())
    }

    fun isBackupIncludeWarehouseEnabled(): Boolean {
        return getSetting(BackofficeSettingKeys.BACKUP_INCLUDE_WAREHOUSE_DB)?.toBooleanStrictOrNull() ?: false
    }

    fun setBackupIncludeWarehouseEnabled(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.BACKUP_INCLUDE_WAREHOUSE_DB, enabled.toString())
    }

    fun isStorefrontVaultEnabled(): Boolean {
        return getSetting(BackofficeSettingKeys.STOREFRONT_VAULT_ENABLED)?.toBooleanStrictOrNull() ?: false
    }

    fun setStorefrontVaultEnabled(enabled: Boolean) {
        setSetting(BackofficeSettingKeys.STOREFRONT_VAULT_ENABLED, enabled.toString())
    }

    fun getLastExternalEncryptedBackupEpochMs(): Long? {
        return getSetting(BackofficeSettingKeys.LAST_OFFPC_ENCRYPTED_BACKUP_MS)?.toLongOrNull()?.takeIf { it > 0L }
    }

    fun recordExternalEncryptedBackupEpochMs(epochMs: Long = System.currentTimeMillis()) {
        setSetting(BackofficeSettingKeys.LAST_OFFPC_ENCRYPTED_BACKUP_MS, epochMs.toString())
    }

    fun getVaultLastUploadedEpochMs(): Long? {
        return getSetting(BackofficeSettingKeys.STOREFRONT_VAULT_LAST_UPLOADED_MS)?.toLongOrNull()?.takeIf { it > 0L }
    }

    fun recordVaultLastUploadedEpochMs(epochMs: Long = System.currentTimeMillis()) {
        setSetting(BackofficeSettingKeys.STOREFRONT_VAULT_LAST_UPLOADED_MS, epochMs.toString())
    }

    // =========================================================================
    // Storefront Customer Mirror
    // =========================================================================

    fun upsertStorefrontCustomers(
        customers: List<StorefrontCustomerDto>,
        syncedAt: Long = System.currentTimeMillis(),
    ) {
        if (customers.isEmpty()) return
        transaction {
            for (cust in customers) {
                val cleanEmail = cust.email.trim().lowercase()
                val existingHash = (
                    queries.getStorefrontCustomerById(cust.id).executeAsOneOrNull()
                        ?: cleanEmail.takeIf { it.isNotBlank() }?.let {
                            queries.getStorefrontCustomerByEmail(it).executeAsOneOrNull()
                        }
                )?.password_hash
                val resolvedHash = cust.passwordHash?.takeIf { it.isNotBlank() } ?: existingHash
                if (cleanEmail.isNotBlank()) {
                    queries.deleteStorefrontCustomerByEmailExceptId(email = cleanEmail, keepId = cust.id)
                }
                val addressesJson = encodeJson.encodeToString(
                    ListSerializer(StorefrontCustomerAddressDto.serializer()),
                    cust.addresses,
                )
                queries.upsertStorefrontCustomer(
                    id = cust.id,
                    email = cleanEmail,
                    name = cust.name,
                    phone = cust.phone,
                    password_hash = resolvedHash,
                    email_verified = if (cust.emailVerified) 1L else 0L,
                    status = cust.status,
                    invoice_requested = if (cust.invoiceRequested) 1L else 0L,
                    invoice_requested_at = cust.invoiceRequestedAt,
                    invoice_approved = if (cust.invoiceApproved) 1L else 0L,
                    invoice_approved_at = cust.invoiceApprovedAt,
                    abandoned_lock_count = cust.abandonedLockCount.toLong(),
                    notes = cust.notes,
                    order_count = cust.orderCount.toLong(),
                    paid_order_count = cust.paidOrderCount.toLong(),
                    total_spent = cust.totalSpent,
                    addresses_json = addressesJson,
                    created_at = cust.createdAt,
                    updated_at = cust.updatedAt,
                    synced_at = syncedAt,
                )
            }
        }
    }

    fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> {
        return queries.getAllStorefrontCustomers().executeAsList().map(::toCustomerDto)
    }

    fun countStorefrontCustomers(): Long {
        return queries.countStorefrontCustomers().executeAsOne()
    }

    fun deleteStorefrontCustomer(customerId: String) {
        withWriteLock {
            queries.deleteStorefrontCustomerById(customerId)
        }
    }

    private fun toCustomerDto(row: Storefront_customer): StorefrontCustomerDto {
        val addrs = if (row.addresses_json.isBlank()) {
            emptyList()
        } else {
            runCatchingNonFatal("BackofficeRepository", "Decode customer addresses_json for ${row.id}", emptyList()) {
                json.decodeFromString(
                    ListSerializer(StorefrontCustomerAddressDto.serializer()),
                    row.addresses_json,
                )
            }
        }
        return StorefrontCustomerDto(
            id = row.id,
            email = row.email,
            name = row.name,
            phone = row.phone,
            passwordHash = row.password_hash,
            emailVerified = row.email_verified != 0L,
            status = row.status,
            invoiceRequested = row.invoice_requested != 0L,
            invoiceRequestedAt = row.invoice_requested_at,
            invoiceApproved = row.invoice_approved != 0L,
            invoiceApprovedAt = row.invoice_approved_at,
            abandonedLockCount = row.abandoned_lock_count.toInt(),
            notes = row.notes,
            orderCount = row.order_count.toInt(),
            paidOrderCount = row.paid_order_count.toInt(),
            totalSpent = row.total_spent,
            addresses = addrs,
            createdAt = row.created_at,
            updatedAt = row.updated_at,
        )
    }

    // =========================================================================
    // Storefront Order Mirror
    // =========================================================================

    fun upsertStorefrontOrders(
        orders: List<StorefrontOrderDto>,
        syncedAt: Long = System.currentTimeMillis(),
    ) {
        if (orders.isEmpty()) return
        transaction {
            for (ord in orders) {
                if (ord.orderNumber.isNotBlank()) {
                    queries.deleteStorefrontOrderByNumberExceptId(orderNumber = ord.orderNumber, keepId = ord.id)
                }
                val itemsJson = encodeJson.encodeToString(
                    ListSerializer(StorefrontOrderItemDto.serializer()),
                    ord.items,
                )
                queries.upsertStorefrontOrder(
                    id = ord.id,
                    order_number = ord.orderNumber,
                    customer_id = ord.customerId,
                    customer_email = ord.customerEmail,
                    customer_name = ord.customerName,
                    status = ord.status,
                    payment_method = ord.paymentMethod,
                    payment_reference = ord.paymentReference,
                    subtotal_amount = ord.subtotalAmount,
                    shipping_option_id = ord.shippingOptionId,
                    shipping_label = ord.shippingLabel,
                    shipping_amount = ord.shippingAmount,
                    tax_amount = ord.taxAmount,
                    tax_label = ord.taxLabel,
                    total_amount = ord.totalAmount,
                    currency = ord.currency,
                    shipping_address_json = ord.shippingAddressJson,
                    customer_note = ord.customerNote,
                    invoice_sent_at = ord.invoiceSentAt,
                    paid_at = ord.paidAt,
                    dispatched_at = ord.dispatchedAt,
                    tracking_number = ord.trackingNumber,
                    expires_at = ord.expiresAt,
                    items_json = itemsJson,
                    created_at = ord.createdAt,
                    updated_at = ord.updatedAt,
                    synced_at = syncedAt,
                )
            }
        }
    }

    fun getAllStorefrontOrders(): List<StorefrontOrderDto> {
        return queries.getAllStorefrontOrders().executeAsList().map(::toOrderDto)
    }

    fun getStorefrontOrdersByCustomer(customerId: String): List<StorefrontOrderDto> {
        return queries.getStorefrontOrdersByCustomer(customerId).executeAsList().map(::toOrderDto)
    }

    fun countStorefrontOrders(): Long {
        return queries.countStorefrontOrders().executeAsOne()
    }

    fun deleteStorefrontOrder(orderId: String) {
        withWriteLock {
            queries.deleteStorefrontOrderById(orderId)
        }
    }

    private fun toOrderDto(row: Storefront_order): StorefrontOrderDto {
        val items = if (row.items_json.isBlank()) {
            emptyList()
        } else {
            runCatchingNonFatal("BackofficeRepository", "Decode order items_json for ${row.id}", emptyList()) {
                json.decodeFromString(
                    ListSerializer(StorefrontOrderItemDto.serializer()),
                    row.items_json,
                )
            }
        }
        return StorefrontOrderDto(
            id = row.id,
            orderNumber = row.order_number,
            customerId = row.customer_id,
            customerEmail = row.customer_email,
            customerName = row.customer_name,
            status = row.status,
            paymentMethod = row.payment_method,
            paymentReference = row.payment_reference,
            subtotalAmount = row.subtotal_amount,
            shippingOptionId = row.shipping_option_id,
            shippingLabel = row.shipping_label,
            shippingAmount = row.shipping_amount,
            taxAmount = row.tax_amount,
            taxLabel = row.tax_label,
            totalAmount = row.total_amount,
            currency = row.currency,
            shippingAddressJson = row.shipping_address_json,
            customerNote = row.customer_note,
            invoiceSentAt = row.invoice_sent_at,
            paidAt = row.paid_at,
            dispatchedAt = row.dispatched_at,
            trackingNumber = row.tracking_number,
            expiresAt = row.expires_at,
            createdAt = row.created_at,
            updatedAt = row.updated_at,
            items = items,
        )
    }

    // =========================================================================
    // Storefront CMS Config, Plugins & Binary Assets Mirror
    // =========================================================================

    fun getRawSetting(key: String): String? {
        return readDecryptedSetting(key)?.trim()
    }

    fun saveStorefrontConfigSnapshot(payload: StorefrontConfigPayload) {
        val encoded = encodeJson.encodeToString(StorefrontConfigPayload.serializer(), payload)
        setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON, encoded)
    }

    fun hasStorefrontConfigSnapshot(): Boolean {
        return runCatchingNonFatal("BackofficeRepository", "Check storefront_config_json presence", false) {
            !queries.getSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON).executeAsOneOrNull().isNullOrBlank()
        }
    }

    fun getStorefrontConfigSnapshot(): StorefrontConfigPayload? {
        val raw = getRawSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_JSON)
        if (raw.isNullOrBlank()) return null
        return runCatchingNonFatal("BackofficeRepository", "Decode storefront_config_json snapshot", null) {
            json.decodeFromString(StorefrontConfigPayload.serializer(), raw)
        }
    }

    /**
     * Atomically updates the local `storefront_config_json` snapshot by applying [transform]
     * to the existing snapshot (or a baseline built from current local settings if none exists yet).
     * Prevents split-brain clobbering between Storefront CMS and Settings tabs.
     */
    fun updateStorefrontConfigSnapshot(
        transform: (StorefrontConfigPayload) -> StorefrontConfigPayload,
    ): StorefrontConfigPayload {
        return withWriteLock {
            val existing = getStorefrontConfigSnapshot() ?: StorefrontConfigPayload(
                branding = StorefrontBranding(
                    storeName = getStringSetting(BackofficeSettingKeys.STOREFRONT_NAME, MerchantDefaults.STORE_NAME),
                    tagline = getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE) ?: MerchantDefaults.STORE_TAGLINE,
                    publicUrl = getSetting(BackofficeSettingKeys.STOREFRONT_PUBLIC_URL)?.ifBlank { null },
                    logoImageHash = getSetting(BackofficeSettingKeys.STOREFRONT_LOGO_HASH)?.ifBlank { null },
                    heroBannerImageHash = getSetting(BackofficeSettingKeys.STOREFRONT_BANNER_HASH)?.ifBlank { null },
                    themePreset = getStringSetting(BackofficeSettingKeys.STOREFRONT_THEME, "OMNIX_CLASSIC"),
                    accentColorHex = getStringSetting(BackofficeSettingKeys.STOREFRONT_ACCENT, "#041E49"),
                ),
                contactPage = StorefrontContactPage(),
                termsPage = StorefrontTermsPage(),
                shippingRates = ShippingRateConfig(
                    options = getShippingRateOptions(),
                    ukRate = getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_UK, 1.25),
                    europeRate = getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_EUROPE, 4.00),
                    restOfWorldRate = getDoubleSetting(BackofficeSettingKeys.SHIPPING_RATE_ROW, 6.00),
                    minimumBundleValue = getMinimumBundleValue(),
                ),
                emailTemplates = loadEmailTemplatesConfig(),
            )
            val updated = transform(existing)
            saveStorefrontConfigSnapshot(updated)
            updated
        }
    }

    fun savePluginsSnapshot(plugins: List<PluginStateDto>) {
        val encoded = encodeJson.encodeToString(ListSerializer(PluginStateDto.serializer()), plugins)
        setSetting(BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON, encoded)
    }

    fun getPluginsSnapshot(): List<PluginStateDto> {
        val raw = getRawSetting(BackofficeSettingKeys.STOREFRONT_PLUGINS_JSON)
        if (raw.isNullOrBlank()) return emptyList()
        return runCatchingNonFatal("BackofficeRepository", "Decode storefront_plugins_json snapshot", emptyList()) {
            json.decodeFromString(ListSerializer(PluginStateDto.serializer()), raw)
        }
    }

    fun isStorefrontConfigDirty(): Boolean {
        return getBooleanSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_DIRTY, false)
    }

    fun setStorefrontConfigDirty(dirty: Boolean) {
        setSetting(BackofficeSettingKeys.STOREFRONT_CONFIG_DIRTY, if (dirty) "true" else "false")
    }

    fun saveCmsAsset(
        hash: String,
        contentType: String = "image/jpeg",
        data: ByteArray,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        withWriteLock {
            queries.upsertStorefrontCmsAsset(
                hash = hash,
                content_type = contentType,
                data = data,
                updated_at = updatedAt,
            )
        }
    }

    fun getCmsAsset(hash: String): Storefront_cms_asset? {
        return queries.getStorefrontCmsAsset(hash).executeAsOneOrNull()
    }

    fun getCmsAssetBytes(hash: String): ByteArray? {
        return queries.getStorefrontCmsAsset(hash).executeAsOneOrNull()?.data_
    }

    fun listCmsAssets(): List<Storefront_cms_asset> {
        return queries.listStorefrontCmsAssets().executeAsList()
    }

    fun listCmsAssetHashes(): List<String> {
        return queries.listStorefrontCmsAssetHashes().executeAsList()
    }

    fun countCmsAssets(): Long {
        return queries.countStorefrontCmsAssets().executeAsOne()
    }
}
