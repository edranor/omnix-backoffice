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

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateConfig
import org.edranor.omnix.backoffice.storefront.domain.ShippingRateOption

class BackofficeRepository(
    private val db: BackofficeDatabase,
) {
    private val queries = db.backofficeDatabaseQueries
    private val json = Json { ignoreUnknownKeys = true }

    fun transaction(block: () -> Unit) {
        db.transaction {
            block()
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

    private fun normalizeChannel(channel: String?): String {
        return when (channel?.trim()?.uppercase()) {
            "EBAY" -> "EBAY"
            "COLNECT" -> "COLNECT"
            else -> "DIRECT"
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
    ) {
        val effectiveChannel = normalizeChannel(targetChannel)
        queries.insertOrReplaceListing(
            inventory_item_id = inventoryItemId,
            storefront_listing_id = storefrontListingId,
            sku = sku,
            target_channel = effectiveChannel,
            channel_custom_name = channelCustomName,
            external_listing_id = externalListingId,
            external_listing_url = externalListingUrl,
            showcase_url = showcaseUrl,
            listing_status = listingStatus,
            asking_price = askingPrice,
            currency = currency,
            allow_best_offer = if (allowBestOffer) 1L else 0L,
            auto_accept_price = autoAcceptPrice,
            minimum_offer_price = minimumOfferPrice,
            listing_title_override = listingTitleOverride,
            seller_notes = sellerNotes,
            payload_json = payloadJson,
            last_error_message = lastErrorMessage,
            last_synced_at = lastSyncedAt,
            created_at = createdAt,
        )
    }

    fun updateListingStatus(
        inventoryItemId: String,
        listingStatus: String,
        askingPrice: Double? = null,
        lastErrorMessage: String? = null,
        lastSyncedAt: String? = null,
    ) {
        queries.updateListingStatus(
            listing_status = listingStatus,
            asking_price = askingPrice,
            last_error_message = lastErrorMessage,
            last_synced_at = lastSyncedAt,
            inventory_item_id = inventoryItemId,
        )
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

    fun deleteListing(inventoryItemId: String) {
        queries.deleteListing(inventoryItemId)
    }

    fun clearAllStorefrontRecords() {
        db.transaction {
            queries.deleteAllReservations()
            queries.deleteAllInquiries()
            queries.deleteAllListings()
            queries.deleteAllSyncEvents()
            queries.setSetting("storefront_sync_cursor", "")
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

    fun updateInquiryStatus(
        inquiryId: String,
        status: String,
        sellerReplyNotes: String? = null,
    ) {
        queries.updateInquiryStatus(
            status = status,
            seller_reply_notes = sellerReplyNotes,
            inquiry_id = inquiryId,
        )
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
        return queries.getAllReservations().executeAsList().filter { it.status in listOf("PENDING_PAYMENT", "PAID_SOLD") }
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
        status: String = "PENDING_PAYMENT",
        reservedAt: String,
        holdExpiresAt: String,
        completedAt: String? = null,
        notes: String? = null,
        sourceInquiryId: String? = null,
    ) {
        queries.insertOrReplaceReservation(
            reservation_id = reservationId,
            inventory_item_id = inventoryItemId,
            storefront_listing_id = storefrontListingId,
            sku = sku,
            item_title = itemTitle,
            buyer_name = buyerName,
            buyer_email = buyerEmail,
            buyer_postal_address = buyerPostalAddress,
            payment_method = paymentMethod,
            agreed_price = agreedPrice,
            postage_amount = postageAmount,
            currency = currency,
            payment_reference = paymentReference,
            status = status,
            reserved_at = reservedAt,
            hold_expires_at = holdExpiresAt,
            completed_at = completedAt,
            notes = notes,
            source_inquiry_id = sourceInquiryId,
        )
    }

    fun updateReservationStatus(
        reservationId: String,
        status: String,
        completedAt: String? = null,
        notes: String? = null,
    ) {
        queries.updateReservationStatus(
            status = status,
            completed_at = completedAt,
            notes = notes,
            reservation_id = reservationId,
        )
    }

    fun extendReservationHold(
        reservationId: String,
        holdExpiresAt: String,
    ) {
        queries.extendReservationHold(
            hold_expires_at = holdExpiresAt,
            reservation_id = reservationId,
        )
    }

    fun updateReservationPostage(
        reservationId: String,
        postageAmount: Double,
    ) {
        queries.updateReservationPostage(
            postage_amount = postageAmount,
            reservation_id = reservationId,
        )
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

    companion object {
        fun currentIsoTimestamp(): String {
            return java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }
    }

    fun getRecentSyncEvents(limit: Long = 50L): List<Sync_event_log> {
        queries.repairSyncEventTimestamps()
        return queries.getRecentSyncEvents(limit).executeAsList()
    }

    fun getAllSyncEvents(): List<Sync_event_log> {
        queries.repairSyncEventTimestamps()
        return queries.getAllSyncEvents().executeAsList()
    }

    // Settings
    fun getSetting(key: String): String? {
        val raw = queries.getSetting(key).executeAsOneOrNull()?.trim() ?: return null
        return if (raw.length >= 2 && ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith("\"") && raw.endsWith("\"")))) {
            raw.substring(1, raw.length - 1).trim()
        } else {
            raw
        }
    }

    fun setSetting(key: String, value: String) {
        queries.setSetting(key, value)
    }

    fun isDaemonPaused(): Boolean {
        return getSetting("sync_daemon_paused")?.lowercase()?.toBooleanStrictOrNull() ?: false
    }

    fun isDaemonServiceActive(): Boolean = !isDaemonPaused()

    fun getShippingRateOptions(): List<ShippingRateOption> {
        val raw = getSetting("shipping_rate_options_json")
        if (!raw.isNullOrBlank()) {
            try {
                val parsed = json.decodeFromString(ListSerializer(ShippingRateOption.serializer()), raw)
                if (parsed.isNotEmpty()) return parsed
            } catch (_: Exception) {
            }
        }
        return ShippingRateConfig.defaultShippingRateOptions()
    }

    fun setShippingRateOptions(options: List<ShippingRateOption>) {
        val encoded = json.encodeToString(ListSerializer(ShippingRateOption.serializer()), options)
        setSetting("shipping_rate_options_json", encoded)
    }
}
