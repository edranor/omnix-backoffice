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

import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary

object StorefrontPayloadBuilder {

    private val SENSITIVE_ATTRIBUTE_KEYS = setOf(
        "buyer",
        "email",
        "buyer_email",
        "sold to",
        "sold_to",
        "sold date",
        "sold_date",
        "sold price",
        "sold_price",
        "order id",
        "order_id",
        "order",
        "status",
        "channel",
        "sku",
        "drupal nid",
        "drupal_nid",
        "price",
        "source",
        "images",
        "image",
        "original_filename",
        "filename",
        "grade",
        "condition_grade",
        "raw_condition_grade",
    )

    fun buildListingPayload(
        item: WarehouseItemSummary,
        sku: String? = item.sku,
        targetChannel: String = item.targetChannel ?: "DIRECT",
        askingPrice: Double? = item.askingPrice ?: item.purchasePrice,
        currency: String = "GBP",
        allowBestOffer: Boolean = false,
        autoAcceptPrice: Double? = null,
        minimumOfferPrice: Double? = null,
        titleOverride: String? = null,
        sellerNotes: String? = item.sellerNotes,
    ): ListingPayload {
        val channelEvaluation = JurisdictionPolicy.evaluateChannel(
            requestedChannel = targetChannel,
            countryCode = item.countryCode,
            countryName = item.countryName,
        )

        val imageHashes = item.images.mapIndexed { index, img ->
            val role = when {
                img.isPrimary -> "PRIMARY_OBVERSE"
                index == 1 -> "REVERSE"
                else -> img.role
            }
            ListingImageHash(
                hash = img.hash,
                role = role,
                caption = img.caption,
            )
        }

        val pricing = ListingPricing(
            askingPrice = askingPrice,
            currency = currency,
            listingFormat = if (allowBestOffer) ListingFormat.BEST_OFFER else ListingFormat.FIXED_PRICE,
            bestOffer = if (allowBestOffer) {
                BestOfferConfig(
                    enabled = true,
                    autoAcceptPrice = autoAcceptPrice,
                    minimumOfferPrice = minimumOfferPrice,
                )
            } else null,
        )

        val certification = if (!item.certificationService.isNullOrBlank() && !item.certificationNumber.isNullOrBlank()) {
            ListingCertification(
                service = item.certificationService,
                certNumber = item.certificationNumber,
                grade = item.certificationGrade,
            )
        } else null

        val filteredAttributes = item.details
            .filter { it.value.isNotBlank() }
            .filterNot { (key, _) ->
                SENSITIVE_ATTRIBUTE_KEYS.contains(key.trim().lowercase())
            }

        val itemDetails = ListingItemDetails(
            title = titleOverride?.takeIf { it.isNotBlank() } ?: item.title,
            categoryCode = item.categoryCode?.uppercase(),
            countryCode = item.countryCode,
            countryName = item.countryName,
            section = item.section,
            set = item.set,
            theme = item.theme,
            issueYear = item.issueYear,
            faceValue = item.faceValue,
            faceValueInscription = item.faceValueInscription,
            additionalText = item.additionalText,
            sku = sku,
            conditionCode = item.conditionCode,
            conditionName = item.conditionName,
            certification = certification,
            attributes = filteredAttributes,
            sellerNotes = sellerNotes,
            imageHashes = imageHashes,
        )

        return ListingPayload(
            inventoryItemId = item.inventoryItemId,
            targetChannel = channelEvaluation.effectiveChannel.lowercase(),
            pricing = pricing,
            item = itemDetails,
            sku = sku,
            storefrontListingId = item.storefrontListingId,
        )
    }
}
