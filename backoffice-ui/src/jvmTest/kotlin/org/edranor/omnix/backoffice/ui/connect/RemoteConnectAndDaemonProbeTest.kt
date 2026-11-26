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

package org.edranor.omnix.backoffice.ui.connect

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.server.BackofficeLocalApiServer
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeDaemonPairingPayload
import org.edranor.omnix.backoffice.storefront.domain.BackofficePairingCodec
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.RemoteDaemonConnector
import org.edranor.omnix.backoffice.storefront.domain.RemoteDaemonProbeResult
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteConnectAndDaemonProbeTest {

    private class StubWarehouseGateway : WarehouseGateway {
        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = false
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = false
        override suspend fun markItemActive(inventoryItemId: String): Boolean = false
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = false
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = false
    }

    private fun allocateFreePort(): Int = ServerSocket(0).use { it.localPort }

    private fun startTestDaemonServer(): Pair<BackofficeLocalApiServer, BackofficeRepository> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        val repository = BackofficeRepository(BackofficeDatabase(driver))
        val warehouse = StubWarehouseGateway()
        val apiClient = StorefrontApiClient()
        val orchestrator = StorefrontSyncOrchestrator(apiClient, repository, warehouse)
        val engine = LocalBackofficeEngine(repository, warehouse, apiClient, orchestrator)
        val port = allocateFreePort()
        val server = BackofficeLocalApiServer(
            port = port,
            host = "127.0.0.1",
            repository = repository,
            warehouseGateway = warehouse,
            apiClient = apiClient,
            engine = engine,
        )
        server.start(wait = false)
        return server to repository
    }

    @Test
    fun `RemoteDaemonConnector probes live BackOffice daemon across active, paused, unauthorized, and invalid cases`() {
        runBlocking {
            val (server, repository) = startTestDaemonServer()
            try {
                val baseUrl = "http://127.0.0.1:${server.port}"
                val token = server.ensureLocalIpcToken()
                val connector = RemoteDaemonConnector()

                val ok = connector.probe(baseUrl, token, "Studio Host")
                val connected = assertIs<RemoteDaemonProbeResult.Connected>(ok)
                assertEquals(baseUrl, connected.baseUrl)
                assertEquals(token, connected.token)
                assertEquals("Studio Host", connected.name)
                assertFalse(connected.isDaemonPaused)

                // Paused daemon returns HTTP 503 on /api/v1/health but still allows authenticated RPC state
                repository.setSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, "true")
                val paused = assertIs<RemoteDaemonProbeResult.Connected>(connector.probe(baseUrl, token))
                assertTrue(paused.isDaemonPaused)

                // Wrong token returns AuthFailed (401)
                val authErr = connector.probe(baseUrl, "wrong-token")
                assertIs<RemoteDaemonProbeResult.AuthFailed>(authErr)

                // Invalid input does not hit network
                assertIs<RemoteDaemonProbeResult.InvalidInput>(connector.probe("ftp://127.0.0.1:8090", token))
                assertIs<RemoteDaemonProbeResult.InvalidInput>(connector.probe(baseUrl, "   "))

                // Closed port returns Unreachable
                val unusedPort = allocateFreePort()
                assertIs<RemoteDaemonProbeResult.Unreachable>(connector.probe("http://127.0.0.1:$unusedPort", token))

                // Non-loopback Host header against a 127.0.0.1-bound daemon returns HTTP 403 LoopbackOnly
                val spoofedHostClient = HttpClient {
                    defaultRequest {
                        header(HttpHeaders.Host, "192.168.1.50:${server.port}")
                    }
                }
                try {
                    val spoofedConnector = RemoteDaemonConnector(httpClient = spoofedHostClient)
                    val loopbackOnly = spoofedConnector.probe(baseUrl, token)
                    val forbidden = assertIs<RemoteDaemonProbeResult.LoopbackOnly>(loopbackOnly)
                    assertTrue(forbidden.message.contains("--api-host 0.0.0.0"))
                } finally {
                    spoofedHostClient.close()
                }
            } finally {
                server.stop()
            }
        }
    }

    @Test
    fun `RemoteConnectController cancels in-flight probe on input edit and prevents stale callback`() {
        runBlocking {
            // Open a silent TCP listener that accepts connections and stalls without replying
            val stallingSocket = ServerSocket(0)
            val stallingPort = stallingSocket.localPort
            val acceptThread = Thread {
                runCatching {
                    val client = stallingSocket.accept()
                    Thread.sleep(3_000L)
                    client.close()
                }
            }.apply { isDaemon = true; start() }

            val controller = RemoteConnectController(
                ioDispatcher = Dispatchers.IO,
                initialUrl = "http://127.0.0.1:$stallingPort",
                initialToken = "tok-old",
            )
            try {
                var staleCallbackInvoked = false
                controller.connect { staleCallbackInvoked = true }
                assertTrue(controller.uiState.value.isProbing)

                // User edits URL while the first probe is still stalled -> cancels probe & re-enables buttons immediately
                controller.updateDaemonUrl("http://192.168.1.99:8090")
                assertFalse(controller.uiState.value.isProbing)
                assertEquals(RemoteConnectProbeStatus.IDLE, controller.uiState.value.probeStatus)
                assertEquals("http://192.168.1.99:8090", controller.uiState.value.daemonUrl)

                delay(200L)
                assertFalse(staleCallbackInvoked)
                assertEquals("http://192.168.1.99:8090", controller.uiState.value.daemonUrl)
                assertEquals(RemoteConnectProbeStatus.IDLE, controller.uiState.value.probeStatus)
            } finally {
                controller.close()
                runCatching { stallingSocket.close() }
                acceptThread.interrupt()
            }
        }
    }

    @Test
    fun `RemoteConnectController imports pairing URI, tests connection, and connects to live daemon`() {
        runBlocking {
            val (server, _) = startTestDaemonServer()
            val controller = RemoteConnectController(ioDispatcher = Dispatchers.IO)
            try {
                val baseUrl = "http://127.0.0.1:${server.port}"
                val token = server.ensureLocalIpcToken()
                val pairingUri = BackofficePairingCodec.buildPairingUri(
                    baseUrl = baseUrl,
                    token = token,
                    name = "Studio Mac",
                )

                // Invalid pairing link reports ERROR
                val badParse = controller.applyPairingInput("not-a-valid-uri")
                assertTrue(badParse.isFailure)
                assertEquals(RemoteConnectProbeStatus.ERROR, controller.uiState.value.probeStatus)

                // Valid pairing URI populates fields and clears pairingInput
                val goodParse = controller.applyPairingInput(pairingUri)
                assertTrue(goodParse.isSuccess)
                assertEquals(baseUrl, controller.uiState.value.daemonUrl)
                assertEquals(token, controller.uiState.value.bearerToken)
                assertEquals("Studio Mac", controller.uiState.value.label)
                assertEquals("", controller.uiState.value.pairingInput)

                // Wrong token does not invoke onConnected
                controller.updateBearerToken("invalid-token")
                var established: BackofficeDaemonPairingPayload? = null
                controller.connect { established = it }
                withTimeout(5_000L) { controller.uiState.first { !it.isProbing } }
                assertNull(established)
                assertEquals(RemoteConnectProbeStatus.ERROR, controller.uiState.value.probeStatus)

                // Saved connection selection restores valid credentials and connects cleanly
                controller.selectSavedConnection(BackofficeDaemonPairingPayload(baseUrl, token, "Studio Mac"))
                controller.connect { established = it }
                withTimeout(5_000L) { controller.uiState.first { !it.isProbing } }
                assertEquals(BackofficeDaemonPairingPayload(baseUrl, token, "Studio Mac"), established)
                assertEquals(RemoteConnectProbeStatus.CONNECTED, controller.uiState.value.probeStatus)
                assertFalse(controller.uiState.value.isProbing)
            } finally {
                controller.close()
                server.stop()
            }
        }
    }

    @Test
    fun `BackofficeRuntimeConfig parses --connect CLI flag and OMNIX_CONNECT env var`() {
        val fromCli = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = arrayOf("--connect", "--remote-url=http://192.168.1.50:8090"),
            env = emptyMap(),
        )
        assertTrue(fromCli.openConnectScreen)
        assertEquals("http://192.168.1.50:8090", fromCli.remoteUrl)

        val fromEnv = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = emptyArray(),
            env = mapOf("OMNIX_CONNECT" to "true"),
        )
        assertTrue(fromEnv.openConnectScreen)

        val defaultCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = emptyArray(),
            env = emptyMap(),
        )
        assertFalse(defaultCfg.openConnectScreen)
    }
}
