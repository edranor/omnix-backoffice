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

package org.edranor.omnix.backoffice.storefront.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.database.Storefront_customer
import org.edranor.omnix.backoffice.database.Storefront_order
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerAddressDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontCustomerDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.util.runCatchingNonFatal

/**
 * Focused store for local Storefront customer and order mirror persistence.
 */
internal class BackofficeCustomerOrderStore(
    db: BackofficeDatabase,
    private val json: Json,
    private val withWriteLock: (() -> Unit) -> Unit,
    private val transaction: (() -> Unit) -> Unit,
) {
    private val queries = db.backofficeDatabaseQueries

    fun upsertStorefrontCustomers(
        customers: List<StorefrontCustomerDto>,
        syncedAt: Long = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis(),
    ) {
        if (customers.isEmpty()) return
        transaction {
            for (cust in customers) {
                val cleanEmail = cust.email.trim().lowercase()
                val existingHash = (
                    queries.getStorefrontCustomerById(cust.id).executeAsOneOrNull()
                        ?: cleanEmail.takeIf { it.isNotBlank() }?.let {
                            queries.getStorefrontCustomerByEmail(it).executeAsOneOrNull()
                        }
                )?.password_hash
                val resolvedHash = cust.passwordHash?.takeIf { it.isNotBlank() } ?: existingHash
                if (cleanEmail.isNotBlank()) {
                    queries.deleteStorefrontCustomerByEmailExceptId(email = cleanEmail, keepId = cust.id)
                }
                val addressesJson = json.encodeToString(
                    ListSerializer(StorefrontCustomerAddressDto.serializer()),
                    cust.addresses,
                )
                queries.upsertStorefrontCustomer(
                    id = cust.id,
                    email = cleanEmail,
                    name = cust.name,
                    phone = cust.phone,
                    password_hash = resolvedHash,
                    email_verified = if (cust.emailVerified) 1L else 0L,
                    status = cust.status,
                    invoice_requested = if (cust.invoiceRequested) 1L else 0L,
                    invoice_requested_at = cust.invoiceRequestedAt,
                    invoice_approved = if (cust.invoiceApproved) 1L else 0L,
                    invoice_approved_at = cust.invoiceApprovedAt,
                    abandoned_lock_count = cust.abandonedLockCount.toLong(),
                    notes = cust.notes,
                    order_count = cust.orderCount.toLong(),
                    paid_order_count = cust.paidOrderCount.toLong(),
                    total_spent = cust.totalSpent,
                    addresses_json = addressesJson,
                    created_at = cust.createdAt,
                    updated_at = cust.updatedAt,
                    synced_at = syncedAt,
                )
            }
        }
    }

    fun getAllStorefrontCustomers(): List<StorefrontCustomerDto> =
        queries.getAllStorefrontCustomers().executeAsList().map(::toCustomerDto)

    fun countStorefrontCustomers(): Long =
        queries.countStorefrontCustomers().executeAsOne()

    fun deleteStorefrontCustomer(customerId: String) {
        withWriteLock {
            queries.deleteStorefrontCustomerById(customerId)
        }
    }

    private fun toCustomerDto(row: Storefront_customer): StorefrontCustomerDto {
        val addrs = if (row.addresses_json.isBlank()) {
            emptyList()
        } else {
            runCatchingNonFatal("BackofficeRepository", "Decode customer addresses_json for ${row.id}", emptyList()) {
                json.decodeFromString(
                    ListSerializer(StorefrontCustomerAddressDto.serializer()),
                    row.addresses_json,
                )
            }
        }
        return StorefrontCustomerDto(
            id = row.id,
            email = row.email,
            name = row.name,
            phone = row.phone,
            passwordHash = row.password_hash,
            emailVerified = row.email_verified != 0L,
            status = row.status,
            invoiceRequested = row.invoice_requested != 0L,
            invoiceRequestedAt = row.invoice_requested_at,
            invoiceApproved = row.invoice_approved != 0L,
            invoiceApprovedAt = row.invoice_approved_at,
            abandonedLockCount = row.abandoned_lock_count.toInt(),
            notes = row.notes,
            orderCount = row.order_count.toInt(),
            paidOrderCount = row.paid_order_count.toInt(),
            totalSpent = row.total_spent,
            addresses = addrs,
            createdAt = row.created_at,
            updatedAt = row.updated_at,
        )
    }

    fun upsertStorefrontOrders(
        orders: List<StorefrontOrderDto>,
        syncedAt: Long = org.edranor.omnix.backoffice.platform.PlatformTime.currentEpochMillis(),
    ) {
        if (orders.isEmpty()) return
        transaction {
            for (ord in orders) {
                if (ord.orderNumber.isNotBlank()) {
                    queries.deleteStorefrontOrderByNumberExceptId(orderNumber = ord.orderNumber, keepId = ord.id)
                }
                val itemsJson = json.encodeToString(
                    ListSerializer(StorefrontOrderItemDto.serializer()),
                    ord.items,
                )
                val canonicalShippingAddressJson = org.edranor.omnix.backoffice.storefront.domain.PostalAddress
                    .fromJson(rawJson = ord.shippingAddressJson, json = json)
                    ?.toCanonicalJson(json)
                    ?: "{}"
                queries.upsertStorefrontOrder(
                    id = ord.id,
                    order_number = ord.orderNumber,
                    customer_id = ord.customerId,
                    customer_email = ord.customerEmail,
                    customer_name = ord.customerName,
                    status = ord.status,
                    payment_method = ord.paymentMethod,
                    payment_reference = ord.paymentReference,
                    subtotal_amount = ord.subtotalAmount,
                    shipping_option_id = ord.shippingOptionId,
                    shipping_label = ord.shippingLabel,
                    shipping_amount = ord.shippingAmount,
                    tax_amount = ord.taxAmount,
                    tax_label = ord.taxLabel,
                    total_amount = ord.totalAmount,
                    currency = ord.currency,
                    shipping_address_json = canonicalShippingAddressJson,
                    customer_note = ord.customerNote,
                    invoice_sent_at = ord.invoiceSentAt,
                    paid_at = ord.paidAt,
                    dispatched_at = ord.dispatchedAt,
                    tracking_number = ord.trackingNumber,
                    expires_at = ord.expiresAt,
                    items_json = itemsJson,
                    created_at = ord.createdAt,
                    updated_at = ord.updatedAt,
                    synced_at = syncedAt,
                )
            }
        }
    }

    fun getAllStorefrontOrders(): List<StorefrontOrderDto> =
        queries.getAllStorefrontOrders().executeAsList().map(::toOrderDto)

    fun getStorefrontOrdersByCustomer(customerId: String): List<StorefrontOrderDto> =
        queries.getStorefrontOrdersByCustomer(customerId).executeAsList().map(::toOrderDto)

    fun countStorefrontOrders(): Long =
        queries.countStorefrontOrders().executeAsOne()

    fun deleteStorefrontOrder(orderId: String) {
        withWriteLock {
            queries.deleteStorefrontOrderById(orderId)
        }
    }

    private fun toOrderDto(row: Storefront_order): StorefrontOrderDto {
        val items = if (row.items_json.isBlank()) {
            emptyList()
        } else {
            runCatchingNonFatal("BackofficeRepository", "Decode order items_json for ${row.id}", emptyList()) {
                json.decodeFromString(
                    ListSerializer(StorefrontOrderItemDto.serializer()),
                    row.items_json,
                )
            }
        }
        return StorefrontOrderDto(
            id = row.id,
            orderNumber = row.order_number,
            customerId = row.customer_id,
            customerEmail = row.customer_email,
            customerName = row.customer_name,
            status = row.status,
            paymentMethod = row.payment_method,
            paymentReference = row.payment_reference,
            subtotalAmount = row.subtotal_amount,
            shippingOptionId = row.shipping_option_id,
            shippingLabel = row.shipping_label,
            shippingAmount = row.shipping_amount,
            taxAmount = row.tax_amount,
            taxLabel = row.tax_label,
            totalAmount = row.total_amount,
            currency = row.currency,
            shippingAddressJson = row.shipping_address_json,
            customerNote = row.customer_note,
            invoiceSentAt = row.invoice_sent_at,
            paidAt = row.paid_at,
            dispatchedAt = row.dispatched_at,
            trackingNumber = row.tracking_number,
            expiresAt = row.expires_at,
            createdAt = row.created_at,
            updatedAt = row.updated_at,
            items = items,
        )
    }
}
