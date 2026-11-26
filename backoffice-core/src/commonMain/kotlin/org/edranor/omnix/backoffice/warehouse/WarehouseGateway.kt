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

package org.edranor.omnix.backoffice.warehouse

interface WarehouseGateway {
    suspend fun isAvailable(): Boolean

    fun setDatabasePath(path: String?) {}

    fun getResolvedDatabasePath(): String? = null

    fun getResolvedDatabaseNames(): List<String> = emptyList()

    fun getConnectedDatabasePaths(): List<String> = emptyList()

    suspend fun snapshotConnectedDatabasePaths(targetDirPath: String): Result<List<String>> =
        Result.success(emptyList())

    suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary?

    suspend fun getItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> {
        val result = mutableMapOf<String, WarehouseItemSummary>()
        for (id in inventoryItemIds.distinct()) {
            val item = getItemById(id)
            if (item != null) {
                result[id] = item
            }
        }
        return result
    }

    suspend fun getItemsForSale(): List<WarehouseItemSummary>

    suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo>

    suspend fun getImageBytes(hash: String): ByteArray?

    suspend fun getImageBytesBatch(hashes: List<String>): Map<String, ByteArray> {
        val result = mutableMapOf<String, ByteArray>()
        for (hash in hashes.distinct()) {
            val bytes = getImageBytes(hash)
            if (bytes != null) {
                result[hash] = bytes
            }
        }
        return result
    }

    suspend fun markItemSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String,
        soldTo: String?,
    ): Boolean

    suspend fun markItemReserved(inventoryItemId: String): Boolean

    suspend fun markItemActive(inventoryItemId: String): Boolean

    suspend fun markItemStatus(
        inventoryItemId: String,
        status: String,
    ): Boolean = false

    suspend fun markItemsStatusBatch(
        inventoryItemIds: Collection<String>,
        status: String,
    ): Int {
        var updated = 0
        for (id in inventoryItemIds.distinct()) {
            if (markItemStatus(id, status)) updated++
        }
        return updated
    }

    suspend fun addProvenanceNote(
        inventoryItemId: String,
        note: String,
        title: String? = null,
    ): Boolean

    suspend fun clearSystemNotes(
        inventoryItemId: String? = null,
    ): Int = 0

    suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String? = null,
    ): Boolean

    suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String? = null,
        targetChannel: String?,
    ): Boolean = updateStorefrontTracking(
        inventoryItemId = inventoryItemId,
        storefrontListingId = storefrontListingId,
        sku = sku,
        status = status,
        askingPrice = askingPrice,
        showcaseUrl = showcaseUrl,
        lastErrorMessage = lastErrorMessage,
    )

    suspend fun updateStorefrontTracking(update: WarehouseTrackingUpdate): Boolean =
        updateStorefrontTracking(
            inventoryItemId = update.inventoryItemId,
            storefrontListingId = update.storefrontListingId,
            sku = update.sku,
            status = update.status,
            askingPrice = update.askingPrice,
            showcaseUrl = update.showcaseUrl,
            lastErrorMessage = update.lastErrorMessage,
            targetChannel = update.targetChannel,
        )

    suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int = 0

    suspend fun clearAllStorefrontTracking(): Int = 0

    suspend fun findItemIdByStorefrontOrSku(identifier: String): String? = null

    suspend fun getAvailableCountries(): List<String> = listOf("Various")

    suspend fun applyValidationFixes(fix: WarehouseValidationFix): Boolean = false

    /**
     * Explicit write command that reconciles `inventory_item.status` and `inventory_item_storefront.listing_status`
     * against current validation rules (replacing hidden read-side mutations).
     */
    suspend fun reconcileValidationStatuses(allowZeroPrice: Boolean = false): Int = 0

    /**
     * Reads `api_server_port` from the connected Omnix database's `app_settings` table if present.
     */
    suspend fun getOmnixDesktopApiPort(): Int? = null
}

data class WarehouseTrackingUpdate(
    val inventoryItemId: String,
    val storefrontListingId: String?,
    val sku: String?,
    val status: String,
    val askingPrice: Double?,
    val showcaseUrl: String?,
    val lastErrorMessage: String? = null,
    val targetChannel: String? = null,
)
