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
import org.edranor.omnix.backoffice.util.BackofficeJson
import kotlin.test.Test
import kotlin.test.assertEquals

class BackofficeRowMappersTest {

    @Test
    fun `Storefront_listing round-trips cleanly through BackofficeListing and JSON`() {
        val row = Storefront_listing(
            inventory_item_id = "inv-1",
            storefront_listing_id = "lst-1",
            sku = "GB-1840-PB",
            target_channel = "DIRECT",
            channel_custom_name = "Omnix Shop",
            external_listing_id = "ext-1",
            external_listing_url = "https://shop.example/ext-1",
            showcase_url = "https://shop.example/items/lst-1",
            listing_status = "ACTIVE",
            asking_price = 125.50,
            currency = "GBP",
            allow_best_offer = 1L,
            auto_accept_price = 120.0,
            minimum_offer_price = 100.0,
            listing_title_override = "1840 Penny Black",
            seller_notes = "Four margins",
            payload_json = """{"sku":"GB-1840-PB"}""",
            last_error_message = null,
            last_synced_at = "2026-03-01T10:00:00Z",
            created_at = "2026-02-01T09:00:00Z",
            updated_at = "2026-03-01T10:00:00Z",
        )

        val domain = row.toDomain()
        assertEquals(true, domain.allowBestOffer)
        assertEquals("inv-1", domain.inventoryItemId)
        assertEquals(row, domain.toSqlDelightRow())

        val encoded = BackofficeJson.Default.encodeToString(BackofficeListing.serializer(), domain)
        val decoded = BackofficeJson.Default.decodeFromString(BackofficeListing.serializer(), encoded)
        assertEquals(domain, decoded)
    }

    @Test
    fun `Storefront_inquiry round-trips cleanly through BackofficeInquiry and JSON`() {
        val row = Storefront_inquiry(
            inquiry_id = "inq-1",
            inventory_item_id = "inv-1",
            sku = "GB-1840-PB",
            item_title = "1840 Penny Black",
            channel = "DIRECT",
            sender_name = "Alice Collector",
            sender_email = "alice@example.com",
            message = "Is this still available?",
            status = "UNREAD",
            seller_reply_notes = "Follow up tomorrow",
            received_at = "2026-03-02T11:30:00Z",
            updated_at = "2026-03-02T11:35:00Z",
        )

        val domain = row.toDomain()
        assertEquals("Alice Collector", domain.senderName)
        assertEquals(row, domain.toSqlDelightRow())

        val encoded = BackofficeJson.Default.encodeToString(BackofficeInquiry.serializer(), domain)
        val decoded = BackofficeJson.Default.decodeFromString(BackofficeInquiry.serializer(), encoded)
        assertEquals(domain, decoded)
    }

    @Test
    fun `Storefront_reservation round-trips cleanly through BackofficeReservation and JSON`() {
        val row = Storefront_reservation(
            reservation_id = "res-1",
            inventory_item_id = "inv-1",
            storefront_listing_id = "lst-1",
            sku = "GB-1840-PB",
            item_title = "1840 Penny Black",
            buyer_name = "Bob Buyer",
            buyer_email = "bob@example.com",
            buyer_postal_address = "10 High St, London",
            payment_method = "BACS",
            agreed_price = 120.0,
            postage_amount = 4.50,
            currency = "GBP",
            payment_reference = "ORD-1001",
            status = "PAID_SOLD",
            reserved_at = "2026-03-02T12:00:00Z",
            hold_expires_at = "2026-03-16T12:00:00Z",
            completed_at = "2026-03-03T09:00:00Z",
            notes = "Paid in full",
            source_inquiry_id = "inq-1",
            dispatched_at = "2026-03-03T15:00:00Z",
            tracking_number = "RM123456789GB",
            tracking_carrier = "Royal Mail",
            delivery_method = "Special Delivery",
        )

        val domain = row.toDomain()
        assertEquals("ORD-1001", domain.paymentReference)
        assertEquals(row, domain.toSqlDelightRow())

        val encoded = BackofficeJson.Default.encodeToString(BackofficeReservation.serializer(), domain)
        val decoded = BackofficeJson.Default.decodeFromString(BackofficeReservation.serializer(), encoded)
        assertEquals(domain, decoded)
    }

    @Test
    fun `Sync_event_log round-trips cleanly through BackofficeSyncEvent and JSON`() {
        val row = Sync_event_log(
            event_id = "evt-1",
            timestamp = "2026-03-03T15:00:00Z",
            event_type = "ITEM_SOLD",
            inventory_item_id = "inv-1",
            channel = "DIRECT",
            summary = "Sold item",
            raw_payload_json = """{"sku":"GB-1840-PB"}""",
            processed_at = "2026-03-03T15:00:01Z",
        )

        val domain = row.toDomain()
        assertEquals("ITEM_SOLD", domain.eventType)
        assertEquals(row, domain.toSqlDelightRow())

        val encoded = BackofficeJson.Default.encodeToString(BackofficeSyncEvent.serializer(), domain)
        val decoded = BackofficeJson.Default.decodeFromString(BackofficeSyncEvent.serializer(), encoded)
        assertEquals(domain, decoded)
    }
}
