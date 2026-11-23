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

import org.junit.After
import org.junit.Before
import java.io.File
import java.sql.DriverManager

open class SqliteWarehouseGatewayTestBase {

    protected lateinit var tempDbFile: File
    protected lateinit var gateway: SqliteWarehouseGateway

    @Before
    fun setUp() {
        tempDbFile = File.createTempFile("omnix_warehouse_test", ".db")
        gateway = SqliteWarehouseGateway(explicitDatabasePath = tempDbFile.absolutePath)

        val conn = DriverManager.getConnection("jdbc:sqlite:${tempDbFile.absolutePath}")
        conn.createStatement().use { stmt ->
            stmt.execute("PRAGMA journal_mode = WAL;")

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
}
