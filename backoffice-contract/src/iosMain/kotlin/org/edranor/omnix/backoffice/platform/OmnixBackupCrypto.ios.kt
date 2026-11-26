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

import org.edranor.omnix.backoffice.util.PureKmpCryptoAndUrl

actual fun generateBackupRecoveryPassphrase(): String =
    PureKmpCryptoAndUrl.formatRecoveryPassphraseFromRandomBytes(PlatformCrypto.secureRandomBytes(24))

actual fun createBackupEncryptionConfig(
    passphrase: CharArray,
    encryptLocalSnapshots: Boolean,
    kdfIterations: Int,
): BackupEncryptionConfig {
    throw UnsupportedOperationException(
        "Backup encryption key provisioning runs on the BackOffice daemon host; configure backup encryption from the host or via daemon RPC.",
    )
}

actual fun verifyBackupEncryptionPassphrase(
    config: BackupEncryptionConfig,
    passphrase: CharArray,
): Boolean = false

actual fun sha256Hex(bytes: ByteArray): String = PlatformCrypto.sha256Hex(bytes)
