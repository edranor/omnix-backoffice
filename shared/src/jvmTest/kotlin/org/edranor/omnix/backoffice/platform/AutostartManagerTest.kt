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
}
