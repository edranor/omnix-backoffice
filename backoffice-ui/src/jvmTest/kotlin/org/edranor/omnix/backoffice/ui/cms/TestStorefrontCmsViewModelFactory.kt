package org.edranor.omnix.backoffice.ui.cms

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine

fun StorefrontCmsViewModel(
    repository: BackofficeRepository,
    apiClient: StorefrontApiClient,
    ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
): StorefrontCmsViewModel = StorefrontCmsViewModel(
    engine = LocalBackofficeEngine(
        repository = repository,
        warehouseGateway = null,
        apiClient = apiClient,
    ),
    ioDispatcher = ioDispatcher,
    scope = scope,
)
