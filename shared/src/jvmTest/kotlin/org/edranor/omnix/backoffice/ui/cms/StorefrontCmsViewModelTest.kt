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

package org.edranor.omnix.backoffice.ui.cms

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StorefrontCmsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var server: HttpServer
    private var port: Int = 0
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var viewModel: StorefrontCmsViewModel

    private var receivedPayloadJson: String? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        port = server.address.port

        server.createContext("/api/v1/storefront") { exchange ->
            val bytes = exchange.requestBody.readBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            if (exchange.requestMethod == "PUT") {
                receivedPayloadJson = String(bytes)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            } else {
                val resp = """{
                    "branding": {
                        "storeName": "Omnix Numismatics",
                        "tagline": "Finest Coins",
                        "themePreset": "ROYAL_GOLD",
                        "accentColorHex": "#8B0000"
                    },
                    "aboutPage": {"headline": "About Us", "bodyMarkdown": "Hello"},
                    "termsPage": {"headline": "Terms", "termsMarkdown": "Terms body", "shippingAndReturnsMarkdown": "Shipping"},
                    "contactPage": {"headline": "Contact", "bodyMarkdown": "Contact body", "publicEmail": "info@omnix.org"}
                }""".trimIndent()
                exchange.sendResponseHeaders(200, resp.toByteArray().size.toLong())
                exchange.responseBody.write(resp.toByteArray())
            }
            exchange.close()
        }
        server.start()

        repository.setSetting("storefront_url", "http://127.0.0.1:$port")
        repository.setSetting("storefront_token", "test-token")

        apiClient = StorefrontApiClient()
        viewModel = StorefrontCmsViewModel(
            repository = repository,
            apiClient = apiClient,
            scope = kotlinx.coroutines.CoroutineScope(testDispatcher),
        )
    }

    @After
    fun tearDown() {
        server.stop(0)
        Dispatchers.resetMain()
        driver.close()
    }

    @Test
    fun testBrandingAndContentUpdates() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.updateBranding(
            storeName = "Numismatic Heritage Vault",
            themePreset = "DARK_VELVET",
            accentColorHex = "#1B4D3E",
        )
        viewModel.updateAboutPage(
            headline = "Our Rare Coin Heritage",
            markdown = "Curated over four decades of passion.",
        )

        val state = viewModel.uiState.value
        assertEquals("Numismatic Heritage Vault", state.storeName)
        assertEquals("DARK_VELVET", state.themePreset)
        assertEquals("#1B4D3E", state.accentColorHex)
        assertEquals("Our Rare Coin Heritage", state.aboutHeadline)
        assertEquals("Curated over four decades of passion.", state.aboutMarkdown)
    }

    @Test
    fun testPriceBandsAddRemove() = runTest(testDispatcher) {
        advanceUntilIdle()

        val initialCount = viewModel.uiState.value.priceBands.size
        viewModel.addPriceBand("Ultra Rare (£5,000+)", min = 5000.0, max = null)
        assertEquals(initialCount + 1, viewModel.uiState.value.priceBands.size)
        assertEquals("Ultra Rare (£5,000+)", viewModel.uiState.value.priceBands.last().label)

        viewModel.removePriceBand(0)
        assertEquals(initialCount, viewModel.uiState.value.priceBands.size)
    }

    @Test
    fun testSaveAndPublishPersistsLocallyAndRemotely() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.updateBranding(
            storeName = "Omnix Classic Coins",
            tagline = "Ancient & British Numismatics",
            themePreset = "OMNIX_CLASSIC",
            accentColorHex = "#041E49",
        )
        viewModel.saveAndPublish()

        var attempts = 0
        while (receivedPayloadJson == null && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // 1. Saved locally in settings
        assertEquals("Omnix Classic Coins", repository.getSetting("storefront_name"))
        assertEquals("Ancient & British Numismatics", repository.getSetting("storefront_tagline"))
        assertEquals("OMNIX_CLASSIC", repository.getSetting("storefront_theme"))

        // 2. Published to remote mock server
        assertTrue(receivedPayloadJson != null)
        assertTrue(receivedPayloadJson!!.contains("Omnix Classic Coins"))
        assertFalse(viewModel.uiState.value.isError)
    }

    @Test
    fun testOfflineCmsSnapshotDirtyFlagAndLocalImagePreviewFallback() = runTest(testDispatcher) {
        // Wait for initial loadConfig() launched in setUp() to finish before applying offline edits
        var initAttempts = 0
        while (viewModel.uiState.value.isLoading && initAttempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(10)
        }

        // Seed local CMS asset and disconnect Storefront
        val hash = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        repository.saveCmsAsset(hash = hash, contentType = "image/png", data = pngBytes)
        repository.setSetting("storefront_url", "")
        repository.setSetting("storefront_token", "")

        viewModel.updateBranding(storeName = "Offline Heritage Coins")
        viewModel.updateAboutPage(markdown = "Story with local image ![/api/v1/images/$hash](/api/v1/images/$hash)")
        viewModel.saveAndPublish()
        var attempts = 0
        while (!repository.isStorefrontConfigDirty() && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }

        // Dirty flag set because Storefront was unreachable
        assertTrue(repository.isStorefrontConfigDirty())
        val savedSnapshot = repository.getStorefrontConfigSnapshot()
        assertTrue(savedSnapshot?.branding?.storeName == "Offline Heritage Coins")

        // Preview image served straight from backoffice.db storefront_cms_asset offline
        val loadedBytes = viewModel.loadPreviewImageBytes("/api/v1/images/$hash")
        assertTrue(loadedBytes != null && loadedBytes.contentEquals(pngBytes))
    }

    @Test
    fun `about page image caption and float can be updated after insertion`() = runTest(testDispatcher) {
        advanceUntilIdle()

        viewModel.updateAboutPage(
            markdown = "![Initial Caption|float](/api/v1/images/abc123)\n\nWelcome to our shop.",
        )
        val initialMeta = extractFirstMarkdownImageMeta(viewModel.uiState.value.aboutMarkdown)
        assertEquals("Initial Caption", initialMeta?.caption)
        assertTrue(initialMeta?.floatRight == true)
        assertEquals("/api/v1/images/abc123", initialMeta?.url)

        viewModel.updateAboutPageImageMeta(caption = "Updated Display", floatRight = false)
        assertEquals(
            "![Updated Display](/api/v1/images/abc123)\n\nWelcome to our shop.",
            viewModel.uiState.value.aboutMarkdown,
        )
        val updatedMeta = extractFirstMarkdownImageMeta(viewModel.uiState.value.aboutMarkdown)
        assertEquals("Updated Display", updatedMeta?.caption)
        assertFalse(updatedMeta?.floatRight == true)
    }
}
