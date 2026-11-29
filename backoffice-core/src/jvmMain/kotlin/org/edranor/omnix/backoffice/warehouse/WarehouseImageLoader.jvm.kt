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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.edranor.omnix.backoffice.util.BackofficeLogger
import java.io.File
import java.nio.file.Files
import java.sql.Connection
import java.sql.ResultSet

internal fun isValidImageMagic(bytes: ByteArray): Boolean {
    if (bytes.size < 4) return false
    // JPEG: FF D8 FF
    if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) return true
    // PNG: 89 50 4E 47 0D 0A 1A 0A
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() &&
        bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() &&
        bytes[7] == 0x0A.toByte()
    ) {
        return true
    }
    // GIF: GIF87a / GIF89a
    if (bytes.size >= 6 &&
        bytes[0] == 0x47.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x38.toByte() &&
        (bytes[4] == 0x37.toByte() || bytes[4] == 0x39.toByte()) &&
        bytes[5] == 0x61.toByte()
    ) {
        return true
    }
    // WebP: RIFF....WEBP
    if (bytes.size >= 12 &&
        bytes[0] == 0x52.toByte() &&
        bytes[1] == 0x49.toByte() &&
        bytes[2] == 0x46.toByte() &&
        bytes[3] == 0x46.toByte() &&
        bytes[8] == 0x57.toByte() &&
        bytes[9] == 0x45.toByte() &&
        bytes[10] == 0x42.toByte() &&
        bytes[11] == 0x50.toByte()
    ) {
        return true
    }
    return false
}

internal fun readConfinedImageFile(dbFile: File, rawPath: String?): ByteArray? {
    if (rawPath.isNullOrBlank()) return null
    return try {
        val allowedRoot = dbFile.canonicalFile.parentFile ?: return null
        val rootPrefix = allowedRoot.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val candidate = File(rawPath).let { if (it.isAbsolute) it else File(allowedRoot, rawPath) }
        if (Files.isSymbolicLink(candidate.toPath())) return null
        val canonicalCandidate = candidate.canonicalFile
        if (!canonicalCandidate.path.startsWith(rootPrefix)) return null
        if (!canonicalCandidate.exists() || !canonicalCandidate.isFile || !canonicalCandidate.canRead()) return null
        val size = canonicalCandidate.length()
        if (size <= 0L || size > 25L * 1024L * 1024L) return null
        canonicalCandidate.readBytes().takeIf { isValidImageMagic(it) }
    } catch (e: Exception) {
        org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
            "WarehouseImageLoader",
            "Failed to read confined image file '$rawPath': ${e.message ?: e::class.simpleName}",
            e,
        )
        null
    }
}

internal class WarehouseImageLoader(
    private val locator: WarehouseDatabaseLocator,
) {
    fun loadImagesMapForForSaleItems(conn: Connection): Map<String, List<WarehouseImageInfo>> {
        val map = mutableMapOf<String, MutableList<WarehouseImageInfo>>()
        val sqlWithFilename = """
            SELECT 
                iii.inventory_item_id,
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order,
                iii.original_filename
            FROM inventory_item_image iii
            INNER JOIN inventory_item ii ON iii.inventory_item_id = ii.id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        val sqlWithoutFilename = """
            SELECT 
                iii.inventory_item_id,
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order
            FROM inventory_item_image iii
            INNER JOIN inventory_item ii ON iii.inventory_item_id = ii.id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        runImageQueryWithFallback(
            label = "loadForSaleImageMap",
            primary = {
                conn.prepareStatement(sqlWithFilename).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val itemId = rs.getString("inventory_item_id")
                        val isPrim = rs.getInt("is_primary") == 1
                        map.getOrPut(itemId) { mutableListOf() }.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = rs.getString("original_filename"),
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            ),
                        )
                    }
                }
            },
            fallback = {
                conn.prepareStatement(sqlWithoutFilename).use { stmt ->
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val itemId = rs.getString("inventory_item_id")
                        val isPrim = rs.getInt("is_primary") == 1
                        map.getOrPut(itemId) { mutableListOf() }.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = null,
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            ),
                        )
                    }
                }
            },
        )
        // Fall back to reference_item_image for any for-sale items that didn't have inventory images
        val refSqlWithFilename = """
            SELECT 
                ii.id AS inventory_item_id,
                rii.image_hash,
                rii.caption,
                rii.is_primary,
                rii.sort_order,
                rii.original_filename
            FROM reference_item_image rii
            INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY rii.is_primary DESC, rii.sort_order ASC
        """.trimIndent()

        val refSqlWithoutFilename = """
            SELECT 
                ii.id AS inventory_item_id,
                rii.image_hash,
                rii.caption,
                rii.is_primary,
                rii.sort_order
            FROM reference_item_image rii
            INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
            LEFT JOIN inventory_item_storefront s ON ii.id = s.inventory_item_id
            WHERE ii.status IN ('FOR_SALE', 'FOR_SALE_INVALID', 'FOR_SALE_VALIDATION') OR s.listing_status IN ('ACTIVE', 'RESERVED')
            ORDER BY rii.is_primary DESC, rii.sort_order ASC
        """.trimIndent()

        val itemsWithInventoryImages = map.keys.toSet()
        runImageQueryWithFallback(
            label = "loadForSaleImageMap(ref)",
            primary = {
                conn.prepareStatement(refSqlWithFilename).use { stmt ->
                    collectReferenceFallbackImages(
                        rs = stmt.executeQuery(),
                        itemsWithInventoryImages = itemsWithInventoryImages,
                        map = map,
                        includeFilename = true,
                    )
                }
            },
            fallback = {
                conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                    collectReferenceFallbackImages(
                        rs = stmt.executeQuery(),
                        itemsWithInventoryImages = itemsWithInventoryImages,
                        map = map,
                        includeFilename = false,
                    )
                }
            },
        )

        return map
    }

    private fun collectReferenceFallbackImages(
        rs: ResultSet,
        itemsWithInventoryImages: Set<String>,
        map: MutableMap<String, MutableList<WarehouseImageInfo>>,
        includeFilename: Boolean,
    ) {
        while (rs.next()) {
            val itemId = rs.getString("inventory_item_id")
            if (itemId !in itemsWithInventoryImages) {
                val hash = rs.getString("image_hash")
                val isPrim = rs.getInt("is_primary") == 1
                val itemImages = map.getOrPut(itemId) { mutableListOf() }
                if (itemImages.none { it.hash == hash }) {
                    itemImages.add(
                        WarehouseImageInfo(
                            hash = hash,
                            caption = rs.getString("caption"),
                            filePath = if (includeFilename) rs.getString("original_filename") else null,
                            isPrimary = isPrim,
                            role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                        ),
                    )
                }
            }
        }
    }

    fun loadImagesMapForItemIds(
        conn: Connection,
        inventoryItemIds: Collection<String>,
    ): Map<String, List<WarehouseImageInfo>> {
        val distinctIds = inventoryItemIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinctIds.isEmpty()) return emptyMap()
        val map = mutableMapOf<String, MutableList<WarehouseImageInfo>>()

        for (chunk in distinctIds.chunked(200)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val sqlWithFilename = """
                SELECT
                    iii.inventory_item_id,
                    iii.image_hash,
                    iii.caption,
                    iii.is_primary,
                    iii.sort_order,
                    iii.original_filename
                FROM inventory_item_image iii
                WHERE iii.inventory_item_id IN ($placeholders)
                ORDER BY iii.is_primary DESC, iii.sort_order ASC
            """.trimIndent()
            val sqlWithoutFilename = """
                SELECT
                    iii.inventory_item_id,
                    iii.image_hash,
                    iii.caption,
                    iii.is_primary,
                    iii.sort_order
                FROM inventory_item_image iii
                WHERE iii.inventory_item_id IN ($placeholders)
                ORDER BY iii.is_primary DESC, iii.sort_order ASC
            """.trimIndent()

            runImageQueryWithFallback(
                label = "loadImagesByItemIds(chunk=${chunk.size})",
                primary = {
                    conn.prepareStatement(sqlWithFilename).use { stmt ->
                        chunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                        stmt.executeQuery().use { rs ->
                            while (rs.next()) {
                                val itemId = rs.getString("inventory_item_id")
                                val isPrim = rs.getInt("is_primary") == 1
                                map.getOrPut(itemId) { mutableListOf() }.add(
                                    WarehouseImageInfo(
                                        hash = rs.getString("image_hash"),
                                        caption = rs.getString("caption"),
                                        filePath = rs.getString("original_filename"),
                                        isPrimary = isPrim,
                                        role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                                    ),
                                )
                            }
                        }
                    }
                },
                fallback = {
                    conn.prepareStatement(sqlWithoutFilename).use { stmt ->
                        chunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                        stmt.executeQuery().use { rs ->
                            while (rs.next()) {
                                val itemId = rs.getString("inventory_item_id")
                                val isPrim = rs.getInt("is_primary") == 1
                                map.getOrPut(itemId) { mutableListOf() }.add(
                                    WarehouseImageInfo(
                                        hash = rs.getString("image_hash"),
                                        caption = rs.getString("caption"),
                                        filePath = null,
                                        isPrimary = isPrim,
                                        role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                                    ),
                                )
                            }
                        }
                    }
                },
            )

            val missingInChunk = chunk.filterNot { map.containsKey(it) }
            if (missingInChunk.isNotEmpty()) {
                val refPlaceholders = missingInChunk.joinToString(",") { "?" }
                val refSqlWithFilename = """
                    SELECT
                        ii.id AS inventory_item_id,
                        rii.image_hash,
                        rii.caption,
                        rii.is_primary,
                        rii.sort_order,
                        rii.original_filename
                    FROM reference_item_image rii
                    INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                    WHERE ii.id IN ($refPlaceholders)
                    ORDER BY rii.is_primary DESC, rii.sort_order ASC
                """.trimIndent()
                val refSqlWithoutFilename = """
                    SELECT
                        ii.id AS inventory_item_id,
                        rii.image_hash,
                        rii.caption,
                        rii.is_primary,
                        rii.sort_order
                    FROM reference_item_image rii
                    INNER JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                    WHERE ii.id IN ($refPlaceholders)
                    ORDER BY rii.is_primary DESC, rii.sort_order ASC
                """.trimIndent()
                val itemsWithInventoryImages = map.keys.toSet()
                runImageQueryWithFallback(
                    label = "loadImagesByItemIds(ref,chunk=${missingInChunk.size})",
                    primary = {
                        conn.prepareStatement(refSqlWithFilename).use { stmt ->
                            missingInChunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                            stmt.executeQuery().use { rs ->
                                collectReferenceFallbackImages(
                                    rs = rs,
                                    itemsWithInventoryImages = itemsWithInventoryImages,
                                    map = map,
                                    includeFilename = true,
                                )
                            }
                        }
                    },
                    fallback = {
                        conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                            missingInChunk.forEachIndexed { idx, id -> stmt.setString(idx + 1, id) }
                            stmt.executeQuery().use { rs ->
                                collectReferenceFallbackImages(
                                    rs = rs,
                                    itemsWithInventoryImages = itemsWithInventoryImages,
                                    map = map,
                                    includeFilename = false,
                                )
                            }
                        }
                    },
                )
            }
        }
        return map
    }

    suspend fun getImagesForItem(inventoryItemId: String): List<WarehouseImageInfo> = withContext(Dispatchers.IO) {
        val files = locator.resolveDatabaseFiles()
        for (file in files) {
            val list = locator.withConnection(file) { c -> loadImagesForConn(c, inventoryItemId) } ?: continue
            if (list.isNotEmpty()) return@withContext list
        }
        emptyList()
    }

    fun loadImagesForConn(conn: Connection, inventoryItemId: String): List<WarehouseImageInfo> {
        val list = mutableListOf<WarehouseImageInfo>()
        val sqlWithFilename = """
            SELECT 
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order,
                iii.original_filename
            FROM inventory_item_image iii
            WHERE iii.inventory_item_id = ?
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        val sqlWithoutFilename = """
            SELECT 
                iii.image_hash,
                iii.caption,
                iii.is_primary,
                iii.sort_order
            FROM inventory_item_image iii
            WHERE iii.inventory_item_id = ?
            ORDER BY iii.is_primary DESC, iii.sort_order ASC
        """.trimIndent()

        runImageQueryWithFallback(
            label = "loadImagesForConn($inventoryItemId)",
            primary = {
                conn.prepareStatement(sqlWithFilename).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val isPrim = rs.getInt("is_primary") == 1
                        list.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = rs.getString("original_filename"),
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            ),
                        )
                    }
                }
            },
            fallback = {
                conn.prepareStatement(sqlWithoutFilename).use { stmt ->
                    stmt.setString(1, inventoryItemId)
                    val rs = stmt.executeQuery()
                    while (rs.next()) {
                        val isPrim = rs.getInt("is_primary") == 1
                        list.add(
                            WarehouseImageInfo(
                                hash = rs.getString("image_hash"),
                                caption = rs.getString("caption"),
                                filePath = null,
                                isPrimary = isPrim,
                                role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                            ),
                        )
                    }
                }
            },
        )
        if (list.isEmpty()) {
            val refSqlWithFilename = """
                SELECT 
                    rii.image_hash,
                    rii.caption,
                    rii.is_primary,
                    rii.sort_order,
                    rii.original_filename
                FROM reference_item_image rii
                JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                WHERE ii.id = ?
                ORDER BY rii.is_primary DESC, rii.sort_order ASC
            """.trimIndent()

            val refSqlWithoutFilename = """
                SELECT 
                    rii.image_hash,
                    rii.caption,
                    rii.is_primary,
                    rii.sort_order
                FROM reference_item_image rii
                JOIN inventory_item ii ON rii.reference_item_id = ii.reference_item_id
                WHERE ii.id = ?
                ORDER BY rii.is_primary DESC, rii.sort_order ASC
            """.trimIndent()

            runImageQueryWithFallback(
                label = "loadImagesForConn(ref,$inventoryItemId)",
                primary = {
                    conn.prepareStatement(refSqlWithFilename).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val isPrim = rs.getInt("is_primary") == 1
                            list.add(
                                WarehouseImageInfo(
                                    hash = rs.getString("image_hash"),
                                    caption = rs.getString("caption"),
                                    filePath = rs.getString("original_filename"),
                                    isPrimary = isPrim,
                                    role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                                ),
                            )
                        }
                    }
                },
                fallback = {
                    conn.prepareStatement(refSqlWithoutFilename).use { stmt ->
                        stmt.setString(1, inventoryItemId)
                        val rs = stmt.executeQuery()
                        while (rs.next()) {
                            val isPrim = rs.getInt("is_primary") == 1
                            list.add(
                                WarehouseImageInfo(
                                    hash = rs.getString("image_hash"),
                                    caption = rs.getString("caption"),
                                    filePath = null,
                                    isPrimary = isPrim,
                                    role = if (isPrim) "PRIMARY" else "ADDITIONAL",
                                ),
                            )
                        }
                    }
                },
            )
        }
        return list
    }

    suspend fun getImageBytes(hash: String): ByteArray? = withContext(Dispatchers.IO) {
        val files = locator.resolveDatabaseFiles()
        for (file in files) {
            val bytes = locator.withConnection(file) { c ->
                var found: ByteArray? = null
                runImageQueryWithFallback(
                    label = "getImageBytes($hash)",
                    primary = {
                        c.prepareStatement("SELECT image_data FROM images WHERE hash = ?").use { stmt ->
                            stmt.setString(1, hash)
                            val rs = stmt.executeQuery()
                            if (rs.next()) {
                                val blob = rs.getBytes("image_data")
                                if (blob != null && blob.isNotEmpty()) {
                                    found = blob
                                }
                            }
                        }
                    },
                    fallback = {
                        c.prepareStatement("SELECT path, data FROM images WHERE hash = ?").use { stmt ->
                            stmt.setString(1, hash)
                            val rs = stmt.executeQuery()
                            if (rs.next()) {
                                val path = rs.getString("path")
                                found = readConfinedImageFile(file, path)
                                if (found == null) {
                                    val blob = rs.getBytes("data")
                                    if (blob != null && blob.isNotEmpty()) {
                                        found = blob
                                    }
                                }
                            }
                        }
                    },
                )
                found
            }
            if (bytes != null) return@withContext bytes
        }
        null
    }

    suspend fun getImageBytesBatch(hashes: List<String>): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val uniqueHashes = hashes.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (uniqueHashes.isEmpty()) return@withContext emptyMap()
        val result = mutableMapOf<String, ByteArray>()
        val files = locator.resolveDatabaseFiles()
        for (file in files) {
            val remaining = uniqueHashes.filterNot { result.containsKey(it) }
            if (remaining.isEmpty()) break
            locator.withConnection(file) { c ->
                for (chunk in remaining.chunked(50)) {
                    val placeholders = chunk.joinToString(",") { "?" }
                    runImageQueryWithFallback(
                        label = "getImageBytesBatch(chunk=${chunk.size})",
                        primary = {
                            c.prepareStatement("SELECT hash, image_data FROM images WHERE hash IN ($placeholders)").use { stmt ->
                                chunk.forEachIndexed { idx, h -> stmt.setString(idx + 1, h) }
                                val rs = stmt.executeQuery()
                                while (rs.next()) {
                                    val h = rs.getString("hash") ?: continue
                                    val blob = rs.getBytes("image_data")
                                    if (blob != null && blob.isNotEmpty()) {
                                        result[h] = blob
                                    }
                                }
                            }
                        },
                        fallback = {
                            c.prepareStatement("SELECT hash, path, data FROM images WHERE hash IN ($placeholders)").use { stmt ->
                                chunk.forEachIndexed { idx, h -> stmt.setString(idx + 1, h) }
                                val rs = stmt.executeQuery()
                                while (rs.next()) {
                                    val h = rs.getString("hash") ?: continue
                                    val path = rs.getString("path")
                                    var found = readConfinedImageFile(file, path)
                                    if (found == null) {
                                        val blob = rs.getBytes("data")
                                        if (blob != null && blob.isNotEmpty()) {
                                            found = blob
                                        }
                                    }
                                    if (found != null) {
                                        result[h] = found
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
        result
    }
}

private inline fun runImageQueryWithFallback(
    label: String,
    primary: () -> Unit,
    fallback: () -> Unit,
) {
    try {
        primary()
    } catch (e: CancellationException) {
        throw e
    } catch (primaryErr: Exception) {
        try {
            fallback()
        } catch (e: CancellationException) {
            throw e
        } catch (fallbackErr: Exception) {
            BackofficeLogger.warn(
                "WarehouseImageLoader",
                "$label failed (primary=${primaryErr.message}, fallback=${fallbackErr.message})",
                fallbackErr,
            )
        }
    }
}
