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

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.database.Storefront_listing
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository

/**
 * Single source of truth for aggregating orders, reservations, and OCF archive orders
 * across Fulfillment, Customers, Listings, Reports, and Open Shop Data Export.
 *
 * Eliminates divergent reference normalization, duplicate/missing archive parsing,
 * and inconsistent accounting math across ViewModels.
 */
class UnifiedOrderAggregator(
    private val repository: BackofficeRepository,
) {
    /**
     * Loads and caches the parsed [OcfDocument] from `ocf_import_path` or `drupal_archive_orders_path`
     * (if configured and on disk), avoiding redundant disk I/O and JSON parsing across screens.
     */
    fun loadCachedArchiveDocument(): OcfDocument? {
        val archivePath = repository.getSetting(BackofficeSettingKeys.OCF_IMPORT_PATH)?.takeIf { it.isNotBlank() }
            ?: repository.getSetting(BackofficeSettingKeys.DRUPAL_ARCHIVE_ORDERS_PATH)?.takeIf { it.isNotBlank() }
            ?: return null
        val expandedPath = expandUserHomePath(archivePath)
        if (!PlatformFiles.exists(expandedPath) || !PlatformFiles.isFile(expandedPath)) return null
        return org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "UnifiedOrderAggregator",
            "Failed to load OCF archive '$expandedPath'",
            null,
        ) {
            val absPath = PlatformFiles.absolutePath(expandedPath)
            val lastMod = PlatformFiles.lastModifiedMillis(expandedPath)
            val cached = cachedArchive
            if (cached != null && cached.path == absPath && cached.lastModified == lastMod) {
                cached.document
            } else {
                OcfArchiveParser.parse(PlatformFiles.readText(expandedPath)).also { parsed ->
                    cachedArchive = CachedArchiveEntry(absPath, lastMod, parsed)
                }
            }
        }
    }

    /**
     * Merges local BackOffice reservations (`storefront_reservation`) with mirrored Storefront orders
     * (`storefront_order`) and any configured OCF archive file into a unified list of [Storefront_reservation] rows.
     */
    fun mergeReservationsWithMirrorAndArchive(
        localReservations: List<Storefront_reservation> = repository.getAllReservations(),
        mirroredOrders: List<StorefrontOrderDto> = repository.getAllStorefrontOrders(),
        baseUrl: String? = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL),
    ): List<Storefront_reservation> {
        if (baseUrl.isNullOrBlank() || isLocalLoopbackUrl(baseUrl)) {
            return localReservations
        }
        val existingRefs = localReservations.mapNotNull {
            normalizeOrderReferenceKey(it.payment_reference)
        }.toMutableSet()

        val mirroredCustomers = repository.getAllStorefrontCustomers()
        val mirroredCustomerById = mirroredCustomers.associateBy { it.id }
        val mirroredCustomerByEmail = mirroredCustomers
            .filter { it.email.isNotBlank() }
            .associateBy { it.email.trim().lowercase() }

        val result = localReservations.toMutableList()
        for (ord in mirroredOrders) {
            val normRef = normalizeOrderReferenceKey(ord.orderNumber) ?: continue
            if (normRef in existingRefs) continue
            existingRefs.add(normRef)

            val isDispatched = ord.status.uppercase() in listOf("DISPATCHED", "COMPLETED")
            val mappedStatus = when {
                isDispatched || ord.status.uppercase() in listOf("PAID", ReservationStatus.PAID_SOLD.name) -> ReservationStatus.PAID_SOLD.name
                ord.status.uppercase() in listOf("CANCELLED", "REFUNDED") -> ReservationStatus.CANCELLED.name
                ord.status.uppercase() in listOf("EXPIRED", "RELEASED", ReservationStatus.EXPIRED_RELEASED.name) -> ReservationStatus.EXPIRED_RELEASED.name
                else -> ReservationStatus.PENDING_PAYMENT.name
            }
            val baseNotes = ord.customerNote?.takeIf { it.isNotBlank() } ?: "Order ${ord.orderNumber}"
            val notes = if (isDispatched && !baseNotes.contains("[Dispatched", ignoreCase = true)) {
                "$baseNotes [Dispatched]"
            } else {
                baseNotes
            }
            val resolvedAddress = (
                PostalAddress.fromJson(rawJson = ord.shippingAddressJson)
                    ?: PostalAddress.fromCustomer(
                        mirroredCustomerById[ord.customerId] ?: mirroredCustomerByEmail[ord.customerEmail.trim().lowercase()],
                    )
                )?.toMultilineString()
            val items = ord.items
            if (items.isNotEmpty()) {
                items.forEachIndexed { idx, item ->
                    result.add(
                        Storefront_reservation(
                            reservation_id = if (idx == 0) "res_${ord.id}" else "res_${ord.id}_${idx + 1}",
                            inventory_item_id = item.inventoryItemId,
                            storefront_listing_id = item.listingId,
                            sku = item.sku?.takeIf { it.isNotBlank() } ?: "ITEM-${idx + 1}",
                            item_title = item.title,
                            buyer_name = ord.customerName.ifBlank { ord.customerEmail },
                            buyer_email = ord.customerEmail,
                            buyer_postal_address = resolvedAddress,
                            payment_method = ord.paymentMethod.ifBlank { "INVOICE" },
                            agreed_price = item.price,
                            postage_amount = if (idx == 0) ord.shippingAmount else 0.0,
                            currency = item.currency.ifBlank { ord.currency },
                            payment_reference = ord.orderNumber,
                            status = mappedStatus,
                            reserved_at = ord.createdAt,
                            hold_expires_at = ord.expiresAt ?: ord.createdAt,
                            completed_at = ord.dispatchedAt ?: ord.paidAt ?: ord.updatedAt,
                            notes = notes,
                            source_inquiry_id = null,
                            dispatched_at = if (isDispatched) (ord.dispatchedAt ?: ord.updatedAt) else null,
                            tracking_number = ord.trackingNumber,
                            tracking_carrier = null,
                            delivery_method = ord.shippingLabel.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }

        val archive = loadCachedArchiveDocument()
        if (archive != null) {
            val archiveCustomerByEmail = archive.customers
                .filter { it.email.isNotBlank() }
                .associateBy { it.email.trim().lowercase() }
            for (ord in archive.orders) {
                if (ord.customerEmail.isBlank()) continue
                val orderRef = resolveOcfOrderReference(ord) ?: continue
                val normRef = normalizeOrderReferenceKey(orderRef) ?: continue
                if (normRef in existingRefs) continue
                existingRefs.add(normRef)

                val ordKey = resolveOcfOrderKey(ord, orderRef)
                val orderDate = ord.createdAt?.takeIf { it.isNotBlank() }
                    ?: ord.orderDate?.takeIf { it.isNotBlank() }
                    ?: ""
                val archiveDispatchedAt = ord.dispatchedAt ?: ord.paidAt ?: orderDate
                val normalizedEmail = ord.customerEmail.trim().lowercase()
                val archiveAddress = (
                    PostalAddress.fromJson(element = ord.shippingAddress, rawJson = ord.shippingAddressJson)
                        ?: PostalAddress.fromOcfCustomer(archiveCustomerByEmail[normalizedEmail])
                        ?: PostalAddress.fromCustomer(mirroredCustomerByEmail[normalizedEmail])
                    )?.toMultilineString()
                ord.items.forEachIndexed { idx, item ->
                    result.add(
                        Storefront_reservation(
                            reservation_id = if (idx == 0) "res_ocf_$ordKey" else "res_ocf_${ordKey}_${idx + 1}",
                            inventory_item_id = resolveOcfItemInventoryId(item, idx),
                            storefront_listing_id = item.listingId,
                            sku = item.sku?.takeIf { it.isNotBlank() } ?: "ARCHIVE-${idx + 1}",
                            item_title = item.title,
                            buyer_name = ord.customerName.ifBlank { ord.customerEmail },
                            buyer_email = ord.customerEmail.trim(),
                            buyer_postal_address = archiveAddress,
                            payment_method = ord.paymentMethod.ifBlank { "ARCHIVE" },
                            agreed_price = item.resolvedPrice(),
                            postage_amount = if (idx == 0) ord.shippingAmount else 0.0,
                            currency = item.currency.ifBlank { ord.currency },
                            payment_reference = orderRef,
                            status = ReservationStatus.PAID_SOLD.name,
                            reserved_at = orderDate,
                            hold_expires_at = orderDate,
                            completed_at = archiveDispatchedAt,
                            notes = "Archived Order $orderRef [Dispatched]",
                            source_inquiry_id = null,
                            dispatched_at = archiveDispatchedAt.ifBlank { "ARCHIVED" },
                            tracking_number = ord.trackingNumber,
                            tracking_carrier = null,
                            delivery_method = ord.shippingLabel?.takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }

        return result
    }

    /**
     * Builds a unified list of [StorefrontOrderDto] across mirrored Storefront orders, local BackOffice
     * reservations, optional SOLD channel listings, and optional OCF archive orders.
     */
    fun aggregateStorefrontOrders(
        mirroredOrders: List<StorefrontOrderDto> = repository.getAllStorefrontOrders(),
        localReservations: List<Storefront_reservation> = repository.getAllReservations(),
        completedOnly: Boolean = false,
        requireBuyerEmailForReservations: Boolean = false,
        includeSoldListings: Boolean = false,
        includeArchiveFile: Boolean = true,
        truncateDatesToIsoDay: Boolean = false,
        baseUrl: String? = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL),
    ): List<StorefrontOrderDto> {
        val byNormalizedRef = linkedMapOf<String, StorefrontOrderDto>()
        ingestMirroredOrders(byNormalizedRef, mirroredOrders, completedOnly)
        ingestLocalReservations(
            byNormalizedRef = byNormalizedRef,
            localReservations = localReservations,
            completedOnly = completedOnly,
            requireBuyerEmailForReservations = requireBuyerEmailForReservations,
            truncateDatesToIsoDay = truncateDatesToIsoDay,
        )
        if (includeArchiveFile && !baseUrl.isNullOrBlank() && !isLocalLoopbackUrl(baseUrl)) {
            ingestArchiveOrders(
                byNormalizedRef = byNormalizedRef,
                completedOnly = completedOnly,
                requireBuyerEmailForReservations = requireBuyerEmailForReservations,
                truncateDatesToIsoDay = truncateDatesToIsoDay,
            )
        }
        if (includeSoldListings) {
            ingestSoldListingOrders(byNormalizedRef, truncateDatesToIsoDay)
        }
        return byNormalizedRef.values.sortedByDescending { it.createdAt }
    }

    private fun ingestMirroredOrders(
        byNormalizedRef: MutableMap<String, StorefrontOrderDto>,
        mirroredOrders: List<StorefrontOrderDto>,
        completedOnly: Boolean,
    ) {
        for (ord in mirroredOrders) {
            if (completedOnly && !isCompletedOrderStatus(ord.status)) continue
            val key = normalizeOrderReferenceKey(ord.orderNumber) ?: ord.id
            byNormalizedRef[key] = ord
        }
    }

    private fun ingestLocalReservations(
        byNormalizedRef: MutableMap<String, StorefrontOrderDto>,
        localReservations: List<Storefront_reservation>,
        completedOnly: Boolean,
        requireBuyerEmailForReservations: Boolean,
        truncateDatesToIsoDay: Boolean,
    ) {
        try {
            val eligibleStatuses = if (completedOnly) {
                setOf(ReservationStatus.PAID_SOLD.name)
            } else {
                setOf(ReservationStatus.PAID_SOLD.name, ReservationStatus.PENDING_PAYMENT.name)
            }
            val filteredReservations = localReservations.filter { res ->
                res.status.uppercase() in eligibleStatuses &&
                    (!requireBuyerEmailForReservations || !res.buyer_email.isNullOrBlank())
            }
            val groupedByRef = filteredReservations.groupBy { res ->
                res.payment_reference?.takeIf { it.isNotBlank() } ?: res.reservation_id
            }
            for ((rawRef, grp) in groupedByRef) {
                val normKey = normalizeOrderReferenceKey(rawRef) ?: rawRef.uppercase()
                if (byNormalizedRef.containsKey(normKey)) continue

                val first = grp.first()
                val subtotal = grp.sumOf { it.agreed_price }
                // Sum postage across all reservation lines in the order group (primary line holds order postage)
                val shipping = grp.sumOf { it.postage_amount }
                val ordId = "ord_local_${first.reservation_id}"
                val cleanEmail = first.buyer_email?.trim().orEmpty()
                val custId = if (cleanEmail.isNotBlank()) {
                    "cust_local_${cleanEmail.lowercase().hashCode().toUInt().toString(16)}"
                } else {
                    "cust_local_${first.reservation_id}"
                }
                val isDispatched = grp.any {
                    !it.dispatched_at.isNullOrBlank() ||
                        it.notes?.contains("[DISPATCHED", ignoreCase = true) == true
                }
                val dispatchedAt = grp.firstNotNullOfOrNull { it.dispatched_at?.takeIf(String::isNotBlank) }
                val trackingNumber = grp.firstNotNullOfOrNull { it.tracking_number?.takeIf(String::isNotBlank) }
                val deliveryMethod = grp.firstNotNullOfOrNull { it.delivery_method?.takeIf(String::isNotBlank) }
                val status = when {
                    isDispatched && !completedOnly -> "DISPATCHED"
                    ReservationStatus.fromRaw(first.status) == ReservationStatus.PAID_SOLD ->
                        if (isDispatched && !truncateDatesToIsoDay) "DISPATCHED" else "PAID"
                    else -> "AWAITING_INVOICE_PAYMENT"
                }
                val createdAtRaw = if (truncateDatesToIsoDay) {
                    (first.completed_at ?: first.reserved_at).take(10)
                } else {
                    first.reserved_at
                }
                val updatedAtRaw = if (truncateDatesToIsoDay) {
                    createdAtRaw
                } else {
                    dispatchedAt ?: first.completed_at ?: first.reserved_at
                }
                val shippingAddrJson = PostalAddress.fromRawText(first.buyer_postal_address)?.toCanonicalJson() ?: "{}"

                byNormalizedRef[normKey] = StorefrontOrderDto(
                    id = ordId,
                    orderNumber = rawRef,
                    customerId = custId,
                    customerEmail = cleanEmail,
                    customerName = first.buyer_name,
                    status = status,
                    paymentMethod = first.payment_method,
                    paymentReference = rawRef,
                    subtotalAmount = subtotal,
                    shippingOptionId = "standard",
                    shippingLabel = deliveryMethod ?: if (completedOnly) "Postal Delivery" else "Standard Delivery",
                    shippingAmount = shipping,
                    taxAmount = 0.0,
                    taxLabel = null,
                    totalAmount = subtotal + shipping,
                    currency = first.currency,
                    shippingAddressJson = shippingAddrJson,
                    dispatchedAt = dispatchedAt,
                    trackingNumber = trackingNumber,
                    createdAt = createdAtRaw,
                    updatedAt = updatedAtRaw,
                    items = grp.mapIndexed { idx, res ->
                        StorefrontOrderItemDto(
                            id = "${ordId}_item_$idx",
                            orderId = ordId,
                            inventoryItemId = res.inventory_item_id,
                            listingId = res.storefront_listing_id,
                            sku = res.sku,
                            title = res.item_title,
                            price = res.agreed_price,
                            currency = res.currency,
                        )
                    },
                )
            }
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
                "UnifiedOrderAggregator",
                "Failed to aggregate local reservations into unified orders: ${e.message ?: e::class.simpleName}",
                e,
            )
        }
    }

    private fun ingestArchiveOrders(
        byNormalizedRef: MutableMap<String, StorefrontOrderDto>,
        completedOnly: Boolean,
        requireBuyerEmailForReservations: Boolean,
        truncateDatesToIsoDay: Boolean,
    ) {
        val archive = loadCachedArchiveDocument() ?: return
        for (ord in archive.orders) {
            val normStatus = ord.status.trim().uppercase()
            if (completedOnly && normStatus.isNotEmpty() && !isCompletedOrderStatus(normStatus)) continue
            if (requireBuyerEmailForReservations && ord.customerEmail.isBlank()) continue
            val orderNum = resolveOcfOrderReference(ord) ?: continue
            val normKey = normalizeOrderReferenceKey(orderNum) ?: orderNum.uppercase()
            if (byNormalizedRef.containsKey(normKey)) continue

            val ordKey = resolveOcfOrderKey(ord, orderNum)
            val ordId = ord.id?.takeIf { it.isNotBlank() } ?: "ord_ocf_$ordKey"
            val custId = ord.customerId?.takeIf { it.isNotBlank() } ?: "cust_ocf_$ordKey"
            val rawCreated = (ord.createdAt?.takeIf { it.isNotBlank() } ?: ord.orderDate).orEmpty()
            val orderDate = if (truncateDatesToIsoDay) rawCreated.take(10) else rawCreated
            val updatedDate = if (truncateDatesToIsoDay) {
                ord.updatedAt?.take(10) ?: orderDate
            } else {
                ord.updatedAt ?: orderDate
            }
            val mappedItems = ord.items.mapIndexed { idx, item ->
                StorefrontOrderItemDto(
                    id = item.id?.takeIf { it.isNotBlank() } ?: "${ordId}_item_$idx",
                    orderId = ordId,
                    inventoryItemId = resolveOcfItemInventoryId(item, idx),
                    listingId = item.listingId,
                    sku = item.sku,
                    title = item.title,
                    price = item.resolvedPrice(),
                    currency = item.currency.ifBlank { ord.currency.ifBlank { "GBP" } },
                )
            }
            val computedSubtotal = ord.subtotalAmount ?: mappedItems.sumOf { it.price }
            val computedTotal = if (ord.totalAmount > 0.0 || computedSubtotal <= 0.0) {
                ord.totalAmount
            } else {
                computedSubtotal + ord.shippingAmount + ord.taxAmount
            }

            byNormalizedRef[normKey] = StorefrontOrderDto(
                id = ordId,
                orderNumber = orderNum,
                customerId = custId,
                customerEmail = ord.customerEmail.trim(),
                customerName = ord.customerName.ifBlank { "Archived Collector" },
                status = ord.status.ifBlank { "DISPATCHED" },
                paymentMethod = ord.paymentMethod.ifBlank { "ARCHIVE" },
                paymentReference = ord.paymentReference ?: orderNum,
                subtotalAmount = computedSubtotal,
                shippingOptionId = ord.shippingOptionId ?: "standard",
                shippingLabel = ord.shippingLabel ?: "Archived Delivery",
                shippingAmount = ord.shippingAmount,
                taxAmount = ord.taxAmount,
                taxLabel = ord.taxLabel,
                totalAmount = computedTotal,
                currency = ord.currency.ifBlank { "GBP" },
                createdAt = orderDate,
                updatedAt = updatedDate,
                items = mappedItems,
            )
        }
    }

    private fun ingestSoldListingOrders(
        byNormalizedRef: MutableMap<String, StorefrontOrderDto>,
        truncateDatesToIsoDay: Boolean,
    ) {
        try {
            val coveredItemIds = byNormalizedRef.values
                .flatMap { ord -> ord.items.map { it.inventoryItemId } }
                .toSet()
            val coveredSkus = byNormalizedRef.values
                .flatMap { ord -> ord.items.mapNotNull { it.sku?.trim()?.uppercase()?.takeIf(String::isNotEmpty) } }
                .toSet()
            val soldListings: List<Storefront_listing> = repository.getListingsByStatus(BackofficeListingStatus.SOLD.name)
            for (lst in soldListings) {
                if (lst.inventory_item_id in coveredItemIds || lst.sku.trim().uppercase() in coveredSkus) continue
                val ordNum = lst.external_listing_id?.takeIf { it.isNotBlank() } ?: "SALE-${lst.sku}"
                val normKey = normalizeOrderReferenceKey(ordNum) ?: ordNum.uppercase()
                if (byNormalizedRef.containsKey(normKey)) continue

                val price = lst.asking_price ?: 0.0
                val rawDate = lst.last_synced_at ?: lst.updated_at
                val dateStr = if (truncateDatesToIsoDay) rawDate.take(10) else rawDate
                val ordId = "ord_listing_${lst.inventory_item_id}"
                byNormalizedRef[normKey] = StorefrontOrderDto(
                    id = ordId,
                    orderNumber = ordNum,
                    customerId = "cust_channel_${lst.target_channel.lowercase()}",
                    customerEmail = "",
                    customerName = "${lst.target_channel.uppercase()} Buyer",
                    status = "PAID",
                    paymentMethod = lst.target_channel.uppercase(),
                    paymentReference = ordNum,
                    subtotalAmount = price,
                    shippingOptionId = "channel",
                    shippingLabel = "${lst.target_channel} Shipping",
                    shippingAmount = 0.0,
                    taxAmount = 0.0,
                    taxLabel = null,
                    totalAmount = price,
                    currency = lst.currency,
                    createdAt = dateStr,
                    updatedAt = dateStr,
                    items = listOf(
                        StorefrontOrderItemDto(
                            id = "${ordId}_item_0",
                            orderId = ordId,
                            inventoryItemId = lst.inventory_item_id,
                            sku = lst.sku,
                            title = lst.listing_title_override ?: lst.sku,
                            price = price,
                            currency = lst.currency,
                        ),
                    ),
                )
            }
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn(
                "UnifiedOrderAggregator",
                "Failed to synthesize orders from SOLD listings: ${e.message ?: e::class.simpleName}",
                e,
            )
        }
    }

    /**
     * Builds an index of order references by `inventoryItemId` and uppercase `SKU` across
     * active/completed local reservations, mirrored Storefront orders, and any configured OCF archive.
     */
    fun buildOrderReferenceLookup(
        reservations: List<Storefront_reservation> = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "UnifiedOrderAggregator",
            "Failed to load reservations for order reference lookup",
            emptyList(),
        ) { repository.getAllReservations() },
        mirroredOrders: List<StorefrontOrderDto> = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "UnifiedOrderAggregator",
            "Failed to load mirrored orders for order reference lookup",
            emptyList(),
        ) { repository.getAllStorefrontOrders() },
    ): OrderReferenceLookup {
        val byItemId = mutableMapOf<String, String>()
        val bySku = mutableMapOf<String, String>()

        val sortedReservations = reservations.sortedByDescending {
            when (ReservationStatus.fromRaw(it.status)) {
                ReservationStatus.PAID_SOLD -> 2
                ReservationStatus.PENDING_PAYMENT -> 1
                else -> 0
            }
        }
        for (res in sortedReservations) {
            if (res.status.uppercase() in listOf("EXPIRED_RELEASED", "CANCELLED")) continue
            val ref = res.payment_reference?.takeIf { it.isNotBlank() }?.removePrefix("REF-") ?: res.reservation_id
            if (res.inventory_item_id.isNotBlank() && !byItemId.containsKey(res.inventory_item_id)) {
                byItemId[res.inventory_item_id] = ref
            }
            if (res.sku.isNotBlank() && !bySku.containsKey(res.sku.uppercase())) {
                bySku[res.sku.uppercase()] = ref
            }
        }

        for (ord in mirroredOrders) {
            if (ord.status.uppercase() in listOf("CANCELLED", "EXPIRED", "RELEASED", "CHECKOUT_LOCK")) continue
            val ref = ord.orderNumber.trim().removePrefix("REF-").takeIf { it.isNotBlank() } ?: continue
            for (item in ord.items) {
                if (item.inventoryItemId.isNotBlank() && !byItemId.containsKey(item.inventoryItemId)) {
                    byItemId[item.inventoryItemId] = ref
                }
                val sku = item.sku?.takeIf { it.isNotBlank() }
                if (sku != null && !bySku.containsKey(sku.uppercase())) {
                    bySku[sku.uppercase()] = ref
                }
            }
        }

        val archive = loadCachedArchiveDocument()
        if (archive != null) {
            for (ord in archive.orders) {
                val ref = resolveOcfOrderReference(ord) ?: continue
                for (item in ord.items) {
                    val refItemId = (item.inventoryItemId ?: item.referenceItemId)?.takeIf { it.isNotBlank() }
                    if (refItemId != null && !byItemId.containsKey(refItemId)) {
                        byItemId[refItemId] = ref
                    }
                    val itemSku = item.sku?.takeIf { it.isNotBlank() }
                    if (itemSku != null && !bySku.containsKey(itemSku.uppercase())) {
                        bySku[itemSku.uppercase()] = ref
                    }
                }
            }
        }

        return OrderReferenceLookup(byItemId = byItemId, bySku = bySku)
    }

    /**
     * Reconciles [existingListings] with all completed/paid orders from the Storefront mirror,
     * local reservations, and any configured OCF archive:
     *  - Marks any existing listing whose item/SKU was sold in a completed order as `SOLD` (with the order's sale timestamp).
     *  - Synthesizes virtual `SOLD` [Storefront_listing] rows for historical/archived sold order items
     *    that do not have a row in `storefront_listing`, so the **Sold & Archive** tab in Listings is complete.
     */
    fun mergeListingsWithCompletedOrderItems(
        existingListings: List<Storefront_listing> = repository.getAllListings(),
        completedOrders: List<StorefrontOrderDto> = aggregateStorefrontOrders(
            completedOnly = true,
            includeSoldListings = false,
            includeArchiveFile = true,
            truncateDatesToIsoDay = false,
        ),
    ): List<Storefront_listing> {
        if (completedOrders.isEmpty()) return existingListings

        data class SoldOrderItemMeta(
            val order: StorefrontOrderDto,
            val item: StorefrontOrderItemDto,
            val soldAt: String,
        )

        val soldByItemId = linkedMapOf<String, SoldOrderItemMeta>()
        val soldBySku = linkedMapOf<String, SoldOrderItemMeta>()

        for (ord in completedOrders) {
            val soldAt = ord.dispatchedAt?.takeIf { it.isNotBlank() }
                ?: ord.paidAt?.takeIf { it.isNotBlank() }
                ?: ord.updatedAt.takeIf { it.isNotBlank() }
                ?: ord.createdAt
            for (item in ord.items) {
                val itemId = item.inventoryItemId.trim()
                val skuKey = item.sku?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                val meta = SoldOrderItemMeta(order = ord, item = item, soldAt = soldAt)
                if (itemId.isNotEmpty() && !soldByItemId.containsKey(itemId)) {
                    soldByItemId[itemId] = meta
                }
                if (skuKey != null && !soldBySku.containsKey(skuKey)) {
                    soldBySku[skuKey] = meta
                }
            }
        }

        val coveredItemIds = mutableSetOf<String>()
        val coveredSkus = mutableSetOf<String>()
        val updatedExisting = existingListings.map { listing ->
            val itemId = listing.inventory_item_id
            val skuKey = listing.sku.trim().uppercase()
            coveredItemIds.add(itemId)
            if (skuKey.isNotEmpty()) coveredSkus.add(skuKey)

            val soldMeta = soldByItemId[itemId] ?: soldBySku[skuKey]
            if (soldMeta != null && listing.listing_status !in listOf(BackofficeListingStatus.SOLD.name, BackofficeListingStatus.ENDED.name)) {
                listing.copy(
                    listing_status = BackofficeListingStatus.SOLD.name,
                    asking_price = listing.asking_price?.takeIf { it > 0.0 } ?: soldMeta.item.price,
                    last_synced_at = soldMeta.soldAt.ifBlank { listing.last_synced_at },
                )
            } else {
                listing
            }
        }

        val synthesizedSold = mutableListOf<Storefront_listing>()
        for (ord in completedOrders) {
            val soldAt = ord.dispatchedAt?.takeIf { it.isNotBlank() }
                ?: ord.paidAt?.takeIf { it.isNotBlank() }
                ?: ord.updatedAt.takeIf { it.isNotBlank() }
                ?: ord.createdAt
            val targetChannel = ChannelPolicy.DIRECT_CHANNEL
            for ((idx, item) in ord.items.withIndex()) {
                val itemId = item.inventoryItemId.trim().ifEmpty { "ord_item_${ord.id}_$idx" }
                val rawSku = item.sku?.trim()?.takeIf { it.isNotEmpty() }
                val skuKey = rawSku?.uppercase()
                if (itemId in coveredItemIds || (skuKey != null && skuKey in coveredSkus)) {
                    continue
                }
                coveredItemIds.add(itemId)
                if (skuKey != null) coveredSkus.add(skuKey)

                val effectiveSku = rawSku ?: "ARCH-${ord.orderNumber.takeLast(6)}-${idx + 1}"
                synthesizedSold.add(
                    Storefront_listing(
                        inventory_item_id = itemId,
                        storefront_listing_id = item.listingId ?: "lst_${ord.id}_$idx",
                        sku = effectiveSku,
                        target_channel = targetChannel,
                        channel_custom_name = null,
                        external_listing_id = ord.orderNumber,
                        external_listing_url = null,
                        showcase_url = null,
                        listing_status = BackofficeListingStatus.SOLD.name,
                        asking_price = item.price,
                        currency = item.currency.ifBlank { ord.currency.ifBlank { "GBP" } },
                        allow_best_offer = 0L,
                        auto_accept_price = null,
                        minimum_offer_price = null,
                        listing_title_override = item.title.ifBlank { effectiveSku },
                        seller_notes = null,
                        payload_json = "{}",
                        last_error_message = null,
                        last_synced_at = soldAt,
                        created_at = ord.createdAt.ifBlank { soldAt },
                        updated_at = ord.updatedAt.ifBlank { soldAt },
                    ),
                )
            }
        }

        return updatedExisting + synthesizedSold
    }

    private data class CachedArchiveEntry(
        val path: String,
        val lastModified: Long,
        val document: OcfDocument,
    )

    companion object {
        @Volatile
        private var cachedArchive: CachedArchiveEntry? = null

        fun clearArchiveCache() {
            cachedArchive = null
        }

        fun normalizeOrderReferenceKey(rawRef: String?): String? =
            rawRef?.trim()?.removePrefix("REF-")?.uppercase()?.takeIf { it.isNotBlank() }

        fun isLocalLoopbackUrl(url: String?): Boolean =
            !url.isNullOrBlank() && (url.contains("127.0.0.1") || url.contains("localhost"))

        fun isCompletedOrderStatus(status: String): Boolean =
            status.trim().uppercase() in listOf("PAID", "DISPATCHED", "COMPLETED", ReservationStatus.PAID_SOLD.name)

        fun resolveOcfOrderReference(ord: OcfOrder): String? {
            val rawOrderId = ord.orderId?.contentOrNull?.takeIf { it.isNotBlank() }
            return ord.orderNumber?.takeIf { it.isNotBlank() }
                ?: ord.orderReference?.takeIf { it.isNotBlank() }
                ?: rawOrderId?.let { "LEGACY-$it" }
                ?: ord.id?.takeIf { it.isNotBlank() }
        }

        private fun resolveOcfOrderKey(ord: OcfOrder, resolvedRef: String): String {
            val rawOrderId = ord.orderId?.contentOrNull?.takeIf { it.isNotBlank() }
            return rawOrderId ?: ord.id ?: resolvedRef.replace(Regex("[^A-Za-z0-9_-]"), "_")
        }

        private fun resolveOcfItemInventoryId(item: OcfOrderItem, index: Int): String =
            item.inventoryItemId?.takeIf { it.isNotBlank() }
                ?: item.referenceItemId?.takeIf { it.isNotBlank() }
                ?: "ocf_${item.drupalNid?.contentOrNull ?: index}"
    }
}
