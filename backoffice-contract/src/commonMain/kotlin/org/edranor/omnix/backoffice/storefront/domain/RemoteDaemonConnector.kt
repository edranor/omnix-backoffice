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

package org.edranor.omnix.backoffice.storefront.domain

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger

sealed class RemoteDaemonProbeResult {
    data class Connected(
        val baseUrl: String,
        val token: String,
        val name: String,
        val daemonVersion: String,
        val isDaemonPaused: Boolean,
    ) : RemoteDaemonProbeResult()

    data class AuthFailed(val message: String) : RemoteDaemonProbeResult()

    data class LoopbackOnly(val message: String) : RemoteDaemonProbeResult()

    data class Unreachable(val message: String) : RemoteDaemonProbeResult()

    data class InvalidInput(val message: String) : RemoteDaemonProbeResult()
}

/**
 * Pure-KMP probe client used by the Connect screen to verify reachability, daemon identity,
 * host-header access policy, and Bearer token authentication before opening a remote session.
 */
class RemoteDaemonConnector(
    private val httpClient: HttpClient? = null,
    private val json: Json = BackofficeJson.Default,
) {
    suspend fun probe(
        rawUrl: String,
        rawToken: String,
        name: String = BackofficePairingCodec.DEFAULT_NAME,
    ): RemoteDaemonProbeResult {
        val normalizedUrl = BackofficePairingCodec.normalizeDaemonUrl(rawUrl).getOrElse { err ->
            return RemoteDaemonProbeResult.InvalidInput(err.message ?: "Invalid daemon URL.")
        }
        val cleanToken = rawToken.trim()
        if (cleanToken.isEmpty()) {
            return RemoteDaemonProbeResult.InvalidInput("Bearer token is required.")
        }
        val cleanName = name.trim().ifBlank { BackofficePairingCodec.DEFAULT_NAME }

        val client = httpClient ?: createProbeHttpClient()
        val ownsClient = httpClient == null
        return try {
            probeWithClient(client, normalizedUrl, cleanToken, cleanName)
        } finally {
            if (ownsClient) {
                client.close()
            }
        }
    }

    private suspend fun probeWithClient(
        client: HttpClient,
        normalizedUrl: String,
        cleanToken: String,
        cleanName: String,
    ): RemoteDaemonProbeResult {
        val healthResponse = try {
            client.get("$normalizedUrl/api/v1/health")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("RemoteDaemonConnector", "Health probe failed for $normalizedUrl: ${e.message ?: e::class.simpleName}", e)
            return RemoteDaemonProbeResult.Unreachable(
                "Could not reach BackOffice daemon at $normalizedUrl (${e.message ?: e::class.simpleName}).",
            )
        }

        if (healthResponse.status == HttpStatusCode.Forbidden) {
            return RemoteDaemonProbeResult.LoopbackOnly(
                "Daemon rejected this host (HTTP 403). Start the BackOffice daemon with --api-host 0.0.0.0 to allow LAN or iPad connections.",
            )
        }

        val healthStatus = healthResponse.status
        if (healthStatus != HttpStatusCode.OK && healthStatus != HttpStatusCode.ServiceUnavailable) {
            return RemoteDaemonProbeResult.Unreachable(
                "BackOffice health check returned HTTP ${healthStatus.value}.",
            )
        }

        val healthBody = healthResponse.bodyAsText()
        val health = try {
            json.decodeFromString(HealthResponse.serializer(), healthBody)
        } catch (e: Exception) {
            BackofficeLogger.warn("RemoteDaemonConnector", "Unexpected /api/v1/health payload from $normalizedUrl: ${e.message}", e)
            return RemoteDaemonProbeResult.Unreachable(
                "Endpoint at $normalizedUrl did not return a valid Omnix BackOffice health response.",
            )
        }

        if (!health.role.equals("BACKOFFICE", ignoreCase = true)) {
            return RemoteDaemonProbeResult.Unreachable(
                "Server at $normalizedUrl is not an Omnix BackOffice daemon (role=${health.role}).",
            )
        }

        val stateResponse = try {
            client.get("$normalizedUrl/api/v1/engine/state") {
                header(HttpHeaders.Authorization, "Bearer $cleanToken")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn("RemoteDaemonConnector", "Authenticated state probe failed for $normalizedUrl: ${e.message ?: e::class.simpleName}", e)
            return RemoteDaemonProbeResult.Unreachable(
                "Connected to health endpoint, but engine RPC state probe failed (${e.message ?: e::class.simpleName}).",
            )
        }

        return when (stateResponse.status) {
            HttpStatusCode.OK, HttpStatusCode.NotModified -> RemoteDaemonProbeResult.Connected(
                baseUrl = normalizedUrl,
                token = cleanToken,
                name = cleanName,
                daemonVersion = health.version?.ifBlank { "unknown" } ?: "unknown",
                isDaemonPaused = healthStatus == HttpStatusCode.ServiceUnavailable ||
                    health.status.equals("inactive", ignoreCase = true),
            )
            HttpStatusCode.Unauthorized -> RemoteDaemonProbeResult.AuthFailed(
                "Authentication failed (HTTP 401). Verify the Bearer token matches the BackOffice daemon.",
            )
            HttpStatusCode.Forbidden -> RemoteDaemonProbeResult.LoopbackOnly(
                "Daemon rejected this host (HTTP 403). Start the BackOffice daemon with --api-host 0.0.0.0 for remote access.",
            )
            HttpStatusCode.NotFound -> RemoteDaemonProbeResult.Unreachable(
                "Daemon at $normalizedUrl does not expose /api/v1/engine/state (HTTP 404). Update the BackOffice daemon.",
            )
            else -> RemoteDaemonProbeResult.Unreachable(
                "Daemon state check returned HTTP ${stateResponse.status.value}.",
            )
        }
    }

    companion object {
        private fun createProbeHttpClient(): HttpClient = HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = 5_000L
                requestTimeoutMillis = 10_000L
                socketTimeoutMillis = 10_000L
            }
        }
    }
}
