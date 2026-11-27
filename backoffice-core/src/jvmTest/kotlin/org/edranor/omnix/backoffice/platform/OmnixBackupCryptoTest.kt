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

import org.edranor.omnix.backoffice.BackofficeAppInfo
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.util.EnumSet
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OmnixBackupCryptoTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("omnix-crypto-test-").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testGenerateRecoveryPassphraseAndKeyConfigWith600kIterations() {
        val p1 = OmnixBackupCrypto.generateRecoveryPassphrase()
        val p2 = OmnixBackupCrypto.generateRecoveryPassphrase()
        assertNotEquals(p1, p2)
        assertTrue(p1.length >= 24)
        assertTrue(p1.count { it == '-' } >= 6)

        val passphrase = p1.toCharArray()
        val cfg = OmnixBackupCrypto.generateKeyConfig(
            passphrase = passphrase,
            encryptLocalSnapshots = false,
            kdfIterations = OmnixBackupCrypto.DEFAULT_KDF_ITERATIONS,
        )
        assertEquals(600_000, cfg.kdfIterations)
        assertTrue(Regex("^[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}$").matches(cfg.keyFingerprint))
        assertTrue(OmnixBackupCrypto.verifyPassphrase(cfg, p1.toCharArray()))
        assertFalse(OmnixBackupCrypto.verifyPassphrase(cfg, "incorrect-recovery-phrase".toCharArray()))
    }

    @Test
    fun testEncryptInspectAndDecryptRoundTripBackofficeOnlyAndFullSuite() {
        val phrase = "amber-falcon-crown-mint-harbor-velvet-4821"
        val cfg = OmnixBackupCrypto.generateKeyConfig(
            passphrase = phrase.toCharArray(),
            kdfIterations = 100_000,
        )

        val boBytes = ByteArray(16_384) { (it * 31 + 7).toByte() }
        val coinsBytes = ByteArray(12_000) { (it * 17 + 3).toByte() }
        val stampsBytes = ByteArray(8_500) { (it * 13 + 5).toByte() }

        val boFile = File(tempDir, "backoffice.db").apply { writeBytes(boBytes) }
        val coinsFile = File(tempDir, "coins.db").apply { writeBytes(coinsBytes) }
        val stampsFile = File(tempDir, "stamps.db").apply { writeBytes(stampsBytes) }

        val singleOut = File(tempDir, "single.omnixbak")
        OmnixBackupCrypto.writeEncryptedArchive(
            OmnixBackupCrypto.EncryptedArchiveWriteRequest(
                backofficeDbFile = boFile,
                warehouseDbFiles = emptyList(),
                outputFile = singleOut,
                encryptionConfig = cfg,
                listingCount = 42L,
                customerCount = 9L,
                orderCount = 15L,
                assetCount = 3L,
            ),
        )
        assertTrue(OmnixBackupCrypto.isOmnixBakFile(singleOut))
        val singleHdr = OmnixBackupCrypto.inspectEnvelopeHeader(singleOut)
        assertEquals("BACKOFFICE_ONLY", singleHdr.bundleType)
        assertEquals(42L, singleHdr.listingCount)
        assertEquals(9L, singleHdr.customerCount)
        assertEquals(15L, singleHdr.orderCount)
        assertEquals(3L, singleHdr.assetCount)
        assertTrue(singleHdr.warehouseDbNames.isEmpty())

        val suiteOut = File(tempDir, "suite.omnixbak")
        OmnixBackupCrypto.writeEncryptedArchive(
            OmnixBackupCrypto.EncryptedArchiveWriteRequest(
                backofficeDbFile = boFile,
                warehouseDbFiles = listOf(coinsFile, stampsFile),
                outputFile = suiteOut,
                encryptionConfig = cfg,
                listingCount = 42L,
                customerCount = 9L,
                orderCount = 15L,
                assetCount = 3L,
            ),
        )
        val suiteHdr = OmnixBackupCrypto.inspectEnvelopeHeader(suiteOut)
        assertEquals("FULL_SUITE", suiteHdr.bundleType)
        assertEquals(listOf("coins.db", "stamps.db"), suiteHdr.warehouseDbNames)

        val extractDir = File(tempDir, "extracted")
        val extracted = OmnixBackupCrypto.decryptAndExtractArchive(
            archiveFile = suiteOut,
            passphrase = phrase.toCharArray(),
            extractDir = extractDir,
        )
        assertEquals("FULL_SUITE", extracted.bundleType)
        assertContentEquals(boBytes, extracted.backofficeDbFile.readBytes())
        assertEquals(2, extracted.warehouseDbFiles.size)
        assertContentEquals(coinsBytes, extracted.warehouseDbFiles[0].readBytes())
        assertContentEquals(stampsBytes, extracted.warehouseDbFiles[1].readBytes())
    }

    @Test
    fun testWrongPassphraseAadTamperingAndCiphertextTamperingFail() {
        val phrase = "sovereign-vault-emerald-quill-8192"
        val cfg = OmnixBackupCrypto.generateKeyConfig(
            passphrase = phrase.toCharArray(),
            kdfIterations = 100_000,
        )
        val boFile = File(tempDir, "backoffice.db").apply { writeBytes(ByteArray(8192) { it.toByte() }) }
        val archive = File(tempDir, "protected.omnixbak")
        OmnixBackupCrypto.writeEncryptedArchive(
            OmnixBackupCrypto.EncryptedArchiveWriteRequest(
                backofficeDbFile = boFile,
                warehouseDbFiles = emptyList(),
                outputFile = archive,
                encryptionConfig = cfg,
                listingCount = 1L,
                customerCount = 1L,
                orderCount = 1L,
                assetCount = 0L,
            ),
        )

        assertFailsWith<IllegalArgumentException> {
            OmnixBackupCrypto.decryptAndExtractArchive(
                archiveFile = archive,
                passphrase = "wrong-passphrase-value".toCharArray(),
                extractDir = File(tempDir, "extract-wrong"),
            )
        }

        // Tamper with cleartext AAD header JSON while preserving exact byte length
        val originalBytes = archive.readBytes()
        val headerLen = ByteBuffer.wrap(originalBytes, 9, 4).int
        val headerStart = 13
        val headerStr = originalBytes.copyOfRange(headerStart, headerStart + headerLen).decodeToString()
        val currentVersion = BackofficeAppInfo.APP_VERSION
        val tamperedVersion = if (currentVersion.startsWith("9")) "8" + currentVersion.drop(1) else "9" + currentVersion.drop(1)
        val tamperedHeaderBytes = headerStr.replace("\"appVersion\":\"$currentVersion\"", "\"appVersion\":\"$tamperedVersion\"").encodeToByteArray()
        assertEquals(headerLen, tamperedHeaderBytes.size)
        val aadTampered = originalBytes.copyOf()
        System.arraycopy(tamperedHeaderBytes, 0, aadTampered, headerStart, headerLen)
        val aadTamperedFile = File(tempDir, "tampered-aad.omnixbak").apply { writeBytes(aadTampered) }

        assertFailsWith<IllegalArgumentException> {
            OmnixBackupCrypto.decryptAndExtractArchive(
                archiveFile = aadTamperedFile,
                passphrase = phrase.toCharArray(),
                extractDir = File(tempDir, "extract-aad"),
            )
        }

        // Tamper with GCM ciphertext / tag byte
        val ctTampered = originalBytes.copyOf()
        ctTampered[ctTampered.size - 1] = (ctTampered[ctTampered.size - 1].toInt() xor 0xFF).toByte()
        val ctTamperedFile = File(tempDir, "tampered-ct.omnixbak").apply { writeBytes(ctTampered) }

        assertFailsWith<IllegalArgumentException> {
            OmnixBackupCrypto.decryptAndExtractArchive(
                archiveFile = ctTamperedFile,
                passphrase = phrase.toCharArray(),
                extractDir = File(tempDir, "extract-ct"),
            )
        }
    }

    @Test
    fun testPosixPermissionsHardenedOnFilesAndDirectories() {
        val secretDir = File(tempDir, "private-dir").apply { mkdirs() }
        val secretFile = File(secretDir, "secret.db").apply { writeText("sqlite") }
        val posixView = Files.getFileAttributeView(secretFile.toPath(), PosixFileAttributeView::class.java)
            ?: return // Skip POSIX assertion on non-POSIX filesystems

        // Widen permissions first so we verify hardener narrows them
        posixView.setPermissions(
            EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.GROUP_READ,
                PosixFilePermission.OTHERS_READ,
            ),
        )

        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(secretDir)
        FilesystemPermissionHardener.hardenFileOwnerOnly(secretFile)

        val dirPerms = Files.getPosixFilePermissions(secretDir.toPath())
        val filePerms = Files.getPosixFilePermissions(secretFile.toPath())
        assertEquals(
            EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
            ),
            dirPerms,
        )
        assertEquals(
            EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
            ),
            filePerms,
        )
    }
}
