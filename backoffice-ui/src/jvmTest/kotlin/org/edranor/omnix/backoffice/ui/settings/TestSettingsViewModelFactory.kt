package org.edranor.omnix.backoffice.ui.settings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun SettingsViewModel(
    repository: BackofficeRepository,
    warehouseGateway: WarehouseGateway,
    apiClient: StorefrontApiClient,
    orchestrator: StorefrontSyncOrchestrator? = null,
    autostartController: BackgroundServiceController? = null,
    documentPrinter: DocumentPrinter? = null,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    backupController: DatabaseBackupController? = null,
): SettingsViewModel = SettingsViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = warehouseGateway,
        apiClient = apiClient,
        orchestrator = orchestrator,
        backupController = backupController,
    ),
    autostartController = autostartController,
    documentPrinter = documentPrinter,
    ioDispatcher = ioDispatcher,
    scope = scope,
    backupController = backupController,
)
