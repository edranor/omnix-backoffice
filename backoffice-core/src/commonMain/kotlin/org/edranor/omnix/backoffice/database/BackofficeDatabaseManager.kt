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
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import org.edranor.omnix.backoffice.util.BackofficeLogger

object BackofficeDatabaseManager {
    private const val LEGACY_BASELINE_VERSION = 1L

    fun initializeDatabase(driver: SqlDriver): BackofficeDatabase {
        driver.execute(null, "PRAGMA foreign_keys = ON;", 0)
        try {
            driver.execute(null, "PRAGMA journal_mode = WAL;", 0)
            driver.execute(null, "PRAGMA busy_timeout = 30000;", 0)
        } catch (e: Exception) {
            // WAL or busy_timeout may not be supported by in-memory or mock drivers
            BackofficeLogger.warn("BackofficeDatabaseManager", "SQLite WAL/busy_timeout PRAGMA setup skipped: ${e.message ?: e::class.simpleName}", e)
        }

        val database = BackofficeDatabase(driver)
        applySchema(driver, database, BackofficeDatabase.Schema)

        // Install the immutable SKU trigger
        val triggerSql = """
            CREATE TRIGGER IF NOT EXISTS trg_prevent_sku_mutation
            BEFORE UPDATE OF sku ON storefront_listing
            FOR EACH ROW
            WHEN OLD.sku IS NOT NULL AND OLD.sku != NEW.sku
            BEGIN
                SELECT RAISE(ABORT, 'SKU is immutable once assigned to an inventory_item');
            END;
        """.trimIndent()
        try {
            driver.execute(null, triggerSql, 0)
        } catch (e: Exception) {
            // Trigger creation failure ignored if driver does not support triggers
            BackofficeLogger.warn("BackofficeDatabaseManager", "Immutable SKU trigger setup skipped: ${e.message ?: e::class.simpleName}", e)
        }

        return database
    }

    internal fun applySchema(
        driver: SqlDriver,
        database: BackofficeDatabase,
        schema: SqlSchema<QueryResult.Value<Unit>>,
    ) {
        val targetVersion = schema.version
        val storedVersion = readUserVersion(driver)

        if (storedVersion < 0L) {
            throw IllegalStateException(
                "BackOffice database has invalid schema version $storedVersion."
            )
        }

        if (storedVersion > targetVersion) {
            throw IllegalStateException(
                "BackOffice database schema version $storedVersion is newer than supported version $targetVersion. " +
                    "Please upgrade Omnix BackOffice before opening this database."
            )
        }

        if (storedVersion == 0L) {
            if (!hasExistingBackofficeTables(driver)) {
                database.transaction {
                    schema.create(driver)
                    setUserVersion(driver, targetVersion)
                }
                return
            }

            // Adopt an existing pre-versioning v1 database and apply any pending migrations forward.
            if (LEGACY_BASELINE_VERSION < targetVersion) {
                migrateWithForeignKeysDisabled(
                    driver = driver,
                    database = database,
                    schema = schema,
                    fromVersion = LEGACY_BASELINE_VERSION,
                    toVersion = targetVersion,
                )
            } else {
                database.transaction {
                    setUserVersion(driver, targetVersion)
                }
            }
            return
        }

        if (storedVersion < targetVersion) {
            BackofficeLogger.debug("BackofficeDatabaseManager", "Migrating BackOffice database schema from v$storedVersion to v$targetVersion")
            migrateWithForeignKeysDisabled(
                driver = driver,
                database = database,
                schema = schema,
                fromVersion = storedVersion,
                toVersion = targetVersion,
            )
        }
    }

    private fun migrateWithForeignKeysDisabled(
        driver: SqlDriver,
        database: BackofficeDatabase,
        schema: SqlSchema<QueryResult.Value<Unit>>,
        fromVersion: Long,
        toVersion: Long,
    ) {
        driver.execute(null, "PRAGMA foreign_keys = OFF;", 0)
        try {
            database.transaction {
                schema.migrate(driver, fromVersion, toVersion)
                verifyForeignKeyIntegrity(driver)
                setUserVersion(driver, toVersion)
            }
        } finally {
            driver.execute(null, "PRAGMA foreign_keys = ON;", 0)
        }
    }

    private fun verifyForeignKeyIntegrity(driver: SqlDriver) {
        val violation = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA foreign_key_check;",
            mapper = { cursor ->
                val message = if (cursor.next().value) {
                    val table = cursor.getString(0) ?: "unknown"
                    val rowId = cursor.getLong(1)
                    val parent = cursor.getString(2) ?: "unknown"
                    "table=$table, rowid=$rowId, parent=$parent"
                } else {
                    null
                }
                QueryResult.Value(message)
            },
            parameters = 0,
        ).value
        if (violation != null) {
            throw IllegalStateException("Foreign key violation detected after schema migration ($violation)")
        }
    }

    internal fun readUserVersion(driver: SqlDriver): Long =
        driver.executeQuery(
            identifier = null,
            sql = "PRAGMA user_version;",
            mapper = { cursor ->
                val value = if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
                QueryResult.Value(value)
            },
            parameters = 0,
        ).value

    private fun setUserVersion(driver: SqlDriver, version: Long) {
        driver.execute(null, "PRAGMA user_version = $version;", 0)
    }

    private fun hasExistingBackofficeTables(driver: SqlDriver): Boolean =
        driver.executeQuery(
            identifier = null,
            sql = "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'storefront_listing' LIMIT 1;",
            mapper = { cursor -> QueryResult.Value(cursor.next().value) },
            parameters = 0,
        ).value
}
