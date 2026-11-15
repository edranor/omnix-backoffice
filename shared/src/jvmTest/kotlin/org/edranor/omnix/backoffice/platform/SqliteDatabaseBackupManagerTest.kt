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

package org.edranor.omnix.backoffice.platform

import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.ManagedBackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SqliteDatabaseBackupManagerTest {

    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private lateinit var backupDir: File
    private lateinit var managedDb: ManagedBackofficeDatabase
    private lateinit var repository: BackofficeRepository
    private lateinit var manager: SqliteDatabaseBackupManager

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("backoffice-backup-test").toFile()
        dbFile = File(tempDir, "backoffice.db")
        backupDir = File(tempDir, "backups")
        managedDb = BackofficeDatabaseFactory.createManagedDatabase(dbFile)
        repository = BackofficeRepository(managedDb.database)
        manager = SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = managedDb.driver!!,
            backupDir = backupDir,
        )
    }

    @After
    fun tearDown() {
        managedDb.close()
        tempDir.deleteRecursively()
    }

    private fun seedRichState() {
        repository.setSetting("storefront_url", "https://coins.example.com")
        repository.setSetting("storefront_token", "tok_live_secret")
        repository.saveListing(
            inventoryItemId = "inv_coin_1",
            storefrontListingId = "sf_lst_1",
            sku = "COIN-001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 145.0,
            currency = "GBP",
            payloadJson = """{"sku":"COIN-001"}""",
        )
        repository.upsertStorefrontCustomers(
            listOf(
                StorefrontCustomerDto(
                    id = "cust_1",
                    email = "collector@example.com",
                    name = "Alice Numismatist",
                    phone = "+44 7700 900111",
                    passwordHash = "scrypt:salt123:hash456",
                    emailVerified = true,
                    status = "ACTIVE",
                    invoiceRequested = true,
                    invoiceApproved = true,
                    abandonedLockCount = 1,
                    notes = "Preferred collector",
                    addresses = listOf(
                        StorefrontCustomerAddressDto(
                            id = "addr_1",
                            customerId = "cust_1",
                            label = "Home",
                            recipientName = "Alice Numismatist",
                            line1 = "1 Sovereign Way",
                            city = "London",
                            postcode = "EC2R 8AH",
                            countryCode = "GB",
                            countryName = "United Kingdom",
                            isDefault = true,
                        ),
                    ),
                    createdAt = "2026-11-01T10:00:00Z",
                    updatedAt = "2026-11-02T10:00:00Z",
                ),
            ),
        )
        repository.upsertStorefrontOrders(
            listOf(
                StorefrontOrderDto(
                    id = "ord_1",
                    orderNumber = "ORD-2026-0001",
                    customerId = "cust_1",
                    customerEmail = "collector@example.com",
                    customerName = "Alice Numismatist",
                    status = "DISPATCHED",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 145.0,
                    shippingOptionId = "uk_signed",
                    shippingLabel = "Royal Mail Signed For",
                    shippingAmount = 4.95,
                    taxAmount = 29.0,
                    taxLabel = "UK VAT (20%)",
                    totalAmount = 178.95,
                    currency = "GBP",
                    shippingAddressJson = """{"line1":"1 Sovereign Way","postcode":"EC2R 8AH"}""",
                    trackingNumber = "RM998877665GB",
                    createdAt = "2026-11-03T12:00:00Z",
                    updatedAt = "2026-11-04T12:00:00Z",
                    items = listOf(
                        StorefrontOrderItemDto(
                            id = "oi_1",
                            orderId = "ord_1",
                            inventoryItemId = "inv_coin_1",
                            listingId = "sf_lst_1",
                            sku = "COIN-001",
                            title = "1887 Victoria Crown",
                            price = 145.0,
                            currency = "GBP",
                            primaryImageHash = "abc123def4567890",
                        ),
                    ),
                ),
            ),
        )
        repository.saveStorefrontConfigSnapshot(
            StorefrontConfigPayload(
                branding = StorefrontBranding(
                    storeName = "Sovereign Rare Coins",
                    tagline = "Numismatics",
                    logoImageHash = "logo_hash_1234567890",
                ),
                aboutPage = StorefrontAboutPage(
                    headline = "About Us",
                    bodyMarkdown = "Hello ![Vault](/api/v1/images/inline_hash_1234567890)",
                ),
                contactPage = StorefrontContactPage(),
                termsPage = StorefrontTermsPage(),
            ),
        )
        repository.saveCmsAsset(
            hash = "logo_hash_1234567890",
            contentType = "image/png",
            data = byteArrayOf(1, 2, 3, 4, 5, 6),
        )
    }

    @Test
    fun testCreateAndValidateBackupInWalMode() = runTest {
        seedRichState()

        val exportFile = File(tempDir, "exported-backup.db")
        val createRes = manager.createBackup(exportFile.absolutePath)
        assertTrue(createRes.isSuccess, "Backup creation should succeed: ${createRes.exceptionOrNull()}")
        assertTrue(exportFile.exists() && exportFile.length() >= 4096L)

        val validationRes = manager.validateBackupFile(exportFile.absolutePath)
        assertTrue(validationRes.isSuccess)
        val validation = validationRes.getOrThrow()
        assertTrue(validation.isValid)
        assertEquals(1L, validation.listingCount)
        assertEquals(1L, validation.customerCount)
        assertEquals(1L, validation.orderCount)
        assertEquals(1L, validation.assetCount)

        // Exporting directly onto the live database path must be rejected
        val selfRes = manager.createBackup(dbFile.absolutePath)
        assertTrue(selfRes.isFailure)
    }

    @Test
    fun testValidateRejectsCorruptedAndWrongSchemaFiles() = runTest {
        val corrupted = File(tempDir, "corrupted.db")
        corrupted.writeBytes(ByteArray(8192) { 0x42 })
        val corruptedRes = manager.validateBackupFile(corrupted.absolutePath).getOrThrow()
        assertFalse(corruptedRes.isValid)

        val wrongSchema = File(tempDir, "wrong-schema.db")
        DriverManager.getConnection("jdbc:sqlite:${wrongSchema.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE other_app (id INTEGER PRIMARY KEY, val TEXT);")
                stmt.execute("INSERT INTO other_app (val) VALUES ('abc');")
            }
        }
        val wrongSchemaRes = manager.validateBackupFile(wrongSchema.absolutePath).getOrThrow()
        assertFalse(wrongSchemaRes.isValid)
        assertTrue(wrongSchemaRes.message.contains("missing core tables"))
    }

    @Test
    fun testLiveRestoreRecoversFullMasterStateAndCreatesSafetySnapshot() = runTest {
        seedRichState()
        val exportFile = File(tempDir, "known-good.db")
        assertTrue(manager.createBackup(exportFile.absolutePath).isSuccess)

        // Simulate catastrophic accidental wipe / corruption of live BackOffice tables
        repository.clearAllStorefrontRecords()
        assertEquals(0L, repository.countStorefrontCustomers())
        assertEquals(0L, repository.countStorefrontOrders())
        assertEquals(0L, repository.countCmsAssets())
        assertTrue(repository.getAllListings().isEmpty())

        // Live restore from backup
        val restoreRes = manager.restoreFromBackup(exportFile.absolutePath)
        assertTrue(restoreRes.isSuccess, "Restore failed: ${restoreRes.exceptionOrNull()}")

        // Safety snapshot captured in backups/
        val backups = manager.listLocalBackups()
        assertTrue(
            backups.any { it.fileName.startsWith("backoffice-pre-restore-") },
            "Pre-restore safety snapshot should exist in ${backups.map { it.fileName }}",
        )

        // Verify all tables & mirrors restored identically
        assertNotNull(repository.getListing("inv_coin_1"))
        val customers = repository.getAllStorefrontCustomers()
        assertEquals(1, customers.size)
        assertEquals("scrypt:salt123:hash456", customers[0].passwordHash)
        assertEquals(1, customers[0].addresses.size)
        assertEquals("EC2R 8AH", customers[0].addresses[0].postcode)

        val orders = repository.getAllStorefrontOrders()
        assertEquals(1, orders.size)
        assertEquals(29.0, orders[0].taxAmount, 0.001)
        assertEquals("UK VAT (20%)", orders[0].taxLabel)
        assertEquals(1, orders[0].items.size)
        assertEquals("COIN-001", orders[0].items[0].sku)

        val restoredCfg = repository.getStorefrontConfigSnapshot()
        assertNotNull(restoredCfg)
        assertEquals("Sovereign Rare Coins", restoredCfg.branding.storeName)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6), repository.getCmsAssetBytes("logo_hash_1234567890"))
    }

    @Test
    fun testEnsureDailyAutoBackupPrunesOlderAutoFiles() = runTest {
        seedRichState()
        backupDir.mkdirs()
        for (day in 1..18) {
            val f = File(backupDir, "backoffice-auto-2025-01-%02d.db".format(day))
            f.writeBytes(ByteArray(128))
        }

        val res = manager.ensureDailyAutoBackup(maxRetained = 14)
        assertTrue(res.isSuccess)
        assertNotNull(res.getOrNull())

        val remainingAuto = backupDir.listFiles()
            ?.filter { it.name.startsWith("backoffice-auto-") && it.name.endsWith(".db") }
            .orEmpty()
        assertEquals(14, remainingAuto.size)
        assertFalse(File(backupDir, "backoffice-auto-2025-01-01.db").exists())
        assertFalse(File(backupDir, "backoffice-auto-2025-01-05.db").exists())
    }

    @Test
    fun testCustomAutoBackupDirectoryAndScheduledIntervalAndRetention() = runTest {
        seedRichState()
        val customDir = File(tempDir, "custom-nas-backups")
        assertEquals(backupDir.absolutePath, manager.defaultAutoBackupDirectoryPath)

        manager.setAutoBackupDirectory(customDir.absolutePath)
        assertEquals(customDir.absolutePath, manager.autoBackupDirectoryPath)

        val firstRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(firstRes.isSuccess)
        val firstCreated = firstRes.getOrNull()
        assertNotNull(firstCreated)
        assertEquals(customDir.absolutePath, File(firstCreated.path).parentFile.absolutePath)

        // Within the 6h interval window, a second call does not create another file
        val secondRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(secondRes.isSuccess)
        assertEquals(null, secondRes.getOrNull())

        // Simulate the latest backup being 7 hours old with extra older auto-backups -> prunes to 2
        val createdFile = File(firstCreated.path)
        createdFile.setLastModified(System.currentTimeMillis() - (7L * 3_600_000L))
        File(customDir, "backoffice-auto-2025-01-01.db").writeBytes(ByteArray(128))
        File(customDir, "backoffice-auto-2025-01-02.db").writeBytes(ByteArray(128))

        val thirdRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(thirdRes.isSuccess)
        val remainingAuto = customDir.listFiles()
            ?.filter { it.name.startsWith("backoffice-auto-") && it.name.endsWith(".db") }
            .orEmpty()
        assertEquals(2, remainingAuto.size)

        // Passing null/blank resets back to default backupDir
        manager.setAutoBackupDirectory("")
        assertEquals(backupDir.absolutePath, manager.autoBackupDirectoryPath)
    }
}
