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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import org.edranor.omnix.backoffice.theme.OmnixColors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.PopupProperties
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.edranor.omnix.backoffice.warehouse.WarehouseValidationFix
import org.edranor.omnix.backoffice.warehouse.isCountryInError
import org.edranor.omnix.backoffice.warehouse.isDenominationInError
import org.edranor.omnix.backoffice.warehouse.isPriceInError
import org.edranor.omnix.backoffice.warehouse.isSpecialtySetOrLot
import org.edranor.omnix.backoffice.warehouse.isTitleInError
import org.edranor.omnix.backoffice.warehouse.isYearInError
import org.edranor.omnix.backoffice.warehouse.validationIssues
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
fun ZeroPriceWarningDialog(
    item: WarehouseItemSummary,
    onConfirmPublish: (price: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var priceInput by remember { mutableStateOf("") }
    var allowZeroPrice by remember { mutableStateOf(false) }

    val parsedPrice = priceInput.trim().toDoubleOrNull()
    val canProceed = (parsedPrice != null && parsedPrice > 0.0) || allowZeroPrice

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.width(480.dp),
        ) {
            Column(
                modifier = Modifier.padding(Dimens.paddingLarge),
            ) {
                // Warning Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(OmnixColors.WarningContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = OmnixColors.Warning,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                    Column {
                        Text(
                            text = "Unpriced Item Safeguard",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = OmnixNavy,
                        )
                        Text(
                            text = "Item currently has no asking price set (£0.00)",
                            fontSize = 11.sp,
                            color = OmnixColors.Warning,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                Text(
                    text = "You are about to publish \"${item.title}\" to the Direct Storefront. Publishing an item without an asking price can allow buyers to checkout for £0.00.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Price Input Field
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { priceInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("Set Asking Price") },
                    prefix = { Text("£", fontWeight = FontWeight.Bold) },
                    placeholder = { Text("0.00") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(Dimens.spacingSmall))

                // Override checkbox
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = allowZeroPrice,
                        onCheckedChange = { allowZeroPrice = it },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "I explicitly intend to publish this item with £0.00 price",
                        fontSize = 11.sp,
                        color = if (allowZeroPrice) OmnixColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (allowZeroPrice) FontWeight.Bold else FontWeight.Normal,
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Cancel")
                    }

                    Spacer(modifier = Modifier.width(Dimens.spacingSmall))

                    Button(
                        onClick = {
                            val finalPrice = parsedPrice?.takeIf { it > 0.0 } ?: 0.0
                            onConfirmPublish(finalPrice)
                        },
                        enabled = canProceed,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (allowZeroPrice && (parsedPrice == null || parsedPrice <= 0.0)) OmnixColors.Error else OmnixNavy
                        ),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            if (parsedPrice != null && parsedPrice > 0.0) "Set Price & Publish (£${parsedPrice})"
                            else "Publish with £0.00"
                        )
                    }
                }
            }
        }
    }
}

internal fun normalizeValidationCountryOptions(availableCountries: List<String>): List<String> =
    (availableCountries + listOf("Various"))
        .map { it.trim() }
        .filter {
            it.isNotBlank() &&
                !it.equals("Unknown Country", ignoreCase = true) &&
                !it.equals("Unknown", ignoreCase = true)
        }
        .distinctBy { it.lowercase() }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

internal data class ValidationFixEvaluation(
    val validTitleFixed: Boolean,
    val validCountryFixed: Boolean,
    val parsedYear: Long?,
    val validYearFixed: Boolean,
    val validDenomFixed: Boolean,
    val parsedPrice: Double?,
    val validPriceFixed: Boolean,
    val hasAnyEdit: Boolean,
    val allErrorsResolved: Boolean,
)

internal fun evaluateValidationFixInputs(
    isTitleError: Boolean,
    titleInput: String,
    isCountryError: Boolean,
    countryInput: String,
    isYearError: Boolean,
    yearInput: String,
    isDenomError: Boolean,
    faceValueInput: String,
    isPriceError: Boolean,
    priceInput: String,
    allowZeroPrice: Boolean,
): ValidationFixEvaluation {
    val validTitleFixed = isTitleError && titleInput.trim().isNotBlank() && !titleInput.trim().equals("Untitled Item", ignoreCase = true)
    val validCountryFixed = isCountryError &&
        countryInput.trim().isNotBlank() &&
        !countryInput.trim().equals("Unknown Country", ignoreCase = true) &&
        !countryInput.trim().equals("Unknown", ignoreCase = true)
    val parsedYear = yearInput.trim().toLongOrNull()
    val validYearFixed = isYearError && parsedYear != null && parsedYear in 1000L..9999L
    val validDenomFixed = isDenomError && faceValueInput.trim().isNotBlank()
    val parsedPrice = priceInput.trim().toDoubleOrNull()
    val validPriceFixed = isPriceError && parsedPrice != null && parsedPrice > 0.0
    val hasAnyEdit = validTitleFixed || validCountryFixed || validYearFixed || validDenomFixed || validPriceFixed
    val allErrorsResolved =
        (!isTitleError || validTitleFixed) &&
            (!isCountryError || validCountryFixed) &&
            (!isYearError || validYearFixed) &&
            (!isDenomError || validDenomFixed) &&
            (!isPriceError || validPriceFixed || allowZeroPrice)
    return ValidationFixEvaluation(
        validTitleFixed = validTitleFixed,
        validCountryFixed = validCountryFixed,
        parsedYear = parsedYear,
        validYearFixed = validYearFixed,
        validDenomFixed = validDenomFixed,
        parsedPrice = parsedPrice,
        validPriceFixed = validPriceFixed,
        hasAnyEdit = hasAnyEdit,
        allErrorsResolved = allErrorsResolved,
    )
}

@Composable
fun ValidationFixDialog(
    item: WarehouseItemSummary,
    availableCountries: List<String> = listOf("Various"),
    onLoadImageBytes: (suspend (String) -> ByteArray?)? = null,
    onSaveFixes: (fix: WarehouseValidationFix, publishAfterFix: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val isTitleError = remember(item) { item.isTitleInError() }
    val isCountryError = remember(item) { item.isCountryInError() }
    val isYearError = remember(item) { item.isYearInError() }
    val isDenomError = remember(item) { item.isDenominationInError() }
    val isPriceError = remember(item) { item.isPriceInError(allowZeroPrice = false) }
    val issues = remember(item) { item.validationIssues(allowZeroPrice = false) }

    val orderedImages = remember(item.images) { item.images.sortedByDescending { it.isPrimary } }
    val primaryImage = orderedImages.firstOrNull()
    var primaryBitmap by remember(primaryImage?.hash) { mutableStateOf<ImageBitmap?>(null) }
    var showLightbox by remember { mutableStateOf(false) }

    LaunchedEffect(primaryImage?.hash, onLoadImageBytes) {
        val hash = primaryImage?.hash
        primaryBitmap = if (hash != null && onLoadImageBytes != null) {
            runCatching { onLoadImageBytes(hash)?.decodeToImageBitmap() }.getOrNull()
        } else {
            null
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

    var titleInput by remember(item.inventoryItemId) { mutableStateOf(if (isTitleError) "" else item.title) }
    var countryInput by remember(item.inventoryItemId) { mutableStateOf(if (isCountryError) "" else (item.countryName ?: item.countryCode ?: "")) }
    var countryMenuExpanded by remember { mutableStateOf(false) }
    var isTypingCountry by remember { mutableStateOf(false) }
    var yearInput by remember(item.inventoryItemId) {
        mutableStateOf(
            if (isYearError) "" else item.issueYear?.toString()
                ?: if (item.isSpecialtySetOrLot()) "Not required (Set / Lot)" else "—",
        )
    }
    var faceValueInput by remember(item.inventoryItemId) {
        mutableStateOf(if (isDenomError) "" else (item.faceValue ?: item.faceValueInscription ?: "—"))
    }
    var priceInput by remember(item.inventoryItemId) {
        val currentPrice = item.askingPrice ?: item.purchasePrice
        mutableStateOf(if (isPriceError) "" else (currentPrice?.toString() ?: "0.00"))
    }
    var allowZeroPrice by remember { mutableStateOf(false) }

    val countryOptions = remember(availableCountries) { normalizeValidationCountryOptions(availableCountries) }
    val filteredCountries = remember(countryOptions, countryInput, isTypingCountry) {
        if (isTypingCountry && countryInput.isNotBlank()) {
            countryOptions.filter { it.contains(countryInput.trim(), ignoreCase = true) }
        } else {
            countryOptions
        }
    }

    val eval = evaluateValidationFixInputs(
        isTitleError = isTitleError,
        titleInput = titleInput,
        isCountryError = isCountryError,
        countryInput = countryInput,
        isYearError = isYearError,
        yearInput = yearInput,
        isDenomError = isDenomError,
        faceValueInput = faceValueInput,
        isPriceError = isPriceError,
        priceInput = priceInput,
        allowZeroPrice = allowZeroPrice,
    )

    fun buildFixPayload(): WarehouseValidationFix =
        WarehouseValidationFix(
            inventoryItemId = item.inventoryItemId,
            title = if (eval.validTitleFixed) titleInput.trim() else null,
            countryName = if (eval.validCountryFixed) countryInput.trim() else null,
            issueYear = if (eval.validYearFixed) eval.parsedYear else null,
            faceValue = if (eval.validDenomFixed) faceValueInput.trim() else null,
            askingPrice = if (eval.validPriceFixed) eval.parsedPrice else null,
        )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .width(540.dp)
                .heightIn(max = 680.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Dimens.paddingLarge),
            ) {
                ValidationFixHeader(
                    itemTitle = item.title,
                    primaryBitmap = primaryBitmap,
                    imageCount = orderedImages.size,
                    issues = issues,
                    onOpenLightbox = { showLightbox = true },
                )

                Spacer(modifier = Modifier.height(Dimens.spacingSmall))

                Text(
                    text = "Only validation fields in error are editable. Updates are written directly to your Omnix database.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                ValidationFixFieldsForm(
                    itemImageCount = item.images.size,
                    isTitleError = isTitleError,
                    titleInput = titleInput,
                    onTitleInputChange = { if (isTitleError) titleInput = it },
                    isCountryError = isCountryError,
                    countryInput = countryInput,
                    countryMenuExpanded = countryMenuExpanded,
                    filteredCountries = filteredCountries,
                    onCountryInputChange = {
                        countryInput = it
                        isTypingCountry = true
                        countryMenuExpanded = true
                    },
                    onToggleCountryMenu = {
                        isTypingCountry = false
                        countryMenuExpanded = !countryMenuExpanded
                    },
                    onDismissCountryMenu = {
                        countryMenuExpanded = false
                        isTypingCountry = false
                    },
                    onSelectCountry = { option ->
                        countryInput = option
                        isTypingCountry = false
                        countryMenuExpanded = false
                    },
                    isYearError = isYearError,
                    yearInput = yearInput,
                    onYearInputChange = { if (isYearError) yearInput = it.filter { ch -> ch.isDigit() }.take(4) },
                    isDenomError = isDenomError,
                    faceValueInput = faceValueInput,
                    onFaceValueInputChange = { if (isDenomError) faceValueInput = it },
                    isPriceError = isPriceError,
                    priceInput = priceInput,
                    onPriceInputChange = { if (isPriceError) priceInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    allowZeroPrice = allowZeroPrice,
                    onAllowZeroPriceChange = { allowZeroPrice = it },
                    eval = eval,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                )

                Spacer(modifier = Modifier.height(Dimens.spacingLarge))

                ValidationFixFooter(
                    hasAnyEdit = eval.hasAnyEdit,
                    canSaveAndPublish = eval.allErrorsResolved && item.images.isNotEmpty(),
                    warnZeroPricePublish = allowZeroPrice && !eval.validPriceFixed && isPriceError,
                    onDismiss = onDismiss,
                    onSaveFixes = { onSaveFixes(buildFixPayload(), false) },
                    onSaveAndPublish = { onSaveFixes(buildFixPayload(), true) },
                )
            }
        }
    }
}

@Composable
private fun ValidationFixFieldsForm(
    itemImageCount: Int,
    isTitleError: Boolean,
    titleInput: String,
    onTitleInputChange: (String) -> Unit,
    isCountryError: Boolean,
    countryInput: String,
    countryMenuExpanded: Boolean,
    filteredCountries: List<String>,
    onCountryInputChange: (String) -> Unit,
    onToggleCountryMenu: () -> Unit,
    onDismissCountryMenu: () -> Unit,
    onSelectCountry: (String) -> Unit,
    isYearError: Boolean,
    yearInput: String,
    onYearInputChange: (String) -> Unit,
    isDenomError: Boolean,
    faceValueInput: String,
    onFaceValueInputChange: (String) -> Unit,
    isPriceError: Boolean,
    priceInput: String,
    onPriceInputChange: (String) -> Unit,
    allowZeroPrice: Boolean,
    onAllowZeroPriceChange: (Boolean) -> Unit,
    eval: ValidationFixEvaluation,
    modifier: Modifier = Modifier,
) {
    val lockIcon: @Composable () -> Unit = {
        Icon(
            Icons.Outlined.Lock,
            contentDescription = "Read Only",
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingSmall),
    ) {
        OutlinedTextField(
            value = titleInput,
            onValueChange = onTitleInputChange,
            readOnly = !isTitleError,
            label = { Text(if (isTitleError) "Title (Required)" else "Title") },
            trailingIcon = if (!isTitleError) lockIcon else null,
            isError = isTitleError && !eval.validTitleFixed,
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        ValidationCountryDropdownField(
            countryInput = countryInput,
            isCountryError = isCountryError,
            validCountryFixed = eval.validCountryFixed,
            countryMenuExpanded = countryMenuExpanded,
            filteredCountries = filteredCountries,
            lockIcon = lockIcon,
            onCountryInputChange = onCountryInputChange,
            onToggleExpanded = onToggleCountryMenu,
            onDismissMenu = onDismissCountryMenu,
            onSelectCountry = onSelectCountry,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall),
        ) {
            OutlinedTextField(
                value = yearInput,
                onValueChange = onYearInputChange,
                readOnly = !isYearError,
                label = { Text(if (isYearError) "Issue Year (Required)" else "Issue Year") },
                placeholder = if (isYearError) ({ Text("e.g. 1953") }) else null,
                trailingIcon = if (!isYearError) lockIcon else null,
                isError = isYearError && !eval.validYearFixed,
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f),
            )

            OutlinedTextField(
                value = faceValueInput,
                onValueChange = onFaceValueInputChange,
                readOnly = !isDenomError,
                label = { Text(if (isDenomError) "Denomination (Required)" else "Denomination / Face Value") },
                placeholder = if (isDenomError) ({ Text("e.g. 1 Shilling") }) else null,
                trailingIcon = if (!isDenomError) lockIcon else null,
                isError = isDenomError && !eval.validDenomFixed,
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f),
            )
        }

        OutlinedTextField(
            value = priceInput,
            onValueChange = onPriceInputChange,
            readOnly = !isPriceError,
            label = { Text(if (isPriceError) "Asking Price (Required)" else "Asking Price") },
            prefix = { Text("£", fontWeight = FontWeight.Bold) },
            placeholder = if (isPriceError) ({ Text("0.00") }) else null,
            trailingIcon = if (!isPriceError) lockIcon else null,
            isError = isPriceError && !eval.validPriceFixed && !allowZeroPrice,
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        if (isPriceError) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Checkbox(
                    checked = allowZeroPrice,
                    onCheckedChange = onAllowZeroPriceChange,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "I explicitly intend to publish this item with £0.00 price",
                    fontSize = 11.sp,
                    color = if (allowZeroPrice) OmnixColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (allowZeroPrice) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }

        val hasImages = itemImageCount > 0
        OutlinedTextField(
            value = if (hasImages) {
                "$itemImageCount image(s) attached"
            } else {
                "0 images attached (Attach images in Omnix before publishing)"
            },
            onValueChange = {},
            readOnly = true,
            label = { Text("Images") },
            trailingIcon = lockIcon,
            isError = !hasImages,
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ValidationFixHeader(
    itemTitle: String,
    primaryBitmap: ImageBitmap?,
    imageCount: Int,
    issues: List<String>,
    onOpenLightbox: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    RoundedCornerShape(8.dp),
                )
                .then(if (primaryBitmap != null) Modifier.clickable(onClick = onOpenLightbox) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (primaryBitmap != null) {
                Image(
                    bitmap = primaryBitmap,
                    contentDescription = itemTitle,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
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
                        if (imageCount > 1) {
                            Text(
                                text = "$imageCount",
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
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Spacer(modifier = Modifier.width(Dimens.spacingMedium))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = OmnixColors.Warning,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Fix Validation Issues",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = OmnixNavy,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (issues.isNotEmpty()) issues.joinToString(" • ") else "Validation fields review",
                fontSize = 11.sp,
                color = OmnixColors.Warning,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun ValidationCountryDropdownField(
    countryInput: String,
    isCountryError: Boolean,
    validCountryFixed: Boolean,
    countryMenuExpanded: Boolean,
    filteredCountries: List<String>,
    lockIcon: @Composable () -> Unit,
    onCountryInputChange: (String) -> Unit,
    onToggleExpanded: () -> Unit,
    onDismissMenu: () -> Unit,
    onSelectCountry: (String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = countryInput,
            onValueChange = { if (isCountryError) onCountryInputChange(it) },
            readOnly = !isCountryError,
            label = { Text(if (isCountryError) "Country (Required — e.g. Great Britain, Various)" else "Country") },
            trailingIcon = if (!isCountryError) {
                lockIcon
            } else {
                {
                    Icon(
                        imageVector = if (countryMenuExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (countryMenuExpanded) "Collapse countries" else "Expand countries",
                        modifier = Modifier.size(18.dp).clickable(onClick = onToggleExpanded),
                    )
                }
            },
            isError = isCountryError && !validCountryFixed,
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        if (isCountryError) {
            DropdownMenu(
                expanded = countryMenuExpanded,
                onDismissRequest = onDismissMenu,
                properties = PopupProperties(focusable = false),
                modifier = Modifier.heightIn(max = 240.dp),
            ) {
                if (filteredCountries.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("No matching countries (press Save to create)", fontSize = 12.sp) },
                        onClick = {},
                        enabled = false,
                    )
                } else {
                    filteredCountries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option, fontSize = 13.sp) },
                            onClick = { onSelectCountry(option) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ValidationFixFooter(
    hasAnyEdit: Boolean,
    canSaveAndPublish: Boolean,
    warnZeroPricePublish: Boolean,
    onDismiss: () -> Unit,
    onSaveFixes: () -> Unit,
    onSaveAndPublish: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(8.dp)) {
            Text("Cancel")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingSmall)) {
            OutlinedButton(
                onClick = onSaveFixes,
                enabled = hasAnyEdit,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Save Fixes")
            }

            Button(
                onClick = onSaveAndPublish,
                enabled = canSaveAndPublish,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (warnZeroPricePublish) OmnixColors.Error else OmnixNavy,
                ),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Save & Publish")
            }
        }
    }
}
