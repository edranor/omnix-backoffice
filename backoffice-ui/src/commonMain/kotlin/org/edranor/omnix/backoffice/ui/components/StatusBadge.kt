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

package org.edranor.omnix.backoffice.ui.components

import org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.WarehouseItemStatus
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.ActivePillBg
import org.edranor.omnix.backoffice.theme.ActivePillText
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.EndedPillBg
import org.edranor.omnix.backoffice.theme.EndedPillText
import org.edranor.omnix.backoffice.theme.ErrorPillBg
import org.edranor.omnix.backoffice.theme.ErrorPillText
import org.edranor.omnix.backoffice.theme.QueuedPillBg
import org.edranor.omnix.backoffice.theme.QueuedPillText
import org.edranor.omnix.backoffice.theme.ReservedPillBg
import org.edranor.omnix.backoffice.theme.ReservedPillText
import org.edranor.omnix.backoffice.theme.SoldPillBg
import org.edranor.omnix.backoffice.theme.SoldPillText

@Composable
fun StatusBadge(
    status: String,
    modifier: Modifier = Modifier,
) {
    val norm = status.trim().uppercase()
    val (bgColor, textColor) = when (norm) {
        BackofficeListingStatus.ACTIVE.name, ReservationStatus.PAID_SOLD.name, "ITEM_PUBLISHED", "QUEUE_DRAINED", "ITEM_RELISTED" -> ActivePillBg to ActivePillText
        BackofficeListingStatus.RESERVED.name, ReservationStatus.PENDING_PAYMENT.name, "PENDING", InquiryStatus.UNREAD.name, InquiryStatus.CONVERTED.name, InquiryStatus.CONVERTED_TO_HOLD.name, "ITEM_RESERVED", "INQUIRY_RECEIVED" -> ReservedPillBg to ReservedPillText
        BackofficeListingStatus.QUEUED.name, WarehouseItemStatus.FOR_SALE.name, InquiryStatus.REPLIED.name, "LISTING_REVISED", "HOLD_RELEASED" -> QueuedPillBg to QueuedPillText
        BackofficeListingStatus.SOLD.name, "ITEM_SOLD" -> SoldPillBg to SoldPillText
        BackofficeListingStatus.ENDED.name, InquiryStatus.CLOSED.name, ReservationStatus.EXPIRED_RELEASED.name, "LISTING_ENDED" -> EndedPillBg to EndedPillText
        BackofficeListingStatus.ERROR.name, ReservationStatus.CANCELLED.name, "LISTING_ERROR", "ORDER_REFUNDED" -> ErrorPillBg to ErrorPillText
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    val displayText = when (norm) {
        BackofficeListingStatus.RESERVED.name, InquiryStatus.CONVERTED_TO_HOLD.name, InquiryStatus.CONVERTED.name, "HELD", "ON_HOLD", "ON HOLD" -> "ON HOLD"
        ReservationStatus.PAID_SOLD.name -> "PAID"
        ReservationStatus.CANCELLED.name -> "CANCELLED"
        "ORDER_REFUNDED" -> "ORDER REFUNDED"
        "ITEM_RESERVED" -> "ITEM ON HOLD"
        "ITEM_RELISTED" -> "ITEM RELISTED"
        "INQUIRY_RECEIVED" -> "ENQUIRY RECEIVED"
        ReservationStatus.EXPIRED_RELEASED.name -> "RELEASED"
        else -> norm.replace('_', ' ')
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bgColor)
            .padding(horizontal = Dimens.badgePaddingHorizontal, vertical = Dimens.badgePaddingVertical),
    ) {
        Text(
            text = displayText,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
