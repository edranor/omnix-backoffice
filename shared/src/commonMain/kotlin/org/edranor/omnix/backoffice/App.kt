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

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import omnix_backoffice.shared.generated.resources.Res
import omnix_backoffice.shared.generated.resources.omnix_logo
import org.jetbrains.compose.resources.painterResource
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.GradientEnd
import org.edranor.omnix.backoffice.theme.GradientStart
import org.edranor.omnix.backoffice.theme.OmnixBackofficeTheme
import org.edranor.omnix.backoffice.theme.OmnixBlue
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsScreen
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.components.HealthIndicatorBar
import org.edranor.omnix.backoffice.ui.customers.CustomersScreen
import org.edranor.omnix.backoffice.ui.customers.CustomersViewModel
import org.edranor.omnix.backoffice.ui.dashboard.DashboardScreen
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentScreen
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsManagerScreen
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.ui.reports.ReportsScreen
import org.edranor.omnix.backoffice.ui.reports.ReportsViewModel
import org.edranor.omnix.backoffice.ui.settings.AuditAndSettingsScreen
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

enum class AppNavigationDestination {
    DASHBOARD,
    LISTINGS,
    FULFILLMENT,
    CUSTOMERS,
    REPORTS,
    STOREFRONT_CMS,
    SETTINGS,
}

internal data class AppViewModels(
    val dashboard: DashboardViewModel?,
    val listings: ListingsViewModel?,
    val fulfillment: FulfillmentViewModel?,
    val customers: CustomersViewModel?,
    val reports: ReportsViewModel?,
    val cms: StorefrontCmsViewModel?,
    val settings: SettingsViewModel?,
)

@Composable
private fun rememberAppViewModels(
    repository: BackofficeRepository?,
    warehouseGateway: WarehouseGateway?,
    apiClient: StorefrontApiClient?,
    orchestrator: StorefrontSyncOrchestrator?,
    documentPrinter: DocumentPrinter?,
    autostartController: BackgroundServiceController?,
    backupController: DatabaseBackupController?,
): AppViewModels {
    val dashboardViewModel = remember(repository, warehouseGateway, apiClient, orchestrator, backupController) {
        if (repository != null && warehouseGateway != null && apiClient != null && orchestrator != null) {
            DashboardViewModel(repository, warehouseGateway, apiClient, orchestrator, backupController)
        } else null
    }
    val listingsViewModel = remember(repository, warehouseGateway, apiClient) {
        if (repository != null && warehouseGateway != null && apiClient != null) {
            ListingsViewModel(repository, warehouseGateway, apiClient)
        } else null
    }
    val fulfillmentViewModel = remember(repository, warehouseGateway, apiClient, documentPrinter, orchestrator) {
        if (repository != null && warehouseGateway != null && apiClient != null) {
            FulfillmentViewModel(repository, warehouseGateway, apiClient, documentPrinter, orchestrator)
        } else null
    }
    val customersViewModel = remember(repository, apiClient, orchestrator) {
        if (repository != null && apiClient != null) {
            CustomersViewModel(repository, apiClient, orchestrator)
        } else null
    }
    val reportsViewModel = remember(repository, warehouseGateway, apiClient, documentPrinter) {
        if (repository != null && warehouseGateway != null && apiClient != null) {
            ReportsViewModel(repository, warehouseGateway, apiClient, documentPrinter)
        } else null
    }
    val cmsViewModel = remember(repository, apiClient) {
        if (repository != null && apiClient != null) {
            StorefrontCmsViewModel(repository, apiClient)
        } else null
    }
    val settingsViewModel = remember(repository, warehouseGateway, apiClient, orchestrator, autostartController, documentPrinter, backupController) {
        if (repository != null && warehouseGateway != null && apiClient != null) {
            SettingsViewModel(
                repository = repository,
                warehouseGateway = warehouseGateway,
                apiClient = apiClient,
                orchestrator = orchestrator,
                autostartController = autostartController,
                documentPrinter = documentPrinter,
                backupController = backupController,
            )
        } else null
    }

    androidx.compose.runtime.DisposableEffect(dashboardViewModel) { onDispose { dashboardViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(listingsViewModel) { onDispose { listingsViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(fulfillmentViewModel) { onDispose { fulfillmentViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(customersViewModel) { onDispose { customersViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(reportsViewModel) { onDispose { reportsViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(cmsViewModel) { onDispose { cmsViewModel?.close() } }
    androidx.compose.runtime.DisposableEffect(settingsViewModel) { onDispose { settingsViewModel?.close() } }

    return AppViewModels(
        dashboard = dashboardViewModel,
        listings = listingsViewModel,
        fulfillment = fulfillmentViewModel,
        customers = customersViewModel,
        reports = reportsViewModel,
        cms = cmsViewModel,
        settings = settingsViewModel,
    )
}

@Composable
fun App(
    repository: BackofficeRepository? = null,
    warehouseGateway: WarehouseGateway? = null,
    apiClient: StorefrontApiClient? = null,
    orchestrator: StorefrontSyncOrchestrator? = null,
    documentPrinter: DocumentPrinter? = null,
    autostartController: BackgroundServiceController? = null,
    filePicker: PlatformFilePicker? = null,
    backupController: DatabaseBackupController? = null,
    isWindowVisible: Boolean = true,
) {
    OmnixBackofficeTheme {
        var currentDestination by remember { mutableStateOf(AppNavigationDestination.DASHBOARD) }
        val viewModels = rememberAppViewModels(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = orchestrator,
            documentPrinter = documentPrinter,
            autostartController = autostartController,
            backupController = backupController,
        )

        androidx.compose.runtime.LaunchedEffect(orchestrator, viewModels.dashboard, viewModels.fulfillment, viewModels.listings, viewModels.customers) {
            orchestrator?.syncGeneration?.collect { gen ->
                if (gen > 0L) {
                    viewModels.dashboard?.refresh()
                    viewModels.fulfillment?.loadData()
                    viewModels.listings?.loadData()
                }
            }
        }

        // Visibility- and destination-aware status refresh:
        // Zero background polling while minimized to tray; gentle 15s lightweight refresh when visible.
        androidx.compose.runtime.LaunchedEffect(isWindowVisible, currentDestination, viewModels.dashboard, viewModels.settings) {
            if (!isWindowVisible) return@LaunchedEffect
            when (currentDestination) {
                AppNavigationDestination.DASHBOARD -> viewModels.dashboard?.refreshLocalStatus(includeBackupHealth = false)
                AppNavigationDestination.SETTINGS -> viewModels.settings?.refreshLocalStatus(includeHeavyDiskScan = true)
                else -> {}
            }
            while (true) {
                kotlinx.coroutines.delay(15_000L)
                when (currentDestination) {
                    AppNavigationDestination.DASHBOARD -> viewModels.dashboard?.refreshLocalStatus(includeBackupHealth = false)
                    AppNavigationDestination.SETTINGS -> viewModels.settings?.refreshLocalStatus(includeHeavyDiskScan = false)
                    else -> {}
                }
            }
        }

        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AppNavigationRail(
                    currentDestination = currentDestination,
                    viewModels = viewModels,
                    onSelectDestination = { currentDestination = it },
                )

                Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                    AppWorkspaceContent(
                        currentDestination = currentDestination,
                        viewModels = viewModels,
                        filePicker = filePicker,
                        onSelectDestination = { currentDestination = it },
                    )
                }
            }

            viewModels.dashboard?.let { dashboardVm ->
                DockedHealthBar(
                    currentDestination = currentDestination,
                    dashboardViewModel = dashboardVm,
                    settingsViewModel = viewModels.settings,
                    onNavigateToFulfillment = {
                        viewModels.fulfillment?.selectTab(1)
                        viewModels.fulfillment?.syncAndLoad()
                        currentDestination = AppNavigationDestination.FULFILLMENT
                    },
                    onNavigateToInquiries = {
                        viewModels.fulfillment?.selectTab(0)
                        viewModels.fulfillment?.syncAndLoad()
                        currentDestination = AppNavigationDestination.FULFILLMENT
                    },
                    onNavigateToCustomers = {
                        viewModels.customers?.loadCustomers()
                        currentDestination = AppNavigationDestination.CUSTOMERS
                    },
                    onNavigateToSettings = {
                        viewModels.settings?.refreshLocalStatus()
                        currentDestination = AppNavigationDestination.SETTINGS
                    },
                )
            }
        }
    }
}


