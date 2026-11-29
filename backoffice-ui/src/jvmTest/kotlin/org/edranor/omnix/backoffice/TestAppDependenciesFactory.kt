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
