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

import app.cash.sqldelight.db.AfterVersion
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackofficeDatabaseMigrationTest {

    private val migrationManager = DatabaseMigrationManager()

    private fun createRawInMemoryDriver(): JdbcSqliteDriver {
        val props = Properties().apply {
            setProperty("foreign_keys", "true")
            setProperty("busy_timeout", "30000")
        }
        return JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, props)
    }

    @Test
    fun testFreshDatabaseCreatesSchemaAndStampsUserVersion() {
        createRawInMemoryDriver().use { driver ->
            assertEquals(0L, migrationManager.getCurrentVersion(driver))

            val db = BackofficeDatabaseManager.initializeDatabase(driver)

            assertEquals(BackofficeDatabase.Schema.version, migrationManager.getCurrentVersion(driver))
            // Basic smoke check that tables are usable
            db.backofficeDatabaseQueries.setSetting("migration_smoke_key", "ok")
            assertEquals("ok", db.backofficeDatabaseQueries.getSetting("migration_smoke_key").executeAsOneOrNull())
        }
    }

    @Test
    fun testMigrateIfNeededInitializesFreshDriverDirectly() {
        createRawInMemoryDriver().use { driver ->
            assertEquals(0L, migrationManager.getCurrentVersion(driver))

            DatabaseMigrationManager().migrateIfNeeded(driver)

            assertEquals(BackofficeDatabase.Schema.version, migrationManager.getCurrentVersion(driver))
            val db = BackofficeDatabase(driver)
            db.backofficeDatabaseQueries.setSetting("direct_migration_key", "ok")
            assertEquals("ok", db.backofficeDatabaseQueries.getSetting("direct_migration_key").executeAsOneOrNull())
        }
    }

    @Test
    fun testExistingUnversionedDatabaseIsAdoptedAndMigratedForward() {
        createRawInMemoryDriver().use { driver ->
            // Simulate a pre-versioning v1 database: tables exist, user_version == 0
            BackofficeDatabase.Schema.create(driver)
            assertEquals(0L, migrationManager.getCurrentVersion(driver))

            val calls = mutableListOf<String>()
            val v2Schema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version: Long = 2L
                override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
                    calls.add("create")
                    return QueryResult.Unit
                }
                override fun migrate(
                    driver: SqlDriver,
                    oldVersion: Long,
                    newVersion: Long,
                    vararg callbacks: AfterVersion,
                ): QueryResult.Value<Unit> {
                    calls.add("migrate:$oldVersion->$newVersion")
                    driver.execute(null, "CREATE TABLE migration_probe (id TEXT PRIMARY KEY);", 0)
                    return QueryResult.Unit
                }
            }

            val db = BackofficeDatabase(driver)
            migrationManager.applySchema(driver, db, v2Schema)

            assertEquals(listOf("migrate:1->2"), calls)
            assertEquals(2L, migrationManager.getCurrentVersion(driver))
            val probeExists = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'migration_probe';",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0,
            ).value
            assertTrue(probeExists)
        }
    }

    @Test
    fun testVersionedDatabaseMigratesForwardAndSkipsWhenUpToDate() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            assertEquals(1L, migrationManager.getCurrentVersion(driver))

            val calls = mutableListOf<String>()
            val v3Schema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version: Long = 3L
                override fun create(driver: SqlDriver): QueryResult.Value<Unit> {
                    calls.add("create")
                    return QueryResult.Unit
                }
                override fun migrate(
                    driver: SqlDriver,
                    oldVersion: Long,
                    newVersion: Long,
                    vararg callbacks: AfterVersion,
                ): QueryResult.Value<Unit> {
                    calls.add("migrate:$oldVersion->$newVersion")
                    return QueryResult.Unit
                }
            }

            // First call migrates 1 -> 3
            migrationManager.applySchema(driver, db, v3Schema)
            assertEquals(listOf("migrate:1->3"), calls)
            assertEquals(3L, migrationManager.getCurrentVersion(driver))

            // Second call at v3 is a no-op
            migrationManager.applySchema(driver, db, v3Schema)
            assertEquals(listOf("migrate:1->3"), calls)
        }
    }

    @Test
    fun testFailedMigrationRollsBackSchemaAndUserVersion() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            assertEquals(1L, migrationManager.getCurrentVersion(driver))

            val failingSchema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version: Long = 2L
                override fun create(driver: SqlDriver): QueryResult.Value<Unit> = QueryResult.Unit
                override fun migrate(
                    driver: SqlDriver,
                    oldVersion: Long,
                    newVersion: Long,
                    vararg callbacks: AfterVersion,
                ): QueryResult.Value<Unit> {
                    driver.execute(null, "CREATE TABLE should_rollback (id TEXT PRIMARY KEY);", 0)
                    error("Simulated migration failure")
                }
            }

            assertFailsWith<IllegalStateException> {
                migrationManager.applySchema(driver, db, failingSchema)
            }

            assertEquals(1L, migrationManager.getCurrentVersion(driver))
            val rolledBackTableExists = driver.executeQuery(
                identifier = null,
                sql = "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'should_rollback';",
                mapper = { cursor -> QueryResult.Value(cursor.next().value) },
                parameters = 0,
            ).value
            assertEquals(false, rolledBackTableExists)
        }
    }

    @Test
    fun testNewerSchemaVersionIsRejectedFailFast() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            driver.execute(null, "PRAGMA user_version = 99;", 0)

            val err = assertFailsWith<IllegalStateException> {
                migrationManager.applySchema(driver, db, BackofficeDatabase.Schema)
            }
            assertTrue(err.message.orEmpty().contains("99"))
            assertTrue(err.message.orEmpty().contains("${BackofficeDatabase.Schema.version}"))
        }
    }

    @Test
    fun testNegativeSchemaVersionIsRejectedFailFast() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            driver.execute(null, "PRAGMA user_version = -1;", 0)

            val err = assertFailsWith<IllegalStateException> {
                migrationManager.applySchema(driver, db, BackofficeDatabase.Schema)
            }
            assertTrue(err.message.orEmpty().contains("-1"))
        }
    }

    @Test
    fun testMigrationDisablesForeignKeysDuringTableRebuildAndRestoresThemAfterward() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            driver.execute(null, "CREATE TABLE fk_parent (id TEXT PRIMARY KEY);", 0)
            driver.execute(
                null,
                "CREATE TABLE fk_child (id TEXT PRIMARY KEY, parent_id TEXT NOT NULL REFERENCES fk_parent(id));",
                0,
            )
            driver.execute(null, "INSERT INTO fk_parent (id) VALUES ('p1');", 0)
            driver.execute(null, "INSERT INTO fk_child (id, parent_id) VALUES ('c1', 'p1');", 0)

            val rebuildSchema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version: Long = 2L
                override fun create(driver: SqlDriver): QueryResult.Value<Unit> = QueryResult.Unit
                override fun migrate(
                    driver: SqlDriver,
                    oldVersion: Long,
                    newVersion: Long,
                    vararg callbacks: AfterVersion,
                ): QueryResult.Value<Unit> {
                    // 12-step table rebuild of a referenced parent table requires foreign_keys = OFF
                    driver.execute(null, "CREATE TABLE fk_parent_new (id TEXT PRIMARY KEY, label TEXT);", 0)
                    driver.execute(null, "INSERT INTO fk_parent_new (id, label) SELECT id, 'migrated' FROM fk_parent;", 0)
                    driver.execute(null, "DROP TABLE fk_parent;", 0)
                    driver.execute(null, "ALTER TABLE fk_parent_new RENAME TO fk_parent;", 0)
                    return QueryResult.Unit
                }
            }

            migrationManager.applySchema(driver, db, rebuildSchema)

            assertEquals(2L, migrationManager.getCurrentVersion(driver))
            val fkEnabled = driver.executeQuery(
                identifier = null,
                sql = "PRAGMA foreign_keys;",
                mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L) },
                parameters = 0,
            ).value
            assertEquals(1L, fkEnabled)
        }
    }

    @Test
    fun testMigrationWithForeignKeyViolationRollsBackAndRestoresForeignKeys() {
        createRawInMemoryDriver().use { driver ->
            val db = BackofficeDatabaseManager.initializeDatabase(driver)
            driver.execute(null, "CREATE TABLE fk_parent (id TEXT PRIMARY KEY);", 0)
            driver.execute(
                null,
                "CREATE TABLE fk_child (id TEXT PRIMARY KEY, parent_id TEXT NOT NULL REFERENCES fk_parent(id));",
                0,
            )

            val brokenFkSchema = object : SqlSchema<QueryResult.Value<Unit>> {
                override val version: Long = 2L
                override fun create(driver: SqlDriver): QueryResult.Value<Unit> = QueryResult.Unit
                override fun migrate(
                    driver: SqlDriver,
                    oldVersion: Long,
                    newVersion: Long,
                    vararg callbacks: AfterVersion,
                ): QueryResult.Value<Unit> {
                    // Insert dangling child row while foreign_keys = OFF; PRAGMA foreign_key_check must catch it
                    driver.execute(null, "INSERT INTO fk_child (id, parent_id) VALUES ('orphan', 'missing_parent');", 0)
                    return QueryResult.Unit
                }
            }

            val err = assertFailsWith<IllegalStateException> {
                migrationManager.applySchema(driver, db, brokenFkSchema)
            }
            assertTrue(err.message.orEmpty().contains("Foreign key violation"))
            assertEquals(1L, migrationManager.getCurrentVersion(driver))

            val fkEnabled = driver.executeQuery(
                identifier = null,
                sql = "PRAGMA foreign_keys;",
                mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L) },
                parameters = 0,
            ).value
            assertEquals(1L, fkEnabled)

            val childCount = driver.executeQuery(
                identifier = null,
                sql = "SELECT COUNT(*) FROM fk_child;",
                mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) ?: -1L else -1L) },
                parameters = 0,
            ).value
            assertEquals(0L, childCount)
        }
    }

    @Test
    fun testFileBackedDatabasePersistsUserVersionAcrossReopen() {
        val tempDir = Files.createTempDirectory("omnix-bo-mig-test-").toFile()
        try {
            val dbFile = File(tempDir, "backoffice.db")
            BackofficeDatabaseFactory.createManagedDatabase(dbFile).let { managed ->
                try {
                    val driver = managed.driver ?: error("Expected driver")
                    assertEquals(BackofficeDatabase.Schema.version, migrationManager.getCurrentVersion(driver))
                } finally {
                    managed.close()
                }
            }

            BackofficeDatabaseFactory.createManagedDatabase(dbFile).let { reopened ->
                try {
                    val driver = reopened.driver ?: error("Expected driver")
                    assertEquals(BackofficeDatabase.Schema.version, migrationManager.getCurrentVersion(driver))
                } finally {
                    reopened.close()
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
