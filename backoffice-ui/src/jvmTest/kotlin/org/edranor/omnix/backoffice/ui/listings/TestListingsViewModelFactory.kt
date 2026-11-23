package org.edranor.omnix.backoffice.ui.listings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun ListingsViewModel(
    repository: BackofficeRepository,
    warehouseGateway: WarehouseGateway,
    apiClient: StorefrontApiClient,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
): ListingsViewModel = ListingsViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
    ),
    ioDispatcher = ioDispatcher,
    scope = scope,
)
