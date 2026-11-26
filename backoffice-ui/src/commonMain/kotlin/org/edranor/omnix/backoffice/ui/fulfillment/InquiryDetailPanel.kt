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

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.copyTextToClipboard
import org.edranor.omnix.backoffice.storefront.domain.BackofficeInquiry
import org.edranor.omnix.backoffice.storefront.domain.BackofficeReservation
import org.edranor.omnix.backoffice.storefront.domain.InquiryStatus
import org.edranor.omnix.backoffice.storefront.domain.ReservationStatus
import org.edranor.omnix.backoffice.storefront.domain.toDerivedDescription
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixColors
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.ui.components.StatusBadge
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
internal fun InquiryDetailPanel(
    inquiry: BackofficeInquiry,
    itemSummary: WarehouseItemSummary?,
    isReserved: Boolean = false,
    activeHold: BackofficeReservation? = null,
    onSaveNotes: (String) -> Unit,
    onUpdateStatus: (String) -> Unit,
    onConvertToReservation: () -> Unit,
    onInspectItem: () -> Unit = {},
    onEditInOmnix: (() -> Unit)? = null,
    onViewHoldInTab: () -> Unit = {},
    onReleaseHold: () -> Unit = {},
    onPrintPickingList: (() -> Unit)? = null,
    onPrintOrderSlip: (() -> Unit)? = null,
    onIssueInvoice: (() -> Unit)? = null,
    onPrintShippingLabel: (() -> Unit)? = null,
    onBuildMailtoUrl: (suspend (String, String, String?, String?) -> String)? = null,
    onLoadImageBytes: (suspend (String) -> ByteArray?)? = null,
) {
    var notesText by remember(inquiry.inquiryId) { mutableStateOf(inquiry.sellerReplyNotes ?: "") }
    val hasUnsavedNotes = notesText != (inquiry.sellerReplyNotes ?: "")
    val isGeneralEnquiry = inquiry.inventoryItemId.isNullOrBlank() && inquiry.sku.isNullOrBlank() && itemSummary == null
    val uriHandler = LocalUriHandler.current
    val coroutineScope = rememberCoroutineScope()
    val derivedDescription = remember(itemSummary) { itemSummary?.toDerivedDescription() }
    val primaryTitle = inquiry.itemTitle ?: itemSummary?.title ?: derivedDescription ?: if (isGeneralEnquiry) "General Storefront Enquiry" else "Item Enquiry"

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.paddingMedium),
    ) {
        InquiryItemHeaderCard(
            inquiry = inquiry,
            itemSummary = itemSummary,
            primaryTitle = primaryTitle,
            derivedDescription = derivedDescription,
            isGeneralEnquiry = isGeneralEnquiry,
            isReserved = isReserved,
            activeHold = activeHold,
            onInspectItem = onInspectItem,
            onEditInOmnix = onEditInOmnix,
            onLoadImageBytes = onLoadImageBytes,
        )

        Spacer(modifier = Modifier.height(10.dp))

        InquiryMessageCard(
            inquiry = inquiry,
            onReplyViaEmail = {
                val senderEmail = inquiry.senderEmail ?: return@InquiryMessageCard
                coroutineScope.launch {
                    val mailto = onBuildMailtoUrl?.invoke(
                        senderEmail,
                        inquiry.senderName,
                        inquiry.sku ?: itemSummary?.sku,
                        primaryTitle,
                    ) ?: "mailto:$senderEmail"
                    org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                        "InquiryDetailPanel",
                        "Failed to open mailto URI",
                        Unit,
                    ) { uriHandler.openUri(mailto) }
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        Spacer(modifier = Modifier.height(10.dp))

        InquiryNotesAndActionsFooter(
            inquiryStatus = inquiry.status,
            isGeneralEnquiry = isGeneralEnquiry,
            notesText = notesText,
            hasUnsavedNotes = hasUnsavedNotes,
            onNotesChange = { notesText = it },
            onSaveNotes = { onSaveNotes(notesText) },
            onUpdateStatus = onUpdateStatus,
            isReserved = isReserved,
            activeHold = activeHold,
            onReleaseHold = onReleaseHold,
            onPrintPickingList = onPrintPickingList,
            onPrintOrderSlip = onPrintOrderSlip,
            onIssueInvoice = onIssueInvoice,
            onPrintShippingLabel = onPrintShippingLabel,
            onViewHoldInTab = onViewHoldInTab,
            onConvertToReservation = onConvertToReservation,
        )
    }
}

@Composable
private fun InquiryItemHeaderCard(
    inquiry: BackofficeInquiry,
    itemSummary: WarehouseItemSummary?,
    primaryTitle: String,
    derivedDescription: String?,
    isGeneralEnquiry: Boolean,
    isReserved: Boolean,
    activeHold: BackofficeReservation?,
    onInspectItem: () -> Unit,
    onEditInOmnix: (() -> Unit)? = null,
    onLoadImageBytes: (suspend (String) -> ByteArray?)?,
) {
    val primaryHash = remember(itemSummary) {
        itemSummary?.images?.firstOrNull { it.isPrimary }?.hash
            ?: itemSummary?.images?.firstOrNull()?.hash
    }
    var thumbnailBitmap by remember(primaryHash) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(primaryHash, onLoadImageBytes) {
        thumbnailBitmap = null
        if (!primaryHash.isNullOrBlank() && onLoadImageBytes != null) {
            val bytes = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "InquiryDetailPanel",
                "Failed to load enquiry thumbnail $primaryHash",
                null,
            ) { onLoadImageBytes(primaryHash) }
            if (bytes != null && bytes.isNotEmpty()) {
                thumbnailBitmap = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "InquiryDetailPanel",
                    "Failed to decode enquiry thumbnail $primaryHash",
                    null,
                ) { bytes.decodeToImageBitmap() }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(OmnixNavy.copy(alpha = 0.05f))
            .border(1.dp, OmnixNavy.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
            .let { mod -> if (itemSummary != null) mod.clickable { onInspectItem() } else mod }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val thumb = thumbnailBitmap
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = primaryTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, OmnixNavy.copy(alpha = 0.2f), RoundedCornerShape(6.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(if (isGeneralEnquiry) 36.dp else 44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(OmnixNavy),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isGeneralEnquiry) Icons.Outlined.Email else Icons.Outlined.Sell,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (isGeneralEnquiry) {
                    Text(
                        text = "General Storefront Enquiry",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Text(
                        text = "Submitted via public contact form (no specific catalog item linked).",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = inquiry.sku ?: itemSummary?.sku ?: "SKU PENDING",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = OmnixNavy,
                            )
                            if (isReserved) {
                                Spacer(modifier = Modifier.width(6.dp))
                                StatusBadge(org.edranor.omnix.backoffice.storefront.domain.BackofficeListingStatus.RESERVED.name)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemSummary?.askingPrice?.let { askingPrice ->
                                Text(
                                    text = "Price: ${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(askingPrice)}",
                                    fontWeight = FontWeight.Bold,
                                    color = OmnixNavy,
                                    fontSize = 13.sp,
                                )
                            }
                            if (itemSummary != null) {
                                OutlinedButton(
                                    onClick = onInspectItem,
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Icon(Icons.Outlined.Info, contentDescription = "Inspect Item", modifier = Modifier.size(12.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Inspect", fontSize = 10.sp)
                                }
                            }
                            if (onEditInOmnix != null && !isGeneralEnquiry) {
                                OutlinedButton(
                                    onClick = onEditInOmnix,
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(24.dp),
                                ) {
                                    Icon(Icons.Outlined.Edit, contentDescription = "Edit in Omnix", modifier = Modifier.size(12.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit in Omnix", fontSize = 10.sp)
                                }
                            }
                        }
                    }
                    Text(
                        text = primaryTitle,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!derivedDescription.isNullOrBlank() && derivedDescription != primaryTitle) {
                        Text(
                            text = derivedDescription,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = OmnixNavy,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text(
                                text = "Storage: ${itemSummary?.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified"}",
                                fontSize = 11.sp,
                                color = OmnixNavy,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (activeHold != null) {
                            Text(
                                text = "Held for ${activeHold.buyerName} (Expires ${activeHold.holdExpiresAt.take(10)})",
                                fontSize = 11.sp,
                                color = OmnixColors.Warning,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InquiryMessageCard(
    inquiry: BackofficeInquiry,
    onReplyViaEmail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var copiedEmail by remember(inquiry.inquiryId) { mutableStateOf(false) }
    LaunchedEffect(copiedEmail) {
        if (copiedEmail) {
            delay(2000L)
            copiedEmail = false
        }
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    SelectionContainer {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = inquiry.senderName, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            if (!inquiry.senderEmail.isNullOrBlank()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "<${inquiry.senderEmail}>",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (!inquiry.senderEmail.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                copyTextToClipboard(inquiry.senderEmail.orEmpty())
                                copiedEmail = true
                            },
                            modifier = Modifier.size(22.dp),
                        ) {
                            Icon(
                                imageVector = if (copiedEmail) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                contentDescription = if (copiedEmail) "Email copied" else "Copy buyer email",
                                tint = if (copiedEmail) OmnixColors.Success else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!inquiry.senderEmail.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = onReplyViaEmail,
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Icon(Icons.Outlined.Email, contentDescription = "Reply via Email", modifier = Modifier.size(12.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reply via Email", fontSize = 10.sp)
                        }
                    }
                    Text(
                        text = inquiry.receivedAt.take(16).replace('T', ' '),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    StatusBadge(inquiry.status)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = inquiry.message,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun InquiryNotesAndActionsFooter(
    inquiryStatus: String,
    isGeneralEnquiry: Boolean,
    notesText: String,
    hasUnsavedNotes: Boolean,
    onNotesChange: (String) -> Unit,
    onSaveNotes: () -> Unit,
    onUpdateStatus: (String) -> Unit,
    isReserved: Boolean,
    activeHold: BackofficeReservation?,
    onReleaseHold: () -> Unit,
    onPrintPickingList: (() -> Unit)?,
    onPrintOrderSlip: (() -> Unit)?,
    onIssueInvoice: (() -> Unit)?,
    onPrintShippingLabel: (() -> Unit)?,
    onViewHoldInTab: () -> Unit,
    onConvertToReservation: () -> Unit,
) {
    val isAlreadyReplied = inquiryStatus.equals(InquiryStatus.REPLIED.name, ignoreCase = true)
    val isAlreadyClosed = inquiryStatus.equals("CLOSED", ignoreCase = true)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "Internal Notes & Dispatch Directives", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            if (hasUnsavedNotes) {
                Text(
                    text = "Unsaved",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = OmnixColors.Warning,
                )
            }
        }
        if (hasUnsavedNotes) {
            Button(
                onClick = onSaveNotes,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                modifier = Modifier.height(26.dp),
            ) {
                Text("Save Notes", fontSize = 11.sp)
            }
        } else {
            OutlinedButton(
                onClick = onSaveNotes,
                enabled = false,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(26.dp),
            ) {
                Text("Saved", fontSize = 11.sp)
            }
        }
    }
    Spacer(modifier = Modifier.height(4.dp))
    OutlinedTextField(
        value = notesText,
        onValueChange = onNotesChange,
        placeholder = { Text("Private seller notes or buyer agreements...", fontSize = 12.sp) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp, max = 72.dp),
        maxLines = 2,
        shape = RoundedCornerShape(6.dp),
    )

    Spacer(modifier = Modifier.height(10.dp))
    HorizontalDivider()
    Spacer(modifier = Modifier.height(8.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(
                onClick = { onUpdateStatus(InquiryStatus.REPLIED.name) },
                enabled = !isAlreadyReplied,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (isAlreadyReplied) "Replied" else "Mark Replied", fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = { onUpdateStatus("CLOSED") },
                enabled = !isAlreadyClosed,
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (isAlreadyClosed) "Closed" else "Close", fontSize = 11.sp)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isReserved) {
                if (activeHold != null && activeHold.status == ReservationStatus.PENDING_PAYMENT.name) {
                    OutlinedButton(
                        onClick = onReleaseHold,
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Release Hold", fontSize = 11.sp)
                    }
                }
                if (onPrintPickingList != null || onPrintOrderSlip != null || onIssueInvoice != null || onPrintShippingLabel != null) {
                    OrderPrintMenuButton(
                        onPrintPickingList = { onPrintPickingList?.invoke() },
                        onPrintOrderSlip = { onPrintOrderSlip?.invoke() },
                        onIssueInvoice = { onIssueInvoice?.invoke() },
                        onPrintShippingLabel = { onPrintShippingLabel?.invoke() },
                    )
                }
                OutlinedButton(
                    onClick = onViewHoldInTab,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("View Hold", fontSize = 11.sp)
                }
            }

            if (!isGeneralEnquiry || isReserved) {
                Button(
                    onClick = onConvertToReservation,
                    enabled = !isReserved,
                    shape = RoundedCornerShape(6.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OmnixNavy,
                        disabledContainerColor = OmnixColors.Warning.copy(alpha = 0.15f),
                        disabledContentColor = OmnixColors.Warning,
                    ),
                ) {
                    Icon(
                        if (isReserved) Icons.Outlined.HourglassBottom else Icons.Outlined.HourglassTop,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isReserved) "On Hold" else "Hold", fontSize = 11.sp)
                }
            }
        }
    }
}
