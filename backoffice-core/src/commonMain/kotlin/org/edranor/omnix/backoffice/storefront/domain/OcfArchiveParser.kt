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

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.platform.PlatformCrypto
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.util.BackofficeJson
import org.edranor.omnix.backoffice.util.BackofficeLogger
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway

object OcfArchiveParser {
    private val supportedFormats = setOf("omnix_common_v1", "omnix_catalog_v1")

    private val json = BackofficeJson.Lenient

    private data class ItemSkuLookups(
        val titleBySku: Map<String, String>,
        val imageHashBySku: Map<String, String>,
    )

    fun parse(rawJson: String): OcfDocument {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "OCF file is empty." }

        val element = json.parseToJsonElement(trimmed)
        val parsedDoc = when (element) {
            is JsonArray -> {
                val items = json.decodeFromJsonElement(ListSerializer(OcfItem.serializer()), element)
                OcfDocument(format = "omnix_common_v1", items = items)
            }
            is JsonObject -> {
                val formatStr = element["format"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim()
                if (!formatStr.isNullOrBlank() && formatStr !in supportedFormats) {
                    throw IllegalArgumentException(
                        "Unsupported OCF format '$formatStr'. Expected omnix_common_v1 or omnix_catalog_v1.",
                    )
                }
                val hasOcfShape = !formatStr.isNullOrBlank() ||
                    element.containsKey("source") ||
                    element.containsKey("customers") ||
                    element.containsKey("orders") ||
                    element.containsKey("items") ||
                    element.containsKey("pages")
                if (!hasOcfShape) {
                    throw IllegalArgumentException(
                        "JSON does not look like an Omnix Common Format (OCF) archive.",
                    )
                }
                json.decodeFromString(OcfDocument.serializer(), trimmed)
            }
            else -> throw IllegalArgumentException("Expected JSON object or array at root of OCF file.")
        }

        if (parsedDoc.customers.isEmpty() && parsedDoc.orders.isEmpty() && parsedDoc.items.isNotEmpty()) {
            val (synthCustomers, synthOrders) = synthesizeFromSoldItems(parsedDoc.items)
            if (synthCustomers.isNotEmpty() || synthOrders.isNotEmpty()) {
                return parsedDoc.copy(
                    customers = synthCustomers,
                    orders = synthOrders,
                )
            }
        }
        return parsedDoc
    }

    suspend fun resolveLocalMirrorEntities(
        doc: OcfDocument,
        warehouseGateway: WarehouseGateway? = null,
        existingListingsBySku: Map<String, Storefront_listing> = emptyMap(),
    ): ParsedOcfCommerceData {
        val now = PlatformTime.currentIsoTimestamp()
        val whAvailable = isWarehouseAvailable(warehouseGateway)
        val normalizedListingsBySku = existingListingsBySku.entries
            .mapNotNull { (k, v) -> k.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to v } }
            .toMap()
        val itemLookups = buildItemSkuLookups(doc.items)
        val ocfCustomerByEmail = doc.customers
            .filter { it.email.isNotBlank() }
            .associateBy { it.email.trim().lowercase() }

        val orderDtos = doc.orders.map { ord ->
            val matchedCustomer = ord.customerEmail.trim().lowercase()
                .takeIf { it.isNotEmpty() }
                ?.let { ocfCustomerByEmail[it] }
            resolveOrderDto(
                ord = ord,
                matchedCustomer = matchedCustomer,
                now = now,
                whAvailable = whAvailable,
                warehouseGateway = warehouseGateway,
                normalizedListingsBySku = normalizedListingsBySku,
                itemLookups = itemLookups,
            )
        }

        val ordersByEmail = orderDtos.filter { it.customerEmail.isNotBlank() }
            .groupBy { it.customerEmail.trim().lowercase() }

        val customerDtosByEmail = linkedMapOf<String, StorefrontCustomerDto>()
        for (c in doc.customers) {
            val resolved = resolveCustomerDto(c, ordersByEmail, now) ?: continue
            customerDtosByEmail[resolved.email] = resolved
        }
        appendMissingOrderCustomers(customerDtosByEmail, ordersByEmail, now)

        return ParsedOcfCommerceData(
            document = doc,
            customers = customerDtosByEmail.values.toList(),
            orders = orderDtos,
            pages = doc.pages,
            synthesizedFromSoldItems = false,
        )
    }

    private suspend fun isWarehouseAvailable(warehouseGateway: WarehouseGateway?): Boolean {
        return try {
            warehouseGateway?.isAvailable() == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn(
                "OcfArchiveParser",
                "Warehouse availability check failed during OCF resolution: ${e.message ?: e::class.simpleName}",
                e,
            )
            false
        }
    }

    private fun buildItemSkuLookups(items: List<OcfItem>): ItemSkuLookups {
        val titleBySku = mutableMapOf<String, String>()
        val imageHashBySku = mutableMapOf<String, String>()
        for (rawItem in items) {
            val normSku = rawItem.sku?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: continue
            val resolvedTitle = buildOcfItemTitle(rawItem)
            val hash = rawItem.primaryImageHash
                ?: rawItem.primary_image_hash
                ?: rawItem.image_hashes.firstOrNull()
            if (resolvedTitle.isNotBlank()) titleBySku[normSku] = resolvedTitle
            if (!hash.isNullOrBlank()) imageHashBySku[normSku] = hash
        }
        return ItemSkuLookups(titleBySku = titleBySku, imageHashBySku = imageHashBySku)
    }

    private suspend fun resolveOrderDto(
        ord: OcfOrder,
        matchedCustomer: OcfCustomer?,
        now: String,
        whAvailable: Boolean,
        warehouseGateway: WarehouseGateway?,
        normalizedListingsBySku: Map<String, Storefront_listing>,
        itemLookups: ItemSkuLookups,
    ): StorefrontOrderDto {
        val cleanEmail = ord.customerEmail.trim().lowercase()
        val rawOrderId = ord.orderId?.contentOrNull?.takeIf { it.isNotBlank() }
        val resolvedOrderNumber = ord.orderNumber?.takeIf { it.isNotBlank() }
            ?: ord.orderReference?.takeIf { it.isNotBlank() }
            ?: rawOrderId?.let { "LEGACY-$it" }
            ?: "OCF-${deterministicHash("${ord.customerEmail}|${ord.orderDate}|${ord.totalAmount}")}"
        val ordId = ord.id?.takeIf { it.isNotBlank() }
            ?: if (rawOrderId != null) "ord_legacy_$rawOrderId" else "ord_ocf_${deterministicHash(resolvedOrderNumber)}"
        val createdAt = ord.createdAt?.takeIf { it.isNotBlank() }
            ?: ord.orderDate?.takeIf { it.isNotBlank() }
            ?: now
        val updatedAt = ord.updatedAt?.takeIf { it.isNotBlank() } ?: createdAt
        val custId = ord.customerId?.takeIf { it.isNotBlank() }
            ?: if (cleanEmail.isNotBlank()) "cust_ocf_${deterministicHash(cleanEmail)}" else "cust_ocf_${deterministicHash(resolvedOrderNumber)}"

        val resolvedItems = ord.items.mapIndexed { idx, li ->
            resolveOrderLineItem(
                ord = ord,
                ordId = ordId,
                idx = idx,
                li = li,
                whAvailable = whAvailable,
                warehouseGateway = warehouseGateway,
                normalizedListingsBySku = normalizedListingsBySku,
                itemLookups = itemLookups,
            )
        }

        val computedSubtotal = ord.subtotalAmount ?: resolvedItems.sumOf { it.price }
        val computedTotal = if (ord.totalAmount > 0.0 || computedSubtotal <= 0.0) {
            ord.totalAmount
        } else {
            computedSubtotal + ord.shippingAmount + ord.taxAmount
        }
        val resolvedShippingJson = (
            PostalAddress.fromJson(element = ord.shippingAddress, rawJson = ord.shippingAddressJson)
                ?: PostalAddress.fromOcfCustomer(matchedCustomer)
            )?.toCanonicalJson() ?: "{}"

        return StorefrontOrderDto(
            id = ordId,
            orderNumber = resolvedOrderNumber,
            customerId = ord.customerId?.takeIf { it.isNotBlank() } ?: custId,
            customerEmail = cleanEmail.ifBlank { ord.customerEmail.trim() },
            customerName = ord.customerName.ifBlank { "Archived Collector" },
            status = ord.status.ifBlank { "DISPATCHED" },
            paymentMethod = ord.paymentMethod.ifBlank { "ARCHIVE" },
            paymentReference = ord.paymentReference ?: resolvedOrderNumber,
            subtotalAmount = computedSubtotal,
            shippingOptionId = ord.shippingOptionId ?: "standard",
            shippingLabel = ord.shippingLabel ?: "Archived Delivery",
            shippingAmount = ord.shippingAmount,
            taxAmount = ord.taxAmount,
            taxLabel = ord.taxLabel,
            totalAmount = computedTotal,
            currency = ord.currency.ifBlank { "GBP" },
            shippingAddressJson = resolvedShippingJson,
            customerNote = ord.customerNote ?: ord.notes,
            dispatchedAt = ord.dispatchedAt ?: ord.orderDate,
            trackingNumber = ord.trackingNumber,
            createdAt = createdAt,
            updatedAt = updatedAt,
            items = resolvedItems,
        )
    }

    private suspend fun resolveOrderLineItem(
        ord: OcfOrder,
        ordId: String,
        idx: Int,
        li: OcfOrderItem,
        whAvailable: Boolean,
        warehouseGateway: WarehouseGateway?,
        normalizedListingsBySku: Map<String, Storefront_listing>,
        itemLookups: ItemSkuLookups,
    ): StorefrontOrderItemDto {
        val cleanSku = li.sku?.trim()?.takeIf { it.isNotEmpty() }
        val normSku = cleanSku?.lowercase()
        val listingMatch = normSku?.let { normalizedListingsBySku[it] }
        val whItemId = if (whAvailable && listingMatch == null) {
            try {
                (if (cleanSku != null) warehouseGateway?.findItemIdByStorefrontOrSku(cleanSku) else null)
                    ?: li.listingId?.takeIf { it.isNotBlank() }?.let {
                        warehouseGateway?.findItemIdByStorefrontOrSku(it)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BackofficeLogger.warn(
                    "OcfArchiveParser",
                    "Warehouse SKU lookup failed for '${cleanSku ?: li.listingId}': ${e.message ?: e::class.simpleName}",
                    e,
                )
                null
            }
        } else {
            null
        }
        val resolvedInventoryItemId = li.inventoryItemId?.takeIf { it.isNotBlank() }
            ?: listingMatch?.inventory_item_id
            ?: whItemId
            ?: li.referenceItemId?.takeIf { it.isNotBlank() }
            ?: "ocf_${cleanSku ?: li.drupalNid?.contentOrNull ?: idx}"
        val title = li.title.ifBlank {
            normSku?.let { itemLookups.titleBySku[it] } ?: "Archived Item"
        }
        val primaryHash = li.primaryImageHash
            ?: li.primary_image_hash
            ?: normSku?.let { itemLookups.imageHashBySku[it] }

        return StorefrontOrderItemDto(
            id = li.id?.takeIf { it.isNotBlank() } ?: "${ordId}_item_$idx",
            orderId = ordId,
            inventoryItemId = resolvedInventoryItemId,
            listingId = li.listingId ?: listingMatch?.storefront_listing_id,
            sku = cleanSku,
            title = title,
            price = li.resolvedPrice(),
            currency = li.currency.ifBlank { ord.currency.ifBlank { "GBP" } },
            primaryImageHash = primaryHash,
        )
    }

    private fun resolveCustomerDto(
        c: OcfCustomer,
        ordersByEmail: Map<String, List<StorefrontOrderDto>>,
        now: String,
    ): StorefrontCustomerDto? {
        val cleanEmail = c.email.trim().lowercase()
        if (cleanEmail.isBlank()) return null
        val cid = c.id?.takeIf { it.isNotBlank() }
            ?: c.customerId?.takeIf { it.isNotBlank() }
            ?: "cust_ocf_${deterministicHash(cleanEmail)}"
        val cCreated = c.createdAt?.takeIf { it.isNotBlank() } ?: now
        val cUpdated = c.updatedAt?.takeIf { it.isNotBlank() } ?: cCreated
        val emailOrders = ordersByEmail[cleanEmail].orEmpty()
        val mappedAddresses = mapCustomerAddresses(c, cid)

        return StorefrontCustomerDto(
            id = cid,
            email = cleanEmail,
            name = c.resolvedName(),
            phone = c.phone ?: c.addresses.firstOrNull()?.phone,
            emailVerified = c.emailVerified,
            status = c.status.ifBlank { "LEGACY_UNCLAIMED" },
            invoiceRequested = c.invoiceRequested,
            invoiceApproved = c.invoiceApproved,
            notes = c.notes,
            orderCount = c.orderCount ?: emailOrders.size,
            paidOrderCount = emailOrders.size,
            totalSpent = c.totalSpent ?: c.totalSpend ?: emailOrders.sumOf { it.totalAmount },
            addresses = mappedAddresses,
            createdAt = cCreated,
            updatedAt = cUpdated,
        )
    }

    private fun mapCustomerAddresses(
        c: OcfCustomer,
        cid: String,
    ): List<StorefrontCustomerAddressDto> = when {
        c.addresses.isNotEmpty() -> c.addresses.mapIndexed { idx, addr ->
            StorefrontCustomerAddressDto(
                id = addr.id?.takeIf { it.isNotBlank() } ?: "${cid}_addr_$idx",
                customerId = cid,
                label = addr.label?.takeIf { it.isNotBlank() } ?: "Home",
                recipientName = addr.resolvedRecipientName(c.resolvedName()),
                line1 = addr.line1,
                line2 = addr.line2,
                city = addr.city,
                county = addr.county ?: addr.countyOrState,
                postcode = addr.resolvedPostcode(),
                countryCode = addr.resolvedCountryCode(),
                countryName = addr.countryName ?: addr.country_name ?: addr.resolvedCountryCode(),
                isDefault = addr.is_default ?: addr.isDefault || idx == 0,
            )
        }
        !c.addressLine1.isNullOrBlank() -> listOf(
            StorefrontCustomerAddressDto(
                id = "${cid}_addr_0",
                customerId = cid,
                label = "Primary",
                recipientName = c.resolvedName(),
                line1 = c.addressLine1.orEmpty(),
                city = c.city.orEmpty(),
                postcode = c.postalCode.orEmpty(),
                countryCode = c.countryCode?.ifBlank { null } ?: "GB",
                countryName = c.countryCode?.ifBlank { null } ?: "GB",
                isDefault = true,
            ),
        )
        else -> emptyList()
    }

    private fun appendMissingOrderCustomers(
        customerDtosByEmail: MutableMap<String, StorefrontCustomerDto>,
        ordersByEmail: Map<String, List<StorefrontOrderDto>>,
        now: String,
    ) {
        for ((cleanEmail, emailOrders) in ordersByEmail) {
            if (cleanEmail !in customerDtosByEmail) {
                val cid = emailOrders.first().customerId
                customerDtosByEmail[cleanEmail] = StorefrontCustomerDto(
                    id = cid,
                    email = cleanEmail,
                    name = emailOrders.first().customerName.ifBlank { cleanEmail.substringBefore('@') },
                    emailVerified = false,
                    status = "LEGACY_UNCLAIMED",
                    invoiceApproved = true,
                    orderCount = emailOrders.size,
                    paidOrderCount = emailOrders.size,
                    totalSpent = emailOrders.sumOf { it.totalAmount },
                    createdAt = emailOrders.minOfOrNull { it.createdAt } ?: now,
                    updatedAt = now,
                )
            }
        }
    }

    fun mergePagesIntoConfig(existing: StorefrontConfigPayload, pages: OcfPages): StorefrontConfigPayload {
        val about = pages.about
        val newAboutBody = (about?.bodyMarkdown ?: about?.markdown ?: pages.aboutMarkdown)?.trim()
        val newAbout = if (!newAboutBody.isNullOrBlank() || !about?.headline.isNullOrBlank()) {
            existing.aboutPage.copy(
                headline = about?.headline?.takeIf { it.isNotBlank() } ?: existing.aboutPage.headline,
                bodyMarkdown = newAboutBody?.takeIf { it.isNotBlank() } ?: existing.aboutPage.bodyMarkdown,
            )
        } else {
            existing.aboutPage
        }

        val contact = pages.contact
        val newContactBody = (contact?.bodyMarkdown ?: contact?.markdown)?.trim()
        val newContact = if (
            !newContactBody.isNullOrBlank() ||
            !contact?.headline.isNullOrBlank() ||
            !contact?.publicEmail.isNullOrBlank() ||
            !contact?.locationSummary.isNullOrBlank()
        ) {
            existing.contactPage.copy(
                headline = contact?.headline?.takeIf { it.isNotBlank() } ?: existing.contactPage.headline,
                bodyMarkdown = newContactBody?.takeIf { it.isNotBlank() } ?: existing.contactPage.bodyMarkdown,
                publicEmail = contact?.publicEmail?.takeIf { it.isNotBlank() } ?: existing.contactPage.publicEmail,
                locationSummary = contact?.locationSummary?.takeIf { it.isNotBlank() } ?: existing.contactPage.locationSummary,
            )
        } else {
            existing.contactPage
        }

        val terms = pages.terms
        val newTermsMd = (terms?.termsMarkdown ?: terms?.markdown ?: pages.termsMarkdown)?.trim()
        val newShippingMd = (terms?.shippingAndReturnsMarkdown ?: pages.shippingReturnsMarkdown)?.trim()
        val newTerms = if (
            !newTermsMd.isNullOrBlank() ||
            !newShippingMd.isNullOrBlank() ||
            !terms?.headline.isNullOrBlank()
        ) {
            existing.termsPage.copy(
                headline = terms?.headline?.takeIf { it.isNotBlank() } ?: existing.termsPage.headline,
                termsMarkdown = newTermsMd?.takeIf { it.isNotBlank() } ?: existing.termsPage.termsMarkdown,
                shippingAndReturnsMarkdown = newShippingMd?.takeIf { it.isNotBlank() }
                    ?: existing.termsPage.shippingAndReturnsMarkdown,
            )
        } else {
            existing.termsPage
        }

        return existing.copy(
            aboutPage = newAbout,
            contactPage = newContact,
            termsPage = newTerms,
        )
    }

    private fun synthesizeFromSoldItems(items: List<OcfItem>): Pair<List<OcfCustomer>, List<OcfOrder>> {
        val ordersByRef = linkedMapOf<String, OcfOrder>()
        val customersByEmail = linkedMapOf<String, OcfCustomer>()

        for (rawItem in items) {
            val inv = rawItem.inventory
            val status = (inv?.status ?: rawItem.status).trim().uppercase()
            if (WarehouseItemStatus.fromRaw(status) != WarehouseItemStatus.SOLD) continue

            val attrs = rawItem.custom_attributes + (inv?.custom_attributes ?: emptyMap())
            fun attr(vararg keys: String): String? {
                for (k in keys) {
                    val v = attrs[k]?.let { (it as? JsonPrimitive)?.contentOrNull }?.trim()
                    if (!v.isNullOrEmpty()) return v
                }
                return null
            }

            val orderIdStr = (rawItem.order_id?.contentOrNull ?: inv?.order_id?.contentOrNull)
                ?: attr("order_id", "orderId", "order_reference")
            val email = (rawItem.buyer_email ?: attr("email", "buyer_email", "customer_email"))?.trim()?.lowercase()
            if (email.isNullOrBlank() || !email.contains('@')) continue

            val buyerName = (
                rawItem.buyer_name
                    ?: attr("buyer", "buyer_name", "customer_name")
                    ?: (inv?.sold_to ?: rawItem.sold_to ?: rawItem.soldTo)
                )?.trim().orEmpty().ifBlank { email.substringBefore('@') }
            val orderDate = (inv?.sold_date ?: rawItem.sold_date ?: rawItem.soldDate ?: attr("sold_date"))?.trim()
                ?: PlatformTime.currentIsoTimestamp().take(10)
            val soldPrice = inv?.sold_price ?: rawItem.sold_price ?: rawItem.soldPrice
                ?: inv?.sell_price ?: rawItem.sell_price ?: rawItem.price ?: 0.0
            val currency = (inv?.currency ?: rawItem.currency).trim().uppercase().ifBlank { "GBP" }
            val sku = (inv?.sku ?: rawItem.sku)?.trim()
            val ref = orderIdStr?.let { if (it.startsWith("LEGACY-", ignoreCase = true) || it.startsWith("ORD-", ignoreCase = true)) it else "LEGACY-$it" }
                ?: "OCF-SOLD-${deterministicHash("$email|${sku ?: rawItem.title}|$orderDate")}"

            if (email !in customersByEmail) {
                customersByEmail[email] = OcfCustomer(
                    email = email,
                    name = buyerName,
                    status = "LEGACY_UNCLAIMED",
                    invoiceApproved = true,
                    createdAt = orderDate,
                )
            }

            val lineItem = OcfOrderItem(
                inventoryItemId = rawItem.inventoryItemId ?: rawItem.id,
                referenceItemId = rawItem.referenceItemId,
                sku = sku,
                title = buildOcfItemTitle(rawItem),
                price = soldPrice,
                soldPrice = soldPrice,
                currency = currency,
                primaryImageHash = rawItem.primaryImageHash ?: rawItem.primary_image_hash ?: rawItem.image_hashes.firstOrNull(),
            )
            val existing = ordersByRef[ref]
            if (existing == null) {
                ordersByRef[ref] = OcfOrder(
                    orderNumber = ref,
                    orderReference = ref,
                    customerEmail = email,
                    customerName = buyerName,
                    status = "DISPATCHED",
                    paymentMethod = "ARCHIVE",
                    subtotalAmount = soldPrice,
                    totalAmount = soldPrice,
                    currency = currency,
                    orderDate = orderDate,
                    createdAt = orderDate,
                    items = listOf(lineItem),
                )
            } else {
                val updatedItems = existing.items + lineItem
                val newTotal = updatedItems.sumOf { it.resolvedPrice() }
                ordersByRef[ref] = existing.copy(
                    subtotalAmount = newTotal,
                    totalAmount = newTotal,
                    items = updatedItems,
                )
            }
        }

        return customersByEmail.values.toList() to ordersByRef.values.toList()
    }

    private fun buildOcfItemTitle(item: OcfItem): String {
        if (item.title.isNotBlank()) return item.title.trim()
        val parts = listOfNotNull(
            item.country?.trim()?.takeIf { it.isNotEmpty() },
            (item.denomination ?: item.face_value)?.trim()?.takeIf { it.isNotEmpty() },
            item.year?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
        )
        return parts.joinToString(" ").ifBlank { item.sku?.let { "Item $it" } ?: "Archived Item" }
    }

    suspend fun applyToLocalMirror(
        rawJson: String,
        warehouseGateway: WarehouseGateway?,
        existingListingsBySku: Map<String, Storefront_listing>,
        existingConfig: StorefrontConfigPayload?,
        upsertCustomers: suspend (List<StorefrontCustomerDto>) -> Unit,
        upsertOrders: suspend (List<StorefrontOrderDto>) -> Unit,
        saveConfig: suspend (StorefrontConfigPayload) -> Unit,
    ): LocalMirrorImportSummary {
        val doc = parse(rawJson)
        val parsed = resolveLocalMirrorEntities(
            doc = doc,
            warehouseGateway = warehouseGateway,
            existingListingsBySku = existingListingsBySku,
        )
        if (parsed.customers.isNotEmpty()) {
            upsertCustomers(parsed.customers)
        }
        if (parsed.orders.isNotEmpty()) {
            upsertOrders(parsed.orders)
        }
        var updatedLocalPages = false
        val pages = parsed.pages
        if (pages != null && existingConfig != null) {
            saveConfig(mergePagesIntoConfig(existingConfig, pages))
            updatedLocalPages = true
        }
        return LocalMirrorImportSummary(
            parsed = parsed,
            updatedLocalPages = updatedLocalPages,
        )
    }

    private fun deterministicHash(seed: String): String =
        PlatformCrypto.sha256Hex(seed).take(12)
}
