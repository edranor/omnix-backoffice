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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus

import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.util.runCatchingNonFatal
import java.io.Closeable
import java.io.File
import java.sql.Connection
import java.time.LocalDate
import java.util.UUID

class SqliteWarehouseGateway(
    explicitDatabasePath: String? = null,
    pathProvider: (() -> String?)? = null,
    sellingEnabledProvider: (() -> Boolean)? = null,
) : WarehouseGateway, Closeable {

    private val json = org.edranor.omnix.backoffice.util.BackofficeJson.Default

    internal val locator = WarehouseDatabaseLocator(
        explicitDatabasePath = explicitDatabasePath,
        pathProvider = pathProvider,
        sellingEnabledProvider = sellingEnabledProvider,
    )
    internal val imageLoader = WarehouseImageLoader(locator)
    internal val rowMapper = WarehouseRowMapper(locator, json)
    private val writeOps = WarehouseWriteOperations(
        locator = locator,
        rowMapper = rowMapper,
        healItemValidationStatusIfResolved = ::healItemValidationStatusIfResolved,
    )

    override fun close() {
        locator.closeAllConnections()
    }

    override fun setDatabasePath(path: String?) {
        locator.setDatabasePath(path)
    }

    override fun getResolvedDatabasePath(): String? =
        locator.getResolvedDatabasePath()

    override fun getResolvedDatabaseNames(): List<String> =
        locator.getResolvedDatabaseNames()

    override fun getConnectedDatabasePaths(): List<String> =
        locator.getConnectedDatabaseFiles().map { it.absolutePath }

    override suspend fun snapshotConnectedDatabasePaths(targetDirPath: String): Result<List<String>> =
        locator.snapshotConnectedDatabases(File(targetDirPath)).map { files -> files.map { it.absolutePath } }

    fun getConnectedDatabaseFiles(): List<File> =
        locator.getConnectedDatabaseFiles()

    suspend fun snapshotConnectedDatabases(targetDir: File): Result<List<File>> =
        locator.snapshotConnectedDatabases(targetDir)

    fun resolveDatabaseFile(): File? =
        locator.resolveDatabaseFile()

    fun resolveDatabaseFiles(): List<File> =
        locator.resolveDatabaseFiles()

    override suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        if (!locator.isOmnixSellingIntegrationEnabled()) return@withContext false
        val files = resolveDatabaseFiles()
        files.isNotEmpty() && files.any { it.canRead() }
    }

    /**
     * Pure (side-effect-free) derivation of display validation status and storefront status
     * shared consistently by [getItemById], [getItemsByIds], and [getItemsForSale].
     */
    private fun deriveValidationView(
        summary: WarehouseItemSummary,
        images: List<WarehouseImageInfo>,
        allowZeroPrice: Boolean = false,
    ): WarehouseItemSummary {
        val summaryWithImages = summary.copy(images = images)
        val hasValidationIssues = summaryWithImages.validationIssues(allowZeroPrice = allowZeroPrice).isNotEmpty()
        val isFatalIssue = images.isEmpty() ||
            (!allowZeroPrice && (summary.askingPrice ?: summary.purchasePrice ?: 0.0) <= 0.0)
        val parsedStatus = WarehouseItemStatus.fromRaw(summary.status)
        val finalStatus = if (parsedStatus?.isForSaleLike == true &&
            hasValidationIssues &&
            (isFatalIssue || summary.storefrontStatus != BackofficeListingStatus.ACTIVE.name)
        ) {
            WarehouseItemStatus.FOR_SALE_INVALID.name
        } else if ((parsedStatus == WarehouseItemStatus.FOR_SALE_INVALID || parsedStatus == WarehouseItemStatus.FOR_SALE_VALIDATION) &&
            !hasValidationIssues &&
            summary.storefrontStatus != BackofficeListingStatus.ERROR.name
        ) {
            WarehouseItemStatus.FOR_SALE.name
        } else {
            summary.status
        }
        val finalStorefrontStatus = if (images.isEmpty() && summary.storefrontStatus == BackofficeListingStatus.ACTIVE.name) {
            BackofficeListingStatus.ERROR.name
        } else {
            summary.storefrontStatus
        }
        return summaryWithImages.copy(status = finalStatus, storefrontStatus = finalStorefrontStatus)
    }

    override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? = withContext(Dispatchers.IO) {
        val files = resolveDatabaseFiles()
        for (file in files) {
            val item = runCatchingNonFatal("SqliteWarehouseGateway", "Query item '$inventoryItemId' in ${file.name}", null) {
                locator.withConnection(file) { c ->
                    val schema = locator.getSchemaCapabilities(file, c)
                    if (!schema.hasInventoryItemTable || !schema.hasStorefrontTable) return@withConnection null
                    val sql = "${schema.baseSelectFromClause}\nWHERE ii.id = ?"
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        stmt.executeQuery().use { rs ->
                            if (rs.next()) {
                                val summary = rowMapper.mapRowToSummary(rs)
                                val images = imageLoader.loadImagesForConn(c, inventoryItemId)
                                deriveValidationView(summary, images)
                            } else {
                                null
                            }
                        }
                    }
                }
            }
            if (item != null) return@withContext item
        }
        null
    }

    override suspend fun getItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> = withContext(Dispatchers.IO) {
        val distinctIds = inventoryItemIds
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("ocf_") && !it.startsWith("ord_item_") }
            .distinct()
        if (distinctIds.isEmpty()) return@withContext emptyMap()
        val files = resolveDatabaseFiles()
        val results = mutableMapOf<String, WarehouseItemSummary>()
        for (file in files) {
            val remaining = distinctIds.filterNot { results.containsKey(it) }
            if (remaining.isEmpty()) break
            runCatchingNonFatal("SqliteWarehouseGateway", "Batch-query ${remaining.size} item(s) in ${file.name}", Unit) {
                locator.withConnection(file) { c ->
                    val schema = locator.getSchemaCapabilities(file, c)
                    if (!schema.hasInventoryItemTable || !schema.hasStorefrontTable) return@withConnection
                    val imagesByItem = imageLoader.loadImagesMapForItemIds(c, remaining)
                    for (chunk in remaining.chunked(200)) {
                        val placeholders = chunk.joinToString(",") { "?" }
                        val sql = "${schema.baseSelectFromClause}\nWHERE ii.id IN ($placeholders)"
                        c.prepareStatement(sql).use { stmt ->
                            chunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                            stmt.executeQuery().use { rs ->
                                while (rs.next()) {
                                    val summary = rowMapper.mapRowToSummary(rs)
                                    val images = imagesByItem[summary.inventoryItemId] ?: emptyList()
                                    results[summary.inventoryItemId] = deriveValidationView(summary, images)
                                }
                            }
                        }
                    }
                }
            }
        }
        results
    }

    override suspend fun getItemsForSale(): List<WarehouseItemSummary> = withContext(Dispatchers.IO) {
        if (!locator.isOmnixSellingIntegrationEnabled()) return@withContext emptyList()
        val files = resolveDatabaseFiles()
        val allItems = mutableListOf<WarehouseItemSummary>()
        for (file in files) {
            runCatchingNonFatal("SqliteWarehouseGateway", "Load items for sale from ${file.name}", Unit) {
                locator.withConnection(file) { c ->
                    val schema = locator.getSchemaCapabilities(file, c)
                    if (!schema.hasInventoryItemTable || !schema.hasStorefrontTable) return@withConnection
                    val sql = """
                        ${schema.baseSelectFromClause}
                        WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
                        ORDER BY ii.id DESC
                    """.trimIndent()

                    val imagesByItem = imageLoader.loadImagesMapForForSaleItems(c)
                    c.prepareStatement(sql).use { stmt ->
                        stmt.executeQuery().use { rs ->
                            while (rs.next()) {
                                val summary = rowMapper.mapRowToSummary(rs)
                                val images = imagesByItem[summary.inventoryItemId] ?: emptyList()
                                allItems.add(deriveValidationView(summary, images))
                            }
                        }
                    }
                }
            }
        }
        allItems
    }

    override suspend fun reconcileValidationStatuses(allowZeroPrice: Boolean): Int = withContext(Dispatchers.IO) {
        if (!locator.isOmnixSellingIntegrationEnabled()) return@withContext 0
        val files = resolveDatabaseFiles()
        var updatedCount = 0
        for (file in files) {
            runCatchingNonFatal("SqliteWarehouseGateway", "Reconcile validation statuses in ${file.name}", Unit) {
                locator.withConnection(file) { c ->
                    val schema = locator.getSchemaCapabilities(file, c)
                    if (!schema.hasInventoryItemTable || !schema.hasStorefrontTable) return@withConnection
                    val sql = """
                        ${schema.baseSelectFromClause}
                        WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
                    """.trimIndent()
                    val imagesByItem = imageLoader.loadImagesMapForForSaleItems(c)
                    val healedIds = mutableListOf<String>()
                    val invalidatedIds = mutableListOf<String>()
                    val missingImageStorefrontIds = mutableListOf<String>()

                    c.prepareStatement(sql).use { stmt ->
                        stmt.executeQuery().use { rs ->
                            while (rs.next()) {
                                val dbStatus = rs.getString("status") ?: "OWNED"
                                val dbStorefrontStatus = rs.getString("listing_status")
                                val summary = rowMapper.mapRowToSummary(rs)
                                val images = imagesByItem[summary.inventoryItemId] ?: emptyList()
                                val derived = deriveValidationView(summary, images, allowZeroPrice = allowZeroPrice)
                                val derivedStatus = WarehouseItemStatus.fromRaw(derived.status)
                                val currentDbStatus = WarehouseItemStatus.fromRaw(dbStatus)
                                if (derivedStatus == WarehouseItemStatus.FOR_SALE_INVALID && currentDbStatus != WarehouseItemStatus.FOR_SALE_INVALID) {
                                    invalidatedIds.add(summary.inventoryItemId)
                                } else if (derivedStatus == WarehouseItemStatus.FOR_SALE && currentDbStatus != WarehouseItemStatus.FOR_SALE) {
                                    healedIds.add(summary.inventoryItemId)
                                }
                                if (derived.storefrontStatus == BackofficeListingStatus.ERROR.name && dbStorefrontStatus == BackofficeListingStatus.ACTIVE.name) {
                                    missingImageStorefrontIds.add(summary.inventoryItemId)
                                }
                            }
                        }
                    }

                    if (invalidatedIds.isNotEmpty()) {
                        try {
                            c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE_INVALID' WHERE id = ?").use { uStmt ->
                                for (id in invalidatedIds) {
                                    uStmt.setString(1, id)
                                    uStmt.addBatch()
                                }
                                uStmt.executeBatch()
                                updatedCount += invalidatedIds.size
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            BackofficeLogger.warn("SqliteWarehouseGateway", "Failed to mark FOR_SALE_INVALID batch: ${e.message}", e)
                        }
                    }
                    if (missingImageStorefrontIds.isNotEmpty()) {
                        try {
                            c.prepareStatement("UPDATE inventory_item_storefront SET listing_status = 'ERROR', last_error_message = 'Missing Image(s)' WHERE inventory_item_id = ?").use { sStmt ->
                                for (id in missingImageStorefrontIds) {
                                    sStmt.setString(1, id)
                                    sStmt.addBatch()
                                }
                                sStmt.executeBatch()
                                updatedCount += missingImageStorefrontIds.size
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            BackofficeLogger.warn("SqliteWarehouseGateway", "Failed to mark missing-image storefront errors: ${e.message}", e)
                        }
                    }
                    if (healedIds.isNotEmpty()) {
                        try {
                            c.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { uStmt ->
                                for (id in healedIds) {
                                    uStmt.setString(1, id)
                                    uStmt.addBatch()
                                }
                                uStmt.executeBatch()
                                updatedCount += healedIds.size
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            BackofficeLogger.warn("SqliteWarehouseGateway", "Failed to heal FOR_SALE batch: ${e.message}", e)
                        }
                    }
                }
            }
        }
        updatedCount
    }

    private fun healItemValidationStatusIfResolved(
        file: File,
        conn: Connection,
        inventoryItemId: String,
    ) {
        val schema = locator.getSchemaCapabilities(file, conn)
        val sql = "${schema.baseSelectFromClause}\nWHERE ii.id = ?"
        val (dbStatus, rawSummary) = conn.prepareStatement(sql).use { stmt ->
            stmt.setString(1, inventoryItemId)
            stmt.executeQuery().use { rs ->
                if (rs.next()) (rs.getString("status") ?: "OWNED") to rowMapper.mapRowToSummary(rs) else null
            }
        } ?: return
        val images = imageLoader.loadImagesForConn(conn, inventoryItemId)
        val derived = deriveValidationView(rawSummary, images, allowZeroPrice = false)
        if (derived.status == org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE.name &&
            dbStatus != org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus.FOR_SALE.name
        ) {
            try {
                conn.prepareStatement("UPDATE inventory_item SET status = 'FOR_SALE' WHERE id = ?").use { uStmt ->
                    uStmt.setString(1, inventoryItemId)
                    uStmt.executeUpdate()
                }
            } catch (e: Exception) {
                BackofficeLogger.warn("SqliteWarehouseGateway", "Failed to heal status for $inventoryItemId: ${e.message}", e)
            }
        }
    }

    override suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> =
        imageLoader.getImagesForItem(inventoryItemId)

    override suspend fun getImageBytes(hash: String): ByteArray? =
        imageLoader.getImageBytes(hash)

    override suspend fun getImageBytesBatch(hashes: List<String>): Map<String, ByteArray> =
        imageLoader.getImageBytesBatch(hashes)

    override suspend fun markItemSold(
        inventoryItemId: String,
        soldPrice: Double?,
        soldDate: String,
        soldTo: String?,
    ): Boolean = writeOps.markItemSold(inventoryItemId, soldPrice, soldDate, soldTo)

    override suspend fun markItemReserved(inventoryItemId: String): Boolean =
        writeOps.markItemReserved(inventoryItemId)

    override suspend fun markItemActive(inventoryItemId: String): Boolean =
        writeOps.markItemActive(inventoryItemId)

    override suspend fun markItemStatus(inventoryItemId: String, status: String): Boolean =
        writeOps.markItemStatus(inventoryItemId, status)

    override suspend fun markItemsStatusBatch(inventoryItemIds: Collection<String>, status: String): Int =
        writeOps.markItemsStatusBatch(inventoryItemIds, status)

    override suspend fun addProvenanceNote(
        inventoryItemId: String,
        note: String,
        title: String?,
    ): Boolean = writeOps.addProvenanceNote(inventoryItemId, note, title)

    override suspend fun clearSystemNotes(inventoryItemId: String?): Int =
        writeOps.clearSystemNotes(inventoryItemId)

    override suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
    ): Boolean = updateStorefrontTracking(
        inventoryItemId = inventoryItemId,
        storefrontListingId = storefrontListingId,
        sku = sku,
        status = status,
        askingPrice = askingPrice,
        showcaseUrl = showcaseUrl,
        lastErrorMessage = lastErrorMessage,
        targetChannel = null,
    )

    override suspend fun updateStorefrontTracking(
        inventoryItemId: String,
        storefrontListingId: String?,
        sku: String?,
        status: String,
        askingPrice: Double?,
        showcaseUrl: String?,
        lastErrorMessage: String?,
        targetChannel: String?,
    ): Boolean = writeOps.updateStorefrontTracking(
        inventoryItemId = inventoryItemId,
        storefrontListingId = storefrontListingId,
        sku = sku,
        status = status,
        askingPrice = askingPrice,
        showcaseUrl = showcaseUrl,
        lastErrorMessage = lastErrorMessage,
        targetChannel = targetChannel,
    )

    override suspend fun updateStorefrontTrackingBatch(items: List<WarehouseTrackingUpdate>): Int =
        writeOps.updateStorefrontTrackingBatch(items)

    override suspend fun clearAllStorefrontTracking(): Int =
        writeOps.clearAllStorefrontTracking()

    override suspend fun findItemIdByStorefrontOrSku(identifier: String): String? = withContext(Dispatchers.IO) {
        val cleanId = identifier.trim()
        if (cleanId.isEmpty()) return@withContext null
        val files = resolveDatabaseFiles()
        for (file in files) {
            val found = runCatchingNonFatal("SqliteWarehouseGateway", "Lookup item by storefront/SKU '$cleanId' in ${file.name}", null) {
                locator.withConnection(file) { c ->
                    val schema = locator.getSchemaCapabilities(file, c)
                    if (!schema.hasStorefrontTable) return@withConnection null
                    val sql = "SELECT inventory_item_id FROM inventory_item_storefront WHERE storefront_listing_id = ? COLLATE NOCASE OR sku = ? COLLATE NOCASE LIMIT 1"
                    c.prepareStatement(sql).use { stmt ->
                        stmt.setString(1, cleanId)
                        stmt.setString(2, cleanId)
                        val rs = stmt.executeQuery()
                        if (rs.next()) rs.getString("inventory_item_id") else null
                    }
                }
            }
            if (found != null) return@withContext found
        }
        null
    }

    override suspend fun getAvailableCountries(): List<String> = withContext(Dispatchers.IO) {
        val countries = mutableSetOf("Various")
        val files = resolveDatabaseFiles()
        for (file in files) {
            locator.withConnection(file) { c ->
                val schema = locator.getSchemaCapabilities(file, c)
                if (!schema.hasCountryTable) return@withConnection
                val hasDisplayName = schema.hasCountryDisplayName
                val sql = if (hasDisplayName) {
                    "SELECT name, display_name FROM country"
                } else {
                    "SELECT name FROM country"
                }
                runCatchingNonFatal("SqliteWarehouseGateway", "Load available countries from ${file.name}", Unit) {
                    c.prepareStatement(sql).use { stmt ->
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val name = rs.getString("name")?.trim()
                            val displayName = if (hasDisplayName) rs.getString("display_name")?.trim() else null
                            val candidate = displayName?.takeIf { it.isNotBlank() } ?: name
                            if (!candidate.isNullOrBlank() &&
                                !candidate.equals("Unknown Country", ignoreCase = true) &&
                                !candidate.equals("Unknown", ignoreCase = true)
                            ) {
                                countries.add(candidate)
                            }
                        }
                    }
                }
            }
        }
        countries.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    override suspend fun applyValidationFixes(fix: WarehouseValidationFix): Boolean =
        writeOps.applyValidationFixes(fix)

    override suspend fun getOmnixDesktopApiPort(): Int? = withContext(Dispatchers.IO) {
        locator.readOmnixDesktopApiPort()
    }
}
