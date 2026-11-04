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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
fun ChannelBadge(
    channel: String,
    modifier: Modifier = Modifier,
) {
    val norm = channel.trim().uppercase()
    val (label, borderColor, textColor) = when (norm) {
        "EBAY" -> Triple("eBay", Color(0xFFE53238), Color(0xFFE53238))
        "COLNECT" -> Triple("Colnect", Color(0xFFF57C00), Color(0xFFF57C00))
        "DIRECT", "SHOWCASE" -> Triple("Showcase (Direct)", OmnixNavy, OmnixNavy)
        else -> Triple(channel, Color.Gray, Color.Gray)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .border(1.dp, borderColor.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
            .background(borderColor.copy(alpha = 0.08f))
            .padding(horizontal = Dimens.badgePaddingHorizontal, vertical = Dimens.badgePaddingVertical),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
