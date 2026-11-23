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

import org.edranor.omnix.backoffice.database.Storefront_inquiry
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.database.Sync_event_log
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListing
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.BackofficeSyncEvent

fun Storefront_listing.toDomain(): BackofficeListing = BackofficeListing(
    inventoryItemId = inventory_item_id,
    storefrontListingId = storefront_listing_id,
    sku = sku,
    targetChannel = target_channel,
    channelCustomName = channel_custom_name,
    externalListingId = external_listing_id,
    externalListingUrl = external_listing_url,
    showcaseUrl = showcase_url,
    listingStatus = listing_status,
    askingPrice = asking_price,
    currency = currency,
    allowBestOffer = allow_best_offer != 0L,
    autoAcceptPrice = auto_accept_price,
    minimumOfferPrice = minimum_offer_price,
    listingTitleOverride = listing_title_override,
    sellerNotes = seller_notes,
    payloadJson = payload_json,
    lastErrorMessage = last_error_message,
    lastSyncedAt = last_synced_at,
    createdAt = created_at,
    updatedAt = updated_at,
)

fun BackofficeListing.toSqlDelightRow(): Storefront_listing = Storefront_listing(
    inventory_item_id = inventoryItemId,
    storefront_listing_id = storefrontListingId,
    sku = sku,
    target_channel = targetChannel,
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
    updated_at = updatedAt,
)

fun Storefront_inquiry.toDomain(): BackofficeInquiry = BackofficeInquiry(
    inquiryId = inquiry_id,
    inventoryItemId = inventory_item_id,
    sku = sku,
    itemTitle = item_title,
    channel = channel,
    senderName = sender_name,
    senderEmail = sender_email,
    message = message,
    status = status,
    sellerReplyNotes = seller_reply_notes,
    receivedAt = received_at,
    updatedAt = updated_at,
)

fun BackofficeInquiry.toSqlDelightRow(): Storefront_inquiry = Storefront_inquiry(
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
    updated_at = updatedAt,
)

fun Storefront_reservation.toDomain(): BackofficeReservation = BackofficeReservation(
    reservationId = reservation_id,
    inventoryItemId = inventory_item_id,
    storefrontListingId = storefront_listing_id,
    sku = sku,
    itemTitle = item_title,
    buyerName = buyer_name,
    buyerEmail = buyer_email,
    buyerPostalAddress = buyer_postal_address,
    paymentMethod = payment_method,
    agreedPrice = agreed_price,
    postageAmount = postage_amount,
    currency = currency,
    paymentReference = payment_reference,
    status = status,
    reservedAt = reserved_at,
    holdExpiresAt = hold_expires_at,
    completedAt = completed_at,
    notes = notes,
    sourceInquiryId = source_inquiry_id,
    dispatchedAt = dispatched_at,
    trackingNumber = tracking_number,
    trackingCarrier = tracking_carrier,
    deliveryMethod = delivery_method,
)

fun BackofficeReservation.toSqlDelightRow(): Storefront_reservation = Storefront_reservation(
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
    dispatched_at = dispatchedAt,
    tracking_number = trackingNumber,
    tracking_carrier = trackingCarrier,
    delivery_method = deliveryMethod,
)

fun Sync_event_log.toDomain(): BackofficeSyncEvent = BackofficeSyncEvent(
    eventId = event_id,
    timestamp = timestamp,
    eventType = event_type,
    inventoryItemId = inventory_item_id,
    channel = channel,
    summary = summary,
    rawPayloadJson = raw_payload_json,
    processedAt = processed_at,
)

fun BackofficeSyncEvent.toSqlDelightRow(): Sync_event_log = Sync_event_log(
    event_id = eventId,
    timestamp = timestamp,
    event_type = eventType,
    inventory_item_id = inventoryItemId,
    channel = channel,
    summary = summary,
    raw_payload_json = rawPayloadJson,
    processed_at = processedAt,
)
