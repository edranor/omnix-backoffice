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

data class SettingDecryptResult(
    val plaintext: String,
    val needsRewrap: Boolean,
)

expect object BackofficeSecretVault {
    val SECRET_SETTING_KEYS: Set<String>
    fun isSecretSettingKey(key: String): Boolean
    fun encryptSettingValue(db: BackofficeDatabase, key: String, plaintext: String): String
    fun decryptSettingValue(db: BackofficeDatabase, key: String, stored: String): SettingDecryptResult?
}
