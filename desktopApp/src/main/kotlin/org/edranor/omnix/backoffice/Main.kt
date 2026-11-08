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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.platform.AutostartManager
import org.edranor.omnix.backoffice.platform.JvmPlatformFilePicker
import org.edranor.omnix.backoffice.platform.PdfOrderSlipPrinter
import org.edranor.omnix.backoffice.server.BackofficeLocalApiServer
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val isDaemon = args.contains("--daemon") || args.contains("--minimized")

    // 1. Single-Instance Check
    if (notifyExistingDaemonInstance()) {
        println("Omnix BackOffice daemon is already running. Signal sent to display window.")
        exitProcess(0)
    }

    // 2. Initialize Database & Repositories
    val dbFile = resolveBackofficeDbFile()
    val db = BackofficeDatabaseFactory.createDatabase(dbFile)
    val repository = BackofficeRepository(db)
    val warehouseGateway = SqliteWarehouseGateway(
        pathProvider = { repository.getSetting("warehouse_db_path") },
    )
    val apiClient = StorefrontApiClient()
    val documentPrinter = PdfOrderSlipPrinter()
    val autostartManager = AutostartManager()
    val filePicker = JvmPlatformFilePicker()

    // 3. Start Sync Orchestrator
    val orchestrator = StorefrontSyncOrchestrator(
        apiClient = apiClient,
        repository = repository,
        warehouseGateway = warehouseGateway,
    )
    val isDaemonPaused = repository.getSetting("sync_daemon_paused")?.toBooleanStrictOrNull() ?: false
    if (!isDaemonPaused) {
        val intervalSec = repository.getSetting("storefront_sync_interval")?.toIntOrNull() ?: 15
        orchestrator.startSyncLoop(
            baseUrlProvider = { repository.getSetting("storefront_url") },
            tokenProvider = { repository.getSetting("storefront_token") },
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
        storefrontBaseUrlProvider = { repository.getSetting("storefront_url") },
        storefrontTokenProvider = { repository.getSetting("storefront_token") },
    )
    localServer.start(wait = false)

    // 5. Compose Desktop Shell & Tray
    application {
        var isWindowVisible by remember { mutableStateOf(!isDaemon) }

        localServer.onShowWindowRequest = {
            isWindowVisible = true
        }

        val trayIcon = remember { ColorPainter(Color(0xFF041E49)) }

        Tray(
            icon = trayIcon,
            tooltip = "Omnix BackOffice Service",
            onAction = { isWindowVisible = true },
            menu = {
                Item("Open Omnix BackOffice", onClick = { isWindowVisible = true })
                Separator()
                Item("Exit", onClick = {
                    orchestrator.stopSyncLoop()
                    localServer.stop()
                    exitApplication()
                })
            },
        )

        if (isWindowVisible) {
            Window(
                onCloseRequest = {
                    // Minimize to tray on close
                    isWindowVisible = false
                },
                title = "Omnix BackOffice",
            ) {
                App(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                    orchestrator = orchestrator,
                    documentPrinter = documentPrinter,
                    autostartController = autostartManager,
                    filePicker = filePicker,
                )
            }
        }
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
    } catch (_: Exception) {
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
