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
import java.io.IOException

internal sealed class NativePickerOutcome {
    data class Selected(val path: String) : NativePickerOutcome()
    data object Cancelled : NativePickerOutcome()
    data object Unavailable : NativePickerOutcome()
}

class JvmPlatformFilePicker internal constructor(
    private val osNameProvider: () -> String = { System.getProperty("os.name").orEmpty() },
    private val desktopEnvProvider: () -> String = { System.getenv("XDG_CURRENT_DESKTOP").orEmpty() },
    private val commandRunner: (List<String>) -> NativePickerOutcome = ::runNativePickerCommand,
    private val macDirectoryPicker: (String, File?) -> NativePickerOutcome = ::pickDirectoryMacNative,
    private val swingFallbackPicker: (String, File?) -> String? = ::pickDirectorySwingFallback,
) : PlatformFilePicker {

    constructor() : this(
        osNameProvider = { System.getProperty("os.name").orEmpty() },
        desktopEnvProvider = { System.getenv("XDG_CURRENT_DESKTOP").orEmpty() },
        commandRunner = ::runNativePickerCommand,
        macDirectoryPicker = ::pickDirectoryMacNative,
        swingFallbackPicker = ::pickDirectorySwingFallback,
    )

    private fun expandHome(raw: String): String {
        val userHome = System.getProperty("user.home") ?: ""
        return when {
            raw.startsWith("~/") -> userHome + raw.removePrefix("~")
            raw == "~" -> userHome
            else -> raw
        }
    }

    internal fun resolveInitialDirectory(initialPath: String?): File? {
        if (initialPath.isNullOrBlank()) return null
        return try {
            val f = File(expandHome(initialPath.trim()))
            when {
                f.isDirectory && f.exists() -> f
                f.parentFile?.exists() == true -> f.parentFile
                else -> null
            }
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "Failed to resolve initial directory '$initialPath': ${e.message ?: e::class.simpleName}", e)
            null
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
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "Failed to configure dialog initial path '$initialPath': ${e.message ?: e::class.simpleName}", e)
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

    override fun pickDatabaseFolder(title: String, initialPath: String?): String? =
        pickDirectory(title, initialPath)

    override fun pickDirectory(title: String, initialPath: String?): String? {
        val initialDir = resolveInitialDirectory(initialPath)
        val osName = osNameProvider().lowercase()

        val nativeOutcome: NativePickerOutcome = when {
            osName.contains("mac") -> macDirectoryPicker(title, initialDir)
            osName.contains("win") -> commandRunner(buildWindowsFolderCommand(title, initialDir))
            osName.contains("linux") || osName.contains("unix") || osName.contains("nux") -> {
                pickDirectoryLinuxNative(title, initialDir)
            }
            else -> NativePickerOutcome.Unavailable
        }

        return when (nativeOutcome) {
            is NativePickerOutcome.Selected -> nativeOutcome.path
            NativePickerOutcome.Cancelled -> null
            NativePickerOutcome.Unavailable -> swingFallbackPicker(title, initialDir)
        }
    }

    private fun pickDirectoryLinuxNative(title: String, initialDir: File?): NativePickerOutcome {
        val isKde = desktopEnvProvider().contains("kde", ignoreCase = true)
        val commands = if (isKde) {
            listOf(
                buildKdialogCommand(title, initialDir),
                buildZenityCommand(title, initialDir),
            )
        } else {
            listOf(
                buildZenityCommand(title, initialDir),
                buildKdialogCommand(title, initialDir),
            )
        }

        for (command in commands) {
            when (val outcome = commandRunner(command)) {
                is NativePickerOutcome.Selected, NativePickerOutcome.Cancelled -> return outcome
                NativePickerOutcome.Unavailable -> continue
            }
        }
        return NativePickerOutcome.Unavailable
    }

    override fun pickImageFile(title: String, initialPath: String?): String? {
        val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
        configureDialogInitialPath(dialog, initialPath, forSave = false)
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
        configureDialogInitialPath(dialog, initialPath, forSave = false)
        dialog.setFilenameFilter { _, name ->
            name.lowercase().endsWith(".json")
        }
        dialog.isVisible = true

        val file = dialog.file ?: return null
        val dir = dialog.directory ?: return null
        return File(dir, file).absolutePath
    }

    companion object {
        internal fun buildZenityCommand(title: String, initialDir: File?): List<String> = buildList {
            add("zenity")
            add("--file-selection")
            add("--directory")
            add("--title=$title")
            if (initialDir != null) {
                val withTrailingSep = initialDir.absolutePath.trimEnd(File.separatorChar) + File.separator
                add("--filename=$withTrailingSep")
            }
        }

        internal fun buildKdialogCommand(title: String, initialDir: File?): List<String> = listOf(
            "kdialog",
            "--getexistingdirectory",
            initialDir?.absolutePath ?: System.getProperty("user.home").orEmpty(),
            "--title",
            title,
        )

        internal fun buildWindowsFolderCommand(title: String, initialDir: File?): List<String> {
            val escapedTitle = title.replace("'", "''")
            val escapedPath = initialDir?.absolutePath?.replace("'", "''")
            val script = buildString {
                append("Add-Type -AssemblyName System.Windows.Forms; ")
                append("\$d = New-Object System.Windows.Forms.FolderBrowserDialog; ")
                append("\$d.Description = '$escapedTitle'; ")
                append("\$d.UseDescriptionForTitle = \$true; ")
                append("\$d.ShowNewFolderButton = \$true; ")
                if (!escapedPath.isNullOrBlank()) {
                    append("\$d.SelectedPath = '$escapedPath'; ")
                }
                append("if (\$d.ShowDialog() -eq [System.Windows.Forms.DialogResult]::OK) { Write-Output \$d.SelectedPath }")
            }
            return listOf("powershell", "-NoProfile", "-STA", "-Command", script)
        }

        private fun runNativePickerCommand(command: List<String>): NativePickerOutcome {
            return try {
                val process = ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                val output = process.inputStream.bufferedReader().use { reader ->
                    reader.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
                }
                val exitCode = process.waitFor()
                when {
                    exitCode == 0 && !output.isNullOrBlank() -> NativePickerOutcome.Selected(output)
                    exitCode == 0 || exitCode == 1 || exitCode == 5 -> NativePickerOutcome.Cancelled
                    else -> NativePickerOutcome.Unavailable
                }
            } catch (e: IOException) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "Native directory picker I/O unavailable: ${e.message ?: e::class.simpleName}", e)
                NativePickerOutcome.Unavailable
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "Native directory picker failed: ${e.message ?: e::class.simpleName}", e)
                NativePickerOutcome.Unavailable
            }
        }

        private fun pickDirectoryMacNative(title: String, initialDir: File?): NativePickerOutcome {
            val previousProp = System.getProperty("apple.awt.fileDialogForDirectories")
            return try {
                System.setProperty("apple.awt.fileDialogForDirectories", "true")
                val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
                if (initialDir != null && initialDir.exists()) {
                    dialog.directory = initialDir.absolutePath
                }
                dialog.isVisible = true
                val chosenFile = dialog.file
                val chosenDir = dialog.directory
                if (chosenFile != null && chosenDir != null) {
                    NativePickerOutcome.Selected(File(chosenDir, chosenFile).absolutePath)
                } else {
                    NativePickerOutcome.Cancelled
                }
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "macOS native directory picker failed: ${e.message ?: e::class.simpleName}", e)
                NativePickerOutcome.Unavailable
            } finally {
                if (previousProp == null) {
                    System.clearProperty("apple.awt.fileDialogForDirectories")
                } else {
                    System.setProperty("apple.awt.fileDialogForDirectories", previousProp)
                }
            }
        }

        private fun pickDirectorySwingFallback(title: String, initialDir: File?): String? {
            return try {
                val chooser = javax.swing.JFileChooser().apply {
                    dialogTitle = title
                    fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                    isAcceptAllFileFilterUsed = false
                    if (initialDir != null && initialDir.exists()) {
                        currentDirectory = initialDir
                    }
                }
                val result = chooser.showOpenDialog(null)
                if (result == javax.swing.JFileChooser.APPROVE_OPTION) {
                    chooser.selectedFile?.absolutePath
                } else {
                    null
                }
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PlatformFilePicker", "Swing fallback directory picker failed: ${e.message ?: e::class.simpleName}", e)
                null
            }
        }
    }
}
