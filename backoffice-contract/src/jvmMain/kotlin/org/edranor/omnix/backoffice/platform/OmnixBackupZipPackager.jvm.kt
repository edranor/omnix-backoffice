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

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Handles verified ZIP suite packaging, ZipSlip-safe extraction, manifest checksum
 * verification, and SHA-256 hashing for Omnix BackOffice backup archives.
 */
internal object OmnixBackupZipPackager {

    private const val STREAM_BUFFER_BYTES = 65_536
    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default

    fun isZipFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 4L) return false
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(header) < 4) return false
        }
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    fun writePlainSuiteZip(
        backofficeDbFile: File,
        warehouseDbFiles: List<File>,
        outputZipFile: File,
    ) {
        val parent = outputZipFile.parentFile ?: File(".")
        parent.mkdirs()
        val tempZip = File(parent, ".${outputZipFile.name}.tmp-${System.currentTimeMillis()}")
        try {
            val bundleType = if (warehouseDbFiles.isNotEmpty()) "FULL_SUITE" else "BACKOFFICE_ONLY"
            writeSuiteZip(
                backofficeDbFile = backofficeDbFile,
                warehouseDbFiles = warehouseDbFiles,
                outputZipFile = tempZip,
                bundleType = bundleType,
            )
            FilesystemPermissionHardener.hardenFileOwnerOnly(tempZip)
            Files.move(tempZip.toPath(), outputZipFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            FilesystemPermissionHardener.hardenFileOwnerOnly(outputZipFile)
        } finally {
            if (tempZip.exists()) tempZip.delete()
        }
    }

    fun extractPlainSuiteZip(
        zipFile: File,
        extractDir: File,
    ): ExtractedBackupArchive {
        extractDir.mkdirs()
        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(extractDir)
        return extractAndVerifySuiteZip(zipFile, extractDir)
    }

    fun inspectPlainSuiteZip(zipFile: File): OmnixBakManifest {
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == "manifest.json") {
                    val bytes = zis.readBytes()
                    return json.decodeFromString(OmnixBakManifest.serializer(), bytes.decodeToString())
                }
                zis.closeEntry()
            }
        }
        throw IllegalArgumentException("Zip backup is missing manifest.json.")
    }

    fun writeSuiteZip(
        backofficeDbFile: File,
        warehouseDbFiles: List<File>,
        outputZipFile: File,
        bundleType: String,
    ) {
        val entries = mutableListOf<OmnixBakManifestEntry>()
        val usedWarehouseNames = mutableSetOf<String>()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZipFile))).use { zos ->
            zos.setLevel(Deflater.BEST_SPEED)

            val boHash = writeZipFileEntry(zos, "backoffice.db", backofficeDbFile)
            entries.add(
                OmnixBakManifestEntry(
                    zipEntryName = "backoffice.db",
                    originalFileName = backofficeDbFile.name,
                    sizeBytes = backofficeDbFile.length(),
                    sha256 = boHash,
                ),
            )

            for (whFile in warehouseDbFiles) {
                val safeName = deduplicateFileName(whFile.name, usedWarehouseNames)
                val entryName = "warehouse/$safeName"
                val whHash = writeZipFileEntry(zos, entryName, whFile)
                entries.add(
                    OmnixBakManifestEntry(
                        zipEntryName = entryName,
                        originalFileName = whFile.name,
                        sizeBytes = whFile.length(),
                        sha256 = whHash,
                    ),
                )
            }

            val manifest = OmnixBakManifest(
                version = 1,
                bundleType = bundleType,
                entries = entries,
            )
            val manifestBytes = json.encodeToString(OmnixBakManifest.serializer(), manifest).encodeToByteArray()
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestBytes)
            zos.closeEntry()
        }
    }

    fun extractAndVerifySuiteZip(
        zipFile: File,
        extractDir: File,
    ): ExtractedBackupArchive {
        val canonicalRoot = extractDir.canonicalPath
        var manifest: OmnixBakManifest? = null

        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val entryName = entry.name.replace('\\', '/')
                if (entry.isDirectory || entryName.startsWith("/") || entryName.contains("..")) {
                    if (entryName.startsWith("/") || entryName.contains("..")) {
                        throw IllegalArgumentException("Unsafe path in backup archive: $entryName")
                    }
                    zis.closeEntry()
                    continue
                }
                val outFile = File(extractDir, entryName)
                val outCanonical = outFile.canonicalPath
                if (outCanonical != canonicalRoot && !outCanonical.startsWith(canonicalRoot + File.separator)) {
                    throw IllegalArgumentException("Unsafe zip entry escapes target folder: $entryName")
                }

                if (entryName == "manifest.json") {
                    manifest = json.decodeFromString(OmnixBakManifest.serializer(), zis.readBytes().decodeToString())
                } else {
                    outFile.parentFile?.let { parent ->
                        parent.mkdirs()
                        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(parent)
                    }
                    BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                        val buf = ByteArray(STREAM_BUFFER_BYTES)
                        while (true) {
                            val read = zis.read(buf)
                            if (read < 0) break
                            out.write(buf, 0, read)
                        }
                    }
                    FilesystemPermissionHardener.hardenFileOwnerOnly(outFile)
                }
                zis.closeEntry()
            }
        }

        val parsedManifest = manifest
            ?: throw IllegalArgumentException("Backup archive is missing manifest.json.")
        val backofficeEntry = parsedManifest.entries.firstOrNull { it.zipEntryName == "backoffice.db" }
            ?: throw IllegalArgumentException("Backup manifest is missing backoffice.db.")

        for (item in parsedManifest.entries) {
            val extracted = File(extractDir, item.zipEntryName)
            if (!extracted.exists() || !extracted.isFile) {
                throw IllegalArgumentException("Backup archive missing expected file: ${item.zipEntryName}")
            }
            if (extracted.length() != item.sizeBytes) {
                throw IllegalArgumentException("Size mismatch for ${item.zipEntryName} (expected ${item.sizeBytes}, got ${extracted.length()}).")
            }
            val actualHash = sha256FileHex(extracted)
            if (!actualHash.equals(item.sha256, ignoreCase = true)) {
                throw IllegalArgumentException("Checksum mismatch for ${item.zipEntryName}.")
            }
        }

        val backofficeFile = File(extractDir, backofficeEntry.zipEntryName)
        val warehouseFiles = parsedManifest.entries
            .filter { it.zipEntryName.startsWith("warehouse/") }
            .map { File(extractDir, it.zipEntryName) }

        return ExtractedBackupArchive(
            backofficeDbFile = backofficeFile,
            warehouseDbFiles = warehouseFiles,
            bundleType = parsedManifest.bundleType,
        )
    }

    private fun writeZipFileEntry(
        zos: ZipOutputStream,
        entryName: String,
        sourceFile: File,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        zos.putNextEntry(ZipEntry(entryName))
        BufferedInputStream(FileInputStream(sourceFile)).use { input ->
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                md.update(buf, 0, read)
                zos.write(buf, 0, read)
            }
        }
        zos.closeEntry()
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun deduplicateFileName(rawName: String, used: MutableSet<String>): String {
        val safe = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "warehouse.db" }
        if (used.add(safe.lowercase())) return safe
        val base = safe.substringBeforeLast('.')
        val ext = safe.substringAfterLast('.', "")
        var idx = 2
        while (true) {
            val candidate = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
            if (used.add(candidate.lowercase())) return candidate
            idx++
        }
    }

    fun sha256FileHex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { input ->
            val buf = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
