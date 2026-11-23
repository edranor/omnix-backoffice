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

package org.edranor.omnix.backoffice.storefront.domain

import org.edranor.omnix.backoffice.platform.BackupHealthSummary
import org.edranor.omnix.backoffice.platform.DatabaseBackupController
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Shared backup health computation kept in the domain layer so UI coordinators
 * and helper files do not duplicate repository/backup health wiring.
 */
suspend fun computeCurrentBackupHealthOrNull(
    repository: BackofficeRepository,
    backupController: DatabaseBackupController?,
): BackupHealthSummary? {
    val controller = backupController ?: return null
    return runCatchingNonFatal(
        "BackupHealth",
        "Failed to compute current backup health",
        null,
    ) {
        controller.setEncryptionConfig(repository.loadBackupEncryptionConfig())
        controller.setAutoBackupDirectory(repository.getSetting(BackofficeSettingKeys.AUTO_BACKUP_DIR)?.ifBlank { null })
        controller.computeBackupHealth(
            lastExternalEncryptedEpochMs = repository.getLastExternalEncryptedBackupEpochMs(),
            vaultLastUploadedEpochMs = repository.getVaultLastUploadedEpochMs(),
        )
    }
}

suspend fun computeCurrentBackupHealth(
    repository: BackofficeRepository,
    backupController: DatabaseBackupController?,
): BackupHealthSummary {
    return computeCurrentBackupHealthOrNull(repository, backupController)
        ?: BackupHealthSummary(
            isEncryptionConfigured = repository.loadBackupEncryptionConfig() != null,
        )
}
