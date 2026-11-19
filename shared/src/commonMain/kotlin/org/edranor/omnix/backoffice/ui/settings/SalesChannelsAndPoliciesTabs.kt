package org.edranor.omnix.backoffice.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.storefront.domain.PluginStateDto
import org.edranor.omnix.backoffice.theme.Dimens
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun PublishingPoliciesTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onPoliciesSaved: (() -> Unit)? = null,
) {
    var minBundleValueText by remember(state.minimumBundleValue) { mutableStateOf("%.2f".format(state.minimumBundleValue)) }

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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Storefront Publishing Policies",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Configure listing validation criteria, price safeguards, and order checkout constraints.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 1: Listing Safeguard Rules
            Text(text = "Listing Safeguard Rules", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Allow Zero-Price (£0.00) / Free Listings", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "When disabled (recommended), any item with a £0.00 asking price fails validation and transitions to FOR_SALE_INVALID status. When enabled, promotional and free items may be published.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.allowZeroPriceItems,
                    onCheckedChange = { viewModel.toggleAllowZeroPriceItems(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 2: Storefront Basket & Order Constraints
            Text(text = "Storefront Basket & Order Constraints", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            OutlinedTextField(
                value = minBundleValueText,
                onValueChange = { minBundleValueText = it },
                label = { Text("Minimum Basket / Order Value (£)") },
                supportingText = {
                    Text("Minimum subtotal required for Storefront direct purchase / basket holds. Baskets below this amount cannot proceed to checkout.")
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 3: Listings Manager & Archive Preferences
            Text(text = "Listings Manager & Archive Preferences", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = "Show Sold & Archive Tab in Listings Manager", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "When disabled (default), Listings Manager strictly focuses on active, sellable stock. When enabled, a 'Sold & Archive' tab appears to browse historical sales and relist items.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Switch(
                    checked = state.showSoldListingsTab,
                    onCheckedChange = { viewModel.setShowSoldListingsTab(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                )
            }

            if (state.showSoldListingsTab) {
                Spacer(modifier = Modifier.height(Dimens.spacingSmall))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Archive Retention Window", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Limits which historical listings are loaded into the Sold & Archive tab to maintain snappy performance.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "30" to "30 Days",
                            "60" to "60 Days",
                            "90" to "90 Days",
                            "365" to "1 Year",
                            "ALL" to "All Time",
                        ).forEach { (key, label) ->
                            val isSel = state.listingsArchiveWindow == key
                            OutlinedButton(
                                onClick = { viewModel.setListingsArchiveWindow(key) },
                                shape = RoundedCornerShape(8.dp),
                                colors = if (isSel) {
                                    ButtonDefaults.outlinedButtonColors(
                                        containerColor = OmnixNavy,
                                        contentColor = Color.White,
                                    )
                                } else {
                                    ButtonDefaults.outlinedButtonColors()
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(label, fontSize = 11.sp, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Active Policies Summary Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(OmnixNavy.copy(alpha = 0.05f))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Direct Sales Channel Architecture",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = OmnixNavy,
                    )
                }
                Text(
                    text = "Omnix operates exclusively on the Direct Storefront showcase channel, providing clean inventory presentation and direct customer inquiries without external marketplace friction.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Security, contentDescription = null, tint = Color(0xFF1565C0), modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Jurisdiction & Sanctions Compliance",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = OmnixNavy,
                    )
                }
                Text(
                    text = "Items associated with restricted jurisdictions (e.g. Cuba, Iran, North Korea, Syria, Crimea) are automatically flagged and restricted in accordance with export control policies.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Save Policies Button
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = {
                        viewModel.savePublishingPolicies(
                            minimumBundleValue = minBundleValueText.toDoubleOrNull() ?: state.minimumBundleValue,
                            onSaved = onPoliciesSaved,
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Save Policies")
                }
            }
        }
    }
}

@Composable
internal fun SalesChannelsTab(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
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
            // Section 1: Storefront Adapter Capabilities Status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Storefront Adapter Capabilities",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = OmnixNavy,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Storefront hosts the sales channel adapters and exposes their live readiness via GET /api/v1/adapters/capabilities.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                OutlinedButton(
                    onClick = { viewModel.refreshAdapterCapabilities() },
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh Capabilities")
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingMedium))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val visibleCapabilities = state.adapterCapabilities.filter {
                    it.adapterId.equals("direct", ignoreCase = true)
                }
                val displayAdapters = if (visibleCapabilities.isNotEmpty()) {
                    visibleCapabilities.map { cap ->
                        Triple(
                            cap.displayName.ifBlank { cap.adapterId },
                            cap.isConfigured,
                            if (cap.isConfigured) "Configured (${cap.supportedCurrencies.joinToString("/")})" else "Not Configured",
                        )
                    }
                } else {
                    listOf(
                        Triple("Direct Storefront", true, "Configured (GBP)"),
                    )
                }

                displayAdapters.forEach { (name, active, statusLabel) ->
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) Color(0xFFE8F5E9) else Color(0xFFEEEEEE))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (active) Color(0xFF2E7D32) else Color(0xFF757575)),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = name,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (active) Color(0xFF1B5E20) else Color(0xFF616161),
                            )
                            Text(
                                text = statusLabel,
                                fontSize = 10.sp,
                                color = if (active) Color(0xFF2E7D32) else Color(0xFF757575),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(Dimens.spacingLarge))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(Dimens.spacingLarge))

            // Section 2: Storefront Plugins (Shipping & Tax)
            PluginsConfigurationSection(state = state, viewModel = viewModel)
        }
    }
}

@Composable
internal fun PluginsConfigurationSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val shippingPlugins = state.plugins.filter { it.pluginType.equals("SHIPPING", ignoreCase = true) }
    val taxPlugins = state.plugins.filter { it.pluginType.equals("TAX", ignoreCase = true) }

    val activeShipping = shippingPlugins.firstOrNull { it.isEnabled } ?: shippingPlugins.firstOrNull()
    val activeTax = taxPlugins.firstOrNull { it.isEnabled } ?: taxPlugins.firstOrNull()

    var selectedShippingPluginId by remember(activeShipping?.pluginId) { mutableStateOf(activeShipping?.pluginId ?: "shipping:flat-rate") }
    var selectedTaxPluginId by remember(activeTax?.pluginId) { mutableStateOf(activeTax?.pluginId ?: "tax:noop") }

    // Tax Plugin Options State
    val curTaxPlugin = taxPlugins.find { it.pluginId == selectedTaxPluginId }
    val taxConfig = curTaxPlugin?.config
    var taxRateText by remember(selectedTaxPluginId, taxConfig) {
        val rate = taxConfig?.get("ratePercent")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content else "20.0"
        } ?: "20.0"
        mutableStateOf(rate)
    }
    var taxLabelText by remember(selectedTaxPluginId, taxConfig) {
        val lbl = taxConfig?.get("label")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content else "VAT (20%)"
        } ?: "VAT (20%)"
        mutableStateOf(lbl)
    }
    var taxCountriesText by remember(selectedTaxPluginId, taxConfig) {
        val countries = taxConfig?.get("applyToCountries")?.let {
            if (it is kotlinx.serialization.json.JsonArray) it.joinToString(", ") { el -> (el as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "" }
            else "GB"
        } ?: "GB"
        mutableStateOf(countries)
    }
    var taxShippingChecked by remember(selectedTaxPluginId, taxConfig) {
        val ts = taxConfig?.get("taxShipping")?.let {
            if (it is kotlinx.serialization.json.JsonPrimitive) it.content.toBooleanStrictOrNull() ?: false else false
        } ?: false
        mutableStateOf(ts)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Storefront Plugins (Shipping & Tax)",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Select active Node.js calculation plugins and configure their rules (stored in Storefront plugin_config).",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedButton(
            onClick = { viewModel.loadPlugins() },
            enabled = !state.isLoadingPlugins,
        ) {
            if (state.isLoadingPlugins) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(6.dp))
            } else {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text("Refresh Plugins")
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // 1. Shipping Plugin Selection Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Active Shipping Plugin", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Text("Calculates delivery options and postage charges for checkout and order fulfillment.", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                }

                PluginDropdownSelector(
                    selectedPluginId = selectedShippingPluginId,
                    plugins = if (shippingPlugins.isNotEmpty()) shippingPlugins else listOf(
                        PluginStateDto(pluginId = "shipping:flat-rate", pluginType = "SHIPPING", name = "Flat Rate Shipping (Default)", isEnabled = true),
                    ),
                    onSelected = { nextId ->
                        selectedShippingPluginId = nextId
                        viewModel.activatePlugin(nextId)
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val currentShipping = shippingPlugins.find { it.pluginId == selectedShippingPluginId }
            Text(
                text = currentShipping?.description?.ifBlank { "Flat rate postage tiers for UK, Europe, and Rest of World." } ?: "Flat rate postage tiers.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (selectedShippingPluginId == "shipping:flat-rate") {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Tip: Flat-rate postage tiers (Royal Mail 1st Class, Signed For, Europe, World) are managed in Storefront → Content Pages → Terms & Guarantee.",
                    fontSize = 11.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(Dimens.spacingMedium))

    // 2. Tax Plugin Selection & Configuration Card
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Active Tax Plugin", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Text("Applies sales tax or VAT rules to items and invoices.", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
                }

                PluginDropdownSelector(
                    selectedPluginId = selectedTaxPluginId,
                    plugins = if (taxPlugins.isNotEmpty()) taxPlugins else listOf(
                        PluginStateDto(pluginId = "tax:noop", pluginType = "TAX", name = "No Tax / Collector Exempt (Default)", isEnabled = true),
                        PluginStateDto(pluginId = "tax:fixed-rate", pluginType = "TAX", name = "Fixed Rate Tax / VAT", isEnabled = false),
                    ),
                    onSelected = { nextId ->
                        selectedTaxPluginId = nextId
                        viewModel.activatePlugin(nextId)
                    },
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (selectedTaxPluginId == "tax:noop") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xFFE8F5E9))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Tax Exempt Mode Active: zero sales tax / VAT charged on orders. Slips and invoices strictly omit tax lines by default.",
                            fontSize = 12.sp,
                            color = Color(0xFF1B5E20),
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else if (selectedTaxPluginId == "tax:fixed-rate") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Fixed-Rate Tax / VAT Options", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = OmnixNavy)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedTextField(
                            value = taxRateText,
                            onValueChange = { taxRateText = it },
                            label = { Text("Tax Rate (%)") },
                            modifier = Modifier.width(130.dp),
                            singleLine = true,
                        )

                        OutlinedTextField(
                            value = taxLabelText,
                            onValueChange = { taxLabelText = it },
                            label = { Text("Tax Line Description") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )

                        OutlinedTextField(
                            value = taxCountriesText,
                            onValueChange = { taxCountriesText = it },
                            label = { Text("Country Codes (e.g. GB)") },
                            supportingText = { Text("Empty applies to all") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = taxShippingChecked,
                                onCheckedChange = { taxShippingChecked = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = OmnixNavy),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Apply Tax to Postage / Shipping Fee", fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                val rateNum = taxRateText.toDoubleOrNull() ?: 20.0
                                val countriesList = taxCountriesText.split(',')
                                    .map { it.trim().uppercase() }
                                    .filter { it.isNotBlank() }
                                val jsonConfig = kotlinx.serialization.json.buildJsonObject {
                                    put("ratePercent", kotlinx.serialization.json.JsonPrimitive(rateNum))
                                    put("label", kotlinx.serialization.json.JsonPrimitive(taxLabelText.trim()))
                                    put("applyToCountries", kotlinx.serialization.json.JsonArray(countriesList.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                                    put("taxShipping", kotlinx.serialization.json.JsonPrimitive(taxShippingChecked))
                                }
                                viewModel.updatePluginConfiguration(selectedTaxPluginId, jsonConfig)
                            },
                            enabled = !state.isSavingPlugin,
                            colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                        ) {
                            if (state.isSavingPlugin) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(modifier = Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text("Save Tax Plugin Options")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PluginDropdownSelector(
    selectedPluginId: String,
    plugins: List<PluginStateDto>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val current = plugins.find { it.pluginId == selectedPluginId } ?: plugins.firstOrNull()

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = current?.name ?: selectedPluginId,
                    fontSize = 12.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            plugins.forEach { plugin ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = plugin.name,
                                fontWeight = if (plugin.pluginId == selectedPluginId) FontWeight.Bold else FontWeight.Normal,
                                color = if (plugin.pluginId == selectedPluginId) OmnixNavy else Color.Unspecified,
                            )
                            if (plugin.description.isNotBlank()) {
                                Text(
                                    text = plugin.description,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelected(plugin.pluginId)
                        expanded = false
                    },
                )
            }
        }
    }
}
