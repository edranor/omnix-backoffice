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

import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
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
        "ACTIVE", "PAID_SOLD", "ITEM_PUBLISHED", "QUEUE_DRAINED", "ITEM_RELISTED" -> ActivePillBg to ActivePillText
        "RESERVED", ReservationStatus.PENDING_PAYMENT.name, "PENDING", "UNREAD", "CONVERTED", "CONVERTED_TO_HOLD", "ITEM_RESERVED", "INQUIRY_RECEIVED" -> ReservedPillBg to ReservedPillText
        "QUEUED", "FOR_SALE", "REPLIED", "LISTING_REVISED", "HOLD_RELEASED" -> QueuedPillBg to QueuedPillText
        "SOLD", "ITEM_SOLD" -> SoldPillBg to SoldPillText
        "ENDED", "CLOSED", "EXPIRED_RELEASED", "LISTING_ENDED" -> EndedPillBg to EndedPillText
        "ERROR", "LISTING_ERROR" -> ErrorPillBg to ErrorPillText
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    val displayText = when (norm) {
        "RESERVED", "CONVERTED_TO_HOLD", "CONVERTED", "HELD", "ON_HOLD", "ON HOLD" -> "ON HOLD"
        "PAID_SOLD" -> "PAID"
        "ITEM_RESERVED" -> "ITEM ON HOLD"
        "ITEM_RELISTED" -> "ITEM RELISTED"
        "INQUIRY_RECEIVED" -> "ENQUIRY RECEIVED"
        "EXPIRED_RELEASED" -> "RELEASED"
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
