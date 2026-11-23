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

interface PlatformFilePicker {
    fun pickDatabaseFile(title: String = "Select Omnix Database", initialPath: String? = null): String?
    fun pickBackupFile(title: String = "Select BackOffice Backup", initialPath: String? = null): String? =
        pickDatabaseFile(title, initialPath)
    fun pickSaveDatabaseFile(
        title: String = "Export BackOffice Backup",
        suggestedFileName: String = "backoffice-backup.db",
        initialPath: String? = null,
    ): String? = null
    fun pickSaveFile(
        title: String = "Save File",
        suggestedFileName: String,
        allowedExtensions: List<String>,
        initialPath: String? = null,
    ): String? = pickSaveDatabaseFile(title, suggestedFileName, initialPath)
    fun pickDatabaseFolder(title: String = "Select Omnix Databases Folder", initialPath: String? = null): String? = null
    fun pickImageFile(title: String = "Select Image", initialPath: String? = null): String? = null
    fun pickJsonFile(title: String = "Select OCF JSON File", initialPath: String? = null): String? = null
    fun pickDirectory(title: String = "Select Folder", initialPath: String? = null): String? =
        pickDatabaseFolder(title, initialPath)
}
