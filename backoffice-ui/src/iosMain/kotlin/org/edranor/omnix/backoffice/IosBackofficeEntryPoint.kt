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

package org.edranor.omnix.backoffice

import androidx.compose.ui.window.ComposeUIViewController
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.domain.BackofficeDaemonPairingPayload
import org.edranor.omnix.backoffice.ui.connect.BackofficeRemoteClientShell
import platform.UIKit.UIViewController

/**
 * UIKit / SwiftUI entry point for the iPadOS Omnix BackOffice thin client.
 * Hosts [BackofficeRemoteClientShell] with [ClientCapabilities.iPadRemote], allowing the native
 * iOS app shell to plug in AirPrint ([documentPrinter]), Files/Share Sheet ([filePicker]),
 * Keychain/UserDefaults persistence ([savedConnections], [onConnectionEstablished]),
 * and VisionKit/AVFoundation QR scanning ([onRequestQrScan], [incomingPairingLink]).
 */
fun MainViewController(
    documentPrinter: DocumentPrinter? = null,
    filePicker: PlatformFilePicker? = null,
    initialPayload: BackofficeDaemonPairingPayload? = null,
    savedConnections: List<BackofficeDaemonPairingPayload> = emptyList(),
    onConnectionEstablished: ((BackofficeDaemonPairingPayload) -> Unit)? = null,
    onRequestQrScan: (() -> Unit)? = null,
    incomingPairingLink: String? = null,
): UIViewController = ComposeUIViewController {
    BackofficeRemoteClientShell(
        capabilities = ClientCapabilities.iPadRemote(),
        documentPrinter = documentPrinter,
        filePicker = filePicker,
        initialPayload = initialPayload,
        savedConnections = savedConnections,
        onConnectionEstablished = onConnectionEstablished,
        onRequestQrScan = onRequestQrScan,
        incomingPairingLink = incomingPairingLink,
    )
}
