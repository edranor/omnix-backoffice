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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.platform.AutostartManager
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.DaemonLifecyclePolicy
import org.edranor.omnix.backoffice.platform.JvmPlatformFilePicker
import org.edranor.omnix.backoffice.platform.PdfOrderSlipPrinter
import org.edranor.omnix.backoffice.platform.SqliteDatabaseBackupManager
import org.edranor.omnix.backoffice.platform.WindowCloseAction
import org.edranor.omnix.backoffice.server.BackofficeLocalApiServer
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

private class DesktopRuntimeContext(
    val appBackgroundScope: CoroutineScope,
    val repository: BackofficeRepository,
    val warehouseGateway: SqliteWarehouseGateway,
    val apiClient: StorefrontApiClient,
    val orchestrator: StorefrontSyncOrchestrator,
    val localServer: BackofficeLocalApiServer,
    val documentPrinter: PdfOrderSlipPrinter,
    val autostartManager: AutostartManager,
    val filePicker: JvmPlatformFilePicker,
    val backupManager: SqliteDatabaseBackupManager?,
    val shutdownServices: () -> Unit,
)

fun main(args: Array<String>) {
    org.edranor.omnix.backoffice.util.BackofficeLogger.installDefaultConsoleSinkIfUnset()
    val isDaemon = args.contains("--daemon") || args.contains("--minimized")

    // 1. Single-Instance Check
    if (notifyExistingDaemonInstance()) {
        println("Omnix BackOffice daemon is already running. Signal sent to display window.")
        exitProcess(0)
    }

    val runtime = initializeDesktopRuntime()
    application {
        DesktopApplicationShell(runtime = runtime, isDaemon = isDaemon)
    }
}

private fun initializeDesktopRuntime(): DesktopRuntimeContext {

    val appBackgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // 2. Initialize Database & Repositories
    val dbFile = resolveBackofficeDbFile()
    val managedDb = BackofficeDatabaseFactory.createManagedDatabase(dbFile)
    val db = managedDb.database
    val repository = BackofficeRepository(db)
    val warehouseGateway = SqliteWarehouseGateway(
        pathProvider = { repository.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH) },
    )
    val backupManager = managedDb.driver?.let { driver ->
        SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = driver,
            warehouseGateway = warehouseGateway,
        )
    }
    if (backupManager != null) {
        val encConfig = repository.loadBackupEncryptionConfig()
        backupManager.setEncryptionConfig(encConfig)
        val autoBackupDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim().orEmpty()
        try {
            backupManager.setAutoBackupDirectory(autoBackupDir.ifBlank { null })
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("DesktopMain", "Invalid auto-backup directory '$autoBackupDir': ${e.message ?: e::class.simpleName}", e)
        }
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
            appBackgroundScope.launch {
                val res = backupManager.ensureScheduledAutoBackup(
                    intervalHours = autoBackupHours,
                    maxRetained = autoBackupRetained,
                    includeWarehouseDatabases = includeWarehouse,
                )
                val info = res.let {
                    org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                        "DesktopMain",
                        "Startup auto-backup result check",
                        null,
                    ) {
                        val err = it.exceptionOrNull()
                        if (err != null) {
                            org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
                                "DesktopMain",
                                "Startup scheduled auto-backup failed: ${err.message ?: err::class.simpleName}",
                                err,
                            )
                            null
                        } else {
                            it.getOrThrow()
                        }
                    }
                }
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
    val apiClient = StorefrontApiClient()
    val documentPrinter = PdfOrderSlipPrinter()
    val autostartManager = AutostartManager()
    val filePicker = JvmPlatformFilePicker()

    // 3. Start Sync Orchestrator
    val orchestrator = StorefrontSyncOrchestrator(
        apiClient = apiClient,
        repository = repository,
        warehouseGateway = warehouseGateway,
        backupController = backupManager,
    )
    if (repository.isDaemonServiceActive()) {
        val intervalSec = repository.getSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL)?.toIntOrNull() ?: 15
        orchestrator.startSyncLoop(
            baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
            tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
            intervalMs = (intervalSec * 1000L).coerceIn(5_000L, 120_000L),
        )
    }

    // 4. Start Local API Daemon Server
    val localServer = BackofficeLocalApiServer(
        port = 8090,
        host = "127.0.0.1",
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        storefrontBaseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
        storefrontTokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
    )
    val localServerStartResult = localServer.startIfAvailable(wait = false)
    if (localServerStartResult.isFailure) {
        System.err.println(
            "Warning: Could not bind local BackOffice API server on 127.0.0.1:8090 " +
                "(${localServerStartResult.exceptionOrNull()?.message}). Continuing without local IPC endpoint.",
        )
    }

    val servicesStopped = AtomicBoolean(false)
    fun shutdownServices() {
        if (servicesStopped.compareAndSet(false, true)) {
            appBackgroundScope.cancel()
            orchestrator.close()
            localServer.stop(gracePeriodMillis = 100L, timeoutMillis = 500L)
            apiClient.close()
            warehouseGateway.close()
        }
    }

    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                shutdownServices()
                managedDb.close()
            },
            "OmnixBackOffice-Shutdown",
        ),
    )

    return DesktopRuntimeContext(
        appBackgroundScope = appBackgroundScope,
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        localServer = localServer,
        documentPrinter = documentPrinter,
        autostartManager = autostartManager,
        filePicker = filePicker,
        backupManager = backupManager,
        shutdownServices = ::shutdownServices,
    )
}

@Composable
private fun androidx.compose.ui.window.ApplicationScope.DesktopApplicationShell(
    runtime: DesktopRuntimeContext,
    isDaemon: Boolean,
) {
    val repository = runtime.repository
    val orchestrator = runtime.orchestrator
    val initialWindowBounds = remember(repository) { resolveInitialWindowBounds(repository) }
    var isWindowVisible by remember { mutableStateOf(!isDaemon) }
    val windowState = rememberWindowState(
        placement = initialWindowBounds.placement,
        position = initialWindowBounds.position,
        size = initialWindowBounds.size,
    )

    @OptIn(FlowPreview::class)
    LaunchedEffect(windowState) {
        snapshotFlow {
            captureWindowBoundsSnapshot(windowState)
        }
            .debounce(300L)
            .collectLatest { bounds ->
                withContext(Dispatchers.IO) {
                    persistWindowBoundsSnapshot(repository, bounds)
                }
            }
    }

    runtime.localServer.onShowWindowRequest = {
        isWindowVisible = true
    }

    val trayState = rememberTrayState()

    DisposableEffect(orchestrator) {
        orchestrator.onNotification = { notif ->
            val composeType = when (notif.type) {
                StorefrontNotificationType.ERROR -> Notification.Type.Error
                StorefrontNotificationType.WARNING -> Notification.Type.Warning
                StorefrontNotificationType.INFO -> Notification.Type.Info
            }
            trayState.sendNotification(
                Notification(
                    title = notif.title,
                    message = notif.message,
                    type = composeType,
                ),
            )
        }
        onDispose {
            orchestrator.onNotification = null
        }
    }

    val trayIcon = remember { ColorPainter(OmnixColors.Navy) }

    Tray(
        state = trayState,
        icon = trayIcon,
        tooltip = "Omnix BackOffice Service",
        onAction = { isWindowVisible = true },
        menu = {
            Item("Open Omnix BackOffice", onClick = { isWindowVisible = true })
            Separator()
            Item("Exit", onClick = {
                val snapshot = captureWindowBoundsSnapshot(windowState)
                runtime.appBackgroundScope.launch {
                    persistWindowBoundsSnapshot(repository, snapshot)
                }
                runtime.shutdownServices()
                exitApplication()
            })
        },
    )

    Window(
        visible = isWindowVisible,
        onCloseRequest = {
            val snapshot = captureWindowBoundsSnapshot(windowState)
            runtime.appBackgroundScope.launch {
                persistWindowBoundsSnapshot(repository, snapshot)
            }
            when (DaemonLifecyclePolicy.resolveWindowCloseAction(repository)) {
                WindowCloseAction.MINIMIZE_TO_TRAY -> {
                    isWindowVisible = false
                }
                WindowCloseAction.EXIT_APPLICATION -> {
                    runtime.shutdownServices()
                    exitApplication()
                }
            }
        },
        state = windowState,
        title = "Omnix BackOffice",
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(1080, 700)
        }
        App(
            dependencies = AppDependencies(
                repository = repository,
                warehouseGateway = runtime.warehouseGateway,
                apiClient = runtime.apiClient,
                orchestrator = orchestrator,
                documentPrinter = runtime.documentPrinter,
                autostartController = runtime.autostartManager,
                filePicker = runtime.filePicker,
                backupController = runtime.backupManager,
            ),
            isWindowVisible = isWindowVisible,
        )
    }
}

private data class InitialWindowBounds(
    val placement: WindowPlacement,
    val size: DpSize,
    val position: WindowPosition,
)

private fun resolveInitialWindowBounds(repository: BackofficeRepository): InitialWindowBounds {
    val maxBounds = try {
        GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn("DesktopMain", "Failed to query GraphicsEnvironment maximumWindowBounds: ${e.message ?: e::class.simpleName}", e)
        null
    }
    val screenW = maxBounds?.width ?: 1600
    val screenH = maxBounds?.height ?: 960

    // Default to ~90% of available desktop work area (up to 1600x980, at least 1280x820 if screen fits)
    val defaultWidth = (screenW * 0.90).toInt().coerceIn(minOf(1100, screenW), minOf(1680, screenW))
    val defaultHeight = (screenH * 0.90).toInt().coerceIn(minOf(740, screenH), minOf(1020, screenH))

    val savedW = repository.getSetting(BackofficeSettingKeys.WINDOW_WIDTH_DP)?.toFloatOrNull()?.toInt()
    val savedH = repository.getSetting(BackofficeSettingKeys.WINDOW_HEIGHT_DP)?.toFloatOrNull()?.toInt()
    val savedX = repository.getSetting(BackofficeSettingKeys.WINDOW_X_DP)?.toFloatOrNull()
    val savedY = repository.getSetting(BackofficeSettingKeys.WINDOW_Y_DP)?.toFloatOrNull()
    val savedPlacement = repository.getSetting(BackofficeSettingKeys.WINDOW_PLACEMENT)

    val width = (savedW ?: defaultWidth).coerceIn(minOf(1080, screenW), screenW)
    val height = (savedH ?: defaultHeight).coerceIn(minOf(700, screenH), screenH)

    val placement = if (savedPlacement.equals("Maximized", ignoreCase = true)) {
        WindowPlacement.Maximized
    } else {
        WindowPlacement.Floating
    }

    val position = if (
        savedX != null &&
        savedY != null &&
        savedX >= -20f &&
        savedY >= -20f &&
        savedX < (screenW - 100) &&
        savedY < (screenH - 100)
    ) {
        WindowPosition(savedX.dp, savedY.dp)
    } else {
        WindowPosition.Aligned(Alignment.Center)
    }

    return InitialWindowBounds(
        placement = placement,
        size = DpSize(width.dp, height.dp),
        position = position,
    )
}

private data class WindowBoundsSnapshot(
    val placement: WindowPlacement,
    val widthDp: Int?,
    val heightDp: Int?,
    val xDp: Int?,
    val yDp: Int?,
)

private fun captureWindowBoundsSnapshot(windowState: WindowState): WindowBoundsSnapshot {
    if (windowState.placement != WindowPlacement.Floating) {
        return WindowBoundsSnapshot(
            placement = windowState.placement,
            widthDp = null,
            heightDp = null,
            xDp = null,
            yDp = null,
        )
    }
    val w = windowState.size.width.value
    val h = windowState.size.height.value
    val validSize = w.isFinite() && h.isFinite() && w >= 600f && h >= 400f
    val pos = windowState.position
    val absPos = (pos as? WindowPosition.Absolute)?.takeIf { it.x.value.isFinite() && it.y.value.isFinite() }
    return WindowBoundsSnapshot(
        placement = windowState.placement,
        widthDp = if (validSize) w.toInt() else null,
        heightDp = if (validSize) h.toInt() else null,
        xDp = absPos?.x?.value?.toInt(),
        yDp = absPos?.y?.value?.toInt(),
    )
}

private fun persistWindowBoundsSnapshot(repository: BackofficeRepository, bounds: WindowBoundsSnapshot) {
    try {
        repository.transaction {
            repository.setSetting(BackofficeSettingKeys.WINDOW_PLACEMENT, bounds.placement.name)
            if (bounds.widthDp != null && bounds.heightDp != null) {
                repository.setSetting(BackofficeSettingKeys.WINDOW_WIDTH_DP, bounds.widthDp.toString())
                repository.setSetting(BackofficeSettingKeys.WINDOW_HEIGHT_DP, bounds.heightDp.toString())
            }
            if (bounds.xDp != null && bounds.yDp != null) {
                repository.setSetting(BackofficeSettingKeys.WINDOW_X_DP, bounds.xDp.toString())
                repository.setSetting(BackofficeSettingKeys.WINDOW_Y_DP, bounds.yDp.toString())
            }
        }
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn("DesktopMain", "Failed to persist window bounds snapshot: ${e.message ?: e::class.simpleName}", e)
    }
}

private fun notifyExistingDaemonInstance(): Boolean {
    return try {
        val url = URI("http://127.0.0.1:8090/api/v1/local/show-window").toURL()
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 1000
        connection.readTimeout = 1000
        val code = connection.responseCode
        connection.disconnect()
        code == 200
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn("DesktopMain", "Existing daemon wakeup check failed: ${e.message ?: e::class.simpleName}", e)
        false
    }
}

private fun resolveBackofficeDbFile(): File {
    val override = System.getProperty("backoffice.db.path")
    if (!override.isNullOrBlank()) {
        return File(override)
    }

    val userHome = System.getProperty("user.home") ?: ""
    val os = System.getProperty("os.name", "").lowercase()

    val dir = when {
        os.contains("win") -> {
            val appData = System.getenv("APPDATA") ?: "$userHome/AppData/Roaming"
            File(appData, "omnix-backoffice")
        }
        os.contains("mac") -> {
            File(userHome, "Library/Application Support/omnix-backoffice")
        }
        else -> {
            File(userHome, ".local/share/omnix-backoffice")
        }
    }
    return File(dir, "backoffice.db")
}
