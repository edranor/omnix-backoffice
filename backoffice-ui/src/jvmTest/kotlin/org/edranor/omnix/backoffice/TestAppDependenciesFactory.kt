package org.edranor.omnix.backoffice

import org.edranor.omnix.backoffice.platform.BackgroundServiceController
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontSyncOrchestrator
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

fun AppDependencies(
    repository: BackofficeRepository? = null,
    warehouseGateway: WarehouseGateway? = null,
    apiClient: StorefrontApiClient? = null,
    orchestrator: StorefrontSyncOrchestrator? = null,
    engine: BackofficeEngine? = null,
    documentPrinter: DocumentPrinter? = null,
    autostartController: BackgroundServiceController? = null,
    filePicker: PlatformFilePicker? = null,
    backupController: DatabaseBackupController? = null,
    capabilities: ClientCapabilities? = null,
): AppDependencies {
    val resolvedEngine = engine ?: if (repository != null && apiClient != null) {
        LocalBackofficeEngine(
            repository = repository,
            warehouseGateway = warehouseGateway,
            apiClient = apiClient,
            orchestrator = orchestrator,
            backupController = backupController,
        )
    } else {
        null
    }
    return AppDependencies(
        engine = resolvedEngine,
        documentPrinter = documentPrinter,
        autostartController = autostartController,
        filePicker = filePicker,
        backupController = backupController,
        capabilities = capabilities ?: inferClientCapabilities(
            engine = resolvedEngine,
            documentPrinter = documentPrinter,
            autostartController = autostartController,
            filePicker = filePicker,
        ),
    )
}
