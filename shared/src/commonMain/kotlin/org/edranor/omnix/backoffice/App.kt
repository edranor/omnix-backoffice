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

private data class AppViewModels(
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

@Composable
private fun AppNavigationRail(
    currentDestination: AppNavigationDestination,
    viewModels: AppViewModels,
    onSelectDestination: (AppNavigationDestination) -> Unit,
) {
    val navColors = NavigationRailItemDefaults.colors(
        selectedIconColor = OmnixNavy,
        selectedTextColor = OmnixNavy,
        indicatorColor = GradientStart,
    )
    NavigationRail(
        modifier = Modifier.fillMaxHeight().width(Dimens.navRailWidth),
        containerColor = MaterialTheme.colorScheme.surface,
        header = {
            Box(
                modifier = Modifier.padding(top = 16.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(Res.drawable.omnix_logo),
                    contentDescription = "Omnix Logo",
                    modifier = Modifier.size(38.dp),
                )
            }
        },
    ) {
        Spacer(modifier = Modifier.height(Dimens.spacingSmall))

        NavigationRailItem(
            selected = currentDestination == AppNavigationDestination.DASHBOARD,
            onClick = {
                viewModels.dashboard?.refresh()
                onSelectDestination(AppNavigationDestination.DASHBOARD)
            },
            icon = { Icon(Icons.Outlined.Dashboard, contentDescription = "Dashboard") },
            label = { Text("Dashboard", fontSize = 10.sp) },
            colors = navColors,
        )

        ListingsNavRailItem(
            selected = currentDestination == AppNavigationDestination.LISTINGS,
            listingsViewModel = viewModels.listings,
            onClick = {
                viewModels.listings?.loadData()
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.LISTINGS)
            },
        )

        OrdersNavRailItem(
            selected = currentDestination == AppNavigationDestination.FULFILLMENT,
            fulfillmentViewModel = viewModels.fulfillment,
            onClick = {
                val currentFulfillment = viewModels.fulfillment?.uiState?.value
                val unreadInquiriesCount = currentFulfillment?.unreadInquiriesCount ?: 0
                val actionableOrdersCount = currentFulfillment?.actionableOrdersCount ?: 0
                if (unreadInquiriesCount > 0 && actionableOrdersCount == 0) {
                    viewModels.fulfillment?.selectTab(0)
                } else {
                    viewModels.fulfillment?.selectTab(1)
                    if (actionableOrdersCount > 0) {
                        viewModels.fulfillment?.setReservationFilter("ACTIVE")
                    } else {
                        viewModels.fulfillment?.setReservationFilter("ALL")
                    }
                }
                viewModels.fulfillment?.syncAndLoad()
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.FULFILLMENT)
            },
        )

        CustomersNavRailItem(
            selected = currentDestination == AppNavigationDestination.CUSTOMERS,
            customersViewModel = viewModels.customers,
            onClick = {
                viewModels.customers?.loadCustomers()
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.CUSTOMERS)
            },
        )

        NavigationRailItem(
            selected = currentDestination == AppNavigationDestination.REPORTS,
            onClick = {
                viewModels.reports?.refreshReports()
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.REPORTS)
            },
            icon = { Icon(Icons.Outlined.Assessment, contentDescription = "Reports") },
            label = { Text("Reports", fontSize = 10.sp) },
            colors = navColors,
        )

        NavigationRailItem(
            selected = currentDestination == AppNavigationDestination.STOREFRONT_CMS,
            onClick = {
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.STOREFRONT_CMS)
            },
            icon = { Icon(Icons.Outlined.Palette, contentDescription = "Storefront") },
            label = { Text("Storefront", fontSize = 10.sp) },
            colors = navColors,
        )

        Spacer(modifier = Modifier.weight(1f))

        NavigationRailItem(
            selected = currentDestination == AppNavigationDestination.SETTINGS,
            onClick = {
                viewModels.settings?.loadSettings()
                viewModels.dashboard?.refreshLocalStatus()
                onSelectDestination(AppNavigationDestination.SETTINGS)
            },
            icon = { Icon(Icons.Outlined.Settings, contentDescription = "Settings") },
            label = { Text("Settings", fontSize = 10.sp) },
            colors = navColors,
        )

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))
    }
}

@Composable
private fun AppWorkspaceContent(
    currentDestination: AppNavigationDestination,
    viewModels: AppViewModels,
    filePicker: PlatformFilePicker?,
    onSelectDestination: (AppNavigationDestination) -> Unit,
) {
    when (currentDestination) {
        AppNavigationDestination.DASHBOARD -> {
            val dashboardVm = viewModels.dashboard
            if (dashboardVm != null) {
                DashboardScreen(
                    viewModel = dashboardVm,
                    onNavigateToListings = {
                        viewModels.listings?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.ACTIVE)
                        viewModels.listings?.setStatusFilter(BackofficeListingStatus.ACTIVE.name)
                        viewModels.listings?.loadData()
                        onSelectDestination(AppNavigationDestination.LISTINGS)
                    },
                    onNavigateToRecentSales = {
                        viewModels.listings?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.SOLD_ARCHIVE)
                        viewModels.listings?.setStatusFilter(BackofficeListingStatus.SOLD.name)
                        viewModels.listings?.loadData()
                        onSelectDestination(AppNavigationDestination.LISTINGS)
                    },
                    onNavigateToExceptions = {
                        viewModels.listings?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.EXCEPTIONS)
                        viewModels.listings?.setSearchQuery("")
                        viewModels.listings?.loadData()
                        onSelectDestination(AppNavigationDestination.LISTINGS)
                    },
                    onNavigateToFulfillment = {
                        viewModels.fulfillment?.selectTab(1)
                        if ((viewModels.fulfillment?.uiState?.value?.actionableOrdersCount ?: 0) == 0) {
                            viewModels.fulfillment?.setReservationFilter("ALL")
                        }
                        viewModels.fulfillment?.syncAndLoad()
                        onSelectDestination(AppNavigationDestination.FULFILLMENT)
                    },
                    onNavigateToInquiries = {
                        viewModels.fulfillment?.selectTab(0)
                        viewModels.fulfillment?.syncAndLoad()
                        onSelectDestination(AppNavigationDestination.FULFILLMENT)
                    },
                    onNavigateToSettings = {
                        viewModels.settings?.loadSettings()
                        dashboardVm.refreshLocalStatus()
                        onSelectDestination(AppNavigationDestination.SETTINGS)
                    },
                )
            } else {
                DashboardScreenPlaceholder()
            }
        }
        AppNavigationDestination.LISTINGS -> {
            val listingsVm = viewModels.listings
            if (listingsVm != null) {
                ListingsManagerScreen(
                    viewModel = listingsVm,
                    onNavigateToOrder = { orderRef ->
                        viewModels.fulfillment?.selectTab(1)
                        viewModels.fulfillment?.setReservationFilter("ALL")
                        viewModels.fulfillment?.setSearchQuery(orderRef)
                        viewModels.fulfillment?.loadData()
                        onSelectDestination(AppNavigationDestination.FULFILLMENT)
                    },
                )
            } else {
                ListingsManagerPlaceholder()
            }
        }
        AppNavigationDestination.FULFILLMENT -> {
            val fulfillmentVm = viewModels.fulfillment
            if (fulfillmentVm != null) {
                FulfillmentScreen(viewModel = fulfillmentVm)
            } else {
                PlaceholderWorkspaceScreen(
                    title = "Enquiries & Orders",
                    subtitle = "Manage buyer enquiries, Cheque/Postal Order customer holds, and print order slips.",
                )
            }
        }
        AppNavigationDestination.CUSTOMERS -> {
            val customersVm = viewModels.customers
            if (customersVm != null) {
                CustomersScreen(viewModel = customersVm)
            } else {
                PlaceholderWorkspaceScreen(
                    title = "Storefront Customers",
                    subtitle = "Manage customer accounts, saved addresses, Pay by Invoice approvals, and account access.",
                )
            }
        }
        AppNavigationDestination.REPORTS -> {
            val reportsVm = viewModels.reports
            if (reportsVm != null) {
                ReportsScreen(viewModel = reportsVm)
            } else {
                PlaceholderWorkspaceScreen(
                    title = "Sales & Profit Reports",
                    subtitle = "Generate user sales ledgers, calculate net profit vs. purchase cost, and export CSV reports.",
                )
            }
        }
        AppNavigationDestination.STOREFRONT_CMS -> {
            val cmsVm = viewModels.cms
            if (cmsVm != null) {
                StorefrontCmsScreen(
                    viewModel = cmsVm,
                    filePicker = filePicker,
                )
            } else {
                PlaceholderWorkspaceScreen(
                    title = "Storefront & Branding",
                    subtitle = "Configure Store identity, logo/banner assets, About/Terms/Contact Markdown, and price bands.",
                )
            }
        }
        AppNavigationDestination.SETTINGS -> {
            val settingsVm = viewModels.settings
            if (settingsVm != null) {
                AuditAndSettingsScreen(
                    viewModel = settingsVm,
                    filePicker = filePicker,
                    onDatabaseRestored = {
                        viewModels.dashboard?.refresh()
                        viewModels.fulfillment?.loadData()
                        viewModels.listings?.loadData()
                        viewModels.customers?.loadCustomers()
                        viewModels.reports?.refreshReports()
                        viewModels.cms?.loadConfig()
                        settingsVm.loadSettings(preserveFeedback = true)
                    },
                )
            } else {
                PlaceholderWorkspaceScreen(
                    title = "Remote Audit & BackOffice Settings",
                    subtitle = "Manage background daemon autostart, database connections, and sync intervals.",
                )
            }
        }
    }
}

@Composable
private fun ListingsNavRailItem(
    selected: Boolean,
    listingsViewModel: ListingsViewModel?,
    onClick: () -> Unit,
) {
    val listingsState = listingsViewModel?.uiState?.collectAsState()
    val exceptionsCount = listingsState?.value?.exceptionItems?.size ?: 0
    NavigationRailItem(
        selected = selected,
        onClick = onClick,
        icon = {
            BadgedBox(
                badge = {
                    if (exceptionsCount > 0) {
                        Badge(containerColor = OmnixColors.Warning, contentColor = Color.White) {
                            Text(exceptionsCount.toString(), fontSize = 9.sp)
                        }
                    }
                },
            ) {
                Icon(Icons.Outlined.Sell, contentDescription = "Listings")
            }
        },
        label = { Text("Listings", fontSize = 10.sp) },
        colors = NavigationRailItemDefaults.colors(
            selectedIconColor = OmnixNavy,
            selectedTextColor = OmnixNavy,
            indicatorColor = GradientStart,
        ),
    )
}

@Composable
private fun OrdersNavRailItem(
    selected: Boolean,
    fulfillmentViewModel: FulfillmentViewModel?,
    onClick: () -> Unit,
) {
    val fulfillmentState = fulfillmentViewModel?.uiState?.collectAsState()
    val totalOrdersBadgeCount = fulfillmentState?.value?.totalActionableCount ?: 0
    NavigationRailItem(
        selected = selected,
        onClick = onClick,
        icon = {
            BadgedBox(
                badge = {
                    if (totalOrdersBadgeCount > 0) {
                        Badge(containerColor = OmnixColors.Warning, contentColor = Color.White) {
                            Text(totalOrdersBadgeCount.toString(), fontSize = 9.sp)
                        }
                    }
                },
            ) {
                Icon(Icons.Outlined.Inbox, contentDescription = "Orders")
            }
        },
        label = { Text("Orders", fontSize = 10.sp) },
        colors = NavigationRailItemDefaults.colors(
            selectedIconColor = OmnixNavy,
            selectedTextColor = OmnixNavy,
            indicatorColor = GradientStart,
        ),
    )
}

@Composable
private fun CustomersNavRailItem(
    selected: Boolean,
    customersViewModel: CustomersViewModel?,
    onClick: () -> Unit,
) {
    val customerState = customersViewModel?.uiState?.collectAsState()
    val pendingInvoiceRequests = customerState?.value?.pendingInvoiceApprovalCount ?: 0
    NavigationRailItem(
        selected = selected,
        onClick = onClick,
        icon = {
            BadgedBox(
                badge = {
                    if (pendingInvoiceRequests > 0) {
                        Badge(containerColor = OmnixColors.Warning, contentColor = Color.White) {
                            Text(pendingInvoiceRequests.toString(), fontSize = 9.sp)
                        }
                    }
                },
            ) {
                Icon(Icons.Outlined.People, contentDescription = "Customers")
            }
        },
        label = { Text("Customers", fontSize = 10.sp) },
        colors = NavigationRailItemDefaults.colors(
            selectedIconColor = OmnixNavy,
            selectedTextColor = OmnixNavy,
            indicatorColor = GradientStart,
        ),
    )
}

@Composable
private fun DockedHealthBar(
    currentDestination: AppNavigationDestination,
    dashboardViewModel: DashboardViewModel,
    settingsViewModel: SettingsViewModel?,
    onNavigateToFulfillment: () -> Unit,
    onNavigateToInquiries: () -> Unit,
    onNavigateToCustomers: () -> Unit,
    onNavigateToSettings: () -> Unit,
) {
    val dashState by dashboardViewModel.uiState.collectAsState()
    val syncProgress by dashboardViewModel.syncProgress.collectAsState()
    val isSettingsActive = currentDestination == AppNavigationDestination.SETTINGS && settingsViewModel != null
    val settingsConnectivity = settingsViewModel?.connectivityState?.collectAsState()
    val settingsBackup = settingsViewModel?.backupVaultState?.collectAsState()
    HealthIndicatorBar(
        isDaemonRunning = if (isSettingsActive && settingsConnectivity != null) settingsConnectivity.value.isDaemonRunning else dashState.isDaemonRunning,
        daemonPort = dashState.daemonPort,
        isWarehouseConnected = if (isSettingsActive && settingsConnectivity != null) settingsConnectivity.value.isWarehouseConnected else dashState.isWarehouseConnected,
        isStorefrontConnected = dashState.isStorefrontConnected,
        databaseName = dashState.databaseName,
        syncProgress = syncProgress,
        storefrontHealth = dashState.storefrontHealth,
        backupHealth = if (isSettingsActive && settingsBackup != null) settingsBackup.value.backupHealth else dashState.backupHealth,
        onNavigateToFulfillment = onNavigateToFulfillment,
        onNavigateToInquiries = onNavigateToInquiries,
        onNavigateToCustomers = onNavigateToCustomers,
        onNavigateToSettings = onNavigateToSettings,
    )
}

@Composable
private fun DashboardScreenPlaceholder() {
    Box(modifier = Modifier.fillMaxSize().padding(Dimens.paddingLarge), contentAlignment = Alignment.Center) {
        Text("Operations Dashboard ready.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ListingsManagerPlaceholder() {
    Box(modifier = Modifier.fillMaxSize().padding(Dimens.paddingLarge), contentAlignment = Alignment.Center) {
        Text("Listings & Merchandising Manager ready.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PlaceholderWorkspaceScreen(title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize().padding(Dimens.paddingLarge), contentAlignment = Alignment.Center) {
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.width(480.dp),
        ) {
            Column(modifier = Modifier.padding(Dimens.paddingLarge)) {
                Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Text(text = subtitle, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
