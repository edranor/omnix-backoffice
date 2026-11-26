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

package org.edranor.omnix.backoffice.ui.connect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.edranor.omnix.backoffice.App
import org.edranor.omnix.backoffice.AppDependencies
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.domain.BackofficeDaemonPairingPayload
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.theme.OmnixBackofficeTheme

/**
 * Top-level KMP thin-client shell for iPadOS and interactive remote desktop clients.
 * Transitions cleanly between [RemoteConnectScreen] and an authenticated [App] session backed
 * by [RemoteBackofficeEngine], closing the engine deterministically on disconnect or disposal.
 */
@Composable
fun BackofficeRemoteClientShell(
    capabilities: ClientCapabilities,
    documentPrinter: DocumentPrinter? = null,
    filePicker: PlatformFilePicker? = null,
    localOmnixDesktopPortProvider: (() -> Int?)? = null,
    initialPayload: BackofficeDaemonPairingPayload? = null,
    initialConnectUrl: String = "",
    initialConnectToken: String = "",
    savedConnections: List<BackofficeDaemonPairingPayload> = emptyList(),
    onConnectionEstablished: ((BackofficeDaemonPairingPayload) -> Unit)? = null,
    onRequestQrScan: (() -> Unit)? = null,
    incomingPairingLink: String? = null,
) {
    var activePayload by remember(initialPayload) { mutableStateOf(initialPayload) }
    var lastConnectedPayload by remember(initialPayload) { mutableStateOf(initialPayload) }

    val payload = activePayload
    if (payload == null) {
        val prefillUrl = lastConnectedPayload?.baseUrl ?: initialConnectUrl
        val prefillToken = if (lastConnectedPayload == null) initialConnectToken else ""
        val prefillLabel = lastConnectedPayload?.name.orEmpty()
        val connectController = remember(prefillUrl, prefillToken, prefillLabel) {
            RemoteConnectController(
                initialUrl = prefillUrl,
                initialToken = prefillToken,
                initialLabel = prefillLabel,
            )
        }
        DisposableEffect(connectController) {
            onDispose { connectController.close() }
        }
        LaunchedEffect(incomingPairingLink) {
            if (!incomingPairingLink.isNullOrBlank()) {
                connectController.applyPairingInput(incomingPairingLink)
            }
        }
        OmnixBackofficeTheme {
            RemoteConnectScreen(
                controller = connectController,
                savedConnections = savedConnections,
                onRequestQrScan = onRequestQrScan,
                onConnected = { established ->
                    lastConnectedPayload = established
                    activePayload = established
                    onConnectionEstablished?.invoke(established)
                },
            )
        }
    } else {
        val remoteEngine = remember(payload.baseUrl, payload.token, capabilities.supportsLocalOmnixDesktop, localOmnixDesktopPortProvider) {
            RemoteBackofficeEngine(
                baseUrl = payload.baseUrl,
                token = payload.token,
                preferLocalOmnixDesktop = capabilities.supportsLocalOmnixDesktop,
                localOmnixDesktopPortProvider = localOmnixDesktopPortProvider,
            )
        }
        DisposableEffect(remoteEngine) {
            onDispose { remoteEngine.close() }
        }
        App(
            dependencies = AppDependencies(
                engine = remoteEngine,
                documentPrinter = documentPrinter,
                filePicker = filePicker,
                capabilities = capabilities,
                onDisconnect = { activePayload = null },
            ),
            isWindowVisible = true,
        )
    }
}
