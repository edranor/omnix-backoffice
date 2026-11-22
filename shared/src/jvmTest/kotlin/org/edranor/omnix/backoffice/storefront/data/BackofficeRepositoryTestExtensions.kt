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

internal fun BackofficeRepository.saveListing(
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

internal fun BackofficeRepository.saveInquiry(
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

internal fun BackofficeRepository.saveReservation(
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
