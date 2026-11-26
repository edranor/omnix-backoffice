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

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostalAddressTest {

    @Test
    fun `PostalAddress normalizes Storefront JSON, legacy Drupal keys, and raw strings canonically`() {
        val structured = PostalAddress.fromJson(
            rawJson = """{"line1":"42 High Street","city":"Winchester","postcode":"SO23 9BL","countryName":"United Kingdom"}""",
        )
        assertEquals("42 High Street\nWinchester\nSO23 9BL\nUnited Kingdom", structured?.toMultilineString())

        val drupal = PostalAddress.fromJson(
            element = buildJsonObject {
                put("thoroughfare", "10 Downing Street")
                put("locality", "London")
                put("postal_code", "SW1A 2AA")
                put("country", "GB")
            },
        )
        assertNotNull(drupal)
        assertEquals("10 Downing Street\nLondon\nSW1A 2AA\nGB", drupal.toMultilineString())
        val roundTripped = PostalAddress.fromJson(rawJson = drupal.toCanonicalJson())
        assertEquals(drupal, roundTripped)

        val raw = PostalAddress.fromJson(rawJson = """{"raw":"1 Baker St\nLondon\nNW1 6XE"}""")
        assertEquals("1 Baker St\nLondon\nNW1 6XE", raw?.toMultilineString())

        assertNull(PostalAddress.fromJson(rawJson = "{}"))
        assertNull(PostalAddress.fromJson(element = JsonPrimitive("   ")))
    }

    @Test
    fun `BackofficeRepository normalizes shipping_address_json at persistence boundary and UnifiedOrderAggregator populates addresses`() {
        val tempDir = Files.createTempDirectory("omnix-postal-addr-test").toFile()
        val managedDb = BackofficeDatabaseFactory.createManagedDatabase(File(tempDir, "backoffice.db"))
        val repo = BackofficeRepository(managedDb.database)
        try {
            repo.setSetting(BackofficeSettingKeys.STOREFRONT_URL, "https://shop.example.test")
            val archiveFile = File(tempDir, "drupal-archive.json")
            archiveFile.writeText(
                """
                {
                  "customers": [
                    {
                      "email": "collector@example.com",
                      "name": "Arthur Pendelton",
                      "addresses": [
                        {
                          "line1": "12 Castle Road",
                          "city": "Edinburgh",
                          "postalCode": "EH1 2NG",
                          "countryName": "United Kingdom",
                          "isDefault": true
                        }
                      ]
                    }
                  ],
                  "orders": [
                    {
                      "orderNumber": "DRUPAL-1001",
                      "customerEmail": "collector@example.com",
                      "customerName": "Arthur Pendelton",
                      "status": "DISPATCHED",
                      "createdAt": "2025-05-01T10:00:00Z",
                      "items": [
                        { "sku": "COIN-101", "title": "1887 Florin", "price": 55.0 }
                      ]
                    }
                  ]
                }
                """.trimIndent(),
            )
            repo.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, archiveFile.absolutePath)

            // Persist a mirrored order containing legacy Drupal field names and verify write-boundary normalization
            repo.upsertStorefrontOrders(
                listOf(
                    StorefrontOrderDto(
                        id = "ord_m1",
                        orderNumber = "ORD-2026-0099",
                        customerId = "cust_m1",
                        customerEmail = "buyer@example.com",
                        customerName = "Beatrice Potter",
                        status = "DISPATCHED",
                        paymentMethod = "PAYPAL",
                        subtotalAmount = 90.0,
                        shippingOptionId = "uk_1st",
                        shippingLabel = "Royal Mail 1st Class",
                        shippingAmount = 3.50,
                        totalAmount = 93.50,
                        shippingAddressJson = """{"thoroughfare":"Hill Top","locality":"Sawrey","postal_code":"LA22 0LF","country":"United Kingdom"}""",
                        createdAt = "2026-05-01T10:00:00Z",
                        updatedAt = "2026-05-01T10:00:00Z",
                        items = listOf(
                            StorefrontOrderItemDto(
                                id = "oi_1",
                                orderId = "ord_m1",
                                inventoryItemId = "inv_1",
                                sku = "COIN-202",
                                title = "1902 Crown",
                                price = 90.0,
                            ),
                        ),
                    ),
                ),
            )
            val storedOrder = repo.getAllStorefrontOrders().first { it.orderNumber == "ORD-2026-0099" }
            assertTrue(storedOrder.shippingAddressJson.contains(""""line1":"Hill Top""""))
            assertTrue(storedOrder.shippingAddressJson.contains(""""postcode":"LA22 0LF""""))

            UnifiedOrderAggregator.clearArchiveCache()
            val merged = UnifiedOrderAggregator(repo).mergeReservationsWithMirrorAndArchive(
                localReservations = emptyList(),
                mirroredOrders = repo.getAllStorefrontOrders(),
                baseUrl = "https://shop.example.test",
            )

            val drupalRow = merged.firstOrNull { it.payment_reference == "DRUPAL-1001" }
            assertNotNull(drupalRow)
            assertEquals("12 Castle Road\nEdinburgh\nEH1 2NG\nUnited Kingdom", drupalRow.buyer_postal_address)

            val mirroredRow = merged.firstOrNull { it.payment_reference == "ORD-2026-0099" }
            assertNotNull(mirroredRow)
            assertEquals("Hill Top\nSawrey\nLA22 0LF\nUnited Kingdom", mirroredRow.buyer_postal_address)
        } finally {
            UnifiedOrderAggregator.clearArchiveCache()
            managedDb.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `OcfArchiveParser normalizes Drupal shippingAddress and falls back to customer address on import`() = runTest {
        val rawOcf = """
            {
              "format": "omnix_common_v1",
              "customers": [
                {
                  "email": "collector@example.com",
                  "name": "Arthur Pendelton",
                  "addresses": [
                    {
                      "line1": "12 Castle Road",
                      "city": "Edinburgh",
                      "postalCode": "EH1 2NG",
                      "countryName": "United Kingdom",
                      "isDefault": true
                    }
                  ]
                }
              ],
              "orders": [
                {
                  "orderNumber": "DRUPAL-NO-ADDR",
                  "customerEmail": "collector@example.com",
                  "customerName": "Arthur Pendelton",
                  "status": "DISPATCHED",
                  "items": [
                    { "sku": "COIN-101", "title": "1887 Florin", "price": 55.0 }
                  ]
                },
                {
                  "orderNumber": "DRUPAL-LEGACY-KEYS",
                  "customerEmail": "collector@example.com",
                  "customerName": "Arthur Pendelton",
                  "status": "DISPATCHED",
                  "shippingAddress": {
                    "thoroughfare": "10 Downing Street",
                    "locality": "London",
                    "postal_code": "SW1A 2AA",
                    "country": "United Kingdom"
                  },
                  "items": [
                    { "sku": "COIN-102", "title": "1889 Crown", "price": 75.0 }
                  ]
                }
              ]
            }
        """.trimIndent()

        val doc = OcfArchiveParser.parse(rawOcf)
        val parsed = OcfArchiveParser.resolveLocalMirrorEntities(doc)

        val fallbackOrder = parsed.orders.first { it.orderNumber == "DRUPAL-NO-ADDR" }
        assertEquals(
            "12 Castle Road\nEdinburgh\nEH1 2NG\nUnited Kingdom",
            PostalAddress.fromJson(rawJson = fallbackOrder.shippingAddressJson)?.toMultilineString(),
        )
        assertTrue(fallbackOrder.shippingAddressJson.contains(""""line1":"12 Castle Road""""))

        val legacyOrder = parsed.orders.first { it.orderNumber == "DRUPAL-LEGACY-KEYS" }
        assertEquals(
            "10 Downing Street\nLondon\nSW1A 2AA\nUnited Kingdom",
            PostalAddress.fromJson(rawJson = legacyOrder.shippingAddressJson)?.toMultilineString(),
        )
        assertTrue(legacyOrder.shippingAddressJson.contains(""""line1":"10 Downing Street""""))
        assertTrue(legacyOrder.shippingAddressJson.contains(""""postcode":"SW1A 2AA""""))
    }
}
