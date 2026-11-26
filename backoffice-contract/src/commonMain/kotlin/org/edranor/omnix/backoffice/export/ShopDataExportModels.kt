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

package org.edranor.omnix.backoffice.export

import kotlinx.serialization.Serializable

@Serializable
data class ShopExportOptions(
    val outputDirectory: String,
    val includeImages: Boolean = false,
    val createZipArchive: Boolean = false,
)

@Serializable
data class ShopExportResult(
    val outputPath: String,
    val productCount: Int,
    val customerCount: Int,
    val orderCount: Int,
    val pageCount: Int,
    val imageCount: Int,
    val filesWritten: List<String>,
)

data class ShopExportBytesResult(
    val fileName: String,
    val zipBytes: ByteArray,
    val productCount: Int,
    val customerCount: Int,
    val orderCount: Int,
    val pageCount: Int,
    val imageCount: Int,
    val filesWritten: List<String>,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShopExportBytesResult) return false
        return fileName == other.fileName &&
            zipBytes.contentEquals(other.zipBytes) &&
            productCount == other.productCount &&
            customerCount == other.customerCount &&
            orderCount == other.orderCount &&
            pageCount == other.pageCount &&
            imageCount == other.imageCount &&
            filesWritten == other.filesWritten
    }

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + zipBytes.contentHashCode()
        result = 31 * result + productCount
        result = 31 * result + customerCount
        result = 31 * result + orderCount
        result = 31 * result + pageCount
        result = 31 * result + imageCount
        result = 31 * result + filesWritten.hashCode()
        return result
    }
}
