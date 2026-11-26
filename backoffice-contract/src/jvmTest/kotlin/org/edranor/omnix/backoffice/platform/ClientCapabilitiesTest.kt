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

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClientCapabilitiesTest {

    @Test
    fun `desktopLocal preset enables local host and desktop capabilities`() {
        val caps = ClientCapabilities.desktopLocal()
        assertFalse(caps.isRemoteEngine)
        assertTrue(caps.supportsDaemonHostPathPicking)
        assertTrue(caps.supportsDaemonHostAutostart)
        assertTrue(caps.supportsLocalPrinters)
        assertFalse(caps.supportsAirPrint)
        assertTrue(caps.supportsAnyLocalPrintTarget)
        assertTrue(caps.supportsLocalOmnixDesktop)
        assertTrue(caps.supportsDirectFileSave)
    }

    @Test
    fun `desktopRemote preset models NAS daemon plus PC GUI without conflating remote with iPad`() {
        val caps = ClientCapabilities.desktopRemote()
        assertTrue(caps.isRemoteEngine)
        assertFalse(caps.supportsDaemonHostPathPicking)
        assertFalse(caps.supportsDaemonHostAutostart)
        assertTrue(caps.supportsLocalPrinters)
        assertFalse(caps.supportsAirPrint)
        assertTrue(caps.supportsAnyLocalPrintTarget)
        assertTrue(caps.supportsLocalOmnixDesktop)
        assertTrue(caps.supportsDirectFileSave)
    }

    @Test
    fun `iPadRemote preset disables desktop-only features and enables AirPrint`() {
        val caps = ClientCapabilities.iPadRemote()
        assertTrue(caps.isRemoteEngine)
        assertFalse(caps.supportsDaemonHostPathPicking)
        assertFalse(caps.supportsDaemonHostAutostart)
        assertFalse(caps.supportsLocalPrinters)
        assertTrue(caps.supportsAirPrint)
        assertTrue(caps.supportsAnyLocalPrintTarget)
        assertFalse(caps.supportsLocalOmnixDesktop)
        assertFalse(caps.supportsDirectFileSave)
    }

    @Test
    fun `default ClientCapabilities disables optional local hardware flags`() {
        val caps = ClientCapabilities()
        assertFalse(caps.isRemoteEngine)
        assertFalse(caps.supportsLocalPrinters)
        assertFalse(caps.supportsAirPrint)
        assertFalse(caps.supportsAnyLocalPrintTarget)
        assertFalse(caps.supportsLocalOmnixDesktop)
        assertFalse(caps.supportsDirectFileSave)
    }
}
