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

package org.edranor.omnix.backoffice.ui.cms

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun AnnouncementTab(
    state: StorefrontCmsUiState,
    viewModel: StorefrontCmsViewModel,
) {
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Dimens.paddingLarge)
                .verticalScroll(rememberScrollState()),
        ) {
            StorefrontAnnouncementSection(state = state, viewModel = viewModel)
        }
    }
}

@Composable
internal fun StorefrontAnnouncementSection(
    state: StorefrontCmsUiState,
    viewModel: StorefrontCmsViewModel,
) {
    Text(text = "Flash Announcement Banner", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = "Display a top-of-page notice on your public storefront for special offers, new stock drops, coin fairs, or holiday dispatch dates.",
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    Card(
        modifier = Modifier.fillMaxWidth(0.85f),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Campaign, contentDescription = null, tint = OmnixNavy, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text("Show Announcement Banner", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OmnixNavy)
                        Text(
                            text = if (state.announcementEnabled) "Banner will appear on Storefront after you click Save & Publish." else "Hidden on Storefront (your saved message is kept for reuse).",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = state.announcementEnabled,
                    onCheckedChange = { viewModel.updateAnnouncement(enabled = it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            if (state.announcementMessage.isNotBlank()) {
                AnnouncementBannerPreview(
                    message = state.announcementMessage,
                    style = state.announcementStyle,
                    linkLabel = state.announcementLinkLabel,
                    isEnabled = state.announcementEnabled,
                )
            }

            HorizontalDivider()

            OutlinedTextField(
                value = state.announcementMessage,
                onValueChange = { viewModel.updateAnnouncement(message = it.take(180)) },
                label = { Text("Banner Message") },
                placeholder = { Text("e.g. 10% off Victorian Silver this weekend — or holiday dispatch notice") },
                supportingText = { Text("${state.announcementMessage.length}/180 characters") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Style:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(
                    "INFO" to "Info",
                    "PROMO" to "Offer / Promo",
                    "NOTICE" to "Holiday / Notice",
                ).forEach { (code, label) ->
                    val selected = state.announcementStyle.equals(code, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .border(
                                1.dp,
                                if (selected) OmnixNavy else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(6.dp),
                            )
                            .clickable { viewModel.updateAnnouncement(style = code) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.announcementExpiresAt,
                    onValueChange = { viewModel.updateAnnouncement(expiresAt = it.take(10)) },
                    label = { Text("Auto-Expire Date (optional)") },
                    placeholder = { Text("YYYY-MM-DD") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.announcementLinkLabel,
                    onValueChange = { viewModel.updateAnnouncement(linkLabel = it.take(40)) },
                    label = { Text("Link Label (optional)") },
                    placeholder = { Text("e.g. View Offers") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = state.announcementLinkUrl,
                    onValueChange = { viewModel.updateAnnouncement(linkUrl = it.take(200)) },
                    label = { Text("Link URL (optional)") },
                    placeholder = { Text("/terms or https://...") },
                    modifier = Modifier.weight(1.4f),
                    singleLine = true,
                )
            }
        }
    }
}

@Composable
private fun AnnouncementBannerPreview(
    message: String,
    style: String,
    linkLabel: String,
    isEnabled: Boolean,
) {
    val (bgColor, fgColor) = when (style.uppercase()) {
        "PROMO" -> OmnixColors.WarningContainerSoft to OmnixColors.WarningAmber
        "NOTICE" -> OmnixColors.ErrorContainer to OmnixColors.ErrorDark
        else -> OmnixNavy to Color.White
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (isEnabled) bgColor else bgColor.copy(alpha = 0.45f))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            color = fgColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (linkLabel.isNotBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = linkLabel,
                color = fgColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
            )
        }
    }
}
