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

data class BackupFileInfo(
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val modifiedAtEpochMillis: Long,
    val isAutomatic: Boolean,
)

data class BackupValidationResult(
    val isValid: Boolean,
    val message: String,
    val listingCount: Long = 0L,
    val customerCount: Long = 0L,
    val orderCount: Long = 0L,
    val assetCount: Long = 0L,
)

interface DatabaseBackupController {
    val databasePath: String
    val autoBackupDirectoryPath: String
    val defaultAutoBackupDirectoryPath: String
        get() = autoBackupDirectoryPath
    fun setAutoBackupDirectory(directoryPath: String?) {}
    suspend fun createBackup(destinationPath: String): Result<BackupFileInfo>
    suspend fun ensureDailyAutoBackup(maxRetained: Int = 14): Result<BackupFileInfo?>
    suspend fun ensureScheduledAutoBackup(
        intervalHours: Int = 24,
        maxRetained: Int = 14,
    ): Result<BackupFileInfo?> = ensureDailyAutoBackup(maxRetained)
    suspend fun createSafetySnapshot(prefix: String = "backoffice-safety"): Result<BackupFileInfo>
    suspend fun listLocalBackups(): List<BackupFileInfo>
    suspend fun validateBackupFile(backupPath: String): Result<BackupValidationResult>
    suspend fun restoreFromBackup(backupPath: String): Result<BackupValidationResult>
}
