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

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.ConnectionManager
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.platform.BackofficeSecretVault
import org.edranor.omnix.backoffice.platform.FilesystemPermissionHardener
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class ManagedBackofficeDatabase(
    val database: BackofficeDatabase,
    val driver: SqlDriver? = null,
    val close: () -> Unit,
)

/**
 * Thread-local persistent-connection SQLDelight [JdbcDriver] for file-backed SQLite databases.
 *
 * Avoids [JdbcSqliteDriver]'s per-statement connection open/close churn on file URLs
 * (`ThreadedConnectionManager`) without holding any cross-thread lock across JDBC calls,
 * and guarantees `PRAGMA foreign_keys = ON`, `PRAGMA busy_timeout = 30000`, and
 * `PRAGMA journal_mode = WAL` remain active across every statement and transaction.
 */
internal class PooledSqliteDriver(
    private val dbFile: File,
) : JdbcDriver() {
    private val closed = AtomicBoolean(false)
    private val walInitialized = AtomicBoolean(false)
    private val openConnections = ConcurrentHashMap.newKeySet<Connection>()
    private val threadConnection = ThreadLocal<Connection?>()
    private val threadTransaction = ThreadLocal<ConnectionManager.Transaction?>()
    private val listeners = ConcurrentHashMap<String, CopyOnWriteArraySet<Query.Listener>>()

    internal val connectionsOpenedCount = AtomicInteger(0)

    override var transaction: ConnectionManager.Transaction?
        get() = threadTransaction.get()
        set(value) {
            threadTransaction.set(value)
        }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        for (key in queryKeys) {
            listeners.computeIfAbsent(key) { CopyOnWriteArraySet() }.add(listener)
        }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        for (key in queryKeys) {
            listeners[key]?.remove(listener)
        }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val toNotify = linkedSetOf<Query.Listener>()
        for (key in queryKeys) {
            listeners[key]?.let { toNotify.addAll(it) }
        }
        for (listener in toNotify) {
            listener.queryResultsChanged()
        }
    }

    override fun getConnection(): Connection {
        check(!closed.get()) { "PooledSqliteDriver is closed for ${dbFile.absolutePath}" }
        val existing = threadConnection.get()
        if (existing != null && !isClosedSafely(existing)) {
            return existing
        }
        if (existing != null) {
            openConnections.remove(existing)
        }
        val created = openConfiguredConnection()
        openConnections.add(created)
        threadConnection.set(created)
        return created
    }

    override fun closeConnection(connection: Connection) {
        // Keep the thread-local connection open for reuse; closed on driver.close().
    }

    override fun Connection.beginTransaction() {
        prepareStatement("BEGIN IMMEDIATE").use { it.execute() }
    }

    override fun Connection.endTransaction() {
        prepareStatement("COMMIT").use { it.execute() }
    }

    override fun Connection.rollbackTransaction() {
        prepareStatement("ROLLBACK").use { it.execute() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val toClose = openConnections.toList()
        openConnections.clear()
        threadConnection.remove()
        for (conn in toClose) {
            try {
                conn.close()
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeDatabaseFactory", "Failed to close pooled SQLite connection: ${e.message ?: e::class.simpleName}", e)
            }
        }
    }

    private fun isClosedSafely(conn: Connection): Boolean = try {
        conn.isClosed
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeDatabaseFactory", "Failed to inspect SQLite connection closed state: ${e.message ?: e::class.simpleName}", e)
        true
    }

    private fun openConfiguredConnection(): Connection {
        val props = Properties().apply {
            setProperty("foreign_keys", "true")
            setProperty("busy_timeout", "30000")
            setProperty("synchronous", "NORMAL")
        }
        val conn = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}", props)
        connectionsOpenedCount.incrementAndGet()
        conn.createStatement().use { stmt ->
            stmt.execute("PRAGMA foreign_keys = ON;")
            stmt.execute("PRAGMA busy_timeout = 30000;")
            if (walInitialized.compareAndSet(false, true)) {
                stmt.execute("PRAGMA journal_mode = WAL;")
            }
            stmt.execute("PRAGMA synchronous = NORMAL;")
        }
        return conn
    }
}

object BackofficeDatabaseFactory {
    fun createDatabase(dbFile: File): BackofficeDatabase {
        dbFile.parentFile?.mkdirs()
        val driver = PooledSqliteDriver(dbFile)
        val database = BackofficeDatabaseManager.initializeDatabase(driver)
        FilesystemPermissionHardener.hardenSqliteDatabaseFiles(dbFile)
        BackofficeSecretVault.registerDatabaseFile(database, dbFile)
        return database
    }

    fun createManagedDatabase(dbFile: File): ManagedBackofficeDatabase {
        dbFile.parentFile?.mkdirs()
        val driver = PooledSqliteDriver(dbFile)
        val database = BackofficeDatabaseManager.initializeDatabase(driver)
        FilesystemPermissionHardener.hardenSqliteDatabaseFiles(dbFile)
        BackofficeSecretVault.registerDatabaseFile(database, dbFile)
        return ManagedBackofficeDatabase(
            database = database,
            driver = driver,
            close = {
                try {
                    driver.close()
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeDatabaseFactory", "Failed to close managed SQLite driver: ${e.message ?: e::class.simpleName}", e)
                }
            },
        )
    }

    fun createInMemoryDatabase(): BackofficeDatabase {
        val props = Properties().apply {
            setProperty("foreign_keys", "true")
            setProperty("busy_timeout", "30000")
        }
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, props)
        return BackofficeDatabaseManager.initializeDatabase(driver)
    }
}
