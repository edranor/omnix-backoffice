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

package org.edranor.omnix.backoffice.server

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.runtime.BackofficeRuntimeConfig
import org.edranor.omnix.backoffice.runtime.BackofficeServiceHost
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.domain.LogSyncEventRequest
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RemoteBackofficeEngineIntegrationTest {

    @Test
    fun `BackofficeRuntimeConfig parses api-token, remote-url, and remote-token from args and env`() {
        val cfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = arrayOf("--api-token=srv_tok_1", "--remote-url=https://nas.local:8090", "--remote-token=cli_tok_2"),
            env = emptyMap(),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertEquals("srv_tok_1", cfg.apiToken)
        assertEquals("https://nas.local:8090", cfg.remoteUrl)
        assertEquals("cli_tok_2", cfg.remoteToken)

        val envCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
            args = emptyArray(),
            env = mapOf(
                "OMNIX_API_TOKEN" to "env_srv",
                "OMNIX_REMOTE_URL" to "http://10.0.0.5:8090",
                "OMNIX_REMOTE_TOKEN" to "env_cli",
            ),
            dbPathProperty = null,
            userHome = "/home/tester",
            osName = "Linux",
        )
        assertEquals("env_srv", envCfg.apiToken)
        assertEquals("http://10.0.0.5:8090", envCfg.remoteUrl)
        assertEquals("env_cli", envCfg.remoteToken)
    }

    @Test
    fun `RemoteBackofficeEngine enforces auth and round-trips core engine operations against live host`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-engine-test").toFile()
        val freePort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_test_token_987654321"
        val dbFile = File(tempDir, "backoffice.db")
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = dbFile,
                apiHost = "127.0.0.1",
                apiPort = freePort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$freePort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            // 1. Unauthorized requests to /api/v1/engine/state and /api/v1/engine/rpc must fail with 401
            val unauthState = URI("http://127.0.0.1:$freePort/api/v1/engine/state").toURL().openConnection() as HttpURLConnection
            unauthState.requestMethod = "GET"
            assertEquals(401, unauthState.responseCode)
            unauthState.disconnect()

            val unauthRpc = URI("http://127.0.0.1:$freePort/api/v1/engine/rpc").toURL().openConnection() as HttpURLConnection
            unauthRpc.requestMethod = "POST"
            unauthRpc.doOutput = true
            unauthRpc.setRequestProperty("Content-Type", "application/json")
            unauthRpc.outputStream.use { it.write("""{"method":"isDaemonPaused"}""".toByteArray()) }
            assertEquals(401, unauthRpc.responseCode)
            unauthRpc.disconnect()

            // 2. Settings single & batch CRUD
            remoteEngine.setSetting(BackofficeSettingKeys.STOREFRONT_NAME, "Remote Numismatics")
            assertEquals("Remote Numismatics", remoteEngine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME))

            remoteEngine.saveSettingsBatch(
                mapOf(
                    BackofficeSettingKeys.STOREFRONT_TAGLINE to "Curated Coins",
                    BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE to "15.50",
                ),
            )
            assertEquals("Curated Coins", remoteEngine.getSetting(BackofficeSettingKeys.STOREFRONT_TAGLINE))
            assertEquals(15.50, remoteEngine.getMinimumBundleValue(), 0.001)

            // 3. CMS config snapshot & binary CMS asset round-trip
            val cfgPayload = StorefrontConfigPayload(
                branding = StorefrontBranding(storeName = "Remote Numismatics", tagline = "Curated Coins"),
                aboutPage = StorefrontAboutPage(headline = "About Us", bodyMarkdown = "Hello remote world"),
                termsPage = StorefrontTermsPage(),
                contactPage = StorefrontContactPage(),
            )
            remoteEngine.saveStorefrontConfigSnapshot(cfgPayload)
            assertTrue(remoteEngine.hasStorefrontConfigSnapshot())
            assertEquals("Hello remote world", remoteEngine.getStorefrontConfigSnapshot()?.aboutPage?.bodyMarkdown)

            val assetBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            remoteEngine.saveCmsAsset("hash_remote_png_0123456789", "image/png", assetBytes)
            assertContentEquals(assetBytes, remoteEngine.getCmsAssetBytes("hash_remote_png_0123456789"))
            assertEquals(1L, remoteEngine.countCmsAssets())

            // 4. Customers, orders, reservations, sync events
            val customer = StorefrontCustomerDto(
                id = "cust_remote_1",
                email = "collector@example.test",
                name = "Ada Collector",
                status = "ACTIVE",
            )
            remoteEngine.upsertStorefrontCustomers(listOf(customer))
            assertEquals(1L, remoteEngine.countStorefrontCustomers())
            assertEquals("Ada Collector", remoteEngine.getAllStorefrontCustomers().single().fullName)

            val order = StorefrontOrderDto(
                id = "ord_remote_1",
                orderNumber = "ORD-2026-9001",
                customerId = "cust_remote_1",
                customerEmail = "collector@example.test",
                customerName = "Ada Collector",
                status = "PAID",
                subtotalAmount = 120.0,
                shippingOptionId = "std",
                shippingLabel = "Tracked",
                shippingAmount = 5.0,
                totalAmount = 125.0,
                currency = "GBP",
                paymentMethod = "STRIPE",
                createdAt = "2026-11-23T10:00:00Z",
                updatedAt = "2026-11-23T10:00:00Z",
            )
            remoteEngine.upsertStorefrontOrders(listOf(order))
            assertEquals(1L, remoteEngine.countStorefrontOrders())

            remoteEngine.saveReservation(
                SaveReservationParams(
                    reservationId = "res_remote_1",
                    inventoryItemId = "inv_remote_1",
                    storefrontListingId = "lst_remote_1",
                    sku = "COIN-90001",
                    itemTitle = "1902 Sovereign",
                    buyerName = "Ada Collector",
                    buyerEmail = "collector@example.test",
                    buyerPostalAddress = "1 High Street",
                    agreedPrice = 495.0,
                    reservedAt = "2026-11-23T10:00:00Z",
                    holdExpiresAt = "2026-11-30T10:00:00Z",
                ),
            )
            val savedRes = remoteEngine.getReservationForInventoryItem("inv_remote_1")
            assertNotNull(savedRes)
            assertEquals("COIN-90001", savedRes.sku)

            remoteEngine.logSyncEvent(
                LogSyncEventRequest(
                    eventId = "evt_remote_1",
                    timestamp = "2026-11-23T10:01:00Z",
                    eventType = "INFO",
                    inventoryItemId = "inv_remote_1",
                    channel = "DIRECT",
                    summary = "Remote RPC smoke test",
                ),
            )
            assertTrue(remoteEngine.getRecentSyncEvents(10).any { it.eventId == "evt_remote_1" })

            // 5. Backup encryption config & health
            val encCfg = BackupEncryptionConfig(
                publicKeyBase64 = "pub_b64",
                wrappedPrivateKeyBase64 = "priv_b64",
                kdfSaltBase64 = "salt_b64",
                keyFingerprint = "ABCD-1234",
            )
            remoteEngine.saveBackupEncryptionConfig(encCfg)
            assertEquals("ABCD-1234", remoteEngine.loadBackupEncryptionConfig()?.keyFingerprint)
            assertNotNull(remoteEngine.computeDetailedBackupHealth())
            assertFalse(remoteEngine.isDaemonPaused())

            // 6. Live state snapshot polling (including ETag / 304 Not Modified on unchanged state)
            assertTrue(remoteEngine.refreshLiveStateNow())
            assertEquals(host.engine.syncGeneration.value, remoteEngine.syncGeneration.value)
            assertTrue(remoteEngine.refreshLiveStateNow())
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine and BackofficeEngineRpcRoutes maintain 1-to-1 RPC method parity`() {
        val repoRoot = if (File("backoffice-core").isDirectory) File(".") else File("..").canonicalFile
        val clientFile = File(
            repoRoot,
            "backoffice-contract/src/commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/RemoteBackofficeEngine.kt",
        )
        val serverFile = File(
            repoRoot,
            "backoffice-core/src/jvmMain/kotlin/org/edranor/omnix/backoffice/server/BackofficeEngineRpcRoutes.kt",
        )
        assertTrue(clientFile.isFile, "Missing RemoteBackofficeEngine.kt at ${clientFile.absolutePath}")
        assertTrue(serverFile.isFile, "Missing BackofficeEngineRpcRoutes.kt at ${serverFile.absolutePath}")

        val clientRegex = Regex("""rpc(?:Raw|OrNull|Result|UnitResult)?(?:<[^>]+>)?\(\s*"([A-Za-z0-9_]+)"""")
        val serverRegex = Regex("""^\s*"([A-Za-z0-9_]+)"\s*->""", RegexOption.MULTILINE)

        val clientMethods = clientRegex.findAll(clientFile.readText()).map { it.groupValues[1] }.toSet()
        val serverMethods = serverRegex.findAll(serverFile.readText()).map { it.groupValues[1] }.toSet()

        assertTrue(clientMethods.size >= 100, "Expected at least 100 RPC client methods, found ${clientMethods.size}")
        assertEquals(emptySet(), clientMethods - serverMethods, "RPC methods called by client but missing on server")
        assertEquals(emptySet(), serverMethods - clientMethods, "RPC methods registered on server but unused by client")
    }

    @Test
    fun `engine RPC rejects JsonNull for required string params and engine state supports ETag 304 Not Modified`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-rpc-hardening-test-").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val apiToken = "hardening_token_xyz"
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = port,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        try {
            // 1. JsonNull for required string param must return an error, not literal "null"
            val rpcConn = (URI("http://127.0.0.1:$port/api/v1/engine/rpc").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiToken")
                setRequestProperty("Content-Type", "application/json")
            }
            rpcConn.outputStream.use { it.write("""{"method":"getSetting","params":{"key":null}}""".toByteArray()) }
            assertEquals(200, rpcConn.responseCode)
            val rpcBody = rpcConn.inputStream.bufferedReader().readText()
            assertTrue(rpcBody.contains("Missing required string param 'key'"), "Expected missing param error, got: $rpcBody")
            rpcConn.disconnect()

            // 2. GET /api/v1/engine/state returns ETag and responds 304 when If-None-Match matches
            val stateUrl = URI("http://127.0.0.1:$port/api/v1/engine/state").toURL()
            val firstConn = (stateUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $apiToken")
            }
            assertEquals(200, firstConn.responseCode)
            val etag = firstConn.getHeaderField("ETag")
            assertNotNull(etag, "Expected ETag header on /api/v1/engine/state")
            firstConn.disconnect()

            val secondConn = (stateUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $apiToken")
                setRequestProperty("If-None-Match", etag)
            }
            assertEquals(304, secondConn.responseCode)
            secondConn.disconnect()
        } finally {
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `non-loopback bind requires Bearer authentication for show-window endpoint`() {
        val tempDir = Files.createTempDirectory("omnix-nonloopback-auth-test-").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val apiToken = "lan_token_987654"
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "0.0.0.0",
                apiPort = port,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        try {
            val showUrl = URI("http://127.0.0.1:$port/api/v1/local/show-window").toURL()
            val unauth = (showUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
            }
            assertEquals(401, unauth.responseCode)
            unauth.disconnect()

            val authed = (showUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $apiToken")
            }
            assertEquals(200, authed.responseCode)
            authed.disconnect()
        } finally {
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `same-origin browser policy allows matching same-origin requests when enabled and blocks cross-origin`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-same-origin-test-").toFile()
        val port = ServerSocket(0).use { it.localPort }
        val apiToken = "browser_same_origin_tok"
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = port,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
                allowSameOriginBrowserRequests = true,
            ),
        )
        val client = io.ktor.client.HttpClient()
        try {
            val stateUrl = "http://127.0.0.1:$port/api/v1/engine/state"

            // 1. Same-origin + valid Bearer token -> 200 OK
            val sameOriginAuthed = client.get(stateUrl) {
                header(io.ktor.http.HttpHeaders.Authorization, "Bearer $apiToken")
                header(io.ktor.http.HttpHeaders.Origin, "http://127.0.0.1:$port")
                header("Sec-Fetch-Site", "same-origin")
            }
            assertEquals(200, sameOriginAuthed.status.value)

            // 2. Same-origin WITHOUT Bearer token -> 401 Unauthorized
            val sameOriginUnauthed = client.get(stateUrl) {
                header(io.ktor.http.HttpHeaders.Origin, "http://127.0.0.1:$port")
                header("Sec-Fetch-Site", "same-origin")
            }
            assertEquals(401, sameOriginUnauthed.status.value)

            // 3. Cross-origin Origin header -> 403 Forbidden (even with valid Bearer token)
            val crossOrigin = client.get(stateUrl) {
                header(io.ktor.http.HttpHeaders.Authorization, "Bearer $apiToken")
                header(io.ktor.http.HttpHeaders.Origin, "https://evil.example.com")
                header("Sec-Fetch-Site", "cross-site")
            }
            assertEquals(403, crossOrigin.status.value)

            // 4. Mismatched port Origin -> 403 Forbidden
            val wrongPort = client.get(stateUrl) {
                header(io.ktor.http.HttpHeaders.Authorization, "Bearer $apiToken")
                header(io.ktor.http.HttpHeaders.Origin, "http://127.0.0.1:${port + 1}")
                header("Sec-Fetch-Site", "same-origin")
            }
            assertEquals(403, wrongPort.status.value)

            // 5. Bare Sec-Fetch-Mode without affirmative same-origin signal -> 403 Forbidden
            val bareSecFetchMode = client.get(stateUrl) {
                header(io.ktor.http.HttpHeaders.Authorization, "Bearer $apiToken")
                header("Sec-Fetch-Mode", "cors")
            }
            assertEquals(403, bareSecFetchMode.status.value)

            // 6. Runtime config CLI/env parsing for --allow-browser-same-origin
            val cliCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
                args = arrayOf("--allow-browser-same-origin"),
                env = emptyMap(),
                dbPathProperty = null,
            )
            assertTrue(cliCfg.allowSameOriginBrowserRequests)
            val envCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
                args = emptyArray(),
                env = mapOf("OMNIX_ALLOW_BROWSER_SAME_ORIGIN" to "true"),
                dbPathProperty = null,
            )
            assertTrue(envCfg.allowSameOriginBrowserRequests)
            val defaultCfg = BackofficeRuntimeConfig.fromArgsAndEnv(
                args = emptyArray(),
                env = emptyMap(),
                dbPathProperty = null,
            )
            assertFalse(defaultCfg.allowSameOriginBrowserRequests)
        } finally {
            client.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine round-trips openItemInOmnix through daemon RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-open-item-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_open_item_token"
        val mockOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var capturedBody: String? = null
        mockOmnix.createContext("/api/open-item") { exchange ->
            capturedBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-77","title":"1887 Sovereign","message":"Opened"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            remoteEngine.setSetting(BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT, mockOmnix.address.port.toString())
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "coins::inv-77",
                referenceItemId = "ref-77",
                sku = "COIN-10077",
                edit = true,
            )
            assertTrue(result.isSuccess, "Expected RPC openItemInOmnix success, got ${result.exceptionOrNull()}")
            assertEquals("1887 Sovereign", result.getOrThrow().title)
            assertTrue(capturedBody.orEmpty().contains(""""inventoryItemId":"inv-77""""))
            assertTrue(capturedBody.orEmpty().contains(""""sku":"COIN-10077""""))
        } finally {
            remoteEngine.close()
            host.close()
            mockOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine with preferLocalOmnixDesktop calls local PC Omnix directly when daemon is on NAS`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-local-bridge-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_local_bridge_token"
        val mockLocalOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var localCapturedBody: String? = null
        mockLocalOmnix.createContext("/api/open-item") { exchange ->
            localCapturedBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-88","title":"1902 Crown","message":"Opened locally on PC"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockLocalOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
            localOmnixDesktopPortProvider = { mockLocalOmnix.address.port },
        )
        try {
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "coins::inv-88",
                referenceItemId = "ref-88",
                sku = "COIN-10088",
                edit = true,
            )
            assertTrue(result.isSuccess, "Expected local Omnix Desktop call to succeed, got ${result.exceptionOrNull()}")
            assertEquals("1902 Crown", result.getOrThrow().title)
            assertEquals("Opened locally on PC", result.getOrThrow().message)
            assertTrue(localCapturedBody.orEmpty().contains(""""inventoryItemId":"inv-88""""))
            assertTrue(localCapturedBody.orEmpty().contains(""""sku":"COIN-10088""""))
        } finally {
            remoteEngine.close()
            host.close()
            mockLocalOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine falls back to daemon RPC when local Omnix Desktop is unreachable`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-fallback-bridge-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_fallback_token"
        val mockDaemonOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var daemonOmnixHits = 0
        mockDaemonOmnix.createContext("/api/open-item") { exchange ->
            daemonOmnixHits++
            exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-99","title":"1889 Florin","message":"Opened via daemon"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockDaemonOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val offlineLocalHttpClient = HttpClient().apply {
            plugin(HttpSend).intercept { _ ->
                throw java.net.ConnectException("Simulated local Omnix Desktop not running")
            }
        }
        val offlineLocalOmnixClient = org.edranor.omnix.backoffice.warehouse.OmnixDesktopApiClient(
            injectedHttpClient = offlineLocalHttpClient,
            ownsHttpClient = true,
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
            localOmnixDesktopApiClient = offlineLocalOmnixClient,
        )
        try {
            remoteEngine.setSetting(BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT, mockDaemonOmnix.address.port.toString())
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "coins::inv-99",
                referenceItemId = null,
                sku = "COIN-10099",
                edit = true,
            )
            assertTrue(result.isSuccess, "Expected fallback to daemon RPC to succeed, got ${result.exceptionOrNull()}")
            assertEquals("1889 Florin", result.getOrThrow().title)
            assertEquals("Opened via daemon", result.getOrThrow().message)
            assertEquals(1, daemonOmnixHits)
        } finally {
            offlineLocalOmnixClient.close()
            remoteEngine.close()
            host.close()
            mockDaemonOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine does not mask local Omnix Desktop 404 with daemon fallback`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-local-404-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_404_token"
        val mockLocalOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        mockLocalOmnix.createContext("/api/open-item") { exchange ->
            exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":false,"error":"Item not found on local PC Omnix"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockLocalOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
            localOmnixDesktopPortProvider = { mockLocalOmnix.address.port },
        )
        try {
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "missing-item",
                referenceItemId = null,
                sku = null,
                edit = true,
            )
            assertTrue(result.isFailure, "Expected 404 failure from local Omnix Desktop")
            assertTrue(
                result.exceptionOrNull()?.message?.contains("Item not found on local PC Omnix") == true,
                "Expected local 404 message, got ${result.exceptionOrNull()?.message}",
            )
        } finally {
            remoteEngine.close()
            host.close()
            mockLocalOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine prioritizes local PC port over different daemon omnix_desktop_api_port setting`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-mixed-port-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val unusedDaemonConfiguredPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_mixed_port_token"
        val mockLocalOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var localHits = 0
        mockLocalOmnix.createContext("/api/open-item") { exchange ->
            localHits++
            exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-77","title":"1911 Sovereign","message":"Opened on PC port"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockLocalOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
            localOmnixDesktopPortProvider = { mockLocalOmnix.address.port },
        )
        try {
            // Daemon DB has a different port configured for another host; PC's local port must win.
            remoteEngine.setSetting(
                BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT,
                unusedDaemonConfiguredPort.toString(),
            )
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "inv-77",
                referenceItemId = null,
                sku = "COIN-10077",
                edit = true,
            )
            assertTrue(result.isSuccess, "Expected PC local port to win over daemon setting, got ${result.exceptionOrNull()}")
            assertEquals("1911 Sovereign", result.getOrThrow().title)
            assertEquals(1, localHits)
        } finally {
            remoteEngine.close()
            host.close()
            mockLocalOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine falls back to daemon configured port locally when local preference port is stale`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-stale-local-port-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val staleLocalPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_stale_port_token"
        val mockConfiguredOmnix = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        var configuredHits = 0
        mockConfiguredOmnix.createContext("/api/open-item") { exchange ->
            configuredHits++
            exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val resp = """{"success":true,"inventoryItemId":"inv-55","title":"1935 Rocking Horse Crown","message":"Opened on configured port"}"""
            val bytes = resp.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        mockConfiguredOmnix.start()

        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
            preferLocalOmnixDesktop = true,
            localOmnixDesktopPortProvider = { staleLocalPort },
        )
        try {
            remoteEngine.setSetting(
                BackofficeSettingKeys.OMNIX_DESKTOP_API_PORT,
                mockConfiguredOmnix.address.port.toString(),
            )
            val result = remoteEngine.openItemInOmnix(
                inventoryItemId = "inv-55",
                referenceItemId = null,
                sku = "COIN-10055",
                edit = true,
            )
            assertTrue(result.isSuccess, "Expected secondary configured port to succeed locally, got ${result.exceptionOrNull()}")
            assertEquals("1935 Rocking Horse Crown", result.getOrThrow().title)
            assertEquals(1, configuredHits)
        } finally {
            remoteEngine.close()
            host.close()
            mockConfiguredOmnix.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine round-trips PDF byte rendering and daemon host spooling over live RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-printing-rpc-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_print_rpc_token"
        val realRenderer = org.edranor.omnix.backoffice.platform.PdfOrderSlipPrinter()
        val spooledJobs = mutableListOf<Triple<String?, String, Int>>()
        var lastSpooledBytes: ByteArray? = null
        val hostPrinter = object : org.edranor.omnix.backoffice.platform.DocumentPrinter by realRenderer {
            override suspend fun getAvailablePrinters(): List<String> = listOf("Brother_QL_800", "HP_LaserJet_M404")
            override suspend fun spoolPdfBytes(pdfBytes: ByteArray, printerName: String?, jobName: String): Boolean {
                spooledJobs += Triple(printerName, jobName, pdfBytes.size)
                lastSpooledBytes = pdfBytes
                return true
            }
        }

        val host = BackofficeServiceHost.start(
            config = BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
            documentPrinter = hostPrinter,
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            assertEquals(listOf("Brother_QL_800", "HP_LaserJet_M404"), remoteEngine.getDaemonPrinters())

            val order = org.edranor.omnix.backoffice.storefront.domain.OrderSlipData(
                storeName = "RPC Coin House",
                reservationId = "res_rpc_01",
                date = "2026-11-26",
                sku = "RPC-SKU-1",
                specimenTitle = "1935 George V Crown",
                agreedPrice = 60.0,
                postageAmount = 3.5,
                currency = "GBP",
                buyerName = "Grace Hopper",
                buyerPostalAddress = "1 Compiler Way\nLondon\nEC1A 1BB",
                holdExpiresAt = "2026-12-05",
                orderRef = "ORD-RPC-01",
                invoiceNumber = "INV-RPC-01",
                lineItems = listOf(
                    org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem(
                        sku = "RPC-SKU-1",
                        title = "1935 George V Crown",
                        price = 60.0,
                        storageLocation = "Drawer B-4",
                    ),
                ),
            )

            val slipBytes = remoteEngine.renderOrderSlipPdfBytes(order).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(slipBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                assertTrue(org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("ORD-RPC-01"))
            }

            val labelBytes = remoteEngine.renderShippingLabelPdfBytes(order).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(labelBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                assertTrue(org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("Grace Hopper"))
            }

            val pickBytes = remoteEngine.renderPickingListPdfBytes(order).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(pickBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                assertTrue(org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("Drawer B-4"))
            }

            val batchPickBytes = remoteEngine.renderBatchPickingListPdfBytes(listOf(order)).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(batchPickBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
            }
            assertTrue(remoteEngine.renderBatchPickingListPdfBytes(emptyList()).isFailure)

            val invoiceBytes = remoteEngine.renderInvoicePdfBytes(order).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(invoiceBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                assertTrue(org.apache.pdfbox.text.PDFTextStripper().getText(doc).contains("INV-RPC-01"))
            }

            val recoveryBytes = remoteEngine.renderRecoverySheetPdfBytes(
                org.edranor.omnix.backoffice.platform.BackupRecoverySheetData(
                    storeName = "RPC Coin House",
                    storefrontUrl = "https://rpc.example.test",
                    keyFingerprint = "RPC-KEY-42",
                    createdDate = "2026-11-26",
                    recoveryPassphrase = "solar-lunar-stellar-comet",
                ),
            ).getOrThrow()
            org.apache.pdfbox.Loader.loadPDF(recoveryBytes).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val text = org.apache.pdfbox.text.PDFTextStripper().getText(doc)
                assertTrue(text.contains("RPC-KEY-42"))
                assertTrue(text.contains("solar-lunar-stellar-comet"))
            }

            val testPageBytes = remoteEngine.renderTestPagePdfBytes("Brother_QL_800", labelMode = true).getOrThrow()
            assertTrue(testPageBytes.isNotEmpty())

            val spooled = remoteEngine.printPdfOnDaemon(
                pdfBytes = labelBytes,
                printerName = "Brother_QL_800",
                jobName = "omnix_shipping_label_ORD-RPC-01",
            ).getOrThrow()
            assertTrue(spooled)
            assertEquals(1, spooledJobs.size)
            assertEquals("Brother_QL_800", spooledJobs.single().first)
            assertEquals("omnix_shipping_label_ORD-RPC-01", spooledJobs.single().second)
            assertContentEquals(labelBytes, lastSpooledBytes)

            assertTrue(remoteEngine.printPdfOnDaemon(ByteArray(0), "Brother_QL_800").isFailure)
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine round-trips daemon backup config, snapshots, and byte-based export validate restore over live RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-backup-rpc-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_backup_rpc_token"
        val host = BackofficeServiceHost.start(
            config = BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            // 1. Daemon backup config info & directory validation
            val info = remoteEngine.getDaemonBackupConfigInfo()
            assertTrue(info.isBackupManagerAvailable)
            assertTrue(info.databasePath.isNotBlank())
            assertTrue(info.autoBackupDirectoryPath.isNotBlank())

            val regularFile = File(tempDir, "not-a-dir.txt").apply { writeText("x") }
            assertTrue(remoteEngine.setDaemonAutoBackupDirectory(regularFile.absolutePath).isFailure)

            val customBackupDir = File(tempDir, "custom-backups")
            val updatedInfo = remoteEngine.setDaemonAutoBackupDirectory(customBackupDir.absolutePath).getOrThrow()
            assertEquals(customBackupDir.absolutePath, updatedInfo.autoBackupDirectoryPath)

            // 2. Seed initial setting, create daemon safety snapshot, list, validate, mutate, and restore daemon snapshot
            remoteEngine.setSetting("rpc_backup_marker", "v1_snapshot")
            val snap = remoteEngine.createSafetySnapshot("rpc-test").getOrThrow()
            assertTrue(snap.sizeBytes > 0L)
            assertTrue(remoteEngine.listDaemonBackups().any { it.fileName == snap.fileName })

            val snapValidation = remoteEngine.validateDaemonBackup(snap.path).getOrThrow()
            assertTrue(snapValidation.isValid)

            // Daemon backup RPCs must reject paths outside the daemon's configured backup directories
            val outsideFile = File(tempDir, "outside-copy.db").apply { writeBytes(File(snap.path).readBytes()) }
            val outsideValidation = remoteEngine.validateDaemonBackup(outsideFile.absolutePath)
            assertTrue(outsideValidation.isFailure, "Expected validateDaemonBackup to reject file outside backup directory")
            val traversalValidation = remoteEngine.validateDaemonBackup("${customBackupDir.absolutePath}/../outside-copy.db")
            assertTrue(traversalValidation.isFailure, "Expected validateDaemonBackup to reject .. traversal")
            val outsideRestore = remoteEngine.restoreFromDaemonBackup(outsideFile.absolutePath)
            assertTrue(outsideRestore.isFailure, "Expected restoreFromDaemonBackup to reject file outside backup directory")

            remoteEngine.setSetting("rpc_backup_marker", "v2_mutated")
            assertEquals("v2_mutated", remoteEngine.getSetting("rpc_backup_marker"))

            val snapRestore = remoteEngine.restoreFromDaemonBackup(snap.path).getOrThrow()
            assertTrue(snapRestore.isValid)
            assertEquals("v1_snapshot", remoteEngine.getSetting("rpc_backup_marker"))

            // 3. Configure backup encryption over RPC (must sync immediately to daemon backupController!)
            val passphrase = "correct-horse-battery-staple"
            val encCfg = org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig(
                passphrase = passphrase.toCharArray(),
                encryptLocalSnapshots = false,
                kdfIterations = 10_000,
            )
            remoteEngine.saveBackupEncryptionConfig(encCfg)

            // 4. Byte-based unencrypted (.db) and encrypted (.omnixbak) backup export over RPC
            remoteEngine.setSetting("rpc_backup_marker", "v3_encrypted_export")
            val exportedPlain = remoteEngine.exportBackupBytes(
                encrypt = false,
                includeWarehouseDatabases = false,
            ).getOrThrow()
            assertFalse(exportedPlain.info.isEncrypted)
            assertTrue(exportedPlain.info.fileName.endsWith(".db"))
            assertTrue(exportedPlain.bytes.isNotEmpty())
            val plainValidation = remoteEngine.validateBackupBytes("plain-backup.db", exportedPlain.bytes).getOrThrow()
            assertTrue(plainValidation.isValid)
            assertFalse(plainValidation.isEncrypted)

            val exported = remoteEngine.exportBackupBytes(
                encrypt = true,
                includeWarehouseDatabases = false,
            ).getOrThrow()
            assertTrue(exported.info.isEncrypted)
            assertTrue(exported.info.fileName.endsWith(".omnixbak"))
            assertTrue(exported.bytes.isNotEmpty())

            // 5. Byte-based validation (including edge cases: empty bytes and path traversal filename)
            assertTrue(remoteEngine.validateBackupBytes("empty.omnixbak", ByteArray(0)).isFailure)
            val byteValidation = remoteEngine.validateBackupBytes("../../client-copy.omnixbak", exported.bytes).getOrThrow()
            assertTrue(byteValidation.isValid)
            assertTrue(byteValidation.isEncrypted)
            assertTrue(byteValidation.requiresPassphrase)
            assertEquals(encCfg.keyFingerprint, byteValidation.keyFingerprint)

            // 6. Byte-based restore: empty bytes & wrong passphrase fail; correct passphrase restores DB!
            assertTrue(remoteEngine.restoreFromBackupBytes("empty.omnixbak", ByteArray(0), passphrase).isFailure)
            assertTrue(remoteEngine.restoreFromBackupBytes("client-copy.omnixbak", exported.bytes, "wrong-passphrase").isFailure)

            remoteEngine.setSetting("rpc_backup_marker", "v4_before_byte_restore")
            assertEquals("v4_before_byte_restore", remoteEngine.getSetting("rpc_backup_marker"))

            val byteRestore = remoteEngine.restoreFromBackupBytes(
                fileName = "client-copy.omnixbak",
                bytes = exported.bytes,
                passphrase = passphrase,
            ).getOrThrow()
            assertTrue(byteRestore.isValid)
            assertEquals("v3_encrypted_export", remoteEngine.getSetting("rpc_backup_marker"))
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine executes server-side Storefront Vault upload and restore over live RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-vault-rpc-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_vault_rpc_token"
        val storefrontToken = "sf_vault_test_token"

        var storedVaultBytes: ByteArray? = null
        var storedSha256: String? = null
        var storedFingerprint: String? = null

        val mockStorefront = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        mockStorefront.createContext("/api/v1/backup/vault") { ex ->
            when {
                ex.requestMethod == "PUT" && ex.requestURI.path == "/api/v1/backup/vault" -> {
                    val uploadedBytes = ex.requestBody.readBytes()
                    storedVaultBytes = uploadedBytes
                    storedSha256 = ex.requestHeaders.getFirst("X-Vault-Sha256")
                    storedFingerprint = ex.requestHeaders.getFirst("X-Vault-Key-Fingerprint")
                    val body = """{"status":"ok","snapshotId":"snap_1","sizeBytes":${uploadedBytes.size},"sha256":"${storedSha256.orEmpty()}","keyFingerprint":"${storedFingerprint.orEmpty()}"}"""
                    val out = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, out.size.toLong())
                    ex.responseBody.use { it.write(out) }
                }
                ex.requestMethod == "GET" && ex.requestURI.path == "/api/v1/backup/vault/status" -> {
                    val bytes = storedVaultBytes
                    val body = if (bytes != null) {
                        """{"available":true,"snapshotCount":1,"sizeBytes":${bytes.size},"sha256":"${storedSha256.orEmpty()}","keyFingerprint":"${storedFingerprint.orEmpty()}"}"""
                    } else {
                        """{"available":false,"snapshotCount":0,"sizeBytes":0}"""
                    }
                    val out = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, out.size.toLong())
                    ex.responseBody.use { it.write(out) }
                }
                ex.requestMethod == "GET" && ex.requestURI.path == "/api/v1/backup/vault/latest" -> {
                    val bytes = storedVaultBytes
                    if (bytes == null) {
                        ex.sendResponseHeaders(404, -1)
                    } else {
                        ex.responseHeaders.add("Content-Type", "application/octet-stream")
                        ex.sendResponseHeaders(200, bytes.size.toLong())
                        ex.responseBody.use { it.write(bytes) }
                    }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        mockStorefront.start()
        val mockStorefrontUrl = "http://127.0.0.1:${mockStorefront.address.port}"

        val host = BackofficeServiceHost.start(
            config = BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            // Uploading before encryption is configured must fail cleanly
            assertTrue(remoteEngine.uploadBackupToStorefrontVault(mockStorefrontUrl, storefrontToken).isFailure)
            assertTrue(remoteEngine.uploadBackupToStorefrontVault("", storefrontToken).isFailure)

            // Configure encryption and seed marker
            val passphrase = "vault-recovery-passphrase-2026"
            val encCfg = org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig(
                passphrase = passphrase.toCharArray(),
                encryptLocalSnapshots = false,
                kdfIterations = 10_000,
            )
            remoteEngine.saveBackupEncryptionConfig(encCfg)
            remoteEngine.setSetting("vault_roundtrip_marker", "before_disaster")

            // Server-side Vault upload over RPC
            val uploaded = remoteEngine.uploadBackupToStorefrontVault(mockStorefrontUrl, storefrontToken).getOrThrow()
            assertTrue(uploaded.sizeBytes > 0L)
            assertEquals(encCfg.keyFingerprint, uploaded.keyFingerprint)
            assertEquals(true, uploaded.remoteStatus?.available)
            assertEquals(1, uploaded.remoteStatus?.snapshotCount)
            assertTrue(storedVaultBytes?.isNotEmpty() == true)
            assertTrue((remoteEngine.getVaultLastUploadedEpochMs() ?: 0L) > 0L)

            // Mutate DB to simulate disaster/overwrite
            remoteEngine.setSetting("vault_roundtrip_marker", "corrupted_state")
            assertEquals("corrupted_state", remoteEngine.getSetting("vault_roundtrip_marker"))

            // Wrong passphrase fails cleanly
            assertTrue(remoteEngine.restoreFromStorefrontVault(mockStorefrontUrl, storefrontToken, "wrong-phrase").isFailure)

            // Server-side Vault restore over RPC
            val restored = remoteEngine.restoreFromStorefrontVault(mockStorefrontUrl, storefrontToken, passphrase).getOrThrow()
            assertTrue(restored.isValid)
            assertEquals("before_disaster", remoteEngine.getSetting("vault_roundtrip_marker"))
            assertEquals(mockStorefrontUrl, remoteEngine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_URL))
            assertEquals(storefrontToken, remoteEngine.getSetting(org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.STOREFRONT_TOKEN))
        } finally {
            remoteEngine.close()
            host.close()
            mockStorefront.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine exports Open Shop Data as a ZIP byte payload over live RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-shop-export-rpc-test").toFile()
        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_export_rpc_token"
        val host = BackofficeServiceHost.start(
            config = BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            remoteEngine.upsertStorefrontCustomers(
                listOf(
                    StorefrontCustomerDto(
                        id = "cust_rpc_1",
                        email = "ada@example.test",
                        name = "Ada Lovelace",
                    ),
                ),
            )
            val exported = remoteEngine.exportShopDataZipBytes(includeImages = false).getOrThrow()
            assertTrue(exported.fileName.endsWith(".zip"), "Expected .zip fileName, got ${exported.fileName}")
            assertTrue(exported.zipBytes.isNotEmpty())
            assertEquals(1, exported.customerCount)

            val zipEntries = mutableSetOf<String>()
            java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(exported.zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    zipEntries += entry.name
                    entry = zis.nextEntry
                }
            }
            assertTrue(zipEntries.any { it.endsWith("ocf_shop_export.json") }, "Expected ocf_shop_export.json in $zipEntries")
            assertTrue(zipEntries.any { it.endsWith("customers.csv") }, "Expected customers.csv in $zipEntries")
            assertTrue(zipEntries.any { it.endsWith("products.csv") }, "Expected products.csv in $zipEntries")
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine round-trips full-suite backup bytes with real warehouse SQLite database and dual restore over live RPC`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-full-suite-rpc-test").toFile()
        val warehouseDir = File(tempDir, "warehouse").apply { mkdirs() }
        val warehouseDbFile = File(warehouseDir, "collection_main.db")
        java.sql.DriverManager.getConnection("jdbc:sqlite:${warehouseDbFile.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE items (id TEXT PRIMARY KEY, title TEXT NOT NULL)")
                stmt.execute("INSERT INTO items (id, title) VALUES ('item-1', '1911 Gold Sovereign Original')")
            }
        }

        val daemonPort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_full_suite_rpc_token"
        val host = BackofficeServiceHost.start(
            config = BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = daemonPort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$daemonPort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            remoteEngine.setSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH, warehouseDir.absolutePath)
            remoteEngine.setWarehouseDatabasePath(warehouseDir.absolutePath)
            remoteEngine.setSetting("suite_marker", "original_suite_state")

            val passphrase = "full-suite-rpc-passphrase"
            val encCfg = org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig(
                passphrase = passphrase.toCharArray(),
                encryptLocalSnapshots = false,
                kdfIterations = 10_000,
            )
            remoteEngine.saveBackupEncryptionConfig(encCfg)

            // 1. Plain full-suite ZIP export & validation over RPC
            val plainSuite = remoteEngine.exportBackupBytes(
                encrypt = false,
                includeWarehouseDatabases = true,
            ).getOrThrow()
            assertFalse(plainSuite.info.isEncrypted)
            assertTrue(plainSuite.info.fileName.endsWith(".zip"))
            assertEquals("FULL_SUITE", plainSuite.info.bundleType)
            val plainSuiteVal = remoteEngine.validateBackupBytes(plainSuite.info.fileName, plainSuite.bytes).getOrThrow()
            assertTrue(plainSuiteVal.isValid)
            assertEquals("FULL_SUITE", plainSuiteVal.bundleType)
            assertTrue(plainSuiteVal.warehouseDbNames.contains("collection_main.db"))

            // 2. Encrypted full-suite .omnixbak export & validation over RPC
            val encryptedSuite = remoteEngine.exportBackupBytes(
                encrypt = true,
                includeWarehouseDatabases = true,
            ).getOrThrow()
            assertTrue(encryptedSuite.info.isEncrypted)
            assertTrue(encryptedSuite.info.fileName.endsWith(".omnixbak"))
            assertEquals("FULL_SUITE", encryptedSuite.info.bundleType)
            val encSuiteVal = remoteEngine.validateBackupBytes(encryptedSuite.info.fileName, encryptedSuite.bytes).getOrThrow()
            assertTrue(encSuiteVal.isValid)
            assertTrue(encSuiteVal.isEncrypted)
            assertEquals("FULL_SUITE", encSuiteVal.bundleType)
            assertTrue(encSuiteVal.warehouseDbNames.contains("collection_main.db"))

            // 3. Mutate BOTH backoffice.db and warehouse collection_main.db
            remoteEngine.setSetting("suite_marker", "mutated_suite_state")
            java.sql.DriverManager.getConnection("jdbc:sqlite:${warehouseDbFile.absolutePath}").use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.execute("UPDATE items SET title = 'Corrupted Title' WHERE id = 'item-1'")
                }
            }

            // 4. Dual restore via restoreFromBackupBytes over live RPC
            val restoreRes = remoteEngine.restoreFromBackupBytes(
                fileName = encryptedSuite.info.fileName,
                bytes = encryptedSuite.bytes,
                passphrase = passphrase,
                restoreWarehouseDatabases = true,
                warehouseRestoreTargetDir = warehouseDir.absolutePath,
            ).getOrThrow()
            assertTrue(restoreRes.isValid)
            assertEquals("FULL_SUITE", restoreRes.bundleType)
            assertTrue(restoreRes.restoredWarehouseFiles.isNotEmpty(), "Expected restored warehouse DB files")
            assertEquals("original_suite_state", remoteEngine.getSetting("suite_marker"))

            val restoredTitle = java.sql.DriverManager.getConnection("jdbc:sqlite:${warehouseDbFile.absolutePath}").use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.executeQuery("SELECT title FROM items WHERE id = 'item-1'").use { rs ->
                        if (rs.next()) rs.getString(1) else null
                    }
                }
            }
            assertEquals("1911 Gold Sovereign Original", restoredTitle)
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `RemoteBackofficeEngine routes BackofficePluginPort RPC methods end-to-end`() = runTest {
        val tempDir = Files.createTempDirectory("omnix-remote-plugin-rpc-test").toFile()
        val freePort = ServerSocket(0).use { it.localPort }
        val apiToken = "omnix_daemon_plugin_rpc_token_123456"
        val host = BackofficeServiceHost.start(
            BackofficeRuntimeConfig(
                dbFile = File(tempDir, "backoffice.db"),
                apiHost = "127.0.0.1",
                apiPort = freePort,
                apiToken = apiToken,
                headless = true,
                enableStartupAutoBackup = false,
                enableSyncLoop = false,
                registerShutdownHook = false,
                failOnApiPortConflict = true,
            ),
        )
        val remoteEngine = RemoteBackofficeEngine(
            baseUrl = "http://127.0.0.1:$freePort",
            token = apiToken,
            startStatePolling = false,
        )
        try {
            val plugins = remoteEngine.getBackofficePlugins()
            assertEquals(3, plugins.size)
            val ids = plugins.map { it.id }.toSet()
            assertTrue(org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV in ids)
            assertTrue(org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_HTML in ids)
            assertTrue("report:sample-margin-vat-py" in ids)

            val saved = remoteEngine.saveBackofficePluginConfig(
                org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate(
                    pluginId = org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                    isEnabled = true,
                    config = kotlinx.serialization.json.buildJsonObject {
                        put("delimiter", kotlinx.serialization.json.JsonPrimitive(";"))
                        put("includeBom", kotlinx.serialization.json.JsonPrimitive(true))
                    },
                ),
            ).getOrThrow()
            assertTrue(saved.isEnabled)

            val execRes = remoteEngine.executeBackofficePlugin(
                org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest(
                    pluginId = org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                    hook = org.edranor.omnix.backoffice.plugins.BackofficePluginHook.REPORT_EXPORTER,
                    parameters = mapOf(
                        "templateSlug" to kotlinx.serialization.json.JsonPrimitive("collector_sales_profit"),
                        "dateSlug" to kotlinx.serialization.json.JsonPrimitive("2026-11-28"),
                        "columns" to kotlinx.serialization.json.JsonArray(
                            listOf(
                                kotlinx.serialization.json.JsonPrimitive("SKU"),
                                kotlinx.serialization.json.JsonPrimitive("SALE_PRICE"),
                            ),
                        ),
                        "lineItems" to kotlinx.serialization.json.buildJsonArray {
                            add(
                                kotlinx.serialization.json.buildJsonObject {
                                    put("sku", kotlinx.serialization.json.JsonPrimitive("COIN-10001"))
                                    put("salePrice", kotlinx.serialization.json.JsonPrimitive(42.5))
                                },
                            )
                        },
                    ),
                ),
            ).getOrThrow()
            assertTrue(execRes.success)
            assertEquals("omnix_sales_report_collector_sales_profit_2026-11-28.csv", execRes.suggestedFileName)
            assertTrue(execRes.outputContentText?.startsWith("\uFEFFSKU;Sale Price") == true)
            assertTrue(execRes.outputContentText?.contains("COIN-10001;42.50") == true)

            // Enable and execute bundled Python LOCAL_PLUGIN over live HTTP RPC
            remoteEngine.saveBackofficePluginConfig(
                org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate(
                    pluginId = "report:sample-margin-vat-py",
                    isEnabled = true,
                    config = kotlinx.serialization.json.buildJsonObject {
                        put("vatRatePercent", kotlinx.serialization.json.JsonPrimitive(20.0))
                    },
                ),
            ).getOrThrow()
            val pyExecRes = remoteEngine.executeBackofficePlugin(
                org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest(
                    pluginId = "report:sample-margin-vat-py",
                    hook = org.edranor.omnix.backoffice.plugins.BackofficePluginHook.REPORT_EXPORTER,
                    parameters = mapOf(
                        "currency" to kotlinx.serialization.json.JsonPrimitive("GBP"),
                        "dateSlug" to kotlinx.serialization.json.JsonPrimitive("2026-11-28"),
                        "lineItems" to kotlinx.serialization.json.buildJsonArray {
                            add(
                                kotlinx.serialization.json.buildJsonObject {
                                    put("date", kotlinx.serialization.json.JsonPrimitive("2026-11-25"))
                                    put("orderNumber", kotlinx.serialization.json.JsonPrimitive("ORD-77"))
                                    put("sku", kotlinx.serialization.json.JsonPrimitive("COIN-77"))
                                    put("itemTitle", kotlinx.serialization.json.JsonPrimitive("1902 Sovereign"))
                                    put("purchaseCost", kotlinx.serialization.json.JsonPrimitive(200.0))
                                    put("salePrice", kotlinx.serialization.json.JsonPrimitive(320.0))
                                },
                            )
                        },
                    ),
                ),
            ).getOrThrow()
            assertTrue(pyExecRes.success)
            assertEquals("omnix_margin_vat_gbp_2026-11-28.csv", pyExecRes.suggestedFileName)
            assertTrue(pyExecRes.outputContentText?.contains("200.00,320.00,120.00,20.00") == true)

            val regRes = remoteEngine.registerCustomBackofficePlugin(
                org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor(
                    id = "custom:remote-hook",
                    name = "Remote Custom Hook",
                    hook = org.edranor.omnix.backoffice.plugins.BackofficePluginHook.ON_SYNC_COMPLETED,
                    executable = "python3",
                    arguments = "{plugin_dir}/hook.py",
                ),
            ).getOrThrow()
            assertEquals("custom:remote-hook", regRes.id)
            assertTrue(remoteEngine.getBackofficePlugins().any { it.id == "custom:remote-hook" })

            remoteEngine.removeCustomBackofficePlugin("custom:remote-hook").getOrThrow()
            assertFalse(remoteEngine.getBackofficePlugins().any { it.id == "custom:remote-hook" })
        } finally {
            remoteEngine.close()
            host.close()
            tempDir.deleteRecursively()
        }
    }
}
