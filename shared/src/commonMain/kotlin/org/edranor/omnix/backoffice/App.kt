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
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Settings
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
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.GradientEnd
import org.edranor.omnix.backoffice.theme.GradientStart
import org.edranor.omnix.backoffice.theme.OmnixBackofficeTheme
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsScreen
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.components.HealthIndicatorBar
import org.edranor.omnix.backoffice.ui.dashboard.DashboardScreen
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentScreen
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsManagerScreen
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.ui.settings.AuditAndSettingsScreen
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

enum class AppNavigationDestination {
    DASHBOARD,
    LISTINGS,
    FULFILLMENT,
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
) {
    OmnixBackofficeTheme {
        var currentDestination by remember { mutableStateOf(AppNavigationDestination.DASHBOARD) }

        // Instantiate ViewModels if dependencies provided
        val dashboardViewModel = remember(repository, warehouseGateway, apiClient, orchestrator) {
            if (repository != null && warehouseGateway != null && apiClient != null && orchestrator != null) {
                DashboardViewModel(repository, warehouseGateway, apiClient, orchestrator)
            } else null
        }

        val listingsViewModel = remember(repository, warehouseGateway, apiClient) {
            if (repository != null && warehouseGateway != null && apiClient != null) {
                ListingsViewModel(repository, warehouseGateway, apiClient)
            } else null
        }

        val fulfillmentViewModel = remember(repository, warehouseGateway, apiClient, documentPrinter) {
            if (repository != null && warehouseGateway != null && apiClient != null) {
                FulfillmentViewModel(repository, warehouseGateway, apiClient, documentPrinter)
            } else null
        }

        val cmsViewModel = remember(repository, apiClient) {
            if (repository != null && apiClient != null) {
                StorefrontCmsViewModel(repository, apiClient)
            } else null
        }

        val settingsViewModel = remember(repository, warehouseGateway, apiClient, orchestrator, autostartController) {
            if (repository != null && warehouseGateway != null && apiClient != null) {
                SettingsViewModel(repository, warehouseGateway, apiClient, orchestrator, autostartController)
            } else null
        }

        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // Omnix Classic Top Gradient Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .background(Brush.horizontalGradient(listOf(GradientStart, GradientEnd)))
                    .padding(horizontal = Dimens.paddingLarge),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Omnix BackOffice",
                        color = OmnixNavy,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                    )
                }
            }

            // Main Layout: NavigationRail + Workspace Content
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                NavigationRail(
                    modifier = Modifier.fillMaxHeight().width(Dimens.navRailWidth),
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.DASHBOARD,
                        onClick = { currentDestination = AppNavigationDestination.DASHBOARD },
                        icon = { Icon(Icons.Outlined.Dashboard, contentDescription = "Dashboard") },
                        label = { Text("Dashboard", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.LISTINGS,
                        onClick = { currentDestination = AppNavigationDestination.LISTINGS },
                        icon = { Icon(Icons.Outlined.Sell, contentDescription = "Listings") },
                        label = { Text("Listings", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.FULFILLMENT,
                        onClick = { currentDestination = AppNavigationDestination.FULFILLMENT },
                        icon = { Icon(Icons.Outlined.Inbox, contentDescription = "Fulfillment") },
                        label = { Text("Fulfillment", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.STOREFRONT_CMS,
                        onClick = { currentDestination = AppNavigationDestination.STOREFRONT_CMS },
                        icon = { Icon(Icons.Outlined.Palette, contentDescription = "CMS") },
                        label = { Text("CMS", fontSize = 10.sp) },
                        colors = NavigationRailItemDefaults.colors(
                            selectedIconColor = OmnixNavy,
                            selectedTextColor = OmnixNavy,
                            indicatorColor = GradientStart,
                        ),
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    NavigationRailItem(
                        selected = currentDestination == AppNavigationDestination.SETTINGS,
                        onClick = { currentDestination = AppNavigationDestination.SETTINGS },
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
                                        listingsViewModel?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.ACTIVE_HISTORICAL)
                                        currentDestination = AppNavigationDestination.LISTINGS
                                    },
                                    onNavigateToExceptions = {
                                        listingsViewModel?.setTab(org.edranor.omnix.backoffice.ui.listings.ListingsTab.EXCEPTIONS)
                                        currentDestination = AppNavigationDestination.LISTINGS
                                    },
                                    onNavigateToFulfillment = { currentDestination = AppNavigationDestination.FULFILLMENT },
                                )
                            } else {
                                DashboardScreenPlaceholder()
                            }
                        }
                        AppNavigationDestination.LISTINGS -> {
                            if (listingsViewModel != null) {
                                ListingsManagerScreen(viewModel = listingsViewModel)
                            } else {
                                ListingsManagerPlaceholder()
                            }
                        }
                        AppNavigationDestination.FULFILLMENT -> {
                            if (fulfillmentViewModel != null) {
                                FulfillmentScreen(viewModel = fulfillmentViewModel)
                            } else {
                                PlaceholderWorkspaceScreen(
                                    title = "Enquiries & Order Fulfillment Center",
                                    subtitle = "Manage buyer enquiries, Cheque/Postal Order specimen reservations, and print order slips.",
                                )
                            }
                        }
                        AppNavigationDestination.STOREFRONT_CMS -> {
                            if (cmsViewModel != null) {
                                StorefrontCmsScreen(viewModel = cmsViewModel)
                            } else {
                                PlaceholderWorkspaceScreen(
                                    title = "Storefront CMS & Branding Studio",
                                    subtitle = "Configure Store identity, logo/banner assets, About/Terms/Contact Markdown, and price bands.",
                                )
                            }
                        }
                        AppNavigationDestination.SETTINGS -> {
                            if (settingsViewModel != null) {
                                AuditAndSettingsScreen(viewModel = settingsViewModel, filePicker = filePicker)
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
                val dashState by dashboardViewModel.uiState.collectAsState()
                HealthIndicatorBar(
                    isDaemonRunning = dashState.isDaemonRunning,
                    daemonPort = dashState.daemonPort,
                    isWarehouseConnected = dashState.isWarehouseConnected,
                    isStorefrontConnected = dashState.isStorefrontConnected,
                    isEbayConfigured = dashState.isEbayConfigured,
                    databaseName = dashState.databaseName,
                )
            }
        }
    }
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
