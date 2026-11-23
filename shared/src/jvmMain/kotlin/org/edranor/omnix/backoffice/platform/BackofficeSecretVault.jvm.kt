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

import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.sql.Connection
import java.sql.DriverManager
import java.util.Base64
import java.util.WeakHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

actual object BackofficeSecretVault {

    actual val SECRET_SETTING_KEYS: Set<String> = setOf(
        "storefront_token",
        "pulse_api_key",
        "local_ipc_token",
        "smtp_pass",
        "payment_paypal_secret",
        "payment_stripe_sec",
        "storefront_config_json",
    )

    private const val ENC_PREFIX = "enc:bo1:"
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
    private const val AES_KEY_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val lock = Any()
    private val secureRandom = SecureRandom()
    private val dbFiles = WeakHashMap<BackofficeDatabase, File>()
    private val memoryKeys = WeakHashMap<BackofficeDatabase, SecretKey>()

    actual fun isSecretSettingKey(key: String): Boolean = key in SECRET_SETTING_KEYS

    fun registerDatabaseFile(db: BackofficeDatabase, dbFile: File) {
        synchronized(lock) {
            dbFiles[db] = dbFile.canonicalFile
        }
    }

    fun kekFileFor(dbFile: File): File {
        val canonicalDb = dbFile.canonicalFile
        val parent = canonicalDb.parentFile ?: File(".")
        return File(parent, ".${canonicalDb.name}.kek")
    }

    private fun resolveSecretKey(db: BackofficeDatabase): SecretKey {
        val dbFile = synchronized(lock) { dbFiles[db] }
        if (dbFile != null) {
            return resolveOrCreateFileKek(dbFile)
        }
        return synchronized(lock) {
            memoryKeys.getOrPut(db) {
                val raw = ByteArray(AES_KEY_BYTES)
                secureRandom.nextBytes(raw)
                SecretKeySpec(raw, "AES")
            }
        }
    }

    private fun readFileKekIfExists(dbFile: File): SecretKey? {
        val kekFile = kekFileFor(dbFile)
        if (!kekFile.exists() || !kekFile.isFile) return null
        val bytes = kekFile.readBytes()
        if (bytes.size != AES_KEY_BYTES) return null
        FilesystemPermissionHardener.hardenFileOwnerOnly(kekFile)
        return SecretKeySpec(bytes, "AES")
    }

    private fun resolveOrCreateFileKek(dbFile: File): SecretKey {
        synchronized(lock) {
            readFileKekIfExists(dbFile)?.let { return it }

            val kekFile = kekFileFor(dbFile)
            val parent = kekFile.parentFile ?: File(".")
            parent.mkdirs()
            FilesystemPermissionHardener.hardenDirectoryOwnerOnly(parent)

            val raw = ByteArray(AES_KEY_BYTES)
            secureRandom.nextBytes(raw)
            val tmp = File(parent, ".${kekFile.name}.tmp-${System.nanoTime()}")
            try {
                tmp.writeBytes(raw)
                FilesystemPermissionHardener.hardenFileOwnerOnly(tmp)
                Files.move(tmp.toPath(), kekFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                FilesystemPermissionHardener.hardenFileOwnerOnly(kekFile)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            return SecretKeySpec(raw, "AES")
        }
    }

    private fun encryptWithKey(secretKey: SecretKey, key: String, plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val iv = ByteArray(GCM_IV_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$ENC_PREFIX${encoder.encodeToString(iv)}:${encoder.encodeToString(ciphertext)}"
    }

    private fun decryptWithKey(secretKey: SecretKey, key: String, stored: String): String? {
        val parts = stored.removePrefix(ENC_PREFIX).split(':')
        if (parts.size != 2) return null
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(parts[0])
            val ciphertext = decoder.decode(parts[1])
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(key.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            BackofficeLogger.warn("BackofficeSecretVault", "Failed to decrypt secret setting '$key': ${e.message ?: e::class.simpleName}", e)
            null
        }
    }

    actual fun encryptSettingValue(db: BackofficeDatabase, key: String, plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        return encryptWithKey(resolveSecretKey(db), key, plaintext)
    }

    actual fun decryptSettingValue(db: BackofficeDatabase, key: String, stored: String): SettingDecryptResult? {
        if (stored.isEmpty()) return SettingDecryptResult("", needsRewrap = false)
        if (!stored.startsWith(ENC_PREFIX)) {
            return SettingDecryptResult(stored, needsRewrap = true)
        }
        val plain = decryptWithKey(resolveSecretKey(db), key, stored) ?: return null
        return SettingDecryptResult(plain, needsRewrap = false)
    }

    /**
     * Unwraps any local `.kek`-encrypted secret rows inside a temporary backup staging SQLite file
     * right before `.omnixbak` passphrase encryption so disaster-recovery archives restore on any host.
     */
    fun unwrapStagingSnapshotSettings(sourceDbFile: File, stagingDbFile: File) {
        val secretKey = synchronized(lock) { readFileKekIfExists(sourceDbFile) } ?: return
        DriverManager.getConnection("jdbc:sqlite:${stagingDbFile.absolutePath}").use { conn ->
            val hasSettingsTable = conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'backoffice_settings';").use { rs ->
                    rs.next()
                }
            }
            if (!hasSettingsTable) return

            val updates = mutableListOf<Pair<String, String>>()
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT key, value FROM backoffice_settings WHERE value LIKE 'enc:bo1:%';").use { rs ->
                    while (rs.next()) {
                        val k = rs.getString(1) ?: continue
                        val v = rs.getString(2) ?: continue
                        val plain = decryptWithKey(secretKey, k, v)
                        if (plain != null) {
                            updates.add(k to plain)
                        }
                    }
                }
            }
            if (updates.isEmpty()) return

            val prevAuto = conn.autoCommit
            try {
                conn.autoCommit = false
                conn.prepareStatement("UPDATE backoffice_settings SET value = ? WHERE key = ?;").use { stmt ->
                    for ((k, plain) in updates) {
                        stmt.setString(1, plain)
                        stmt.setString(2, k)
                        stmt.addBatch()
                    }
                    stmt.executeBatch()
                }
                conn.commit()
            } catch (e: Exception) {
                try {
                    conn.rollback()
                } catch (re: Exception) {
                    BackofficeLogger.warn("BackofficeSecretVault", "Rollback failed during secret setting update: ${re.message ?: re::class.simpleName}", re)
                }
                throw e
            } finally {
                try {
                    conn.autoCommit = prevAuto
                } catch (ae: Exception) {
                    BackofficeLogger.warn("BackofficeSecretVault", "Failed to restore autoCommit after secret setting update: ${ae.message ?: ae::class.simpleName}", ae)
                }
            }
        }
    }

    /**
     * Ensures all non-empty secret settings in [targetDbFile] are wrapped with [targetDbFile]'s local `.kek`.
     */
    fun rewrapDatabaseSettings(targetDbFile: File) {
        val props = java.util.Properties().apply {
            setProperty("busy_timeout", "30000")
            setProperty("foreign_keys", "true")
        }
        DriverManager.getConnection("jdbc:sqlite:${targetDbFile.absolutePath}", props).use { conn ->
            rewrapDatabaseSettings(conn, targetDbFile)
        }
    }

    /**
     * Rewraps all plaintext secret settings using an existing [Connection] (e.g., inside an exclusive
     * restore critical section on [org.edranor.omnix.backoffice.database.PooledSqliteDriver]).
     */
    fun rewrapDatabaseSettings(conn: Connection, targetDbFile: File) {
        val hasSettingsTable = conn.createStatement().use { stmt ->
            stmt.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'backoffice_settings';").use { rs ->
                rs.next()
            }
        }
        if (!hasSettingsTable) return

        val placeholders = SECRET_SETTING_KEYS.joinToString(",") { "?" }
        val plaintextRows = mutableListOf<Pair<String, String>>()
        conn.prepareStatement("SELECT key, value FROM backoffice_settings WHERE key IN ($placeholders);").use { stmt ->
            SECRET_SETTING_KEYS.forEachIndexed { idx, k -> stmt.setString(idx + 1, k) }
            stmt.executeQuery().use { rs ->
                while (rs.next()) {
                    val k = rs.getString(1) ?: continue
                    val v = rs.getString(2) ?: continue
                    if (v.isNotEmpty() && !v.startsWith(ENC_PREFIX)) {
                        plaintextRows.add(k to v)
                    }
                }
            }
        }
        if (plaintextRows.isEmpty()) return

        val secretKey = resolveOrCreateFileKek(targetDbFile)
        val prevAuto = conn.autoCommit
        try {
            conn.autoCommit = false
            conn.prepareStatement("UPDATE backoffice_settings SET value = ? WHERE key = ?;").use { stmt ->
                for ((k, plain) in plaintextRows) {
                    stmt.setString(1, encryptWithKey(secretKey, k, plain))
                    stmt.setString(2, k)
                    stmt.addBatch()
                }
                stmt.executeBatch()
            }
            conn.commit()
        } catch (e: Exception) {
            try {
                conn.rollback()
            } catch (re: Exception) {
                BackofficeLogger.warn("BackofficeSecretVault", "Rollback failed during secret setting update: ${re.message ?: re::class.simpleName}", re)
            }
            throw e
        } finally {
            try {
                conn.autoCommit = prevAuto
            } catch (ae: Exception) {
                BackofficeLogger.warn("BackofficeSecretVault", "Failed to restore autoCommit after secret setting update: ${ae.message ?: ae::class.simpleName}", ae)
            }
        }
    }
}
