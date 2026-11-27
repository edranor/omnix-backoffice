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

import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutostartManagerTest {

    private lateinit var tempDir: File
    private lateinit var manager: AutostartManager

    @Before
    fun setUp() {
        tempDir = File.createTempFile("autostart_test", "")
        tempDir.delete()
        tempDir.mkdirs()

        manager = AutostartManager(
            appPathOverride = "/opt/omnix/bin/omnix-backoffice",
            customAutostartDir = tempDir,
        )
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun testGetAutostartCommand() {
        assertEquals("/opt/omnix/bin/omnix-backoffice --daemon", manager.getAutostartCommand())
    }

    @Test
    fun testGetAutostartCommandWithSpacesQuotesPath() {
        val spacedManager = AutostartManager(
            appPathOverride = "/Applications/Omnix BackOffice.app/Contents/MacOS/omnix-backoffice",
            customAutostartDir = tempDir,
        )
        assertEquals(
            "\"/Applications/Omnix BackOffice.app/Contents/MacOS/omnix-backoffice\" --daemon",
            spacedManager.getAutostartCommand(),
        )
    }

    @Test
    fun testEnableAndDisableAutostartCreatesAndDeletesFile() {
        assertFalse(manager.isAutostartEnabled())

        // Enable
        val success = manager.setAutostartEnabled(true)
        assertTrue(success)
        assertTrue(manager.isAutostartEnabled())

        // Verify content created
        val os = System.getProperty("os.name", "").lowercase()
        if (os.contains("linux")) {
            val file = manager.getLinuxAutostartFile()
            assertTrue(file.exists())
            val content = file.readText()
            assertTrue(content.contains("[Desktop Entry]"))
            assertTrue(content.contains("Exec=/opt/omnix/bin/omnix-backoffice --daemon"))
            assertTrue(content.contains("X-GNOME-Autostart-enabled=true"))
        } else if (os.contains("mac")) {
            val file = manager.getMacLaunchAgentFile()
            assertTrue(file.exists())
            val content = file.readText()
            assertTrue(content.contains("<string>org.edranor.omnix.backoffice</string>"))
            assertTrue(content.contains("<string>--daemon</string>"))
        }

        // Disable
        val disableSuccess = manager.setAutostartEnabled(false)
        assertTrue(disableSuccess)
        assertFalse(manager.isAutostartEnabled())
    }

    @Test
    fun testEscapeWindowsProcessArgEscapesEmbeddedQuotes() {
        val raw = "\"C:\\Users\\robert\\AppData\\Local\\Omnix BackOffice\\Omnix BackOffice.exe\" --daemon"
        val escaped = AutostartManager.escapeWindowsProcessArg(raw)
        assertEquals(
            "\\\"C:\\Users\\robert\\AppData\\Local\\Omnix BackOffice\\Omnix BackOffice.exe\\\" --daemon",
            escaped,
        )
    }

    @Test
    fun testEscapeWindowsProcessArgLeavesUnquotedCommandIntact() {
        val raw = "C:\\Omnix\\omnix-backoffice.exe --daemon"
        assertEquals(raw, AutostartManager.escapeWindowsProcessArg(raw))
    }

    @Test
    fun testWindowsRegistryAutostartEscapesQuotedExecutablePath() {
        val recordedCommands = mutableListOf<List<String>>()
        var registryPresent = false

        val winManager = AutostartManager(
            appPathOverride = "C:\\Users\\robert\\AppData\\Local\\Omnix BackOffice\\Omnix BackOffice.exe",
            customAutostartDir = null,
            osNameProvider = { "Windows 11" },
            windowsCommandRunner = { cmd ->
                recordedCommands.add(cmd)
                when (cmd.getOrNull(1)) {
                    "query" -> AutostartManager.ProcessResult(if (registryPresent) 0 else 1, "")
                    "add" -> {
                        registryPresent = true
                        AutostartManager.ProcessResult(0, "The operation completed successfully.")
                    }
                    "delete" -> {
                        if (registryPresent) {
                            registryPresent = false
                            AutostartManager.ProcessResult(0, "The operation completed successfully.")
                        } else {
                            AutostartManager.ProcessResult(1, "ERROR: The system was unable to find the specified registry key or value.")
                        }
                    }
                    else -> AutostartManager.ProcessResult(1, "Unknown command")
                }
            },
        )

        // Disabling when already disabled should succeed without invoking reg delete
        assertTrue(winManager.setAutostartEnabled(false))
        assertEquals(1, recordedCommands.size)
        assertEquals("query", recordedCommands[0][1])

        // Enabling should invoke reg add with escaped embedded quotes in /d argument
        assertTrue(winManager.setAutostartEnabled(true))
        assertTrue(winManager.isAutostartEnabled())

        val addCommand = recordedCommands.first { it[1] == "add" }
        val dataIdx = addCommand.indexOf("/d")
        assertTrue(dataIdx >= 0)
        assertEquals(
            "\\\"C:\\Users\\robert\\AppData\\Local\\Omnix BackOffice\\Omnix BackOffice.exe\\\" --daemon",
            addCommand[dataIdx + 1],
        )

        // Disabling when enabled should invoke reg delete and succeed
        assertTrue(winManager.setAutostartEnabled(false))
        assertFalse(winManager.isAutostartEnabled())
        assertTrue(recordedCommands.any { it[1] == "delete" })
    }

    @Test
    fun testWindowsRegistryAutostartDisableFailsOnAccessDenied() {
        val winManager = AutostartManager(
            appPathOverride = "C:\\Users\\robert\\AppData\\Local\\Omnix BackOffice\\Omnix BackOffice.exe",
            customAutostartDir = null,
            osNameProvider = { "Windows 11" },
            windowsCommandRunner = {
                AutostartManager.ProcessResult(1, "ERROR: Access is denied.")
            },
        )

        assertFalse(winManager.setAutostartEnabled(false))
    }
}
