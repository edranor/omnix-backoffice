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

package org.edranor.omnix.backoffice.warehouse

import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WarehouseValidationAndWriteTest : SqliteWarehouseGatewayTestBase() {

    @Test
    fun testClearAllStorefrontTracking() = runTest {
        val tempDb = File.createTempFile("warehouse_clear_tracking_", ".db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("CREATE TABLE inventory_item (id TEXT PRIMARY KEY, status TEXT)")
                    stmt.execute(
                        "CREATE TABLE inventory_item_storefront (" +
                            "inventory_item_id TEXT PRIMARY KEY, listing_status TEXT, " +
                            "storefront_listing_id TEXT, target_channel TEXT, updated_at TEXT)",
                    )
                    stmt.execute("INSERT INTO inventory_item VALUES ('item_1', 'RESERVED')")
                    stmt.execute("INSERT INTO inventory_item VALUES ('item_2', 'FOR_SALE')")
                    stmt.execute("INSERT INTO inventory_item VALUES ('item_3', 'SOLD')")
                    stmt.execute("INSERT INTO inventory_item_storefront VALUES ('item_1', 'RESERVED', 'sf_1', 'DIRECT', '2026-04-01')")
                    stmt.execute("INSERT INTO inventory_item_storefront VALUES ('item_2', 'ACTIVE', 'sf_2', 'EBAY', '2026-04-01')")
                }
            }

            val gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDb.absolutePath)
            val cleared = gateway.clearAllStorefrontTracking()
            assertEquals(2, cleared)

            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.prepareStatement("SELECT COUNT(*) FROM inventory_item_storefront").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
                c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'item_1'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("FOR_SALE", rs.getString(1))
                }
                c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'item_3'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("SOLD", rs.getString(1))
                }
            }
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun testForSaleValidationAutoHealsWhenImagesAdded() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE IF NOT EXISTS inventory_item_financial (inventory_item_id TEXT PRIMARY KEY, current_value REAL)")
                stmt.execute("INSERT OR REPLACE INTO inventory_item_financial VALUES ('inv_sov_1', 12.50)")
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE_INVALID' WHERE id = 'inv_sov_1'")
                stmt.execute("DELETE FROM inventory_item_image WHERE inventory_item_id = 'inv_sov_1'")
            }
        }

        val beforeImages = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(beforeImages)
        assertEquals(12.50, beforeImages.askingPrice)
        assertEquals("FOR_SALE_INVALID", beforeImages.status)

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("INSERT INTO inventory_item_image VALUES ('img_healed_1', 'inv_sov_1', 'hash_healed_1', 'Obverse', 1, 0)")
            }
        }

        val afterImages = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(afterImages)
        assertEquals("FOR_SALE", afterImages.status)

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE_INVALID", rs.getString(1), "Read must not mutate inventory_item.status")
            }
        }

        val updatedCount = gateway.reconcileValidationStatuses(allowZeroPrice = false)
        assertTrue(updatedCount >= 1)

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE", rs.getString(1))
            }
        }
    }

    @Test
    fun testWarehouseItemAlwaysMapsTargetChannelToDirect() = runTest {
        val item = gateway.getItemById("inv_sov_1")
        assertNotNull(item)
        assertEquals("DIRECT", item.targetChannel)
    }

    @Test
    fun testValidationIssuesFlagsMissingYearAndHoldsInForSaleValidation() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("INSERT INTO country VALUES ('cnt_th', 'TH', 'Thailand');")
                stmt.execute(
                    """
                    INSERT INTO reference_item (id, category_id, country_id, title, issue_year, face_value, details)
                    VALUES ('ref_thai_34915', 'cat_coins', 'cnt_th', NULL, NULL, '10 Baht', '{"Drupal NID":"34915","Price":"0.30 GBP"}');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item (id, reference_item_id, condition_id, status)
                    VALUES ('inv_thai_34915', 'ref_thai_34915', 1, 'FOR_SALE');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item_image (id, inventory_item_id, image_hash, caption, is_primary, sort_order)
                    VALUES ('img_thai_34915', 'inv_thai_34915', 'hash_test_img', 'Obverse', 1, 0);
                    """.trimIndent(),
                )
            }
        }

        val item = gateway.getItemById("inv_thai_34915")
        assertNotNull(item)
        assertEquals("Thailand 10 Baht", item.title)
        assertEquals("FOR_SALE_INVALID", item.status)
        assertEquals(listOf("Missing Year"), item.validationIssues())
    }

    @Test
    fun testGetAvailableCountriesIncludesVariousAndExcludesUnknown() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("INSERT INTO country VALUES ('cnt_unk', NULL, 'Unknown Country');")
            }
        }

        val countries = gateway.getAvailableCountries()
        assertTrue(countries.contains("Various"))
        assertTrue(countries.contains("United Kingdom"))
        assertTrue(countries.none { it.equals("Unknown Country", ignoreCase = true) })
    }

    @Test
    fun testApplyValidationFixesSetsCountryYearAndPriceAndHealsStatus() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("INSERT INTO country VALUES ('cnt_unk', NULL, 'Unknown Country');")
                stmt.execute(
                    """
                    INSERT INTO reference_item (id, category_id, country_id, title, issue_year, face_value, details)
                    VALUES ('ref_lot_unk', 'cat_coins', 'cnt_unk', 'Mixed World Coins', NULL, '1 Shilling', '{"Drupal NID":"99001"}');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item (id, reference_item_id, condition_id, status)
                    VALUES ('inv_lot_unk', 'ref_lot_unk', 1, 'FOR_SALE_INVALID');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item_image (id, inventory_item_id, image_hash, caption, is_primary, sort_order)
                    VALUES ('img_lot_unk', 'inv_lot_unk', 'hash_test_img', 'Obverse', 1, 0);
                    """.trimIndent(),
                )
            }
        }

        val before = gateway.getItemById("inv_lot_unk")
        assertNotNull(before)
        assertEquals("FOR_SALE_INVALID", before.status)
        assertTrue(before.isCountryInError())
        assertTrue(before.isYearInError())
        assertTrue(before.isPriceInError())

        val ok = gateway.applyValidationFixes(
            WarehouseValidationFix(
                inventoryItemId = "inv_lot_unk",
                countryName = "Various",
                issueYear = 1953L,
                askingPrice = 12.50,
            ),
        )
        assertTrue(ok)

        val after = gateway.getItemById("inv_lot_unk")
        assertNotNull(after)
        assertEquals("Various", after.countryName)
        assertEquals("VAR", after.countryCode)
        assertEquals(1953L, after.issueYear)
        assertEquals(12.50, after.askingPrice)
        assertEquals("FOR_SALE", after.status)
        assertTrue(after.validationIssues().isEmpty())

        gateway.applyValidationFixes(
            WarehouseValidationFix(
                inventoryItemId = "inv_lot_unk",
                countryName = "United Kingdom",
            ),
        )
        val afterSecondAttempt = gateway.getItemById("inv_lot_unk")
        assertNotNull(afterSecondAttempt)
        assertEquals("Various", afterSecondAttempt.countryName)
    }

    @Test
    fun testFinancialPurchasePriceAndSoldPricePopulatedInWarehouseItemSummary() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS inventory_item_financial (
                        inventory_item_id TEXT PRIMARY KEY,
                        purchase_price REAL,
                        current_value REAL,
                        sold_price REAL,
                        currency TEXT DEFAULT 'GBP'
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT OR REPLACE INTO inventory_item_financial (inventory_item_id, purchase_price, current_value, sold_price, currency)
                    VALUES ('inv_sov_1', 310.00, 480.00, 495.00, 'GBP');
                    """.trimIndent(),
                )
            }
        }

        val byId = gateway.getItemById("inv_sov_1")
        assertNotNull(byId)
        assertEquals(310.00, byId.purchasePrice)
        assertEquals(480.00, byId.askingPrice)
        assertEquals(495.00, byId.soldPrice)

        val fromList = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(fromList)
        assertEquals(310.00, fromList.purchasePrice)
        assertEquals(480.00, fromList.askingPrice)
        assertEquals(495.00, fromList.soldPrice)
    }

    @Test
    fun testMissingImagesWithActiveStorefrontMarkedAsErrorAndInvalid() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = 'inv_sov_1'")
                stmt.execute("DELETE FROM inventory_item_image WHERE inventory_item_id = 'inv_sov_1'")
                stmt.execute(
                    "INSERT OR REPLACE INTO inventory_item_storefront (inventory_item_id, listing_status, asking_price) " +
                        "VALUES ('inv_sov_1', 'ACTIVE', 500.0)",
                )
            }
        }

        val items = gateway.getItemsForSale()
        val item = items.find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(item)
        assertEquals("FOR_SALE_INVALID", item.status)
        assertEquals("ERROR", item.storefrontStatus)
        assertTrue(item.validationIssues().contains("Missing Image(s)"))

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE", rs.getString(1), "Read must not mutate inventory_item.status")
            }
            c.prepareStatement("SELECT listing_status, last_error_message FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("ACTIVE", rs.getString(1), "Read must not mutate listing_status")
            }
        }

        val updatedCount = gateway.reconcileValidationStatuses(allowZeroPrice = false)
        assertTrue(updatedCount >= 1)

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE_INVALID", rs.getString(1))
            }
            c.prepareStatement("SELECT listing_status, last_error_message FROM inventory_item_storefront WHERE inventory_item_id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("ERROR", rs.getString(1))
                assertEquals("Missing Image(s)", rs.getString(2))
            }
        }
    }

    @Test
    fun testMarkItemSoldPersistsSoldPriceAndBatchSkipsSiblingDatabases() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS inventory_item_financial (
                        inventory_item_id TEXT PRIMARY KEY,
                        purchase_price REAL,
                        current_value REAL,
                        sold_price REAL,
                        currency TEXT DEFAULT 'GBP'
                    );
                    """.trimIndent(),
                )
            }
        }

        assertTrue(gateway.markItemSold("inv_sov_1", 512.50, "2026-11-17", "Collector X"))
        val updated = gateway.getItemById("inv_sov_1")
        assertNotNull(updated)
        assertEquals(512.50, updated.soldPrice)

        val multiDir = java.nio.file.Files.createTempDirectory("omnix-multi-wh-").toFile()
        try {
            val dbA = File(multiDir, "collection_a.db")
            val dbB = File(multiDir, "collection_b.db")
            tempDbFile.copyTo(dbA, overwrite = true)
            tempDbFile.copyTo(dbB, overwrite = true)
            DriverManager.getConnection("jdbc:sqlite:${dbB.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("DELETE FROM inventory_item_storefront")
                    stmt.execute("DELETE FROM inventory_item")
                }
            }

            val multiGateway = SqliteWarehouseGateway(explicitDatabasePath = multiDir.absolutePath)
            try {
                val batchCount = multiGateway.updateStorefrontTrackingBatch(
                    listOf(
                        WarehouseTrackingUpdate(
                            inventoryItemId = "inv_sov_1",
                            storefrontListingId = "lst_multi_1",
                            sku = "COIN-999",
                            status = "ACTIVE",
                            askingPrice = 499.0,
                            showcaseUrl = "https://shop.example.com/item/lst_multi_1",
                        ),
                    ),
                )
                assertEquals(1, batchCount)
            } finally {
                multiGateway.close()
            }

            DriverManager.getConnection("jdbc:sqlite:${dbB.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.executeQuery("SELECT COUNT(*) FROM inventory_item_storefront").use { rs ->
                        assertTrue(rs.next())
                        assertEquals(0, rs.getInt(1))
                    }
                }
            }
        } finally {
            multiDir.deleteRecursively()
        }
    }

    @Test
    fun testReconcileValidationStatusesRespectsAllowZeroPriceFlag() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = 'inv_sov_1'")
            }
        }

        val updatedAllowZero = gateway.reconcileValidationStatuses(allowZeroPrice = true)
        assertEquals(0, updatedAllowZero)
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE", rs.getString(1))
            }
        }

        val updatedStrict = gateway.reconcileValidationStatuses(allowZeroPrice = false)
        assertEquals(1, updatedStrict)
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE_INVALID", rs.getString(1))
            }
        }
    }

    @Test
    fun testAllWriteAndLookupMethodsReuseSinglePooledConnectionAndSchemaCache() = runTest {
        assertEquals(0, gateway.locator.connectionsOpenedCount.get())
        assertEquals(0, gateway.locator.schemaProbesCount.get())

        assertTrue(gateway.updateStorefrontTracking("inv_sov_1", "lst_pool_1", "COIN-POOL-1", "ACTIVE", 450.0, "https://shop.example.com/1"))
        assertEquals("inv_sov_1", gateway.findItemIdByStorefrontOrSku("COIN-POOL-1"))
        assertTrue(gateway.getAvailableCountries().contains("United Kingdom"))
        assertTrue(gateway.markItemReserved("inv_sov_1"))
        assertTrue(gateway.markItemActive("inv_sov_1"))
        assertTrue(gateway.markItemStatus("inv_sov_1", "FOR_SALE"))
        assertTrue(gateway.addProvenanceNote("inv_sov_1", "Pool test note", "Buyer Inquiry Provenance"))
        assertTrue(gateway.clearSystemNotes("inv_sov_1") >= 1)
        assertEquals(
            1,
            gateway.updateStorefrontTrackingBatch(
                listOf(
                    WarehouseTrackingUpdate(
                        inventoryItemId = "inv_sov_1",
                        storefrontListingId = "lst_pool_1",
                        sku = "COIN-POOL-1",
                        status = "ACTIVE",
                        askingPrice = 460.0,
                        showcaseUrl = "https://shop.example.com/1",
                    ),
                ),
            ),
        )
        assertTrue(gateway.applyValidationFixes(WarehouseValidationFix(inventoryItemId = "inv_sov_1", askingPrice = 475.0)))
        assertTrue(gateway.markItemSold("inv_sov_1", 475.0, "2026-11-20", "Collector"))
        assertTrue(gateway.clearAllStorefrontTracking() >= 1)

        assertEquals(
            1,
            gateway.locator.connectionsOpenedCount.get(),
            "All 12 warehouse write/lookup methods must reuse 1 pooled connection",
        )
        assertEquals(
            1,
            gateway.locator.schemaProbesCount.get(),
            "All 12 warehouse write/lookup methods must reuse cached schema capabilities",
        )
    }

    @Test
    fun testMarkItemsStatusBatchUpdatesExistingItemsAndIgnoresUnknownIds() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE_INVALID' WHERE id = 'inv_sov_1'")
                stmt.execute(
                    """
                    INSERT INTO inventory_item (id, reference_item_id, condition_id, status)
                    VALUES ('inv_sov_2', 'ref_sov_1', 'cond_1', 'FOR_SALE_VALIDATION')
                    """.trimIndent(),
                )
            }
        }

        val updated = gateway.markItemsStatusBatch(
            listOf("inv_sov_1", "inv_sov_2", "inv_nonexistent", "inv_sov_1"),
            "FOR_SALE",
        )
        assertEquals(2, updated)

        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT id, status FROM inventory_item WHERE id IN ('inv_sov_1', 'inv_sov_2')").use { stmt ->
                val statuses = mutableMapOf<String, String>()
                stmt.executeQuery().use { rs ->
                    while (rs.next()) {
                        statuses[rs.getString(1)] = rs.getString(2)
                    }
                }
                assertEquals("FOR_SALE", statuses["inv_sov_1"])
                assertEquals("FOR_SALE", statuses["inv_sov_2"])
            }
        }
    }
}
