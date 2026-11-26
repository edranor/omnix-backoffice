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

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PlatformLock
import org.edranor.omnix.backoffice.storefront.domain.BackofficeDaemonPairingPayload
import org.edranor.omnix.backoffice.storefront.domain.BackofficePairingCodec
import org.edranor.omnix.backoffice.storefront.domain.RemoteDaemonConnector
import org.edranor.omnix.backoffice.storefront.domain.RemoteDaemonProbeResult

enum class RemoteConnectProbeStatus {
    IDLE,
    TESTING,
    CONNECTED,
    ERROR,
}

data class RemoteConnectUiState(
    val daemonUrl: String = "",
    val bearerToken: String = "",
    val label: String = BackofficePairingCodec.DEFAULT_NAME,
    val pairingInput: String = "",
    val isProbing: Boolean = false,
    val probeStatus: RemoteConnectProbeStatus = RemoteConnectProbeStatus.IDLE,
    val statusMessage: String? = null,
    val daemonVersion: String? = null,
    val isDaemonPaused: Boolean = false,
)

class RemoteConnectController(
    private val connector: RemoteDaemonConnector = RemoteDaemonConnector(),
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    initialUrl: String = "",
    initialToken: String = "",
    initialLabel: String = BackofficePairingCodec.DEFAULT_NAME,
) : BackofficeCloseable {

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val probeLock = PlatformLock()
    private var activeProbeJob: Job? = null
    private var probeGeneration: Long = 0L

    private val _uiState = MutableStateFlow(
        RemoteConnectUiState(
            daemonUrl = initialUrl.trim(),
            bearerToken = initialToken.trim(),
            label = initialLabel.trim().ifBlank { BackofficePairingCodec.DEFAULT_NAME },
        ),
    )
    val uiState: StateFlow<RemoteConnectUiState> = _uiState.asStateFlow()

    private fun cancelActiveProbe(): Long = probeLock.withLock {
        val nextGen = ++probeGeneration
        activeProbeJob?.cancel()
        activeProbeJob = null
        nextGen
    }

    private fun isCurrentProbe(generation: Long): Boolean = probeLock.withLock {
        probeGeneration == generation
    }

    fun updateDaemonUrl(value: String) {
        cancelActiveProbe()
        _uiState.update {
            it.copy(
                daemonUrl = value,
                isProbing = false,
                probeStatus = RemoteConnectProbeStatus.IDLE,
                statusMessage = null,
            )
        }
    }

    fun updateBearerToken(value: String) {
        cancelActiveProbe()
        _uiState.update {
            it.copy(
                bearerToken = value,
                isProbing = false,
                probeStatus = RemoteConnectProbeStatus.IDLE,
                statusMessage = null,
            )
        }
    }

    fun updateLabel(value: String) {
        _uiState.update { it.copy(label = value) }
    }

    fun updatePairingInput(value: String) {
        _uiState.update { it.copy(pairingInput = value) }
    }

    fun applyPairingInput(rawInput: String = _uiState.value.pairingInput): Result<BackofficeDaemonPairingPayload> {
        cancelActiveProbe()
        val parsed = BackofficePairingCodec.parsePairingInput(rawInput)
        if (parsed.isSuccess) {
            val payload = parsed.getOrThrow()
            _uiState.update {
                it.copy(
                    daemonUrl = payload.baseUrl,
                    bearerToken = payload.token,
                    label = payload.name,
                    pairingInput = "",
                    isProbing = false,
                    probeStatus = RemoteConnectProbeStatus.IDLE,
                    statusMessage = "Pairing details imported for ${payload.name} (${payload.baseUrl}). Tap Connect to verify and open.",
                )
            }
        } else {
            val errMsg = parsed.exceptionOrNull()?.message ?: "Could not parse pairing link."
            _uiState.update {
                it.copy(
                    isProbing = false,
                    probeStatus = RemoteConnectProbeStatus.ERROR,
                    statusMessage = errMsg,
                )
            }
        }
        return parsed
    }

    fun selectSavedConnection(payload: BackofficeDaemonPairingPayload) {
        cancelActiveProbe()
        _uiState.update {
            it.copy(
                daemonUrl = payload.baseUrl,
                bearerToken = payload.token,
                label = payload.name,
                isProbing = false,
                probeStatus = RemoteConnectProbeStatus.IDLE,
                statusMessage = null,
            )
        }
    }

    fun testConnection() {
        runProbe(onConnected = null)
    }

    fun connect(onConnected: (BackofficeDaemonPairingPayload) -> Unit) {
        runProbe(onConnected = onConnected)
    }

    private fun runProbe(onConnected: ((BackofficeDaemonPairingPayload) -> Unit)?) {
        val current = _uiState.value
        val generation = cancelActiveProbe()
        _uiState.update {
            it.copy(
                isProbing = true,
                probeStatus = RemoteConnectProbeStatus.TESTING,
                statusMessage = "Checking BackOffice daemon reachability and authentication…",
            )
        }
        val launched = scope.launch {
            val result = connector.probe(
                rawUrl = current.daemonUrl,
                rawToken = current.bearerToken,
                name = current.label,
            )
            if (!isActive || !isCurrentProbe(generation)) return@launch
            when (result) {
                is RemoteDaemonProbeResult.Connected -> {
                    val pausedSuffix = if (result.isDaemonPaused) " (sync paused)" else ""
                    _uiState.update {
                        it.copy(
                            daemonUrl = result.baseUrl,
                            bearerToken = result.token,
                            label = result.name,
                            isProbing = false,
                            probeStatus = RemoteConnectProbeStatus.CONNECTED,
                            daemonVersion = result.daemonVersion,
                            isDaemonPaused = result.isDaemonPaused,
                            statusMessage = "Authenticated with Omnix BackOffice v${result.daemonVersion}$pausedSuffix.",
                        )
                    }
                    onConnected?.invoke(
                        BackofficeDaemonPairingPayload(
                            baseUrl = result.baseUrl,
                            token = result.token,
                            name = result.name,
                        ),
                    )
                }
                is RemoteDaemonProbeResult.AuthFailed -> markError(generation, result.message)
                is RemoteDaemonProbeResult.LoopbackOnly -> markError(generation, result.message)
                is RemoteDaemonProbeResult.Unreachable -> markError(generation, result.message)
                is RemoteDaemonProbeResult.InvalidInput -> markError(generation, result.message)
            }
        }
        probeLock.withLock {
            if (probeGeneration == generation) {
                activeProbeJob = launched
            } else {
                launched.cancel()
            }
        }
    }

    private fun markError(generation: Long, message: String) {
        if (!isCurrentProbe(generation)) return
        _uiState.update {
            it.copy(
                isProbing = false,
                probeStatus = RemoteConnectProbeStatus.ERROR,
                statusMessage = message,
            )
        }
    }

    override fun close() {
        cancelActiveProbe()
        scope.cancel()
    }
}
