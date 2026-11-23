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

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.PlatformFilePicker
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.jetbrains.compose.resources.decodeToImageBitmap


@Composable
internal fun ContentPagesTab(
    state: StorefrontCmsUiState,
    viewModel: StorefrontCmsViewModel,
    filePicker: PlatformFilePicker? = null,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Page sub-selector
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                0 to "About Us (/about)",
                1 to "Terms & Guarantee (/terms)",
                2 to "Contact & Remittance (/contact)",
            ).forEach { (idx, title) ->
                val isSelected = state.selectedPageTab == idx
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { viewModel.selectPageTab(idx) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(Dimens.spacingMedium))

        // Split Editor & Live Preview
        Row(modifier = Modifier.fillMaxSize()) {
            // Editor Left (weight 1f)
            Card(
                modifier = Modifier.weight(1f).fillMaxHeight(),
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
                    when (state.selectedPageTab) {
                        0 -> {
                            Text("Edit About Page", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.aboutHeadline,
                                onValueChange = { viewModel.updateAboutPage(headline = it) },
                                label = { Text("Page Headline") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            MarkdownImageInsertBar(
                                isUploading = state.isUploadingImage,
                                filePicker = filePicker,
                                existingMarkdown = state.aboutMarkdown,
                                onUploadImage = { path, caption, floatRight ->
                                    viewModel.uploadAndInsertMarkdownImage(path, caption, floatRight)
                                },
                                onUpdateCaption = { caption, floatRight ->
                                    viewModel.updateAboutPageImageMeta(caption, floatRight)
                                },
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                            OutlinedTextField(
                                value = state.aboutMarkdown,
                                onValueChange = { viewModel.updateAboutPage(markdown = it) },
                                label = { Text("About Page Markdown Body") },
                                modifier = Modifier.fillMaxWidth().height(360.dp),
                                maxLines = 50,
                            )
                        }
                        1 -> {
                            Text("Edit Terms & Authenticity Guarantee", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.termsHeadline,
                                onValueChange = { viewModel.updateTermsPage(headline = it) },
                                label = { Text("Terms Headline") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            Text("Flat-Rate Shipping Options", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = OmnixNavy)
                            Text(
                                text = "Define flat-rate postage options shown on the Storefront order screen and in BackOffice Fulfillment.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            state.shippingRateOptions.forEachIndexed { idx, option ->
                                var labelText by remember(option.id, option.label) { mutableStateOf(option.label) }
                                var amountText by remember(option.id, option.amount) { mutableStateOf(org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(option.amount)) }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = amountText,
                                        onValueChange = {
                                            amountText = it
                                            it.toDoubleOrNull()?.let { rate ->
                                                viewModel.updateShippingRateOption(idx, labelText, rate)
                                            }
                                        },
                                        label = { Text("Rate (£)") },
                                        modifier = Modifier.width(105.dp),
                                        singleLine = true,
                                    )
                                    OutlinedTextField(
                                        value = labelText,
                                        onValueChange = {
                                            labelText = it
                                            viewModel.updateShippingRateOption(idx, it, amountText.toDoubleOrNull() ?: option.amount)
                                        },
                                        label = { Text("Shipping Service / Zone Description") },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                    )
                                    IconButton(
                                        onClick = { viewModel.removeShippingRateOption(idx) },
                                        enabled = state.shippingRateOptions.size > 1,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = "Remove Shipping Option",
                                            tint = if (state.shippingRateOptions.size > 1) OmnixColors.Error else MaterialTheme.colorScheme.outline,
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            var newOptionLabel by remember { mutableStateOf("") }
                            var newOptionRate by remember { mutableStateOf("") }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = newOptionRate,
                                    onValueChange = { newOptionRate = it },
                                    label = { Text("New Rate (£)") },
                                    placeholder = { Text("2.95") },
                                    modifier = Modifier.width(105.dp),
                                    singleLine = true,
                                )
                                OutlinedTextField(
                                    value = newOptionLabel,
                                    onValueChange = { newOptionLabel = it },
                                    label = { Text("Add Shipping Option Description") },
                                    placeholder = { Text("e.g. Royal Mail Signed For (UK only)") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                )
                                OutlinedButton(
                                    onClick = {
                                        val rate = newOptionRate.toDoubleOrNull()
                                        if (newOptionLabel.isNotBlank() && rate != null) {
                                            viewModel.addShippingRateOption(newOptionLabel.trim(), rate)
                                            newOptionLabel = ""
                                            newOptionRate = ""
                                        }
                                    },
                                    enabled = newOptionLabel.isNotBlank() && newOptionRate.toDoubleOrNull() != null,
                                ) {
                                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Add")
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = state.restrictedDestinationNotice,
                                onValueChange = { viewModel.updateTermsPage(restrictedNotice = it) },
                                label = { Text("Postal Risk / Restricted Destination Notice (e.g. Russia)") },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 3,
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.termsMarkdown,
                                onValueChange = { viewModel.updateTermsPage(termsMarkdown = it) },
                                label = { Text("Guarantee & Terms Markdown Body") },
                                modifier = Modifier.fillMaxWidth().height(180.dp),
                                maxLines = 40,
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.shippingAndReturnsMarkdown,
                                onValueChange = { viewModel.updateTermsPage(shippingMarkdown = it) },
                                label = { Text("Shipping & Postal Returns Markdown") },
                                modifier = Modifier.fillMaxWidth().height(150.dp),
                                maxLines = 30,
                            )
                        }
                        2 -> {
                            Text("Edit Contact & Remittance Directives", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.contactHeadline,
                                onValueChange = { viewModel.updateContactPage(headline = it) },
                                label = { Text("Contact Headline") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = state.publicEmail,
                                    onValueChange = { viewModel.updateContactPage(email = it) },
                                    label = { Text("Public Contact Email") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                )
                                OutlinedTextField(
                                    value = state.locationSummary,
                                    onValueChange = { viewModel.updateContactPage(location = it) },
                                    label = { Text("Location City / Region") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                )
                            }
                            Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                            OutlinedTextField(
                                value = state.contactMarkdown,
                                onValueChange = { viewModel.updateContactPage(contactMarkdown = it) },
                                label = { Text("Remittance Instructions & Address (Markdown)") },
                                modifier = Modifier.fillMaxWidth().height(300.dp),
                                maxLines = 40,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(Dimens.spacingMedium))

            // Live Preview Right (weight 1f)
            Card(
                modifier = Modifier.weight(1f).fillMaxHeight(),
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "LIVE STOREFRONT PREVIEW",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                            letterSpacing = 1.sp,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(OmnixColors.Success.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("HTML5 Render", color = OmnixColors.Success, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                    val rawContent = when (state.selectedPageTab) {
                        0 -> "# ${state.aboutHeadline}\n\n${state.aboutMarkdown}"
                        1 -> "# ${state.termsHeadline}\n\n${state.termsMarkdown}\n\n${state.shippingAndReturnsMarkdown}"
                        2 -> "# ${state.contactHeadline}\n\n**Email:** ${state.publicEmail}\n**Location:** ${state.locationSummary}\n\n${state.contactMarkdown}"
                        else -> ""
                    }

                    SimpleMarkdownPreview(
                        markdown = rawContent,
                        onLoadImageBytes = { viewModel.loadPreviewImageBytes(it) },
                    )
                }
            }
        }
    }
}




