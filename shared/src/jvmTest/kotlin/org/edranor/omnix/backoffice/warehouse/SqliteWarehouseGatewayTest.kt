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
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SqliteWarehouseGatewayTest {

    private lateinit var tempDbFile: File
    private lateinit var gateway: SqliteWarehouseGateway

    @Before
    fun setUp() {
        tempDbFile = File.createTempFile("omnix_warehouse_test", ".db")
        gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDbFile.absolutePath)

        val conn = DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}")
        conn.createStatement().use { stmt ->
            stmt.execute("PRAGMA journal_mode = WAL;")

            // Create schema matching omnix.db
            stmt.execute("""
                CREATE TABLE category_schema (
                    id TEXT PRIMARY KEY,
                    code TEXT NOT NULL,
                    name TEXT NOT NULL
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE country (
                    id TEXT PRIMARY KEY,
                    code TEXT,
                    name TEXT NOT NULL
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE catalog_section (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE condition_grade (
                    id INTEGER PRIMARY KEY,
                    code TEXT NOT NULL,
                    description TEXT NOT NULL
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE reference_item (
                    id TEXT PRIMARY KEY,
                    category_id TEXT REFERENCES category_schema(id),
                    country_id TEXT REFERENCES country(id),
                    section_id TEXT REFERENCES catalog_section(id),
                    title TEXT,
                    issue_year INTEGER,
                    face_value TEXT,
                    face_value_inscription TEXT,
                    additional_text TEXT,
                    details TEXT DEFAULT '{}'
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE inventory_item (
                    id TEXT PRIMARY KEY,
                    reference_item_id TEXT REFERENCES reference_item(id),
                    condition_id INTEGER REFERENCES condition_grade(id),
                    status TEXT DEFAULT 'OWNED',
                    acquisition_date TEXT,
                    acquisition_date_num INTEGER,
                    acquired_from TEXT,
                    sold_date TEXT,
                    sold_date_num INTEGER,
                    sold_to TEXT,
                    custom_attributes TEXT DEFAULT '{}'
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE images (
                    hash TEXT PRIMARY KEY,
                    image_data BLOB
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE inventory_item_image (
                    id TEXT PRIMARY KEY,
                    inventory_item_id TEXT NOT NULL,
                    image_hash TEXT NOT NULL,
                    caption TEXT,
                    is_primary INTEGER DEFAULT 0,
                    sort_order INTEGER DEFAULT 0
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE inventory_item_note (
                    id TEXT PRIMARY KEY,
                    inventory_item_id TEXT NOT NULL,
                    note_date TEXT NOT NULL,
                    note_date_num INTEGER NOT NULL,
                    title TEXT,
                    content TEXT NOT NULL,
                    created_at TEXT DEFAULT CURRENT_TIMESTAMP,
                    updated_at TEXT DEFAULT CURRENT_TIMESTAMP
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE inventory_item_storefront (
                    inventory_item_id TEXT PRIMARY KEY,
                    storefront_listing_id TEXT,
                    target_channel TEXT DEFAULT 'DIRECT',
                    sku TEXT,
                    listing_status TEXT DEFAULT 'DRAFT',
                    asking_price REAL,
                    currency TEXT DEFAULT 'GBP',
                    showcase_url TEXT,
                    seller_notes TEXT,
                    last_error_message TEXT,
                    last_synced_at TEXT,
                    updated_at TEXT DEFAULT CURRENT_TIMESTAMP
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE location (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL
                );
            """.trimIndent())

            stmt.execute("""
                CREATE TABLE inventory_item_location_quantity (
                    inventory_item_id TEXT NOT NULL,
                    location_id TEXT NOT NULL,
                    quantity INTEGER DEFAULT 1
                );
            """.trimIndent())

            // Seed reference data
            stmt.execute("INSERT INTO category_schema VALUES ('cat_coins', 'COIN', 'Coins');")
            stmt.execute("INSERT INTO country VALUES ('cnt_uk', 'GB', 'United Kingdom');")
            stmt.execute("INSERT INTO catalog_section VALUES ('sec_edward', 'Edward VII');")
            stmt.execute("INSERT INTO condition_grade VALUES (1, 'EF45', 'Extremely Fine');")
            stmt.execute("INSERT INTO location VALUES ('loc_tray_a', 'Safe 1 > Tray A');")

            stmt.execute("""
                INSERT INTO reference_item (id, category_id, country_id, section_id, title, issue_year, face_value, face_value_inscription, additional_text, details)
                VALUES ('ref_sov', 'cat_coins', 'cnt_uk', 'sec_edward', '1902 Edward VII Sovereign', 1902, '1 Sovereign', 'ONE SOVEREIGN', 'St George', '{"Weight":"7.98g"}');
            """.trimIndent())

            stmt.execute("""
                INSERT INTO inventory_item (id, reference_item_id, condition_id, status)
                VALUES ('inv_sov_1', 'ref_sov', 1, 'FOR_SALE');
            """.trimIndent())

            stmt.execute("INSERT INTO inventory_item_location_quantity VALUES ('inv_sov_1', 'loc_tray_a', 1);")

            stmt.execute("""
                INSERT INTO images (hash, image_data) VALUES ('hash_test_img', X'01020304');
            """.trimIndent())

            stmt.execute("""
                INSERT INTO inventory_item_image (id, inventory_item_id, image_hash, caption, is_primary, sort_order)
                VALUES ('img_rel_1', 'inv_sov_1', 'hash_test_img', 'Obverse', 1, 0);
            """.trimIndent())
        }
        conn.close()
    }

    @After
    fun tearDown() {
        gateway.close()
        tempDbFile.delete()
    }

    @Test
    fun testIsAvailable() = runTest {
        assertTrue(gateway.isAvailable())
    }

    @Test
    fun testGetItemByIdWithJoinedDataAndImages() = runTest {
        val item = gateway.getItemById("inv_sov_1")
        assertNotNull(item)
        assertEquals("inv_sov_1", item.inventoryItemId)
        assertEquals("1902 Edward VII Sovereign", item.title)
        assertEquals("COIN", item.categoryCode)
        assertEquals("GB", item.countryCode)
        assertEquals(1902L, item.issueYear)
        assertEquals("ONE SOVEREIGN", item.faceValueInscription)
        assertEquals("EF45", item.conditionCode)
        assertEquals("7.98g", item.details["Weight"])

        assertEquals(1, item.images.size)
        assertEquals("hash_test_img", item.images[0].hash)
        assertTrue(item.images[0].isPrimary)
    }

    @Test
    fun testGetImageBytes() = runTest {
        val bytes = gateway.getImageBytes("hash_test_img")
        assertNotNull(bytes)
        assertEquals(4, bytes.size)
        assertEquals(1, bytes[0])
    }

    @Test
    fun testMarkItemSold() = runTest {
        val ok = gateway.markItemSold("inv_sov_1", 495.0, "2026-11-04", "Collector John")
        assertTrue(ok)

        val updated = gateway.getItemById("inv_sov_1")
        assertNotNull(updated)
        assertEquals("SOLD", updated.status)
        assertEquals("2026-11-04", updated.soldDate)
        assertEquals("Collector John", updated.soldTo)
        assertEquals("SOLD", updated.storefrontStatus)
    }

    @Test
    fun testMarkItemReservedAndActive() = runTest {
        val resOk = gateway.markItemReserved("inv_sov_1")
        assertTrue(resOk)
        assertEquals("RESERVED", gateway.getItemById("inv_sov_1")?.storefrontStatus)

        val actOk = gateway.markItemActive("inv_sov_1")
        assertTrue(actOk)
        assertEquals("ACTIVE", gateway.getItemById("inv_sov_1")?.storefrontStatus)
    }

    @Test
    fun testAddProvenanceNote() = runTest {
        val ok = gateway.addProvenanceNote("inv_sov_1", "Buyer asked about edge milling.", "Inquiry Note")
        assertTrue(ok)
    }

    @Test
    fun testAddProvenanceNoteDeduplicatesAndClearSystemNotesPreservesUserNotes() = runTest {
        // Insert duplicate system notes
        assertTrue(
            gateway.addProvenanceNote(
                inventoryItemId = "inv_sov_1",
                note = "Auto-publish rejected by storefront: Failed to connect to localhost:8080",
                title = "Publishing Error",
            )
        )
        assertTrue(
            gateway.addProvenanceNote(
                inventoryItemId = "inv_sov_1",
                note = "Auto-publish rejected by storefront: Failed to connect to localhost:8080",
                title = "Publishing Error",
            )
        )
        // Insert a user note directly
        assertTrue(
            gateway.addProvenanceNote(
                inventoryItemId = "inv_sov_1",
                note = "Ex-Baldwin auction lot 42, original collector envelope retained.",
                title = "Provenance",
            )
        )

        // Verify deduplication resulted in only 1 Publishing Error note + 1 user note + 1 initial test note
        val countBefore = DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT COUNT(*) FROM inventory_item_note WHERE inventory_item_id = 'inv_sov_1' AND title = 'Publishing Error'").use { s ->
                val rs = s.executeQuery()
                rs.next()
                rs.getInt(1)
            }
        }
        assertEquals(1, countBefore)

        // Clear system notes and verify user notes are preserved
        val cleared = gateway.clearSystemNotes("inv_sov_1")
        assertEquals(1, cleared)

        val remainingTitles = DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT title FROM inventory_item_note WHERE inventory_item_id = 'inv_sov_1'").use { s ->
                val rs = s.executeQuery()
                val list = mutableListOf<String>()
                while (rs.next()) {
                    list.add(rs.getString(1))
                }
                list
            }
        }
        assertTrue(remainingTitles.contains("Provenance"))
        kotlin.test.assertFalse(remainingTitles.contains("Publishing Error"))
    }

    @Test
    fun testUpdateStorefrontTracking() = runTest {
        val ok = gateway.updateStorefrontTracking(
            inventoryItemId = "inv_sov_1",
            storefrontListingId = "lst_remote_1",
            sku = "COIN-10001",
            status = "ACTIVE",
            askingPrice = 525.0,
            showcaseUrl = "https://coins.example.co.uk/item/coin-10001",
        )
        assertTrue(ok)

        val item = gateway.getItemById("inv_sov_1")
        assertNotNull(item)
        assertEquals("lst_remote_1", item.storefrontListingId)
        assertEquals("COIN-10001", item.sku)
        assertEquals("ACTIVE", item.storefrontStatus)
        assertEquals(525.0, item.askingPrice)
    }

    @Test
    fun testSetDatabasePathAndAvailability() = runTest {
        val newTemp = File.createTempFile("omnix_another_test", ".db")
        try {
            gateway.setDatabasePath(newTemp.absolutePath)
            assertEquals(newTemp.absolutePath, gateway.getResolvedDatabasePath())
            assertTrue(gateway.isAvailable())

            gateway.setDatabasePath("/non/existent/omnix_db_test.db")
            kotlin.test.assertFalse(gateway.isAvailable())
        } finally {
            newTemp.delete()
        }
    }

    @Test
    fun testMultiCategoryDatabases() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("omnix_multidb_test").toFile()
        try {
            val coinsDb = File(tempDir, "coins.db")
            val banknotesDb = File(tempDir, "banknotes.db")

            fun initSchema(file: File, itemId: String, title: String) {
                DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
                    c.createStatement().use { stmt ->
                        stmt.execute("CREATE TABLE category_schema (id TEXT PRIMARY KEY, code TEXT, name TEXT);")
                        stmt.execute("CREATE TABLE country (id TEXT PRIMARY KEY, code TEXT, name TEXT);")
                        stmt.execute("CREATE TABLE catalog_section (id TEXT PRIMARY KEY, name TEXT);")
                        stmt.execute("CREATE TABLE condition_grade (id INTEGER PRIMARY KEY, code TEXT, description TEXT);")
                        stmt.execute("CREATE TABLE reference_item (id TEXT PRIMARY KEY, category_id TEXT, country_id TEXT, section_id TEXT, title TEXT, issue_year INTEGER, face_value TEXT, face_value_inscription TEXT, additional_text TEXT, details TEXT DEFAULT '{}');")
                        stmt.execute("CREATE TABLE inventory_item (id TEXT PRIMARY KEY, reference_item_id TEXT, condition_id INTEGER, status TEXT, acquisition_date TEXT, acquisition_date_num INTEGER, acquired_from TEXT, sold_date TEXT, sold_date_num INTEGER, sold_to TEXT, custom_attributes TEXT);")
                        stmt.execute("CREATE TABLE inventory_item_image (id TEXT PRIMARY KEY, inventory_item_id TEXT, image_hash TEXT, is_primary INTEGER, sort_order INTEGER, caption TEXT, original_filename TEXT);")
                        stmt.execute("CREATE TABLE images (hash TEXT PRIMARY KEY, image_data BLOB);")
                        stmt.execute("CREATE TABLE inventory_item_storefront (inventory_item_id TEXT PRIMARY KEY, storefront_listing_id TEXT, sku TEXT, listing_status TEXT, asking_price REAL, target_channel TEXT, seller_notes TEXT, showcase_url TEXT, last_error_message TEXT, last_synced_at TEXT, updated_at TEXT);")
                        stmt.execute("CREATE TABLE inventory_item_note (id TEXT PRIMARY KEY, inventory_item_id TEXT, note_date TEXT, note_date_num INTEGER, title TEXT, content TEXT, created_at TEXT, updated_at TEXT);")

                        stmt.execute("INSERT INTO reference_item (id, title, details) VALUES ('ref_$itemId', '$title', '{}');")
                        stmt.execute("INSERT INTO inventory_item (id, reference_item_id, status) VALUES ('$itemId', 'ref_$itemId', 'FOR_SALE');")
                        stmt.execute("INSERT INTO inventory_item_storefront (inventory_item_id, listing_status, asking_price) VALUES ('$itemId', 'QUEUED', 100.0);")
                    }
                }
            }

            initSchema(coinsDb, "coin_1", "1911 Sovereign")
            initSchema(banknotesDb, "note_1", "1928 White Fiver")

            val multiGateway = SqliteWarehouseGateway(explicitDatabasePath = tempDir.absolutePath)
            assertTrue(multiGateway.isAvailable())

            val names = multiGateway.getResolvedDatabaseNames()
            assertEquals(listOf("banknotes.db", "coins.db"), names)

            val items = multiGateway.getItemsForSale()
            assertEquals(2, items.size)
            assertTrue(items.any { it.inventoryItemId == "coin_1" && it.title == "1911 Sovereign" })
            assertTrue(items.any { it.inventoryItemId == "note_1" && it.title == "1928 White Fiver" })

            val noteItem = multiGateway.getItemById("note_1")
            assertNotNull(noteItem)
            assertEquals("1928 White Fiver", noteItem.title)

            // Test updating item in banknotes.db
            val sold = multiGateway.markItemSold("note_1", 120.0, "2026-11-04", "Collector John")
            assertTrue(sold)

            val updatedNote = multiGateway.getItemById("note_1")
            assertNotNull(updatedNote)
            assertEquals("SOLD", updatedNote.status)
            assertEquals("Collector John", updatedNote.soldTo)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testCountryDefaultChannelRouting() = runTest {
        val tempDb = File.createTempFile("test_routing_", ".db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("CREATE TABLE category_schema (id TEXT PRIMARY KEY, code TEXT, name TEXT);")
                    stmt.execute("CREATE TABLE country (id TEXT PRIMARY KEY, code TEXT, name TEXT, default_channel TEXT NOT NULL DEFAULT 'EBAY');")
                    stmt.execute("CREATE TABLE catalog_section (id TEXT PRIMARY KEY, name TEXT);")
                    stmt.execute("CREATE TABLE condition_grade (id INTEGER PRIMARY KEY, code TEXT, description TEXT);")
                    stmt.execute("CREATE TABLE reference_item (id TEXT PRIMARY KEY, category_id TEXT, country_id TEXT, section_id TEXT, title TEXT, issue_year INTEGER, face_value TEXT, face_value_inscription TEXT, additional_text TEXT, details TEXT DEFAULT '{}');")
                    stmt.execute("CREATE TABLE inventory_item (id TEXT PRIMARY KEY, reference_item_id TEXT, condition_id INTEGER, status TEXT, acquisition_date TEXT, acquisition_date_num INTEGER, acquired_from TEXT, sold_date TEXT, sold_date_num INTEGER, sold_to TEXT, custom_attributes TEXT);")
                    stmt.execute("CREATE TABLE inventory_item_image (id TEXT PRIMARY KEY, inventory_item_id TEXT, image_hash TEXT, is_primary INTEGER, sort_order INTEGER, caption TEXT, original_filename TEXT);")
                    stmt.execute("CREATE TABLE images (hash TEXT PRIMARY KEY, image_data BLOB);")
                    stmt.execute("CREATE TABLE inventory_item_storefront (inventory_item_id TEXT PRIMARY KEY, storefront_listing_id TEXT, sku TEXT, listing_status TEXT, asking_price REAL, target_channel TEXT, seller_notes TEXT, showcase_url TEXT, last_error_message TEXT, last_synced_at TEXT, updated_at TEXT);")
                    stmt.execute("CREATE TABLE inventory_item_note (id TEXT PRIMARY KEY, inventory_item_id TEXT, note_date TEXT, note_date_num INTEGER, title TEXT, content TEXT, created_at TEXT, updated_at TEXT);")

                    stmt.execute("INSERT INTO country (id, code, name, default_channel) VALUES ('cnt_gb', 'GB', 'United Kingdom', 'EBAY');")
                    stmt.execute("INSERT INTO country (id, code, name, default_channel) VALUES ('cnt_cu', 'CU', 'Cuba', 'DIRECT');")

                    stmt.execute("INSERT INTO reference_item (id, country_id, title) VALUES ('ref_gb', 'cnt_gb', '1887 Shilling');")
                    stmt.execute("INSERT INTO inventory_item (id, reference_item_id, status) VALUES ('item_gb', 'ref_gb', 'FOR_SALE');")

                    stmt.execute("INSERT INTO reference_item (id, country_id, title) VALUES ('ref_cu', 'cnt_cu', '1915 Peso');")
                    stmt.execute("INSERT INTO inventory_item (id, reference_item_id, status) VALUES ('item_cu', 'ref_cu', 'FOR_SALE');")
                }
            }

            val gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDb.absolutePath)
            val items = gateway.getItemsForSale()
            assertEquals(2, items.size)

            val gbItem = items.first { it.inventoryItemId == "item_gb" }
            assertEquals("DIRECT", gbItem.targetChannel)

            val cuItem = items.first { it.inventoryItemId == "item_cu" }
            assertEquals("DIRECT", cuItem.targetChannel)
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun testPriceExtractionFromDetailsFallback() = runTest {
        val tempDb = File.createTempFile("test_price_", ".db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("CREATE TABLE category_schema (id TEXT PRIMARY KEY, code TEXT, name TEXT);")
                    stmt.execute("CREATE TABLE country (id TEXT PRIMARY KEY, code TEXT, name TEXT, default_channel TEXT NOT NULL DEFAULT 'EBAY');")
                    stmt.execute("CREATE TABLE catalog_section (id TEXT PRIMARY KEY, name TEXT);")
                    stmt.execute("CREATE TABLE condition_grade (id INTEGER PRIMARY KEY, code TEXT, description TEXT);")
                    stmt.execute("CREATE TABLE reference_item (id TEXT PRIMARY KEY, category_id TEXT, country_id TEXT, section_id TEXT, title TEXT, issue_year INTEGER, face_value TEXT, face_value_inscription TEXT, additional_text TEXT, details TEXT DEFAULT '{}');")
                    stmt.execute("CREATE TABLE inventory_item (id TEXT PRIMARY KEY, reference_item_id TEXT, condition_id INTEGER, status TEXT, acquisition_date TEXT, acquisition_date_num INTEGER, acquired_from TEXT, sold_date TEXT, sold_date_num INTEGER, sold_to TEXT, custom_attributes TEXT);")
                    stmt.execute("CREATE TABLE inventory_item_image (id TEXT PRIMARY KEY, inventory_item_id TEXT, image_hash TEXT, is_primary INTEGER, sort_order INTEGER, caption TEXT, original_filename TEXT);")
                    stmt.execute("CREATE TABLE images (hash TEXT PRIMARY KEY, image_data BLOB);")
                    stmt.execute("CREATE TABLE inventory_item_storefront (inventory_item_id TEXT PRIMARY KEY, storefront_listing_id TEXT, sku TEXT, listing_status TEXT, asking_price REAL, target_channel TEXT, seller_notes TEXT, showcase_url TEXT, last_error_message TEXT, last_synced_at TEXT, updated_at TEXT);")
                    stmt.execute("CREATE TABLE inventory_item_note (id TEXT PRIMARY KEY, inventory_item_id TEXT, note_date TEXT, note_date_num INTEGER, title TEXT, content TEXT, created_at TEXT, updated_at TEXT);")

                    // Item with Price in details
                    stmt.execute("INSERT INTO reference_item (id, title, details) VALUES ('ref_priced', 'George III Shilling', '{\"Price\": \"28.00 GBP\"}');")
                    stmt.execute("INSERT INTO inventory_item (id, reference_item_id, status) VALUES ('item_priced', 'ref_priced', 'FOR_SALE');")

                    // Item with zero price in details
                    stmt.execute("INSERT INTO reference_item (id, title, details) VALUES ('ref_zero', 'Zero Coin', '{\"Price\": \"0.00 GBP\"}');")
                    stmt.execute("INSERT INTO inventory_item (id, reference_item_id, status) VALUES ('item_zero', 'ref_zero', 'FOR_SALE');")
                }
            }

            val gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDb.absolutePath)
            val items = gateway.getItemsForSale()

            val priced = items.first { it.inventoryItemId == "item_priced" }
            assertEquals(28.00, priced.askingPrice)

            val zero = items.first { it.inventoryItemId == "item_zero" }
            assertEquals(null, zero.askingPrice)
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun testMarkItemReservedAndActiveUpdatesBothTables() = runTest {
        val tempDb = File.createTempFile("test_reserve_", ".db")
        try {
            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("CREATE TABLE inventory_item (id TEXT PRIMARY KEY, reference_item_id TEXT, status TEXT);")
                    stmt.execute("CREATE TABLE inventory_item_storefront (inventory_item_id TEXT PRIMARY KEY, listing_status TEXT, updated_at TEXT);")
                    stmt.execute("INSERT INTO inventory_item (id, status) VALUES ('item_res', 'FOR_SALE');")
                    stmt.execute("INSERT INTO inventory_item_storefront (inventory_item_id, listing_status) VALUES ('item_res', 'ACTIVE');")
                }
            }

            val gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDb.absolutePath)

            // 1. Reserve item
            val resOk = gateway.markItemReserved("item_res")
            assertTrue(resOk)

            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'item_res'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("RESERVED", rs.getString(1))
                }
                c.prepareStatement("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'item_res'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("RESERVED", rs.getString(1))
                }
            }

            // 2. Reactivate item
            val actOk = gateway.markItemActive("item_res")
            assertTrue(actOk)

            DriverManager.getConnection("jdbc:sqlite:${tempDb.absolutePath}").use { c ->
                c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'item_res'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("FOR_SALE", rs.getString(1))
                }
                c.prepareStatement("SELECT listing_status FROM inventory_item_storefront WHERE inventory_item_id = 'item_res'").use { stmt ->
                    val rs = stmt.executeQuery()
                    assertTrue(rs.next())
                    assertEquals("ACTIVE", rs.getString(1))
                }
            }
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun testStorageLocationResolution() = runTest {
        val item = gateway.getItemById("inv_sov_1")
        assertNotNull(item)
        assertEquals("Safe 1 > Tray A", item.storageLocation)

        val itemsForSale = gateway.getItemsForSale()
        val found = itemsForSale.find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(found)
        assertEquals("Safe 1 > Tray A", found.storageLocation)
    }

    @Test
    fun testRealCoinsDatabaseIfPresent() = runTest {
        val userCoinsDb = File("/home/example/Documents/Omnix/Data/Databases/coins.db")
        if (userCoinsDb.exists()) {
            val realGateway = SqliteWarehouseGateway(
                explicitDatabasePath = userCoinsDb.absolutePath,
                sellingEnabledProvider = { true },
            )
            assertTrue(realGateway.isAvailable(), "Real coins.db must be available when selling enabled")
            assertEquals(listOf("coins.db"), realGateway.getResolvedDatabaseNames())
            val items = realGateway.getItemsForSale()
            assertNotNull(items, "coins.db should query items for sale without error")

            val item13303 = realGateway.getItemById("inv_522aa9ae-8a23-4f05-a827-c62a119a0c73")
            if (item13303 != null) {
                assertEquals("Store Coin Stock", item13303.storageLocation)
            }
        }
    }

    @Test
    fun testIsAvailableReturnsFalseWhenOmnixSellingDisabled() = runTest {
        val disabledGateway = SqliteWarehouseGateway(
            explicitDatabasePath = tempDbFile.absolutePath,
            sellingEnabledProvider = { false },
        )
        kotlin.test.assertFalse(disabledGateway.isAvailable(), "Gateway should report unavailable when Omnix selling integration is disabled")
        assertTrue(disabledGateway.getItemsForSale().isEmpty())
    }

    @Test
    fun testValidationIssuesAggregatesAllErrorsInsteadOfHidingBehindMissingImages() = runTest {
        val item = WarehouseItemSummary(
            inventoryItemId = "inv_multi_err",
            title = "Untitled Item",
            askingPrice = 0.0,
            lastErrorMessage = "Marketplace rejected category",
            images = emptyList(),
        )
        val issues = item.validationIssues()
        assertEquals(
            listOf(
                "Missing Image(s)",
                "£0.00 Asking Price",
                "Missing Title",
                "Marketplace rejected category",
            ),
            issues,
        )
    }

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
        // 1. Give inv_sov_1 a price via inventory_item_financial, mark as FOR_SALE_INVALID, and remove its images
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE IF NOT EXISTS inventory_item_financial (inventory_item_id TEXT PRIMARY KEY, current_value REAL)")
                stmt.execute("INSERT OR REPLACE INTO inventory_item_financial VALUES ('inv_sov_1', 12.50)")
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE_INVALID' WHERE id = 'inv_sov_1'")
                stmt.execute("DELETE FROM inventory_item_image WHERE inventory_item_id = 'inv_sov_1'")
            }
        }

        // Without images, it stays FOR_SALE_INVALID
        val beforeImages = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(beforeImages)
        assertEquals(12.50, beforeImages.askingPrice)
        assertEquals("FOR_SALE_INVALID", beforeImages.status)

        // 2. Import/attach an image to inv_sov_1
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("INSERT INTO inventory_item_image VALUES ('img_healed_1', 'inv_sov_1', 'hash_healed_1', 'Obverse', 1, 0)")
            }
        }

        // Now getItemsForSale() derives FOR_SALE without mutating the underlying SQLite table (CQS)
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

        // Explicit write-side reconciliation persists the healed status to SQLite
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
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item (id, reference_item_id, condition_id, status)
                    VALUES ('inv_thai_34915', 'ref_thai_34915', 1, 'FOR_SALE');
                    """.trimIndent()
                )
                stmt.execute(
                    """
                    INSERT INTO inventory_item_image (id, inventory_item_id, image_hash, caption, is_primary, sort_order)
                    VALUES ('img_thai_34915', 'inv_thai_34915', 'hash_test_img', 'Obverse', 1, 0);
                    """.trimIndent()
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

        // Attempt to change country again now that it has a valid country ("Various") -> must remain "Various"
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
        // Set up an item that is FOR_SALE with an ACTIVE storefront record, but no images
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = 'inv_sov_1'")
                stmt.execute("DELETE FROM inventory_item_image WHERE inventory_item_id = 'inv_sov_1'")
                stmt.execute(
                    "INSERT OR REPLACE INTO inventory_item_storefront (inventory_item_id, listing_status, asking_price) " +
                        "VALUES ('inv_sov_1', 'ACTIVE', 500.0)"
                )
            }
        }

        val items = gateway.getItemsForSale()
        val item = items.find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(item)
        assertEquals("FOR_SALE_INVALID", item.status)
        assertEquals("ERROR", item.storefrontStatus)
        assertTrue(item.validationIssues().contains("Missing Image(s)"))

        // Read must NOT mutate underlying SQLite records (CQS)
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

        // Explicit write-side reconciliation persists invalid/error status to SQLite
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
    fun testGetItemsForSaleLoadsAllReferenceItemImagesWhenNoInventoryImagesExist() = runTest {
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE IF NOT EXISTS reference_item_image (
                        id TEXT PRIMARY KEY,
                        reference_item_id TEXT NOT NULL,
                        image_hash TEXT NOT NULL,
                        original_filename TEXT,
                        caption TEXT,
                        is_primary INTEGER DEFAULT 0,
                        sort_order INTEGER DEFAULT 0
                    );
                    """.trimIndent(),
                )
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = 'inv_sov_1'")
                stmt.execute("DELETE FROM inventory_item_image WHERE inventory_item_id = 'inv_sov_1'")
                stmt.execute(
                    """
                    INSERT OR REPLACE INTO reference_item_image (id, reference_item_id, image_hash, original_filename, caption, is_primary, sort_order)
                    VALUES
                        ('ref_img_1', 'ref_sov', 'hash_ref_obv', 'obverse.jpg', 'Obverse', 1, 0),
                        ('ref_img_2', 'ref_sov', 'hash_ref_rev', 'reverse.jpg', 'Reverse', 0, 1);
                    """.trimIndent(),
                )
            }
        }

        val fallbackItem = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(fallbackItem)
        assertEquals(listOf("hash_ref_obv", "hash_ref_rev"), fallbackItem.images.map { it.hash })
        assertEquals("PRIMARY", fallbackItem.images[0].role)
        assertEquals("ADDITIONAL", fallbackItem.images[1].role)

        // Inventory-specific images still take precedence over reference images when present
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute(
                    """
                    INSERT OR REPLACE INTO inventory_item_image (id, inventory_item_id, image_hash, caption, is_primary, sort_order)
                    VALUES ('inv_img_override', 'inv_sov_1', 'hash_inv_override', 'Custom Photo', 1, 0);
                    """.trimIndent(),
                )
            }
        }

        val overrideItem = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }
        assertNotNull(overrideItem)
        assertEquals(listOf("hash_inv_override"), overrideItem.images.map { it.hash })
    }

    @Test
    fun testSnapshotConnectedDatabasesCapturesWalSafeCopies() = runTest {
        val snapDir = java.nio.file.Files.createTempDirectory("omnix-wh-snap-").toFile()
        try {
            val res = gateway.snapshotConnectedDatabases(snapDir)
            assertTrue(res.isSuccess, "Warehouse snapshot failed: ${res.exceptionOrNull()}")
            val files = res.getOrThrow()
            assertEquals(1, files.size)
            val snapFile = files.single()
            assertTrue(snapFile.exists() && snapFile.length() > 4096L)
            DriverManager.getConnection("jdbc:sqlite:${snapFile.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.executeQuery("PRAGMA integrity_check;").use { rs ->
                        assertTrue(rs.next())
                        assertEquals("ok", rs.getString(1).lowercase())
                    }
                    stmt.executeQuery("SELECT COUNT(*) FROM inventory_item;").use { rs ->
                        assertTrue(rs.next())
                        assertTrue(rs.getInt(1) >= 1)
                    }
                }
            }
        } finally {
            snapDir.deleteRecursively()
        }
    }

    @Test
    fun testGetImageBytesEnforcesDirectoryConfinementAndMagicBytes() = runTest {
        val dbDir = tempDbFile.parentFile!!
        val validPng = File(dbDir, "valid_coin_${System.nanoTime()}.png")
        val fakeImage = File(dbDir, "not_an_image_${System.nanoTime()}.txt")
        val siblingDir = java.nio.file.Files.createTempDirectory(dbDir.toPath(), "${dbDir.name}_evil_").toFile()
        val outsidePng = File(siblingDir, "outside.png")
        val pngHeader = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D,
        )
        try {
            validPng.writeBytes(pngHeader)
            fakeImage.writeText("plain-text-not-an-image")
            outsidePng.writeBytes(pngHeader)

            DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
                c.createStatement().use { stmt ->
                    stmt.execute("DROP TABLE IF EXISTS images")
                    stmt.execute("CREATE TABLE images (hash TEXT PRIMARY KEY, path TEXT, data BLOB)")
                }
                c.prepareStatement("INSERT INTO images (hash, path, data) VALUES (?, ?, NULL)").use { stmt ->
                    stmt.setString(1, "hash_valid_png")
                    stmt.setString(2, validPng.name)
                    stmt.executeUpdate()

                    stmt.setString(1, "hash_fake_txt")
                    stmt.setString(2, fakeImage.name)
                    stmt.executeUpdate()

                    stmt.setString(1, "hash_outside_trav")
                    stmt.setString(2, "../${siblingDir.name}/${outsidePng.name}")
                    stmt.executeUpdate()
                }
            }

            val okBytes = gateway.getImageBytes("hash_valid_png")
            assertNotNull(okBytes)
            assertEquals(pngHeader.toList(), okBytes.toList())

            kotlin.test.assertNull(gateway.getImageBytes("hash_fake_txt"))
            kotlin.test.assertNull(gateway.getImageBytes("hash_outside_trav"))
        } finally {
            validPng.delete()
            fakeImage.delete()
            siblingDir.deleteRecursively()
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
    fun testPooledConnectionAndSchemaCacheReuseWithLiveMigrationInvalidation() = runTest {
        assertEquals(0, gateway.locator.connectionsOpenedCount.get())
        assertEquals(0, gateway.locator.schemaProbesCount.get())

        // Repeated calls across all read APIs must reuse 1 pooled connection and 1 schema probe
        assertNotNull(gateway.getItemById("inv_sov_1"))
        assertEquals(1, gateway.getItemsByIds(listOf("inv_sov_1")).size)
        assertTrue(gateway.getItemsForSale().isNotEmpty())
        assertNotNull(gateway.getImageBytes("hash_test_img"))
        assertEquals(1, gateway.getImagesForItem("inv_sov_1").size)

        assertEquals(1, gateway.locator.connectionsOpenedCount.get(), "Expected pooled connection reuse")
        assertEquals(1, gateway.locator.schemaProbesCount.get(), "Expected cached schema capabilities reuse")

        // Simulate a live schema migration (adding inventory_item_financial)
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE inventory_item_financial (
                        inventory_item_id TEXT PRIMARY KEY,
                        purchase_price REAL,
                        current_value REAL,
                        sold_price REAL
                    );
                    """.trimIndent(),
                )
                stmt.execute("INSERT INTO inventory_item_financial VALUES ('inv_sov_1', 250.0, 425.0, NULL)")
            }
        }

        // PRAGMA schema_version change must invalidate schema cache without reopening the pooled connection
        val migrated = gateway.getItemById("inv_sov_1")
        assertNotNull(migrated)
        assertEquals(250.0, migrated.purchasePrice)
        assertEquals(425.0, migrated.askingPrice)
        assertEquals(1, gateway.locator.connectionsOpenedCount.get())
        assertEquals(2, gateway.locator.schemaProbesCount.get(), "Expected schema re-probe after DDL change")
    }

    @Test
    fun testReadContractConsistencyAcrossSingleBatchAndForSaleQueries() = runTest {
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

        val single = gateway.getItemById("inv_sov_1")
        val batch = gateway.getItemsByIds(listOf("inv_sov_1"))["inv_sov_1"]
        val forSale = gateway.getItemsForSale().find { it.inventoryItemId == "inv_sov_1" }

        assertNotNull(single)
        assertNotNull(batch)
        assertNotNull(forSale)
        assertEquals(single.status, batch.status)
        assertEquals(single.status, forSale.status)
        assertEquals(single.storefrontStatus, batch.storefrontStatus)
        assertEquals(single.storefrontStatus, forSale.storefrontStatus)
        assertEquals(single.images, batch.images)
        assertEquals(single.images, forSale.images)
    }

    @Test
    fun testReconcileValidationStatusesRespectsAllowZeroPriceFlag() = runTest {
        // inv_sov_1 has image, valid country, valid year, but no askingPrice (0/null)
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.createStatement().use { stmt ->
                stmt.execute("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = 'inv_sov_1'")
            }
        }

        // With allowZeroPrice = true, item remains FOR_SALE
        val updatedAllowZero = gateway.reconcileValidationStatuses(allowZeroPrice = true)
        assertEquals(0, updatedAllowZero)
        DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT status FROM inventory_item WHERE id = 'inv_sov_1'").use { stmt ->
                val rs = stmt.executeQuery()
                assertTrue(rs.next())
                assertEquals("FOR_SALE", rs.getString(1))
            }
        }

        // With allowZeroPrice = false, item is persisted as FOR_SALE_INVALID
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
}
