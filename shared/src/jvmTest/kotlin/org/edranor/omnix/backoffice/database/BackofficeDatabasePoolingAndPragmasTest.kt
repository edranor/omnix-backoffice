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

package org.edranor.omnix.backoffice.database

import app.cash.sqldelight.db.QueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveInquiry
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackofficeDatabasePoolingAndPragmasTest {

    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private lateinit var managed: ManagedBackofficeDatabase

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("omnix-bo-pool-test-").toFile()
        dbFile = File(tempDir, "backoffice.db")
        managed = BackofficeDatabaseFactory.createManagedDatabase(dbFile)
    }

    @After
    fun tearDown() {
        managed.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun testFileBackedDatabaseReusesSingleConnectionAndPreservesPragmas() {
        val driver = managed.driver as PooledSqliteDriver
        val repository = BackofficeRepository(managed.database)

        // Run 30 non-transactional writes and 30 non-transactional reads
        for (i in 1..30) {
            repository.setSetting("test_key_$i", "val_$i")
        }
        for (i in 1..30) {
            assertEquals("val_$i", repository.getSetting("test_key_$i"))
        }

        // Must have opened exactly 1 persistent connection (no per-statement connection churn)
        assertEquals(1, driver.connectionsOpenedCount.get(), "Expected single persistent connection reuse")

        // Verify PRAGMA foreign_keys, busy_timeout, and journal_mode remain active on subsequent statements
        val fkEnabled = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA foreign_keys;",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
            parameters = 0,
        ).value
        val busyTimeout = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA busy_timeout;",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
            parameters = 0,
        ).value
        val journalMode = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA journal_mode;",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
            parameters = 0,
        ).value

        assertEquals(1L, fkEnabled, "PRAGMA foreign_keys must remain ON across statements")
        assertEquals(30000L, busyTimeout, "PRAGMA busy_timeout must remain 30000ms across statements")
        assertEquals("wal", journalMode?.lowercase(), "PRAGMA journal_mode must remain WAL")
    }

    @Test
    fun testForeignKeyOnDeleteSetNullFiresOnFileBackedDatabase() {
        val driver = managed.driver!!
        val repository = BackofficeRepository(managed.database)

        repository.saveInquiry(
            inquiryId = "inq_fk_1",
            inventoryItemId = "inv_fk_1",
            sku = "SKU-FK-1",
            itemTitle = "FK Test Coin",
            senderName = "Buyer",
            senderEmail = "buyer@example.com",
            message = "Hold please",
            status = "UNREAD",
            receivedAt = "2026-11-20T00:00:00Z",
        )
        repository.saveReservation(
            reservationId = "res_fk_1",
            inventoryItemId = "inv_fk_1",
            storefrontListingId = "lst_fk_1",
            sku = "SKU-FK-1",
            itemTitle = "FK Test Coin",
            buyerName = "Buyer",
            buyerEmail = "buyer@example.com",
            buyerPostalAddress = "1 High St",
            paymentMethod = "BACS",
            agreedPrice = 25.0,
            postageAmount = 2.0,
            currency = "GBP",
            paymentReference = "RES-FK-1",
            status = "PENDING_PAYMENT",
            reservedAt = "2026-11-20T00:00:00Z",
            holdExpiresAt = "2026-11-27",
            sourceInquiryId = "inq_fk_1",
        )

        val before = repository.getAllReservations().firstOrNull { it.reservation_id == "res_fk_1" }
        assertNotNull(before)
        assertEquals("inq_fk_1", before.source_inquiry_id)

        // Delete parent inquiry in a separate non-transactional statement -> FK ON DELETE SET NULL must fire
        driver.execute(null, "DELETE FROM storefront_inquiry WHERE inquiry_id = 'inq_fk_1';", 0)

        val after = repository.getAllReservations().firstOrNull { it.reservation_id == "res_fk_1" }
        assertNotNull(after)
        assertNull(after.source_inquiry_id, "ON DELETE SET NULL must clear source_inquiry_id when foreign_keys = ON")
    }

    @Test
    fun testConcurrentMultiThreadedAccessReusesPoolWithoutSqliteBusy() = runBlocking {
        val driver = managed.driver as PooledSqliteDriver
        val repository = BackofficeRepository(managed.database)

        val jobs = (1..8).map { worker ->
            async(Dispatchers.IO) {
                for (i in 1..20) {
                    repository.setSetting("worker_${worker}_$i", "v_$i")
                    assertEquals("v_$i", repository.getSetting("worker_${worker}_$i"))
                }
            }
        }
        jobs.awaitAll()

        // Thread-local pooling opens at most 1 connection per active thread (vs 320+ without pooling)
        assertTrue(
            driver.connectionsOpenedCount.get() <= 9,
            "Expected at most 1 pooled connection per thread, got ${driver.connectionsOpenedCount.get()}",
        )
        assertTrue(repository.getSetting("worker_8_20") == "v_20")
    }
}
