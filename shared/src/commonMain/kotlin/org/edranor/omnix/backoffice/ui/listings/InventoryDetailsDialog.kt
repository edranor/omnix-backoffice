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

package org.edranor.omnix.backoffice.ui.listings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.edranor.omnix.backoffice.storefront.domain.ChannelPolicy
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.hasFixableValidationIssues
import org.edranor.omnix.backoffice.warehouse.validationIssues
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
fun InventoryDetailsDialog(
    item: WarehouseItemSummary,
    minEbayItemValue: Double = ChannelPolicy.DEFAULT_MIN_EBAY_VALUE,
    onChannelOverrideChange: ((String?) -> Unit)? = null,
    onClearSystemNotes: (() -> Unit)? = null,
    onPublish: ((WarehouseItemSummary) -> Unit)? = null,
    onLoadImageBytes: (suspend (String) -> ByteArray?)? = null,
    onDismiss: () -> Unit,
) {
    val scrollState = rememberScrollState()
    var selectedOverride by remember(item.inventoryItemId, item.channelOverride) {
        mutableStateOf(item.channelOverride)
    }
    val effectiveItem = remember(item, selectedOverride) {
        item.copy(channelOverride = selectedOverride)
    }
    val channelRes = remember(effectiveItem, minEbayItemValue) {
        ChannelPolicy.resolveForItem(effectiveItem, minEbayItemValue = minEbayItemValue)
    }
    val orderedImages = remember(item.images) {
        item.images.sortedByDescending { it.isPrimary }
    }
    val primaryImage = orderedImages.firstOrNull()
    var primaryBitmap by remember(primaryImage?.hash) { mutableStateOf<ImageBitmap?>(null) }
    var showLightbox by remember { mutableStateOf(false) }

    LaunchedEffect(primaryImage?.hash, onLoadImageBytes) {
        val hash = primaryImage?.hash
        if (hash != null && onLoadImageBytes != null) {
            primaryBitmap = runCatching {
                onLoadImageBytes(hash)?.decodeToImageBitmap()
            }.getOrNull()
        } else {
            primaryBitmap = null
        }
    }

    if (showLightbox && orderedImages.isNotEmpty() && onLoadImageBytes != null) {
        InventoryImageLightboxDialog(
            itemTitle = item.title,
            images = orderedImages,
            initialBitmap = primaryBitmap,
            onLoadImageBytes = onLoadImageBytes,
            onDismiss = { showLightbox = false },
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .width(680.dp)
                .heightIn(max = 680.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge),
            ) {
                // Header with primary image thumbnail, title, badges, and close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    val bmp = primaryBitmap
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                RoundedCornerShape(8.dp),
                            )
                            .then(
                                if (bmp != null) {
                                    Modifier.clickable { showLightbox = true }
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = item.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(4.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(3.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .padding(horizontal = 3.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ZoomIn,
                                        contentDescription = "Enlarge Image",
                                        tint = Color.White,
                                        modifier = Modifier.size(11.dp),
                                    )
                                    if (orderedImages.size > 1) {
                                        Text(
                                            text = "${orderedImages.size}",
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                        )
                                    }
                                }
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = "No Primary Image",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Inventory2,
                                contentDescription = null,
                                tint = OmnixNavy,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                            Text(
                                text = "Omnix Inventory Record",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = OmnixNavy,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = item.title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            StatusBadge(label = item.status, containerColor = OmnixNavy.copy(alpha = 0.1f), contentColor = OmnixNavy)
                            if (item.categoryName != null) {
                                StatusBadge(label = item.categoryName, containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (item.countryName != null) {
                                StatusBadge(label = item.countryName, containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            val ch = channelRes.effectiveChannel
                            StatusBadge(
                                label = "Channel: ${channelRes.displayBadgeLabel}",
                                containerColor = when {
                                    channelRes.isBelowEbayThresholdWarning -> Color(0xFFFFF3E0)
                                    ch == "EBAY" -> OmnixNavy.copy(alpha = 0.15f)
                                    else -> Color(0xFFE8F5E9)
                                },
                                contentColor = when {
                                    channelRes.isBelowEbayThresholdWarning -> Color(0xFFE65100)
                                    ch == "EBAY" -> OmnixNavy
                                    else -> Color(0xFF2E7D32)
                                },
                            )
                        }
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close", modifier = Modifier.size(18.dp))
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingMedium))

                // Scrollable details body
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                ) {
                    val issues = item.validationIssues()
                    if (item.status == "FOR_SALE_INVALID" || issues.isNotEmpty()) {
                        DetailSection(title = "Validation Issues") {
                            val displayIssues = if (issues.isNotEmpty()) {
                                issues
                            } else {
                                listOf(item.sellerNotes?.takeIf { it.isNotBlank() } ?: "Validation Failed")
                            }
                            displayIssues.forEach { issue ->
                                Text(
                                    text = "• $issue",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE65100),
                                    modifier = Modifier.padding(vertical = 2.dp),
                                )
                            }
                        }
                    }

                    // Sales Channel & Price Threshold Policy Section
                    DetailSection(title = "Sales Channel & Routing") {
                        val defaultDesc = if (channelRes.defaultChannel == "EBAY") "eBay" else "Direct"
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            listOf(
                                null to "Default ($defaultDesc)",
                                "EBAY" to "eBay (Override)",
                                "DIRECT" to "Direct (Override)",
                            ).forEach { (overrideCode, label) ->
                                val isSelected = selectedOverride == overrideCode
                                val enabled = !(overrideCode == "EBAY" && channelRes.isMarketplaceRestricted)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isSelected) OmnixNavy else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable(enabled = enabled) {
                                            selectedOverride = overrideCode
                                            onChannelOverrideChange?.invoke(overrideCode)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = when {
                                            isSelected -> Color.White
                                            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                        if (channelRes.isBelowEbayThresholdWarning && channelRes.warningMessage != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFFFFF3E0))
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Outlined.Warning,
                                    contentDescription = null,
                                    tint = Color(0xFFE65100),
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${channelRes.warningMessage}. Explicit eBay override is active and will be honored.",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFFE65100),
                                )
                            }
                        } else if (channelRes.isAutoRoutedBelowThreshold) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Country default is eBay, but price (£%.2f) is below the £%.2f eBay threshold, so the default channel is Direct.".format(
                                    item.askingPrice ?: item.purchasePrice ?: 0.0,
                                    minEbayItemValue,
                                ),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // 1. Item Specifications (Category-Agnostic)
                    val specTitle = if (!item.categoryName.isNullOrBlank()) "${item.categoryName} Specifications" else "Item Specifications"
                    DetailSection(title = specTitle) {
                        if (!item.countryName.isNullOrBlank() || !item.countryCode.isNullOrBlank()) {
                            DetailRow("Country / Origin", item.countryName ?: item.countryCode ?: "—")
                        }
                        if (!item.categoryName.isNullOrBlank() || !item.categoryCode.isNullOrBlank()) {
                            DetailRow("Category", item.categoryName ?: item.categoryCode ?: "—")
                        }
                        if (item.issueYear != null) {
                            DetailRow("Year / Period", item.issueYear.toString())
                        }
                        if (!item.faceValue.isNullOrBlank() || !item.faceValueInscription.isNullOrBlank()) {
                            DetailRow("Face Value / Denomination", item.faceValue ?: item.faceValueInscription ?: "—")
                        }
                        if (!item.section.isNullOrBlank()) {
                            DetailRow("Section / Series", item.section)
                        }
                        if (!item.set.isNullOrBlank()) {
                            DetailRow("Set", item.set)
                        }
                        if (!item.theme.isNullOrBlank()) {
                            DetailRow("Theme / Subject", item.theme)
                        }
                        if (!item.additionalText.isNullOrBlank()) {
                            DetailRow("Additional Description", item.additionalText)
                        }
                    }

                    // 2. Condition & Grading
                    DetailSection(title = "Condition & Grading") {
                        val gradeCode = item.conditionCode ?: item.details["Grade"] ?: "—"
                        DetailRow("Grade Code", gradeCode)
                        if (!item.conditionName.isNullOrBlank()) {
                            DetailRow("Grade Description", item.conditionName)
                        }
                        if (!item.certificationService.isNullOrBlank() || !item.certificationNumber.isNullOrBlank()) {
                            val cert = listOfNotNull(item.certificationService, item.certificationGrade, item.certificationNumber?.let { "#$it" }).joinToString(" ")
                            DetailRow("Third-Party Certification", cert)
                        }
                    }

                    // 3. Inventory & Valuation
                    DetailSection(title = "Valuation & Acquisition") {
                        DetailRow("Asking Price", item.askingPrice?.let { "£$it" } ?: "Not set")
                        if (item.purchasePrice != null) {
                            DetailRow("Purchase Cost", "£${item.purchasePrice}")
                        }
                        if (!item.acquisitionDate.isNullOrBlank()) {
                            DetailRow("Acquisition Date", item.acquisitionDate.take(10))
                        }
                        if (!item.acquiredFrom.isNullOrBlank()) {
                            DetailRow("Acquired From", item.acquiredFrom)
                        }
                        if (!item.storageLocation.isNullOrBlank()) {
                            DetailRow("Storage Location", item.storageLocation)
                        }
                    }

                    // 4. Extended Details & Catalog Metadata
                    val filteredDetails = item.details.filterKeys {
                        it !in setOf("sold_price", "buyer_email", "Grade", "Status", "Price", "Images")
                    }
                    if (filteredDetails.isNotEmpty()) {
                        val attrTitle = if (!item.categoryName.isNullOrBlank()) "${item.categoryName} Attributes" else "Catalog Attributes"
                        DetailSection(title = attrTitle) {
                            filteredDetails.forEach { (key, value) ->
                                DetailRow(key, value)
                            }
                        }
                    }

                    // 5. Notes & Provenance
                    val notes = item.sellerNotes ?: item.details["Notes"]
                    if (!notes.isNullOrBlank()) {
                        DetailSection(title = "Provenance & Notes") {
                            Text(
                                text = notes,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(Dimens.paddingSmall),
                            )
                        }
                    }

                    // 6. Database Tracing Identifiers
                    DetailSection(title = "Omnix Database Identifiers") {
                        DetailRow("Inventory Item ID", item.inventoryItemId)
                        if (!item.referenceItemId.isNullOrBlank()) {
                            DetailRow("Reference Item ID", item.referenceItemId)
                        }
                        if (!item.sku.isNullOrBlank()) {
                            DetailRow("Assigned SKU", item.sku)
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = Dimens.paddingMedium))

                // Bottom actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall)) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("Close")
                        }
                        if (onClearSystemNotes != null) {
                            OutlinedButton(
                                onClick = onClearSystemNotes,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text("Clear System Notes")
                            }
                        }
                    }

                    if (onPublish != null) {
                        Button(
                            onClick = {
                                onDismiss()
                                onPublish(effectiveItem)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Icon(Icons.Outlined.Publish, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(Dimens.spacingSmall))
                            val label = if (effectiveItem.hasFixableValidationIssues()) {
                                "Fix Validation Issues"
                            } else {
                                "Publish to ${if (channelRes.effectiveChannel == "EBAY") "eBay" else "Direct"}"
                            }
                            Text(label)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    label: String,
    containerColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = contentColor,
        )
    }
}

@Composable
private fun DetailSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(Dimens.paddingSmall),
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = OmnixNavy,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        content()
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1.4f),
        )
    }
}

@Composable
internal fun InventoryImageLightboxDialog(
    itemTitle: String,
    images: List<WarehouseImageInfo>,
    initialBitmap: ImageBitmap?,
    onLoadImageBytes: suspend (String) -> ByteArray?,
    onDismiss: () -> Unit,
) {
    var currentIndex by remember { mutableIntStateOf(0) }
    val currentImage = images.getOrNull(currentIndex) ?: return
    var activeBitmap by remember(currentIndex) {
        mutableStateOf(if (currentIndex == 0) initialBitmap else null)
    }

    LaunchedEffect(currentImage.hash) {
        if (activeBitmap == null) {
            activeBitmap = runCatching {
                onLoadImageBytes(currentImage.hash)?.decodeToImageBitmap()
            }.getOrNull()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val density = LocalDensity.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { onDismiss() },
            contentAlignment = Alignment.Center,
        ) {
            val maxDialogWidth = (maxWidth - 48.dp).coerceIn(360.dp, 850.dp)
            val maxAvailableImageWidth = maxDialogWidth - 32.dp
            val maxAvailableImageHeight = (maxHeight - 180.dp).coerceIn(220.dp, 540.dp)

            val bmp = activeBitmap
            val (fittedW, fittedH) = if (bmp != null && bmp.width > 0 && bmp.height > 0) {
                val aspect = bmp.width.toFloat() / bmp.height.toFloat()
                val intrinsicW = with(density) { bmp.width.toDp() }
                val intrinsicH = with(density) { bmp.height.toDp() }
                val maxW = minOf(maxAvailableImageWidth, intrinsicW * 1.5f)
                val maxH = minOf(maxAvailableImageHeight, intrinsicH * 1.5f)
                if (maxW.value / maxH.value > aspect) {
                    (maxH * aspect) to maxH
                } else {
                    maxW to (maxW / aspect)
                }
            } else {
                360.dp to 280.dp
            }

            val cardWidth = (fittedW + 32.dp).coerceIn(380.dp, maxDialogWidth)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.White,
                contentColor = Color.Black,
                tonalElevation = 8.dp,
                modifier = Modifier
                    .padding(24.dp)
                    .width(cardWidth)
                    .wrapContentHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Top bar with badge, title, and close button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            StatusBadge(
                                label = if (currentImage.isPrimary) "Primary" else "Additional",
                                containerColor = if (currentImage.isPrimary) OmnixNavy.copy(alpha = 0.12f) else Color(0xFFEEEEEE),
                                contentColor = if (currentImage.isPrimary) OmnixNavy else Color(0xFF424242),
                            )
                            Text(
                                text = itemTitle,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.Black,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "Close Lightbox",
                                tint = Color.Black,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    // Image display area
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = itemTitle,
                                modifier = Modifier.size(width = fittedW, height = fittedH),
                                contentScale = ContentScale.Fit,
                                filterQuality = FilterQuality.High,
                            )
                        } else {
                            Box(
                                modifier = Modifier.size(width = 240.dp, height = 200.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Loading image...",
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                )
                            }
                        }
                    }

                    // Caption if available
                    if (!currentImage.caption.isNullOrBlank()) {
                        Text(
                            text = currentImage.caption,
                            fontSize = 12.sp,
                            color = Color(0xFF424242),
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    // Pager controls when item has multiple images
                    if (images.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            IconButton(
                                onClick = { if (currentIndex > 0) currentIndex -= 1 },
                                enabled = currentIndex > 0,
                                modifier = Modifier.size(32.dp),
                            ) {
                                if (currentIndex > 0) {
                                    Icon(
                                        Icons.Outlined.ChevronLeft,
                                        contentDescription = "Previous Image",
                                        tint = Color.Black,
                                    )
                                }
                            }

                            Text(
                                text = "Image ${currentIndex + 1} of ${images.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.Black,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )

                            IconButton(
                                onClick = { if (currentIndex < images.lastIndex) currentIndex += 1 },
                                enabled = currentIndex < images.lastIndex,
                                modifier = Modifier.size(32.dp),
                            ) {
                                if (currentIndex < images.lastIndex) {
                                    Icon(
                                        Icons.Outlined.ChevronRight,
                                        contentDescription = "Next Image",
                                        tint = Color.Black,
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}
