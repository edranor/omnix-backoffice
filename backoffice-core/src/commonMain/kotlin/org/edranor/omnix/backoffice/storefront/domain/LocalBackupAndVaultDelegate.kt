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

package org.edranor.omnix.backoffice.storefront.domain

import kotlinx.coroutines.CancellationException
import org.edranor.omnix.backoffice.export.ShopDataExporter
import org.edranor.omnix.backoffice.export.ShopExportBytesResult
import org.edranor.omnix.backoffice.export.ShopExportOptions
import org.edranor.omnix.backoffice.platform.BackupExportPayload
import org.edranor.omnix.backoffice.platform.BackupFileInfo
import org.edranor.omnix.backoffice.platform.BackupStorageTopology
import org.edranor.omnix.backoffice.platform.BackupValidationResult
import org.edranor.omnix.backoffice.platform.DaemonBackupConfigInfo
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.platform.sha256Hex
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.util.getOrWarn
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

/**
 * Server-side backup, byte-transfer, Storefront Vault, and Open Shop Data ZIP
 * export orchestration for [LocalBackofficeEngine].
 *
 * Keeps all local filesystem interactions strictly on the daemon host so remote
 * thin clients (PC or iPad) can trigger backups, vault uploads/restores, and
 * byte-based archive transfers without sharing a filesystem.
 */
internal class LocalBackupAndVaultDelegate(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val backupController: DatabaseBackupController?,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val warehouseGateway: WarehouseGateway?,
    private val startSyncLoop: suspend (Long) -> Unit,
) {
    fun getDaemonBackupConfigInfo(): DaemonBackupConfigInfo {
        val controller = backupController ?: return DaemonBackupConfigInfo(isBackupManagerAvailable = false)
        return DaemonBackupConfigInfo(
            databasePath = controller.databasePath,
            autoBackupDirectoryPath = controller.autoBackupDirectoryPath,
            defaultAutoBackupDirectoryPath = controller.defaultAutoBackupDirectoryPath,
            isBackupManagerAvailable = true,
        )
    }

    fun setDaemonAutoBackupDirectory(directoryPath: String?): Result<DaemonBackupConfigInfo> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val cleanDir = directoryPath?.trim().orEmpty()
        if (cleanDir.isNotEmpty()) {
            val candidatePath = expandUserHomePath(cleanDir)
            if (PlatformFiles.exists(candidatePath) && !PlatformFiles.isDirectory(candidatePath)) {
                return Result.failure(IllegalArgumentException("Auto-backup destination must be a folder, not a file."))
            }
        }
        return try {
            controller.setAutoBackupDirectory(cleanDir.ifBlank { null })
            Result.success(getDaemonBackupConfigInfo())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listDaemonBackups(): List<BackupFileInfo> =
        backupController?.listLocalBackups().orEmpty()

    suspend fun createSafetySnapshot(prefix: String): Result<BackupFileInfo> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        controller.setEncryptionConfig(repository.loadBackupEncryptionConfig())
        val safePrefix = prefix.trim().ifBlank { "backoffice-safety" }
            .replace(Regex("[^A-Za-z0-9._-]"), "-")
        return controller.createSafetySnapshot(safePrefix)
    }

    suspend fun ensureScheduledAutoBackup(
        intervalHours: Int,
        maxRetained: Int,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupFileInfo?> {
        val controller = backupController ?: return Result.success(null)
        controller.setEncryptionConfig(repository.loadBackupEncryptionConfig())
        val customDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim().orEmpty()
        controller.setAutoBackupDirectory(customDir.ifBlank { null })
        val res = controller.ensureScheduledAutoBackup(
            intervalHours = intervalHours.coerceIn(1, 720),
            maxRetained = maxRetained.coerceIn(1, 365),
            includeWarehouseDatabases = includeWarehouseDatabases,
        )
        val created = if (res.isSuccess) res.getOrThrow() else null
        if (created != null && created.isEncrypted) {
            val topo = controller.classifyDirectoryTopology(customDir.ifBlank { null })
            if (
                topo == BackupStorageTopology.CLOUD_SYNCED_FOLDER ||
                topo == BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
            ) {
                val writtenParent = PlatformFiles.parentCanonicalPath(created.path)
                val defaultParent = controller.defaultAutoBackupDirectoryPath
                    .takeIf { it.isNotBlank() }?.let { PlatformFiles.canonicalPath(it) }
                if (writtenParent != null && writtenParent != defaultParent) {
                    repository.recordExternalEncryptedBackupEpochMs(created.modifiedAtEpochMillis)
                }
            }
        }
        return res
    }

    suspend fun exportBackupBytes(
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean,
    ): Result<BackupExportPayload> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val encCfg = repository.loadBackupEncryptionConfig()
        controller.setEncryptionConfig(encCfg)
        if (encrypt && encCfg == null) {
            return Result.failure(IllegalStateException("Backup encryption is not configured on this BackOffice host."))
        }
        val ext = when {
            encrypt -> ".omnixbak"
            includeWarehouseDatabases -> ".zip"
            else -> ".db"
        }
        val tempPath = PlatformFiles.createTempFile("omnix-backup-export-", ext)
        var createdPath: String? = null
        return try {
            val res = controller.createBackup(
                destinationPath = tempPath,
                encrypt = encrypt,
                includeWarehouseDatabases = includeWarehouseDatabases,
            )
            if (res.isFailure) {
                Result.failure(res.exceptionOrNull() ?: IllegalStateException("Backup export failed."))
            } else {
                val info = res.getOrThrow()
                createdPath = info.path
                val bytes = PlatformFiles.readBytes(info.path)
                val suggestedName = if (includeWarehouseDatabases) {
                    "omnix-full-backup-${PlatformTime.currentUtcCompactStamp()}$ext"
                } else {
                    "backoffice-backup-${PlatformTime.currentUtcCompactStamp()}$ext"
                }
                Result.success(
                    BackupExportPayload(
                        info = info.copy(
                            fileName = suggestedName,
                            sizeBytes = bytes.size.toLong(),
                        ),
                        bytes = bytes,
                    ),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteIfExists(tempPath)
            if (createdPath != null && createdPath != tempPath) {
                PlatformFiles.deleteIfExists(createdPath)
            }
        }
    }

    suspend fun validateDaemonBackup(backupPath: String): Result<BackupValidationResult> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val safePath = resolveAllowedDaemonBackupPath(controller, backupPath)
            .getOrElse { return Result.failure(it) }
        return controller.validateBackupFile(safePath)
    }

    suspend fun validateBackupBytes(
        fileName: String,
        bytes: ByteArray,
    ): Result<BackupValidationResult> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Backup file payload is empty."))
        }
        val ext = resolveSafeBackupExtension(fileName, bytes)
        val tempPath = PlatformFiles.createTempFile("omnix-backup-validate-", ext)
        return try {
            PlatformFiles.writeBytes(tempPath, bytes)
            controller.validateBackupFile(tempPath)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteIfExists(tempPath)
        }
    }

    suspend fun restoreFromDaemonBackup(
        backupPath: String,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val safePath = resolveAllowedDaemonBackupPath(controller, backupPath)
            .getOrElse { return Result.failure(it) }
        return executeManagedRestore(
            backupPath = safePath,
            passphrase = passphrase,
            restoreWarehouseDatabases = restoreWarehouseDatabases,
            warehouseRestoreTargetDir = warehouseRestoreTargetDir,
        )
    }

    suspend fun restoreFromBackupBytes(
        fileName: String,
        bytes: ByteArray,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
    ): Result<BackupValidationResult> {
        if (bytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Backup file payload is empty."))
        }
        val ext = resolveSafeBackupExtension(fileName, bytes)
        val tempPath = PlatformFiles.createTempFile("omnix-backup-restore-", ext)
        return try {
            PlatformFiles.writeBytes(tempPath, bytes)
            executeManagedRestore(
                backupPath = tempPath,
                passphrase = passphrase,
                restoreWarehouseDatabases = restoreWarehouseDatabases,
                warehouseRestoreTargetDir = warehouseRestoreTargetDir,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteIfExists(tempPath)
        }
    }

    suspend fun uploadBackupToStorefrontVault(
        baseUrl: String,
        token: String,
    ): Result<VaultUploadExecutionResult> {
        val cleanUrl = baseUrl.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank()) {
            return Result.failure(
                IllegalArgumentException("Configure Storefront URL and Storefront API Key before uploading to Storefront Vault."),
            )
        }
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val encCfg = repository.loadBackupEncryptionConfig()
            ?: return Result.failure(
                IllegalStateException("Storefront Vault unconditionally requires client-side encryption. Set up your Recovery Passphrase first."),
            )
        controller.setEncryptionConfig(encCfg)

        val tempVaultPath = PlatformFiles.createTempFile("omnix-vault-upload-", ".omnixbak")
        return try {
            val snapRes = controller.createBackup(
                destinationPath = tempVaultPath,
                encrypt = true,
                includeWarehouseDatabases = false,
            )
            if (snapRes.isFailure) {
                return Result.failure(
                    IllegalStateException(
                        "Failed to encrypt backup for Vault: ${snapRes.exceptionOrNull()?.message}",
                        snapRes.exceptionOrNull(),
                    ),
                )
            }
            val bytes = PlatformFiles.readBytes(tempVaultPath)
            val sha = sha256Hex(bytes)
            val upRes = apiClient.uploadVaultBackup(
                baseUrl = cleanUrl,
                token = cleanToken,
                encryptedBytes = bytes,
                sha256Hex = sha,
                keyFingerprint = encCfg.keyFingerprint,
            )
            if (upRes.isFailure) {
                return Result.failure(
                    upRes.exceptionOrNull() ?: IllegalStateException("Storefront Vault upload failed."),
                )
            }
            val nowMs = PlatformTime.currentEpochMillis()
            repository.recordVaultLastUploadedEpochMs(nowMs)
            repository.recordExternalEncryptedBackupEpochMs(nowMs)
            val remoteStatus = apiClient.getVaultStatus(cleanUrl, cleanToken)
                .getOrWarn("LocalBackupAndVault", "Failed to refresh vault status after upload")
            Result.success(
                VaultUploadExecutionResult(
                    sizeBytes = bytes.size.toLong(),
                    sha256Hex = sha,
                    keyFingerprint = encCfg.keyFingerprint,
                    uploadedAtEpochMs = nowMs,
                    remoteStatus = remoteStatus,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteIfExists(tempVaultPath)
        }
    }

    suspend fun restoreFromStorefrontVault(
        baseUrl: String,
        token: String,
        passphrase: String,
    ): Result<BackupValidationResult> {
        val cleanUrl = baseUrl.trim()
        val cleanToken = token.trim()
        if (cleanUrl.isBlank() || cleanToken.isBlank() || passphrase.isEmpty()) {
            return Result.failure(
                IllegalArgumentException("Storefront URL, Storefront API Key, and Recovery Passphrase are all required to restore from Vault."),
            )
        }
        if (backupController == null) {
            return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        }

        val tempFilePath = PlatformFiles.createTempFile("omnix-vault-dl-", ".omnixbak")
        return try {
            val dlRes = apiClient.downloadLatestVaultBackup(cleanUrl, cleanToken)
            if (dlRes.isFailure) {
                return Result.failure(
                    dlRes.exceptionOrNull() ?: IllegalStateException("Storefront Vault download failed."),
                )
            }
            PlatformFiles.writeBytes(tempFilePath, dlRes.getOrThrow())
            executeManagedRestore(
                backupPath = tempFilePath,
                passphrase = passphrase,
                restoreWarehouseDatabases = false,
                warehouseRestoreTargetDir = null,
                postRestoreSuccess = {
                    repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
                    repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, cleanToken)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteIfExists(tempFilePath)
        }
    }

    suspend fun exportShopDataZipBytes(includeImages: Boolean): Result<ShopExportBytesResult> {
        val gateway = warehouseGateway
            ?: return Result.failure(IllegalStateException("WarehouseGateway is not configured."))
        val tempDir = PlatformFiles.createTempDirectory("omnix-shop-export-")
        return try {
            val exporter = ShopDataExporter(repository = repository, warehouseGateway = gateway)
            val result = exporter.export(
                ShopExportOptions(
                    outputDirectory = tempDir,
                    includeImages = includeImages,
                    createZipArchive = true,
                ),
            )
            val zipBytes = PlatformFiles.readBytes(result.outputPath)
            val fileName = result.outputPath.substringAfterLast('/').substringAfterLast('\\')
                .ifBlank { "omnix_shop_export.zip" }
            Result.success(
                ShopExportBytesResult(
                    fileName = fileName,
                    zipBytes = zipBytes,
                    productCount = result.productCount,
                    customerCount = result.customerCount,
                    orderCount = result.orderCount,
                    pageCount = result.pageCount,
                    imageCount = result.imageCount,
                    filesWritten = result.filesWritten,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            PlatformFiles.deleteRecursively(tempDir)
        }
    }

    private suspend fun executeManagedRestore(
        backupPath: String,
        passphrase: String?,
        restoreWarehouseDatabases: Boolean,
        warehouseRestoreTargetDir: String?,
        postRestoreSuccess: (suspend () -> Unit)? = null,
    ): Result<BackupValidationResult> {
        val controller = backupController
            ?: return Result.failure(IllegalStateException("Backup manager is not configured on this BackOffice host."))
        val wasSyncActive = orchestrator != null && repository.isDaemonServiceActive() && !repository.isDaemonPaused()
        val syncIntervalSec = repository.getIntSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, 30).coerceIn(5, 3600)
        orchestrator?.stopSyncLoopAndAwait()
        val passphraseChars = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
        val restoreRes = try {
            controller.restoreFromBackup(
                backupPath = backupPath,
                passphrase = passphraseChars,
                restoreWarehouseDatabases = restoreWarehouseDatabases,
                warehouseRestoreTargetDir = warehouseRestoreTargetDir,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            passphraseChars?.fill('\u0000')
        }

        if (restoreRes.isSuccess) {
            val stats = restoreRes.getOrThrow()
            postRestoreSuccess?.invoke()
            val recoveredCfg = stats.recoveredEncryptionConfig
            if (recoveredCfg != null && repository.loadBackupEncryptionConfig() == null) {
                repository.saveBackupEncryptionConfig(recoveredCfg)
                controller.setEncryptionConfig(recoveredCfg)
            } else {
                controller.setEncryptionConfig(repository.loadBackupEncryptionConfig())
            }
            val restoredAutoDir = repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.trim().orEmpty()
            try {
                controller.setAutoBackupDirectory(restoredAutoDir.ifBlank { null })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
                    "LocalBackupAndVault",
                    "Failed to apply restored auto-backup directory '$restoredAutoDir': ${e.message ?: e::class.simpleName}",
                    e,
                )
            }
            orchestrator?.reloadLocalMirrors()
            if (wasSyncActive && !repository.isDaemonPaused()) {
                startSyncLoop(syncIntervalSec * 1000L)
            }
        } else {
            if (wasSyncActive && !repository.isDaemonPaused()) {
                startSyncLoop(syncIntervalSec * 1000L)
            }
        }
        return restoreRes
    }

    private fun resolveAllowedDaemonBackupPath(
        controller: DatabaseBackupController,
        backupPath: String,
    ): Result<String> {
        val clean = backupPath.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("Backup path cannot be blank."))
        }
        return try {
            val canonicalFile = PlatformFiles.canonicalPath(clean)
            val candidateParent = PlatformFiles.parentCanonicalPath(canonicalFile)
            val allowedDirs = listOf(
                controller.autoBackupDirectoryPath,
                controller.defaultAutoBackupDirectoryPath,
            ).mapNotNull { dir ->
                dir.trim().takeIf { it.isNotEmpty() }?.let { PlatformFiles.canonicalPath(it) }
            }.toSet()
            if (candidateParent == null || candidateParent !in allowedDirs) {
                return Result.failure(
                    IllegalArgumentException("Daemon backup path must reside inside the configured BackOffice backup directory."),
                )
            }
            if (!PlatformFiles.exists(canonicalFile) || !PlatformFiles.isFile(canonicalFile)) {
                return Result.failure(IllegalArgumentException("Backup file does not exist: $canonicalFile"))
            }
            Result.success(canonicalFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun resolveSafeBackupExtension(fileName: String, bytes: ByteArray): String {
        val lower = fileName.trim().lowercase()
        return when {
            lower.endsWith(".omnixbak") -> ".omnixbak"
            lower.endsWith(".zip") -> ".zip"
            lower.endsWith(".sqlite") -> ".sqlite"
            lower.endsWith(".db") -> ".db"
            bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> ".zip"
            bytes.size >= 15 && bytes.copyOfRange(0, 15).decodeToString() == "SQLite format 3" -> ".db"
            else -> ".omnixbak"
        }
    }
}
