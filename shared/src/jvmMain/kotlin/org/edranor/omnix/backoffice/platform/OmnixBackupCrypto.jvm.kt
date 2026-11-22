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
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

actual fun generateBackupRecoveryPassphrase(): String = OmnixBackupCrypto.generateRecoveryPassphrase()

actual fun createBackupEncryptionConfig(
    passphrase: CharArray,
    encryptLocalSnapshots: Boolean,
    kdfIterations: Int,
): BackupEncryptionConfig = OmnixBackupCrypto.generateKeyConfig(
    passphrase = passphrase,
    encryptLocalSnapshots = encryptLocalSnapshots,
    kdfIterations = kdfIterations,
)

actual fun verifyBackupEncryptionPassphrase(
    config: BackupEncryptionConfig,
    passphrase: CharArray,
): Boolean = OmnixBackupCrypto.verifyPassphrase(config, passphrase)

actual fun sha256Hex(bytes: ByteArray): String = OmnixBackupCrypto.sha256Hex(bytes)

@Serializable
data class OmnixBakHeader(
    val version: Int = 1,
    val createdAt: String,
    val appVersion: String = "1.0.0",
    val bundleType: String = "BACKOFFICE_ONLY",
    val listingCount: Long = 0L,
    val customerCount: Long = 0L,
    val orderCount: Long = 0L,
    val assetCount: Long = 0L,
    val warehouseDbNames: List<String> = emptyList(),
    val keyFingerprint: String,
    val keyAlgorithm: String = "RSA-3072-OAEP-SHA256",
    val kdfAlgorithm: String = "PBKDF2WithHmacSHA256",
    val kdfSalt: String,
    val kdfIterations: Int = 600_000,
    val publicKey: String,
    val wrappedPrivateKey: String,
    val wrappedDek: String,
    val gcmIv: String,
)

@Serializable
data class OmnixBakManifestEntry(
    val zipEntryName: String,
    val originalFileName: String,
    val sizeBytes: Long,
    val sha256: String,
)

@Serializable
data class OmnixBakManifest(
    val version: Int = 1,
    val bundleType: String = "BACKOFFICE_ONLY",
    val entries: List<OmnixBakManifestEntry> = emptyList(),
)

data class ExtractedBackupArchive(
    val backofficeDbFile: File,
    val warehouseDbFiles: List<File>,
    val bundleType: String,
    val header: OmnixBakHeader? = null,
)

/**
 * Pure-JDK hybrid authenticated encryption (.omnixbak) and verified suite ZIP packager.
 */
object OmnixBackupCrypto {

    private const val MAGIC_STR = "OMNIXBAK"
    private val MAGIC_BYTES = MAGIC_STR.encodeToByteArray()
    private const val FORMAT_VERSION: Byte = 1
    private const val MAX_HEADER_BYTES = 1_048_576
    private const val RSA_KEY_BITS = 3072
    private const val AES_KEY_BITS = 256
    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val KDF_SALT_BYTES = 16
    const val DEFAULT_KDF_ITERATIONS = 600_000
    private const val STREAM_BUFFER_BYTES = 65_536

    private val OAEP_SHA256_SPEC = OAEPParameterSpec(
        "SHA-256",
        "MGF1",
        MGF1ParameterSpec.SHA256,
        PSource.PSpecified.DEFAULT,
    )

    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default

    private val WORD_LIST = listOf(
        "acorn", "amber", "anchor", "arch", "atlas", "autumn", "badge", "basin",
        "beacon", "belfry", "birch", "blossom", "boulder", "brass", "breeze", "bridle",
        "bronze", "brook", "cairn", "canary", "canyon", "caravel", "cedar", "chalice",
        "chime", "citadel", "cobalt", "compass", "copper", "coral", "crest", "crown",
        "cypress", "dawn", "delta", "dune", "emerald", "falcon", "fern", "flint",
        "forge", "fossil", "fountain", "galleon", "garnet", "glacier", "granite", "harbor",
        "hazel", "hearth", "heather", "herald", "horizon", "ivory", "jasper", "kestrel",
        "keystone", "lantern", "larch", "laurel", "ledger", "linden", "maple", "marble",
        "meadow", "mint", "monarch", "nectar", "oak", "obsidian", "ochre", "olive",
        "onyx", "opal", "orchard", "osprey", "pebble", "pelican", "peridot", "pewter",
        "pillar", "pine", "plume", "prairie", "prism", "quartz", "quill", "raven",
        "reef", "relic", "ridge", "river", "rowan", "ruby", "saffron", "sage",
        "sapphire", "scepter", "scroll", "seal", "sequoia", "shield", "silver", "slate",
        "sovereign", "spruce", "starling", "sterling", "summit", "sundial", "thistle", "timber",
        "topaz", "torch", "treasure", "trident", "tulip", "umber", "vale", "vault",
        "velvet", "vermilion", "vesper", "voyage", "walnut", "willow", "wren", "zenith",
    )

    fun generateRecoveryPassphrase(wordCount: Int = 6): String {
        val rng = SecureRandom()
        val words = (0 until wordCount).map { WORD_LIST[rng.nextInt(WORD_LIST.size)] }
        val suffix = "%04d".format(rng.nextInt(10_000))
        return (words + suffix).joinToString("-")
    }

    fun generateKeyConfig(
        passphrase: CharArray,
        encryptLocalSnapshots: Boolean = false,
        kdfIterations: Int = DEFAULT_KDF_ITERATIONS,
    ): BackupEncryptionConfig {
        require(passphrase.size >= 8) { "Recovery passphrase must be at least 8 characters long." }
        val cleanIterations = kdfIterations.coerceAtLeast(100_000)

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(RSA_KEY_BITS, SecureRandom())
        val keyPair = keyGen.generateKeyPair()

        val pubBytes = keyPair.public.encoded
        val privBytes = keyPair.private.encoded
        val salt = ByteArray(KDF_SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val kekBytes = deriveKek(passphrase, salt, cleanIterations)

        try {
            val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kekBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val wrappedPriv = cipher.doFinal(privBytes)
            val combinedWrapped = ByteArray(iv.size + wrappedPriv.size)
            System.arraycopy(iv, 0, combinedWrapped, 0, iv.size)
            System.arraycopy(wrappedPriv, 0, combinedWrapped, iv.size, wrappedPriv.size)

            val enc = Base64.getEncoder()
            return BackupEncryptionConfig(
                publicKeyBase64 = enc.encodeToString(pubBytes),
                wrappedPrivateKeyBase64 = enc.encodeToString(combinedWrapped),
                kdfSaltBase64 = enc.encodeToString(salt),
                kdfIterations = cleanIterations,
                keyFingerprint = computePublicKeyFingerprint(pubBytes),
                encryptLocalSnapshots = encryptLocalSnapshots,
            )
        } finally {
            kekBytes.fill(0)
            privBytes.fill(0)
            destroyPrivateKeyQuietly(keyPair.private)
        }
    }

    fun verifyPassphrase(config: BackupEncryptionConfig, passphrase: CharArray): Boolean {
        if (passphrase.isEmpty()) return false
        return try {
            val key = unwrapPrivateKey(
                wrappedPrivateKeyBase64 = config.wrappedPrivateKeyBase64,
                kdfSaltBase64 = config.kdfSaltBase64,
                kdfIterations = config.kdfIterations,
                passphrase = passphrase,
            )
            destroyPrivateKeyQuietly(key)
            true
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("OmnixBackupCrypto", "Backup passphrase verification failed: ${e.message ?: e::class.simpleName}")
            false
        }
    }

    fun isOmnixBakFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < MAGIC_BYTES.size + 5L) return false
        val magic = ByteArray(MAGIC_BYTES.size)
        FileInputStream(file).use { input ->
            if (input.read(magic) < magic.size) return false
        }
        return magic.contentEquals(MAGIC_BYTES)
    }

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

    fun inspectEnvelopeHeader(file: File): OmnixBakHeader {
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { dis ->
            return readEnvelopeHeader(dis).first
        }
    }

    fun toBackupEncryptionConfig(
        header: OmnixBakHeader,
        encryptLocalSnapshots: Boolean = false,
    ): BackupEncryptionConfig = BackupEncryptionConfig(
        publicKeyBase64 = header.publicKey,
        wrappedPrivateKeyBase64 = header.wrappedPrivateKey,
        kdfSaltBase64 = header.kdfSalt,
        kdfIterations = header.kdfIterations,
        keyFingerprint = header.keyFingerprint,
        encryptLocalSnapshots = encryptLocalSnapshots,
    )

    fun writeEncryptedArchive(
        backofficeDbFile: File,
        warehouseDbFiles: List<File>,
        outputFile: File,
        encryptionConfig: BackupEncryptionConfig,
        listingCount: Long,
        customerCount: Long,
        orderCount: Long,
        assetCount: Long,
        appVersion: String = "1.0.0",
    ) {
        val parent = outputFile.parentFile ?: File(".")
        parent.mkdirs()
        val tempZip = File(parent, ".${outputFile.name}.zip-${System.currentTimeMillis()}")
        val tempOut = File(parent, ".${outputFile.name}.enc-${System.currentTimeMillis()}")

        val dekBytes = ByteArray(AES_KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val gcmIv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }

        try {
            val bundleType = if (warehouseDbFiles.isNotEmpty()) "FULL_SUITE" else "BACKOFFICE_ONLY"
            writeSuiteZip(
                backofficeDbFile = backofficeDbFile,
                warehouseDbFiles = warehouseDbFiles,
                outputZipFile = tempZip,
                bundleType = bundleType,
            )
            FilesystemPermissionHardener.hardenFileOwnerOnly(tempZip)

            val publicKey = decodePublicKey(encryptionConfig.publicKeyBase64)
            val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
            rsaCipher.init(Cipher.ENCRYPT_MODE, publicKey, OAEP_SHA256_SPEC)
            val wrappedDek = rsaCipher.doFinal(dekBytes)

            val enc = Base64.getEncoder()
            val header = OmnixBakHeader(
                version = 1,
                createdAt = Instant.now().toString(),
                appVersion = appVersion,
                bundleType = bundleType,
                listingCount = listingCount,
                customerCount = customerCount,
                orderCount = orderCount,
                assetCount = assetCount,
                warehouseDbNames = warehouseDbFiles.map { it.name },
                keyFingerprint = encryptionConfig.keyFingerprint,
                kdfSalt = encryptionConfig.kdfSaltBase64,
                kdfIterations = encryptionConfig.kdfIterations,
                publicKey = encryptionConfig.publicKeyBase64,
                wrappedPrivateKey = encryptionConfig.wrappedPrivateKeyBase64,
                wrappedDek = enc.encodeToString(wrappedDek),
                gcmIv = enc.encodeToString(gcmIv),
            )
            val headerBytes = json.encodeToString(OmnixBakHeader.serializer(), header).encodeToByteArray()
            require(headerBytes.size in 1..MAX_HEADER_BYTES) {
                "Serialized backup header size (${headerBytes.size}) exceeds limit."
            }

            val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")
            aesCipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dekBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, gcmIv))
            aesCipher.updateAAD(headerBytes)

            DataOutputStream(BufferedOutputStream(FileOutputStream(tempOut))).use { dos ->
                dos.write(MAGIC_BYTES)
                dos.writeByte(FORMAT_VERSION.toInt())
                dos.writeInt(headerBytes.size)
                dos.write(headerBytes)

                BufferedInputStream(FileInputStream(tempZip)).use { input ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        val encryptedChunk = aesCipher.update(buffer, 0, read)
                        if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                            dos.write(encryptedChunk)
                        }
                    }
                    val finalBlock = aesCipher.doFinal()
                    if (finalBlock.isNotEmpty()) {
                        dos.write(finalBlock)
                    }
                }
                dos.flush()
            }
            FilesystemPermissionHardener.hardenFileOwnerOnly(tempOut)
            Files.move(tempOut.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            FilesystemPermissionHardener.hardenFileOwnerOnly(outputFile)
        } finally {
            dekBytes.fill(0)
            if (tempZip.exists()) tempZip.delete()
            if (tempOut.exists()) tempOut.delete()
        }
    }

    fun decryptAndExtractArchive(
        archiveFile: File,
        passphrase: CharArray,
        extractDir: File,
    ): ExtractedBackupArchive {
        require(passphrase.isNotEmpty()) { "A Recovery Passphrase is required to decrypt ${archiveFile.name}." }
        extractDir.mkdirs()
        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(extractDir)
        val tempZip = File(extractDir, ".decrypted-${System.currentTimeMillis()}.zip")

        val dekBytes = ByteArray(AES_KEY_BYTES)
        var privateKey: PrivateKey? = null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { dis ->
                val (header, headerBytes) = readEnvelopeHeader(dis)

                val unwrappedPriv = unwrapPrivateKey(
                    wrappedPrivateKeyBase64 = header.wrappedPrivateKey,
                    kdfSaltBase64 = header.kdfSalt,
                    kdfIterations = header.kdfIterations,
                    passphrase = passphrase,
                )
                privateKey = unwrappedPriv

                val dec = Base64.getDecoder()
                val wrappedDekBytes = dec.decode(header.wrappedDek)
                val gcmIvBytes = dec.decode(header.gcmIv)

                val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPPadding")
                rsaCipher.init(Cipher.DECRYPT_MODE, unwrappedPriv, OAEP_SHA256_SPEC)
                val rawDek = rsaCipher.doFinal(wrappedDekBytes)
                require(rawDek.size == AES_KEY_BYTES) { "Invalid DEK length in backup header." }
                System.arraycopy(rawDek, 0, dekBytes, 0, AES_KEY_BYTES)
                rawDek.fill(0)

                val aesCipher = Cipher.getInstance("AES/GCM/NoPadding")
                aesCipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dekBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, gcmIvBytes))
                aesCipher.updateAAD(headerBytes)

                BufferedOutputStream(FileOutputStream(tempZip)).use { zipOut ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        val read = dis.read(buffer)
                        if (read < 0) break
                        val plainChunk = aesCipher.update(buffer, 0, read)
                        if (plainChunk != null && plainChunk.isNotEmpty()) {
                            zipOut.write(plainChunk)
                        }
                    }
                    try {
                        val finalPlain = aesCipher.doFinal()
                        if (finalPlain.isNotEmpty()) {
                            zipOut.write(finalPlain)
                        }
                    } catch (e: AEADBadTagException) {
                        throw IllegalArgumentException("Incorrect Recovery Passphrase or tampered backup archive.", e)
                    }
                    zipOut.flush()
                }
                FilesystemPermissionHardener.hardenFileOwnerOnly(tempZip)

                val extracted = extractAndVerifySuiteZip(tempZip, extractDir)
                extracted.copy(header = header, bundleType = header.bundleType)
            }
        } finally {
            dekBytes.fill(0)
            destroyPrivateKeyQuietly(privateKey)
            if (tempZip.exists()) tempZip.delete()
        }
    }

    private fun destroyPrivateKeyQuietly(key: PrivateKey?) {
        if (key == null) return
        try {
            if (!key.isDestroyed) {
                key.destroy()
            }
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("OmnixBackupCrypto", "PrivateKey.destroy() not supported or failed: ${e.message ?: e::class.simpleName}")
        }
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

    private fun writeSuiteZip(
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

    private fun extractAndVerifySuiteZip(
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

    private fun readEnvelopeHeader(dis: DataInputStream): Pair<OmnixBakHeader, ByteArray> {
        val magic = ByteArray(MAGIC_BYTES.size)
        try {
            dis.readFully(magic)
        } catch (e: EOFException) {
            throw IllegalArgumentException("File is too small to be a valid .omnixbak archive.", e)
        }
        if (!magic.contentEquals(MAGIC_BYTES)) {
            throw IllegalArgumentException("File does not have a valid OMNIXBAK header.")
        }
        val version = dis.readByte()
        if (version != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported .omnixbak version: $version")
        }
        val headerLen = dis.readInt()
        if (headerLen <= 0 || headerLen > MAX_HEADER_BYTES) {
            throw IllegalArgumentException("Invalid .omnixbak header length: $headerLen")
        }
        val headerBytes = ByteArray(headerLen)
        dis.readFully(headerBytes)
        val header = json.decodeFromString(OmnixBakHeader.serializer(), headerBytes.decodeToString())
        return header to headerBytes
    }

    private fun unwrapPrivateKey(
        wrappedPrivateKeyBase64: String,
        kdfSaltBase64: String,
        kdfIterations: Int,
        passphrase: CharArray,
    ): PrivateKey {
        val dec = Base64.getDecoder()
        val salt = dec.decode(kdfSaltBase64)
        val combined = dec.decode(wrappedPrivateKeyBase64)
        if (combined.size <= GCM_IV_BYTES) {
            throw IllegalArgumentException("Wrapped private key payload is malformed.")
        }
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        val kekBytes = deriveKek(passphrase, salt, kdfIterations)
        val pkcs8Bytes: ByteArray
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kekBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            pkcs8Bytes = try {
                cipher.doFinal(ciphertext)
            } catch (e: AEADBadTagException) {
                throw IllegalArgumentException("Incorrect Recovery Passphrase.", e)
            }
        } finally {
            kekBytes.fill(0)
        }
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8Bytes))
        } finally {
            pkcs8Bytes.fill(0)
        }
    }

    private fun decodePublicKey(publicKeyBase64: String): PublicKey {
        val x509 = Base64.getDecoder().decode(publicKeyBase64)
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(x509))
    }

    private fun deriveKek(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, AES_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun computePublicKeyFingerprint(publicKeyBytes: ByteArray): String {
        return sha256Hex(publicKeyBytes)
            .take(16)
            .uppercase()
            .chunked(4)
            .joinToString("-")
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
