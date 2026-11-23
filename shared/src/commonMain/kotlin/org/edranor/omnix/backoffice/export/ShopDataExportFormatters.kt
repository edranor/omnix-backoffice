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

import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.OcfItem
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import org.edranor.omnix.backoffice.util.CurrencyFormatter

/**
 * Formats CSV spreadsheets, Markdown CMS pages, sanitized attribute maps, and exported image
 * files for [ShopDataExporter].
 */
internal object ShopDataExportFormatters {

    fun writeMarkdownPages(
        bundleDir: String,
        config: StorefrontConfigPayload?,
        writtenFiles: MutableList<String>,
    ): Int {
        if (config == null) return 0
        val contactBody = buildString {
            val body = config.contactPage.bodyMarkdown.trim()
            if (body.isNotEmpty()) append(body)
            config.contactPage.publicEmail?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (isNotEmpty()) append("\n\n")
                append("Email: ").append(it)
            }
            config.contactPage.locationSummary?.trim()?.takeIf { it.isNotEmpty() }?.let {
                if (isNotEmpty()) append("\n\n")
                append("Location: ").append(it)
            }
        }
        val candidates = listOf(
            "about.md" to formatMarkdownPage(config.aboutPage.headline, config.aboutPage.bodyMarkdown),
            "contact.md" to formatMarkdownPage(config.contactPage.headline, contactBody),
            "terms.md" to formatMarkdownPage(config.termsPage.headline, config.termsPage.termsMarkdown),
            "shipping-returns.md" to formatMarkdownPage(
                "Shipping & Returns",
                config.termsPage.shippingAndReturnsMarkdown,
            ),
        ).filter { (_, content) -> content.isNotBlank() }

        if (candidates.isEmpty()) return 0
        val pagesDir = PlatformFiles.resolveChild(bundleDir, "pages")
        PlatformFiles.mkdirs(pagesDir)
        for ((name, content) in candidates) {
            PlatformFiles.writeText(PlatformFiles.resolveChild(pagesDir, name), content)
            writtenFiles.add("pages/$name")
        }
        return candidates.size
    }

    private fun formatMarkdownPage(headline: String, body: String): String {
        val cleanBody = body.trim()
        val cleanHeadline = headline.trim()
        if (cleanBody.isBlank()) return ""
        return if (cleanHeadline.isNotBlank() && !cleanBody.startsWith("#")) {
            "# $cleanHeadline\n\n$cleanBody\n"
        } else {
            "$cleanBody\n"
        }
    }

    fun buildProductsCsv(
        items: List<OcfItem>,
        exportedImageRelByHash: Map<String, String>,
    ): String {
        val headers = listOf(
            "Handle",
            "Title",
            "Body (HTML)",
            "Vendor",
            "Product Category",
            "Type",
            "Tags",
            "Published",
            "Option1 Name",
            "Option1 Value",
            "Variant SKU",
            "Variant Inventory Qty",
            "Variant Price",
            "Currency",
            "Status",
            "Condition",
            "Image Src",
        )
        val rows = items.map { item ->
            val sku = item.sku.orEmpty()
            val handle = (sku.ifBlank { item.id ?: item.title })
                .lowercase()
                .replace(Regex("[^a-z0-9-]+"), "-")
                .trim('-')
            val imgSrc = item.image_hashes.firstOrNull()?.let { exportedImageRelByHash[it] }
                ?: item.images.firstOrNull().orEmpty()
            val tags = listOfNotNull(item.country, item.year?.content, item.condition_grade)
                .filter { it.isNotBlank() }
                .joinToString(", ")
            val published = item.status.equals(BackofficeListingStatus.ACTIVE.name, ignoreCase = true) ||
                item.status.equals(WarehouseItemStatus.FOR_SALE.name, ignoreCase = true)
            val shopifyStatus = when (item.status.uppercase()) {
                BackofficeListingStatus.ACTIVE.name, WarehouseItemStatus.FOR_SALE.name -> "active"
                BackofficeListingStatus.SOLD.name, BackofficeListingStatus.ENDED.name -> "archived"
                else -> "draft"
            }
            listOf(
                handle,
                item.title,
                item.description.orEmpty(),
                "Omnix BackOffice",
                item.category.orEmpty(),
                item.country.orEmpty(),
                tags,
                published.toString(),
                "Title",
                "Default Title",
                sku,
                if (shopifyStatus == "active") item.quantity.toString() else "0",
                item.price?.let { CurrencyFormatter.formatDecimal(it) }.orEmpty(),
                item.currency,
                shopifyStatus,
                item.condition.orEmpty(),
                imgSrc,
            )
        }
        return encodeCsv(headers, rows)
    }

    fun buildCustomersCsv(customers: List<StorefrontCustomerDto>): String {
        val headers = listOf(
            "First Name",
            "Last Name",
            "Email",
            "Accepts Email Marketing",
            "Default Address Company",
            "Default Address Address1",
            "Default Address Address2",
            "Default Address City",
            "Default Address Province Code",
            "Default Address Country Code",
            "Default Address Zip",
            "Default Address Phone",
            "Phone",
            "Note",
            "Tags",
            "Total Spent",
            "Total Orders",
        )
        val rows = customers.map { cust ->
            val parts = cust.name.trim().split(Regex("\\s+"), limit = 2)
            val firstName = parts.getOrElse(0) { "" }
            val lastName = parts.getOrElse(1) { "" }
            val defaultAddr = cust.addresses.firstOrNull { it.isDefault } ?: cust.addresses.firstOrNull()
            val tags = buildList {
                if (cust.invoiceApproved) add("invoice-approved")
                if (cust.status.equals("LEGACY_UNCLAIMED", ignoreCase = true)) add("legacy-imported")
            }.joinToString(", ")

            listOf(
                firstName,
                lastName,
                cust.email,
                "no",
                "",
                defaultAddr?.line1.orEmpty(),
                defaultAddr?.line2.orEmpty(),
                defaultAddr?.city.orEmpty(),
                defaultAddr?.county.orEmpty(),
                defaultAddr?.countryCode.orEmpty(),
                defaultAddr?.postcode.orEmpty(),
                cust.phone.orEmpty(),
                cust.phone.orEmpty(),
                cust.notes.orEmpty(),
                tags,
                CurrencyFormatter.formatDecimal(cust.totalSpent),
                cust.orderCount.toString(),
            )
        }
        return encodeCsv(headers, rows)
    }

    fun buildOrdersCsv(orders: List<StorefrontOrderDto>): String {
        val headers = listOf(
            "Order Number",
            "Created At",
            "Status",
            "Payment Method",
            "Customer Email",
            "Customer Name",
            "Currency",
            "Subtotal",
            "Shipping",
            "Tax",
            "Total",
            "Lineitem SKU",
            "Lineitem Name",
            "Lineitem Quantity",
            "Lineitem Price",
            "Tracking Number",
            "Shipping Address",
        )
        val rows = mutableListOf<List<String>>()
        for (ord in orders) {
            val shippingSummary = ord.shippingAddressJson.takeIf { it != "{}" }.orEmpty()
            val lines = if (ord.items.isNotEmpty()) {
                ord.items
            } else {
                listOf(
                    StorefrontOrderItemDto(
                        id = "${ord.id}_summary",
                        orderId = ord.id,
                        inventoryItemId = "",
                        sku = null,
                        title = "Order ${ord.orderNumber}",
                        price = ord.totalAmount,
                        currency = ord.currency,
                    ),
                )
            }
            for ((idx, item) in lines.withIndex()) {
                rows.add(
                    listOf(
                        ord.orderNumber,
                        ord.createdAt,
                        ord.status,
                        ord.paymentMethod,
                        ord.customerEmail,
                        ord.customerName,
                        ord.currency,
                        if (idx == 0) CurrencyFormatter.formatDecimal(ord.subtotalAmount) else "",
                        if (idx == 0) CurrencyFormatter.formatDecimal(ord.shippingAmount) else "",
                        if (idx == 0) CurrencyFormatter.formatDecimal(ord.taxAmount) else "",
                        if (idx == 0) CurrencyFormatter.formatDecimal(ord.totalAmount) else "",
                        item.sku.orEmpty(),
                        item.title,
                        "1",
                        CurrencyFormatter.formatDecimal(item.price),
                        if (idx == 0) ord.trackingNumber.orEmpty() else "",
                        if (idx == 0) shippingSummary else "",
                    ),
                )
            }
        }
        return encodeCsv(headers, rows)
    }

    private fun encodeCsv(headers: List<String>, rows: List<List<String>>): String {
        val sb = StringBuilder()
        sb.appendLine(headers.joinToString(",") { csvCell(it) })
        for (row in rows) {
            sb.appendLine(row.joinToString(",") { csvCell(it) })
        }
        return sb.toString()
    }

    private fun csvCell(raw: String): String {
        val safe = if (
            raw.isNotEmpty() &&
            raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') &&
            raw.trim().toDoubleOrNull() == null
        ) {
            "'$raw"
        } else {
            raw
        }
        val needsQuotes = safe.contains(',') || safe.contains('"') || safe.contains('\n') || safe.contains('\r')
        if (!needsQuotes) return safe
        return "\"${safe.replace("\"", "\"\"")}\""
    }

    fun sanitizeExportAttributes(attrs: Map<String, String>): Map<String, String> {
        val blocked = setOf(
            "purchaseprice",
            "purchase_price",
            "purchase price",
            "cost",
            "cost_price",
            "acquired_from",
            "storage_location",
            "buyer",
            "buyer_email",
            "sold_to",
            "email",
            "password_hash",
            "token",
            "api_key",
            "secret",
        )
        return attrs.filterKeys { key ->
            val k = key.trim().lowercase()
            k !in blocked && !k.contains("secret") && !k.contains("password") && !k.contains("token")
        }
    }

    fun writeImageFile(bundleDir: String, hash: String, bytes: ByteArray): String {
        val imagesDir = PlatformFiles.resolveChild(bundleDir, "images")
        PlatformFiles.mkdirs(imagesDir)
        val ext = detectImageExtension(bytes)
        val safeHash = hash.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val fileName = "$safeHash.$ext"
        PlatformFiles.writeBytes(PlatformFiles.resolveChild(imagesDir, fileName), bytes)
        return "images/$fileName"
    }

    private fun detectImageExtension(bytes: ByteArray): String {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "png"
        }
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte()
        ) {
            return "webp"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()
        ) {
            return "gif"
        }
        return "jpg"
    }
}
