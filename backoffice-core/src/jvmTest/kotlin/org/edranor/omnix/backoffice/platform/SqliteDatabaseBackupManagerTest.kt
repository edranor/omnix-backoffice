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

import app.cash.sqldelight.db.QueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.database.ManagedBackofficeDatabase
import org.edranor.omnix.backoffice.database.PooledSqliteDriver
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.domain.StorefrontAboutPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontBranding
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontContactPage
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontTermsPage
import org.edranor.omnix.backoffice.warehouse.SqliteWarehouseGateway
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
    fun testCustomAutoBackupDirectoryRequiresEncryption() = runTest {
        seedRichState()
        val customDir = File(tempDir, "custom-offsite-unencrypted")
        manager.setAutoBackupDirectory(customDir.absolutePath)

        val res = manager.ensureScheduledAutoBackup(intervalHours = 24, maxRetained = 14)
        assertTrue(res.isFailure, "Custom off-site directory must fail when encryption is not configured")
        assertTrue(res.exceptionOrNull()?.message?.contains("encryption", ignoreCase = true) == true)
    }

    @Test
    fun testCustomAutoBackupDirectoryAndScheduledIntervalAndRetention() = runTest {
        seedRichState()
        val phrase = "amber-falcon-crown-mint-harbor-velvet-4821"
        val encCfg = OmnixBackupCrypto.generateKeyConfig(phrase.toCharArray(), kdfIterations = 100_000)
        manager.setEncryptionConfig(encCfg)

        val customDir = File(tempDir, "custom-nas-backups")
        assertEquals(backupDir.absolutePath, manager.defaultAutoBackupDirectoryPath)

        manager.setAutoBackupDirectory(customDir.absolutePath)
        assertEquals(customDir.absolutePath, manager.autoBackupDirectoryPath)

        val firstRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(firstRes.isSuccess, "Encrypted custom auto-backup failed: ${firstRes.exceptionOrNull()}")
        val firstCreated = firstRes.getOrNull()
        assertNotNull(firstCreated)
        assertTrue(firstCreated.isEncrypted)
        assertTrue(firstCreated.fileName.endsWith(".omnixbak"))
        assertEquals(customDir.absolutePath, File(firstCreated.path).parentFile.absolutePath)

        // Within the 6h interval window, a second call does not create another file
        val secondRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(secondRes.isSuccess)
        assertEquals(null, secondRes.getOrNull())

        // Simulate the latest backup being 7 hours old with extra older auto-backups -> prunes to 2
        val createdFile = File(firstCreated.path)
        createdFile.setLastModified(System.currentTimeMillis() - (7L * 3_600_000L))
        File(customDir, "backoffice-auto-2025-01-01.omnixbak").writeBytes(ByteArray(128))
        File(customDir, "backoffice-auto-2025-01-02.omnixbak").writeBytes(ByteArray(128))

        val thirdRes = manager.ensureScheduledAutoBackup(intervalHours = 6, maxRetained = 2)
        assertTrue(thirdRes.isSuccess)
        val remainingAuto = customDir.listFiles()
            ?.filter { it.name.startsWith("backoffice-auto-") && it.name.endsWith(".omnixbak") }
            .orEmpty()
        assertEquals(2, remainingAuto.size)

        // Passing null/blank resets back to default backupDir
        manager.setAutoBackupDirectory("")
        assertEquals(backupDir.absolutePath, manager.autoBackupDirectoryPath)
    }

    @Test
    fun testDisconnectedExternalDriveFallsBackLocallyAndCatchesUpOnReconnect() = runTest {
        seedRichState()
        val phrase = "cedar-compass-opal-ledger-7341"
        val encCfg = OmnixBackupCrypto.generateKeyConfig(phrase.toCharArray(), kdfIterations = 100_000)

        val usbDir = File(tempDir, "usb-drive-backups")
        var usbReachable = false

        val usbManager = SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = managedDb.driver!!,
            backupDir = backupDir,
            fileStoreIdProvider = { file ->
                if (file.absolutePath.startsWith(usbDir.absolutePath)) "USB_VOLUME" else "LOCAL_SSD"
            },
            directoryReachabilityProbe = { dir ->
                if (dir.absolutePath.startsWith(usbDir.absolutePath)) usbReachable else true
            },
        )
        usbManager.setEncryptionConfig(encCfg)
        usbManager.setAutoBackupDirectory(usbDir.absolutePath)

        // While unplugged, writes encrypted fallback snapshot into default backupDir without failing
        val offlineRes = usbManager.ensureScheduledAutoBackup(intervalHours = 24, maxRetained = 14)
        assertTrue(offlineRes.isSuccess, "Disconnected fallback should succeed: ${offlineRes.exceptionOrNull()}")
        val fallbackCreated = offlineRes.getOrNull()
        assertNotNull(fallbackCreated)
        assertTrue(fallbackCreated.isEncrypted)
        assertEquals(backupDir.absolutePath, File(fallbackCreated.path).parentFile.absolutePath)
        assertFalse(usbDir.exists())

        val disconnectedHealth = usbManager.computeBackupHealth()
        assertEquals("DISCONNECTED", disconnectedHealth.offPcStatus)

        // Reconnect USB drive -> auto-catchup copies latest encrypted .omnixbak to usbDir
        usbReachable = true
        val reconnectRes = usbManager.ensureScheduledAutoBackup(intervalHours = 24, maxRetained = 14)
        assertTrue(reconnectRes.isSuccess, "Reconnect catch-up failed: ${reconnectRes.exceptionOrNull()}")
        val syncedOnUsb = usbDir.listFiles()?.filter { it.name.endsWith(".omnixbak") }.orEmpty()
        assertEquals(1, syncedOnUsb.size)
        assertEquals(fallbackCreated.fileName, syncedOnUsb.single().name)

        val onlineHealth = usbManager.computeBackupHealth()
        assertEquals("GREEN", onlineHealth.offPcStatus)
    }

    @Test
    fun testFullSuiteEncryptedBackupAndDualRestoreWithFreshMachineKeyRecovery() = runTest {
        seedRichState()
        val whDir = File(tempDir, "warehouse-live").apply { mkdirs() }
        val whDbFile = File(whDir, "coins.db")
        DriverManager.getConnection("jdbc:sqlite:${whDbFile.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA journal_mode = WAL;")
                stmt.execute("CREATE TABLE coin_catalog (id TEXT PRIMARY KEY, title TEXT NOT NULL);")
                stmt.execute("INSERT INTO coin_catalog (id, title) VALUES ('c1', '1887 Double Florin');")
            }
        }
        val whGateway = SqliteWarehouseGateway(explicitDatabasePath = whDbFile.absolutePath)

        val phrase = "harbor-emerald-lantern-scroll-9102"
        val encCfg = OmnixBackupCrypto.generateKeyConfig(phrase.toCharArray(), kdfIterations = 100_000)

        val suiteManager = SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = managedDb.driver!!,
            backupDir = backupDir,
            warehouseGateway = whGateway,
        )
        suiteManager.setEncryptionConfig(encCfg)

        val suiteArchive = File(tempDir, "fair-suite.omnixbak")
        val createRes = suiteManager.createBackup(
            destinationPath = suiteArchive.absolutePath,
            encrypt = true,
            includeWarehouseDatabases = true,
        )
        assertTrue(createRes.isSuccess, "Suite backup creation failed: ${createRes.exceptionOrNull()}")
        val info = createRes.getOrThrow()
        assertTrue(info.isEncrypted)
        assertEquals("FULL_SUITE", info.bundleType)
        assertEquals(listOf("coins.db"), info.warehouseDbNames)

        // Validate header without passphrase
        val headerVal = suiteManager.validateBackupFile(suiteArchive.absolutePath).getOrThrow()
        assertTrue(headerVal.isValid)
        assertTrue(headerVal.requiresPassphrase)
        assertEquals("FULL_SUITE", headerVal.bundleType)
        assertEquals(listOf("coins.db"), headerVal.warehouseDbNames)

        // Simulate fresh machine DB without local encryption config or data
        val freshDir = File(tempDir, "fresh-machine").apply { mkdirs() }
        val freshDbFile = File(freshDir, "backoffice.db")
        val freshManaged = BackofficeDatabaseFactory.createManagedDatabase(freshDbFile)
        val freshRepo = BackofficeRepository(freshManaged.database)
        val freshWhDir = File(freshDir, "OmnixDatabases").apply { mkdirs() }
        val preExistingWh = File(freshWhDir, "coins.db")
        DriverManager.getConnection("jdbc:sqlite:${preExistingWh.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE stale (x TEXT);")
                stmt.execute("INSERT INTO stale (x) VALUES ('old');")
            }
        }

        try {
            val freshManager = SqliteDatabaseBackupManager(
                dbFile = freshDbFile,
                driver = freshManaged.driver!!,
                backupDir = File(freshDir, "backups"),
            )
            // Wrong passphrase fails
            val badRestore = freshManager.restoreFromBackup(
                backupPath = suiteArchive.absolutePath,
                passphrase = "wrong-passphrase".toCharArray(),
                restoreWarehouseDatabases = true,
                warehouseRestoreTargetDir = freshWhDir.absolutePath,
            )
            assertTrue(badRestore.isFailure)

            // Correct passphrase restores both BackOffice and Warehouse DB + recovers encryption config
            val goodRestore = freshManager.restoreFromBackup(
                backupPath = suiteArchive.absolutePath,
                passphrase = phrase.toCharArray(),
                restoreWarehouseDatabases = true,
                warehouseRestoreTargetDir = freshWhDir.absolutePath,
            )
            assertTrue(goodRestore.isSuccess, "Suite restore failed: ${goodRestore.exceptionOrNull()}")
            val restoreStats = goodRestore.getOrThrow()
            assertEquals("FULL_SUITE", restoreStats.bundleType)
            assertEquals(1, restoreStats.restoredWarehouseFiles.size)
            assertNotNull(restoreStats.recoveredEncryptionConfig)
            assertEquals(encCfg.keyFingerprint, restoreStats.recoveredEncryptionConfig.keyFingerprint)

            assertNotNull(freshRepo.getListing("inv_coin_1"))
            assertEquals(1L, freshRepo.countStorefrontCustomers())

            // Verify restored warehouse DB contains original coin row
            DriverManager.getConnection("jdbc:sqlite:${preExistingWh.absolutePath}").use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.executeQuery("SELECT title FROM coin_catalog WHERE id = 'c1';").use { rs ->
                        assertTrue(rs.next())
                        assertEquals("1887 Double Florin", rs.getString(1))
                    }
                }
            }
        } finally {
            freshManaged.close()
        }
    }

    @Test
    fun testStorageTopologyClassificationAndSplitBackupHealth() = runTest {
        seedRichState()
        val extDir = File(tempDir, "usb-mount")
        val topoManager = SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = managedDb.driver!!,
            backupDir = backupDir,
            fileStoreIdProvider = { f ->
                if (f.absolutePath.startsWith(extDir.absolutePath)) "EXT_DISK" else "ROOT_DISK"
            },
            directoryReachabilityProbe = { true },
        )

        assertEquals(BackupStorageTopology.DEFAULT_LOCAL_APPDATA, topoManager.classifyDirectoryTopology(null))
        assertEquals(
            BackupStorageTopology.CLOUD_SYNCED_FOLDER,
            topoManager.classifyDirectoryTopology(File(tempDir, "OneDrive/OmnixBackups").absolutePath),
        )
        assertEquals(
            BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME,
            topoManager.classifyDirectoryTopology(extDir.absolutePath),
        )
        assertEquals(
            BackupStorageTopology.SAME_VOLUME_LOCAL,
            topoManager.classifyDirectoryTopology(File(tempDir, "local-copy").absolutePath),
        )

        // Default local snapshot only -> local OK, off-PC AMBER
        assertTrue(topoManager.createSafetySnapshot("backoffice-manual").isSuccess)
        val localOnlyHealth = topoManager.computeBackupHealth()
        assertEquals("OK", localOnlyHealth.localSnapshotStatus)
        assertEquals("AMBER", localOnlyHealth.offPcStatus)

        // Recent Storefront Vault upload turns off-PC health GREEN
        val vaultHealth = topoManager.computeBackupHealth(vaultLastUploadedEpochMs = System.currentTimeMillis())
        assertEquals("GREEN", vaultHealth.offPcStatus)
    }

    @Test
    fun testDefaultUnencryptedAutoBackupIgnoresWarehouseSuiteBundling() = runTest {
        seedRichState()
        val whDir = File(tempDir, "wh-dbs").apply { mkdirs() }
        val whDbFile = File(whDir, "stamps.db")
        DriverManager.getConnection("jdbc:sqlite:${whDbFile.absolutePath}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("CREATE TABLE stamp_catalog (id TEXT PRIMARY KEY);")
                stmt.execute("INSERT INTO stamp_catalog (id) VALUES ('s1');")
            }
        }
        val whGateway = SqliteWarehouseGateway(explicitDatabasePath = whDbFile.absolutePath)
        val guardManager = SqliteDatabaseBackupManager(
            dbFile = dbFile,
            driver = managedDb.driver!!,
            backupDir = backupDir,
            warehouseGateway = whGateway,
        )

        val autoRes = guardManager.ensureScheduledAutoBackup(
            intervalHours = 24,
            maxRetained = 14,
            includeWarehouseDatabases = true,
        )
        assertTrue(autoRes.isSuccess, "Default unencrypted auto-backup failed: ${autoRes.exceptionOrNull()}")
        val info = autoRes.getOrNull()
        assertNotNull(info)
        assertTrue(info.fileName.endsWith(".db"))
        assertFalse(info.isEncrypted)
        assertEquals("BACKOFFICE_ONLY", info.bundleType)

        val createdFile = File(info.path)
        assertFalse(OmnixBackupCrypto.isZipFile(createdFile))
        val valRes = guardManager.validateBackupFile(createdFile.absolutePath).getOrThrow()
        assertTrue(valRes.isValid)

        val invalidSuiteToDb = guardManager.createBackup(
            destinationPath = File(tempDir, "invalid-suite.db").absolutePath,
            encrypt = false,
            includeWarehouseDatabases = true,
        )
        assertTrue(invalidSuiteToDb.isFailure)
        assertTrue(invalidSuiteToDb.exceptionOrNull()?.message?.contains(".zip", ignoreCase = true) == true)
    }

    @Test
    fun testLiveRestoreSerializesWithPooledDriverAndNeverExposesUnwrappedSecrets() = runBlocking {
        seedRichState()
        val passphrase = "test-recovery-passphrase-2026".toCharArray()
        val encCfg = OmnixBackupCrypto.generateKeyConfig(
            passphrase = passphrase.copyOf(),
            encryptLocalSnapshots = true,
            kdfIterations = 100_000,
        )
        repository.saveBackupEncryptionConfig(encCfg)
        manager.setEncryptionConfig(encCfg)

        val encryptedBackup = File(tempDir, "concurrent-restore.omnixbak")
        val createRes = manager.createBackup(
            destinationPath = encryptedBackup.absolutePath,
            encrypt = true,
            includeWarehouseDatabases = false,
        )
        assertTrue(createRes.isSuccess, "Encrypted backup failed: ${createRes.exceptionOrNull()}")

        // Overwrite live state before restoring
        repository.clearAllStorefrontRecords()
        repository.setSetting("storefront_token", "tok_wiped_temp")

        val driver = managedDb.driver as PooledSqliteDriver
        val keepHammering = java.util.concurrent.atomic.AtomicBoolean(true)
        val sawPlaintextSecretRow = java.util.concurrent.atomic.AtomicBoolean(false)
        val workerErrors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

        // Hammer the live PooledSqliteDriver concurrently while restore runs
        val readers = (1..4).map {
            launch(Dispatchers.IO) {
                while (keepHammering.get()) {
                    try {
                        val rawStored = driver.executeQuery(
                            identifier = null,
                            sql = "SELECT value FROM backoffice_settings WHERE key = 'storefront_token';",
                            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null) },
                            parameters = 0,
                        ).value
                        if (!rawStored.isNullOrEmpty() && !rawStored.startsWith("enc:bo1:")) {
                            sawPlaintextSecretRow.set(true)
                        }
                        repository.getAllListings()
                    } catch (t: Throwable) {
                        workerErrors.add(t)
                    }
                }
            }
        }

        val restoreRes = try {
            manager.restoreFromBackup(
                backupPath = encryptedBackup.absolutePath,
                passphrase = passphrase.copyOf(),
                restoreWarehouseDatabases = false,
                warehouseRestoreTargetDir = null,
            )
        } finally {
            keepHammering.set(false)
            readers.forEach { it.join() }
            passphrase.fill('\u0000')
        }

        assertTrue(restoreRes.isSuccess, "Concurrent restore failed: ${restoreRes.exceptionOrNull()}")
        assertTrue(workerErrors.isEmpty(), "Concurrent pooled readers hit errors during restore: $workerErrors")
        assertFalse(
            sawPlaintextSecretRow.get(),
            "Concurrent reader observed unwrapped plaintext secret mid-restore",
        )
        assertEquals("tok_live_secret", repository.getSetting("storefront_token"))
        assertNotNull(repository.getListing("inv_coin_1"))
        assertEquals(0, driver.activeConnectionCount)
        assertTrue(driver.idleConnectionCount <= PooledSqliteDriver.DEFAULT_MAX_POOL_SIZE)

        val fkEnabled = driver.executeQuery(
            identifier = null,
            sql = "PRAGMA foreign_keys;",
            mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
            parameters = 0,
        ).value
        assertEquals(1L, fkEnabled, "PRAGMA foreign_keys must remain ON after live restore")
    }
}
