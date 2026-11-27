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

import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.BackofficeAppInfo

@Serializable
data class ActionQueueMetricsDto(
    val ordersReadyToDispatch: Int = 0,
    val ordersAwaitingPayment: Int = 0,
    val unreadInquiries: Int = 0,
    val unacknowledgedEvents: Int = 0,
    val pendingInvoiceRequests: Int = 0,
    val totalActionRequired: Int = 0,
)

@Serializable
data class ShopFloorMetricsDto(
    val activeCheckoutLocks: Int = 0,
    val activeCollectorSessions: Int = 0,
    val verifiedCollectors: Int = 0,
    val soldLast30Days: Int = 0,
    val soldOrdersLast30Days: Int = 0,
    val soldItemsLast30Days: Int = 0,
    val soldRevenueLast30Days: Double = 0.0,
    val abandonedCheckoutLocks: Int = 0,
)

@Serializable
data class CatalogPulseMetricsDto(
    val activeCount: Int = 0,
    val reservedCount: Int = 0,
    val soldCount: Int = 0,
    val endedCount: Int = 0,
    val totalListedCount: Int = 0,
    val activeCatalogValue: Double = 0.0,
    val currency: String = "GBP",
    val listingsMissingImages: Int = 0,
)

@Serializable
data class EmailErrorDto(
    val message: String = "",
    val timestamp: String = "",
)

@Serializable
data class EmailHealthDto(
    val status: String = "ok",
    val smtpConfigured: Boolean = false,
    val webhookConfigured: Boolean = false,
    val devPreviewEnabled: Boolean = false,
    val lastSentAt: String? = null,
    val lastError: EmailErrorDto? = null,
    val failedCount: Int = 0,
)

@Serializable
data class PaymentMethodsHealthDto(
    val stripeEnabled: Boolean = true,
    val paypalEnabled: Boolean = true,
    val invoiceEnabled: Boolean = true,
    val anyMethodEnabled: Boolean = true,
)

@Serializable
data class StorageMetricsDto(
    val imageCount: Int = 0,
    val imageBytes: Long = 0L,
    val databaseBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val totalStorageMb: Double = 0.0,
)

@Serializable
data class SystemIntegrityMetricsDto(
    val overallStatus: String = "ok",
    val email: EmailHealthDto = EmailHealthDto(),
    val payments: PaymentMethodsHealthDto = PaymentMethodsHealthDto(),
    val listingsMissingImages: Int = 0,
    val storage: StorageMetricsDto = StorageMetricsDto(),
)

@Serializable
data class ZeroResultSearchDto(
    val query: String,
    val count: Int = 1,
    val lastSearchedAt: String = "",
)

@Serializable
data class SyncEntityCountsDto(
    val activeListings: Int = 0,
    val reservedListings: Int = 0,
    val soldListings: Int = 0,
    val customersCount: Int = 0,
    val ordersCount: Int = 0,
)

@Serializable
data class BackofficeSyncMetricsDto(
    val status: String = "never_synced",
    val daemonOnline: Boolean = false,
    val daemonEnabled: Boolean = false,
    val lastSyncedAt: String? = null,
    val ageSeconds: Long? = null,
    val pollIntervalSeconds: Int = 15,
    val lastSummary: String? = null,
    val lastError: String? = null,
    val unacknowledgedEvents: Int = 0,
    val unpulledOrdersCount: Int = 0,
    val unpulledCustomersCount: Int = 0,
    val queuedListingsCount: Int = 0,
    val cmsDirty: Boolean = false,
    val parityOk: Boolean = true,
    val driftSummary: String? = null,
    val storefrontCounts: SyncEntityCountsDto = SyncEntityCountsDto(),
    val backofficeCounts: SyncEntityCountsDto? = null,
    val lastBackupAt: String? = null,
    val lastBackupAgeSeconds: Long? = null,
    val localBackupStatus: String? = null,
    val offPcBackupStatus: String? = null,
    val lastOffPcBackupAt: String? = null,
    val backupEncrypted: Boolean? = null,
)

@Serializable
data class StorefrontHealthMetricsDto(
    val actionQueue: ActionQueueMetricsDto = ActionQueueMetricsDto(),
    val shopFloor: ShopFloorMetricsDto = ShopFloorMetricsDto(),
    val catalog: CatalogPulseMetricsDto = CatalogPulseMetricsDto(),
    val integrity: SystemIntegrityMetricsDto = SystemIntegrityMetricsDto(),
    val backofficeSync: BackofficeSyncMetricsDto? = null,
    val topZeroSearches: List<ZeroResultSearchDto> = emptyList(),
    val cachedAt: String? = null,
)

@Serializable
data class HealthResponse(
    val status: String = "ok",
    val healthStatus: String = "ok",
    val version: String? = BackofficeAppInfo.APP_VERSION,
    val role: String? = null,
    val listingCount: Int = 0,
    val metrics: StorefrontHealthMetricsDto? = null,
)

@Serializable
data class ApiKeysStatusResponse(
    val pulseApiKey: String? = null,
    val pulseKeySource: String = "none",
    val storefrontKeySource: String = "env",
    val storefrontKeyRotatedAt: String? = null,
    val storefrontKeyGraceUntil: String? = null,
)

@Serializable
data class RotateApiKeyRequest(
    val target: String,
    val newKey: String? = null,
    val graceSeconds: Int? = null,
)

@Serializable
data class RotateApiKeyResponse(
    val rotated: String,
    val storefrontApiKey: String? = null,
    val pulseApiKey: String? = null,
    val storefrontKeySource: String? = null,
    val pulseKeySource: String? = null,
    val rotatedAt: String? = null,
    val graceUntil: String? = null,
    val timestamp: String? = null,
)

@Serializable
data class PulseQrPairingPayload(
    val v: Int = 1,
    val name: String = "Omnix Storefront",
    val url: String,
    val token: String,
)

enum class BackofficeListingStatus {
    DRAFT, QUEUED, ACTIVE, RESERVED, SOLD, ENDED, ERROR;

    val isLiveOnStorefront: Boolean
        get() = this == ACTIVE || this == RESERVED

    companion object {
        fun fromRaw(raw: String?): BackofficeListingStatus? =
            raw?.trim()?.uppercase()?.let { norm -> entries.firstOrNull { it.name == norm } }

        fun normalizeRemote(raw: String?, hasNoImages: Boolean): BackofficeListingStatus {
            val parsed = fromRaw(raw)
            if (hasNoImages && (parsed == ACTIVE || parsed == QUEUED || raw?.trim()?.equals("FOR_SALE", ignoreCase = true) == true)) {
                return ERROR
            }
            return when (parsed) {
                ACTIVE, RESERVED, SOLD, ENDED, QUEUED, ERROR -> parsed
                else -> ACTIVE
            }
        }
    }
}

enum class WarehouseItemStatus {
    FOR_SALE, FOR_SALE_INVALID, FOR_SALE_VALIDATION, RESERVED, SOLD, OWNED;

    val isForSaleLike: Boolean
        get() = this == FOR_SALE || this == FOR_SALE_INVALID || this == FOR_SALE_VALIDATION

    fun normalized(): WarehouseItemStatus =
        if (this == FOR_SALE_VALIDATION) FOR_SALE_INVALID else this

    companion object {
        fun fromRaw(raw: String?): WarehouseItemStatus? =
            raw?.trim()?.uppercase()?.let { norm -> entries.firstOrNull { it.name == norm } }
    }
}

enum class InquiryStatus {
    UNREAD, READ, REPLIED, CONVERTED, CONVERTED_TO_HOLD, CLOSED, ARCHIVED;

    val isConvertedOrReserved: Boolean
        get() = this == CONVERTED || this == CONVERTED_TO_HOLD

    companion object {
        fun fromRaw(raw: String?): InquiryStatus? = when (raw?.trim()?.uppercase()) {
            "RESERVED" -> CONVERTED_TO_HOLD
            null, "" -> null
            else -> entries.firstOrNull { it.name == raw.trim().uppercase() }
        }
    }
}

enum class ReservationStatus {
    PENDING_PAYMENT, PAID_SOLD, EXPIRED_RELEASED, CANCELLED;

    val isActiveOrPaid: Boolean
        get() = this == PENDING_PAYMENT || this == PAID_SOLD

    companion object {
        fun fromRaw(raw: String?): ReservationStatus? = when (raw?.trim()?.uppercase()) {
            "PENDING_PAYMENT", "AWAITING_INVOICE_PAYMENT", "ON_HOLD", "RESERVED" -> PENDING_PAYMENT
            "PAID_SOLD", "PAID", "DISPATCHED", "COMPLETED", "SOLD" -> PAID_SOLD
            "EXPIRED_RELEASED", "EXPIRED", "RELEASED" -> EXPIRED_RELEASED
            "CANCELLED" -> CANCELLED
            else -> null
        }
    }
}

enum class CustomerStatus {
    ACTIVE,
    BLOCKED,
    LEGACY_UNCLAIMED;

    companion object {
        fun fromRaw(raw: String?): CustomerStatus? =
            raw?.trim()?.uppercase()?.let { norm -> entries.firstOrNull { it.name == norm } }
    }
}

enum class PaymentMethod {
    CHEQUE, POSTAL_ORDER, PAYPAL_INVOICE, BACS, OTHER;

    companion object {
        fun normalizeDbCode(raw: String?): String = when (raw?.trim()?.uppercase()) {
            "CHEQUE" -> CHEQUE.name
            "POSTAL_ORDER" -> POSTAL_ORDER.name
            "PAYPAL_INVOICE", "PAYPAL" -> PAYPAL_INVOICE.name
            "BACS", "BANK_TRANSFER", "WIRE" -> BACS.name
            else -> OTHER.name
        }
    }
}

@Serializable
data class SyncCycleResult(
    val drainedCount: Int = 0,
    val polledCount: Int = 0,
    val reconciledCount: Int = 0,
    val revisionsCount: Int = 0,
)

data class StorefrontNotification(
    val title: String,
    val message: String,
    val type: StorefrontNotificationType = StorefrontNotificationType.INFO,
)

enum class StorefrontNotificationType {
    INFO,
    WARNING,
    ERROR,
}

@Serializable
data class RestoreCustomersRequest(
    val customers: List<StorefrontCustomerDto>,
)

@Serializable
data class RestoreCustomersResponse(
    val upsertedCount: Int = 0,
    val addressCount: Int = 0,
    val status: String = "OK",
)

@Serializable
data class RestoreOrdersRequest(
    val orders: List<StorefrontOrderDto>,
)

@Serializable
data class RestoreOrdersResponse(
    val upsertedCount: Int = 0,
    val itemCount: Int = 0,
    val status: String = "OK",
)

@Serializable
data class MasterRestoreSummary(
    val configRestored: Boolean = false,
    val pluginsRestored: Int = 0,
    val cmsAssetsUploaded: Int = 0,
    val listingsQueued: Int = 0,
    val customersRestored: Int = 0,
    val addressesRestored: Int = 0,
    val ordersRestored: Int = 0,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class SyncHeartbeatRequest(
    val syncedAt: String,
    val pollIntervalSeconds: Int = 15,
    val daemonActive: Boolean = true,
    val syncStatus: String = "ok",
    val lastSummary: String? = null,
    val lastError: String? = null,
    val cmsDirty: Boolean = false,
    val activeListings: Int = 0,
    val reservedListings: Int = 0,
    val soldListings: Int = 0,
    val customersCount: Int = 0,
    val ordersCount: Int = 0,
    val lastBackupAt: String? = null,
    val localBackupStatus: String? = null,
    val offPcBackupStatus: String? = null,
    val lastOffPcBackupAt: String? = null,
    val backupEncrypted: Boolean? = null,
)

@Serializable
data class SyncHeartbeatResponse(
    val status: String = "ok",
    val lastSyncedAt: String? = null,
)

@Serializable
data class VaultSnapshotStatusDto(
    val available: Boolean = false,
    val uploadedAt: String? = null,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
    val keyFingerprint: String? = null,
    val snapshotCount: Int = 0,
)

@Serializable
data class VaultUploadResponseDto(
    val status: String = "ok",
    val uploadedAt: String? = null,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
)
