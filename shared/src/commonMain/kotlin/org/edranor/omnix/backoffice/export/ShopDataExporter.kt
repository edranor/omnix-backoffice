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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.domain.ListingItemDetails
import org.edranor.omnix.backoffice.storefront.domain.ListingPayload
import org.edranor.omnix.backoffice.storefront.domain.OcfAboutPage
import org.edranor.omnix.backoffice.storefront.domain.OcfContactPage
import org.edranor.omnix.backoffice.storefront.domain.OcfCustomer
import org.edranor.omnix.backoffice.storefront.domain.OcfCustomerAddress
import org.edranor.omnix.backoffice.storefront.domain.OcfDocument
import org.edranor.omnix.backoffice.storefront.domain.OcfItem
import org.edranor.omnix.backoffice.storefront.domain.OcfOrder
import org.edranor.omnix.backoffice.storefront.domain.OcfOrderItem
import org.edranor.omnix.backoffice.storefront.domain.OcfPages
import org.edranor.omnix.backoffice.storefront.domain.OcfTermsPage
import org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath
import org.edranor.omnix.backoffice.storefront.domain.StorefrontConfigPayload
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontPayloadBuilder
import org.edranor.omnix.backoffice.storefront.domain.StorefrontRemoteListing
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ShopExportOptions(
    val outputDirectory: String,
    val includeImages: Boolean = false,
    val createZipArchive: Boolean = false,
)

data class ShopExportResult(
    val outputPath: String,
    val productCount: Int,
    val customerCount: Int,
    val orderCount: Int,
    val pageCount: Int,
    val imageCount: Int,
    val filesWritten: List<String>,
)

/**
 * Exports merchant shop data (catalog listings, customers, orders, public CMS pages,
 * and optional media) into vendor-neutral Open Formats:
 * - Omnix Common Format (`ocf_shop_export.json`, `format = "omnix_common_v1"`)
 * - Shopify/spreadsheet-ready CSVs (`products.csv`, `customers.csv`, `orders.csv`)
 * - Markdown pages in the `pages/` directory (`about.md`, `contact.md`, `terms.md`, `shipping-returns.md`)
 *
 * Explicitly excludes private secrets (`passwordHash`, API tokens, Stripe/PayPal/SMTP
 * credentials, and cost/acquisition fields such as `purchasePrice`).
 */
class ShopDataExporter(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
) {
    private val decodeJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private val exportJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun export(options: ShopExportOptions): ShopExportResult {
        val rawBaseDir = expandUserHomePath(options.outputDirectory)
        require(rawBaseDir.isNotBlank()) { "Please choose a valid export folder." }
        val baseDir = File(rawBaseDir)
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        require(baseDir.exists() && baseDir.isDirectory) {
            "Export destination is not a writable folder: ${baseDir.absolutePath}"
        }

        val now = Instant.now()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC).format(now)
        val bundleName = "omnix_shop_export_$stamp"
        val bundleDir = File(baseDir, bundleName)
        bundleDir.mkdirs()

        val whAvailable = try {
            warehouseGateway.isAvailable()
        } catch (_: Exception) {
            false
        }

        val config = repository.getStorefrontConfigSnapshot()
        val listings = repository.getAllListings()
        val customers = repository.getAllStorefrontCustomers()
        val orders = loadUnifiedOrders()

        // 1. Optional image extraction (item images + CMS images)
        val exportedImageRelByHash = mutableMapOf<String, String>()
        val hashToItemDetails = mutableMapOf<String, Pair<ListingItemDetails?, Double?>>()

        for (listing in listings) {
            val detailsAndPrice = resolveItemDetails(listing, whAvailable)
            hashToItemDetails[listing.inventory_item_id] = detailsAndPrice
            if (options.includeImages) {
                val hashes = detailsAndPrice.first?.imageHashes?.map { it.hash }.orEmpty()
                for (hash in hashes) {
                    if (hash.isNotBlank() && hash !in exportedImageRelByHash) {
                        val bytes = try {
                            if (whAvailable) warehouseGateway.getImageBytes(hash) else null
                        } catch (_: Exception) {
                            null
                        } ?: repository.getCmsAssetBytes(hash)
                        if (bytes != null && bytes.isNotEmpty()) {
                            exportedImageRelByHash[hash] = writeImageFile(bundleDir, hash, bytes)
                        }
                    }
                }
            }
        }

        if (options.includeImages && config != null) {
            listOfNotNull(config.branding.logoImageHash, config.branding.heroBannerImageHash)
                .filter { it.isNotBlank() && it !in exportedImageRelByHash }
                .forEach { hash ->
                    val bytes = repository.getCmsAssetBytes(hash)
                    if (bytes != null && bytes.isNotEmpty()) {
                        exportedImageRelByHash[hash] = writeImageFile(bundleDir, hash, bytes)
                    }
                }
        }

        // 2. Map Products -> OCF items
        val ocfItems = listings.map { listing ->
            val (details, resolvedPrice) = hashToItemDetails[listing.inventory_item_id] ?: (null to null)
            val hashes = details?.imageHashes?.map { it.hash }?.filter { it.isNotBlank() }.orEmpty()
            val primaryHash = hashes.firstOrNull()
            val imageRefs = if (options.includeImages) {
                hashes.mapNotNull { exportedImageRelByHash[it] }
            } else {
                emptyList()
            }
            val safeAttributes = sanitizeExportAttributes(details?.attributes.orEmpty())
            val askingPrice = listing.asking_price ?: resolvedPrice
            val title = details?.title?.takeIf { it.isNotBlank() }
                ?: listing.listing_title_override?.takeIf { it.isNotBlank() }
                ?: listing.sku.ifBlank { "Untitled Item" }

            OcfItem(
                id = listing.storefront_listing_id ?: listing.inventory_item_id,
                inventoryItemId = listing.inventory_item_id,
                sku = listing.sku,
                title = title,
                category = details?.categoryCode,
                country = details?.countryName ?: details?.countryCode,
                face_value = details?.faceValue,
                year = details?.issueYear?.let { JsonPrimitive(it) },
                condition = details?.conditionName ?: details?.conditionCode,
                condition_grade = details?.conditionCode ?: details?.conditionName,
                description = details?.sellerNotes ?: listing.seller_notes,
                status = listing.listing_status,
                price = askingPrice,
                sell_price = askingPrice,
                currency = listing.currency.ifBlank { "GBP" },
                quantity = 1,
                images = imageRefs,
                primary_image_hash = primaryHash,
                image_hashes = hashes,
                attributes = safeAttributes,
            )
        }

        // 3. Map Customers -> OCF customers (passwordHash excluded)
        val ocfCustomers = customers.map { cust ->
            OcfCustomer(
                id = cust.id,
                email = cust.email,
                name = cust.name,
                fullName = cust.fullName,
                phone = cust.phone,
                status = cust.status,
                emailVerified = cust.emailVerified,
                invoiceRequested = cust.invoiceRequested,
                invoiceApproved = cust.invoiceApproved,
                notes = cust.notes,
                createdAt = cust.createdAt,
                updatedAt = cust.updatedAt,
                orderCount = cust.orderCount,
                totalSpent = cust.totalSpent,
                addresses = cust.addresses.map { addr ->
                    OcfCustomerAddress(
                        id = addr.id,
                        label = addr.label,
                        recipientName = addr.recipientName,
                        line1 = addr.line1,
                        line2 = addr.line2,
                        city = addr.city,
                        county = addr.county,
                        postalCode = addr.postcode,
                        postcode = addr.postcode,
                        countryCode = addr.countryCode,
                        countryName = addr.countryName,
                        isDefault = addr.isDefault,
                    )
                },
            )
        }

        // 4. Map Orders -> OCF orders
        val ocfOrders = orders.map { ord ->
            val parsedShippingAddr = try {
                if (ord.shippingAddressJson.isNotBlank() && ord.shippingAddressJson != "{}") {
                    decodeJson.parseToJsonElement(ord.shippingAddressJson)
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
            OcfOrder(
                id = ord.id,
                orderNumber = ord.orderNumber,
                orderReference = ord.paymentReference ?: ord.orderNumber,
                customerId = ord.customerId,
                customerEmail = ord.customerEmail,
                customerName = ord.customerName,
                status = ord.status,
                paymentMethod = ord.paymentMethod,
                paymentReference = ord.paymentReference,
                subtotalAmount = ord.subtotalAmount,
                shippingOptionId = ord.shippingOptionId,
                shippingLabel = ord.shippingLabel,
                shippingAmount = ord.shippingAmount,
                shippingAddress = parsedShippingAddr,
                shippingAddressJson = ord.shippingAddressJson,
                taxAmount = ord.taxAmount,
                taxLabel = ord.taxLabel,
                totalAmount = ord.totalAmount,
                currency = ord.currency.ifBlank { "GBP" },
                trackingNumber = ord.trackingNumber,
                customerNote = ord.customerNote,
                createdAt = ord.createdAt,
                updatedAt = ord.updatedAt,
                paidAt = ord.paidAt,
                dispatchedAt = ord.dispatchedAt,
                items = ord.items.map { li ->
                    OcfOrderItem(
                        id = li.id,
                        inventoryItemId = li.inventoryItemId,
                        listingId = li.listingId,
                        sku = li.sku,
                        title = li.title,
                        quantity = 1,
                        unitPrice = li.price,
                        price = li.price,
                        currency = li.currency,
                        primaryImageHash = li.primaryImageHash,
                    )
                },
            )
        }

        // 5. Map Public Pages & Safe Store Metadata (secrets stripped)
        val ocfPages = buildOcfPages(config)
        val safeMetadata = buildSafeMetadata(config)
        val ocfDoc = OcfDocument(
            format = "omnix_common_v1",
            version = "1.0",
            source = "Omnix BackOffice Export",
            exportedAt = now.toString(),
            metadata = safeMetadata,
            items = ocfItems,
            customers = ocfCustomers,
            orders = ocfOrders,
            pages = ocfPages,
        )

        val writtenFiles = mutableListOf<String>()

        // Write ocf_shop_export.json
        val ocfJsonFile = File(bundleDir, "ocf_shop_export.json")
        ocfJsonFile.writeText(exportJson.encodeToString(OcfDocument.serializer(), ocfDoc), Charsets.UTF_8)
        writtenFiles.add("ocf_shop_export.json")

        // Write products.csv
        val productsCsvFile = File(bundleDir, "products.csv")
        productsCsvFile.writeText(buildProductsCsv(ocfItems, exportedImageRelByHash), Charsets.UTF_8)
        writtenFiles.add("products.csv")

        // Write customers.csv
        val customersCsvFile = File(bundleDir, "customers.csv")
        customersCsvFile.writeText(buildCustomersCsv(customers), Charsets.UTF_8)
        writtenFiles.add("customers.csv")

        // Write orders.csv
        val ordersCsvFile = File(bundleDir, "orders.csv")
        ordersCsvFile.writeText(buildOrdersCsv(orders), Charsets.UTF_8)
        writtenFiles.add("orders.csv")

        // Write Markdown pages
        val pageCount = writeMarkdownPages(bundleDir, config, writtenFiles)
        exportedImageRelByHash.values.forEach { rel -> writtenFiles.add(rel) }

        val finalOutputPath = if (options.createZipArchive) {
            val zipFile = File(baseDir, "$bundleName.zip")
            zipDirectory(bundleDir, zipFile)
            zipFile.absolutePath
        } else {
            bundleDir.absolutePath
        }

        return ShopExportResult(
            outputPath = finalOutputPath,
            productCount = ocfItems.size,
            customerCount = ocfCustomers.size,
            orderCount = ocfOrders.size,
            pageCount = pageCount,
            imageCount = exportedImageRelByHash.size,
            filesWritten = writtenFiles.sorted(),
        )
    }

    private suspend fun resolveItemDetails(
        listing: Storefront_listing,
        whAvailable: Boolean,
    ): Pair<ListingItemDetails?, Double?> {
        if (whAvailable) {
            try {
                val whItem = warehouseGateway.getItemById(listing.inventory_item_id)
                if (whItem != null) {
                    val built = StorefrontPayloadBuilder.buildListingPayload(
                        item = whItem,
                        sku = listing.sku,
                        targetChannel = listing.target_channel,
                        askingPrice = listing.asking_price ?: whItem.askingPrice,
                        currency = listing.currency,
                        titleOverride = listing.listing_title_override,
                        sellerNotes = listing.seller_notes ?: whItem.sellerNotes,
                    )
                    return built.item to (listing.asking_price ?: built.pricing.askingPrice)
                }
            } catch (_: Exception) {
            }
        }

        val rawJson = listing.payload_json.trim()
        if (rawJson.isBlank() || rawJson == "{}") {
            return null to listing.asking_price
        }
        try {
            val payload = decodeJson.decodeFromString(ListingPayload.serializer(), rawJson)
            return payload.item to (listing.asking_price ?: payload.pricing.askingPrice)
        } catch (_: Exception) {
        }
        return try {
            val remote = decodeJson.decodeFromString(StorefrontRemoteListing.serializer(), rawJson)
            remote.item to (listing.asking_price ?: remote.pricing?.askingPrice)
        } catch (_: Exception) {
            null to listing.asking_price
        }
    }

    private fun loadUnifiedOrders(): List<StorefrontOrderDto> {
        val remoteOrders = repository.getAllStorefrontOrders()
        val byOrderNumber = remoteOrders.associateBy { it.orderNumber }.toMutableMap()

        try {
            val reservations = repository.getAllReservations()
                .filter { !it.buyer_email.isNullOrBlank() && it.status in listOf("PAID_SOLD", "PENDING_PAYMENT") }
            val byRef = reservations.groupBy { it.payment_reference?.takeIf { r -> r.isNotBlank() } ?: it.reservation_id }
            for ((ref, grp) in byRef) {
                if (!byOrderNumber.containsKey(ref)) {
                    val first = grp.first()
                    val subtotal = grp.sumOf { it.agreed_price }
                    val shipping = grp.maxOfOrNull { it.postage_amount } ?: 0.0
                    val ordId = "ord_local_${first.reservation_id}"
                    val custId = "cust_local_${first.buyer_email!!.trim().lowercase().hashCode().toUInt().toString(16)}"
                    val isDispatched = grp.any { it.notes?.contains("[DISPATCHED", ignoreCase = true) == true }
                    val status = when {
                        isDispatched -> "DISPATCHED"
                        first.status == "PAID_SOLD" -> "PAID"
                        else -> "AWAITING_INVOICE_PAYMENT"
                    }
                    byOrderNumber[ref] = StorefrontOrderDto(
                        id = ordId,
                        orderNumber = ref,
                        customerId = custId,
                        customerEmail = first.buyer_email.trim(),
                        customerName = first.buyer_name,
                        status = status,
                        paymentMethod = first.payment_method,
                        paymentReference = ref,
                        subtotalAmount = subtotal,
                        shippingOptionId = "standard",
                        shippingLabel = "Standard Delivery",
                        shippingAmount = shipping,
                        totalAmount = subtotal + shipping,
                        currency = first.currency,
                        shippingAddressJson = first.buyer_postal_address?.let {
                            """{"raw":${JsonPrimitive(it)}}"""
                        } ?: "{}",
                        createdAt = first.reserved_at,
                        updatedAt = first.completed_at ?: first.reserved_at,
                        items = grp.mapIndexed { idx, r ->
                            StorefrontOrderItemDto(
                                id = "${ordId}_item_$idx",
                                orderId = ordId,
                                inventoryItemId = r.inventory_item_id,
                                listingId = r.storefront_listing_id,
                                sku = r.sku,
                                title = r.item_title,
                                price = r.agreed_price,
                                currency = r.currency,
                            )
                        },
                    )
                }
            }
        } catch (_: Exception) {
        }

        return byOrderNumber.values.sortedByDescending { it.createdAt }
    }

    private fun buildOcfPages(config: StorefrontConfigPayload?): OcfPages? {
        if (config == null) return null
        return OcfPages(
            about = OcfAboutPage(
                headline = config.aboutPage.headline,
                bodyMarkdown = config.aboutPage.bodyMarkdown,
            ),
            contact = OcfContactPage(
                headline = config.contactPage.headline,
                bodyMarkdown = config.contactPage.bodyMarkdown,
                publicEmail = config.contactPage.publicEmail,
                locationSummary = config.contactPage.locationSummary,
            ),
            terms = OcfTermsPage(
                headline = config.termsPage.headline,
                termsMarkdown = config.termsPage.termsMarkdown,
                shippingAndReturnsMarkdown = config.termsPage.shippingAndReturnsMarkdown,
            ),
            aboutMarkdown = config.aboutPage.bodyMarkdown.takeIf { it.isNotBlank() },
            termsMarkdown = config.termsPage.termsMarkdown.takeIf { it.isNotBlank() },
            shippingReturnsMarkdown = config.termsPage.shippingAndReturnsMarkdown.takeIf { it.isNotBlank() },
        )
    }

    private fun buildSafeMetadata(config: StorefrontConfigPayload?): Map<String, JsonPrimitive> {
        if (config == null) return emptyMap()
        return buildMap {
            put("storeName", JsonPrimitive(config.branding.storeName))
            if (config.branding.tagline.isNotBlank()) put("tagline", JsonPrimitive(config.branding.tagline))
            config.branding.publicUrl?.takeIf { it.isNotBlank() }?.let { put("publicUrl", JsonPrimitive(it)) }
            config.shippingRates?.currency?.takeIf { it.isNotBlank() }?.let { put("currency", JsonPrimitive(it)) }
        }
    }

    private fun writeMarkdownPages(
        bundleDir: File,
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
        val pagesDir = File(bundleDir, "pages")
        pagesDir.mkdirs()
        for ((name, content) in candidates) {
            File(pagesDir, name).writeText(content, Charsets.UTF_8)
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

    private fun buildProductsCsv(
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
            val published = item.status.equals("ACTIVE", ignoreCase = true) ||
                item.status.equals("FOR_SALE", ignoreCase = true)
            val shopifyStatus = when (item.status.uppercase()) {
                "ACTIVE", "FOR_SALE" -> "active"
                "SOLD", "ENDED" -> "archived"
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
                item.price?.let { "%.2f".format(it) }.orEmpty(),
                item.currency,
                shopifyStatus,
                item.condition.orEmpty(),
                imgSrc,
            )
        }
        return encodeCsv(headers, rows)
    }

    private fun buildCustomersCsv(customers: List<StorefrontCustomerDto>): String {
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
                "%.2f".format(cust.totalSpent),
                cust.orderCount.toString(),
            )
        }
        return encodeCsv(headers, rows)
    }

    private fun buildOrdersCsv(orders: List<StorefrontOrderDto>): String {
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
                        if (idx == 0) "%.2f".format(ord.subtotalAmount) else "",
                        if (idx == 0) "%.2f".format(ord.shippingAmount) else "",
                        if (idx == 0) "%.2f".format(ord.taxAmount) else "",
                        if (idx == 0) "%.2f".format(ord.totalAmount) else "",
                        item.sku.orEmpty(),
                        item.title,
                        "1",
                        "%.2f".format(item.price),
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

    private fun sanitizeExportAttributes(attrs: Map<String, String>): Map<String, String> {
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

    private fun writeImageFile(bundleDir: File, hash: String, bytes: ByteArray): String {
        val imagesDir = File(bundleDir, "images")
        imagesDir.mkdirs()
        val ext = detectImageExtension(bytes)
        val safeHash = hash.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val fileName = "$safeHash.$ext"
        File(imagesDir, fileName).writeBytes(bytes)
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

    private fun zipDirectory(sourceDir: File, targetZip: File) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip))).use { zos ->
            val basePath = sourceDir.toPath()
            sourceDir.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    val relPath = basePath.relativize(file.toPath()).toString().replace('\\', '/')
                    zos.putNextEntry(ZipEntry(relPath))
                    file.inputStream().use { input -> input.copyTo(zos) }
                    zos.closeEntry()
                }
        }
    }
}
