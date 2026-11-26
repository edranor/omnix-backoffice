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

/**
 * Explicit capability flags describing this GUI client's relationship to its host OS and to the
 * [org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine] daemon it communicates with.
 *
 * Modeling each capability independently avoids conflating "remote engine" (e.g. a NAS daemon)
 * with a specific client device class (e.g. an iPad): a Desktop PC thin client connected to a
 * remote NAS daemon still has local printers, direct file save, and a local Omnix Desktop bridge
 * on `127.0.0.1`, while daemon-host filesystem path pickers and OS autostart are gated by
 * [isRemoteEngine].
 */
data class ClientCapabilities(
    /** True when the BackOffice engine/daemon runs on another host rather than this client machine. */
    val isRemoteEngine: Boolean = false,
    /** True when this client device can spool directly to local OS printers (CUPS / Windows / macOS). */
    val supportsLocalPrinters: Boolean = false,
    /** True when this client device supports AirPrint / iOS print sheet targets. */
    val supportsAirPrint: Boolean = false,
    /** True when Omnix Desktop may run locally on this client's loopback interface (`127.0.0.1`). */
    val supportsLocalOmnixDesktop: Boolean = false,
    /** True when this client can save exported files directly to local paths (false on iPad Share Sheet / Files). */
    val supportsDirectFileSave: Boolean = false,
) {
    /**
     * True when host-local filesystem pickers (Omnix DB path, auto-backup folder, daemon shop export
     * folder) refer to the same filesystem that the BackOffice engine/daemon actually accesses.
     */
    val supportsDaemonHostPathPicking: Boolean
        get() = !isRemoteEngine

    /**
     * True when OS login autostart controls on this machine manage the daemon this client is attached to.
     */
    val supportsDaemonHostAutostart: Boolean
        get() = !isRemoteEngine

    /**
     * True when this client exposes at least one local print target (OS printers or AirPrint).
     */
    val supportsAnyLocalPrintTarget: Boolean
        get() = supportsLocalPrinters || supportsAirPrint

    companion object {
        /** Embedded desktop app or desktop thin client attached to a local headless daemon on the same PC. */
        fun desktopLocal(): ClientCapabilities = ClientCapabilities(
            isRemoteEngine = false,
            supportsLocalPrinters = true,
            supportsAirPrint = false,
            supportsLocalOmnixDesktop = true,
            supportsDirectFileSave = true,
        )

        /** Desktop PC thin client connected to a remote daemon (e.g. running on a NAS or server). */
        fun desktopRemote(): ClientCapabilities = ClientCapabilities(
            isRemoteEngine = true,
            supportsLocalPrinters = true,
            supportsAirPrint = false,
            supportsLocalOmnixDesktop = true,
            supportsDirectFileSave = true,
        )

        /** iPad / iOS thin client connected to a remote daemon (either on a PC or on a NAS). */
        fun iPadRemote(): ClientCapabilities = ClientCapabilities(
            isRemoteEngine = true,
            supportsLocalPrinters = false,
            supportsAirPrint = true,
            supportsLocalOmnixDesktop = false,
            supportsDirectFileSave = false,
        )
    }
}
