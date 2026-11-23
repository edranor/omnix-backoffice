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

package org.edranor.omnix.backoffice.storefront

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.domain.*
import org.edranor.omnix.backoffice.util.BackofficeJson
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorefrontAndOcfModelsDecompositionTest {

    private val json = BackofficeJson.Lenient

    @Test
    fun `StorefrontConfigModels serialization round-trip and defaults remain intact`() {
        val config = StorefrontConfigPayload(
            branding = StorefrontBranding(storeName = "Omnix Coins", tagline = "Fine Numismatics"),
            aboutPage = StorefrontAboutPage(headline = "About", bodyMarkdown = "History"),
            contactPage = StorefrontContactPage(headline = "Contact", publicEmail = "shop@example.com"),
            termsPage = StorefrontTermsPage(headline = "Terms", termsMarkdown = "Rule 1"),
            priceBands = listOf(PriceBandConfig(label = "Under £20", min = 0.0, max = 20.0)),
            shippingRates = ShippingRateConfig(),
            paymentMethods = PaymentMethodConfig(enableStripe = true, enablePaypal = false, enableInvoice = true),
            smtpConfig = SmtpServerConfig(host = "smtp.example.com", port = 587, secure = true),
            emailTemplates = EmailTemplatesConfig(),
        )
        val decoded = json.decodeFromString<StorefrontConfigPayload>(json.encodeToString(config))
        assertEquals(config, decoded)
        assertEquals(4, ShippingRateConfig.defaultShippingRateOptions().size)

        val plugin = PluginStateDto(
            pluginId = "royal-mail",
            pluginType = "SHIPPING",
            name = "Royal Mail",
            isEnabled = true,
            configSchema = listOf(PluginConfigFieldSchema(key = "rate", label = "Rate", type = "number")),
        )
        val decodedPlugins = json.decodeFromString<PluginsListResponse>(
            json.encodeToString(PluginsListResponse(listOf(plugin))),
        )
        assertEquals(listOf(plugin), decodedPlugins.plugins)
    }

    @Test
    fun `StorefrontModels listing customer order and sync DTOs round-trip cleanly`() {
        val listing = ListingPayload(
            inventoryItemId = "inv-1",
            pricing = ListingPricing(
                askingPrice = 42.50,
                listingFormat = ListingFormat.BEST_OFFER,
                bestOffer = BestOfferConfig(enabled = true, autoAcceptPrice = 40.0, minimumOfferPrice = 35.0),
            ),
            item = ListingItemDetails(
                title = "1902 Crown",
                sku = "UK-1902-CR",
                certification = ListingCertification(service = "NGC", certNumber = "12345", grade = "MS62"),
                catalogReferences = listOf(StorefrontCatalogRef(publisher = "Spink", code = "3978")),
                imageHashes = listOf(ListingImageHash(hash = "abc123", role = "OBVERSE")),
            ),
        )
        assertEquals(listing, json.decodeFromString<ListingPayload>(json.encodeToString(listing)))

        val customer = StorefrontCustomerDto(
            id = "cust-1",
            email = "collector@example.com",
            name = "Jane Doe",
            totalSpent = 120.5,
            addresses = listOf(
                StorefrontCustomerAddressDto(
                    id = "addr-1",
                    customerId = "cust-1",
                    recipientName = "Jane Doe",
                    line1 = "10 High St",
                    city = "London",
                    postcode = "SW1A 1AA",
                    isDefault = true,
                ),
            ),
        )
        assertEquals("Jane Doe", customer.fullName)
        assertEquals(120.5, customer.totalSpentGbp)
        assertEquals(customer, json.decodeFromString<StorefrontCustomerDto>(json.encodeToString(customer)))

        val order = StorefrontOrderDto(
            id = "ord-1",
            orderNumber = "ORD-1001",
            customerId = "cust-1",
            customerEmail = "collector@example.com",
            customerName = "Jane Doe",
            status = "PAID",
            paymentMethod = "STRIPE",
            subtotalAmount = 42.5,
            shippingOptionId = "uk_1st",
            shippingLabel = "Royal Mail 1st Class",
            shippingAmount = 1.25,
            totalAmount = 43.75,
            createdAt = "2026-11-20T10:00:00Z",
            updatedAt = "2026-11-20T10:00:00Z",
            items = listOf(
                StorefrontOrderItemDto(
                    id = "oi-1",
                    orderId = "ord-1",
                    inventoryItemId = "inv-1",
                    sku = "UK-1902-CR",
                    title = "1902 Crown",
                    price = 42.5,
                ),
            ),
        )
        assertEquals(order, json.decodeFromString<StorefrontOrderDto>(json.encodeToString(order)))

        val event = SyncEvent(
            eventId = "evt-1",
            timestamp = "2026-11-20T10:05:00Z",
            type = "INQUIRY_RECEIVED",
            inventoryItemId = "inv-1",
            inquiryDetails = InquiryDetails(senderName = "Jane", senderEmail = "collector@example.com", message = "Hi"),
        )
        assertEquals(event, json.decodeFromString<SyncEvent>(json.encodeToString(event)))
    }

    @Test
    fun `StorefrontHealthAndStatusModels enums and health vault DTOs behave identically`() {
        assertEquals(BackofficeListingStatus.ERROR, BackofficeListingStatus.normalizeRemote("ACTIVE", hasNoImages = true))
        assertEquals(BackofficeListingStatus.ERROR, BackofficeListingStatus.normalizeRemote("FOR_SALE", hasNoImages = true))
        assertEquals(BackofficeListingStatus.RESERVED, BackofficeListingStatus.normalizeRemote("reserved", hasNoImages = true))
        assertTrue(BackofficeListingStatus.ACTIVE.isLiveOnStorefront)
        assertFalse(BackofficeListingStatus.SOLD.isLiveOnStorefront)

        assertEquals(WarehouseItemStatus.FOR_SALE_INVALID, WarehouseItemStatus.FOR_SALE_VALIDATION.normalized())
        assertTrue(WarehouseItemStatus.FOR_SALE_INVALID.isForSaleLike)

        assertEquals(InquiryStatus.CONVERTED_TO_HOLD, InquiryStatus.fromRaw("RESERVED"))
        assertTrue(InquiryStatus.CONVERTED_TO_HOLD.isConvertedOrReserved)
        assertNull(InquiryStatus.fromRaw(""))

        assertEquals(ReservationStatus.PENDING_PAYMENT, ReservationStatus.fromRaw("ON_HOLD"))
        assertEquals(ReservationStatus.PAID_SOLD, ReservationStatus.fromRaw("DISPATCHED"))
        assertEquals(ReservationStatus.EXPIRED_RELEASED, ReservationStatus.fromRaw("RELEASED"))
        assertTrue(ReservationStatus.PENDING_PAYMENT.isActiveOrPaid)

        assertEquals("PAYPAL_INVOICE", PaymentMethod.normalizeDbCode("paypal"))
        assertEquals("BACS", PaymentMethod.normalizeDbCode("bank_transfer"))
        assertEquals("OTHER", PaymentMethod.normalizeDbCode("cash"))

        val health = HealthResponse(
            status = "ok",
            listingCount = 42,
            metrics = StorefrontHealthMetricsDto(
                actionQueue = ActionQueueMetricsDto(ordersReadyToDispatch = 2, totalActionRequired = 2),
                backofficeSync = BackofficeSyncMetricsDto(daemonOnline = true, parityOk = true),
            ),
        )
        assertEquals(health, json.decodeFromString<HealthResponse>(json.encodeToString(health)))

        val vault = VaultSnapshotStatusDto(available = true, sizeBytes = 1024L, snapshotCount = 3)
        assertEquals(vault, json.decodeFromString<VaultSnapshotStatusDto>(json.encodeToString(vault)))
    }

    @Test
    fun `OcfArchiveParser parses synthesizes resolves and merges pages accurately`() = runTest {
        // 1. Unsupported format rejected
        assertFailsWith<IllegalArgumentException> {
            OcfArchiveParser.parse("""{"format":"unknown_v9","items":[]}""")
        }

        // 2. Root array of sold items synthesizes customer + order
        val soldArrayJson = """
            [
              {
                "id": "item-1",
                "sku": "SKU-001",
                "country": "United Kingdom",
                "denomination": "1 Crown",
                "year": 1902,
                "status": "SOLD",
                "sold_price": 55.0,
                "sold_date": "2025-06-01",
                "buyer_email": "Buyer@Example.com",
                "buyer_name": "Alice Collector",
                "order_id": "42",
                "primaryImageHash": "hash-abc"
              }
            ]
        """.trimIndent()
        val synthesizedDoc = OcfArchiveParser.parse(soldArrayJson)
        assertEquals(1, synthesizedDoc.customers.size)
        assertEquals(1, synthesizedDoc.orders.size)
        assertEquals("LEGACY-42", synthesizedDoc.orders.first().orderNumber)
        assertEquals("United Kingdom 1 Crown 1902", synthesizedDoc.orders.first().items.first().title)

        // 3. resolveLocalMirrorEntities matches existing listing SKU, maps flat customer address, and creates unclaimed customer
        val existingListing = Storefront_listing(
            inventory_item_id = "wh-inv-99",
            storefront_listing_id = "sf-listing-99",
            sku = "SKU-001",
            target_channel = "DIRECT",
            channel_custom_name = null,
            external_listing_id = null,
            external_listing_url = null,
            showcase_url = null,
            listing_status = "SOLD",
            asking_price = 55.0,
            currency = "GBP",
            allow_best_offer = 0L,
            auto_accept_price = null,
            minimum_offer_price = null,
            listing_title_override = null,
            seller_notes = null,
            payload_json = "{}",
            last_error_message = null,
            last_synced_at = null,
            created_at = "2025-01-01T00:00:00Z",
            updated_at = "2025-01-01T00:00:00Z",
        )
        val doc = OcfDocument(
            customers = listOf(
                OcfCustomer(
                    email = "flat@example.com",
                    fullName = "Bob Flat",
                    addressLine1 = "1 Main Rd",
                    city = "York",
                    postalCode = "YO1 1AA",
                    countryCode = "GB",
                ),
            ),
            orders = listOf(
                OcfOrder(
                    orderNumber = "ORD-77",
                    customerEmail = "unclaimed@example.com",
                    customerName = "Unclaimed Buyer",
                    shippingAmount = 2.0,
                    items = listOf(OcfOrderItem(sku = "sku-001", title = "1902 Crown", price = 50.0)),
                ),
            ),
            pages = OcfPages(
                about = OcfAboutPage(headline = "New About", bodyMarkdown = "Updated bio"),
                terms = OcfTermsPage(termsMarkdown = "New terms"),
            ),
        )
        val resolved = OcfArchiveParser.resolveLocalMirrorEntities(
            doc = doc,
            existingListingsBySku = mapOf("SKU-001" to existingListing),
        )
        assertEquals(1, resolved.orders.size)
        val orderDto = resolved.orders.first()
        assertEquals(52.0, orderDto.totalAmount)
        assertEquals("wh-inv-99", orderDto.items.first().inventoryItemId)
        assertEquals("sf-listing-99", orderDto.items.first().listingId)
        assertEquals(2, resolved.customers.size)
        val flatCust = resolved.customers.first { it.email == "flat@example.com" }
        assertEquals(1, flatCust.addresses.size)
        assertEquals("1 Main Rd", flatCust.addresses.first().line1)
        val unclaimed = resolved.customers.first { it.email == "unclaimed@example.com" }
        assertEquals("LEGACY_UNCLAIMED", unclaimed.status)
        assertEquals(52.0, unclaimed.totalSpent)

        // 4. applyToLocalMirror persists customers, orders, and merges pages
        var savedCustomers = 0
        var savedOrders = 0
        var mergedConfig: StorefrontConfigPayload? = null
        val baseConfig = StorefrontConfigPayload(
            branding = StorefrontBranding(storeName = "Shop"),
            aboutPage = StorefrontAboutPage(headline = "Old About", bodyMarkdown = "Old"),
            contactPage = StorefrontContactPage(headline = "Contact"),
            termsPage = StorefrontTermsPage(headline = "Terms", termsMarkdown = "Old terms"),
        )
        val summary = OcfArchiveParser.applyToLocalMirror(
            rawJson = json.encodeToString(doc),
            warehouseGateway = null,
            existingListingsBySku = mapOf("SKU-001" to existingListing),
            existingConfig = baseConfig,
            upsertCustomers = { savedCustomers = it.size },
            upsertOrders = { savedOrders = it.size },
            saveConfig = { mergedConfig = it },
        )
        assertEquals(2, savedCustomers)
        assertEquals(1, savedOrders)
        assertTrue(summary.updatedLocalPages)
        val nonNullConfig = assertNotNull(mergedConfig)
        assertEquals("New About", nonNullConfig.aboutPage.headline)
        assertEquals("Updated bio", nonNullConfig.aboutPage.bodyMarkdown)
        assertEquals("New terms", nonNullConfig.termsPage.termsMarkdown)
    }

    @Test
    fun `Decomposed Storefront and OCF model files stay within line budgets`() {
        val repoRoot = File(".").canonicalFile.let { cwd ->
            if (File(cwd, "backoffice-core").exists()) cwd else cwd.parentFile
        }
        val searchRoots = listOf(
            File(repoRoot, "backoffice-contract/src"),
            File(repoRoot, "backoffice-core/src"),
        )
        val coreSrcRoot = File(repoRoot, "backoffice-core/src")
        val fileBudgets = mapOf(
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontModels.kt" to 420,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontConfigModels.kt" to 260,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontHealthAndStatusModels.kt" to 420,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/OcfModels.kt" to 300,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/OcfArchiveParser.kt" to 600,
        )
        for ((relPath, maxLines) in fileBudgets) {
            val file = searchRoots.map { File(it, relPath) }.firstOrNull { it.exists() }
            assertNotNull(file, "Missing expected file $relPath")
            val lineCount = file.readLines().size
            assertTrue(lineCount <= maxLines, "Expected $relPath <= $maxLines lines, but was $lineCount")
        }

        // Also enforce that OcfArchiveParser.resolveLocalMirrorEntities stays decomposed
        val parserLines = File(
            coreSrcRoot,
            "commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/OcfArchiveParser.kt",
        ).readLines()
        val startIdx = parserLines.indexOfFirst { it.trimStart().startsWith("suspend fun resolveLocalMirrorEntities(") }
        assertTrue(startIdx >= 0, "Could not locate resolveLocalMirrorEntities")
        val indent = parserLines[startIdx].takeWhile { it == ' ' }
        val endIdx = (startIdx + 1 until parserLines.size).firstOrNull { parserLines[it] == "$indent}" }
            ?: (parserLines.size - 1)
        val fnLines = endIdx - startIdx + 1
        assertTrue(fnLines <= 100, "Expected resolveLocalMirrorEntities <= 100 lines, but was $fnLines")
    }
}
