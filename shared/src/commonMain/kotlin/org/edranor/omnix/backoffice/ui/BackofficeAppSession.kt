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

package org.edranor.omnix.backoffice.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.edranor.omnix.backoffice.AppDependencies
import org.edranor.omnix.backoffice.AppNavigationDestination
import org.edranor.omnix.backoffice.AppViewModels
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.SyncStatusPort
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.customers.CustomersViewModel
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.ui.reports.ReportsViewModel
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel

/**
 * Pure Kotlin (Compose-free) UI session owning ViewModel lifecycles, sync-generation fan-out,
 * and visibility-aware periodic local status polling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackofficeAppSession(
    private val syncStatusPort: SyncStatusPort?,
    val dashboard: DashboardViewModel?,
    val listings: ListingsViewModel?,
    val fulfillment: FulfillmentViewModel?,
    val customers: CustomersViewModel?,
    val reports: ReportsViewModel?,
    val cms: StorefrontCmsViewModel?,
    val settings: SettingsViewModel?,
    initialDestination: AppNavigationDestination = AppNavigationDestination.DASHBOARD,
    initialWindowVisible: Boolean = true,
    private val pollingIntervalMs: Long = DEFAULT_POLLING_INTERVAL_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
) : BackofficeCloseable {

    private val _currentDestination = MutableStateFlow(initialDestination)
    val currentDestination: StateFlow<AppNavigationDestination> = _currentDestination.asStateFlow()

    private val _isWindowVisible = MutableStateFlow(initialWindowVisible)
    val isWindowVisible: StateFlow<Boolean> = _isWindowVisible.asStateFlow()

    internal val viewModels: AppViewModels = AppViewModels(
        dashboard = dashboard,
        listings = listings,
        fulfillment = fulfillment,
        customers = customers,
        reports = reports,
        cms = cms,
        settings = settings,
    )

    init {
        if (syncStatusPort != null) {
            scope.launch {
                syncStatusPort.syncGeneration.collect { gen ->
                    if (gen > 0L) {
                        dashboard?.refresh()
                        fulfillment?.loadData()
                        listings?.loadData()
                    }
                }
            }
        }

        scope.launch {
            combine(_isWindowVisible, _currentDestination) { visible, dest -> visible to dest }
                .collectLatest { (visible, dest) ->
                    if (!visible) return@collectLatest
                    refreshForDestination(dest, includeHeavyDiskScan = true)
                    while (true) {
                        delay(pollingIntervalMs)
                        refreshForDestination(dest, includeHeavyDiskScan = false)
                    }
                }
        }
    }

    fun setDestination(destination: AppNavigationDestination) {
        _currentDestination.value = destination
    }

    fun setWindowVisible(visible: Boolean) {
        _isWindowVisible.value = visible
    }

    private fun refreshForDestination(
        destination: AppNavigationDestination,
        includeHeavyDiskScan: Boolean,
    ) {
        when (destination) {
            AppNavigationDestination.DASHBOARD -> dashboard?.refreshLocalStatus(includeBackupHealth = false)
            AppNavigationDestination.SETTINGS -> settings?.refreshLocalStatus(includeHeavyDiskScan = includeHeavyDiskScan)
            else -> {}
        }
    }

    override fun close() {
        scope.cancel()
        dashboard?.close()
        listings?.close()
        fulfillment?.close()
        customers?.close()
        reports?.close()
        cms?.close()
        settings?.close()
    }

    companion object {
        const val DEFAULT_POLLING_INTERVAL_MS = 15_000L

        fun fromDependencies(
            dependencies: AppDependencies,
            initialWindowVisible: Boolean = true,
            pollingIntervalMs: Long = DEFAULT_POLLING_INTERVAL_MS,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        ): BackofficeAppSession {
            val repository = dependencies.repository
            val warehouseGateway = dependencies.warehouseGateway
            val apiClient = dependencies.apiClient
            val orchestrator = dependencies.orchestrator
            val documentPrinter = dependencies.documentPrinter
            val autostartController = dependencies.autostartController
            val backupController = dependencies.backupController

            val engine = dependencies.engine
                ?: if (repository != null && warehouseGateway != null && apiClient != null) {
                    LocalBackofficeEngine(
                        repository = repository,
                        warehouseGateway = warehouseGateway,
                        apiClient = apiClient,
                        orchestrator = orchestrator,
                        backupController = backupController,
                    )
                } else {
                    null
                }

            val dashboardViewModel = if (engine != null && orchestrator != null) {
                DashboardViewModel(engine = engine, ioDispatcher = ioDispatcher)
            } else null

            val listingsViewModel = if (engine != null) {
                ListingsViewModel(engine = engine, ioDispatcher = ioDispatcher)
            } else null

            val fulfillmentViewModel = if (engine != null) {
                FulfillmentViewModel(
                    engine = engine,
                    documentPrinter = documentPrinter,
                    ioDispatcher = ioDispatcher,
                )
            } else null

            val customersViewModel = if (repository != null && apiClient != null) {
                CustomersViewModel(repository, apiClient, orchestrator, ioDispatcher = ioDispatcher)
            } else null

            val reportsViewModel = if (repository != null && warehouseGateway != null && apiClient != null) {
                ReportsViewModel(repository, warehouseGateway, apiClient, documentPrinter, ioDispatcher = ioDispatcher)
            } else null

            val cmsViewModel = if (repository != null && apiClient != null) {
                StorefrontCmsViewModel(repository, apiClient, ioDispatcher = ioDispatcher)
            } else null

            val settingsViewModel = if (repository != null && warehouseGateway != null && apiClient != null) {
                SettingsViewModel(
                    repository = repository,
                    warehouseGateway = warehouseGateway,
                    apiClient = apiClient,
                    orchestrator = orchestrator,
                    autostartController = autostartController,
                    documentPrinter = documentPrinter,
                    ioDispatcher = ioDispatcher,
                    backupController = backupController,
                )
            } else null

            return BackofficeAppSession(
                syncStatusPort = engine,
                dashboard = dashboardViewModel,
                listings = listingsViewModel,
                fulfillment = fulfillmentViewModel,
                customers = customersViewModel,
                reports = reportsViewModel,
                cms = cmsViewModel,
                settings = settingsViewModel,
                initialWindowVisible = initialWindowVisible,
                pollingIntervalMs = pollingIntervalMs,
                ioDispatcher = ioDispatcher,
            )
        }
    }
}
