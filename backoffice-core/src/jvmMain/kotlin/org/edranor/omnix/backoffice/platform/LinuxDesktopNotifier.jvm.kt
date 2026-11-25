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

import org.edranor.omnix.backoffice.storefront.domain.StorefrontNotificationType
import org.edranor.omnix.backoffice.util.BackofficeLogger

/**
 * Sends Linux freedesktop.org desktop notifications via `notify-send` without requiring AWT or Compose.
 *
 * Works both from the desktop shell on GNOME (where legacy XEmbed trays are hidden) and from a
 * headless `systemd --user` service whenever a user D-Bus session is active. Silently no-ops on
 * non-Linux platforms or headless servers without `DBUS_SESSION_BUS_ADDRESS` / `notify-send`.
 */
object LinuxDesktopNotifier {
    fun send(
        title: String,
        message: String,
        type: StorefrontNotificationType = StorefrontNotificationType.INFO,
        osName: String = System.getProperty("os.name", ""),
        env: Map<String, String> = System.getenv(),
    ): Boolean {
        if (!osName.lowercase().contains("linux")) return false
        if (env["DBUS_SESSION_BUS_ADDRESS"].isNullOrBlank()) return false
        val urgency = when (type) {
            StorefrontNotificationType.ERROR -> "critical"
            StorefrontNotificationType.WARNING -> "normal"
            StorefrontNotificationType.INFO -> "normal"
        }
        return try {
            ProcessBuilder(
                listOf(
                    "notify-send",
                    "--app-name=Omnix BackOffice",
                    "--urgency=$urgency",
                    "--",
                    title.ifBlank { "Omnix BackOffice" },
                    message,
                ),
            )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            true
        } catch (e: Exception) {
            BackofficeLogger.debug(
                "LinuxDesktopNotifier",
                "Linux notify-send skipped/unavailable: ${e.message ?: e::class.simpleName}",
            )
            false
        }
    }
}
