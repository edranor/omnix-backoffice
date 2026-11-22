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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SkuImmutabilityDatabaseTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun testSkuIsImmutableOnceAssigned() {
        repository.saveListing(
            inventoryItemId = "item_1",
            storefrontListingId = "lst_01",
            sku = "COIN-10001",
            payloadJson = "{}",
        )

        val inserted = repository.getListing("item_1")
        assertEquals("COIN-10001", inserted?.sku)

        // Attempting to mutate the SKU on the same item via SQL update must fail with SQLite abort
        assertFailsWith<Exception> {
            driver.execute(
                null,
                "UPDATE storefront_listing SET sku = 'COIN-99999' WHERE inventory_item_id = 'item_1';",
                0,
            )
        }

        // Verify SKU remained unchanged
        val afterAttempt = repository.getListing("item_1")
        assertEquals("COIN-10001", afterAttempt?.sku)
    }
}
