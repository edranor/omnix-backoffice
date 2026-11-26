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

import kotlinx.serialization.Serializable

@Serializable
data class BackupEncryptionConfig(
    val publicKeyBase64: String,
    val wrappedPrivateKeyBase64: String,
    val kdfSaltBase64: String,
    val kdfIterations: Int = 600_000,
    val keyFingerprint: String,
    val encryptLocalSnapshots: Boolean = false,
)

@Serializable
enum class BackupStorageTopology {
    DEFAULT_LOCAL_APPDATA,
    SAME_VOLUME_LOCAL,
    CLOUD_SYNCED_FOLDER,
    SEPARATE_OR_REMOVABLE_VOLUME,
    DISCONNECTED_TARGET,
}

@Serializable
data class BackupHealthSummary(
    val localSnapshotStatus: String = "NONE",
    val localLastBackupAtEpochMs: Long? = null,
    val offPcStatus: String = "AMBER",
    val offPcStatusDetail: String = "",
    val offPcLastBackupAtEpochMs: Long? = null,
    val topology: BackupStorageTopology = BackupStorageTopology.DEFAULT_LOCAL_APPDATA,
    val isEncryptionConfigured: Boolean = false,
    val isExternalTargetDisconnected: Boolean = false,
)

@Serializable
data class BackupRecoverySheetData(
    val storeName: String,
    val storefrontUrl: String,
    val keyFingerprint: String,
    val createdDate: String,
    val recoveryPassphrase: String? = null,
)

@Serializable
data class BackupFileInfo(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val modifiedAtEpochMillis: Long,
    val isAutomatic: Boolean,
    val isEncrypted: Boolean = false,
    val bundleType: String = "BACKOFFICE_ONLY",
    val warehouseDbNames: List<String> = emptyList(),
)

@Serializable
data class BackupValidationResult(
    val isValid: Boolean,
    val message: String,
    val listingCount: Long = 0L,
    val customerCount: Long = 0L,
    val orderCount: Long = 0L,
    val assetCount: Long = 0L,
    val isEncrypted: Boolean = false,
    val requiresPassphrase: Boolean = false,
    val bundleType: String = "BACKOFFICE_ONLY",
    val warehouseDbNames: List<String> = emptyList(),
    val keyFingerprint: String? = null,
    val restoredWarehouseFiles: List<String> = emptyList(),
    val recoveredEncryptionConfig: BackupEncryptionConfig? = null,
)

@Serializable
data class DaemonBackupConfigInfo(
    val databasePath: String = "",
    val autoBackupDirectoryPath: String = "",
    val defaultAutoBackupDirectoryPath: String = "",
    val isBackupManagerAvailable: Boolean = false,
)

data class BackupExportPayload(
    val info: BackupFileInfo,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BackupExportPayload) return false
        return info == other.info && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = info.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

interface DatabaseBackupController {
    val databasePath: String
    val autoBackupDirectoryPath: String
    val defaultAutoBackupDirectoryPath: String
        get() = autoBackupDirectoryPath
    fun setAutoBackupDirectory(directoryPath: String?) {}
    fun setEncryptionConfig(config: BackupEncryptionConfig?) {}
    fun getEncryptionConfig(): BackupEncryptionConfig? = null
    fun classifyDirectoryTopology(directoryPath: String?): BackupStorageTopology =
        BackupStorageTopology.DEFAULT_LOCAL_APPDATA
    fun classifyExportPathTopology(destinationPath: String): BackupStorageTopology =
        BackupStorageTopology.SAME_VOLUME_LOCAL
    suspend fun createBackup(destinationPath: String): Result<BackupFileInfo>
    suspend fun createBackup(
        destinationPath: String,
        encrypt: Boolean,
        includeWarehouseDatabases: Boolean = false,
    ): Result<BackupFileInfo> = createBackup(destinationPath)
    suspend fun ensureDailyAutoBackup(maxRetained: Int = 14): Result<BackupFileInfo?>
    suspend fun ensureScheduledAutoBackup(
        intervalHours: Int = 24,
        maxRetained: Int = 14,
    ): Result<BackupFileInfo?> = ensureDailyAutoBackup(maxRetained)
    suspend fun ensureScheduledAutoBackup(
        intervalHours: Int = 24,
        maxRetained: Int = 14,
        includeWarehouseDatabases: Boolean = false,
    ): Result<BackupFileInfo?> = ensureScheduledAutoBackup(intervalHours, maxRetained)
    suspend fun createSafetySnapshot(prefix: String = "backoffice-safety"): Result<BackupFileInfo>
    suspend fun listLocalBackups(): List<BackupFileInfo>
    suspend fun validateBackupFile(backupPath: String): Result<BackupValidationResult>
    suspend fun restoreFromBackup(backupPath: String): Result<BackupValidationResult>
    suspend fun restoreFromBackup(
        backupPath: String,
        passphrase: CharArray?,
        restoreWarehouseDatabases: Boolean = false,
        warehouseRestoreTargetDir: String? = null,
    ): Result<BackupValidationResult> = restoreFromBackup(backupPath)
    suspend fun computeBackupHealth(
        lastExternalEncryptedEpochMs: Long? = null,
        vaultLastUploadedEpochMs: Long? = null,
    ): BackupHealthSummary = BackupHealthSummary()
}

expect fun generateBackupRecoveryPassphrase(): String

expect fun createBackupEncryptionConfig(
    passphrase: CharArray,
    encryptLocalSnapshots: Boolean = false,
    kdfIterations: Int = 600_000,
): BackupEncryptionConfig

expect fun verifyBackupEncryptionPassphrase(
    config: BackupEncryptionConfig,
    passphrase: CharArray,
): Boolean

expect fun sha256Hex(bytes: ByteArray): String
