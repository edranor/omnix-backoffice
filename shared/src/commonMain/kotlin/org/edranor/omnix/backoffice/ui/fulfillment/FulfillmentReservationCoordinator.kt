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

package org.edranor.omnix.backoffice.ui.fulfillment

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.database.Storefront_reservation
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.data.SaveReservationParams
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.ListingLifecycleCoordinator
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.UpdateStorefrontOrderRequest
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import kotlin.random.Random

data class CreateReservationRequest(
    val inventoryItemId: String,
    val itemTitle: String,
    val sku: String,
    val agreedPrice: Double,
    val postageAmount: Double,
    val paymentMethod: String,
    val holdDurationDays: Int,
    val buyerName: String,
    val buyerEmail: String? = null,
    val buyerPostalAddress: String? = null,
    val notes: String? = null,
    val sourceInquiryId: String? = null,
)

internal class FulfillmentReservationCoordinator(
    private val repository: BackofficeRepository,
    private val apiClient: StorefrontApiClient,
    private val lifecycleCoordinator: ListingLifecycleCoordinator,
    private val json: Json,
    private val uiState: MutableStateFlow<FulfillmentUiState>,
    private val scope: CoroutineScope,
    private val onCloseReservationDialog: () -> Unit,
    private val onReloadData: () -> Unit,
) {
    fun createReservation(request: CreateReservationRequest) {
        val inventoryItemId = request.inventoryItemId
        val itemTitle = request.itemTitle
        val sku = request.sku
        val agreedPrice = request.agreedPrice
        val postageAmount = request.postageAmount
        val paymentMethod = request.paymentMethod
        val holdDurationDays = request.holdDurationDays
        val buyerName = request.buyerName
        val buyerEmail = request.buyerEmail
        val buyerPostalAddress = request.buyerPostalAddress
        val notes = request.notes
        val sourceInquiryId = request.sourceInquiryId
        scope.launch {
            val resId = "res_${Random.nextInt(100000, 999999)}"
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val expireStr = PlatformTime.addDaysToNowLocalDateTimeIso(holdDurationDays.toLong())

            val listing = repository.getListing(inventoryItemId)
            val effectiveSourceInquiryId = if (!sourceInquiryId.isNullOrBlank() && repository.getInquiry(sourceInquiryId) != null) {
                sourceInquiryId
            } else null

            repository.saveReservation(
                SaveReservationParams(
                    reservationId = resId,
                    inventoryItemId = inventoryItemId,
                    storefrontListingId = listing?.storefront_listing_id,
                    sku = sku.ifBlank { listing?.sku ?: "SKU-PENDING" },
                    itemTitle = itemTitle,
                    buyerName = buyerName,
                    buyerEmail = buyerEmail,
                    buyerPostalAddress = buyerPostalAddress,
                    paymentMethod = paymentMethod,
                    agreedPrice = agreedPrice,
                    postageAmount = postageAmount,
                    currency = listing?.currency ?: "GBP",
                    paymentReference = "REF-$resId",
                    status = ReservationStatus.PENDING_PAYMENT.name,
                    reservedAt = nowStr,
                    holdExpiresAt = expireStr,
                    notes = notes,
                    sourceInquiryId = effectiveSourceInquiryId,
                ),
            )

            // Synchronize RESERVED status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            var remoteWarning: String? = null
            lifecycleCoordinator.transitionToReserved(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToReservedRequest(
                    inventoryItemId = inventoryItemId,
                    timestamp = nowStr,
                    fallbackSku = sku,
                    fallbackTitle = itemTitle,
                    agreedPrice = agreedPrice,
                    currency = listing?.currency ?: "GBP",
                    onRemoteWarning = { remoteWarning = it },
                ),
            )

            // If converted from inquiry, mark inquiry CONVERTED_TO_HOLD
            if (effectiveSourceInquiryId != null) {
                val currentInq = repository.getInquiry(effectiveSourceInquiryId)
                repository.updateInquiryStatus(
                    inquiryId = effectiveSourceInquiryId,
                    status = "CONVERTED_TO_HOLD",
                    sellerReplyNotes = currentInq?.seller_reply_notes ?: "Converted to reservation",
                )
            }

            val resolvedSku = sku.ifBlank {
                listing?.sku?.takeIf { it.isNotBlank() }
                    ?: listing?.toDerivedDescription(json)
                    ?: "SKU-PENDING"
            }
            repository.logSyncEvent(
                eventId = "evt_hold_$resId",
                timestamp = nowStr,
                eventType = "ITEM_RESERVED",
                inventoryItemId = inventoryItemId,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Placed $resolvedSku on hold for $buyerName (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(agreedPrice, listing?.currency)}).",
            )

            onCloseReservationDialog()
            onReloadData()
            val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
            uiState.update { it.copy(feedbackMessage = "Hold confirmed for $buyerName ($resolvedSku).$warnSuffix") }
        }
    }

    fun getRelatedOrderReservations(reservation: Storefront_reservation): List<Storefront_reservation> {
        val targetRef = resolveOrderReference(reservation)
        val targetStatus = reservation.status.uppercase()
        val matching = repository.getAllReservations().filter {
            resolveOrderReference(it).equals(targetRef, ignoreCase = true) &&
                it.status.uppercase() == targetStatus
        }
        return if (matching.isNotEmpty()) {
            matching.sortedWith(
                compareBy<Storefront_reservation> { reservationItemSequenceIndex(it.reservation_id) }
                    .thenBy { it.reservation_id },
            )
        } else {
            listOf(reservation)
        }
    }

    fun markReservationSold(reservation: Storefront_reservation) {
        scope.launch {
            val nowStr = BackofficeRepository.currentIsoTimestamp()
            val groupItems = getRelatedOrderReservations(reservation)
            val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)

            val remoteWarnings = mutableListOf<String>()
            for (item in groupItems) {
                // 1. Mark sold in repository reservation
                repository.updateReservationStatus(
                    reservationId = item.reservation_id,
                    status = ReservationStatus.PAID_SOLD.name,
                    completedAt = nowStr,
                    notes = (item.notes ?: "") + " [Payment Cleared - Item Sold]",
                )

                // 2. Synchronize SOLD status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
                val listing = lifecycleCoordinator.transitionToSold(
                    org.edranor.omnix.backoffice.storefront.domain.TransitionToSoldRequest(
                        inventoryItemId = item.inventory_item_id,
                        soldPrice = item.agreed_price,
                        soldDate = nowStr,
                        soldTo = item.buyer_name,
                        fallbackSku = item.sku,
                        fallbackTitle = item.item_title,
                        currency = item.currency,
                        baseUrlOverride = sfUrl,
                        tokenOverride = sfToken,
                        onRemoteWarning = { remoteWarnings += it },
                    ),
                )

                repository.logSyncEvent(
                    eventId = "evt_sold_${item.reservation_id}",
                    timestamp = nowStr,
                    eventType = "ITEM_SOLD",
                    inventoryItemId = item.inventory_item_id,
                    channel = listing?.target_channel ?: "DIRECT",
                    summary = "Payment cleared (${item.sku}): sold to ${item.buyer_name} for ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(item.agreed_price, item.currency)}.",
                )
            }

            // 5. Sync PAID status back to Storefront order if linked to an ORD- number
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                try {
                    val ordRes = apiClient.updateOrder(
                        baseUrl = sfUrl,
                        token = sfToken,
                        request = UpdateStorefrontOrderRequest(
                            orderNumber = orderRef,
                            status = "PAID",
                        ),
                    )
                    if (ordRes.isFailure) {
                        remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    remoteWarnings += e.message ?: "Storefront order sync failed"
                }
            }

            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            val msg = if (groupItems.size > 1) {
                "Payment cleared! All ${groupItems.size} items in order marked as SOLD.$warnSuffix"
            } else {
                "Payment cleared! Item marked as SOLD.$warnSuffix"
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun markOrderDispatched(
        reservation: Storefront_reservation,
        trackingNumber: String? = null,
        trackingCarrier: String? = null,
    ) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservation_id) }
            try {
                val nowStr = BackofficeRepository.currentIsoTimestamp()
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val cleanTracking = trackingNumber?.trim()?.takeIf { it.isNotBlank() }
                val cleanCarrier = trackingCarrier?.trim()?.takeIf { it.isNotBlank() }
                val trackingSuffix = if (cleanTracking != null) {
                    val carrier = cleanCarrier?.let { "$it: " } ?: ""
                    " [Dispatched - $carrier$cleanTracking]"
                } else {
                    " [Dispatched]"
                }

                for (item in groupItems) {
                    val baseNotes = stripDispatchedNotesMarker(item.notes).orEmpty()
                    val updatedNotes = (baseNotes + trackingSuffix).trim()
                    repository.updateReservationDispatch(
                        reservationId = item.reservation_id,
                        status = ReservationStatus.PAID_SOLD.name,
                        completedAt = item.completed_at ?: nowStr,
                        dispatchedAt = nowStr,
                        trackingNumber = cleanTracking,
                        trackingCarrier = cleanCarrier,
                        notes = updatedNotes,
                    )
                }

                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
                var remoteWarning: String? = null
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val ordRes = apiClient.updateOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = orderRef,
                                status = "DISPATCHED",
                                trackingNumber = cleanTracking,
                                trackingCarrier = cleanCarrier,
                            ),
                        )
                        if (ordRes.isFailure) {
                            remoteWarning = ordRes.exceptionOrNull()?.message ?: "Storefront dispatch sync failed"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        remoteWarning = e.message ?: "Storefront dispatch sync failed"
                    }
                }

                onReloadData()
                val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Order $orderRef marked as Dispatched${if (cleanTracking != null) " ($cleanTracking)" else ""}.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to mark order as dispatched: ${e.message}",
                    )
                }
            }
        }
    }

    fun undoOrderDispatched(reservation: Storefront_reservation) {
        scope.launch {
            uiState.update { it.copy(dispatchingReservationId = reservation.reservation_id) }
            try {
                val groupItems = getRelatedOrderReservations(reservation)
                val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
                val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
                val orderRef = resolveOrderReference(reservation).removePrefix("REF-")

                for (item in groupItems) {
                    val cleanedNotes = stripDispatchedNotesMarker(item.notes)
                    repository.updateReservationDispatch(
                        reservationId = item.reservation_id,
                        status = ReservationStatus.PAID_SOLD.name,
                        completedAt = item.completed_at,
                        dispatchedAt = null,
                        trackingNumber = null,
                        trackingCarrier = null,
                        notes = cleanedNotes,
                    )
                }

                var remoteWarning: String? = null
                if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                    try {
                        val ordRes = apiClient.updateOrder(
                            baseUrl = sfUrl,
                            token = sfToken,
                            request = UpdateStorefrontOrderRequest(
                                orderNumber = orderRef,
                                status = "PAID",
                                trackingNumber = null,
                                trackingCarrier = null,
                            ),
                        )
                        if (ordRes.isFailure) {
                            remoteWarning = ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        remoteWarning = e.message ?: "Storefront order sync failed"
                    }
                }

                onReloadData()
                val warnSuffix = remoteWarning?.let { " (Storefront sync warning: $it)" }.orEmpty()
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Dispatch status undone for order $orderRef. Status restored to Paid.$warnSuffix",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState.update {
                    it.copy(
                        dispatchingReservationId = null,
                        feedbackMessage = "Failed to undo dispatch: ${e.message}",
                    )
                }
            }
        }
    }

    fun extendHold(reservation: Storefront_reservation, daysToAdd: Int = 7) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val currentExp = reservation.hold_expires_at
            val suffix = currentExp.drop(10).ifBlank { "T12:00:00" }
            val extendedExp = PlatformTime.addDaysToLocalDateIso(currentExp.take(10), daysToAdd.toLong()) + suffix

            for (item in groupItems) {
                repository.extendReservationHold(item.reservation_id, extendedExp)
            }
            onReloadData()
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            uiState.update { it.copy(feedbackMessage = "Hold for $label extended by $daysToAdd days.") }
        }
    }

    fun updateReservationPostage(reservation: Storefront_reservation, postageAmount: Double) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            groupItems.forEachIndexed { idx, item ->
                val itemPostage = if (idx == 0) postageAmount else 0.0
                repository.updateReservationPostage(item.reservation_id, itemPostage)
            }
            val subtotal = groupItems.sumOf { it.agreed_price }
            val label = if (groupItems.size > 1) "order (${groupItems.size} items)" else reservation.sku
            onReloadData()
            uiState.update {
                it.copy(
                    feedbackMessage = "Postage updated to ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(postageAmount, reservation.currency)} for $label (Total: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(subtotal + postageAmount, reservation.currency)}).",
                )
            }
        }
    }

    fun releaseHold(reservation: Storefront_reservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val remoteWarnings = releaseReservationsInternal(groupItems).toMutableList()
            val orderRef = resolveOrderReference(reservation).removePrefix("REF-")
            val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
            val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
            if (!sfUrl.isNullOrBlank() && !sfToken.isNullOrBlank() && orderRef.startsWith("ORD-", ignoreCase = true)) {
                try {
                    val ordRes = apiClient.updateOrder(
                        baseUrl = sfUrl,
                        token = sfToken,
                        request = UpdateStorefrontOrderRequest(
                            orderNumber = orderRef,
                            status = ReservationStatus.CANCELLED.name,
                        ),
                    )
                    if (ordRes.isFailure) {
                        remoteWarnings += ordRes.exceptionOrNull()?.message ?: "Storefront order sync failed"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    remoteWarnings += e.message ?: "Storefront order sync failed"
                }
            }
            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            val msg = if (groupItems.size > 1) {
                "Order hold released. All ${groupItems.size} items restored to AVAILABLE status.$warnSuffix"
            } else {
                "Hold released. Item restored to AVAILABLE status.$warnSuffix"
            }
            uiState.update { it.copy(feedbackMessage = msg) }
        }
    }

    fun releaseSingleItemHold(reservation: Storefront_reservation) {
        scope.launch {
            val groupItems = getRelatedOrderReservations(reservation)
            val remaining = groupItems.filter { it.reservation_id != reservation.reservation_id }
            if (reservation.postage_amount > 0.0 && remaining.isNotEmpty()) {
                val nextPrimary = remaining.first()
                repository.updateReservationPostage(
                    reservationId = nextPrimary.reservation_id,
                    postageAmount = nextPrimary.postage_amount + reservation.postage_amount,
                )
                repository.updateReservationPostage(
                    reservationId = reservation.reservation_id,
                    postageAmount = 0.0,
                )
            }
            val remoteWarnings = releaseReservationsInternal(listOf(reservation))
            onReloadData()
            val warnSuffix = remoteWarnings.distinct().takeIf { it.isNotEmpty() }
                ?.let { " (Storefront sync warning: ${it.joinToString("; ")})" }
                .orEmpty()
            uiState.update {
                it.copy(feedbackMessage = "Released ${reservation.sku} from order. Item restored to AVAILABLE status.$warnSuffix")
            }
        }
    }

    private suspend fun releaseReservationsInternal(itemsToRelease: List<Storefront_reservation>): List<String> {
        val nowStr = BackofficeRepository.currentIsoTimestamp()
        val sfUrl = repository.getSetting(BackofficeSettingKeys.STOREFRONT_URL)
        val sfToken = repository.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN)
        val remoteWarnings = mutableListOf<String>()

        for (item in itemsToRelease) {
            // 1. Mark reservation expired/released
            repository.updateReservationStatus(
                reservationId = item.reservation_id,
                status = ReservationStatus.EXPIRED_RELEASED.name,
                completedAt = nowStr,
                notes = (item.notes ?: "") + " [Hold Released / Item Restored]",
            )

            // 2. Synchronize ACTIVE status across BackOffice DB, Omnix Warehouse DB, and remote Storefront
            val listing = lifecycleCoordinator.transitionToActive(
                org.edranor.omnix.backoffice.storefront.domain.TransitionToActiveRequest(
                    inventoryItemId = item.inventory_item_id,
                    timestamp = nowStr,
                    fallbackSku = item.sku,
                    fallbackTitle = item.item_title,
                    fallbackPrice = item.agreed_price,
                    currency = item.currency,
                    baseUrlOverride = sfUrl,
                    tokenOverride = sfToken,
                    onRemoteWarning = { remoteWarnings += it },
                ),
            )

            repository.logSyncEvent(
                eventId = "evt_rel_${item.reservation_id}",
                timestamp = nowStr,
                eventType = "HOLD_RELEASED",
                inventoryItemId = item.inventory_item_id,
                channel = listing?.target_channel ?: "DIRECT",
                summary = "Released hold (${item.sku}); restored to Active listing.",
            )
        }
        return remoteWarnings
    }
}
