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

import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository

enum class WindowCloseAction {
    MINIMIZE_TO_TRAY,
    EXIT_APPLICATION,
}

object DaemonLifecyclePolicy {
    fun resolveWindowCloseAction(
        isDaemonServiceActive: Boolean,
        trayAvailable: Boolean = true,
        keepAliveInBackground: Boolean = false,
    ): WindowCloseAction {
        return if (isDaemonServiceActive && (trayAvailable || keepAliveInBackground)) {
            WindowCloseAction.MINIMIZE_TO_TRAY
        } else {
            WindowCloseAction.EXIT_APPLICATION
        }
    }

    fun resolveWindowCloseAction(
        repository: BackofficeRepository,
        trayAvailable: Boolean = true,
        keepAliveInBackground: Boolean = false,
    ): WindowCloseAction {
        return resolveWindowCloseAction(
            isDaemonServiceActive = repository.isDaemonServiceActive(),
            trayAvailable = trayAvailable,
            keepAliveInBackground = keepAliveInBackground,
        )
    }

    /**
     * Determines whether an AWT/Compose [SystemTray] icon is likely visible to the user.
     *
     * GNOME Shell on Linux removed legacy XEmbed system tray support (which Java AWT
     * `SystemTray` relies on), even when `SystemTray.isSupported()` reports `true` under
     * XWayland/X11. Minimizing to an invisible tray would strand the user with a running
     * process and no way to reopen or exit it, so GNOME defaults to exiting cleanly on
     * window close unless `OMNIX_FORCE_TRAY=1` is explicitly set.
     */
    fun isDesktopTrayLikelyVisible(
        osName: String,
        systemTraySupported: Boolean,
        env: Map<String, String>,
    ): Boolean {
        if (!systemTraySupported) return false
        val os = osName.lowercase()
        if (!os.contains("linux")) return true
        val forceTray = env["OMNIX_FORCE_TRAY"]?.trim()?.lowercase() in setOf("1", "true", "yes")
        if (forceTray) return true
        val desktopTokens = listOfNotNull(
            env["XDG_CURRENT_DESKTOP"],
            env["XDG_SESSION_DESKTOP"],
            env["DESKTOP_SESSION"],
        ).joinToString(":").lowercase()
        return !desktopTokens.contains("gnome")
    }
}
