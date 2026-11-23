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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackofficeServiceHostTest {

    @Test
    fun `BackofficeRuntimeConfig parses CLI args, env vars, and safe defaults`() {
        val cfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = arrayOf("--headless", "--api-port=9191", "--data-dir", "/var/lib/omnix"),
            env = mapOf(
                "OMNIX_API_HOST" to "0.0.0.0",
                "OMNIX_STOREFRONT_URL" to "https://shop.example.com",
                "OMNIX_STOREFRONT_TOKEN" to "tok_secret",
                "OMNIX_WAREHOUSE_DB_PATH" to "/data/warehouse",
            ),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertTrue(cfg.headless)
        assertFalse(cfg.minimized)
        assertEquals(File("/var/lib/omnix/backoffice.db"), cfg.dbFile)
        assertEquals("0.0.0.0", cfg.apiHost)
        assertEquals(9191, cfg.apiPort)
        assertEquals("https://shop.example.com", cfg.bootstrapStorefrontUrl)
        assertEquals("tok_secret", cfg.bootstrapStorefrontToken)
        assertEquals("/data/warehouse", cfg.bootstrapWarehouseDbPath)

        val defaultCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = arrayOf("--daemon"),
            env = emptyMap(),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertFalse(defaultCfg.headless)
        assertTrue(defaultCfg.minimized)
        assertEquals(BackofficeRuntimeConfig.DEFAULT_API_HOST, defaultCfg.apiHost)
        assertEquals(BackofficeRuntimeConfig.DEFAULT_API_PORT, defaultCfg.apiPort)
        assertEquals(File("/home/tester/.local/share/omnix-backoffice/backoffice.db"), defaultCfg.dbFile)
    }

    @Test
    fun `BackofficeServiceHost starts headlessly, seeds bootstrap settings, serves health, and shuts down cleanly`() {
        val tempDir = Files.createTempDirectory("omnix-service-host-test").toFile()
        val freePort = ServerSocket(0).use { it.localPort }
        try {
            val dbFile = File(tempDir, "backoffice.db")
            val host = BackofficeServiceHost.start(
                BackofficeRuntimeConfig(
                    dbFile = dbFile,
                    apiHost = "127.0.0.1",
                    apiPort = freePort,
                    headless = true,
                    bootstrapWarehouseDbPath = "/nas/omnix/coins.db",
                    bootstrapStorefrontUrl = "https://storefront.example.test",
                    bootstrapStorefrontToken = "omnix_sk_bootstrap_123",
                    enableStartupAutoBackup = false,
                    enableSyncLoop = false,
                    registerShutdownHook = false,
                ),
            )
            try {
                assertTrue(host.localServerStarted, "Expected local API server to start on port $freePort")
                assertEquals("/nas/omnix/coins.db", host.repository.getSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH))
                assertEquals("https://storefront.example.test", host.repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL))
                assertEquals("omnix_sk_bootstrap_123", host.repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN))

                val healthConn = URI("http://127.0.0.1:$freePort/api/v1/health").toURL().openConnection() as HttpURLConnection
                healthConn.requestMethod = "GET"
                healthConn.connectTimeout = 2000
                healthConn.readTimeout = 2000
                val code = healthConn.responseCode
                healthConn.disconnect()
                assertEquals(200, code)

                // awaitShutdown unblocks when close() is called
                val unblocked = CountDownLatch(1)
                val waiter = Thread {
                    host.awaitShutdown()
                    unblocked.countDown()
                }
                waiter.start()
                host.close()
                assertTrue(unblocked.await(3, TimeUnit.SECONDS), "awaitShutdown() must unblock on close()")
                assertTrue(host.isClosed)
                // Idempotent close
                host.close()
            } finally {
                host.close()
            }

            // Restart with different bootstrap values -> must NOT clobber existing persisted settings
            val restarted = BackofficeServiceHost.start(
                BackofficeRuntimeConfig(
                    dbFile = dbFile,
                    apiHost = "127.0.0.1",
                    apiPort = freePort,
                    headless = true,
                    bootstrapStorefrontUrl = "https://should-not-overwrite.example",
                    enableStartupAutoBackup = false,
                    enableSyncLoop = false,
                    registerShutdownHook = false,
                ),
            )
            try {
                assertEquals(
                    "https://storefront.example.test",
                    restarted.repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL),
                )
            } finally {
                restarted.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `runtime package has zero Compose or AWT dependencies`() {
        val coreSrcRoot = listOf(File("src"), File("backoffice-core/src"))
            .firstOrNull { it.exists() && it.isDirectory }
            ?: error("Could not locate backoffice-core/src directory from ${File("").absolutePath}")
        val runtimeDir = File(coreSrcRoot, "jvmMain/kotlin/org/edranor/omnix/backoffice/runtime")
        assertTrue(runtimeDir.exists() && runtimeDir.isDirectory)

        val forbidden = listOf("androidx.compose", "java.awt", "javax.swing")
        val offending = mutableListOf<String>()
        runtimeDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    if (forbidden.any { line.contains(it) }) {
                        offending += "${file.name}:${idx + 1}: ${line.trim()}"
                    }
                }
            }
        assertTrue(
            offending.isEmpty(),
            "Backoffice runtime host must stay Compose-free and AWT-free:\n${offending.joinToString("\n")}",
        )
    }

    @Test
    fun `closeResourcesSafely continues closing remaining resources when an earlier step throws`() {
        val executed = mutableListOf<String>()
        BackofficeServiceHost.closeResourcesSafely(
            listOf(
                "orchestrator" to { executed += "orchestrator" },
                "localServer" to {
                    executed += "localServer"
                    throw IllegalStateException("simulated stop failure")
                },
                "apiClient" to { executed += "apiClient" },
                "warehouseGateway" to { executed += "warehouseGateway" },
                "managedDb" to { executed += "managedDb" },
            ),
        )
        assertEquals(
            listOf("orchestrator", "localServer", "apiClient", "warehouseGateway", "managedDb"),
            executed,
        )
    }

    @Test
    fun `start with failOnApiPortConflict aborts before launching startup auto-backup or sync loop`() {
        val tempDir = Files.createTempDirectory("omnix-service-host-port-conflict").toFile()
        ServerSocket(0).use { occupiedSocket ->
            val occupiedPort = occupiedSocket.localPort
            try {
                val dbFile = File(tempDir, "backoffice.db")
                val ex = kotlin.test.assertFailsWith<IllegalStateException> {
                    BackofficeServiceHost.start(
                        BackofficeRuntimeConfig(
                            dbFile = dbFile,
                            apiHost = "127.0.0.1",
                            apiPort = occupiedPort,
                            headless = true,
                            enableStartupAutoBackup = true,
                            enableSyncLoop = true,
                            registerShutdownHook = false,
                            failOnApiPortConflict = true,
                        ),
                    )
                }
                assertTrue(ex.message.orEmpty().contains("$occupiedPort"))
                val backupsDir = File(tempDir, "backups")
                val createdBackups = backupsDir.listFiles().orEmpty().filter { it.isFile }
                assertTrue(createdBackups.isEmpty(), "Startup auto-backup must not run when API port bind fails")
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
