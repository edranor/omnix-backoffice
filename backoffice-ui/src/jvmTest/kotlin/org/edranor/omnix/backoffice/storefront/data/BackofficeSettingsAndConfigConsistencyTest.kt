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

package org.edranor.omnix.backoffice.storefront.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.domain.EmailTemplatesConfig
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BackofficeSettingsAndConfigConsistencyTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private lateinit var apiClient: StorefrontApiClient
    private val json = Json { ignoreUnknownKeys = true }

    private val dummyWarehouse = object : WarehouseGateway {
        override suspend fun isAvailable(): Boolean = false
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = null
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = emptyList()
        override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(inventoryItemId: String, soldPrice: Double?, soldDate: String, soldTo: String?): Boolean = false
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = false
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

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        apiClient = StorefrontApiClient()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        apiClient.close()
        server.stop(0)
    }

    @Test
    fun testCmsSavePreservesEmailTemplatesAndMinimumBundleValueWithoutClobbering() = runBlocking {
        val lastPutPayload = AtomicReference<StorefrontConfigPayload?>(null)
        server.createContext("/api/v1/storefront") { ex ->
            when (ex.requestMethod) {
                "PUT" -> {
                    val body = ex.requestBody.bufferedReader().readText()
                    lastPutPayload.set(json.decodeFromString(StorefrontConfigPayload.serializer(), body))
                    val resp = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                else -> {
                    ex.sendResponseHeaders(404, -1)
                    ex.close()
                }
            }
        }

        repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, baseUrl)
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, "test-token")
        repository.setMinimumBundleValue(17.50)

        val customTemplates = EmailTemplatesConfig(
            dispatchedSubject = "Custom Dispatched {orderNumber}",
            dispatchedBody = "Custom Body {customerName}",
            invoiceSubject = "Custom Invoice {orderNumber}",
            invoiceBody = "Custom Invoice Body",
            paymentSubject = "Custom Payment {orderNumber}",
            paymentBody = "Custom Payment Body",
            enquiryReplySubject = "Custom Enquiry {sku}",
            enquiryReplyBody = "Custom Enquiry Body",
        )
        repository.saveEmailTemplatesConfig(customTemplates)
        repository.updateStorefrontConfigSnapshot { current ->
            current.copy(
                shippingRates = current.shippingRates?.copy(minimumBundleValue = 17.50),
                emailTemplates = customTemplates,
            )
        }

        val cmsVm = StorefrontCmsViewModel(
            repository = repository,
            apiClient = apiClient,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        cmsVm.updateBranding(
            storeName = "Numismatic Emporium",
            tagline = "Fine World Coins",
            publicUrl = "https://shop.example.com",
            themePreset = "OMNIX_CLASSIC",
            accentColorHex = "#041E49",
        )

        val saveResult = cmsVm.saveAndPublishInternal()
        assertTrue(saveResult.isSuccess, "Expected CMS save to succeed: ${saveResult.exceptionOrNull()}")

        val pushed = lastPutPayload.get()
        assertNotNull(pushed, "Expected PUT /api/v1/storefront payload")
        assertEquals("Numismatic Emporium", pushed.branding.storeName)
        assertEquals(17.50, pushed.shippingRates?.minimumBundleValue)
        assertEquals(customTemplates, pushed.emailTemplates)

        val localSnapshot = repository.getStorefrontConfigSnapshot()
        assertNotNull(localSnapshot)
        assertEquals(17.50, localSnapshot.shippingRates?.minimumBundleValue)
        assertEquals(customTemplates, localSnapshot.emailTemplates)
    }

    @Test
    fun testSettingsPartialUpdateMergesIntoLocalSnapshotAndRespectsDirtyOfflineCmsEdits() = runBlocking {
        val lastPutPayload = AtomicReference<StorefrontConfigPayload?>(null)
        server.createContext("/api/v1/storefront") { ex ->
            when (ex.requestMethod) {
                "PUT" -> {
                    val body = ex.requestBody.bufferedReader().readText()
                    lastPutPayload.set(json.decodeFromString(StorefrontConfigPayload.serializer(), body))
                    val resp = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, resp.size.toLong())
                    ex.responseBody.use { it.write(resp) }
                }
                else -> {
                    // Remote has stale storeName that must NOT overwrite dirty local CMS edit
                    val stale = """{"branding":{"storeName":"Stale Remote Shop"},"contactPage":{},"termsPage":{}}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, stale.size.toLong())
                    ex.responseBody.use { it.write(stale) }
                }
            }
        }

        repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, baseUrl)
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, "test-token")
        repository.updateStorefrontConfigSnapshot { cfg ->
            cfg.copy(branding = cfg.branding.copy(storeName = "Offline Edited Brand"))
        }
        repository.setStorefrontConfigDirty(true)

        val settingsVm = SettingsViewModel(
            repository = repository,
            warehouseGateway = dummyWarehouse,
            apiClient = apiClient,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        val savedSignal = kotlinx.coroutines.CompletableDeferred<Unit>()
        settingsVm.savePublishingPolicies(minimumBundleValue = 22.00) {
            savedSignal.complete(Unit)
        }
        savedSignal.await()

        val pushed = lastPutPayload.get()
        assertNotNull(pushed, "Expected Settings policy update to push merged snapshot")
        assertEquals("Offline Edited Brand", pushed.branding.storeName, "Dirty offline CMS edits must be preserved")
        assertEquals(22.00, pushed.shippingRates?.minimumBundleValue)
        assertFalse(repository.isStorefrontConfigDirty())
        assertEquals(22.00, repository.getStorefrontConfigSnapshot()?.shippingRates?.minimumBundleValue)
    }

    @Test
    fun testTypedSettingsAccessorsHandleQuotedValuesAndDefaults() {
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, "'45'")
        repository.setSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, "\"true\"")
        repository.setSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, "'14.75'")
        repository.setSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, "not-an-int")

        assertEquals(45, repository.getIntSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, 30))
        assertTrue(repository.getBooleanSetting(BackofficeSettingKeys.ALLOW_ZERO_PRICE_ITEMS, false))
        assertEquals(14.75, repository.getDoubleSetting(BackofficeSettingKeys.MINIMUM_BUNDLE_VALUE, 5.0))
        assertEquals(7, repository.getIntSetting(BackofficeSettingKeys.INVOICE_DUE_DAYS, 7))
    }

    @Test
    fun testProductionSourcesContainNoHardcodedPersonalPiiOrWorkstationPaths() {
        val forbiddenPatterns = listOf(
            "Linux home path" to Regex("""/home/[a-zA-Z0-9._-]+/"""),
            "Windows user path" to Regex("""[A-Za-z]:\\Users\\[a-zA-Z0-9._-]+\\"""),
            "macOS user path" to Regex("""/Users/[a-zA-Z0-9._-]+/"""),
            "Personal email address" to Regex("""\b[a-zA-Z0-9._%+-]+@(gmail|outlook|hotmail|yahoo)\.com\b""", RegexOption.IGNORE_CASE),
        )
        val repoRoot = File(System.getProperty("user.dir") ?: ".").let { cwd ->
            if (File(cwd, "backoffice-core").exists()) cwd else cwd.parentFile
        }
        val srcRoots = listOf(
            File(repoRoot, "backoffice-contract/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-contract/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-core/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-core/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-ui/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-ui/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-daemon/src/main/kotlin"),
            File(repoRoot, "desktopApp/src/main/kotlin"),
        ).filter { it.exists() && it.isDirectory }

        assertTrue(srcRoots.isNotEmpty(), "Expected to locate production Kotlin source roots from ${repoRoot.absolutePath}")

        val violations = mutableListOf<String>()
        for (root in srcRoots) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        if (line.contains("Copyright (C)")) return@forEachIndexed
                        for ((label, regex) in forbiddenPatterns) {
                            if (regex.containsMatchIn(line)) {
                                violations.add("${file.name}:${idx + 1} matches $label")
                            }
                        }
                    }
                }
        }

        assertTrue(
            violations.isEmpty(),
            "Found hardcoded PII or workstation paths in production sources:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun `production sources use BackofficeSettingKeys instead of raw string literals`() {
        val repoRoot = File(System.getProperty("user.dir")).let {
            if (File(it, "backoffice-core").exists()) it else it.parentFile
        }
        val srcRoots = listOf(
            File(repoRoot, "backoffice-contract/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-contract/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-core/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-core/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-ui/src/commonMain/kotlin"),
            File(repoRoot, "backoffice-ui/src/jvmMain/kotlin"),
            File(repoRoot, "backoffice-daemon/src/main/kotlin"),
            File(repoRoot, "desktopApp/src/main/kotlin"),
        ).filter { it.exists() && it.isDirectory }
        assertTrue(srcRoots.isNotEmpty())

        val rawKeyCallRegex = Regex("""(?:get|set|getInt|getBoolean|getDouble|getString|getRaw)Setting\s*\(\s*"[^"]+"""")
        val violations = mutableListOf<String>()
        for (root in srcRoots) {
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .forEach { file ->
                    file.readLines().forEachIndexed { idx, line ->
                        if (rawKeyCallRegex.containsMatchIn(line)) {
                            violations.add("${file.name}:${idx + 1}: ${line.trim()}")
                        }
                    }
                }
        }

        assertTrue(
            violations.isEmpty(),
            "Found raw string-literal setting keys in production sources:\n${violations.joinToString("\n")}",
        )
    }

    @Test
    fun `domain status enums round-trip raw strings cleanly`() {
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE_INVALID,
            org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.fromRaw(" for_sale_invalid "),
        )
        assertEquals(
            org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.PENDING_PAYMENT,
            org.edranor.omnix.backoffice.storefront.domain.ReservationStatus.fromRaw("pending_payment"),
        )
    }
}
