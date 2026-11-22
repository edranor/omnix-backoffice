package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.generateBackupRecoveryPassphrase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.storefront.domain.ApiKeysStatusResponse
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

internal class SettingsConnectivityCoordinator(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val orchestrator: StorefrontSyncOrchestrator?,
    private val autostartController: BackgroundServiceController?,
    private val backupController: DatabaseBackupController?,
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
        val keysStatus = apiClient.getApiKeysStatus(url.trim(), token.trim(), ensurePulseKey = true).getOrNull()
            ?: return null
        val fetchedPulse = keysStatus.pulseApiKey?.trim()?.takeIf { it.isNotBlank() }
        if (fetchedPulse != null) {
            repository.setSetting(BackofficeSettingKeys.PULSE_API_KEY, fetchedPulse)
        }
        state.update { current ->
            current.copy(
                pulseApiKey = fetchedPulse ?: current.pulseApiKey,
                pulseKeySource = keysStatus.pulseKeySource,
                storefrontKeySource = keysStatus.storefrontKeySource,
            )
        }
        return keysStatus
    }

    fun validateAndSetDbPath(newPath: String, onChanged: (() -> Unit)? = null) {
        scope.launch {
            warehouseGateway.setDatabasePath(newPath.trim())
            val available = warehouseGateway.isAvailable()
            val dbNames = if (available) warehouseGateway.getResolvedDatabaseNames() else emptyList()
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
                repository.setSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH, newPath.trim())
            }
            onChanged?.invoke()
        }
    }

    fun toggleAutostart(enabled: Boolean) {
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
            repository.setSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, (!running).toString())
            if (running) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                    tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                    intervalMs = (state.value.syncIntervalSeconds * 1000L),
                )
                state.update { it.copy(isDaemonRunning = true) }
                feedbackState.value = SettingsFeedbackState("Daemon sync engine started.", isError = false)
            } else {
                orchestrator?.stopSyncLoop()
                state.update { it.copy(isDaemonRunning = false) }
                feedbackState.value = SettingsFeedbackState("Daemon sync engine stopped.", isError = false)
            }
            onChanged?.invoke()
        }
    }

    fun saveConnectivitySettings(
        params: SaveConnectivitySettingsParams,
        onSaved: (() -> Unit)? = null,
    ) = saveConnectivitySettings(
        url = params.url,
        token = params.token,
        intervalSeconds = params.intervalSeconds,
        dbPath = params.dbPath,
        minimumBundleValue = params.minimumBundleValue ?: policiesState.value.minimumBundleValue,
        autoBackupEnabled = params.autoBackupEnabled ?: backupVaultState.value.autoBackupEnabled,
        customAutoBackupDir = params.customAutoBackupDir ?: backupVaultState.value.customAutoBackupDir,
        autoBackupIntervalHours = params.autoBackupIntervalHours ?: backupVaultState.value.autoBackupIntervalHours,
        autoBackupMaxRetained = params.autoBackupMaxRetained ?: backupVaultState.value.autoBackupMaxRetained,
        onSaved = onSaved,
    )

    @Deprecated("Use saveConnectivitySettings(SaveConnectivitySettingsParams, onSaved) instead.")
    fun saveConnectivitySettings(
        url: String,
        token: String,
        intervalSeconds: Int,
        dbPath: String,
        minimumBundleValue: Double = policiesState.value.minimumBundleValue,
        autoBackupEnabled: Boolean = backupVaultState.value.autoBackupEnabled,
        customAutoBackupDir: String = backupVaultState.value.customAutoBackupDir,
        autoBackupIntervalHours: Int = backupVaultState.value.autoBackupIntervalHours,
        autoBackupMaxRetained: Int = backupVaultState.value.autoBackupMaxRetained,
        onSaved: (() -> Unit)? = null,
    ) {
        scope.launch {
            val cleanUrl = url.trim()
            val cleanToken = token.trim()
            val cleanAutoDir = customAutoBackupDir.trim()
            val cleanAutoHours = autoBackupIntervalHours.coerceIn(1, 720)
            val cleanAutoRetained = autoBackupMaxRetained.coerceIn(1, 365)
            if (autoBackupEnabled && backupVaultCoordinator.isLeavingDefaultBackupDir(cleanAutoDir) && repository.loadBackupEncryptionConfig() == null) {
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
            } catch (e: Exception) {
                e.message ?: "Invalid auto-backup folder."
            }
            if (backupConfigError != null) {
                feedbackState.value = SettingsFeedbackState(backupConfigError, isError = true)
                return@launch
            }
            val previousUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)?.trim()
            val cleanBundle = minimumBundleValue.coerceAtLeast(0.0)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, cleanToken)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_INTERVAL, intervalSeconds.toString())
            repository.setSetting(BackofficeSettingKeys.WAREHOUSE_DB_PATH, dbPath.trim())
            repository.setMinimumBundleValue(cleanBundle)

            if (!previousUrl.isNullOrBlank() && !previousUrl.equals(cleanUrl, ignoreCase = true)) {
                repository.setSetting(BackofficeSettingKeys.STOREFRONT_SYNC_CURSOR, "")
                repository.setSetting(BackofficeSettingKeys.LAST_SYNCED_STOREFRONT_URL, "")
                repository.setSetting(BackofficeSettingKeys.PULSE_API_KEY, "")
                state.update { it.copy(pulseApiKey = "", pulseKeySource = "none") }
            }

            warehouseGateway.setDatabasePath(dbPath.trim())
            val isWhAvailable = warehouseGateway.isAvailable()
            val dbNames = if (isWhAvailable) warehouseGateway.getResolvedDatabaseNames() else emptyList()

            syncMinimumBundleValueToStorefront(cleanUrl, cleanToken, cleanBundle)
            if (cleanUrl.isNotBlank() && cleanToken.isNotBlank()) {
                fetchAndCacheApiKeys(cleanUrl, cleanToken)
            }

            if (state.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                    tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                    intervalMs = (intervalSeconds * 1000L),
                )
            } else if (cleanUrl.isNotBlank() && cleanToken.isNotBlank()) {
                runCatchingNonFatal("SettingsConnectivity", "Immediate sync cycle after saving connectivity", Unit) {
                    orchestrator?.runSyncCycle(cleanUrl, cleanToken, reconcileCatalog = true)
                }
            }

            val backups = runCatchingNonFatal("SettingsConnectivity", "List local backups after saving connectivity", emptyList()) {
                backupController?.listLocalBackups().orEmpty()
            }
            val resolvedBackupDir = backupController?.autoBackupDirectoryPath ?: backupVaultState.value.autoBackupDirPath
            val backupHealth = backupVaultCoordinator.computeCurrentBackupHealth()
            state.update {
                it.copy(
                    storefrontUrl = url.trim(),
                    storefrontToken = token.trim(),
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
                    defaultAutoBackupDirPath = backupController?.defaultAutoBackupDirectoryPath ?: it.defaultAutoBackupDirPath,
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
        onResetComplete: (() -> Unit)? = null,
    ) {
        scope.launch {
            repository.setSetting(BackofficeSettingKeys.SYNC_DAEMON_PAUSED, "true")
            state.update {
                it.copy(
                    isDaemonRunning = false,
                    isResettingStorefront = true,
                )
            }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = "Stopping sync daemon, delisting Storefront & clearing BackOffice state...",
                isError = false,
            )
            orchestrator?.stopSyncLoopAndAwait()
            runCatchingNonFatal("SettingsConnectivity", "Create pre-reset safety snapshot", null) {
                backupController?.createSafetySnapshot("backoffice-pre-reset")
            }
            val url = state.value.storefrontUrl
            val token = state.value.storefrontToken
            var remoteCleared = 0
            var ordersCleared = 0
            var customersCleared = 0
            if (url.isNotBlank() && token.isNotBlank()) {
                val purgeRes = apiClient.purgeAllListings(
                    url,
                    token,
                    purge = true,
                    purgeOrders = flushOrders,
                    purgeCustomers = flushCustomers,
                )
                if (purgeRes.isSuccess) {
                    val resp = purgeRes.getOrNull()
                    remoteCleared = resp?.clearedCount ?: 0
                    ordersCleared = resp?.clearedOrdersCount ?: 0
                    customersCleared = resp?.clearedCustomersCount ?: 0
                }
            }
            repository.clearAllStorefrontRecords()
            val whCleared = warehouseGateway.clearAllStorefrontTracking()
            state.update { it.copy(isResettingStorefront = false) }
            driftAndArchiveState.update { it.copy(auditIssues = emptyList()) }
            feedbackState.value = SettingsFeedbackState(
                feedbackMessage = buildString {
                    append("Storefront reset complete: purged $remoteCleared remote listings")
                    if (flushOrders) append(", $ordersCleared orders")
                    if (flushCustomers) append(", $customersCleared customers")
                    append(" and unlocked $whCleared Omnix database items. (Sync daemon paused until re-enabled.)")
                },
                isError = false,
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

            val res = apiClient.getHealth(url, token)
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
            val rotateRes = apiClient.rotateApiKey(cleanUrl, cleanToken, target = "storefront", newKey = candidateKey)

            val committedKey = if (rotateRes.isSuccess) {
                rotateRes.getOrThrow().storefrontApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
            } else {
                val probeRes = apiClient.getApiKeysStatus(cleanUrl, candidateKey, ensurePulseKey = false)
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

            repository.setSetting(BackofficeSettingKeys.STOREFRONT_URL, cleanUrl)
            repository.setSetting(BackofficeSettingKeys.STOREFRONT_TOKEN, committedKey)
            if (state.value.isDaemonRunning) {
                orchestrator?.startSyncLoop(
                    baseUrlProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL) },
                    tokenProvider = { repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) },
                    intervalMs = (state.value.syncIntervalSeconds * 1000L),
                )
            }

            val okMsg = "Storefront API Key regenerated, encrypted in Storefront DB, and updated in BackOffice."
            state.update {
                it.copy(
                    storefrontUrl = cleanUrl,
                    storefrontToken = committedKey,
                    storefrontKeySource = "database",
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
            val rotateRes = apiClient.rotateApiKey(cleanUrl, cleanToken, target = "pulse", newKey = candidateKey)

            if (rotateRes.isSuccess) {
                val newPulseKey = rotateRes.getOrThrow().pulseApiKey?.trim()?.takeIf { it.isNotBlank() } ?: candidateKey
                repository.setSetting(BackofficeSettingKeys.PULSE_API_KEY, newPulseKey)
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
