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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.edranor.omnix.backoffice.platform.AutostartManager
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DaemonLifecyclePolicy
import org.edranor.omnix.backoffice.platform.JvmPlatformFilePicker
import org.edranor.omnix.backoffice.platform.LinuxDesktopNotifier
import org.edranor.omnix.backoffice.platform.PdfOrderSlipPrinter
import org.edranor.omnix.backoffice.platform.WindowCloseAction
import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.ui.connect.BackofficeRemoteClientShell
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.warehouse.readLocalOmnixDesktopApiPort
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.SystemTray
import java.net.HttpURLConnection
import java.net.URI
import kotlin.system.exitProcess

private class DesktopUiAdapters(
    val documentPrinter: PdfOrderSlipPrinter = PdfOrderSlipPrinter(),
    val autostartManager: AutostartManager = AutostartManager(),
    val filePicker: JvmPlatformFilePicker = JvmPlatformFilePicker(),
)

fun main(args: Array<String>) {
    val config = BackofficeRuntimeConfig.fromArgsAndEnv(args)
    if (config.headless || GraphicsEnvironment.isHeadless()) {
        val host = try {
            BackofficeServiceHost.start(config.copy(headless = true, failOnApiPortConflict = true))
        } catch (e: IllegalStateException) {
            System.err.println(e.message)
            exitProcess(1)
        }
        host.awaitShutdown()
        return
    }
    if (config.openConnectScreen) {
        launchInteractiveRemoteConnectClient(
            initialUrl = config.remoteUrl.orEmpty(),
            initialToken = config.remoteToken.orEmpty(),
        )
        return
    }
    val remoteUrl = config.remoteUrl
    if (!remoteUrl.isNullOrBlank()) {
        launchRemoteDesktopClient(remoteUrl = remoteUrl, remoteToken = config.remoteToken.orEmpty())
        return
    }
    when (probeExistingDaemonInstance(config.apiHost, config.apiPort)) {
        ExistingDaemonProbe.GUI_FOCUSED -> {
            println("Omnix BackOffice daemon is already running. Signal sent to display window.")
            exitProcess(0)
        }
        ExistingDaemonProbe.HEADLESS_RUNNING -> {
            attachToLocalHeadlessDaemon(config)
            return
        }
        ExistingDaemonProbe.NOT_RUNNING -> Unit
    }
    val host = BackofficeServiceHost.start(config)
    val adapters = DesktopUiAdapters()
    application { DesktopApplicationShell(host = host, adapters = adapters, startMinimized = config.minimized) }
}

@Composable
private fun ApplicationScope.DesktopApplicationShell(
    host: BackofficeServiceHost,
    adapters: DesktopUiAdapters,
    startMinimized: Boolean,
) {
    val repository = host.repository
    val orchestrator = host.orchestrator
    val initialWindowBounds = remember(repository) { resolveInitialWindowBounds(repository) }
    val trayAvailable = remember {
        DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
            osName = System.getProperty("os.name", ""),
            systemTraySupported = SystemTray.isSupported(),
            env = System.getenv(),
        )
    }
    var isWindowVisible by remember { mutableStateOf(!startMinimized || !trayAvailable) }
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

    host.localServer.onShowWindowRequest = {
        isWindowVisible = true
    }

    val trayState = rememberTrayState()

    DisposableEffect(host.notificationDispatcher, trayAvailable) {
        host.notificationDispatcher.desktopHandler = { notif ->
            if (trayAvailable) {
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
            } else {
                LinuxDesktopNotifier.send(notif.title, notif.message, notif.type)
            }
        }
        onDispose {
            host.notificationDispatcher.desktopHandler = { notif ->
                LinuxDesktopNotifier.send(notif.title, notif.message, notif.type)
            }
        }
    }

    val appIcon = remember { loadAppIconPainter() }
    var hasNotifiedBackgroundHide by remember { mutableStateOf(false) }
    val quitApplication: () -> Unit = {
        val snapshot = captureWindowBoundsSnapshot(windowState)
        persistWindowBoundsSnapshot(repository, snapshot)
        host.close()
        exitApplication()
    }

    if (trayAvailable) {
        Tray(
            state = trayState,
            icon = appIcon,
            tooltip = "Omnix BackOffice Service",
            onAction = { isWindowVisible = true },
            menu = {
                Item("Open Omnix BackOffice", onClick = { isWindowVisible = true })
                Separator()
                Item("Exit", onClick = quitApplication)
            },
        )
    }

    Window(
        visible = isWindowVisible,
        icon = appIcon,
        onCloseRequest = {
            val snapshot = captureWindowBoundsSnapshot(windowState)
            when (
                DaemonLifecyclePolicy.resolveWindowCloseAction(
                    repository = repository,
                    trayAvailable = trayAvailable,
                    keepAliveInBackground = startMinimized,
                )
            ) {
                WindowCloseAction.MINIMIZE_TO_TRAY -> {
                    host.backgroundScope.launch {
                        persistWindowBoundsSnapshot(repository, snapshot)
                    }
                    isWindowVisible = false
                    if (!trayAvailable && !hasNotifiedBackgroundHide && repository.getBooleanSetting(BackofficeSettingKeys.NOTIFICATIONS_DESKTOP_ENABLED, true)) {
                        hasNotifiedBackgroundHide = true
                        LinuxDesktopNotifier.send(
                            title = "Omnix BackOffice",
                            message = "Still running in the background. Relaunch the app to reopen the window, or click Quit in the sidebar to stop.",
                            type = StorefrontNotificationType.INFO,
                        )
                    }
                }
                WindowCloseAction.EXIT_APPLICATION -> {
                    persistWindowBoundsSnapshot(repository, snapshot)
                    host.close()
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
                engine = host.engine,
                documentPrinter = adapters.documentPrinter,
                autostartController = adapters.autostartManager,
                filePicker = adapters.filePicker,
                backupController = host.backupManager,
                onQuitApplication = if (startMinimized || trayAvailable) quitApplication else null,
                capabilities = ClientCapabilities.desktopLocal(),
            ),
            isWindowVisible = isWindowVisible,
        )
    }
}

private fun launchInteractiveRemoteConnectClient(
    initialUrl: String,
    initialToken: String = "",
) {
    val adapters = DesktopUiAdapters()
    application {
        val windowState = rememberWindowState(
            placement = WindowPlacement.Floating,
            position = WindowPosition.Aligned(Alignment.Center),
            size = DpSize(1280.dp, 820.dp),
        )
        val appIcon = remember { loadAppIconPainter() }
        Window(
            icon = appIcon,
            onCloseRequest = { exitApplication() },
            state = windowState,
            title = "Omnix BackOffice (Connect to Remote Daemon)",
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(900, 680)
            }
            BackofficeRemoteClientShell(
                capabilities = ClientCapabilities.desktopRemote(),
                documentPrinter = adapters.documentPrinter,
                filePicker = adapters.filePicker,
                localOmnixDesktopPortProvider = ::readLocalOmnixDesktopApiPort,
                initialConnectUrl = initialUrl,
                initialConnectToken = initialToken,
            )
        }
    }
}

private fun attachToLocalHeadlessDaemon(config: BackofficeRuntimeConfig) {
    val connectHost = if (config.apiHost == "0.0.0.0" || config.apiHost == "::") "127.0.0.1" else config.apiHost
    val localDaemonUrl = "http://$connectHost:${config.apiPort}"
    val resolvedToken = config.remoteToken?.takeIf { it.isNotBlank() }
        ?: config.apiToken?.takeIf { it.isNotBlank() }
        ?: readLocalIpcTokenFromDb(config.dbFile).orEmpty()
    println("Detected headless Omnix BackOffice daemon at $localDaemonUrl. Attaching GUI in thin-client mode.")
    launchRemoteDesktopClient(remoteUrl = localDaemonUrl, remoteToken = resolvedToken, isLocalDaemon = true)
}

private fun launchRemoteDesktopClient(
    remoteUrl: String,
    remoteToken: String,
    isLocalDaemon: Boolean = false,
) {
    if (remoteToken.isBlank()) {
        val msg = "Starting in remote thin-client mode ($remoteUrl) without --remote-token / OMNIX_REMOTE_TOKEN; " +
            "authenticated daemon RPC calls will fail with HTTP 401."
        BackofficeLogger.warn("Main", msg)
        System.err.println("WARNING: $msg")
    }
    val displayUrl = try {
        val uri = URI(remoteUrl)
        if (uri.userInfo != null) {
            URI(uri.scheme, null, uri.host, uri.port, uri.path, null, null).toString()
        } else {
            remoteUrl
        }
    } catch (e: Exception) {
        BackofficeLogger.debug("Main", "Could not parse remoteUrl URI: ${e.message ?: e::class.simpleName}")
        remoteUrl
    }
    val capabilities = if (isLocalDaemon) {
        ClientCapabilities.desktopLocal()
    } else {
        ClientCapabilities.desktopRemote()
    }
    val remoteEngine = RemoteBackofficeEngine(
        baseUrl = remoteUrl,
        token = remoteToken,
        preferLocalOmnixDesktop = capabilities.supportsLocalOmnixDesktop,
        localOmnixDesktopPortProvider = ::readLocalOmnixDesktopApiPort,
    )
    val adapters = DesktopUiAdapters()
    application {
        val windowState = rememberWindowState(
            placement = WindowPlacement.Floating,
            position = WindowPosition.Aligned(Alignment.Center),
            size = DpSize(1280.dp, 820.dp),
        )
        DisposableEffect(remoteEngine) {
            onDispose {
                remoteEngine.close()
            }
        }
        val appIcon = remember { loadAppIconPainter() }
        Window(
            icon = appIcon,
            onCloseRequest = {
                remoteEngine.close()
                exitApplication()
            },
            state = windowState,
            title = if (isLocalDaemon) "Omnix BackOffice (Local Service)" else "Omnix BackOffice (Remote — $displayUrl)",
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(1080, 700)
            }
            App(
                dependencies = AppDependencies(
                    engine = remoteEngine,
                    documentPrinter = adapters.documentPrinter,
                    autostartController = if (capabilities.supportsDaemonHostAutostart) adapters.autostartManager else null,
                    filePicker = adapters.filePicker,
                    capabilities = capabilities,
                ),
                isWindowVisible = true,
            )
        }
    }
}

private fun loadAppIconPainter(): Painter {
    return try {
        val stream = DesktopUiAdapters::class.java.classLoader.getResourceAsStream("icons/omnix-backoffice.png")
        if (stream != null) {
            stream.use { input ->
                val buffered = javax.imageio.ImageIO.read(input)
                if (buffered != null) {
                    return BitmapPainter(buffered.toComposeImageBitmap())
                }
            }
        }
        ColorPainter(OmnixColors.Navy)
    } catch (e: Exception) {
        BackofficeLogger.warn("Main", "Failed to load desktop app icon: ${e.message ?: e::class.simpleName}", e)
        ColorPainter(OmnixColors.Navy)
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
        BackofficeLogger.warn("DesktopMain", "Failed to query GraphicsEnvironment maximumWindowBounds: ${e.message ?: e::class.simpleName}", e)
        null
    }
    val screenW = maxBounds?.width ?: 1600
    val screenH = maxBounds?.height ?: 960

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
        BackofficeLogger.warn("DesktopMain", "Failed to persist window bounds snapshot: ${e.message ?: e::class.simpleName}", e)
    }
}

private enum class ExistingDaemonProbe {
    NOT_RUNNING,
    GUI_FOCUSED,
    HEADLESS_RUNNING,
}

private fun probeExistingDaemonInstance(host: String, port: Int): ExistingDaemonProbe {
    val connectHost = if (host == "0.0.0.0" || host == "::") "127.0.0.1" else host
    return try {
        val url = URI("http://$connectHost:$port/api/v1/local/show-window").toURL()
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 1000
        connection.readTimeout = 1000
        val code = connection.responseCode
        val body = if (code == 200) {
            runCatching { connection.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
        } else {
            ""
        }
        connection.disconnect()
        when {
            code != 200 -> ExistingDaemonProbe.NOT_RUNNING
            body.contains("headless_no_window", ignoreCase = true) -> ExistingDaemonProbe.HEADLESS_RUNNING
            else -> ExistingDaemonProbe.GUI_FOCUSED
        }
    } catch (e: Exception) {
        BackofficeLogger.debug("DesktopMain", "Existing daemon probe did not find a running instance: ${e.message ?: e::class.simpleName}")
        ExistingDaemonProbe.NOT_RUNNING
    }
}

private fun readLocalIpcTokenFromDb(dbFile: java.io.File): String? {
    if (!dbFile.exists() || !dbFile.isFile) return null
    val managed = try {
        org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory.createManagedDatabase(dbFile)
    } catch (e: Exception) {
        BackofficeLogger.warn("DesktopMain", "Could not open ${dbFile.name} to read local IPC token: ${e.message ?: e::class.simpleName}", e)
        return null
    }
    return try {
        BackofficeRepository(managed.database)
            .getSetting(BackofficeSettingKeys.LOCAL_IPC_TOKEN)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        BackofficeLogger.warn("DesktopMain", "Could not read/decrypt local IPC token from ${dbFile.name}: ${e.message ?: e::class.simpleName}", e)
        null
    } finally {
        managed.close()
    }
}
