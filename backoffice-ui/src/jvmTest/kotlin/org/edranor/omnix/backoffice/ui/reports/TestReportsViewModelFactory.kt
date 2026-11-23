package org.edranor.omnix.backoffice.ui.reports

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun ReportsViewModel(
    repository: BackofficeRepository,
    warehouseGateway: WarehouseGateway,
    apiClient: StorefrontApiClient,
    documentPrinter: DocumentPrinter? = null,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    referenceDateProvider: () -> String = { PlatformTime.currentLocalDateIso() },
): ReportsViewModel = ReportsViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
    ),
    documentPrinter = documentPrinter,
    ioDispatcher = ioDispatcher,
    scope = scope,
    referenceDateProvider = referenceDateProvider,
)
