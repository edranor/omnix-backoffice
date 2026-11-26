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
