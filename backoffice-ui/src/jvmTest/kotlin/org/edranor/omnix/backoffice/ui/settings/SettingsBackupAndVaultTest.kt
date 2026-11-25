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

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabaseFactory
import org.edranor.omnix.backoffice.platform.BackupEncryptionConfig
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.SqliteDatabaseBackupManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsBackupAndVaultTest : SettingsViewModelTestBase() {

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
            while ((viewModel.backupVaultState.value.isRebuildingStorefront || viewModel.feedbackState.value.feedbackMessage == null || viewModel.feedbackState.value.feedbackMessage?.contains("Rebuilding") == true) && attempts++ < 80) {
                advanceUntilIdle()
                Thread.sleep(25)
            }

            assertFalse(viewModel.feedbackState.value.isError, "Rebuild failed: ${viewModel.feedbackState.value.feedbackMessage}")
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

            backupVm.saveAutoBackupSettings(
                enabled = true,
                customDirectory = regularFile.absolutePath,
                intervalHours = 12,
                maxRetained = 30,
            )
            advanceUntilIdle()
            assertTrue(backupVm.feedbackState.value.isError)
            assertEquals(0, scheduledCalls)

            backupVm.saveAutoBackupSettings(
                enabled = true,
                customDirectory = customDir.absolutePath,
                intervalHours = 12,
                maxRetained = 30,
            )
            advanceUntilIdle()
            assertTrue(backupVm.backupVaultState.value.showEncryptionSetupPrompt)
            assertTrue(backupVm.backupVaultState.value.pendingEncryptionAction is PendingBackupEncryptionAction.SaveAutoBackup)
            assertEquals(0, scheduledCalls)
            assertEquals(defaultDir, currentDir)

            backupVm.setupBackupEncryption(
                passphrase = "correct-horse-battery-staple",
                kdfIterations = 100_000,
            )
            advanceUntilIdle()
            assertFalse(backupVm.feedbackState.value.isError, "Unexpected error: ${backupVm.feedbackState.value.feedbackMessage}")
            assertFalse(backupVm.backupVaultState.value.showEncryptionSetupPrompt)
            assertTrue(backupVm.backupVaultState.value.isBackupEncryptionConfigured)
            assertEquals(customDir.absolutePath, currentDir)
            assertEquals(1, scheduledCalls)
            assertEquals(12, lastInterval)
            assertEquals(30, lastMaxRetained)
            assertEquals("true", repository.getSetting("auto_backup_enabled"))
            assertEquals(customDir.absolutePath, repository.getSetting("auto_backup_dir"))
            assertEquals("12", repository.getSetting("auto_backup_interval_hours"))
            assertEquals("30", repository.getSetting("auto_backup_max_retained"))

            backupVm.saveAutoBackupSettings(
                enabled = false,
                customDirectory = "",
                intervalHours = 168,
                maxRetained = 60,
            )
            advanceUntilIdle()
            assertFalse(backupVm.feedbackState.value.isError)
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
            while (vm.backupVaultState.value.pendingUnencryptedExportWarning == null && warnWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }

            val warning = vm.backupVaultState.value.pendingUnencryptedExportWarning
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
            while ((vm.backupVaultState.value.isBackingUpDatabase || vm.backupVaultState.value.pendingUnencryptedExportWarning != null) && exportWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            assertFalse(vm.feedbackState.value.isError, "Forced unencrypted export failed: ${vm.feedbackState.value.feedbackMessage}")
            assertEquals(null, vm.backupVaultState.value.pendingUnencryptedExportWarning)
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

            vm.setStorefrontVaultEnabled(true)
            advanceUntilIdle()
            assertTrue(vm.backupVaultState.value.showEncryptionSetupPrompt)
            assertFalse(vm.backupVaultState.value.storefrontVaultEnabled)

            val phrase = "vault-recovery-passphrase-2026"
            vm.setupBackupEncryption(passphrase = phrase, kdfIterations = 100_000)
            var setupWait = 0
            while ((vm.backupVaultState.value.isSettingUpEncryption || !vm.backupVaultState.value.storefrontVaultEnabled) && setupWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            assertTrue(vm.backupVaultState.value.storefrontVaultEnabled)

            vm.uploadToStorefrontVaultNow()
            var uploadWait = 0
            while ((vm.backupVaultState.value.isUploadingToVault || (storedVaultBytes == null && !vm.feedbackState.value.isError)) && uploadWait++ < 120) {
                advanceUntilIdle()
                Thread.sleep(20)
            }
            advanceUntilIdle()
            assertFalse(vm.feedbackState.value.isError, "Vault upload failed: ${vm.feedbackState.value.feedbackMessage}")
            val uploaded = storedVaultBytes
            assertNotNull(uploaded)
            assertTrue(uploaded.size > 16)
            assertEquals("OMNIXBAK", uploaded.copyOfRange(0, 8).decodeToString())
            assertEquals("GREEN", vm.backupVaultState.value.backupHealth.offPcStatus)

            vaultRepo.clearAllStorefrontRecords()
            vaultRepo.setSetting("warehouse_db_path", "/wiped/placeholder.db")
            vaultRepo.setSetting("storefront_url", "https://stale.example")
            vm.loadSettings(preserveFeedback = false)
            var wipeLoadWait = 0
            while (vm.connectivityState.value.warehouseDbPath != "/wiped/placeholder.db" && wipeLoadWait++ < 80) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            assertEquals("/wiped/placeholder.db", vm.connectivityState.value.warehouseDbPath)
            assertTrue(vaultRepo.getAllListings().isEmpty())

            vm.restoreFromStorefrontVault(url = vaultUrl, token = "omnix_sk_test_vault_token", passphrase = phrase)
            var restoreWait = 0
            while ((vm.backupVaultState.value.isRestoringFromVault || (vaultRepo.getListing("inv_vault_1") == null && !vm.feedbackState.value.isError) || vm.connectivityState.value.warehouseDbPath != "/restored/omnix-coins.db") && restoreWait++ < 120) {
                advanceUntilIdle()
                Thread.sleep(20)
            }
            advanceUntilIdle()
            assertFalse(vm.feedbackState.value.isError, "Vault restore failed: ${vm.feedbackState.value.feedbackMessage}")
            assertNotNull(vaultRepo.getListing("inv_vault_1"))
            assertEquals(vaultUrl, vm.connectivityState.value.storefrontUrl)
            assertEquals("/restored/omnix-coins.db", vm.connectivityState.value.warehouseDbPath)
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
            assertFalse(viewModel.feedbackState.value.isError)
            assertFalse(viewModel.driftAndArchiveState.value.isImportingArchive)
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

            assertFalse(viewModel.feedbackState.value.isError)
            assertFalse(viewModel.driftAndArchiveState.value.isExportingShopData)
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

    @Test
    fun testResetPreResetSafetyBackupSuccessFailureAndOptOut() = runTest(testDispatcher) {
        var failSnapshot = true
        var snapshotCalls = 0
        val fakeBackup = object : org.edranor.omnix.backoffice.platform.DatabaseBackupController {
            override val databasePath: String = "/tmp/omnix-backoffice.db"
            override val defaultAutoBackupDirectoryPath: String = "/tmp/omnix-default-backups"
            override val autoBackupDirectoryPath: String = "/tmp/omnix-default-backups"
            override fun setAutoBackupDirectory(directoryPath: String?) {}
            override fun setEncryptionConfig(config: org.edranor.omnix.backoffice.platform.BackupEncryptionConfig?) {}
            override fun getEncryptionConfig(): org.edranor.omnix.backoffice.platform.BackupEncryptionConfig? = null
            override suspend fun createBackup(destinationPath: String) =
                Result.failure<org.edranor.omnix.backoffice.platform.BackupFileInfo>(UnsupportedOperationException())
            override suspend fun ensureDailyAutoBackup(maxRetained: Int) =
                Result.success<org.edranor.omnix.backoffice.platform.BackupFileInfo?>(null)
            override suspend fun createSafetySnapshot(prefix: String): Result<org.edranor.omnix.backoffice.platform.BackupFileInfo> {
                snapshotCalls++
                return if (failSnapshot) {
                    Result.failure(IllegalStateException("Disk full"))
                } else {
                    Result.success(
                        org.edranor.omnix.backoffice.platform.BackupFileInfo(
                            path = "/tmp/omnix-default-backups/$prefix-2026-11-25.db",
                            fileName = "$prefix-2026-11-25.db",
                            sizeBytes = 4096L,
                            modifiedAtEpochMillis = 1_763_200_000_000L,
                            isAutomatic = false,
                        ),
                    )
                }
            }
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

        repository.saveListing(
            inventoryItemId = "item_coin_1",
            storefrontListingId = "store_1",
            sku = "COIN-10001",
            targetChannel = "DIRECT",
            listingStatus = "ACTIVE",
            askingPrice = 120.0,
            payloadJson = "{}",
        )

        // 1. Failing pre-reset safety backup aborts reset without wiping listings
        backupVm.resetStorefrontAndBackoffice(createSafetyBackup = true)
        advanceUntilIdle()
        assertEquals(1, snapshotCalls)
        assertTrue(backupVm.feedbackState.value.isError)
        assertTrue(backupVm.feedbackState.value.feedbackMessage?.contains("Reset aborted: pre-reset safety backup failed (Disk full)") == true)
        assertEquals(1, repository.getAllListings().size)
        assertFalse(fakeWarehouse.clearedAllTracking)

        // 2. Successful pre-reset safety backup surfaces filename and completes reset
        failSnapshot = false
        backupVm.resetStorefrontAndBackoffice(createSafetyBackup = true)
        var attempts = 0
        while (backupVm.feedbackState.value.feedbackMessage?.contains("Storefront reset complete") != true && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }
        advanceUntilIdle()
        assertEquals(2, snapshotCalls)
        assertFalse(backupVm.feedbackState.value.isError)
        assertTrue(backupVm.feedbackState.value.feedbackMessage?.contains("Safety backup saved: backoffice-pre-reset-2026-11-25.db") == true)
        assertTrue(repository.getAllListings().isEmpty())
        assertTrue(fakeWarehouse.clearedAllTracking)

        // 3. Opting out skips safety backup even when it would fail
        failSnapshot = true
        var optOutComplete = false
        backupVm.resetStorefrontAndBackoffice(createSafetyBackup = false, onResetComplete = { optOutComplete = true })
        attempts = 0
        while (!optOutComplete && attempts++ < 50) {
            advanceUntilIdle()
            Thread.sleep(20)
        }
        advanceUntilIdle()
        assertTrue(optOutComplete)
        assertEquals(2, snapshotCalls)
        assertFalse(backupVm.feedbackState.value.isError)
        assertTrue(backupVm.feedbackState.value.feedbackMessage?.contains("Storefront reset complete") == true)
        assertFalse(backupVm.feedbackState.value.feedbackMessage?.contains("Safety backup saved:") == true)
    }
}
