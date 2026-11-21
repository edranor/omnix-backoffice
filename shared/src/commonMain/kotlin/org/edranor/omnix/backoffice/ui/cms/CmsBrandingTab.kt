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
internal fun BrandingTab(
    state: StorefrontCmsUiState,
    viewModel: StorefrontCmsViewModel,
    filePicker: PlatformFilePicker? = null,
) {
    var testEmailRecipient by remember(state.publicEmail, state.smtpUser) {
        mutableStateOf(state.publicEmail.ifBlank { state.smtpUser })
    }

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
            Text(text = "Store Identity", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = state.storeName,
                onValueChange = { viewModel.updateBranding(storeName = it) },
                label = { Text("Store Name *") },
                modifier = Modifier.fillMaxWidth(0.6f),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = state.tagline,
                onValueChange = { viewModel.updateBranding(tagline = it) },
                label = { Text("Store Tagline / Subtitle") },
                modifier = Modifier.fillMaxWidth(0.8f),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = state.publicUrl,
                onValueChange = { viewModel.updateBranding(publicUrl = it) },
                label = { Text("Public Storefront Base URL") },
                placeholder = { Text("https://coins.example.co.uk") },
                supportingText = { Text("Public URL used for buyer links in emails and Storefront showcase references.") },
                modifier = Modifier.fillMaxWidth(0.8f),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Theme Presets
            Text(text = "Theme Preset & Color Scheme", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            val themePresets = listOf(
                Triple("OMNIX_CLASSIC", "Omnix Classic", Pair(Color(0xFF041E49), Color(0xFF1976D2))),
                Triple("DARK_VELVET", "Dark Velvet", Pair(Color(0xFF1B4D3E), Color(0xFF2E7D32))),
                Triple("ROYAL_GOLD", "Royal Gold", Pair(Color(0xFF8B0000), Color(0xFFDAA520))),
                Triple("HERITAGE_GOLD", "Heritage Gold", Pair(Color(0xFF78350F), Color(0xFFB45309))),
                Triple("ROYAL_NAVY", "Royal Navy", Pair(Color(0xFF1E3A8A), Color(0xFF1D4ED8))),
                Triple("PHILATELIC_CRIMSON", "Philatelic Crimson", Pair(Color(0xFF881337), Color(0xFF9F1239))),
                Triple("SLATE_MODERN", "Slate Modern", Pair(Color(0xFF1E293B), Color(0xFF334155))),
            )

            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingSmall)) {
                themePresets.chunked(4).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingMedium),
                    ) {
                        rowPresets.forEach { (presetCode, presetTitle, colors) ->
                            val isSelected = state.themePreset == presetCode ||
                                (presetCode == "SLATE_MODERN" && state.themePreset == "MODERN_SLATE")
                            Card(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val hex = when (presetCode) {
                                            "OMNIX_CLASSIC" -> "#1976D2"
                                            "DARK_VELVET" -> "#1B4D3E"
                                            "ROYAL_GOLD" -> "#8B0000"
                                            "HERITAGE_GOLD" -> "#B45309"
                                            "ROYAL_NAVY" -> "#1D4ED8"
                                            "PHILATELIC_CRIMSON" -> "#9F1239"
                                            "SLATE_MODERN" -> "#334155"
                                            else -> "#1976D2"
                                        }
                                        viewModel.updateBranding(themePreset = presetCode, accentColorHex = hex)
                                    }
                                    .border(
                                        width = if (isSelected) 2.dp else 1.dp,
                                        color = if (isSelected) OmnixNavy else MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(10.dp),
                                    ),
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = if (isSelected) OmnixNavy.copy(alpha = 0.05f) else MaterialTheme.colorScheme.surface),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(colors.first))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(colors.second))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(text = presetTitle, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                        repeat(4 - rowPresets.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.accentColorHex,
                    onValueChange = { viewModel.updateBranding(accentColorHex = it) },
                    label = { Text("Accent Color Hex") },
                    modifier = Modifier.width(200.dp),
                    singleLine = true,
                )
                Spacer(modifier = Modifier.width(Dimens.spacingMedium))
                // Color Swatch Box
                val swatchColor = try {
                    val cleanHex = state.accentColorHex.removePrefix("#")
                    val colorLong = cleanHex.toLong(16) or 0xFF000000L
                    Color(colorLong)
                } catch (_: Exception) {
                    OmnixNavy
                }
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(swatchColor)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp)),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Branding Image Hashes
            Text(text = "Showcase Logo & Hero Banner Images", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Text(text = "Upload an image file directly to your Storefront server or enter an existing SHA-256 asset hash.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(0.85f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.logoImageHash,
                    onValueChange = { viewModel.updateBranding(logoImageHash = it) },
                    label = { Text("Logo Image SHA-256 Hash") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                if (filePicker != null) {
                    OutlinedButton(
                        onClick = {
                            val picked = filePicker.pickImageFile("Select Store Logo Image")
                            if (picked != null) {
                                viewModel.uploadBrandingImage(picked, isHeroBanner = false)
                            }
                        },
                        enabled = !state.isUploadingImage,
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload Logo...")
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier.fillMaxWidth(0.85f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.heroBannerImageHash,
                    onValueChange = { viewModel.updateBranding(heroBannerImageHash = it) },
                    label = { Text("Hero Banner Image SHA-256 Hash") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                if (filePicker != null) {
                    OutlinedButton(
                        onClick = {
                            val picked = filePicker.pickImageFile("Select Hero Banner Image")
                            if (picked != null) {
                                viewModel.uploadBrandingImage(picked, isHeroBanner = true)
                            }
                        },
                        enabled = !state.isUploadingImage,
                        modifier = Modifier.height(54.dp),
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload Banner...")
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Available Payment Methods
            Text(text = "Available Payment Methods & Gateways", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Text(
                text = "Configure payment methods and credentials. Credentials saved here are encrypted and securely synchronized to your storefront without modifying server files.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Column(
                modifier = Modifier.fillMaxWidth(0.85f),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // PayPal
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("PayPal Online Checkout", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OmnixNavy)
                                Text(
                                    "Immediate online payment via PayPal Orders v2 (locks items for 20 minutes during payment).",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.enablePaypal,
                                onCheckedChange = { viewModel.updatePaymentMethods(enablePaypal = it) },
                            )
                        }

                        if (state.enablePaypal) {
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(12.dp))

                            Text("PayPal API Credentials", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { viewModel.updatePaymentMethods(paypalEnvironment = "sandbox") },
                                ) {
                                    androidx.compose.material3.RadioButton(
                                        selected = state.paypalEnvironment.lowercase() != "production",
                                        onClick = { viewModel.updatePaymentMethods(paypalEnvironment = "sandbox") },
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Sandbox (Testing)", fontSize = 12.sp)
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.clickable { viewModel.updatePaymentMethods(paypalEnvironment = "production") },
                                ) {
                                    androidx.compose.material3.RadioButton(
                                        selected = state.paypalEnvironment.lowercase() == "production",
                                        onClick = { viewModel.updatePaymentMethods(paypalEnvironment = "production") },
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Live (Production)", fontSize = 12.sp)
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = state.paypalClientId,
                                onValueChange = { viewModel.updatePaymentMethods(paypalClientId = it) },
                                label = { Text("PayPal Client ID") },
                                placeholder = { Text("e.g. sb_client_id or live_client_id") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = state.paypalClientSecret,
                                onValueChange = { viewModel.updatePaymentMethods(paypalClientSecret = it) },
                                label = { Text("PayPal Secret Key") },
                                placeholder = { Text("Secret key (hidden during display)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            )
                        }
                    }
                }

                // Stripe
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Debit / Credit Card (Stripe)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OmnixNavy)
                                Text(
                                    "Immediate online card checkout via Stripe (locks items for 20 minutes during payment).",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = state.enableStripe,
                                onCheckedChange = { viewModel.updatePaymentMethods(enableStripe = it) },
                            )
                        }

                        if (state.enableStripe) {
                            Spacer(modifier = Modifier.height(12.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(12.dp))

                            Text("Stripe API Credentials", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = state.stripePublishableKey,
                                onValueChange = { viewModel.updatePaymentMethods(stripePublishableKey = it) },
                                label = { Text("Stripe Publishable Key") },
                                placeholder = { Text("pk_test_... or pk_live_...") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )

                            Spacer(modifier = Modifier.height(8.dp))

                            OutlinedTextField(
                                value = state.stripeSecretKey,
                                onValueChange = { viewModel.updatePaymentMethods(stripeSecretKey = it) },
                                label = { Text("Stripe Secret Key") },
                                placeholder = { Text("sk_test_... or sk_live_...") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            )
                        }
                    }
                }

                // Invoice
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Pay by Invoice (Bank Transfer, Cheque, Postal Order)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OmnixNavy)
                        Text(
                            "Places items on 14-day hold awaiting offline settlement. Available only to users approved in the Customers screen.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.enableInvoice,
                        onCheckedChange = { viewModel.updatePaymentMethods(enableInvoice = it) },
                    )
                }

                Spacer(modifier = Modifier.height(Dimens.spacingMedium))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(Dimens.spacingMedium))

                // Email / SMTP Settings
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Outgoing Email Server (SMTP)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = OmnixNavy)
                        Text(
                            "Storefront sends order confirmations, dispatch notices, and verification codes through this SMTP account.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = state.smtpHost,
                                onValueChange = { viewModel.updateSmtpConfig(host = it) },
                                label = { Text("SMTP Host") },
                                placeholder = { Text("smtp.fastmail.com / smtp.sendgrid.net") },
                                modifier = Modifier.weight(2f),
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = state.smtpPort,
                                onValueChange = { viewModel.updateSmtpConfig(port = it) },
                                label = { Text("Port") },
                                placeholder = { Text("465") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { viewModel.updateSmtpConfig(secure = !state.smtpSecure) },
                        ) {
                            Checkbox(
                                checked = state.smtpSecure,
                                onCheckedChange = { viewModel.updateSmtpConfig(secure = it) },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Use SSL / TLS (recommended for port 465)", fontSize = 12.sp)
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedTextField(
                                value = state.smtpUser,
                                onValueChange = { viewModel.updateSmtpConfig(user = it) },
                                label = { Text("SMTP Username / Email") },
                                placeholder = { Text("user@example.com") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = state.smtpPass,
                                onValueChange = { viewModel.updateSmtpConfig(pass = it) },
                                label = { Text("SMTP Password / App Password") },
                                placeholder = { Text("Password") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = state.smtpFrom,
                            onValueChange = { viewModel.updateSmtpConfig(from = it) },
                            label = { Text("From Address / Display Name") },
                            placeholder = { Text("\"Storefront\" <user@example.com>") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = "Verify Email Dispatch (Send Test Email)",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = OmnixNavy,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Send an immediate test message through your SMTP credentials to verify relay authentication and deliverability.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = testEmailRecipient,
                                onValueChange = { testEmailRecipient = it },
                                label = { Text("Test Recipient Address") },
                                placeholder = { Text("admin@example.com") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                            )
                            Button(
                                onClick = { viewModel.sendTestEmail(testEmailRecipient) },
                                enabled = !state.isSendingTestEmail && testEmailRecipient.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                if (state.isSendingTestEmail) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Testing...", fontSize = 12.sp)
                                } else {
                                    Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Send Test Email", fontSize = 12.sp)
                                }
                            }
                        }

                        if (!state.testEmailFeedback.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val isErr = state.isTestEmailError
                            Surface(
                                color = if (isErr) Color(0xFFFFEBEE) else Color(0xFFE8F5E9),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                        Icon(
                                            if (isErr) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            tint = if (isErr) Color(0xFFC62828) else Color(0xFF2E7D32),
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = state.testEmailFeedback!!,
                                            fontSize = 12.sp,
                                            color = if (isErr) Color(0xFFC62828) else Color(0xFF2E7D32),
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = { viewModel.dismissTestEmailFeedback() },
                                        modifier = Modifier.size(20.dp),
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "Dismiss",
                                            tint = if (isErr) Color(0xFFC62828) else Color(0xFF2E7D32),
                                            modifier = Modifier.size(13.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


