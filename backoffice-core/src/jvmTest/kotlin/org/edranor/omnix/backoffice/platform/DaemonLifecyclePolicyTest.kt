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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.edranor.omnix.backoffice.database.BackofficeDatabaseManager
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DaemonLifecyclePolicyTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: BackofficeRepository

    @Before
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val db = BackofficeDatabaseManager.initializeDatabase(driver)
        repository = BackofficeRepository(db)
    }

    @After
    fun tearDown() {
        driver.close()
    }

    @Test
    fun unsetSettingDefaultsToActiveServiceAndMinimizesToTrayOnWindowClose() {
        assertFalse(repository.isDaemonPaused())
        assertTrue(repository.isDaemonServiceActive())
        assertEquals(
            WindowCloseAction.MINIMIZE_TO_TRAY,
            DaemonLifecyclePolicy.resolveWindowCloseAction(repository),
        )
    }

    @Test
    fun pausedSettingMarksServiceInactiveAndExitsOnWindowClose() {
        listOf("true", "TRUE", "'true'", " \"True\" ").forEach { settingValue ->
            repository.setSetting("sync_daemon_paused", settingValue)

            assertTrue(repository.isDaemonPaused(), "Expected paused for value=$settingValue")
            assertFalse(repository.isDaemonServiceActive(), "Expected inactive for value=$settingValue")
            assertEquals(
                WindowCloseAction.EXIT_APPLICATION,
                DaemonLifecyclePolicy.resolveWindowCloseAction(repository),
            )
        }
    }

    @Test
    fun reEnablingDaemonRestoresMinimizeToTrayOnWindowClose() {
        repository.setSetting("sync_daemon_paused", "true")
        assertEquals(
            WindowCloseAction.EXIT_APPLICATION,
            DaemonLifecyclePolicy.resolveWindowCloseAction(repository),
        )

        repository.setSetting("sync_daemon_paused", "false")
        assertFalse(repository.isDaemonPaused())
        assertTrue(repository.isDaemonServiceActive())
        assertEquals(
            WindowCloseAction.MINIMIZE_TO_TRAY,
            DaemonLifecyclePolicy.resolveWindowCloseAction(repository),
        )
    }

    @Test
    fun unavailableOrGnomeTrayFallsBackToExitApplicationEvenWhenDaemonActive() {
        assertEquals(
            WindowCloseAction.EXIT_APPLICATION,
            DaemonLifecyclePolicy.resolveWindowCloseAction(repository, trayAvailable = false),
        )

        // GNOME on Linux lacks legacy AWT XEmbed tray rendering by default
        assertFalse(
            DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
                osName = "Linux",
                systemTraySupported = true,
                env = mapOf("XDG_CURRENT_DESKTOP" to "ubuntu:GNOME"),
            ),
        )
        // Explicit OMNIX_FORCE_TRAY=1 overrides GNOME fallback
        assertTrue(
            DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
                osName = "Linux",
                systemTraySupported = true,
                env = mapOf("XDG_CURRENT_DESKTOP" to "GNOME", "OMNIX_FORCE_TRAY" to "1"),
            ),
        )
        // KDE Plasma / macOS / Windows remain tray-enabled when supported
        assertTrue(
            DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
                osName = "Linux",
                systemTraySupported = true,
                env = mapOf("XDG_CURRENT_DESKTOP" to "KDE"),
            ),
        )
        assertTrue(
            DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
                osName = "Mac OS X",
                systemTraySupported = true,
                env = emptyMap(),
            ),
        )
        assertFalse(
            DaemonLifecyclePolicy.isDesktopTrayLikelyVisible(
                osName = "Windows 11",
                systemTraySupported = false,
                env = emptyMap(),
            ),
        )
    }

    @Test
    fun daemonModeKeepsRunningInBackgroundEvenWithoutTray() {
        assertEquals(
            WindowCloseAction.MINIMIZE_TO_TRAY,
            DaemonLifecyclePolicy.resolveWindowCloseAction(
                repository = repository,
                trayAvailable = false,
                keepAliveInBackground = true,
            ),
        )

        // Pausing the daemon still exits cleanly even when launched with --daemon
        repository.setSetting("sync_daemon_paused", "true")
        assertEquals(
            WindowCloseAction.EXIT_APPLICATION,
            DaemonLifecyclePolicy.resolveWindowCloseAction(
                repository = repository,
                trayAvailable = false,
                keepAliveInBackground = true,
            ),
        )
    }
}
