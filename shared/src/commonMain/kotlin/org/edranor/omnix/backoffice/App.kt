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

        // Instantiate ViewModels if dependencies provided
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

        androidx.compose.runtime.DisposableEffect(dashboardViewModel) {
            onDispose { dashboardViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(listingsViewModel) {
            onDispose { listingsViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(fulfillmentViewModel) {
            onDispose { fulfillmentViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(customersViewModel) {
            onDispose { customersViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(reportsViewModel) {
            onDispose { reportsViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(cmsViewModel) {
            onDispose { cmsViewModel?.close() }
        }
        androidx.compose.runtime.DisposableEffect(settingsViewModel) {
            onDispose { settingsViewModel?.close() }
        }

        androidx.compose.runtime.LaunchedEffect(orchestrator, dashboardViewModel, fulfillmentViewModel, listingsViewModel, customersViewModel) {
            orchestrator?.syncGeneration?.collect { gen ->
                if (gen > 0L) {
                    dashboardViewModel?.refresh()
                    fulfillmentViewModel?.loadData()
                    listingsViewModel?.loadData()
                }
            }
        }

        // Visibility- and destination-aware status refresh:
        // Zero background polling while minimized to tray; gentle 15s lightweight refresh when visible.
        androidx.compose.runtime.LaunchedEffect(isWindowVisible, currentDestination, dashboardViewModel, settingsViewModel) {
            if (!isWindowVisible) return@LaunchedEffect
            when (currentDestination) {
                AppNavigationDestination.DASHBOARD -> dashboardViewModel?.refreshLocalStatus(includeBackupHealth = false)
                AppNavigationDestination.SETTINGS -> settingsViewModel?.refreshLocalStatus(includeHeavyDiskScan = true)
                else -> {}
            }
            while (true) {
                kotlinx.coroutines.delay(15_000L)
                when (currentDestination) {
                    AppNavigationDestination.DASHBOARD -> dashboardViewModel?.refreshLocalStatus(includeBackupHealth = false)
                    AppNavigationDestination.SETTINGS -> settingsViewModel?.refreshLocalStatus(includeHeavyDiskScan = false)
                    else -> {}
                }
            }
        }

        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // Main Layout: NavigationRail + Workspace Content
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            dashboardViewModel?.refresh()
                            currentDestination = AppNavigationDestination.DASHBOARD
                        },
                        icon = { Icon(Icons.Outlined.Dashboard, contentDescription = "Dashboard") },
                        label = { Text("Dashboard", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    ListingsNavRailItem(
                        selected = currentDestination == AppNavigationDestination.LISTINGS,
                        listingsViewModel = listingsViewModel,
                        onClick = {
                            listingsViewModel?.loadData()
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.LISTINGS
                        },
                    )

                    OrdersNavRailItem(
                        selected = currentDestination == AppNavigationDestination.FULFILLMENT,
                        fulfillmentViewModel = fulfillmentViewModel,
                        onClick = {
                            val currentFulfillment = fulfillmentViewModel?.uiState?.value
                            val unreadInquiriesCount = currentFulfillment?.unreadInquiriesCount ?: 0
                            val actionableOrdersCount = currentFulfillment?.actionableOrdersCount ?: 0
                            if (unreadInquiriesCount > 0 && actionableOrdersCount == 0) {
                                fulfillmentViewModel?.selectTab(0)
                            } else {
                                fulfillmentViewModel?.selectTab(1)
                                if (actionableOrdersCount > 0) {
                                    fulfillmentViewModel?.setReservationFilter("ACTIVE")
                                } else {
                                    fulfillmentViewModel?.setReservationFilter("ALL")
                                }
                            }
                            fulfillmentViewModel?.syncAndLoad()
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.FULFILLMENT
                        },
                    )

                    CustomersNavRailItem(
                        selected = currentDestination == AppNavigationDestination.CUSTOMERS,
                        customersViewModel = customersViewModel,
                        onClick = {
                            customersViewModel?.loadCustomers()
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.CUSTOMERS
                        },
                    )

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.REPORTS,
                        onClick = {
                            reportsViewModel?.refreshReports()
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.REPORTS
                        },
                        icon = { Icon(Icons.Outlined.Assessment, contentDescription = "Reports") },
                        label = { Text("Reports", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.STOREFRONT_CMS,
                        onClick = {
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.STOREFRONT_CMS
                        },
                        icon = { Icon(Icons.Outlined.Palette, contentDescription = "Storefront") },
                        label = { Text("Storefront", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.SETTINGS,
                        onClick = {
                            settingsViewModel?.loadSettings()
                            dashboardViewModel?.refreshLocalStatus()
                            currentDestination = AppNavigationDestination.SETTINGS
                        },
                        icon = { Icon(Icons.Outlined.Settings, contentDescription = "Settings") },
                        label = { Text("Settings", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                }

                // Workspace Content Screen
                Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                    when (currentDestination) {
                        AppNavigationDestination.DASHBOARD -> {
                            if (dashboardViewModel != null) {
                                DashboardScreen(
                                    viewModel = dashboardViewModel,
                                    onNavigateToListings = {
                                        listingsViewModel?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.ACTIVE)
                                        listingsViewModel?.setStatusFilter(BackofficeListingStatus.ACTIVE.name)
                                        listingsViewModel?.loadData()
                                        currentDestination = AppNavigationDestination.LISTINGS
                                    },
                                    onNavigateToRecentSales = {
                                        listingsViewModel?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.SOLD_ARCHIVE)
                                        listingsViewModel?.setStatusFilter(BackofficeListingStatus.SOLD.name)
                                        listingsViewModel?.loadData()
                                        currentDestination = AppNavigationDestination.LISTINGS
                                    },
                                    onNavigateToExceptions = {
                                        listingsViewModel?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.EXCEPTIONS)
                                        listingsViewModel?.setSearchQuery("")
                                        listingsViewModel?.loadData()
                                        currentDestination = AppNavigationDestination.LISTINGS
                                    },
                                    onNavigateToFulfillment = {
                                        fulfillmentViewModel?.selectTab(1)
                                        if ((fulfillmentViewModel?.uiState?.value?.actionableOrdersCount ?: 0) == 0) {
                                            fulfillmentViewModel?.setReservationFilter("ALL")
                                        }
                                        fulfillmentViewModel?.syncAndLoad()
                                        currentDestination = AppNavigationDestination.FULFILLMENT
                                    },
                                    onNavigateToInquiries = {
                                        fulfillmentViewModel?.selectTab(0)
                                        fulfillmentViewModel?.syncAndLoad()
                                        currentDestination = AppNavigationDestination.FULFILLMENT
                                    },
                                    onNavigateToSettings = {
                                        settingsViewModel?.loadSettings()
                                        dashboardViewModel.refreshLocalStatus()
                                        currentDestination = AppNavigationDestination.SETTINGS
                                    },
                                )
                            } else {
                                DashboardScreenPlaceholder()
                            }
                        }
                        AppNavigationDestination.LISTINGS -> {
                            if (listingsViewModel != null) {
                                ListingsManagerScreen(
                                    viewModel = listingsViewModel,
                                    onNavigateToOrder = { orderRef ->
                                        fulfillmentViewModel?.selectTab(1)
                                        fulfillmentViewModel?.setReservationFilter("ALL")
                                        fulfillmentViewModel?.setSearchQuery(orderRef)
                                        fulfillmentViewModel?.loadData()
                                        currentDestination = AppNavigationDestination.FULFILLMENT
                                    },
                                )
                            } else {
                                ListingsManagerPlaceholder()
                            }
                        }
                        AppNavigationDestination.FULFILLMENT -> {
                            if (fulfillmentViewModel != null) {
                                FulfillmentScreen(viewModel = fulfillmentViewModel)
                            } else {
                                PlaceholderWorkspaceScreen(
                                    title = "Enquiries & Orders",
                                    subtitle = "Manage buyer enquiries, Cheque/Postal Order customer holds, and print order slips.",
                                )
                            }
                        }
                        AppNavigationDestination.CUSTOMERS -> {
                            if (customersViewModel != null) {
                                CustomersScreen(viewModel = customersViewModel)
                            } else {
                                PlaceholderWorkspaceScreen(
                                    title = "Storefront Customers",
                                    subtitle = "Manage customer accounts, saved addresses, Pay by Invoice approvals, and account access.",
                                )
                            }
                        }
                        AppNavigationDestination.REPORTS -> {
                            if (reportsViewModel != null) {
                                ReportsScreen(viewModel = reportsViewModel)
                            } else {
                                PlaceholderWorkspaceScreen(
                                    title = "Sales & Profit Reports",
                                    subtitle = "Generate user sales ledgers, calculate net profit vs. purchase cost, and export CSV reports.",
                                )
                            }
                        }
                        AppNavigationDestination.STOREFRONT_CMS -> {
                            if (cmsViewModel != null) {
                                StorefrontCmsScreen(
                                    viewModel = cmsViewModel,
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
                            if (settingsViewModel != null) {
                                AuditAndSettingsScreen(
                                    viewModel = settingsViewModel,
                                    filePicker = filePicker,
                                    onDatabaseRestored = {
                                        dashboardViewModel?.refresh()
                                        fulfillmentViewModel?.loadData()
                                        listingsViewModel?.loadData()
                                        customersViewModel?.loadCustomers()
                                        reportsViewModel?.refreshReports()
                                        cmsViewModel?.loadConfig()
                                        settingsViewModel.loadSettings(preserveFeedback = true)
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
            }

            // Docked Bottom Health & Status Bar across all screens
            if (dashboardViewModel != null) {
                DockedHealthBar(
                    currentDestination = currentDestination,
                    dashboardViewModel = dashboardViewModel,
                    settingsViewModel = settingsViewModel,
                    onNavigateToFulfillment = {
                        fulfillmentViewModel?.selectTab(1)
                        fulfillmentViewModel?.syncAndLoad()
                        currentDestination = AppNavigationDestination.FULFILLMENT
                    },
                    onNavigateToInquiries = {
                        fulfillmentViewModel?.selectTab(0)
                        fulfillmentViewModel?.syncAndLoad()
                        currentDestination = AppNavigationDestination.FULFILLMENT
                    },
                    onNavigateToCustomers = {
                        customersViewModel?.loadCustomers()
                        currentDestination = AppNavigationDestination.CUSTOMERS
                    },
                    onNavigateToSettings = {
                        settingsViewModel?.refreshLocalStatus()
                        currentDestination = AppNavigationDestination.SETTINGS
                    },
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
