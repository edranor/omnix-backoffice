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

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus

import kotlinx.serialization.json.JsonPrimitive
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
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
import org.edranor.omnix.backoffice.storefront.domain.UnifiedOrderAggregator
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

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
    private val decodeJson = BackofficeJson.Lenient
    private val orderAggregator = UnifiedOrderAggregator(repository)
    private val exportJson = BackofficeJson.Pretty

    suspend fun export(options: ShopExportOptions): ShopExportResult {
        val rawBaseDir = expandUserHomePath(options.outputDirectory)
        require(rawBaseDir.isNotBlank()) { "Please choose a valid export folder." }
        if (!PlatformFiles.exists(rawBaseDir)) {
            PlatformFiles.mkdirs(rawBaseDir)
        }
        require(PlatformFiles.exists(rawBaseDir) && PlatformFiles.isDirectory(rawBaseDir)) {
            "Export destination is not a writable folder: ${PlatformFiles.absolutePath(rawBaseDir)}"
        }

        val bundleName = "omnix_shop_export_${PlatformTime.currentUtcCompactStamp()}"
        val bundleDir = PlatformFiles.resolveChild(rawBaseDir, bundleName)
        PlatformFiles.mkdirs(bundleDir)

        val whAvailable = org.edranor.omnix.backoffice.util.runCatchingNonFatal("ShopDataExporter", "Failed to check warehouse availability", false) {
            warehouseGateway.isAvailable()
        }

        val config = repository.getStorefrontConfigSnapshot()
        val listings = repository.getAllListings()
        val customers = repository.getAllStorefrontCustomers()
        val orders = loadUnifiedOrders()

        val (hashToItemDetails, exportedImageRelByHash) = collectExportDetailsAndImages(
            listings = listings,
            config = config,
            bundleDir = bundleDir,
            whAvailable = whAvailable,
            includeImages = options.includeImages,
        )

        val ocfItems = mapListingsToOcfItems(listings, hashToItemDetails, exportedImageRelByHash, options.includeImages)
        val ocfCustomers = mapCustomersToOcf(customers)
        val ocfOrders = mapOrdersToOcf(orders)
        val ocfDoc = OcfDocument(
            format = "omnix_common_v1",
            version = "1.0",
            source = "Omnix BackOffice Export",
            exportedAt = PlatformTime.currentIsoTimestamp(),
            metadata = buildSafeMetadata(config),
            items = ocfItems,
            customers = ocfCustomers,
            orders = ocfOrders,
            pages = buildOcfPages(config),
        )

        val (writtenFiles, pageCount) = writeBundleArtifacts(
            bundleDir = bundleDir,
            ocfDoc = ocfDoc,
            ocfItems = ocfItems,
            customers = customers,
            orders = orders,
            config = config,
            exportedImageRelByHash = exportedImageRelByHash,
        )

        val finalOutputPath = if (options.createZipArchive) {
            val zipPath = PlatformFiles.resolveChild(rawBaseDir, "$bundleName.zip")
            PlatformFiles.writeZipArchiveFromDirectory(bundleDir, zipPath, rootPrefix = "")
            PlatformFiles.absolutePath(zipPath)
        } else {
            PlatformFiles.absolutePath(bundleDir)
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

    private suspend fun collectExportDetailsAndImages(
        listings: List<Storefront_listing>,
        config: StorefrontConfigPayload?,
        bundleDir: String,
        whAvailable: Boolean,
        includeImages: Boolean,
    ): Pair<Map<String, Pair<ListingItemDetails?, Double?>>, Map<String, String>> {
        val exportedImageRelByHash = mutableMapOf<String, String>()
        val hashToItemDetails = mutableMapOf<String, Pair<ListingItemDetails?, Double?>>()

        val whById = if (whAvailable && listings.isNotEmpty()) {
            org.edranor.omnix.backoffice.util.runCatchingNonFatal("ShopDataExporter", "Failed to batch-load warehouse items for export", emptyMap()) {
                warehouseGateway.getItemsByIds(listings.map { it.inventory_item_id })
            }
        } else {
            emptyMap()
        }

        val itemImageHashes = linkedSetOf<String>()
        for (listing in listings) {
            val detailsAndPrice = resolveItemDetails(listing, whById[listing.inventory_item_id])
            hashToItemDetails[listing.inventory_item_id] = detailsAndPrice
            if (includeImages) {
                detailsAndPrice.first?.imageHashes
                    ?.map { it.hash }
                    ?.filter { it.isNotBlank() }
                    ?.let { itemImageHashes.addAll(it) }
            }
        }

        if (includeImages && itemImageHashes.isNotEmpty()) {
            val whImageBytesByHash = if (whAvailable) {
                org.edranor.omnix.backoffice.util.runCatchingNonFatal("ShopDataExporter", "Failed to batch-load warehouse images for export", emptyMap()) {
                    warehouseGateway.getImageBytesBatch(itemImageHashes.toList())
                }
            } else {
                emptyMap()
            }
            for (hash in itemImageHashes) {
                if (hash !in exportedImageRelByHash) {
                    val bytes = whImageBytesByHash[hash] ?: repository.getCmsAssetBytes(hash)
                    if (bytes != null && bytes.isNotEmpty()) {
                        exportedImageRelByHash[hash] = writeImageFile(bundleDir, hash, bytes)
                    }
                }
            }
        }

        if (includeImages && config != null) {
            listOfNotNull(config.branding.logoImageHash, config.branding.heroBannerImageHash)
                .filter { it.isNotBlank() && it !in exportedImageRelByHash }
                .forEach { hash ->
                    val bytes = repository.getCmsAssetBytes(hash)
                    if (bytes != null && bytes.isNotEmpty()) {
                        exportedImageRelByHash[hash] = writeImageFile(bundleDir, hash, bytes)
                    }
                }
        }

        return hashToItemDetails to exportedImageRelByHash
    }

    private fun mapListingsToOcfItems(
        listings: List<Storefront_listing>,
        hashToItemDetails: Map<String, Pair<ListingItemDetails?, Double?>>,
        exportedImageRelByHash: Map<String, String>,
        includeImages: Boolean,
    ): List<OcfItem> = listings.map { listing ->
        val (details, resolvedPrice) = hashToItemDetails[listing.inventory_item_id] ?: (null to null)
        val hashes = details?.imageHashes?.map { it.hash }?.filter { it.isNotBlank() }.orEmpty()
        val primaryHash = hashes.firstOrNull()
        val imageRefs = if (includeImages) hashes.mapNotNull { exportedImageRelByHash[it] } else emptyList()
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

    private fun mapCustomersToOcf(customers: List<StorefrontCustomerDto>): List<OcfCustomer> = customers.map { cust ->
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

    private fun mapOrdersToOcf(orders: List<StorefrontOrderDto>): List<OcfOrder> = orders.map { ord ->
        val parsedShippingAddr = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "ShopDataExporter",
            "Failed to parse shippingAddressJson for order ${ord.id}",
            null,
        ) {
            if (ord.shippingAddressJson.isNotBlank() && ord.shippingAddressJson != "{}") {
                decodeJson.parseToJsonElement(ord.shippingAddressJson)
            } else {
                null
            }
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

    private fun writeBundleArtifacts(
        bundleDir: String,
        ocfDoc: OcfDocument,
        ocfItems: List<OcfItem>,
        customers: List<StorefrontCustomerDto>,
        orders: List<StorefrontOrderDto>,
        config: StorefrontConfigPayload?,
        exportedImageRelByHash: Map<String, String>,
    ): Pair<List<String>, Int> {
        val writtenFiles = mutableListOf<String>()
        PlatformFiles.writeText(
            PlatformFiles.resolveChild(bundleDir, "ocf_shop_export.json"),
            exportJson.encodeToString(OcfDocument.serializer(), ocfDoc),
        )
        writtenFiles.add("ocf_shop_export.json")

        PlatformFiles.writeText(
            PlatformFiles.resolveChild(bundleDir, "products.csv"),
            buildProductsCsv(ocfItems, exportedImageRelByHash),
        )
        writtenFiles.add("products.csv")

        PlatformFiles.writeText(
            PlatformFiles.resolveChild(bundleDir, "customers.csv"),
            buildCustomersCsv(customers),
        )
        writtenFiles.add("customers.csv")

        PlatformFiles.writeText(
            PlatformFiles.resolveChild(bundleDir, "orders.csv"),
            buildOrdersCsv(orders),
        )
        writtenFiles.add("orders.csv")

        val pageCount = writeMarkdownPages(bundleDir, config, writtenFiles)
        exportedImageRelByHash.values.forEach { rel -> writtenFiles.add(rel) }
        return writtenFiles to pageCount
    }

    private fun resolveItemDetails(
        listing: Storefront_listing,
        whItem: org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary?,
    ): Pair<ListingItemDetails?, Double?> {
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

        val rawJson = listing.payload_json.trim()
        if (rawJson.isBlank() || rawJson == "{}") {
            return null to listing.asking_price
        }
        try {
            val payload = decodeJson.decodeFromString(ListingPayload.serializer(), rawJson)
            return payload.item to (listing.asking_price ?: payload.pricing.askingPrice)
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
                "ShopDataExporter",
                "ListingPayload decode fallback for ${listing.inventory_item_id}: ${e.message ?: e::class.simpleName}",
                e,
            )
        }
        return org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "ShopDataExporter",
            "Failed to decode StorefrontRemoteListing payload for ${listing.inventory_item_id}",
            null to listing.asking_price,
        ) {
            val remote = decodeJson.decodeFromString(StorefrontRemoteListing.serializer(), rawJson)
            remote.item to (listing.asking_price ?: remote.pricing?.askingPrice)
        }
    }

    private fun loadUnifiedOrders(): List<StorefrontOrderDto> =
        orderAggregator.aggregateStorefrontOrders(
            completedOnly = false,
            requireBuyerEmailForReservations = true,
            includeSoldListings = false,
            includeArchiveFile = true,
            truncateDatesToIsoDay = false,
        )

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
                item.price?.let { org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(it) }.orEmpty(),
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
                org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(cust.totalSpent),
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
                        if (idx == 0) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(ord.subtotalAmount) else "",
                        if (idx == 0) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(ord.shippingAmount) else "",
                        if (idx == 0) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(ord.taxAmount) else "",
                        if (idx == 0) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(ord.totalAmount) else "",
                        item.sku.orEmpty(),
                        item.title,
                        "1",
                        org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.price),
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

    private fun writeImageFile(bundleDir: String, hash: String, bytes: ByteArray): String {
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
