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

package org.edranor.omnix.backoffice.ui.settings

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.DaemonLifecyclePolicy
import org.edranor.omnix.backoffice.platform.SqliteDatabaseBackupManager
import org.edranor.omnix.backoffice.platform.WindowCloseAction
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: HttpServer
    private var port: Int = 0
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeWarehouseGateway
    private lateinit var fakeAutostart: FakeAutostartController
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var viewModel: SettingsViewModel
    private var serverAdminKey = "test-token"
    private var serverPulseKey = "pulse-initial-token"
    private var serverAdminKeySource = "env"
    private var serverPulseKeySource = "database"
    private val keyRotationTargets = mutableListOf<String>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        fakeWarehouse = FakeWarehouseGateway()
        fakeAutostart = FakeAutostartController()

        // Seed warehouse item
        fakeWarehouse.items["item_coin_1"] = WarehouseItemSummary(
            inventoryItemId = "item_coin_1",
            title = "1887 Double Florin",
            askingPrice = 120.0,
            sku = "COIN-10001",
        )
        fakeWarehouse.items["item_coin_2"] = WarehouseItemSummary(
            inventoryItemId = "item_coin_2",
            title = "1902 Edward VII Crown",
            askingPrice = 250.0,
            sku = "COIN-10002",
        )

        // Built-in test HTTP server
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port

        server.createContext("/api/v1/health") { exchange ->
            val resp = """{"status":"ok","timestamp":"2026-11-04T12:00:00Z","version":"1.0.0"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/adapters/capabilities") { exchange ->
            val resp = """[
                {"adapterId":"direct","displayName":"Direct Storefront","isConfigured":true},
                {"adapterId":"ebay","displayName":"eBay Sandbox","isConfigured":true}
            ]""".trimIndent()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/adapters/ebay/config") { exchange ->
            val reqBytes = exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = if (exchange.requestMethod == "PUT" && reqBytes.isNotEmpty()) {
                String(reqBytes)
            } else {
                """{"enabled":true,"environment":"SANDBOX","marketplaceId":"EBAY_GB","clientId":"sbx-app-id","merchantLocationKey":"DEFAULT_UK"}"""
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/adapters/ebay/verify") { exchange ->
            exchange.requestBody.readBytes()
            val resp = """{"ok":true,"environment":"SANDBOX","marketplaceId":"EBAY_GB","sellerUsername":"testuser_uk","message":"Sandbox token verified"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/storefront") { exchange ->
            val reqBytes = exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = if (exchange.requestMethod == "PUT" && reqBytes.isNotEmpty()) {
                String(reqBytes)
            } else {
                """{"storeName":"Sample Coin Shop","tagline":"Affordable Coins and More","currency":"GBP"}"""
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }

        server.createContext("/api/v1/auth/keys") { exchange ->
            val reqBytes = exchange.requestBody.readBytes()
            val authHeader = exchange.requestHeaders.getFirst("Authorization") ?: ""
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (authHeader != "Bearer $serverAdminKey") {
                val errResp = """{"error":"Unauthorized","message":"Invalid Bearer API token"}"""
                exchange.sendResponseHeaders(401, errResp.toByteArray().size.toLong())
                exchange.responseBody.write(errResp.toByteArray())
                exchange.close()
                return@createContext
            }

            if (exchange.requestMethod == "GET") {
                val resp = """{"pulseApiKey":"$serverPulseKey","pulseKeySource":"$serverPulseKeySource","storefrontKeySource":"$serverAdminKeySource"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else if (exchange.requestMethod == "POST") {
                val bodyStr = String(reqBytes)
                val targetMatch = Regex(""""target"\s*:\s*"([^"]+)"""").find(bodyStr)
                val newKeyMatch = Regex(""""newKey"\s*:\s*"([^"]+)"""").find(bodyStr)
                val target = targetMatch?.groupValues?.get(1) ?: ""
                val requestedKey = newKeyMatch?.groupValues?.get(1)
                keyRotationTargets.add(target)

                val resp = when (target) {
                    "storefront" -> {
                        val nextKey = requestedKey ?: "omnix_sk_generated_test_key_0123456789abcdef0123456789abcdef"
                        serverAdminKey = nextKey
                        serverAdminKeySource = "database"
                        """{"rotated":"storefront","storefrontApiKey":"$nextKey","storefrontKeySource":"database","timestamp":"2026-11-14T08:00:00Z"}"""
                    }
                    "pulse" -> {
                        val nextKey = requestedKey ?: "omnix_pk_generated_test_key_0123456789abcdef0123456789abcdef"
                        serverPulseKey = nextKey
                        serverPulseKeySource = "database"
                        """{"rotated":"pulse","pulseApiKey":"$nextKey","pulseKeySource":"database","timestamp":"2026-11-14T08:00:00Z"}"""
                    }
                    else -> {
                        val badResp = """{"error":"Bad Request","message":"Invalid rotation target"}"""
                        exchange.sendResponseHeaders(400, badResp.toByteArray().size.toLong())
                        exchange.responseBody.write(badResp.toByteArray())
                        exchange.close()
                        return@createContext
                    }
                }
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else {
                val err = """{"error":"Method Not Allowed"}"""
                exchange.sendResponseHeaders(405, err.toByteArray().size.toLong())
                exchange.responseBody.write(err.toByteArray())
            }
            exchange.close()
        }

        server.createContext("/api/v1/listings") { exchange ->
            exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (exchange.requestMethod == "GET") {
                val resp = """{
                    "listings": [
                        {
                            "storefrontListingId": "store_1",
                            "inventoryItemId": "item_coin_1",
                            "sku": "COIN-10001",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 99.0, "currency": "GBP"},
                            "status": "ACTIVE",
                            "item": {"title": "1887 Double Florin", "sku": "COIN-10001"}
                        },
                        {
                            "storefrontListingId": "store_2",
                            "inventoryItemId": "item_coin_2",
                            "sku": "COIN-10002",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 250.0, "currency": "GBP"},
                            "status": "RESERVED",
                            "item": {"title": "1902 Edward VII Crown", "sku": "COIN-10002"}
                        },
                        {
                            "storefrontListingId": "store_orphan",
                            "inventoryItemId": "item_deleted_3",
                            "sku": "COIN-99999",
                            "targetChannel": "DIRECT",
                            "pricing": {"askingPrice": 50.0, "currency": "GBP"},
                            "status": "ACTIVE",
                            "item": {"title": "Ghost Penny", "sku": "COIN-99999"}
                        }
                    ]
                }""".trimIndent()
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else if (exchange.requestMethod == "DELETE") {
                val resp = """{"clearedCount":3,"status":"PURGED","timestamp":"2026-11-05T12:00:00Z"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            } else {
                val resp = """{"storefrontListingId":"store_1","inventoryItemId":"item_coin_1","status":"ACTIVE","targetChannel":"DIRECT"}"""
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            }
            exchange.close()
        }
        server.start()

        repository.setSetting("storefront_url", "http://127.0.0.1:$port")
        repository.setSetting("storefront_token", "test-token")

        apiClient = StorefrontApiClient()
        viewModel = SettingsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            orchestrator = null,
            autostartController = fakeAutostart,
            scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
        apiClient.close()
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testSaveConnectivitySettings() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.saveConnectivitySettings(
            url = "https://numismatics.store",
            token = "secret-token-xyz",
            intervalSeconds = 60,
            dbPath = "/var/omnix/warehouse.db",
        )
        advanceUntilIdle()

        assertEquals("https://numismatics.store", repository.getSetting("storefront_url"))
        assertEquals("secret-token-xyz", repository.getSetting("storefront_token"))
        assertEquals("60", repository.getSetting("storefront_sync_interval"))
        assertEquals("/var/omnix/warehouse.db", repository.getSetting("warehouse_db_path"))
    }

    @Test
    fun testAutostartToggle() = runTest(testDispatcher) {
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isAutostartSupported)
        assertFalse(viewModel.uiState.value.isAutostartEnabled)

        viewModel.toggleAutostart(true)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isAutostartEnabled)
        assertTrue(fakeAutostart.enabled)

        viewModel.toggleAutostart(false)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isAutostartEnabled)
        assertFalse(fakeAutostart.enabled)
    }

    @Test
    fun testToggleDaemonPersistsAndInvokesCallback() = runTest(testDispatcher) {
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isDaemonRunning)

        var callbackFired = false
        viewModel.toggleDaemon(false) { callbackFired = true }

        assertTrue(callbackFired)
        assertFalse(viewModel.uiState.value.isDaemonRunning)
        assertEquals("true", repository.getSetting("sync_daemon_paused"))
        assertEquals(WindowCloseAction.EXIT_APPLICATION, DaemonLifecyclePolicy.resolveWindowCloseAction(repository))

        viewModel.toggleDaemon(true)
        assertTrue(viewModel.uiState.value.isDaemonRunning)
        assertEquals("false", repository.getSetting("sync_daemon_paused"))
        assertEquals(WindowCloseAction.MINIMIZE_TO_TRAY, DaemonLifecyclePolicy.resolveWindowCloseAction(repository))
    }

    @Test
    fun testHealthTestConnection() = runTest(testDispatcher) {
        viewModel.testStorefrontConnection()
        var attempts = 0
        while (viewModel.uiState.value.connectionStatus != "ONLINE" && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals("ONLINE", viewModel.uiState.value.connectionStatus)
    }

    @Test
    fun testDriftAuditDetectsIssues() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.uiState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val issues = viewModel.uiState.value.auditIssues
        assertEquals(3, issues.size)

        val priceDrift = issues.find { it.issueType == AuditIssueType.PRICE_DRIFT }
        assertNotNull(priceDrift)
        assertEquals("item_coin_1", priceDrift.inventoryItemId)
        assertEquals(99.0, priceDrift.remotePrice)
        assertEquals(120.0, priceDrift.localPrice)

        val ghostHold = issues.find { it.issueType == AuditIssueType.GHOST_HOLD }
        assertNotNull(ghostHold)
        assertEquals("item_coin_2", ghostHold.inventoryItemId)

        val orphan = issues.find { it.issueType == AuditIssueType.ORPHAN_LISTING }
        assertNotNull(orphan)
        assertEquals("item_deleted_3", orphan.inventoryItemId)
    }

    @Test
    fun testResolvePriceDrift() = runTest(testDispatcher) {
        viewModel.runDriftAudit()
        var attempts = 0
        while (viewModel.uiState.value.auditIssues.isEmpty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val priceDrift = viewModel.uiState.value.auditIssues.find { it.issueType == AuditIssueType.PRICE_DRIFT }!!
        viewModel.resolveAuditIssue(priceDrift, "RE_SYNC_PRICE")
        attempts = 0
        while (viewModel.uiState.value.auditIssues.size == 3 && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Issue removed from active list
        val remaining = viewModel.uiState.value.auditIssues
        println("DEBUG: remaining.size=${remaining.size}, types=${remaining.map { it.issueType }}, feedback=${viewModel.uiState.value.feedbackMessage}")
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.issueType == AuditIssueType.PRICE_DRIFT })
    }

    @Test
    fun testResetStorefrontAndBackofficePurgesAllListingsAndTracking() = runTest(testDispatcher) {
        repository.saveListing(
            inventoryItemId = "item_coin_1",
            storefrontListingId = "store_1",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            payloadJson = "{}",
        )
        assertEquals(1, repository.getAllListings().size)

        viewModel.resetStorefrontAndBackoffice()
        var attempts = 0
        while (viewModel.uiState.value.feedbackMessage?.contains("Storefront reset complete") != true && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }
        advanceUntilIdle()

        assertTrue(repository.getAllListings().isEmpty())
        assertTrue(fakeWarehouse.clearedAllTracking)
        assertTrue(viewModel.uiState.value.feedbackMessage?.contains("Storefront reset complete") == true)
    }

    @Test
    fun testPrinterSettingsPersistence() = runTest(testDispatcher) {
        viewModel.savePrinterSettings(
            documentPrinter = "HP-5470DW",
            labelPrinter = "Dymo-450",
            outputMode = "DIRECT",
        )
        advanceUntilIdle()

        assertEquals("HP-5470DW", repository.getSetting("printer_document"))
        assertEquals("Dymo-450", repository.getSetting("printer_label"))
        assertEquals("DIRECT", repository.getSetting("print_output_mode"))
        assertEquals("HP-5470DW", viewModel.uiState.value.documentPrinter)
        assertEquals("Dymo-450", viewModel.uiState.value.labelPrinter)
        assertEquals("DIRECT", viewModel.uiState.value.printOutputMode)
    }

    @Test
    fun testTemplateSettingsPersistenceAndReset() = runTest(testDispatcher) {
        var initAttempts = 0
        while (viewModel.uiState.value.shippingLabelReturnName.isEmpty() && initAttempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Check defaults
        assertEquals("Sample Coin Shop", viewModel.uiState.value.shippingLabelReturnName)
        assertEquals("Sample Coin Shop", viewModel.uiState.value.packingSlipHeader)
        assertEquals("FRAGILE — PLEASE DO NOT BEND", viewModel.uiState.value.shippingLabelFooterNote)
        assertTrue(viewModel.uiState.value.shippingLabelReturnEnabled)
        assertTrue(viewModel.uiState.value.packingSlipRemittanceForHoldsOnly)

        var savedFired = false
        viewModel.saveTemplateSettings(
            shippingLabelReturnEnabled = false,
            shippingLabelReturnName = "Custom Coin Shop",
            shippingLabelReturnAddress = "10 High Street, London",
            shippingLabelFooterNote = "HANDLE WITH CARE",
            shippingLabelPrintOrderRef = false,
            packingSlipHeader = "Custom Numismatics Ltd",
            packingSlipTagline = "Finest Ancient Coins",
            packingSlipInstructions = "Bank transfer to IBAN GB99...",
            packingSlipFooterNote = "All items guaranteed authentic.",
            packingSlipRemittanceForHoldsOnly = false,
            emailDispatchedSubject = "[{orderNumber}] Dispatched!",
            emailDispatchedBody = "Hi {customerName}, your items were sent.",
            emailInvoiceSubject = "Invoice for {orderNumber}",
            emailInvoiceBody = "Hi {customerName}, invoice attached.",
            emailPaymentSubject = "Paid: {orderNumber}",
            emailPaymentBody = "Hi {customerName}, received {totalAmount}.",
            emailEnquirySubject = "Enquiry: {sku}",
            emailEnquiryBody = "Hi {customerName}, re: {itemTitle}.",
            onSaved = { savedFired = true },
        )

        var attempts = 0
        while (!savedFired && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertTrue(savedFired)
        assertEquals("false", repository.getSetting("shipping_label_return_enabled"))
        assertEquals("Custom Coin Shop", repository.getSetting("shipping_label_return_name"))
        assertEquals("10 High Street, London", repository.getSetting("shipping_label_return_address"))
        assertEquals("HANDLE WITH CARE", repository.getSetting("shipping_label_footer_note"))
        assertEquals("false", repository.getSetting("shipping_label_print_order_ref"))
        assertEquals("Custom Numismatics Ltd", repository.getSetting("packing_slip_header"))
        assertEquals("Finest Ancient Coins", repository.getSetting("packing_slip_tagline"))
        assertEquals("Bank transfer to IBAN GB99...", repository.getSetting("packing_slip_instructions"))
        assertEquals("All items guaranteed authentic.", repository.getSetting("packing_slip_footer_note"))
        assertEquals("false", repository.getSetting("packing_slip_remittance_holds_only"))
        assertEquals("[{orderNumber}] Dispatched!", repository.getSetting("template_email_dispatched_subject"))

        // UI state reflected
        assertEquals("Custom Coin Shop", viewModel.uiState.value.shippingLabelReturnName)
        assertFalse(viewModel.uiState.value.shippingLabelReturnEnabled)
        assertEquals("Custom Numismatics Ltd", viewModel.uiState.value.packingSlipHeader)

        // Reset to defaults
        var resetFired = false
        viewModel.resetTemplatesToDefaults(onReset = { resetFired = true })

        attempts = 0
        while (!resetFired && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertTrue(resetFired)
        assertEquals("Sample Coin Shop", viewModel.uiState.value.shippingLabelReturnName)
        assertTrue(viewModel.uiState.value.shippingLabelReturnEnabled)
        assertEquals("Sample Coin Shop", viewModel.uiState.value.packingSlipHeader)
        assertEquals("Sample Coin Shop", repository.getSetting("shipping_label_return_name"))
        assertEquals("true", repository.getSetting("shipping_label_return_enabled"))
    }

    @Test
    fun testLoadSettingsFetchesAndCachesPulseApiKey() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.uiState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals("pulse-initial-token", viewModel.uiState.value.pulseApiKey)
        assertEquals("pulse-initial-token", repository.getSetting("pulse_api_key"))
        assertEquals("database", viewModel.uiState.value.pulseKeySource)
        assertEquals("env", viewModel.uiState.value.storefrontKeySource)
    }

    @Test
    fun testRegenerateStorefrontApiKeyUpdatesRepositoryAndState() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.uiState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regenerateStorefrontApiKey()
        attempts = 0
        while ((viewModel.uiState.value.isRotatingStorefrontKey || viewModel.uiState.value.storefrontToken == "test-token") && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val newToken = viewModel.uiState.value.storefrontToken
        assertTrue(newToken.startsWith("omnix_sk_"))
        assertEquals(64 + "omnix_sk_".length, newToken.length)
        assertEquals(newToken, repository.getSetting("storefront_token"))
        assertEquals(newToken, serverAdminKey)
        assertEquals("database", viewModel.uiState.value.storefrontKeySource)
        assertEquals(1, viewModel.uiState.value.storefrontKeyRotationCount)
        assertFalse(viewModel.uiState.value.isKeyManagementError)
        assertTrue(viewModel.uiState.value.keyManagementMessage?.contains("Storefront API Key regenerated") == true)
        assertEquals(listOf("storefront"), keyRotationTargets)
        assertFalse(viewModel.uiState.value.isError)
    }

    @Test
    fun testRegeneratePulseApiKeyUpdatesRepositoryAndState() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.uiState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regeneratePulseApiKey()
        attempts = 0
        while ((viewModel.uiState.value.isRotatingPulseKey || viewModel.uiState.value.pulseApiKey == "pulse-initial-token") && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        val newPulseKey = viewModel.uiState.value.pulseApiKey
        assertTrue(newPulseKey.startsWith("omnix_pk_"))
        assertEquals(64 + "omnix_pk_".length, newPulseKey.length)
        assertEquals(newPulseKey, repository.getSetting("pulse_api_key"))
        assertEquals(newPulseKey, serverPulseKey)
        assertEquals("database", viewModel.uiState.value.pulseKeySource)
        assertEquals(1, viewModel.uiState.value.pulseKeyRotationCount)
        assertFalse(viewModel.uiState.value.isKeyManagementError)
        assertTrue(viewModel.uiState.value.keyManagementMessage?.contains("re-pair") == true)
        assertEquals(listOf("pulse"), keyRotationTargets)
        assertFalse(viewModel.uiState.value.isError)
        assertTrue(viewModel.uiState.value.feedbackMessage?.contains("re-pair") == true)
    }

    @Test
    fun testRegeneratePulseApiKeyFailureSurfacesInlineError() = runTest(testDispatcher) {
        var attempts = 0
        while (viewModel.uiState.value.pulseApiKey.isBlank() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        viewModel.regeneratePulseApiKey(currentToken = "wrong-token")
        attempts = 0
        while ((viewModel.uiState.value.isRotatingPulseKey || !viewModel.uiState.value.isKeyManagementError) && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        assertEquals(0, viewModel.uiState.value.pulseKeyRotationCount)
        assertTrue(viewModel.uiState.value.isKeyManagementError)
        assertTrue(viewModel.uiState.value.keyManagementMessage?.contains("Failed to regenerate Omnix Pulse API Key") == true)
    }

    @Test
    fun testBuildPulsePairingUriEncodesDeepLinkParameters() {
        val uri = buildPulsePairingUri(
            name = "Sample Coin Shop",
            url = "https://store.example.com/",
            token = "omnix_pk_abc123",
        )
        assertTrue(uri.startsWith("omnixpulse://pair?v=1&"))
        assertTrue(uri.contains("name=Sample+Coin+Shop"))
        assertTrue(uri.contains("url=https%3A%2F%2Fstore.example.com"))
        assertTrue(uri.contains("token=omnix_pk_abc123"))
    }

    @Test
    fun testRebuildStorefrontFromLocalMasterPushesAllMirroredState() = runTest(testDispatcher) {
        val uploadedCmsAssets = mutableMapOf<String, ByteArray>()
        var restoredConfigBody: String? = null
        val restoredPluginBodies = mutableListOf<String>()
        val pushedListingsBodies = mutableListOf<String>()
        var restoredCustomersBody: String? = null
        var restoredOrdersBody: String? = null

        val rebuildServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val rebuildPort = rebuildServer.address.port

        rebuildServer.createContext("/api/v1/health") { exchange ->
            val resp = """{"status":"ok","version":"1.0.0"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/images/check") { exchange ->
            exchange.requestBody.readBytes()
            val resp = """{"missing":["cms_logo_hash_123456"]}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/images") { exchange ->
            val hash = exchange.requestHeaders.getFirst("X-Image-Hash")
                ?.takeIf { it.isNotBlank() }
                ?: exchange.requestURI.path.substringAfterLast("/")
            uploadedCmsAssets[hash] = exchange.requestBody.readBytes()
            val resp = """{"hash":"$hash","status":"UPLOADED"}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/storefront") { exchange ->
            val reqBody = exchange.requestBody.readBytes().decodeToString()
            val resp = if (exchange.requestMethod.equals("GET", ignoreCase = true)) {
                restoredConfigBody ?: """{"branding":{"storeName":"Rebuilt Sovereign Store","logoImageHash":"cms_logo_hash_123456"},"contactPage":{},"termsPage":{}}"""
            } else {
                restoredConfigBody = reqBody
                reqBody.ifBlank { """{"branding":{"storeName":"Rebuilt Sovereign Store","logoImageHash":"cms_logo_hash_123456"},"contactPage":{},"termsPage":{}}""" }
            }
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/plugins") { exchange ->
            restoredPluginBodies.add(exchange.requestBody.readBytes().decodeToString())
            val resp = """{"success":true,"plugin":{"pluginId":"flat_uk_shipping","pluginType":"SHIPPING","name":"Flat UK","isEnabled":true,"isDefault":true}}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/listings") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.readBytes().decodeToString()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = when {
                exchange.requestMethod == "GET" -> """{"listings":[]}"""
                path.endsWith("/batch") -> {
                    pushedListingsBodies.add(body)
                    """{"total":1,"successful":1,"failed":0,"results":[{"storefrontListingId":"sf_rebuilt_1","inventoryItemId":"item_coin_1","sku":"COIN-10001","status":"ACTIVE"}],"errors":[]}"""
                }
                else -> {
                    pushedListingsBodies.add(body)
                    """{"storefrontListingId":"sf_rebuilt_1","inventoryItemId":"item_coin_1","sku":"COIN-10001","status":"ACTIVE"}"""
                }
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/customers") { exchange ->
            val method = exchange.requestMethod
            val body = exchange.requestBody.readBytes().decodeToString()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = if (method == "POST") {
                restoredCustomersBody = body
                """{"upsertedCount":1,"addressCount":1,"status":"OK"}"""
            } else {
                """{"customers":[]}"""
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.createContext("/api/v1/orders") { exchange ->
            val method = exchange.requestMethod
            val body = exchange.requestBody.readBytes().decodeToString()
            exchange.responseHeaders.add("Content-Type", "application/json")
            val resp = if (method == "POST") {
                restoredOrdersBody = body
                """{"upsertedCount":1,"itemCount":1,"status":"OK"}"""
            } else {
                """{"orders":[]}"""
            }
            exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            exchange.responseBody.write(resp.toByteArray())
            exchange.close()
        }
        rebuildServer.start()

        try {
            repository.setSetting("storefront_url", "http://127.0.0.1:$rebuildPort")
            repository.setSetting("storefront_token", "test-token")
            repository.saveCmsAsset("cms_logo_hash_123456", "image/png", byteArrayOf(7, 8, 9, 10))
            repository.saveStorefrontConfigSnapshot(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload(
                    branding = org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding(
                        storeName = "Rebuilt Sovereign Store",
                        logoImageHash = "cms_logo_hash_123456",
                    ),
                    contactPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage(),
                    termsPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage(),
                ),
            )
            repository.savePluginsSnapshot(
                listOf(
                    org.edranor.omnix.backoffice.storefront.domain.PluginStateDto(
                        pluginId = "flat_uk_shipping",
                        pluginType = "SHIPPING",
                        name = "Flat UK",
                        isEnabled = true,
                        isDefault = true,
                    ),
                ),
            )
            repository.saveListing(
                inventoryItemId = "item_coin_1",
                storefrontListingId = "sf_local_1",
                sku = "COIN-10001",
                targetChannel = "DIRECT",
                listingStatus = "ACTIVE",
                askingPrice = 120.0,
                currency = "GBP",
                payloadJson = "{}",
            )
            repository.upsertStorefrontCustomers(
                listOf(
                    org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto(
                        id = "cust_r_1",
                        email = "buyer@example.com",
                        name = "Bob Buyer",
                        passwordHash = "scrypt:s1:h1",
                        addresses = listOf(
                            org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto(
                                id = "addr_r_1",
                                customerId = "cust_r_1",
                                recipientName = "Bob Buyer",
                                line1 = "42 Mint St",
                                city = "York",
                                postcode = "YO1 7AA",
                            ),
                        ),
                    ),
                ),
            )
            repository.upsertStorefrontOrders(
                listOf(
                    org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                        id = "ord_r_1",
                        orderNumber = "ORD-REBUILD-1",
                        customerId = "cust_r_1",
                        customerEmail = "buyer@example.com",
                        customerName = "Bob Buyer",
                        status = "DISPATCHED",
                        paymentMethod = "STRIPE",
                        subtotalAmount = 120.0,
                        shippingOptionId = "uk",
                        shippingLabel = "Royal Mail",
                        shippingAmount = 5.0,
                        taxAmount = 24.0,
                        taxLabel = "UK VAT",
                        totalAmount = 149.0,
                        createdAt = "2026-11-01T12:00:00Z",
                        updatedAt = "2026-11-01T12:00:00Z",
                        items = listOf(
                            org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                                id = "oi_r_1",
                                orderId = "ord_r_1",
                                inventoryItemId = "item_coin_1",
                                sku = "COIN-10001",
                                title = "1887 Double Florin",
                                price = 120.0,
                            ),
                        ),
                    ),
                ),
            )

            viewModel.rebuildStorefrontFromLocalMaster()
            var attempts = 0
            while ((viewModel.uiState.value.isRebuildingStorefront || viewModel.uiState.value.feedbackMessage == null || viewModel.uiState.value.feedbackMessage?.contains("Rebuilding") == true) && attempts++ < 80) {
                advanceUntilIdle()
                Thread.sleep(25)
            }

            assertFalse(viewModel.uiState.value.isError, "Rebuild failed: ${viewModel.uiState.value.feedbackMessage}")
            assertTrue(uploadedCmsAssets.containsKey("cms_logo_hash_123456"))
            val configBody = restoredConfigBody
            assertTrue(configBody != null && configBody.contains("Rebuilt Sovereign Store"))
            assertEquals(1, restoredPluginBodies.size)
            assertTrue(pushedListingsBodies.isNotEmpty())
            val customersBody = restoredCustomersBody
            assertTrue(customersBody != null && customersBody.contains("scrypt:s1:h1"))
            assertTrue(customersBody.contains("YO1 7AA"))
            val ordersBody = restoredOrdersBody
            assertTrue(ordersBody != null && ordersBody.contains("ORD-REBUILD-1"))
            assertTrue(ordersBody.contains("UK VAT"))
        } finally {
            rebuildServer.stop(0)
        }
    }

    @Test
    fun testAutoBackupSettingsPersistenceAndControllerUpdate() = runTest(testDispatcher) {
        val tempRoot = java.nio.file.Files.createTempDirectory("settings-autobackup-test").toFile()
        try {
            val regularFile = java.io.File(tempRoot, "not-a-directory.db").apply { writeText("x") }
            val customDir = java.io.File(tempRoot, "nas-share")
            var currentDir = java.io.File(tempRoot, "default-backups").absolutePath
            val defaultDir = currentDir
            var scheduledCalls = 0
            var lastInterval = -1
            var lastMaxRetained = -1
            var encConfig: BackupEncryptionConfig? = null

            val fakeBackup = object : org.edranor.omnix.backoffice.platform.DatabaseBackupController {
                override val databasePath: String = java.io.File(tempRoot, "backoffice.db").absolutePath
                override val autoBackupDirectoryPath: String get() = currentDir
                override val defaultAutoBackupDirectoryPath: String = defaultDir
                override fun setAutoBackupDirectory(directoryPath: String?) {
                    currentDir = if (directoryPath.isNullOrBlank()) defaultDir else directoryPath
                }
                override fun setEncryptionConfig(config: BackupEncryptionConfig?) {
                    encConfig = config
                }
                override fun getEncryptionConfig(): BackupEncryptionConfig? = encConfig
                override suspend fun createBackup(destinationPath: String) =
                    Result.failure<org.edranor.omnix.backoffice.platform.BackupFileInfo>(UnsupportedOperationException())
                override suspend fun ensureDailyAutoBackup(maxRetained: Int) =
                    ensureScheduledAutoBackup(24, maxRetained)
                override suspend fun ensureScheduledAutoBackup(intervalHours: Int, maxRetained: Int):
                    Result<org.edranor.omnix.backoffice.platform.BackupFileInfo?> =
                    ensureScheduledAutoBackup(intervalHours, maxRetained, false)
                override suspend fun ensureScheduledAutoBackup(
                    intervalHours: Int,
                    maxRetained: Int,
                    includeWarehouseDatabases: Boolean,
                ): Result<org.edranor.omnix.backoffice.platform.BackupFileInfo?> {
                    scheduledCalls++
                    lastInterval = intervalHours
                    lastMaxRetained = maxRetained
                    return Result.success(
                        org.edranor.omnix.backoffice.platform.BackupFileInfo(
                            path = java.io.File(currentDir, "backoffice-auto-2026-11-15.omnixbak").absolutePath,
                            fileName = "backoffice-auto-2026-11-15.omnixbak",
                            sizeBytes = 65536L,
                            modifiedAtEpochMillis = 1_763_200_000_000L,
                            isAutomatic = true,
                            isEncrypted = encConfig != null,
                        ),
                    )
                }
                override suspend fun createSafetySnapshot(prefix: String) =
                    Result.failure<org.edranor.omnix.backoffice.platform.BackupFileInfo>(UnsupportedOperationException())
                override suspend fun listLocalBackups() = emptyList<org.edranor.omnix.backoffice.platform.BackupFileInfo>()
                override suspend fun validateBackupFile(backupPath: String) =
                    Result.failure<org.edranor.omnix.backoffice.platform.BackupValidationResult>(UnsupportedOperationException())
                override suspend fun restoreFromBackup(backupPath: String) =
                    Result.failure<org.edranor.omnix.backoffice.platform.BackupValidationResult>(UnsupportedOperationException())
            }

            val backupVm = SettingsViewModel(
                repository = repository,
                warehouseGateway = fakeWarehouse,
                apiClient = apiClient,
                orchestrator = null,
                autostartController = fakeAutostart,
                scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
                backupController = fakeBackup,
            )
            advanceUntilIdle()

            // Regular file path must be rejected without clobbering settings
            backupVm.saveAutoBackupSettings(
                enabled = true,
                customDirectory = regularFile.absolutePath,
                intervalHours = 12,
                maxRetained = 30,
            )
            advanceUntilIdle()
            assertTrue(backupVm.uiState.value.isError)
            assertEquals(0, scheduledCalls)

            // Valid custom folder without encryption triggers mandatory encryption setup gate
            backupVm.saveAutoBackupSettings(
                enabled = true,
                customDirectory = customDir.absolutePath,
                intervalHours = 12,
                maxRetained = 30,
            )
            advanceUntilIdle()
            assertTrue(backupVm.uiState.value.showEncryptionSetupPrompt)
            assertTrue(backupVm.uiState.value.pendingEncryptionAction is PendingBackupEncryptionAction.SaveAutoBackup)
            assertEquals(0, scheduledCalls)
            assertEquals(defaultDir, currentDir)

            // Completing encryption setup auto-completes the pending custom auto-backup configuration
            backupVm.setupBackupEncryption(
                passphrase = "correct-horse-battery-staple",
                kdfIterations = 100_000,
            )
            advanceUntilIdle()
            assertFalse(backupVm.uiState.value.isError, "Unexpected error: ${backupVm.uiState.value.feedbackMessage}")
            assertFalse(backupVm.uiState.value.showEncryptionSetupPrompt)
            assertTrue(backupVm.uiState.value.isBackupEncryptionConfigured)
            assertEquals(customDir.absolutePath, currentDir)
            assertEquals(1, scheduledCalls)
            assertEquals(12, lastInterval)
            assertEquals(30, lastMaxRetained)
            assertEquals("true", repository.getSetting("auto_backup_enabled"))
            assertEquals(customDir.absolutePath, repository.getSetting("auto_backup_dir"))
            assertEquals("12", repository.getSetting("auto_backup_interval_hours"))
            assertEquals("30", repository.getSetting("auto_backup_max_retained"))

            // Disabling skips ensureScheduledAutoBackup and persists disabled flag
            backupVm.saveAutoBackupSettings(
                enabled = false,
                customDirectory = "",
                intervalHours = 168,
                maxRetained = 60,
            )
            advanceUntilIdle()
            assertFalse(backupVm.uiState.value.isError)
            assertEquals(defaultDir, currentDir)
            assertEquals(1, scheduledCalls)
            assertEquals("false", repository.getSetting("auto_backup_enabled"))
            assertEquals("", repository.getSetting("auto_backup_dir"))
            assertEquals("168", repository.getSetting("auto_backup_interval_hours"))
            assertEquals("60", repository.getSetting("auto_backup_max_retained"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun testManualUnencryptedExportToCloudPathShowsWarningUntilForced() = runTest(testDispatcher) {
        val tempRoot = java.nio.file.Files.createTempDirectory("settings-export-warn-test").toFile()
        val dbFile = java.io.File(tempRoot, "backoffice.db")
        val managedDb = BackofficeDatabaseFactory.createManagedDatabase(dbFile)
        try {
            val fileRepo = BackofficeRepository(managedDb.database)
            val realBackup = SqliteDatabaseBackupManager(
                dbFile = dbFile,
                driver = managedDb.driver!!,
                backupDir = java.io.File(tempRoot, "backups"),
            )
            val vm = SettingsViewModel(
                repository = fileRepo,
                warehouseGateway = fakeWarehouse,
                apiClient = apiClient,
                orchestrator = null,
                autostartController = fakeAutostart,
                scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
                backupController = realBackup,
            )
            advanceUntilIdle()

            val cloudExport = java.io.File(tempRoot, "Dropbox/manual-backup.db")
            vm.exportDatabaseBackup(cloudExport.absolutePath, encrypt = false, includeWarehouseDatabases = false)
            var warnWait = 0
            while (vm.uiState.value.pendingUnencryptedExportWarning == null && warnWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }

            val warning = vm.uiState.value.pendingUnencryptedExportWarning
            assertNotNull(warning)
            assertEquals(BackupStorageTopology.CLOUD_SYNCED_FOLDER, warning.topology)
            assertFalse(cloudExport.exists())

            vm.exportDatabaseBackup(
                destinationPath = cloudExport.absolutePath,
                encrypt = false,
                includeWarehouseDatabases = false,
                forceUnencrypted = true,
            )
            var exportWait = 0
            while ((vm.uiState.value.isBackingUpDatabase || vm.uiState.value.pendingUnencryptedExportWarning != null) && exportWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isError, "Forced unencrypted export failed: ${vm.uiState.value.feedbackMessage}")
            assertEquals(null, vm.uiState.value.pendingUnencryptedExportWarning)
            assertTrue(cloudExport.exists())
        } finally {
            managedDb.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun testStorefrontVaultEncryptionGateAndZeroKnowledgeUploadAndRestore() = runTest(testDispatcher) {
        val tempRoot = java.nio.file.Files.createTempDirectory("settings-vault-test").toFile()
        val dbFile = java.io.File(tempRoot, "backoffice.db")
        val managedDb = BackofficeDatabaseFactory.createManagedDatabase(dbFile)

        var storedVaultBytes: ByteArray? = null
        var uploadedSha: String? = null
        var uploadedFingerprint: String? = null

        val vaultServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val vaultPort = vaultServer.address.port
        vaultServer.createContext("/api/v1/backup/vault/status") { ex ->
            val bytes = storedVaultBytes
            val resp = if (bytes == null) {
                """{"available":false,"snapshotCount":0}"""
            } else {
                """{"available":true,"uploadedAt":"2026-11-17T12:00:00Z","sizeBytes":${bytes.size},"sha256":"$uploadedSha","keyFingerprint":"$uploadedFingerprint","snapshotCount":1}"""
            }
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            ex.responseBody.write(resp.toByteArray())
            ex.close()
        }
        vaultServer.createContext("/api/v1/backup/vault/latest") { ex ->
            val bytes = storedVaultBytes
            if (bytes == null) {
                ex.sendResponseHeaders(404, 0)
            } else {
                ex.responseHeaders.add("Content-Type", "application/octet-stream")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.write(bytes)
            }
            ex.close()
        }
        vaultServer.createContext("/api/v1/backup/vault") { ex ->
            val bodyBytes = ex.requestBody.readBytes()
            storedVaultBytes = bodyBytes
            uploadedSha = ex.requestHeaders.getFirst("X-Backup-Sha256")
            uploadedFingerprint = ex.requestHeaders.getFirst("X-Backup-Key-Fingerprint")
            val resp = """{"status":"ok","uploadedAt":"2026-11-17T12:00:00Z","sizeBytes":${bodyBytes.size},"sha256":"$uploadedSha"}"""
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, resp.toByteArray().size.toLong())
            ex.responseBody.write(resp.toByteArray())
            ex.close()
        }
        vaultServer.start()

        try {
            val vaultRepo = BackofficeRepository(managedDb.database)
            val vaultUrl = "http://127.0.0.1:$vaultPort"
            vaultRepo.setSetting("storefront_url", vaultUrl)
            vaultRepo.setSetting("storefront_token", "omnix_sk_test_vault_token")
            vaultRepo.setSetting("warehouse_db_path", "/restored/omnix-coins.db")
            vaultRepo.saveListing(
                inventoryItemId = "inv_vault_1",
                storefrontListingId = "sf_vault_1",
                sku = "COIN-VAULT-1",
                listingStatus = "ACTIVE",
                askingPrice = 199.0,
                payloadJson = "{}",
            )

            val realBackup = SqliteDatabaseBackupManager(
                dbFile = dbFile,
                driver = managedDb.driver!!,
                backupDir = java.io.File(tempRoot, "backups"),
            )
            val vm = SettingsViewModel(
                repository = vaultRepo,
                warehouseGateway = fakeWarehouse,
                apiClient = apiClient,
                orchestrator = null,
                autostartController = fakeAutostart,
                scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
                backupController = realBackup,
            )
            advanceUntilIdle()

            // Vault cannot be enabled without client-side encryption
            vm.setStorefrontVaultEnabled(true)
            advanceUntilIdle()
            assertTrue(vm.uiState.value.showEncryptionSetupPrompt)
            assertFalse(vm.uiState.value.storefrontVaultEnabled)

            // Setting up encryption auto-enables Storefront Vault
            val phrase = "vault-recovery-passphrase-2026"
            vm.setupBackupEncryption(passphrase = phrase, kdfIterations = 100_000)
            var setupWait = 0
            while ((vm.uiState.value.isSettingUpEncryption || !vm.uiState.value.storefrontVaultEnabled) && setupWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            assertTrue(vm.uiState.value.storefrontVaultEnabled)

            // Upload encrypted .omnixbak blob
            vm.uploadToStorefrontVaultNow()
            var uploadWait = 0
            while ((vm.uiState.value.isUploadingToVault || (storedVaultBytes == null && !vm.uiState.value.isError)) && uploadWait++ < 120) {
                advanceUntilIdle()
                Thread.sleep(20)
            }
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isError, "Vault upload failed: ${vm.uiState.value.feedbackMessage}")
            val uploaded = storedVaultBytes
            assertNotNull(uploaded)
            assertTrue(uploaded.size > 16)
            assertEquals("OMNIXBAK", uploaded.copyOfRange(0, 8).decodeToString())
            assertEquals("GREEN", vm.uiState.value.backupHealth.offPcStatus)

            // Wipe live DB & local settings (simulating fresh machine) and restore from Vault
            vaultRepo.clearAllStorefrontRecords()
            vaultRepo.setSetting("warehouse_db_path", "/wiped/placeholder.db")
            vaultRepo.setSetting("storefront_url", "https://stale.example")
            vm.loadSettings(preserveFeedback = false)
            var wipeLoadWait = 0
            while (vm.uiState.value.warehouseDbPath != "/wiped/placeholder.db" && wipeLoadWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            assertEquals("/wiped/placeholder.db", vm.uiState.value.warehouseDbPath)
            assertTrue(vaultRepo.getAllListings().isEmpty())

            vm.restoreFromStorefrontVault(url = vaultUrl, token = "omnix_sk_test_vault_token", passphrase = phrase)
            var restoreWait = 0
            while ((vm.uiState.value.isRestoringFromVault || (vaultRepo.getListing("inv_vault_1") == null && !vm.uiState.value.isError) || vm.uiState.value.warehouseDbPath != "/restored/omnix-coins.db") && restoreWait++ < 120) {
                advanceUntilIdle()
                Thread.sleep(20)
            }
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isError, "Vault restore failed: ${vm.uiState.value.feedbackMessage}")
            assertNotNull(vaultRepo.getListing("inv_vault_1"))
            assertEquals(vaultUrl, vm.uiState.value.storefrontUrl)
            assertEquals("/restored/omnix-coins.db", vm.uiState.value.warehouseDbPath)
        } finally {
            vaultServer.stop(0)
            managedDb.close()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `importOcfArchive works offline into local mirror and exportShopData writes open bundle`() = runTest(testDispatcher) {
        val tempRoot = java.nio.file.Files.createTempDirectory("settings-ocf-export-test").toFile()
        try {
            // Configure unpushed/offline environment and existing CMS config snapshot
            repository.setSetting("storefront_url", "")
            repository.setSetting("storefront_token", "")
            repository.saveStorefrontConfigSnapshot(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload(
                    branding = org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding(
                        storeName = "Offline Collector Shop",
                    ),
                    aboutPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage(
                        headline = "Original Headline",
                        bodyMarkdown = "Original about",
                    ),
                    contactPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage(
                        publicEmail = "old@shop.example",
                    ),
                    termsPage = org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage(
                        termsMarkdown = "Original terms",
                    ),
                ),
            )

            val ocfFile = java.io.File(tempRoot, "shop_import.json")
            ocfFile.writeText(
                """
                {
                  "format": "omnix_common_v1",
                  "version": "1.0",
                  "items": [
                    {
                      "sku": "COIN-10001",
                      "title": "1887 Double Florin",
                      "status": "SOLD",
                      "price": 120.0
                    }
                  ],
                  "customers": [
                    {
                      "email": "mirror.buyer@example.com",
                      "name": "Mirror Buyer",
                      "invoiceApproved": true
                    }
                  ],
                  "orders": [
                    {
                      "orderNumber": "ORD-OFFLINE-1",
                      "customerEmail": "mirror.buyer@example.com",
                      "customerName": "Mirror Buyer",
                      "totalAmount": 120.0,
                      "currency": "GBP",
                      "items": [
                        {
                          "sku": "COIN-10001",
                          "title": "1887 Double Florin",
                          "price": 120.0,
                          "currency": "GBP"
                        }
                      ]
                    }
                  ],
                  "pages": {
                    "about": {
                      "headline": "Updated Offline Headline",
                      "bodyMarkdown": "Updated about body"
                    }
                  }
                }
                """.trimIndent(),
            )

            viewModel.updateOcfImportPath(ocfFile.absolutePath)
            var callbackFired = false
            viewModel.importOcfArchive(onImported = { callbackFired = true })
            advanceUntilIdle()

            assertTrue(callbackFired)
            assertFalse(viewModel.uiState.value.isError)
            assertFalse(viewModel.uiState.value.isImportingArchive)
            assertEquals(ocfFile.absolutePath, repository.getSetting("ocf_import_path"))
            assertEquals(1L, repository.countStorefrontCustomers())
            assertEquals(1L, repository.countStorefrontOrders())
            assertEquals(
                "Updated Offline Headline",
                repository.getStorefrontConfigSnapshot()?.aboutPage?.headline,
            )

            val exportDest = java.io.File(tempRoot, "exports")
            viewModel.updateShopExportPath(exportDest.absolutePath)
            viewModel.setShopExportIncludeImages(false)
            viewModel.setShopExportCreateZip(false)
            viewModel.exportShopData()
            advanceUntilIdle()

            assertFalse(viewModel.uiState.value.isError)
            assertFalse(viewModel.uiState.value.isExportingShopData)
            assertEquals(exportDest.absolutePath, repository.getSetting("shop_export_path"))
            val exportedBundles = exportDest.listFiles()?.filter { it.isDirectory }.orEmpty()
            assertEquals(1, exportedBundles.size)
            assertTrue(java.io.File(exportedBundles.single(), "ocf_shop_export.json").exists())
            assertTrue(java.io.File(exportedBundles.single(), "customers.csv").exists())
            assertTrue(java.io.File(exportedBundles.single(), "orders.csv").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class FakeWarehouseGateway : WarehouseGateway {
        val items = mutableMapOf<String, WarehouseItemSummary>()
        var clearedAllTracking = false

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = items[inventoryItemId]
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = true
        override suspend fun clearAllStorefrontTracking(): Int {
            clearedAllTracking = true
            return items.size
        }
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = true
    }

    private class FakeAutostartController : BackgroundServiceController {
        var enabled = false

        override val isAutostartSupported: Boolean = true
        override fun isAutostartEnabled(): Boolean = enabled
        override fun setAutostartEnabled(enabled: Boolean): Boolean {
            this.enabled = enabled
            return true
        }
        override fun getAutostartCommand(): String = "omnix-backoffice --daemon"
    }
}
