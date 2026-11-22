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

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.UserPrincipal
import java.util.EnumSet

/**
 * Enforces owner-only filesystem permissions (POSIX 0600/0700 or Windows user/SYSTEM ACLs)
 * on live SQLite databases, WAL/SHM sidecar files, and backup snapshots.
 */
object FilesystemPermissionHardener {

    private val OWNER_FILE_PERMS: Set<PosixFilePermission> = EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
    )

    private val OWNER_DIR_PERMS: Set<PosixFilePermission> = EnumSet.of(
        PosixFilePermission.OWNER_READ,
        PosixFilePermission.OWNER_WRITE,
        PosixFilePermission.OWNER_EXECUTE,
    )

    fun hardenFileOwnerOnly(file: File) {
        if (!file.exists() || !file.isFile) return
        applyOwnerOnly(file.toPath(), isDirectory = false)
    }

    fun hardenDirectoryOwnerOnly(dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        applyOwnerOnly(dir.toPath(), isDirectory = true)
    }

    fun hardenSqliteDatabaseFiles(dbFile: File) {
        dbFile.parentFile?.let { hardenDirectoryOwnerOnly(it) }
        hardenFileOwnerOnly(dbFile)
        hardenFileOwnerOnly(File("${dbFile.path}-wal"))
        hardenFileOwnerOnly(File("${dbFile.path}-shm"))
    }

    private fun applyOwnerOnly(path: Path, isDirectory: Boolean) {
        try {
            val posixView = Files.getFileAttributeView(path, PosixFileAttributeView::class.java)
            if (posixView != null) {
                posixView.setPermissions(if (isDirectory) OWNER_DIR_PERMS else OWNER_FILE_PERMS)
                return
            }

            val aclView = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return
            val owner = aclView.owner ?: return
            val allPerms = EnumSet.allOf(AclEntryPermission::class.java)
            val entries = mutableListOf<AclEntry>()

            fun buildAllowEntry(principal: UserPrincipal): AclEntry {
                val builder = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(principal)
                    .setPermissions(allPerms)
                if (isDirectory) {
                    builder.setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                }
                return builder.build()
            }

            entries.add(buildAllowEntry(owner))

            val lookup = path.fileSystem.userPrincipalLookupService
            for (systemName in listOf("NT AUTHORITY\\SYSTEM", "SYSTEM")) {
                val sysPrincipal = try {
                    lookup.lookupPrincipalByName(systemName)
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FilesystemPermissionHardener", "Principal lookup skipped for '$systemName': ${e.message ?: e::class.simpleName}", e)
                    null
                }
                if (sysPrincipal != null && sysPrincipal != owner) {
                    entries.add(buildAllowEntry(sysPrincipal))
                    break
                }
            }

            aclView.acl = entries
        } catch (e: UnsupportedOperationException) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("FilesystemPermissionHardener", "ACL view not supported on filesystem for '$path': ${e.message ?: e::class.simpleName}")
        } catch (e: IOException) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FilesystemPermissionHardener", "Failed to apply ACL permissions to '$path': ${e.message ?: e::class.simpleName}", e)
        } catch (e: SecurityException) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("FilesystemPermissionHardener", "Security policy prevented ACL hardening for '$path': ${e.message ?: e::class.simpleName}", e)
        }
    }
}
