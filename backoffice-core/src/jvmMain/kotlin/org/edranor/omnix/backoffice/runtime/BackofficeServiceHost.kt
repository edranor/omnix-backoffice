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

package org.edranor.omnix.backoffice.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.ManagedBackofficeDatabase
import org.edranor.omnix.backoffice.platform.BackofficeNotificationDispatcher
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PdfOrderSlipPrinter
import org.edranor.omnix.backoffice.platform.SqliteDatabaseBackupManager
import org.edranor.omnix.backoffice.server.BackofficeLocalApiServer
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.getOrWarn
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Compose-free, AWT-free backend service host owning database, warehouse gateway,
 * scheduled backups, Storefront sync orchestrator, and local HTTP API lifecycle.
 *
 * Can run standalone in headless daemon mode (via [awaitShutdown]) or be embedded
 * inside the desktop Compose shell.
 */
class BackofficeServiceHost private constructor(
    val config: BackofficeRuntimeConfig,
    val backgroundScope: CoroutineScope,
    private val managedDb: ManagedBackofficeDatabase,
    val repository: BackofficeRepository,
    val warehouseGateway: SqliteWarehouseGateway,
    val backupManager: SqliteDatabaseBackupManager?,
    val apiClient: StorefrontApiClient,
    val orchestrator: StorefrontSyncOrchestrator,
    val notificationDispatcher: BackofficeNotificationDispatcher,
    val engine: LocalBackofficeEngine,
    val localServer: BackofficeLocalApiServer,
    val localServerStarted: Boolean,
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val shutdownLatch = CountDownLatch(1)
    private var shutdownHookThread: Thread? = null

    val isClosed: Boolean
        get() = closed.get()

    /**
     * Blocks the calling thread until [close] is invoked (typically via SIGTERM shutdown hook).
     */
    fun awaitShutdown() {
        try {
            shutdownLatch.await()
        } catch (e: InterruptedException) {
            BackofficeLogger.debug("BackofficeServiceHost", "awaitShutdown interrupted: ${e.message ?: e::class.simpleName}")
            Thread.currentThread().interrupt()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            closeResourcesSafely(
                listOf(
                    "backgroundScope" to { backgroundScope.cancel() },
                    "orchestrator" to { orchestrator.close() },
                    "localServer" to { localServer.stop(gracePeriodMillis = 100L, timeoutMillis = 500L) },
                    "engine" to { engine.close() },
                    "apiClient" to { apiClient.close() },
                    "warehouseGateway" to { warehouseGateway.close() },
                    "managedDb" to { managedDb.close() },
                ),
            )
        } finally {
            shutdownLatch.countDown()
            val hook = shutdownHookThread
            if (hook != null && Thread.currentThread() !== hook) {
                try {
                    Runtime.getRuntime().removeShutdownHook(hook)
                } catch (e: IllegalStateException) {
                    BackofficeLogger.debug("BackofficeServiceHost", "Shutdown hook already in progress: ${e.message ?: e::class.simpleName}")
                }
            }
        }
    }

    companion object {
        internal fun closeResourcesSafely(steps: List<Pair<String, () -> Unit>>) {
            for ((name, action) in steps) {
                try {
                    action()
                } catch (e: Exception) {
                    BackofficeLogger.warn(
                        "BackofficeServiceHost",
                        "Error closing $name during shutdown: ${e.message ?: e::class.simpleName}",
                        e,
                    )
                }
            }
        }
        fun start(
            config: BackofficeRuntimeConfig,
            documentPrinter: DocumentPrinter = PdfOrderSlipPrinter(),
        ): BackofficeServiceHost {
            BackofficeLogger.installDefaultConsoleSinkIfUnset()
            val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val managedDb = BackofficeDatabaseFactory.createManagedDatabase(config.dbFile)
            val repository = BackofficeRepository(managedDb.database)
            applyBootstrapSettings(repository, config)

            val warehouseGateway = SqliteWarehouseGateway(
                pathProvider = { repository.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH) },
            )
            val backupManager = managedDb.driver?.let { driver ->
                SqliteDatabaseBackupManager(
                    dbFile = config.dbFile,
                    driver = driver,
                    warehouseGateway = warehouseGateway,
                )
            }
            val apiClient = StorefrontApiClient()
            val orchestrator = StorefrontSyncOrchestrator(
                apiClient = apiClient,
                repository = repository,
                warehouseGateway = warehouseGateway,
                backupController = backupManager,
            )
            val notificationDispatcher = BackofficeNotificationDispatcher(
                repository = repository,
                scope = backgroundScope,
            )
            orchestrator.onNotification = { notif ->
                notificationDispatcher.dispatch(notif)
            }
            val localPluginRuntime = org.edranor.omnix.backoffice.plugins.JvmLocalBackofficePluginRuntime(
                pluginsDir = java.io.File(config.dbFile.parentFile ?: java.io.File("."), "plugins"),
            )
            val engine = LocalBackofficeEngine(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
                orchestrator = orchestrator,
                backupController = backupManager,
                documentPrinter = documentPrinter,
                localPluginRuntime = localPluginRuntime,
            )

            val localServer = BackofficeLocalApiServer(
                port = config.apiPort,
                host = config.apiHost,
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
                storefrontBaseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                storefrontTokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                engine = engine,
            ).apply {
                allowSameOriginBrowserRequests = config.allowSameOriginBrowserRequests
            }
            val localServerStartResult = localServer.startIfAvailable(wait = false)
            if (localServerStartResult.isFailure) {
                val bindFailure = localServerStartResult.exceptionOrNull()
                BackofficeLogger.warn(
                    "BackofficeServiceHost",
                    "Could not bind local BackOffice API server on ${config.apiHost}:${config.apiPort}: " +
                        "${bindFailure?.message}",
                    bindFailure,
                )
                if (config.failOnApiPortConflict) {
                    closeResourcesSafely(
                        listOf(
                            "backgroundScope" to { backgroundScope.cancel() },
                            "orchestrator" to { orchestrator.close() },
                            "apiClient" to { apiClient.close() },
                            "warehouseGateway" to { warehouseGateway.close() },
                            "managedDb" to { managedDb.close() },
                        ),
                    )
                    throw IllegalStateException(
                        "Failed to bind local BackOffice API server on ${config.apiHost}:${config.apiPort}; " +
                            "another Omnix BackOffice instance may already be running.",
                        bindFailure,
                    )
                }
            }

            if (backupManager != null) {
                configureBackupManager(
                    backupManager = backupManager,
                    repository = repository,
                    backgroundScope = backgroundScope,
                    runStartupAutoBackup = config.enableStartupAutoBackup,
                )
            }

            if (config.enableSyncLoop && repository.isDaemonServiceActive()) {
                val intervalSec = repository.getSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL)?.toIntOrNull() ?: 15
                orchestrator.startSyncLoop(
                    baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                    tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                    intervalMs = (intervalSec * 1000L).coerceIn(5_000L, 120_000L),
                )
            }

            val host = BackofficeServiceHost(
                config = config,
                backgroundScope = backgroundScope,
                managedDb = managedDb,
                repository = repository,
                warehouseGateway = warehouseGateway,
                backupManager = backupManager,
                apiClient = apiClient,
                orchestrator = orchestrator,
                notificationDispatcher = notificationDispatcher,
                engine = engine,
                localServer = localServer,
                localServerStarted = localServerStartResult.isSuccess,
            )

            if (config.registerShutdownHook) {
                val hook = Thread({ host.close() }, "OmnixBackOffice-Shutdown")
                host.shutdownHookThread = hook
                Runtime.getRuntime().addShutdownHook(hook)
            }

            return host
        }

        private fun applyBootstrapSettings(
            repository: BackofficeRepository,
            config: BackofficeRuntimeConfig,
        ) {
            seedSettingIfBlank(repository, BackofficeSettingKeys.WAREHOUSE_DB_PATH, config.bootstrapWarehouseDbPath)
            seedSettingIfBlank(repository, BackofficeSettingKeys.STOREFRONT_URL, config.bootstrapStorefrontUrl)
            seedSettingIfBlank(repository, BackofficeSettingKeys.STOREFRONT_TOKEN, config.bootstrapStorefrontToken)
            config.apiToken?.trim()?.takeIf { it.isNotEmpty() }?.let { explicitToken ->
                repository.setSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN, explicitToken)
            }
        }

        private fun seedSettingIfBlank(
            repository: BackofficeRepository,
            key: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) return
            if (repository.getSetting(key).isNullOrBlank()) {
                repository.setSetting(key, value)
            }
        }

        private fun configureBackupManager(
            backupManager: SqliteDatabaseBackupManager,
            repository: BackofficeRepository,
            backgroundScope: CoroutineScope,
            runStartupAutoBackup: Boolean,
        ) {
            val encConfig = repository.loadBackupEncryptionConfig()
            backupManager.setEncryptionConfig(encConfig)
            val autoBackupDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim().orEmpty()
            try {
                backupManager.setAutoBackupDirectory(autoBackupDir.ifBlank { null })
            } catch (e: Exception) {
                BackofficeLogger.warn(
                    "BackofficeServiceHost",
                    "Invalid auto-backup directory '$autoBackupDir': ${e.message ?: e::class.simpleName}",
                    e,
                )
            }
            if (!runStartupAutoBackup) return

            val autoBackupEnabled = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_ENABLED)
                ?.trim()
                ?.toBooleanStrictOrNull() ?: true
            val autoBackupHours = (repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_INTERVAL_HOURS)
                ?.trim()
                ?.toIntOrNull() ?: 24).coerceIn(1, 720)
            val autoBackupRetained = (repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_MAX_RETAINED)
                ?.trim()
                ?.toIntOrNull() ?: 14).coerceIn(1, 365)
            val includeWarehouse = repository.isBackupIncludeWarehouseEnabled()
            val canRunStartupAutoBackup = autoBackupEnabled && (autoBackupDir.isEmpty() || encConfig != null)
            if (canRunStartupAutoBackup) {
                backgroundScope.launch {
                    val info = backupManager.ensureScheduledAutoBackup(
                        intervalHours = autoBackupHours,
                        maxRetained = autoBackupRetained,
                        includeWarehouseDatabases = includeWarehouse,
                    ).getOrWarn("BackofficeServiceHost", "Startup scheduled auto-backup failed")
                    if (info != null && info.isEncrypted) {
                        val topo = backupManager.classifyDirectoryTopology(autoBackupDir.ifBlank { null })
                        if (
                            topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                            topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
                        ) {
                            repository.recordExternalEncryptedBackupEpochMs(info.modifiedAtEpochMillis)
                        }
                    }
                }
            }
        }
    }
}
