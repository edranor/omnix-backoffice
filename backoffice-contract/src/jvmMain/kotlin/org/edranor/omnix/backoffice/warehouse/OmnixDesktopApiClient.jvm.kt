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

package org.edranor.omnix.backoffice.warehouse

import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.util.prefs.Preferences

/**
 * Reads the locally configured Omnix Desktop Embedded API Server port from Java Preferences
 * (`omnix_settings/api_server_port`) on desktop JVMs, returning null if unset or invalid.
 */
fun readLocalOmnixDesktopApiPort(): Int? {
    return try {
        val prefs = Preferences.userRoot().node("omnix_settings")
        try {
            prefs.sync()
        } catch (e: Exception) {
            BackofficeLogger.warn(
                "OmnixDesktopApiClient",
                "Preferences.sync() failed for omnix_settings: ${e.message ?: e::class.simpleName}",
                e,
            )
        }
        prefs.get("api_server_port", null)?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 }
    } catch (e: Exception) {
        BackofficeLogger.warn(
            "OmnixDesktopApiClient",
            "Failed to read api_server_port preference: ${e.message ?: e::class.simpleName}",
            e,
        )
        null
    }
}
