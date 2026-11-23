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

import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Handles auto-backup target resolution, retention pruning, disconnected-drive fallback catch-up,
 * warehouse DB file restoration, and backup file metadata inspection for [SqliteDatabaseBackupManager].
 */
internal class SqliteBackupRetentionAndRestoreHelper(
    private val defaultBackupDir: File,
    private val warehouseGateway: WarehouseGateway?,
    private val expandUserHome: (String) -> String,
) {
    fun resolveDueAutoBackupTarget(
        dir: File,
        cleanHours: Int,
        extension: String,
    ): File? {
        val existingAuto = listAutoBackupFiles(dir)
            .filter { it.name.endsWith(extension, ignoreCase = true) }
        val nowMs = System.currentTimeMillis()
        val todayTag = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

        return if (cleanHours == 24) {
            val hasToday = existingAuto.any {
                it.name.startsWith("backoffice-auto-$todayTag", ignoreCase = true)
            }
            if (!hasToday) File(dir, "backoffice-auto-$todayTag$extension") else null
        } else {
            val newestMs = existingAuto.maxOfOrNull { it.lastModified() } ?: 0L
            val due = existingAuto.isEmpty() || (nowMs - newestMs) >= cleanHours.toLong() * 3_600_000L
            if (!due) {
                null
            } else if (
                cleanHours >= 24 &&
                existingAuto.none { it.name.equals("backoffice-auto-$todayTag$extension", ignoreCase = true) }
            ) {
                File(dir, "backoffice-auto-$todayTag$extension")
            } else {
                File(dir, "backoffice-auto-${AUTO_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(nowMs))}$extension")
            }
        }
    }

    fun catchUpFallbackBackupsToCustomDir(customDir: File): BackupFileInfo? {
        if (!defaultBackupDir.exists() || !defaultBackupDir.isDirectory) return null
        val fallbackEncrypted = listAutoBackupFiles(defaultBackupDir)
            .filter { it.name.endsWith(".omnixbak", ignoreCase = true) }
            .sortedBy { it.lastModified() }
        if (fallbackEncrypted.isEmpty()) return null

        val remoteAuto = listAutoBackupFiles(customDir)
        val newestRemoteMs = remoteAuto.maxOfOrNull { it.lastModified() } ?: 0L
        var latestCopied: File? = null
        for (fallbackFile in fallbackEncrypted) {
            val destFile = File(customDir, fallbackFile.name)
            val shouldCopy = remoteAuto.isEmpty() ||
                (!destFile.exists() && fallbackFile.lastModified() >= newestRemoteMs) ||
                (destFile.exists() && fallbackFile.lastModified() > destFile.lastModified())
            if (shouldCopy) {
                Files.copy(
                    fallbackFile.toPath(),
                    destFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.COPY_ATTRIBUTES,
                )
                FilesystemPermissionHardener.hardenFileOwnerOnly(destFile)
                latestCopied = destFile
            }
        }
        return latestCopied?.let(::toBackupFileInfo)
    }

    fun restoreWarehouseDatabaseFiles(
        extractedFiles: List<File>,
        explicitTargetDir: String?,
        stamp: String,
    ): List<String> {
        val connectedByName = warehouseGateway?.getConnectedDatabasePaths().orEmpty()
            .map(::File)
            .associateBy { it.name.lowercase() }
        val explicitDir = explicitTargetDir?.trim()?.takeIf { it.isNotBlank() }?.let { File(expandUserHome(it)) }
        val fallbackDir = explicitDir
            ?: connectedByName.values.firstOrNull()?.parentFile
            ?: File(System.getProperty("user.home") ?: ".", "Documents/Omnix/Data/Databases")

        val restoredPaths = mutableListOf<String>()
        val preRestoreDir = File(defaultBackupDir, "warehouse-pre-restore-$stamp")

        for (srcWh in extractedFiles) {
            val destWh = if (explicitDir != null) {
                File(explicitDir, srcWh.name)
            } else {
                connectedByName[srcWh.name.lowercase()] ?: File(fallbackDir, srcWh.name)
            }
            destWh.parentFile?.let { parent ->
                parent.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(parent)
            }
            if (destWh.exists()) {
                preRestoreDir.mkdirs()
                FilesystemPermissionHardener.hardenDirectoryOwnerOnly(preRestoreDir)
                val backupExisting = File(preRestoreDir, destWh.name)
                Files.copy(destWh.toPath(), backupExisting.toPath(), StandardCopyOption.REPLACE_EXISTING)
                FilesystemPermissionHardener.hardenFileOwnerOnly(backupExisting)
            }
            Files.copy(srcWh.toPath(), destWh.toPath(), StandardCopyOption.REPLACE_EXISTING)
            File("${destWh.path}-wal").delete()
            File("${destWh.path}-shm").delete()
            FilesystemPermissionHardener.hardenSqliteDatabaseFiles(destWh)
            restoredPaths.add(destWh.absolutePath)
        }
        return restoredPaths
    }

    fun toBackupFileInfo(file: File): BackupFileInfo {
        val isEncrypted = OmnixBackupCrypto.isOmnixBakFile(file)
        var bundleType = "BACKOFFICE_ONLY"
        var warehouseDbNames: List<String> = emptyList()
        if (isEncrypted) {
            try {
                val hdr = OmnixBackupCrypto.inspectEnvelopeHeader(file)
                bundleType = hdr.bundleType
                warehouseDbNames = hdr.warehouseDbNames
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to inspect .omnixbak header for '${file.name}': ${e.message}", e)
            }
        } else if (OmnixBackupCrypto.isZipFile(file)) {
            try {
                val manifest = OmnixBackupCrypto.inspectPlainSuiteZip(file)
                bundleType = manifest.bundleType
                warehouseDbNames = manifest.entries
                    .filter { it.zipEntryName.startsWith("warehouse/") }
                    .map { it.originalFileName }
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to inspect ZIP backup manifest for '${file.name}': ${e.message}", e)
            }
        }
        return BackupFileInfo(
            path = file.absolutePath,
            fileName = file.name,
            sizeBytes = file.length(),
            modifiedAtEpochMillis = file.lastModified(),
            isAutomatic = file.name.startsWith("backoffice-auto-", ignoreCase = true),
            isEncrypted = isEncrypted,
            bundleType = bundleType,
            warehouseDbNames = warehouseDbNames,
        )
    }

    fun collectSnapshotFiles(dir: File): List<File> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && isSupportedBackupFileName(it.name) }
            .orEmpty()
    }

    fun isSupportedBackupFileName(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".db") || lower.endsWith(".omnixbak") || lower.endsWith(".zip")
    }

    fun listAutoBackupFiles(dir: File): List<File> =
        dir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.startsWith("backoffice-auto-", ignoreCase = true) &&
                    isSupportedBackupFileName(it.name)
            }
            .orEmpty()

    fun pruneOldAutoBackups(dir: File, maxRetained: Int) {
        val autoFiles = listAutoBackupFiles(dir)
            .sortedWith(
                compareByDescending<File> { it.name.lowercase() }
                    .thenByDescending { it.lastModified() },
            )
        if (autoFiles.size > maxRetained) {
            for (old in autoFiles.drop(maxRetained)) {
                old.delete()
            }
        }
    }

    companion object {
        private val AUTO_TIMESTAMP_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneId.systemDefault())
    }
}
