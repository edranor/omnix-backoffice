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

package org.edranor.omnix.backoffice

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import org.junit.After
import org.junit.Before
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

open class DecompositionRegressionTestBase {

    protected lateinit var driver: JdbcSqliteDriver
    protected lateinit var repository: BackofficeRepository
    protected lateinit var apiClient: StorefrontApiClient
    protected lateinit var tempDir: File
    protected lateinit var tempWhDb: File
    protected lateinit var warehouseGateway: SqliteWarehouseGateway

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        apiClient = StorefrontApiClient()
        tempDir = Files.createTempDirectory("omnix_decomp_test").toFile()
        tempWhDb = File(tempDir, "warehouse.db")
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE country (
                        id TEXT PRIMARY KEY,
                        code TEXT,
                        name TEXT NOT NULL,
                        display_name TEXT,
                        default_channel TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item (
                        id TEXT PRIMARY KEY,
                        reference_item_id TEXT,
                        condition_id INTEGER,
                        status TEXT DEFAULT 'FOR_SALE',
                        sold_date TEXT,
                        sold_date_num INTEGER,
                        sold_to TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item_storefront (
                        inventory_item_id TEXT PRIMARY KEY,
                        storefront_listing_id TEXT,
                        sku TEXT,
                        target_channel TEXT DEFAULT 'DIRECT',
                        listing_status TEXT,
                        asking_price REAL,
                        showcase_url TEXT,
                        last_error_message TEXT,
                        last_synced_at TEXT,
                        updated_at TEXT
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inventory_item_financial (
                        inventory_item_id TEXT PRIMARY KEY,
                        sold_price REAL,
                        currency TEXT DEFAULT 'GBP'
                    );
                    """.trimIndent(),
                )
            }
        }
        warehouseGateway = SqliteWarehouseGateway(explicitDatabasePath = tempWhDb.absolutePath)
    }

    @After
    fun tearDown() {
        apiClient.close()
        driver.close()
        tempDir.deleteRecursively()
    }
}
