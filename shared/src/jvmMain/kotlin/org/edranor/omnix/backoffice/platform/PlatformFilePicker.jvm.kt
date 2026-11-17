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

import java.awt.FileDialog
import java.awt.Frame
import java.io.File

class JvmPlatformFilePicker : PlatformFilePicker {

    private fun expandHome(raw: String): String {
        val userHome = System.getProperty("user.home") ?: ""
        return when {
            raw.startsWith("~/") -> userHome + raw.removePrefix("~")
            raw == "~" -> userHome
            else -> raw
        }
    }

    private fun configureDialogInitialPath(dialog: FileDialog, initialPath: String?, forSave: Boolean) {
        if (initialPath.isNullOrBlank()) return
        try {
            val f = File(expandHome(initialPath))
            if (forSave) {
                val targetDir = if (f.isDirectory) f else f.parentFile
                if (targetDir != null && targetDir.exists()) {
                    dialog.directory = targetDir.absolutePath
                }
            } else if (f.exists()) {
                dialog.directory = if (f.isDirectory) f.absolutePath else f.parent
                if (!f.isDirectory) dialog.file = f.name
            }
        } catch (_: Exception) {
        }
    }

    override fun pickDatabaseFile(title: String, initialPath: String?): String? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        configureDialogInitialPath(dialog, initialPath, forSave = false)
        dialog.setFilenameFilter { _, name ->
            name.endsWith(".db", ignoreCase = true) || name.endsWith(".sqlite", ignoreCase = true)
        }
        dialog.isVisible = true

        val file = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, file).absolutePath
    }

    override fun pickBackupFile(title: String, initialPath: String?): String? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        configureDialogInitialPath(dialog, initialPath, forSave = false)
        dialog.setFilenameFilter { _, name ->
            val lower = name.lowercase()
            lower.endsWith(".omnixbak") ||
                lower.endsWith(".db") ||
                lower.endsWith(".sqlite") ||
                lower.endsWith(".zip")
        }
        dialog.isVisible = true

        val file = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, file).absolutePath
    }

    override fun pickSaveDatabaseFile(
        title: String,
        suggestedFileName: String,
        initialPath: String?,
    ): String? = pickSaveFile(
        title = title,
        suggestedFileName = suggestedFileName,
        allowedExtensions = listOf("db", "sqlite"),
        initialPath = initialPath,
    )

    override fun pickSaveFile(
        title: String,
        suggestedFileName: String,
        allowedExtensions: List<String>,
        initialPath: String?,
    ): String? {
        val normalizedExts = allowedExtensions
            .map { "." + it.trim().trimStart('.').lowercase() }
            .filter { it.length > 1 }
            .distinct()
        val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE)
        configureDialogInitialPath(dialog, initialPath, forSave = true)
        dialog.file = suggestedFileName
        if (normalizedExts.isNotEmpty()) {
            dialog.setFilenameFilter { _, name ->
                val lower = name.lowercase()
                normalizedExts.any { lower.endsWith(it) }
            }
        }
        dialog.isVisible = true

        val chosenFile = dialog.file ?: return null
        val chosenDir = dialog.directory ?: return null
        val lowerChosen = chosenFile.lowercase()
        val finalName = if (normalizedExts.isEmpty() || normalizedExts.any { lowerChosen.endsWith(it) }) {
            chosenFile
        } else {
            "$chosenFile${normalizedExts.first()}"
        }
        return File(chosenDir, finalName).absolutePath
    }

    override fun pickDatabaseFolder(title: String, initialPath: String?): String? {
        return try {
            val chooser = javax.swing.JFileChooser().apply {
                dialogTitle = title
                fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
                if (!initialPath.isNullOrBlank()) {
                    val userHome = System.getProperty("user.home") ?: ""
                    val expanded = if (initialPath.startsWith("~/")) {
                        userHome + initialPath.removePrefix("~")
                    } else if (initialPath == "~") {
                        userHome
                    } else {
                        initialPath
                    }
                    val f = File(expanded)
                    if (f.exists()) {
                        currentDirectory = if (f.isDirectory) f else f.parentFile
                    }
                }
            }
            val result = chooser.showOpenDialog(null)
            if (result == javax.swing.JFileChooser.APPROVE_OPTION) {
                chooser.selectedFile?.absolutePath
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun pickImageFile(title: String, initialPath: String?): String? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        if (!initialPath.isNullOrBlank()) {
            val userHome = System.getProperty("user.home") ?: ""
            val expanded = if (initialPath.startsWith("~/")) {
                userHome + initialPath.removePrefix("~")
            } else if (initialPath == "~") {
                userHome
            } else {
                initialPath
            }
            try {
                val f = File(expanded)
                if (f.exists()) {
                    dialog.directory = if (f.isDirectory) f.absolutePath else f.parent
                    if (!f.isDirectory) dialog.file = f.name
                }
            } catch (_: Exception) {}
        }
        dialog.setFilenameFilter { _, name ->
            val lower = name.lowercase()
            lower.endsWith(".jpg") ||
                lower.endsWith(".jpeg") ||
                lower.endsWith(".png") ||
                lower.endsWith(".webp") ||
                lower.endsWith(".gif")
        }
        dialog.isVisible = true

        val file = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, file).absolutePath
    }

    override fun pickJsonFile(title: String, initialPath: String?): String? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        if (!initialPath.isNullOrBlank()) {
            val userHome = System.getProperty("user.home") ?: ""
            val expanded = when {
                initialPath.startsWith("~/") -> userHome + initialPath.removePrefix("~")
                initialPath == "~" -> userHome
                else -> initialPath
            }
            try {
                val f = File(expanded)
                if (f.exists()) {
                    dialog.directory = if (f.isDirectory) f.absolutePath else f.parent
                    if (!f.isDirectory) dialog.file = f.name
                }
            } catch (_: Exception) {}
        }
        dialog.setFilenameFilter { _, name ->
            name.lowercase().endsWith(".json")
        }
        dialog.isVisible = true

        val file = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, file).absolutePath
    }

    override fun pickDirectory(title: String, initialPath: String?): String? =
        pickDatabaseFolder(title, initialPath)
}
