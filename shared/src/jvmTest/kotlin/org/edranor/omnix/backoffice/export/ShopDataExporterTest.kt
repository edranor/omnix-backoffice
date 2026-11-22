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

package org.edranor.omnix.backoffice.export

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.PaymentMethodConfig
import org.edranor.omnix.backoffice.storefront.domain.SmtpServerConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShopDataExporterTest {

    @Test
    fun `export writes OCF CSVs Markdown pages optional images and zip while excluding secrets and cost`() = runTest {
        val tempRoot = Files.createTempDirectory("shop-export-test").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            val repository = BackofficeRepository(db)

            val fakeWarehouse = ExportFakeWarehouseGateway()
            val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            fakeWarehouse.imagesByHash["hash_img_1"] = pngHeader
            fakeWarehouse.items["item_sov_1"] = WarehouseItemSummary(
                inventoryItemId = "item_sov_1",
                categoryCode = "coins",
                title = "1912 Gold Sovereign",
                countryName = "United Kingdom",
                issueYear = 1912,
                faceValue = "1 Pound",
                conditionCode = "AU",
                purchasePrice = 345.67,
                askingPrice = 495.00,
                storageLocation = "Safe Drawer A-3",
                acquiredFrom = "Private Dealer Secret",
                sku = "GOLD-0001",
                sellerNotes = "Clean lustre",
                details = mapOf(
                    "mint" to "London",
                    "purchase_price" to "345.67",
                    "storage_location" to "Safe Drawer A-3",
                ),
                images = listOf(WarehouseImageInfo(hash = "hash_img_1", isPrimary = true)),
            )

            repository.saveListing(
                inventoryItemId = "item_sov_1",
                storefrontListingId = "lst_sov_1",
                sku = "GOLD-0001",
                listingStatus = "ACTIVE",
                askingPrice = 495.00,
                payloadJson = """
                    {
                      "inventoryItemId": "item_sov_1",
                      "sku": "GOLD-0001",
                      "targetChannel": "DIRECT",
                      "pricing": {"askingPrice": 495.00, "currency": "GBP"},
                      "item": {
                        "title": "1912 Gold Sovereign",
                        "categoryCode": "coins",
                        "countryName": "United Kingdom",
                        "issueYear": 1912,
                        "faceValue": "1 Pound",
                        "conditionCode": "AU",
                        "attributes": {
                          "mint": "London",
                          "purchase_price": "345.67",
                          "acquired_from": "Private Dealer Secret"
                        },
                        "imageHashes": [{"hash": "hash_img_1", "role": "PRIMARY"}],
                        "sellerNotes": "Clean lustre"
                      }
                    }
                """.trimIndent(),
            )

            repository.upsertStorefrontCustomers(
                listOf(
                    StorefrontCustomerDto(
                        id = "cust_1",
                        email = "buyer@example.co.uk",
                        name = "Arthur Collector",
                        phone = "+44 1234 567890",
                        emailVerified = true,
                        status = "ACTIVE",
                        invoiceApproved = true,
                        orderCount = 1,
                        totalSpent = 500.00,
                        addresses = listOf(
                            StorefrontCustomerAddressDto(
                                id = "addr_1",
                                customerId = "cust_1",
                                recipientName = "Arthur Collector",
                                line1 = "10 High Street",
                                city = "Cambridge",
                                postcode = "CB1 1AA",
                                countryCode = "GB",
                                countryName = "United Kingdom",
                                isDefault = true,
                            ),
                        ),
                        createdAt = "2026-10-10T09:00:00Z",
                        updatedAt = "2026-10-10T09:00:00Z",
                    ),
                ),
            )

            repository.upsertStorefrontOrders(
                listOf(
                    StorefrontOrderDto(
                        id = "ord_1",
                        orderNumber = "ORD-1001",
                        customerId = "cust_1",
                        customerEmail = "buyer@example.co.uk",
                        customerName = "Arthur Collector",
                        status = "DISPATCHED",
                        paymentMethod = "STRIPE",
                        subtotalAmount = 495.00,
                        shippingOptionId = "standard",
                        shippingLabel = "Tracked Delivery",
                        shippingAmount = 5.00,
                        totalAmount = 500.00,
                        currency = "GBP",
                        createdAt = "2026-10-11T12:00:00Z",
                        updatedAt = "2026-10-12T12:00:00Z",
                        items = listOf(
                            StorefrontOrderItemDto(
                                id = "li_1",
                                orderId = "ord_1",
                                inventoryItemId = "item_sov_1",
                                listingId = "lst_sov_1",
                                sku = "GOLD-0001",
                                title = "1912 Gold Sovereign",
                                price = 495.00,
                                currency = "GBP",
                                primaryImageHash = "hash_img_1",
                            ),
                        ),
                    ),
                ),
            )

            repository.setSetting("storefront_token", "super_secret_storefront_bearer")
            repository.setSetting("pulse_api_key", "super_secret_pulse_key")
            repository.saveStorefrontConfigSnapshot(
                StorefrontConfigPayload(
                    branding = StorefrontBranding(storeName = "Heritage Coins", tagline = "Fine Numismatics"),
                    aboutPage = StorefrontAboutPage(headline = "About Heritage", bodyMarkdown = "Trusted since 2010."),
                    contactPage = StorefrontContactPage(
                        headline = "Contact",
                        bodyMarkdown = "Reach out anytime.",
                        publicEmail = "hello@heritage.example",
                    ),
                    termsPage = StorefrontTermsPage(
                        headline = "Terms",
                        termsMarkdown = "All coins guaranteed genuine.",
                        shippingAndReturnsMarkdown = "14 day returns.",
                    ),
                    paymentMethods = PaymentMethodConfig(
                        stripePublishableKey = "pk_live_public",
                        stripeSecretKey = "sk_live_MUST_NOT_LEAK",
                        paypalClientId = "paypal_id_public",
                        paypalClientSecret = "paypal_secret_MUST_NOT_LEAK",
                    ),
                    smtpConfig = SmtpServerConfig(
                        host = "smtp.heritage.example",
                        user = "mailer",
                        pass = "smtp_password_MUST_NOT_LEAK",
                    ),
                ),
            )

            val exporter = ShopDataExporter(repository = repository, warehouseGateway = fakeWarehouse)
            val result = exporter.export(
                ShopExportOptions(
                    outputDirectory = tempRoot.absolutePath,
                    includeImages = true,
                    createZipArchive = true,
                ),
            )

            assertEquals(1, result.productCount)
            assertEquals(1, result.customerCount)
            assertEquals(1, result.orderCount)
            assertEquals(4, result.pageCount)
            assertEquals(1, result.imageCount)

            val zipFile = File(result.outputPath)
            assertTrue(zipFile.exists() && zipFile.name.endsWith(".zip"))
            val bundleDir = File(tempRoot, zipFile.nameWithoutExtension)
            assertTrue(bundleDir.exists() && bundleDir.isDirectory)

            val ocfFile = File(bundleDir, "ocf_shop_export.json")
            val productsCsv = File(bundleDir, "products.csv")
            val customersCsv = File(bundleDir, "customers.csv")
            val ordersCsv = File(bundleDir, "orders.csv")
            val exportedImage = File(bundleDir, "images/hash_img_1.png")
            assertTrue(ocfFile.exists())
            assertTrue(productsCsv.exists())
            assertTrue(customersCsv.exists())
            assertTrue(ordersCsv.exists())
            assertTrue(exportedImage.exists())
            assertTrue(File(bundleDir, "pages/about.md").readText().contains("Trusted since 2010."))
            assertTrue(File(bundleDir, "pages/contact.md").readText().contains("hello@heritage.example"))
            assertTrue(File(bundleDir, "pages/terms.md").readText().contains("All coins guaranteed genuine."))
            assertTrue(File(bundleDir, "pages/shipping-returns.md").readText().contains("14 day returns."))

            val roundTripped = OcfArchiveParser.parse(ocfFile.readText())
            assertEquals("omnix_common_v1", roundTripped.format)
            assertEquals(1, roundTripped.items.size)
            assertEquals("GOLD-0001", roundTripped.items.single().sku)
            assertEquals(1, roundTripped.customers.size)
            assertEquals(1, roundTripped.orders.size)
            assertEquals("About Heritage", roundTripped.pages?.about?.headline)

            val allExportText = buildString {
                append(ocfFile.readText())
                append('\n')
                append(productsCsv.readText())
                append('\n')
                append(customersCsv.readText())
                append('\n')
                append(ordersCsv.readText())
            }
            val forbiddenSecrets = listOf(
                "345.67",
                "purchasePrice",
                "purchase_price",
                "passwordHash",
                "Safe Drawer A-3",
                "Private Dealer Secret",
                "sk_live_MUST_NOT_LEAK",
                "paypal_secret_MUST_NOT_LEAK",
                "smtp_password_MUST_NOT_LEAK",
                "super_secret_storefront_bearer",
                "super_secret_pulse_key",
            )
            forbiddenSecrets.forEach { secret ->
                assertFalse(allExportText.contains(secret), "Export leaked restricted field/value: $secret")
            }

            ZipFile(zipFile).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toSet()
                assertTrue("ocf_shop_export.json" in entries)
                assertTrue("products.csv" in entries)
                assertTrue("customers.csv" in entries)
                assertTrue("orders.csv" in entries)
                assertTrue("pages/about.md" in entries)
                assertTrue("images/hash_img_1.png" in entries)
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class ExportFakeWarehouseGateway : WarehouseGateway {
        val items = mutableMapOf<String, WarehouseItemSummary>()
        val imagesByHash = mutableMapOf<String, ByteArray>()

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = items[inventoryItemId]
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> =
            items[inventoryItemId]?.images.orEmpty()
        override suspend fun getImageBytes(hash: String): ByteArray? = imagesByHash[hash]
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = true
        override suspend fun clearAllStorefrontTracking(): Int = 0
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = true
    }
}
