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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
import org.edranor.omnix.backoffice.warehouse.isValidImageMagic
import org.edranor.omnix.backoffice.warehouse.readConfinedImageFile
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CoreDecompositionRegressionTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var tempDir: File
    private lateinit var tempWhDb: File
    private lateinit var warehouseGateway: SqliteWarehouseGateway

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
        apiClient = StorefrontApiClient()
        tempDir = Files.createTempDirectory("omnix_core_decomp_test").toFile()
        tempWhDb = File(tempDir, "warehouse.db")
        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE country (
                        id TEXT PRIMARY KEY,
                        code TEXT,
                        name TEXT NOT NULL,
                        display_name TEXT,
                        default_channel TEXT
                    );
                    """.trimIndent(),
                )
            }
        }
        warehouseGateway = SqliteWarehouseGateway(explicitDatabasePath = tempWhDb.absolutePath)
    }

    @After
    fun tearDown() {
        apiClient.close()
        driver.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun `StorefrontSyncOrchestrator delegates to masterMirrorService eventProcessor and catalogSyncService`() = runTest {
        val testJob = SupervisorJob()
        val testScope = CoroutineScope(testJob + UnconfinedTestDispatcher(testScheduler))
        val orchestrator = StorefrontSyncOrchestrator(
            apiClient = apiClient,
            repository = repository,
            warehouseGateway = warehouseGateway,
            scope = testScope,
        )

        val config = StorefrontConfigPayload(
            branding = StorefrontBranding(
                storeName = "Omnix Store",
                logoImageHash = "/api/v1/images/abcdef0123456789abcdef?v=1",
                heroBannerImageHash = "1234567890abcdef123456",
            ),
            aboutPage = StorefrontAboutPage(
                bodyMarkdown = "Welcome! ![Banner](/api/v1/images/fedcba9876543210fedcba)",
            ),
            termsPage = StorefrontTermsPage(),
            contactPage = StorefrontContactPage(),
        )
        val hashes = orchestrator.masterMirrorService.extractCmsImageHashes(config)
        assertEquals(
            setOf("abcdef0123456789abcdef", "1234567890abcdef123456", "fedcba9876543210fedcba"),
            hashes,
        )

        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("java.net.ConnectException: Connection refused"))
        assertTrue(orchestrator.catalogSyncService.isConnectivityFailure("SocketTimeoutException: Read timed out"))
        assertFalse(orchestrator.catalogSyncService.isConnectivityFailure("HTTP 400: Invalid price"))

        repository.saveListing(
            inventoryItemId = "item_99",
            storefrontListingId = "sf_99",
            sku = "COIN-0099",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            listingTitleOverride = "1887 Sovereign",
            payloadJson = "{}",
        )
        val label = orchestrator.eventProcessor.resolveHumanItemLabel(
            inventoryItemId = "item_99",
            payloadJson = null,
            sku = null,
        )
        assertTrue(label.contains("1887 Sovereign") || label.contains("COIN-0099"))
        testJob.cancelAndJoin()
    }

    @Test
    fun `SqliteWarehouseGateway delegates to locator imageLoader and rowMapper`() = runTest {
        val usedNames = mutableSetOf<String>()
        assertEquals("coins.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))
        assertEquals("coins_2.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))
        assertEquals("coins_3.db", warehouseGateway.locator.deduplicateSnapshotName("coins.db", usedNames))

        assertEquals(20261117, warehouseGateway.locator.parseDateNum("2026-11-17T10:15:00Z"))
        assertNull(warehouseGateway.locator.parseDateNum("invalid-date"))

        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
        assertTrue(isValidImageMagic(jpegBytes))
        assertFalse(isValidImageMagic(byteArrayOf(0x00, 0x01, 0x02, 0x03)))

        val imgFile = File(tempDir, "coin_photo.jpg")
        imgFile.writeBytes(jpegBytes)
        val loadedBytes = readConfinedImageFile(tempWhDb, "coin_photo.jpg")
        assertNotNull(loadedBytes)
        assertEquals(jpegBytes.toList(), loadedBytes.toList())
        assertNull(readConfinedImageFile(tempWhDb, "../outside.jpg"))

        DriverManager.getConnection("jdbc:sqlite:${tempWhDb.absolutePath}").use { conn ->
            val createdId = warehouseGateway.rowMapper.resolveOrCreateCountryId(conn, "United Kingdom")
            assertEquals("co_united_kingdom", createdId)
            val resolvedAgain = warehouseGateway.rowMapper.resolveOrCreateCountryId(conn, "united kingdom")
            assertEquals(createdId, resolvedAgain)
        }
    }
}
