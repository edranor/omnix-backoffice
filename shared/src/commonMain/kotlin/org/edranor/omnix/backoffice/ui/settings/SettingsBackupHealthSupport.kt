package org.edranor.omnix.backoffice.ui.settings

import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Shared backup health computation used by both [SettingsBackupVaultCoordinator] and
 * [SettingsStorefrontVaultCoordinator] without creating a circular dependency between them.
 */
internal suspend fun computeCurrentBackupHealth(
    repository: BackofficeRepository,
    backupController: DatabaseBackupController?,
): BackupHealthSummary {
    return runCatchingNonFatal(
        "SettingsBackupVault",
        "Failed to compute current backup health",
        BackupHealthSummary(isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null),
    ) {
        backupController?.computeBackupHealth(
            lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
            vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
        ) ?: BackupHealthSummary(
            isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
        )
    }
}
