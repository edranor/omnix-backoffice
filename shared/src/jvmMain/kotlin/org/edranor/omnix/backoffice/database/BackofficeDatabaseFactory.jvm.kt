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
import java.util.concurrent.locks.ReentrantReadWriteLock

data class ManagedBackofficeDatabase(
    val database: BackofficeDatabase,
    val driver: SqlDriver? = null,
    val close: () -> Unit,
)

/**
 * Bounded, thread-agnostic persistent-connection SQLDelight [JdbcDriver] for file-backed SQLite databases.
 *
 * Avoids [JdbcSqliteDriver]'s per-statement connection open/close churn on file URLs
 * (`ThreadedConnectionManager`) while returning connections to a bounded idle pool on
 * [closeConnection] so retired worker threads (e.g. `Dispatchers.IO` or Ktor CIO) never leak
 * SQLite connections or WAL read handles. Also provides [withExclusiveConnection] so live
 * transactional restores and secret rewrapping run exclusively without bypassing the driver.
 */
internal class PooledSqliteDriver(
    private val dbFile: File,
    private val maxPoolSize: Int = DEFAULT_MAX_POOL_SIZE,
) : JdbcDriver() {
    init {
        require(maxPoolSize >= 1) { "maxPoolSize must be at least 1" }
    }

    private val closed = AtomicBoolean(false)
    private val walInitialized = AtomicBoolean(false)
    private val accessLock = ReentrantReadWriteLock()
    private val poolLock = Any()
    private val idleConnections = ArrayDeque<Connection>()
    private val checkedOutConnections = LinkedHashSet<Connection>()
    private val threadTransaction = ThreadLocal<ConnectionManager.Transaction?>()
    private val listeners = ConcurrentHashMap<String, CopyOnWriteArraySet<Query.Listener>>()

    internal val connectionsOpenedCount = AtomicInteger(0)

    internal val idleConnectionCount: Int
        get() = synchronized(poolLock) { idleConnections.size }

    internal val activeConnectionCount: Int
        get() = synchronized(poolLock) { checkedOutConnections.size }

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
        accessLock.readLock().lock()
        try {
            check(!closed.get()) { "PooledSqliteDriver is closed for ${dbFile.absolutePath}" }
            val borrowed = borrowOrOpenConnection()
            return borrowed
        } catch (t: Throwable) {
            accessLock.readLock().unlock()
            throw t
        }
    }

    override fun closeConnection(connection: Connection) {
        var shouldClose = false
        var wasCheckedOut = false
        synchronized(poolLock) {
            wasCheckedOut = checkedOutConnections.remove(connection)
            if (closed.get() || isClosedSafely(connection) || idleConnections.size >= maxPoolSize) {
                shouldClose = true
            } else {
                idleConnections.addLast(connection)
            }
        }
        if (shouldClose) {
            closeQuietly(connection)
        }
        if (wasCheckedOut) {
            accessLock.readLock().unlock()
        }
    }

    /**
     * Runs [block] on a single exclusive SQLite [Connection] while blocking all concurrent
     * pooled queries/transactions and closing idle pooled connections so WAL checkpoints and
     * transactional restores cannot collide with active readers or writers.
     */
    internal fun <T> withExclusiveConnection(block: (Connection) -> T): T {
        accessLock.writeLock().lock()
        try {
            check(!closed.get()) { "PooledSqliteDriver is closed for ${dbFile.absolutePath}" }
            val staleIdle = synchronized(poolLock) {
                val copy = idleConnections.toList()
                idleConnections.clear()
                copy
            }
            for (conn in staleIdle) {
                closeQuietly(conn)
            }

            val exclusiveConn = openConfiguredConnection()
            var healthy = false
            return try {
                val result = block(exclusiveConn)
                restoreConnectionDefaults(exclusiveConn)
                healthy = !isClosedSafely(exclusiveConn)
                result
            } finally {
                if (healthy && !closed.get()) {
                    var returned = false
                    synchronized(poolLock) {
                        if (!closed.get() && idleConnections.size < maxPoolSize) {
                            idleConnections.addLast(exclusiveConn)
                            returned = true
                        }
                    }
                    if (!returned) {
                        closeQuietly(exclusiveConn)
                    }
                } else {
                    closeQuietly(exclusiveConn)
                }
            }
        } finally {
            accessLock.writeLock().unlock()
        }
    }

    override fun Connection.beginTransaction() {
        try {
            prepareStatement("BEGIN IMMEDIATE").use { it.execute() }
        } catch (t: Throwable) {
            closeConnection(this)
            throw t
        }
    }

    override fun Connection.endTransaction() {
        try {
            prepareStatement("COMMIT").use { it.execute() }
        } finally {
            closeConnection(this)
        }
    }

    override fun Connection.rollbackTransaction() {
        try {
            prepareStatement("ROLLBACK").use { it.execute() }
        } finally {
            closeConnection(this)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val toClose = synchronized(poolLock) {
            val all = ArrayList<Connection>(idleConnections.size + checkedOutConnections.size)
            all.addAll(idleConnections)
            all.addAll(checkedOutConnections)
            idleConnections.clear()
            all
        }
        for (conn in toClose) {
            closeQuietly(conn)
        }
    }

    private fun borrowOrOpenConnection(): Connection {
        while (true) {
            val candidate = synchronized(poolLock) {
                if (idleConnections.isNotEmpty()) idleConnections.removeLast() else null
            } ?: break
            if (!isClosedSafely(candidate)) {
                synchronized(poolLock) {
                    checkedOutConnections.add(candidate)
                }
                return candidate
            }
            closeQuietly(candidate)
        }
        val created = openConfiguredConnection()
        synchronized(poolLock) {
            checkedOutConnections.add(created)
        }
        return created
    }

    private fun restoreConnectionDefaults(conn: Connection) {
        if (isClosedSafely(conn)) return
        try {
            if (!conn.autoCommit) {
                conn.autoCommit = true
            }
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA foreign_keys = ON;")
                stmt.execute("PRAGMA busy_timeout = 30000;")
                stmt.execute("PRAGMA synchronous = NORMAL;")
            }
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeDatabaseFactory", "Failed to restore defaults on exclusive SQLite connection: ${e.message ?: e::class.simpleName}", e)
            closeQuietly(conn)
        }
    }

    private fun closeQuietly(conn: Connection) {
        try {
            conn.close()
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("BackofficeDatabaseFactory", "Failed to close pooled SQLite connection: ${e.message ?: e::class.simpleName}", e)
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

    companion object {
        const val DEFAULT_MAX_POOL_SIZE = 8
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
