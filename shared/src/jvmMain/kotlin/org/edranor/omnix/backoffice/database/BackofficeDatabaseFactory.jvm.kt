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
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.platform.BackofficeSecretVault
import org.edranor.omnix.backoffice.platform.FilesystemPermissionHardener
import java.io.File

data class ManagedBackofficeDatabase(
    val database: BackofficeDatabase,
    val driver: SqlDriver? = null,
    val close: () -> Unit,
)

object BackofficeDatabaseFactory {
    fun createDatabase(dbFile: File): BackofficeDatabase {
        dbFile.parentFile?.mkdirs()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        val database = BackofficeDatabaseManager.initializeDatabase(driver)
        FilesystemPermissionHardener.hardenSqliteDatabaseFiles(dbFile)
        BackofficeSecretVault.registerDatabaseFile(database, dbFile)
        return database
    }

    fun createManagedDatabase(dbFile: File): ManagedBackofficeDatabase {
        dbFile.parentFile?.mkdirs()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        val database = BackofficeDatabaseManager.initializeDatabase(driver)
        FilesystemPermissionHardener.hardenSqliteDatabaseFiles(dbFile)
        BackofficeSecretVault.registerDatabaseFile(database, dbFile)
        return ManagedBackofficeDatabase(
            database = database,
            driver = driver,
            close = {
                try {
                    driver.close()
                } catch (_: Exception) {
                }
            },
        )
    }

    fun createInMemoryDatabase(): BackofficeDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        return BackofficeDatabaseManager.initializeDatabase(driver)
    }
}
