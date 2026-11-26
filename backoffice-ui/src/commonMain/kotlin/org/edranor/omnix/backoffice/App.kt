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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.RemoteBackofficeEngine
import org.edranor.omnix.backoffice.theme.OmnixBackofficeTheme
import org.edranor.omnix.backoffice.ui.BackofficeAppSession
import org.edranor.omnix.backoffice.ui.cms.StorefrontCmsViewModel
import org.edranor.omnix.backoffice.ui.customers.CustomersViewModel
import org.edranor.omnix.backoffice.ui.dashboard.DashboardViewModel
import org.edranor.omnix.backoffice.ui.fulfillment.FulfillmentViewModel
import org.edranor.omnix.backoffice.ui.listings.ListingsViewModel
import org.edranor.omnix.backoffice.ui.reports.ReportsViewModel
import org.edranor.omnix.backoffice.ui.settings.SettingsViewModel

enum class AppNavigationDestination {
    DASHBOARD,
    LISTINGS,
    FULFILLMENT,
    CUSTOMERS,
    REPORTS,
    STOREFRONT_CMS,
    SETTINGS,
}

fun inferClientCapabilities(
    engine: BackofficeEngine? = null,
    documentPrinter: DocumentPrinter? = null,
    autostartController: BackgroundServiceController? = null,
    filePicker: PlatformFilePicker? = null,
): ClientCapabilities {
    val isRemote = engine is RemoteBackofficeEngine && autostartController == null
    val supportsLocalOmnix = when (engine) {
        null -> false
        is RemoteBackofficeEngine -> engine.preferLocalOmnixDesktop
        else -> true
    }
    return ClientCapabilities(
        isRemoteEngine = isRemote,
        supportsLocalPrinters = documentPrinter != null,
        supportsAirPrint = false,
        supportsLocalOmnixDesktop = supportsLocalOmnix,
        supportsDirectFileSave = filePicker != null,
    )
}

data class AppDependencies(
    val engine: BackofficeEngine? = null,
    val documentPrinter: DocumentPrinter? = null,
    val autostartController: BackgroundServiceController? = null,
    val filePicker: PlatformFilePicker? = null,
    val backupController: DatabaseBackupController? = null,
    val onQuitApplication: (() -> Unit)? = null,
    val onDisconnect: (() -> Unit)? = null,
    val capabilities: ClientCapabilities = inferClientCapabilities(
        engine = engine,
        documentPrinter = documentPrinter,
        autostartController = autostartController,
        filePicker = filePicker,
    ),
)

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
fun App(
    dependencies: AppDependencies = AppDependencies(),
    isWindowVisible: Boolean = true,
    session: BackofficeAppSession? = null,
) {
    val activeSession = session ?: remember(dependencies) {
        BackofficeAppSession.fromDependencies(
            dependencies = dependencies,
            initialWindowVisible = isWindowVisible,
        )
    }
    if (session == null) {
        DisposableEffect(activeSession) {
            onDispose { activeSession.close() }
        }
    }

    LaunchedEffect(activeSession, isWindowVisible) {
        activeSession.setWindowVisible(isWindowVisible)
    }

    OmnixBackofficeTheme {
        val currentDestination by activeSession.currentDestination.collectAsState()
        val viewModels = activeSession.viewModels

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .safeDrawingPadding(),
        ) {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                AppNavigationRail(
                    currentDestination = currentDestination,
                    viewModels = viewModels,
                    onSelectDestination = { activeSession.setDestination(it) },
                    onQuitApplication = dependencies.onQuitApplication,
                    onDisconnect = dependencies.onDisconnect,
                )

                Box(modifier = Modifier.fillMaxSize().weight(1f)) {
                    AppWorkspaceContent(
                        currentDestination = currentDestination,
                        viewModels = viewModels,
                        filePicker = dependencies.filePicker,
                        capabilities = activeSession.capabilities,
                        onSelectDestination = { activeSession.setDestination(it) },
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
                        activeSession.setDestination(AppNavigationDestination.FULFILLMENT)
                    },
                    onNavigateToInquiries = {
                        viewModels.fulfillment?.selectTab(0)
                        viewModels.fulfillment?.syncAndLoad()
                        activeSession.setDestination(AppNavigationDestination.FULFILLMENT)
                    },
                    onNavigateToCustomers = {
                        viewModels.customers?.loadCustomers()
                        activeSession.setDestination(AppNavigationDestination.CUSTOMERS)
                    },
                    onNavigateToSettings = {
                        viewModels.settings?.refreshLocalStatus()
                        activeSession.setDestination(AppNavigationDestination.SETTINGS)
                    },
                )
            }
        }
    }
}


