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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo
import org.jetbrains.compose.resources.decodeToImageBitmap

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
                                containerColor = if (currentImage.isPrimary) OmnixNavy.copy(alpha = 0.12f) else OmnixColors.NeutralPillBg,
                                contentColor = if (currentImage.isPrimary) OmnixNavy else OmnixColors.NeutralText,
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
                            color = OmnixColors.NeutralText,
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
