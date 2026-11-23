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

import kotlinx.serialization.Serializable
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus

@Serializable
data class SaveReservationParams(
    val reservationId: String,
    val inventoryItemId: String,
    val storefrontListingId: String?,
    val sku: String,
    val itemTitle: String,
    val buyerName: String,
    val buyerEmail: String?,
    val buyerPostalAddress: String?,
    val paymentMethod: String = "CHEQUE",
    val agreedPrice: Double,
    val postageAmount: Double = 0.0,
    val currency: String = "GBP",
    val paymentReference: String? = null,
    val status: String = ReservationStatus.PENDING_PAYMENT.name,
    val reservedAt: String,
    val holdExpiresAt: String,
    val completedAt: String? = null,
    val notes: String? = null,
    val sourceInquiryId: String? = null,
    val dispatchedAt: String? = null,
    val trackingNumber: String? = null,
    val trackingCarrier: String? = null,
    val deliveryMethod: String? = null,
)
