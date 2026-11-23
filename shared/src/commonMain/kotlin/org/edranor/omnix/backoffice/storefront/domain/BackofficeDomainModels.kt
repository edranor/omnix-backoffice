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

import kotlinx.serialization.Serializable

/**
 * Pure domain models representing BackOffice persistence entities at the application
 * and UI boundary, keeping SQLDelight generated row classes encapsulated inside `storefront.data`.
 */
@Serializable
data class BackofficeListing(
    val inventoryItemId: String,
    val storefrontListingId: String? = null,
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
    val payloadJson: String = "{}",
    val lastErrorMessage: String? = null,
    val lastSyncedAt: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
)

@Serializable
data class BackofficeInquiry(
    val inquiryId: String,
    val inventoryItemId: String? = null,
    val sku: String? = null,
    val itemTitle: String? = null,
    val channel: String = "showcase",
    val senderName: String,
    val senderEmail: String? = null,
    val message: String,
    val status: String = "UNREAD",
    val sellerReplyNotes: String? = null,
    val receivedAt: String,
    val updatedAt: String = "",
)

@Serializable
data class BackofficeReservation(
    val reservationId: String,
    val inventoryItemId: String,
    val storefrontListingId: String? = null,
    val sku: String,
    val itemTitle: String,
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val paymentMethod: String = "CHEQUE",
    val agreedPrice: Double,
    val postageAmount: Double = 0.0,
    val currency: String = "GBP",
    val paymentReference: String? = null,
    val status: String = "PENDING_PAYMENT",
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

@Serializable
data class BackofficeSyncEvent(
    val eventId: String,
    val timestamp: String,
    val eventType: String,
    val inventoryItemId: String? = null,
    val channel: String? = null,
    val summary: String,
    val rawPayloadJson: String = "{}",
    val processedAt: String = "",
)
