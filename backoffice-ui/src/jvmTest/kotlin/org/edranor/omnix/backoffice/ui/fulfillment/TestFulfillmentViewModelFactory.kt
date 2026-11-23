package org.edranor.omnix.backoffice.ui.fulfillment

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun FulfillmentViewModel(
    repository: BackofficeRepository,
    warehouseGateway: WarehouseGateway,
    apiClient: StorefrontApiClient,
    documentPrinter: DocumentPrinter? = null,
    orchestrator: StorefrontSyncOrchestrator? = null,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
): FulfillmentViewModel = FulfillmentViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
    ),
    documentPrinter = documentPrinter,
    ioDispatcher = ioDispatcher,
    scope = scope,
)
