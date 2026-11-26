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
}
