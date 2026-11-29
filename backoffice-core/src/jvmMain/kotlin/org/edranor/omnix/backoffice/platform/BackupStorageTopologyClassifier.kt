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
import java.io.File
import java.nio.file.Files

/**
 * Classifies backup target directories and export paths by storage topology
 * (default local app-data, same volume, separate/removable volume, cloud-synced folder, or disconnected).
 */
internal class BackupStorageTopologyClassifier(
    private val dbFile: File,
    private val defaultBackupDir: File,
    private val fileStoreIdProvider: (File) -> Any?,
    private val directoryReachabilityProbe: (File) -> Boolean,
) {
    fun classifyDirectoryTopology(directoryPath: String?): BackupStorageTopology {
        val raw = directoryPath?.trim().orEmpty()
        if (raw.isEmpty()) {
            return if (matchesCloudSyncedFolder(defaultBackupDir)) {
                BackupStorageTopology.CLOUD_SYNCED_FOLDER
            } else {
                BackupStorageTopology.DEFAULT_LOCAL_APPDATA
            }
        }
        val target = File(expandUserHome(raw))
        val isDefault = isSameCanonicalFile(target, defaultBackupDir)
        if (isDefault && !matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.DEFAULT_LOCAL_APPDATA
        }
        if (!isDefault && !directoryReachabilityProbe(target)) {
            return BackupStorageTopology.DISCONNECTED_TARGET
        }
        return classifyReachableTarget(target)
    }

    fun classifyExportPathTopology(destinationPath: String): BackupStorageTopology {
        val raw = destinationPath.trim()
        if (raw.isEmpty()) return BackupStorageTopology.SAME_VOLUME_LOCAL
        val target = File(expandUserHome(raw))
        val parent = target.parentFile
        if (parent != null && isSameCanonicalFile(parent, defaultBackupDir) && !matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.DEFAULT_LOCAL_APPDATA
        }
        if (matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.CLOUD_SYNCED_FOLDER
        }
        return classifyVolumeComparison(target)
    }

    fun isSameCanonicalFile(a: File, b: File): Boolean {
        return try {
            a.canonicalFile == b.canonicalFile
        } catch (e: Exception) {
            BackofficeLogger.warn("BackupManager", "Failed to canonicalize paths '${a.path}' / '${b.path}': ${e.message ?: e::class.simpleName}", e)
            a.absoluteFile == b.absoluteFile
        }
    }

    fun expandUserHome(raw: String): String {
        val trimmed = raw.trim()
        val userHome = System.getProperty("user.home") ?: ""
        return when {
            trimmed == "~" -> userHome
            trimmed.startsWith("~/") || trimmed.startsWith("~\\") -> userHome + trimmed.substring(1)
            else -> trimmed
        }
    }

    private fun classifyReachableTarget(target: File): BackupStorageTopology {
        if (matchesCloudSyncedFolder(target)) {
            return BackupStorageTopology.CLOUD_SYNCED_FOLDER
        }
        return classifyVolumeComparison(target)
    }

    private fun classifyVolumeComparison(target: File): BackupStorageTopology {
        val dbStore = fileStoreIdProvider(dbFile)
        val targetStore = fileStoreIdProvider(target)
        if (dbStore != null && targetStore != null && dbStore != targetStore) {
            return BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
        }
        if (isExplicitRemovableMountPath(target)) {
            return BackupStorageTopology.SEPARATE_OR_REMOVABLE_VOLUME
        }
        return BackupStorageTopology.SAME_VOLUME_LOCAL
    }

    private fun matchesCloudSyncedFolder(path: File): Boolean {
        val segments = path.absolutePath.replace('\\', '/')
            .split('/')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return segments.any { seg ->
            seg in CLOUD_SYNC_FOLDER_NAMES ||
                seg.startsWith("onedrive -") ||
                seg.startsWith("onedrive_")
        }
    }

    private fun isExplicitRemovableMountPath(target: File): Boolean {
        val normalized = target.absolutePath.replace('\\', '/')
        val parts = normalized.split('/').filter { it.isNotEmpty() }
        if (normalized.startsWith("/Volumes/") && parts.size >= 2) return true
        if (normalized.startsWith("/media/") && parts.size >= 3) return true
        if (normalized.startsWith("/run/media/") && parts.size >= 4) return true
        if (Regex("^[A-Za-z]:/.*").matches(normalized)) {
            val targetDrive = normalized.substring(0, 2).uppercase()
            val dbNormalized = dbFile.absolutePath.replace('\\', '/')
            if (Regex("^[A-Za-z]:/.*").matches(dbNormalized)) {
                return targetDrive != dbNormalized.substring(0, 2).uppercase()
            }
        }
        return false
    }

    companion object {
        private val CLOUD_SYNC_FOLDER_NAMES = setOf(
            "dropbox",
            "onedrive",
            "icloud drive",
            "mobile documents",
            "com~apple~clouddocs",
            "google drive",
            "googledrive",
            "my drive",
            "nextcloud",
            "proton drive",
            "protondrive",
            "pcloud",
            "pcloud drive",
            "syncthing",
            "mega",
        )

        fun defaultFileStoreId(path: File): Any? {
            return try {
                var cursor: File? = path.absoluteFile
                while (cursor != null && !cursor.exists()) {
                    cursor = cursor.parentFile
                }
                cursor?.let { Files.getFileStore(it.toPath()) }
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Failed to resolve file store for '${path.path}': ${e.message ?: e::class.simpleName}", e)
                null
            }
        }

        fun defaultIsDirectoryReachable(dir: File): Boolean {
            if (dir.exists() && !dir.isDirectory) return false
            val mountRoot = resolveExternalMountRoot(dir)
            if (mountRoot != null && !mountRoot.exists()) return false
            return try {
                (dir.exists() || dir.mkdirs()) && dir.isDirectory && dir.canWrite()
            } catch (e: Exception) {
                BackofficeLogger.warn("BackupManager", "Backup directory reachability probe failed for '${dir.path}': ${e.message ?: e::class.simpleName}", e)
                false
            }
        }

        private fun resolveExternalMountRoot(dir: File): File? {
            val normalized = dir.absolutePath.replace('\\', '/')
            val parts = normalized.split('/').filter { it.isNotEmpty() }
            if (normalized.startsWith("/Volumes/") && parts.size >= 2) {
                return File("/Volumes/${parts[1]}")
            }
            if (normalized.startsWith("/media/") && parts.size >= 3) {
                return File("/media/${parts[1]}/${parts[2]}")
            }
            if (normalized.startsWith("/run/media/") && parts.size >= 4) {
                return File("/run/media/${parts[2]}/${parts[3]}")
            }
            if (Regex("^[A-Za-z]:/.*").matches(normalized)) {
                val drive = normalized.substring(0, 2)
                return File("$drive\\")
            }
            return null
        }
    }
}
