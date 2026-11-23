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

import app.cash.sqldelight.db.SqlDriver
import org.edranor.omnix.backoffice.util.BackofficeLogger

object BackofficeDatabaseManager {
    fun initializeDatabase(driver: SqlDriver): BackofficeDatabase {
        driver.execute(null, "PRAGMA foreign_keys = ON;", 0)
        try {
            driver.execute(null, "PRAGMA journal_mode = WAL;", 0)
            driver.execute(null, "PRAGMA busy_timeout = 30000;", 0)
        } catch (e: Exception) {
            // WAL or busy_timeout may not be supported by in-memory or mock drivers
            BackofficeLogger.warn("BackofficeDatabaseManager", "SQLite WAL/busy_timeout PRAGMA setup skipped: ${e.message ?: e::class.simpleName}", e)
        }

        BackofficeDatabase.Schema.create(driver)

        // Ensure structured fulfillment columns exist on pre-existing storefront_reservation tables
        listOf(
            "ALTER TABLE storefront_reservation ADD COLUMN dispatched_at TEXT;",
            "ALTER TABLE storefront_reservation ADD COLUMN tracking_number TEXT;",
            "ALTER TABLE storefront_reservation ADD COLUMN tracking_carrier TEXT;",
            "ALTER TABLE storefront_reservation ADD COLUMN delivery_method TEXT;",
        ).forEach { alterSql ->
            try {
                driver.execute(null, alterSql, 0)
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                if (!msg.contains("duplicate column", ignoreCase = true)) {
                    BackofficeLogger.warn("BackofficeDatabaseManager", "Migration statement failed ('$alterSql'): ${e.message ?: e::class.simpleName}", e)
                }
            }
        }

        // Backfill dispatched_at from legacy [Dispatched...] markers in notes
        try {
            driver.execute(
                null,
                """
                UPDATE storefront_reservation
                SET dispatched_at = COALESCE(completed_at, reserved_at)
                WHERE dispatched_at IS NULL
                  AND notes IS NOT NULL
                  AND UPPER(notes) LIKE '%[DISPATCHED%';
                """.trimIndent(),
                0,
            )
        } catch (e: Exception) {
            BackofficeLogger.warn("BackofficeDatabaseManager", "Legacy dispatched_at backfill failed: ${e.message ?: e::class.simpleName}", e)
        }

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

        return BackofficeDatabase(driver)
    }
}
