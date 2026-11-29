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

package org.edranor.omnix.backoffice.ui.customers

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun CustomersViewModel(
    repository: BackofficeRepository,
    apiClient: StorefrontApiClient,
    orchestrator: StorefrontSyncOrchestrator? = null,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    warehouseGateway: WarehouseGateway? = null,
    capabilities: ClientCapabilities = ClientCapabilities.desktopLocal(),
): CustomersViewModel = CustomersViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
    ),
    ioDispatcher = ioDispatcher,
    scope = scope,
    capabilities = capabilities,
)
