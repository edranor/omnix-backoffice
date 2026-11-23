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

package org.edranor.omnix.backoffice.daemon

import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import java.io.File
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HeadlessDaemonBootstrapTest {

    @Test
    fun `backoffice-daemon classpath excludes Compose runtime`() {
        assertFailsWith<ClassNotFoundException> {
            Class.forName("androidx.compose.runtime.Composable")
        }
    }

    @Test
    fun `backoffice-daemon boots and shuts down cleanly in headless mode`() {
        val tempDir = kotlin.io.path.createTempDirectory("omnix-daemon-test-").toFile()
        val dbFile = File(tempDir, "backoffice.db")
        val port = ServerSocket(0).use { it.localPort }
        try {
            val config = BackofficeRuntimeConfig(
                dbFile = dbFile,
                apiHost = "127.0.0.1",
                apiPort = port,
                headless = true,
                enableSyncLoop = false,
                enableStartupAutoBackup = false,
                registerShutdownHook = false,
            )
            val host = BackofficeServiceHost.start(config)
            try {
                assertTrue(host.localServerStarted)
                assertTrue(dbFile.exists())
            } finally {
                host.close()
            }
            assertTrue(host.isClosed)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `startHeadlessHostOrFail fails fast when API port is already occupied`() {
        val tempDir = kotlin.io.path.createTempDirectory("omnix-daemon-port-conflict-").toFile()
        val dbFile = File(tempDir, "backoffice.db")
        ServerSocket(0).use { occupiedSocket ->
            val occupiedPort = occupiedSocket.localPort
            try {
                val config = BackofficeRuntimeConfig(
                    dbFile = dbFile,
                    apiHost = "127.0.0.1",
                    apiPort = occupiedPort,
                    headless = true,
                    enableSyncLoop = false,
                    enableStartupAutoBackup = false,
                    registerShutdownHook = false,
                )
                val ex = assertFailsWith<IllegalStateException> {
                    startHeadlessHostOrFail(config)
                }
                assertTrue(ex.message.orEmpty().contains("$occupiedPort"))
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
