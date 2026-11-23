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

import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlatformFilePickerTest {

    @Test
    fun testLinuxNonKdeUsesZenityFirstAndSkipsSwingFallback() {
        val tempDir = Files.createTempDirectory("omnix_picker_test_").toFile()
        try {
            val commandsRun = mutableListOf<List<String>>()
            var swingCalled = false
            val picker = JvmPlatformFilePicker(
                osNameProvider = { "Linux" },
                desktopEnvProvider = { "GNOME" },
                commandRunner = { cmd ->
                    commandsRun += cmd
                    NativePickerOutcome.Selected("/mnt/backups/omnix")
                },
                swingFallbackPicker = { _, _ ->
                    swingCalled = true
                    "/swing/fallback"
                },
            )

            val result = picker.pickDirectory("Select Auto-Backup Folder", tempDir.absolutePath)

            assertEquals("/mnt/backups/omnix", result)
            assertFalse(swingCalled)
            assertEquals(1, commandsRun.size)
            val cmd = commandsRun.single()
            assertEquals("zenity", cmd.first())
            assertTrue(cmd.contains("--file-selection"))
            assertTrue(cmd.contains("--directory"))
            assertTrue(cmd.contains("--title=Select Auto-Backup Folder"))
            assertTrue(cmd.contains("--filename=${tempDir.absolutePath}${File.separator}"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testLinuxKdePrefersKdialogAndFallsBackToZenityIfMissing() {
        val commandsRun = mutableListOf<List<String>>()
        val picker = JvmPlatformFilePicker(
            osNameProvider = { "Linux" },
            desktopEnvProvider = { "KDE" },
            commandRunner = { cmd ->
                commandsRun += cmd
                if (cmd.first() == "kdialog") {
                    NativePickerOutcome.Unavailable
                } else {
                    NativePickerOutcome.Selected("/home/collector/backups")
                }
            },
            swingFallbackPicker = { _, _ -> "/swing/fallback" },
        )

        val result = picker.pickDatabaseFolder("Select Auto-Backup Folder", null)

        assertEquals("/home/collector/backups", result)
        assertEquals(listOf("kdialog", "zenity"), commandsRun.map { it.first() })
    }

    @Test
    fun testNativeDialogCancelDoesNotFallBackToSwing() {
        val commandsRun = mutableListOf<List<String>>()
        var swingCalled = false
        val picker = JvmPlatformFilePicker(
            osNameProvider = { "Linux" },
            desktopEnvProvider = { "ubuntu:GNOME" },
            commandRunner = { cmd ->
                commandsRun += cmd
                NativePickerOutcome.Cancelled
            },
            swingFallbackPicker = { _, _ ->
                swingCalled = true
                "/swing/fallback"
            },
        )

        val result = picker.pickDirectory("Select Auto-Backup Folder", null)

        assertNull(result)
        assertFalse(swingCalled)
        assertEquals(1, commandsRun.size)
    }

    @Test
    fun testFallsBackToSwingOnlyWhenNoNativeToolIsAvailable() {
        var swingCalled = false
        val picker = JvmPlatformFilePicker(
            osNameProvider = { "Linux" },
            desktopEnvProvider = { "XFCE" },
            commandRunner = { NativePickerOutcome.Unavailable },
            swingFallbackPicker = { title, _ ->
                swingCalled = true
                assertEquals("Select Auto-Backup Folder", title)
                "/fallback/dir"
            },
        )

        val result = picker.pickDirectory("Select Auto-Backup Folder", null)

        assertTrue(swingCalled)
        assertEquals("/fallback/dir", result)
    }

    @Test
    fun testMacUsesNativeMacDirectoryPicker() {
        var macCalled = false
        var swingCalled = false
        val picker = JvmPlatformFilePicker(
            osNameProvider = { "Mac OS X" },
            macDirectoryPicker = { title, _ ->
                macCalled = true
                assertEquals("Select Auto-Backup Folder", title)
                NativePickerOutcome.Selected("/Users/collector/Backups")
            },
            swingFallbackPicker = { _, _ ->
                swingCalled = true
                "/swing/fallback"
            },
        )

        val result = picker.pickDirectory("Select Auto-Backup Folder", null)

        assertTrue(macCalled)
        assertFalse(swingCalled)
        assertEquals("/Users/collector/Backups", result)
    }

    @Test
    fun testWindowsCommandEscapesSingleQuotesAndUsesNativeFolderDialog() {
        val commandsRun = mutableListOf<List<String>>()
        val picker = JvmPlatformFilePicker(
            osNameProvider = { "Windows 11" },
            commandRunner = { cmd ->
                commandsRun += cmd
                NativePickerOutcome.Selected("D:\\Backups\\Omnix")
            },
            swingFallbackPicker = { _, _ -> "/swing/fallback" },
        )

        val result = picker.pickDirectory("Collector's Backup Folder", null)

        assertEquals("D:\\Backups\\Omnix", result)
        assertEquals(1, commandsRun.size)
        val cmd = commandsRun.single()
        assertEquals("powershell", cmd.first())
        assertTrue(cmd.last().contains("FolderBrowserDialog"))
        assertTrue(cmd.last().contains("Collector''s Backup Folder"))
    }
}
