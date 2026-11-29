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

package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.util.getOrWarn

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

internal class SettingsConnectivityCoordinator(
    private val engine: BackofficeEngine,
    private val autostartController: BackgroundServiceController?,
    private val backupController: DatabaseBackupController?,
    private val capabilities: ClientCapabilities,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<ConnectivitySettingsState>,
    private val policiesState: MutableStateFlow<PoliciesAndPluginsState>,
    private val backupVaultState: MutableStateFlow<BackupAndVaultState>,
    private val driftAndArchiveState: MutableStateFlow<DriftAndArchiveState>,
    private val feedbackState: MutableStateFlow<SettingsFeedbackState>,
    private val backupVaultCoordinator: SettingsBackupVaultCoordinator,
    private val syncMinimumBundleValueToStorefront: suspend (String, String, Double) -> Unit,
) {
    private fun generateSecureToken(prefix: String): String {
        val bytes = PlatformCrypto.secureRandomBytes(32)
        val hex = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return "$prefix$hex"
    }

    suspend fun fetchAndCacheApiKeys(url: String, token: String): ApiKeysStatusResponse? {
        if (url.isBlank() || token.isBlank()) return null
        val keysStatus = engine.getApiKeysStatus(url.trim(), token.trim(), ensurePulseKey = true)
            .getOrWarn("SettingsConnectivity", "Failed to fetch API keys status")
            ?: return null
        val fetchedPulse = keysStatus.pulseApiKey?.trim()?.takeIf { it.isNotBlank() }
        if (fetchedPulse != null) {
            engine.setSetting(BackofficeSettingKeys.PULSE_API_KEY, fetchedPulse)
        }
        state.update { current ->
            current.copy(
                pulseApiKey = fetchedPulse ?: current.pulseApiKey,
                pulseKeySource = keysStatus.pulseKeySource,
                storefrontKeySource = keysStatus.storefrontKeySource,
                storefrontKeyRotatedAt = keysStatus.storefrontKeyRotatedAt,
            )
        }
        return keysStatus
    }

    fun validateAndSetDbPath(newPath: String, onChanged: (() -> Unit)? = null) {
        scope.launch {
            engine.setWarehouseDatabasePath(newPath.trim())
            val available = engine.isWarehouseAvailable()
            val dbNames = if (available) engine.getWarehouseDatabaseNames() else emptyList()
            state.update {
                it.copy(
                    warehouseDbPath = newPath.trim(),
                    isWarehouseConnected = available,
                    connectedDatabases = dbNames,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (available) {
                    if (dbNames.isNotEmpty()) "Omnix Database connected (${dbNames.joinToString(", ")})."
                    else "Omnix Database connected successfully."
                } else "Database file or directory not accessible at specified path.",
                isError = !available,
            )
            if (available) {
                engine.setSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH, newPath.trim())
            }
            onChanged?.invoke()
        }
    }

    fun toggleAutostart(enabled: Boolean) {
        if (!capabilities.supportsDaemonHostAutostart) {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "OS autostart is managed on the remote BackOffice host.",
                isError = true,
            )
            return
        }
        val success = autostartController?.setAutostartEnabled(enabled) ?: false
        if (success) {
            state.update { it.copy(isAutostartEnabled = enabled) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (enabled) "Autostart at system login enabled." else "Autostart disabled.",
                isError = false,
            )
        } else {
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Failed to update system autostart configuration.",
                isError = true,
            )
        }
    }

    fun toggleDaemon(running: Boolean, onChanged: (() -> Unit)? = null) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, (!running).toString())
            if (running) {
                engine.startSyncLoop(intervalMs = (state.value.syncIntervalSeconds * 1000L))
                state.update { it.copy(isDaemonRunning = true) }
                feedbackState.value = SettingsFeedbackState("Daemon sync engine started.", isError = false)
            } else {
                engine.stopSyncLoop()
                state.update { it.copy(isDaemonRunning = false) }
                feedbackState.value = SettingsFeedbackState("Daemon sync engine stopped.", isError = false)
            }
            onChanged?.invoke()
        }
    }

    fun saveConnectivitySettings(
        params: SaveConnectivitySettingsParams,
        onSaved: (() -> Unit)? = null,
    ) {
        val url = params.url
        val token = params.token
        val intervalSeconds = params.intervalSeconds
        val dbPath = params.dbPath
        val minimumBundleValue = params.minimumBundleValue ?: policiesState.value.minimumBundleValue
        val autoBackupEnabled = params.autoBackupEnabled ?: backupVaultState.value.autoBackupEnabled
        val customAutoBackupDir = params.customAutoBackupDir ?: backupVaultState.value.customAutoBackupDir
        val autoBackupIntervalHours = params.autoBackupIntervalHours ?: backupVaultState.value.autoBackupIntervalHours
        val autoBackupMaxRetained = params.autoBackupMaxRetained ?: backupVaultState.value.autoBackupMaxRetained
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            val cleanAutoDir = customAutoBackupDir.trim()
            val cleanAutoHours = autoBackupIntervalHours.coerceIn(1, 720)
            val cleanAutoRetained = autoBackupMaxRetained.coerceIn(1, 365)
            if (autoBackupEnabled && backupVaultCoordinator.isLeavingDefaultBackupDir(cleanAutoDir) && engine.loadBackupEncryptionConfig() == null) {
                backupVaultState.update {
                    it.copy(
                        showEncryptionSetupPrompt = true,
                        suggestedRecoveryPassphrase = generateBackupRecoveryPassphrase(),
                        pendingEncryptionAction = PendingBackupEncryptionAction.SaveAutoBackup(
                            enabled = autoBackupEnabled,
                            customDirectory = cleanAutoDir,
                            intervalHours = cleanAutoHours,
                            maxRetained = cleanAutoRetained,
                            runIfDue = true,
                        ),
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Automated backups outside the private app-data folder require backup encryption. Set up your Recovery Passphrase to continue.",
                    isError = true,
                )
                return@launch
            }
            val backupConfigError = try {
                backupVaultCoordinator.applyAutoBackupConfiguration(
                    enabled = autoBackupEnabled,
                    customDirectory = cleanAutoDir,
                    intervalHours = cleanAutoHours,
                    maxRetained = cleanAutoRetained,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "Invalid auto-backup folder."
            }
            if (backupConfigError != null) {
                feedbackState.value = SettingsFeedbackState(backupConfigError, isError = true)
                return@launch
            }
            val previousUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.trim()
            val storedToken = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)?.trim().orEmpty()
            val effectiveToken = if (
                cleanToken == state.value.storefrontToken.trim() &&
                storedToken.isNotBlank() &&
                storedToken != cleanToken
            ) {
                storedToken
            } else {
                cleanToken
            }
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, effectiveToken)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, intervalSeconds.toString())
            engine.setSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH, dbPath.trim())
            engine.setMinimumBundleValue(cleanBundle)

            if (!previousUrl.isNullOrBlank() && !previousUrl.equals(cleanUrl, ignoreCase = true)) {
                engine.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, "")
                engine.setSetting(BackofficeSettingKeys.LAST_SYNCED_STOREFRONT_URL, "")
                engine.setSetting(BackofficeSettingKeys.PULSE_API_KEY, "")
                engine.setSetting(BackofficeSettingKeys.STOREFRONT_KEY_LAST_ROTATED_AT, "")
                state.update { it.copy(pulseApiKey = "", pulseKeySource = "none", storefrontKeyRotatedAt = null) }
            }

            engine.setWarehouseDatabasePath(dbPath.trim())
            val isWhAvailable = engine.isWarehouseAvailable()
            val dbNames = if (isWhAvailable) engine.getWarehouseDatabaseNames() else emptyList()

            syncMinimumBundleValueToStorefront(cleanUrl, effectiveToken, cleanBundle)
            if (cleanUrl.isNotBlank() && effectiveToken.isNotBlank()) {
                fetchAndCacheApiKeys(cleanUrl, effectiveToken)
            }

            if (state.value.isDaemonRunning) {
                engine.startSyncLoop(intervalMs = (intervalSeconds * 1000L))
            } else if (cleanUrl.isNotBlank() && effectiveToken.isNotBlank()) {
                runCatchingNonFatal("SettingsConnectivity", "Immediate sync cycle after saving connectivity", Unit) {
                    engine.runSyncCycle(cleanUrl, effectiveToken, reconcileCatalog = true)
                }
            }

            val backups = runCatchingNonFatal("SettingsConnectivity", "List daemon backups after saving connectivity", emptyList()) {
                engine.listDaemonBackups()
            }
            val daemonBackupInfo = runCatchingNonFatal("SettingsConnectivity", "Fetch daemon backup config", null) {
                engine.getDaemonBackupConfigInfo()
            }
            val resolvedBackupDir = daemonBackupInfo?.autoBackupDirectoryPath?.ifBlank { null }
                ?: backupController?.autoBackupDirectoryPath
                ?: backupVaultState.value.autoBackupDirPath
            val resolvedDefaultDir = daemonBackupInfo?.defaultAutoBackupDirectoryPath?.ifBlank { null }
                ?: backupController?.defaultAutoBackupDirectoryPath
                ?: backupVaultState.value.defaultAutoBackupDirPath
            val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
            state.update {
                it.copy(
                    storefrontUrl = url.trim(),
                    storefrontToken = effectiveToken,
                    syncIntervalSeconds = intervalSeconds,
                    warehouseDbPath = dbPath.trim(),
                    isWarehouseConnected = isWhAvailable,
                    connectedDatabases = dbNames,
                )
            }
            policiesState.update { it.copy(minimumBundleValue = cleanBundle) }
            backupVaultState.update {
                it.copy(
                    autoBackupEnabled = autoBackupEnabled,
                    customAutoBackupDir = cleanAutoDir,
                    autoBackupDirPath = resolvedBackupDir,
                    defaultAutoBackupDirPath = resolvedDefaultDir,
                    autoBackupIntervalHours = cleanAutoHours,
                    autoBackupMaxRetained = cleanAutoRetained,
                    localBackups = backups,
                    backupHealth = backupHealth,
                )
            }
            feedbackState.value = SettingsFeedbackState("Settings saved successfully.", isError = false)
            onSaved?.invoke()
        }
    }

    fun resetStorefrontAndBackoffice(
        flushOrders: Boolean = false,
        flushCustomers: Boolean = false,
        createSafetyBackup: Boolean = true,
        onResetComplete: (() -> Unit)? = null,
    ) {
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, "true")
            state.update {
                it.copy(
                    isDaemonRunning = false,
                    isResettingStorefront = true,
                )
            }
            val canCreateSafetyBackup = createSafetyBackup && (
                backupController != null ||
                    runCatchingNonFatal("SettingsConnectivity", "Check daemon backup availability", false) {
                        engine.getDaemonBackupConfigInfo().isBackupManagerAvailable
                    }
                )
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = if (canCreateSafetyBackup) {
                    "Stopping sync daemon, creating pre-reset safety backup, delisting Storefront & clearing BackOffice state..."
                } else {
                    "Stopping sync daemon, delisting Storefront & clearing BackOffice state..."
                },
                isError = false,
            )
            engine.stopSyncLoopAndAwait()
            var safetyBackupFileName: String? = null
            if (canCreateSafetyBackup) {
                val snapshotRes = try {
                    engine.createSafetySnapshot("backoffice-pre-reset")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                if (snapshotRes.isFailure) {
                    val err = snapshotRes.exceptionOrNull()?.message ?: "Unknown backup error"
                    state.update { it.copy(isResettingStorefront = false) }
                    feedbackState.value = SettingsFeedbackState(
                        feedbackMessage = "Reset aborted: pre-reset safety backup failed ($err). Uncheck 'Create pre-reset safety backup' to reset anyway.",
                        isError = true,
                    )
                    return@launch
                }
                safetyBackupFileName = snapshotRes.getOrThrow().fileName
            }
            val url = state.value.storefrontUrl.ifBlank {
                engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL).orEmpty()
            }.trim()
            val token = state.value.storefrontToken.ifBlank {
                engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN).orEmpty()
            }.trim()
            var remoteCleared = 0
            var ordersCleared = 0
            var customersCleared = 0
            var remotePurgeError: String? = null
            if (url.isNotBlank() && token.isNotBlank()) {
                val purgeRes = engine.purgeAllRemoteListings(
                    baseUrl = url,
                    token = token,
                    purge = true,
                    purgeOrders = flushOrders,
                    purgeCustomers = flushCustomers,
                )
                val resp = purgeRes.getOrWarn("SettingsConnectivity", "Remote storefront purge failed")
                if (resp != null) {
                    remoteCleared = resp.clearedCount
                    ordersCleared = resp.clearedOrdersCount
                    customersCleared = resp.clearedCustomersCount
                } else {
                    remotePurgeError = purgeRes.exceptionOrNull()?.message ?: "Storefront unreachable"
                }
            }
            engine.clearAllStorefrontRecords()
            val whCleared = engine.clearAllWarehouseStorefrontTracking()
            state.update { it.copy(isResettingStorefront = false) }
            driftAndArchiveState.update { it.copy(auditIssues = emptyList(), ocfImportPath = "") }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = buildString {
                    append("Storefront reset complete: purged $remoteCleared remote listings")
                    if (flushOrders) append(", $ordersCleared orders")
                    if (flushCustomers) append(", $customersCleared customers")
                    append(" and unlocked $whCleared Omnix database items. (Sync daemon paused until re-enabled.)")
                    if (!safetyBackupFileName.isNullOrBlank()) {
                        append(" Safety backup saved: $safetyBackupFileName.")
                    }
                    if (remotePurgeError != null) {
                        append(" Warning: remote Storefront purge failed ($remotePurgeError).")
                    }
                },
                isError = remotePurgeError != null,
            )
            onResetComplete?.invoke()
        }
    }

    fun testStorefrontConnection(
        urlOverride: String? = null,
        tokenOverride: String? = null,
    ) {
        scope.launch {
            state.update { it.copy(connectionStatus = "TESTING", connectionError = null) }
            val url = (urlOverride ?: state.value.storefrontUrl).trim()
            val token = (tokenOverride ?: state.value.storefrontToken).trim()

            val res = engine.getStorefrontHealth(url, token)
            if (res.isSuccess) {
                fetchAndCacheApiKeys(url, token)
                state.update {
                    it.copy(
                        connectionStatus = "ONLINE",
                        connectionError = null,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Connection verified: Storefront API is ONLINE and authenticated.",
                    isError = false,
                )
            } else {
                val err = res.exceptionOrNull()?.message ?: "Unknown connection error"
                state.update {
                    it.copy(
                        connectionStatus = "ERROR",
                        connectionError = err,
                    )
                }
                feedbackState.value = SettingsFeedbackState(
                    feedbackMessage = "Connection test failed: $err",
                    isError = true,
                )
            }
        }
    }

    fun ensurePulseApiKey(
        url: String = state.value.storefrontUrl,
        token: String = state.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) return@launch
            fetchAndCacheApiKeys(cleanUrl, cleanToken)
        }
    }

    fun regenerateStorefrontApiKey(
        url: String = state.value.storefrontUrl,
        currentToken: String = state.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = currentToken.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) {
                val msg = "Configure Storefront Base URL and current Storefront API Key first."
                state.update { it.copy(keyManagementMessage = msg, isKeyManagementError = true) }
                feedbackState.value = SettingsFeedbackState(msg, isError = true)
                return@launch
            }

            state.update {
                it.copy(
                    isRotatingStorefrontKey = true,
                    keyManagementMessage = null,
                    isKeyManagementError = false,
                )
            }
            val candidateKey = generateSecureToken("omnix_sk_")
            val rotateRes = engine.rotateApiKey(cleanUrl, cleanToken, target = "storefront", newKey = candidateKey)

            val committedKey = if (rotateRes.isSuccess) {
                rotateRes.getOrThrow().storefrontApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
            } else {
                val probeRes = engine.getApiKeysStatus(cleanUrl, candidateKey, ensurePulseKey = false)
                if (probeRes.isSuccess) {
                    candidateKey
                } else {
                    val errMsg = "Failed to regenerate Storefront API Key: ${rotateRes.exceptionOrNull()?.message}"
                    state.update {
                        it.copy(
                            isRotatingStorefrontKey = false,
                            keyManagementMessage = errMsg,
                            isKeyManagementError = true,
                        )
                    }
                    feedbackState.value = SettingsFeedbackState(errMsg, isError = true)
                    return@launch
                }
            }

            engine.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, committedKey)
            if (state.value.isDaemonRunning) {
                engine.startSyncLoop(intervalMs = (state.value.syncIntervalSeconds * 1000L))
            }

            val rotatedAt = (if (rotateRes.isSuccess) rotateRes.getOrThrow().rotatedAt else null)
                ?: PlatformTime.currentIsoTimestamp()
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_KEY_LAST_ROTATED_AT, rotatedAt)
            val okMsg = "Storefront API Key regenerated, encrypted in Storefront DB, and updated in BackOffice."
            state.update {
                it.copy(
                    storefrontUrl = cleanUrl,
                    storefrontToken = committedKey,
                    storefrontKeySource = "database",
                    storefrontKeyRotatedAt = rotatedAt,
                    connectionStatus = "ONLINE",
                    connectionError = null,
                    isRotatingStorefrontKey = false,
                    storefrontKeyRotationCount = it.storefrontKeyRotationCount + 1,
                    keyManagementMessage = okMsg,
                    isKeyManagementError = false,
                )
            }
            feedbackState.value = SettingsFeedbackState(okMsg, isError = false)
        }
    }

    fun updateStorefrontKeyAutoRotateDays(days: Int) {
        val sanitized = if (days in setOf(0, 30, 90, 180)) days else 0
        scope.launch {
            engine.setSetting(BackofficeSettingKeys.STOREFRONT_KEY_AUTO_ROTATE_DAYS, sanitized.toString())
            state.update { it.copy(storefrontKeyAutoRotateDays = sanitized) }
            val msg = if (sanitized == 0) {
                "Automatic Storefront API Key rotation disabled."
            } else {
                "Automatic Storefront API Key rotation set to every $sanitized days (5-minute grace window)."
            }
            feedbackState.value = SettingsFeedbackState(msg, isError = false)
        }
    }

    fun regeneratePulseApiKey(
        url: String = state.value.storefrontUrl,
        currentToken: String = state.value.storefrontToken,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = currentToken.trim()
            if (cleanUrl.isBlank() || cleanToken.isBlank()) {
                val msg = "Configure Storefront Base URL and Storefront API Key first."
                state.update { it.copy(keyManagementMessage = msg, isKeyManagementError = true) }
                feedbackState.value = SettingsFeedbackState(msg, isError = true)
                return@launch
            }

            state.update {
                it.copy(
                    isRotatingPulseKey = true,
                    keyManagementMessage = null,
                    isKeyManagementError = false,
                )
            }
            val candidateKey = generateSecureToken("omnix_pk_")
            val rotateRes = engine.rotateApiKey(cleanUrl, cleanToken, target = "pulse", newKey = candidateKey)

            if (rotateRes.isSuccess) {
                val newPulseKey = rotateRes.getOrThrow().pulseApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
                engine.setSetting(BackofficeSettingKeys.PULSE_API_KEY, newPulseKey)
                val okMsg = "Omnix Pulse API Key regenerated. Please re-pair your Omnix Pulse mobile app(s) using the updated QR code."
                state.update {
                    it.copy(
                        pulseApiKey = newPulseKey,
                        pulseKeySource = "database",
                        isRotatingPulseKey = false,
                        pulseKeyRotationCount = it.pulseKeyRotationCount + 1,
                        keyManagementMessage = okMsg,
                        isKeyManagementError = false,
                    )
                }
                feedbackState.value = SettingsFeedbackState(okMsg, isError = false)
            } else {
                val errMsg = "Failed to regenerate Omnix Pulse API Key: ${rotateRes.exceptionOrNull()?.message}"
                state.update {
                    it.copy(
                        isRotatingPulseKey = false,
                        keyManagementMessage = errMsg,
                        isKeyManagementError = true,
                    )
                }
                feedbackState.value = SettingsFeedbackState(errMsg, isError = true)
            }
        }
    }
}
