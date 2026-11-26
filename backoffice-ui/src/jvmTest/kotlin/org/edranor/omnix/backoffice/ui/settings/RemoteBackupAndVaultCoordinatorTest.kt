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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.export.ShopExportBytesResult
import org.edranor.omnix.backoffice.platform.BackupExportPayload
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DaemonBackupConfigInfo
import org.edranor.omnix.backoffice.platform.createBackupEncryptionConfig
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.VaultSnapshotStatusDto
import org.edranor.omnix.backoffice.storefront.domain.VaultUploadExecutionResult
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteBackupAndVaultCoordinatorTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var apiClient: StorefrontApiClient
    private lateinit var clientTempDir: File

    private val remoteCapabilities = ClientCapabilities(
        isRemoteEngine = true,
        supportsLocalPrinters = true,
        supportsAirPrint = false,
        supportsLocalOmnixDesktop = true,
        supportsDirectFileSave = true,
    )

    private class RecordingRemoteEngine(
        private val delegate: BackofficeEngine,
    ) : BackofficeEngine by delegate {
        var daemonConfigInfo = DaemonBackupConfigInfo(
            databasePath = "/srv/omnix/backoffice.db",
            autoBackupDirectoryPath = "/srv/omnix/backups",
            defaultAutoBackupDirectoryPath = "/srv/omnix/backups",
            isBackupManagerAvailable = true,
        )
        val daemonSnapshots = mutableListOf(
            BackupFileInfo(
                path = "/srv/omnix/backups/backoffice-auto-20261126.omnixbak",
                fileName = "backoffice-auto-20261126.omnixbak",
                sizeBytes = 4096L,
                modifiedAtEpochMillis = 1_700_000_000_000L,
                isAutomatic = true,
                isEncrypted = true,
            ),
        )
        val safetySnapshotPrefixes = mutableListOf<String>()
        var exportBackupBytesCalls = 0
        var lastValidateDaemonPath: String? = null
        var lastRestoreDaemonPath: String? = null
        var lastValidateBytesFileName: String? = null
        var lastValidateBytes: ByteArray? = null
        var lastRestoreBytesFileName: String? = null
        var lastRestoreBytes: ByteArray? = null
        var lastRestorePassphrase: String? = null
        var lastVaultUploadTarget: Pair<String, String>? = null
        var lastVaultRestoreArgs: Triple<String, String, String>? = null
        var exportShopZipCalls = 0
        var recordedExternalEncryptedEpochMs: Long? = null

        override suspend fun getDaemonBackupConfigInfo(): DaemonBackupConfigInfo = daemonConfigInfo

        override suspend fun listDaemonBackups(): List<BackupFileInfo> = daemonSnapshots.toList()

        override suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> {
            safetySnapshotPrefixes += prefix
            val created = BackupFileInfo(
                path = "/srv/omnix/backups/$prefix-20261126.db",
                fileName = "$prefix-20261126.db",
                sizeBytes = 8192L,
                modifiedAtEpochMillis = 1_700_000_100_000L,
                isAutomatic = false,
                isEncrypted = false,
            )
            daemonSnapshots.add(0, created)
            return Result.success(created)
        }

        override suspend fun exportBackupBytes(
            encrypt: Boolean,
            includeWarehouseDatabases: Boolean,
        ): Result<BackupExportPayload> {
            exportBackupBytesCalls++
            val bytes = if (encrypt) "OMNIXBAK-ENCRYPTED-BYTES".encodeToByteArray() else "SQLite format 3\u0000".encodeToByteArray()
            return Result.success(
                BackupExportPayload(
                    info = BackupFileInfo(
                        path = "/tmp/daemon-temp.omnixbak",
                        fileName = if (encrypt) "backoffice-backup.omnixbak" else "backoffice-backup.db",
                        sizeBytes = bytes.size.toLong(),
                        modifiedAtEpochMillis = 1_700_000_200_000L,
                        isAutomatic = false,
                        isEncrypted = encrypt,
                        bundleType = if (includeWarehouseDatabases) "FULL_SUITE" else "BACKOFFICE_ONLY",
                    ),
                    bytes = bytes,
                ),
            )
        }

        override suspend fun recordExternalEncryptedBackupEpochMs(epochMs: Long) {
            recordedExternalEncryptedEpochMs = epochMs
            delegate.recordExternalEncryptedBackupEpochMs(epochMs)
        }

        override suspend fun validateDaemonBackup(backupPath: String): Result<BackupValidationResult> {
            lastValidateDaemonPath = backupPath
            return Result.success(
                BackupValidationResult(
                    isValid = true,
                    message = "Valid daemon snapshot",
                    listingCount = 12L,
                    customerCount = 4L,
                    orderCount = 3L,
                    isEncrypted = backupPath.endsWith(".omnixbak"),
                    requiresPassphrase = backupPath.endsWith(".omnixbak"),
                ),
            )
        }

        override suspend fun restoreFromDaemonBackup(
            backupPath: String,
            passphrase: String?,
            restoreWarehouseDatabases: Boolean,
            warehouseRestoreTargetDir: String?,
        ): Result<BackupValidationResult> {
            lastRestoreDaemonPath = backupPath
            lastRestorePassphrase = passphrase
            return Result.success(
                BackupValidationResult(
                    isValid = true,
                    message = "Restored daemon snapshot",
                    listingCount = 12L,
                    customerCount = 4L,
                    orderCount = 3L,
                ),
            )
        }

        override suspend fun validateBackupBytes(fileName: String, bytes: ByteArray): Result<BackupValidationResult> {
            lastValidateBytesFileName = fileName
            lastValidateBytes = bytes
            return Result.success(
                BackupValidationResult(
                    isValid = true,
                    message = "Valid uploaded backup bytes",
                    listingCount = 7L,
                    customerCount = 2L,
                    orderCount = 1L,
                    isEncrypted = true,
                    requiresPassphrase = true,
                ),
            )
        }

        override suspend fun restoreFromBackupBytes(
            fileName: String,
            bytes: ByteArray,
            passphrase: String?,
            restoreWarehouseDatabases: Boolean,
            warehouseRestoreTargetDir: String?,
        ): Result<BackupValidationResult> {
            lastRestoreBytesFileName = fileName
            lastRestoreBytes = bytes
            lastRestorePassphrase = passphrase
            return Result.success(
                BackupValidationResult(
                    isValid = true,
                    message = "Restored uploaded backup bytes",
                    listingCount = 7L,
                    customerCount = 2L,
                    orderCount = 1L,
                ),
            )
        }

        override suspend fun uploadBackupToStorefrontVault(
            baseUrl: String,
            token: String,
        ): Result<VaultUploadExecutionResult> {
            lastVaultUploadTarget = baseUrl to token
            return Result.success(
                VaultUploadExecutionResult(
                    sizeBytes = 16_384L,
                    sha256Hex = "abc123",
                    keyFingerprint = "KEY-FP-01",
                    uploadedAtEpochMs = 1_700_000_300_000L,
                    remoteStatus = VaultSnapshotStatusDto(
                        available = true,
                        snapshotCount = 2,
                        sizeBytes = 16_384L,
                        sha256 = "abc123",
                        keyFingerprint = "KEY-FP-01",
                    ),
                ),
            )
        }

        override suspend fun restoreFromStorefrontVault(
            baseUrl: String,
            token: String,
            passphrase: String,
        ): Result<BackupValidationResult> {
            lastVaultRestoreArgs = Triple(baseUrl, token, passphrase)
            return Result.success(
                BackupValidationResult(
                    isValid = true,
                    message = "Restored from vault",
                    listingCount = 9L,
                    customerCount = 5L,
                    orderCount = 6L,
                ),
            )
        }

        override suspend fun exportShopDataZipBytes(includeImages: Boolean): Result<ShopExportBytesResult> {
            exportShopZipCalls++
            return Result.success(
                ShopExportBytesResult(
                    fileName = "omnix_shop_export_20261126.zip",
                    zipBytes = "PK\u0003\u0004MOCK_ZIP_PAYLOAD".encodeToByteArray(),
                    productCount = 3,
                    customerCount = 2,
                    orderCount = 1,
                    pageCount = 4,
                    imageCount = 0,
                    filesWritten = listOf("ocf_shop_export.json", "products.csv"),
                ),
            )
        }
    }

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        repository = BackofficeRepository(BackofficeDatabase(driver))
        apiClient = StorefrontApiClient()
        clientTempDir = Files.createTempDirectory("omnix-remote-ui-test-").toFile()
    }

    @After
    fun tearDown() {
        apiClient.close()
        clientTempDir.deleteRecursively()
    }

    @Test
    fun `remote thin client loads daemon backups, creates snapshot, exports bytes, and restores both client and daemon backups without backupController`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val localEngine = LocalBackofficeEngine(repository = repository, apiClient = apiClient)
        val engine = RecordingRemoteEngine(localEngine)

        val encCfg = createBackupEncryptionConfig("test-recovery-phrase".toCharArray(), kdfIterations = 10_000)
        repository.saveBackupEncryptionConfig(encCfg)

        val vm = SettingsViewModel(
            engine = engine,
            scope = scope,
            backupController = null,
            capabilities = remoteCapabilities,
        )
        try {
            advanceUntilIdle()

            // 1. Daemon config info and snapshots are populated without local backupController
            assertEquals("/srv/omnix/backoffice.db", vm.backupVaultState.value.databasePath)
            assertEquals("/srv/omnix/backups", vm.backupVaultState.value.autoBackupDirPath)
            assertEquals(1, vm.backupVaultState.value.localBackups.size)

            // 2. Quick Snapshot runs on daemon via RPC
            vm.createQuickLocalSnapshot()
            advanceUntilIdle()
            assertEquals(listOf("backoffice-manual"), engine.safetySnapshotPrefixes)
            assertEquals(2, vm.backupVaultState.value.localBackups.size)
            assertFalse(vm.feedbackState.value.isError)

            // 3. Export Backup downloads bytes via RPC and saves to client filesystem
            val clientExportFile = File(clientTempDir, "exported-copy.omnixbak")
            vm.exportDatabaseBackup(
                destinationPath = clientExportFile.absolutePath,
                encrypt = true,
                includeWarehouseDatabases = false,
            )
            advanceUntilIdle()
            assertEquals(1, engine.exportBackupBytesCalls)
            assertTrue(clientExportFile.isFile)
            assertContentEquals("OMNIXBAK-ENCRYPTED-BYTES".encodeToByteArray(), clientExportFile.readBytes())
            assertEquals(1_700_000_200_000L, engine.recordedExternalEncryptedEpochMs)
            assertFalse(vm.feedbackState.value.isError)

            // 4. Client-picked restore reads client file bytes and uploads via validateBackupBytes / restoreFromBackupBytes
            vm.prepareRestoreBackup(clientExportFile.absolutePath, isDaemonHostedSnapshot = false)
            advanceUntilIdle()
            assertEquals("exported-copy.omnixbak", engine.lastValidateBytesFileName)
            assertContentEquals(clientExportFile.readBytes(), engine.lastValidateBytes)
            val clientPending = vm.backupVaultState.value.pendingRestoreInspection
            assertNotNull(clientPending)
            assertFalse(clientPending.isDaemonHostedSnapshot)

            vm.restoreDatabaseFromBackup(
                backupPath = clientPending.backupPath,
                passphrase = "test-recovery-phrase",
                isDaemonHostedSnapshot = clientPending.isDaemonHostedSnapshot,
            )
            advanceUntilIdle()
            assertEquals("exported-copy.omnixbak", engine.lastRestoreBytesFileName)
            assertEquals("test-recovery-phrase", engine.lastRestorePassphrase)
            assertFalse(vm.feedbackState.value.isError)

            // 5. Daemon-hosted snapshot restore uses validateDaemonBackup / restoreFromDaemonBackup (never reads client disk)
            val daemonSnapPath = "/srv/omnix/backups/backoffice-auto-20261126.omnixbak"
            vm.prepareRestoreBackup(daemonSnapPath, isDaemonHostedSnapshot = true)
            advanceUntilIdle()
            assertEquals(daemonSnapPath, engine.lastValidateDaemonPath)
            val daemonPending = vm.backupVaultState.value.pendingRestoreInspection
            assertNotNull(daemonPending)
            assertTrue(daemonPending.isDaemonHostedSnapshot)

            vm.restoreDatabaseFromBackup(
                backupPath = daemonPending.backupPath,
                passphrase = "test-recovery-phrase",
                isDaemonHostedSnapshot = daemonPending.isDaemonHostedSnapshot,
            )
            advanceUntilIdle()
            assertEquals(daemonSnapPath, engine.lastRestoreDaemonPath)
            assertFalse(vm.feedbackState.value.isError)
        } finally {
            scope.cancel()
            localEngine.close()
        }
    }

    @Test
    fun `remote thin client runs Storefront Vault upload, Vault restore, Open Shop ZIP export, and pre-reset snapshot without backupController`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val localEngine = LocalBackofficeEngine(repository = repository, apiClient = apiClient)
        val engine = RecordingRemoteEngine(localEngine)

        val encCfg = createBackupEncryptionConfig("vault-passphrase-123".toCharArray(), kdfIterations = 10_000)
        repository.saveBackupEncryptionConfig(encCfg)
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, "https://shop.example.test")
        repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, "sf_secret_key")

        val vm = SettingsViewModel(
            engine = engine,
            scope = scope,
            backupController = null,
            capabilities = remoteCapabilities,
        )
        try {
            advanceUntilIdle()

            // 1. Server-side Storefront Vault upload
            vm.uploadToStorefrontVaultNow()
            advanceUntilIdle()
            assertEquals("https://shop.example.test" to "sf_secret_key", engine.lastVaultUploadTarget)
            assertEquals(1_700_000_300_000L, vm.backupVaultState.value.storefrontVaultLastUploadedEpochMs)
            assertEquals(2, vm.backupVaultState.value.storefrontVaultRemoteStatus?.snapshotCount)
            assertFalse(vm.feedbackState.value.isError)

            // 2. Server-side Storefront Vault restore
            vm.restoreFromStorefrontVault(
                url = "https://shop.example.test",
                token = "sf_secret_key",
                passphrase = "vault-passphrase-123",
            )
            advanceUntilIdle()
            assertEquals(Triple("https://shop.example.test", "sf_secret_key", "vault-passphrase-123"), engine.lastVaultRestoreArgs)
            assertFalse(vm.feedbackState.value.isError)

            // 3. Remote Open Shop Data ZIP byte transfer does not clobber daemon SHOP_EXPORT_PATH
            repository.setSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH, "/srv/omnix/host-exports")
            repository.setSetting(BackofficeSettingKeys.OCF_IMPORT_PATH, "/srv/omnix/host-ocf.json")
            vm.loadSettings()
            advanceUntilIdle()
            assertEquals("", vm.driftAndArchiveState.value.shopExportPath)
            assertEquals("", vm.driftAndArchiveState.value.ocfImportPath)

            // Reject existing non-zip regular file BEFORE making the RPC transfer
            val existingNonZipFile = File(clientTempDir, "not-a-folder.txt").apply { writeText("hello") }
            vm.exportShopData(existingNonZipFile.absolutePath)
            advanceUntilIdle()
            assertEquals(0, engine.exportShopZipCalls)
            assertTrue(vm.feedbackState.value.isError)

            val clientZipFile = File(clientTempDir, "my-shop-export.zip")
            vm.exportShopData(clientZipFile.absolutePath)
            advanceUntilIdle()
            assertEquals(1, engine.exportShopZipCalls)
            assertTrue(clientZipFile.isFile)
            assertContentEquals("PK\u0003\u0004MOCK_ZIP_PAYLOAD".encodeToByteArray(), clientZipFile.readBytes())
            assertEquals("/srv/omnix/host-exports", repository.getSetting(BackofficeSettingKeys.SHOP_EXPORT_PATH))
            assertFalse(vm.feedbackState.value.isError)

            // 4. Pre-reset safety snapshot runs on daemon even with backupController = null
            vm.resetStorefrontAndBackoffice(createSafetyBackup = true)
            advanceUntilIdle()
            assertTrue(engine.safetySnapshotPrefixes.contains("backoffice-pre-reset"))
        } finally {
            scope.cancel()
            localEngine.close()
        }
    }
}
