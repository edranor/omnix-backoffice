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

@Composable
private fun MarkdownImageInsertBar(
    isUploading: Boolean,
    filePicker: PlatformFilePicker?,
    existingMarkdown: String,
    onUploadImage: (filePath: String, caption: String, floatRight: Boolean) -> Unit,
    onUpdateCaption: (caption: String, floatRight: Boolean) -> Unit,
) {
    val existingMeta = remember(existingMarkdown) { extractFirstMarkdownImageMeta(existingMarkdown) }
    var captionText by remember(existingMeta?.caption) { mutableStateOf(existingMeta?.caption ?: "") }
    var floatRight by remember(existingMeta?.floatRight) { mutableStateOf(existingMeta?.floatRight ?: true) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = captionText,
            onValueChange = { captionText = it },
            placeholder = { Text("Image caption (e.g. Shop Display)", fontSize = 11.sp) },
            modifier = Modifier.weight(1f),
            singleLine = true,
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { floatRight = !floatRight },
        ) {
            Checkbox(
                checked = floatRight,
                onCheckedChange = { floatRight = it },
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text("Float Right", fontSize = 11.sp, color = OmnixNavy)
        }

        if (existingMeta != null) {
            val isDirty = captionText.trim() != existingMeta.caption || floatRight != existingMeta.floatRight
            OutlinedButton(
                onClick = { onUpdateCaption(captionText, floatRight) },
                enabled = isDirty && !isUploading,
            ) {
                Text("Update Caption", fontSize = 11.sp)
            }
        }

        OutlinedButton(
            onClick = {
                val picked = filePicker?.pickImageFile("Select Image to Upload & Insert")
                if (picked != null) {
                    onUploadImage(picked, captionText, floatRight)
                }
            },
            enabled = !isUploading && filePicker != null,
        ) {
            if (isUploading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(15.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Upload & Insert Image", fontSize = 11.sp)
        }
    }
}

private val markdownImageRegex = Regex("""^!\[(.*?)\]\((.*?)\)$""")

@Composable
private fun SimpleMarkdownPreview(
    markdown: String,
    onLoadImageBytes: (suspend (String) -> ByteArray?)? = null,
) {
    val lines = markdown.split("\n")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            val imgMatch = markdownImageRegex.matchEntire(trimmed)
            if (imgMatch != null) {
                val rawAlt = imgMatch.groupValues[1]
                val imgUrl = imgMatch.groupValues[2].trim()
                val altParts = rawAlt.split("|")
                val caption = altParts.firstOrNull()?.trim() ?: ""
                val modifier = altParts.getOrNull(1)?.trim()?.lowercase()
                val isFloat = modifier == "float" || modifier == "right"

                if (isFloat) {
                    // Collect following non-heading paragraphs to wrap beside the floated image
                    val adjacentLines = mutableListOf<String>()
                    var j = i + 1
                    var nonBlankCount = 0
                    while (j < lines.size && nonBlankCount < 4) {
                        val nextTrimmed = lines[j].trim()
                        if (nextTrimmed.startsWith("#") || markdownImageRegex.matches(nextTrimmed)) {
                            break
                        }
                        adjacentLines.add(lines[j])
                        if (nextTrimmed.isNotBlank()) nonBlankCount++
                        j++
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            adjacentLines.forEach { adjLine ->
                                MarkdownTextLine(adjLine.trim(), onLoadImageBytes)
                            }
                        }
                        MarkdownImageFigure(
                            caption = caption,
                            url = imgUrl,
                            onLoadImageBytes = onLoadImageBytes,
                        )
                    }
                    i = j
                    continue
                } else {
                    MarkdownImageFigure(
                        caption = caption,
                        url = imgUrl,
                        onLoadImageBytes = onLoadImageBytes,
                    )
                    i++
                    continue
                }
            }

            MarkdownTextLine(trimmed, onLoadImageBytes)
            i++
        }
    }
}

@Composable
private fun MarkdownTextLine(
    trimmed: String,
    onLoadImageBytes: (suspend (String) -> ByteArray?)? = null,
) {
    when {
        trimmed == "---" || trimmed == "***" -> {
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
        }
        trimmed.startsWith("### ") -> {
            Text(
                text = trimmed.removePrefix("### "),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        trimmed.startsWith("## ") -> {
            Text(
                text = trimmed.removePrefix("## "),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        trimmed.startsWith("# ") -> {
            Text(
                text = trimmed.removePrefix("# "),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
        }
        trimmed.startsWith("> ") -> {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                    .border(width = 2.dp, color = OmnixNavy, shape = RoundedCornerShape(4.dp))
                    .padding(8.dp),
            ) {
                Text(
                    text = trimmed.removePrefix("> ").replace("**", ""),
                    fontSize = 13.sp,
                    fontStyle = FontStyle.Italic,
                )
            }
        }
        trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
            Row(modifier = Modifier.padding(start = 12.dp)) {
                Text(text = "• ", fontWeight = FontWeight.Bold, color = OmnixNavy)
                Text(
                    text = trimmed.removePrefix("- ").removePrefix("* ").replace("**", ""),
                    fontSize = 13.sp,
                )
            }
        }
        Regex("""^\d+\.\s+.*""").matches(trimmed) -> {
            val dotIdx = trimmed.indexOf('.')
            val numPrefix = trimmed.substring(0, dotIdx + 1)
            val body = trimmed.substring(dotIdx + 1).trim().replace("**", "")
            Row(modifier = Modifier.padding(start = 8.dp)) {
                Text(
                    text = "$numPrefix ",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = body,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
            }
        }
        trimmed.isBlank() -> {
            Spacer(modifier = Modifier.height(4.dp))
        }
        else -> {
            Text(
                text = trimmed.replace("**", ""),
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

@Composable
private fun MarkdownImageFigure(
    caption: String,
    url: String,
    onLoadImageBytes: (suspend (String) -> ByteArray?)?,
) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var isLoading by remember(url) { mutableStateOf(true) }

    LaunchedEffect(url, onLoadImageBytes) {
        isLoading = true
        bitmap = if (onLoadImageBytes != null) {
            try {
                onLoadImageBytes(url)?.decodeToImageBitmap()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                org.edranor.omnix.backoffice.util.BackofficeLogger.warn("CmsContentPagesTab", "Failed to decode preview image '$url': ${e.message ?: e::class.simpleName}", e)
                null
            }
        } else null
        isLoading = false
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .widthIn(max = 180.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(OmnixColors.SurfaceTint)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            .padding(6.dp),
    ) {
        val loadedBitmap = bitmap
        if (loadedBitmap != null) {
            Image(
                bitmap = loadedBitmap,
                contentDescription = caption.ifBlank { "Embedded image" },
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .widthIn(max = 168.dp)
                    .heightIn(max = 210.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        } else if (isLoading) {
            Box(
                modifier = Modifier.size(120.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        } else {
            Box(
                modifier = Modifier
                    .size(width = 140.dp, height = 100.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                    Icon(
                        Icons.Outlined.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = url.substringAfterLast('/'),
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }
        }

        if (caption.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = caption,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}


