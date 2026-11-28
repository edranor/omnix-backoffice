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

package org.edranor.omnix.backoffice.ui.reports

import org.edranor.omnix.backoffice.util.getOrWarn

import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.edranor.omnix.backoffice.platform.BackofficeCloseable
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PlatformDispatchers
import org.edranor.omnix.backoffice.platform.PlatformFiles
import org.edranor.omnix.backoffice.platform.PlatformTime
import org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds
import org.edranor.omnix.backoffice.plugins.BackofficePluginDescriptor
import org.edranor.omnix.backoffice.plugins.BackofficePluginExecutionRequest
import org.edranor.omnix.backoffice.plugins.BackofficePluginHook
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.util.BackofficeJson
import kotlin.math.abs

data class ReportsUiState(
    val isLoading: Boolean = false,
    val selectedTemplate: ReportTemplateId = ReportTemplateId.COLLECTOR_SALES_PROFIT,
    val visibleColumns: List<ReportColumn> = ReportTemplateId.COLLECTOR_SALES_PROFIT.defaultColumns,
    val datePreset: ReportDatePreset = ReportDatePreset.ALL_TIME,
    val customStartDate: String = "",
    val customEndDate: String = "",
    val channelFilter: String = "ALL", // ALL, DIRECT, OFFLINE
    val searchQuery: String = "",
    val sortColumn: ReportColumn = ReportColumn.DATE,
    val sortDirection: SortDirection = SortDirection.DESC,
    val allLineItems: List<SalesReportLineItem> = emptyList(),
    val filteredLineItems: List<SalesReportLineItem> = emptyList(),
    val summary: SalesReportSummary = SalesReportSummary(),
    val channelBreakdown: List<ChannelBreakdownRow> = emptyList(),
    val categoryBreakdown: List<CategoryBreakdownRow> = emptyList(),
    val countryBreakdown: List<CountryBreakdownRow> = emptyList(),
    val valueBandBreakdown: List<ValueBandBreakdownRow> = emptyList(),
    val monthlyBreakdown: List<MonthlyBreakdownRow> = emptyList(),
    val availableCurrencies: List<String> = listOf("GBP"),
    val selectedCurrency: String? = null,
    val storeName: String = "Omnix BackOffice",
    val reportPlugins: List<BackofficePluginDescriptor> = emptyList(),
    val lastExportPath: String? = null,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
) {
    val currencySymbol: String
        get() = org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor(summary.currency)

    val isTaxVisible: Boolean
        get() = ReportColumn.TAX_AMOUNT in visibleColumns

    val isMarginVatVisible: Boolean
        get() = ReportColumn.MARGIN_VAT in visibleColumns

    val hasActiveFilters: Boolean
        get() = datePreset != ReportDatePreset.ALL_TIME ||
            !channelFilter.equals("ALL", ignoreCase = true) ||
            searchQuery.isNotBlank()

    val hasCustomizedColumns: Boolean
        get() = visibleColumns != selectedTemplate.defaultColumns
}

class ReportsViewModel(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter? = null,
    private val ioDispatcher: CoroutineDispatcher = PlatformDispatchers.io,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val referenceDateProvider: () -> String = { PlatformTime.currentLocalDateIso() },
) : BackofficeCloseable {

    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
    private val json = BackofficeJson.Default

    private val _uiState = MutableStateFlow(ReportsUiState())
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

    init {
        refreshReports()
    }

    fun refreshReports() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, feedbackMessage = null, isError = false) }
            try {
                val baseUrl = engine.getSetting(BackofficeSettingKeys.STOREFRONT_URL) ?: ""
                val token = engine.getSetting(BackofficeSettingKeys.STOREFRONT_TOKEN) ?: ""

                val remoteOrders = if (baseUrl.isNotBlank() && token.isNotBlank()) {
                    engine.refreshRemoteOrders(baseUrl, token)
                        .getOrWarn("ReportsViewModel", "Failed to fetch remote storefront orders for reports")
                    engine.getAllStorefrontOrders()
                } else {
                    engine.getAllStorefrontOrders()
                }

                val unifiedOrders = gatherCompletedOrders(remoteOrders, baseUrl)
                val lineItems = buildEnrichedLineItems(unifiedOrders)
                val resolvedStoreName = engine.getSetting(BackofficeSettingKeys.PACKING_SLIP_HEADER)?.takeIf { it.isNotBlank() }
                    ?: engine.getSetting(BackofficeSettingKeys.STOREFRONT_NAME)?.takeIf { it.isNotBlank() }
                    ?: "Omnix BackOffice"
                val reportPlugins = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                    "ReportsViewModel",
                    "Failed to load report exporter plugins",
                    emptyList(),
                ) {
                    engine.getBackofficePlugins().filter { it.isEnabled && it.isReportExporter }
                }

                _uiState.update { current ->
                    recomputeDerivedState(
                        current.copy(
                            isLoading = false,
                            allLineItems = lineItems,
                            storeName = resolvedStoreName,
                            reportPlugins = reportPlugins,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedbackMessage = "Failed to refresh sales reports: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun selectTemplate(template: ReportTemplateId) {
        _uiState.update { current ->
            recomputeDerivedState(
                current.copy(
                    selectedTemplate = template,
                    visibleColumns = template.defaultColumns,
                ),
            )
        }
    }

    fun toggleColumn(column: ReportColumn) {
        _uiState.update { current ->
            val nextCols = if (column in current.visibleColumns) {
                if (current.visibleColumns.size > 1) current.visibleColumns - column else current.visibleColumns
            } else {
                ReportColumn.entries.filter { it in current.visibleColumns || it == column }
            }
            current.copy(visibleColumns = nextCols)
        }
    }

    fun selectDatePreset(preset: ReportDatePreset) {
        _uiState.update { current ->
            recomputeDerivedState(current.copy(datePreset = preset))
        }
    }

    fun updateCustomDateRange(startDate: String, endDate: String) {
        _uiState.update { current ->
            recomputeDerivedState(
                current.copy(
                    datePreset = ReportDatePreset.CUSTOM,
                    customStartDate = startDate.trim(),
                    customEndDate = endDate.trim(),
                ),
            )
        }
    }

    fun toggleSort(column: ReportColumn) {
        _uiState.update { current ->
            val nextDir = if (current.sortColumn == column) {
                if (current.sortDirection == SortDirection.DESC) SortDirection.ASC else SortDirection.DESC
            } else {
                if (column.isNumeric || column == ReportColumn.DATE) SortDirection.DESC else SortDirection.ASC
            }
            recomputeDerivedState(current.copy(sortColumn = column, sortDirection = nextDir))
        }
    }

    fun selectChannelFilter(channel: String) {
        _uiState.update { current ->
            recomputeDerivedState(current.copy(channelFilter = channel))
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { current ->
            recomputeDerivedState(current.copy(searchQuery = query))
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null, isError = false) }
    }

    fun resetFilters() {
        _uiState.update { current ->
            recomputeDerivedState(
                current.copy(
                    datePreset = ReportDatePreset.ALL_TIME,
                    customStartDate = "",
                    customEndDate = "",
                    channelFilter = "ALL",
                    searchQuery = "",
                ),
            )
        }
    }

    fun suggestedCsvFileName(): String {
        val tplSlug = _uiState.value.selectedTemplate.name.lowercase()
        val dateSlug = referenceDateProvider()
        return "omnix_sales_report_${tplSlug}_$dateSlug.csv"
    }

    private suspend fun gatherCompletedOrders(
        remoteOrders: List<StorefrontOrderDto>,
        baseUrl: String,
    ): List<StorefrontOrderDto> = engine.aggregateStorefrontOrders(
        mirroredOrders = remoteOrders,
        completedOnly = true,
        requireBuyerEmailForReservations = false,
        includeSoldListings = true,
        includeArchiveFile = true,
        truncateDatesToIsoDay = true,
        baseUrl = baseUrl,
    )

    private suspend fun buildEnrichedLineItems(orders: List<StorefrontOrderDto>): List<SalesReportLineItem> {
        val allListings = org.edranor.omnix.backoffice.util.runCatchingNonFatal(
            "ReportsViewModel",
            "Failed to load listings for report enrichment",
            emptyList(),
        ) {
            engine.getAllListings()
        }
        val listingsById = allListings.associateBy { it.inventoryItemId }
        val listingsByStorefrontId = allListings
            .mapNotNull { l -> l.storefrontListingId?.takeIf { it.isNotBlank() }?.let { it to l } }
            .toMap()
        val listingsBySku = allListings
            .filter { it.sku.isNotBlank() }
            .associateBy { it.sku.trim().uppercase() }

        val allItemIds = buildSet {
            for (ord in orders) {
                for (item in ord.items) {
                    if (item.inventoryItemId.isNotBlank()) add(item.inventoryItemId)
                    val matchedListing = resolveListingForOrderItem(item, listingsById, listingsByStorefrontId, listingsBySku)
                    if (matchedListing != null && matchedListing.inventoryItemId.isNotBlank()) {
                        add(matchedListing.inventoryItemId)
                    }
                }
            }
        }.toList()

        val whById = if (allItemIds.isNotEmpty() && engine.isWarehouseAvailable()) {
            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "ReportsViewModel",
                "Failed to batch-load ${allItemIds.size} warehouse item(s) for report enrichment",
                emptyMap(),
            ) {
                engine.getWarehouseItemsByIds(allItemIds)
            }
        } else {
            emptyMap()
        }
        val knownCountries = if (engine.isWarehouseAvailable()) {
            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                "ReportsViewModel",
                "Failed to load warehouse countries for report fallback",
                emptyList(),
            ) {
                engine.getWarehouseAvailableCountries()
            }.filter { it.isNotBlank() && !it.equals("Various", ignoreCase = true) }
                .sortedByDescending { it.length }
        } else {
            emptyList()
        }
        val decodedPayloads = mutableMapOf<String, org.edranor.omnix.backoffice.storefront.domain.ListingPayload?>()

        val result = mutableListOf<SalesReportLineItem>()
        for (ord in orders) {
            val items = ord.items
            if (items.isEmpty()) continue

            for ((idx, item) in items.withIndex()) {
                val localListing = resolveListingForOrderItem(item, listingsById, listingsByStorefrontId, listingsBySku)
                val whItem = whById[item.inventoryItemId] ?: localListing?.let { whById[it.inventoryItemId] }
                val payloadItem = localListing?.let { listing ->
                    decodedPayloads.getOrPut(listing.inventoryItemId) {
                        listing.payloadJson.takeIf { it.isNotBlank() && it != "{}" }?.let { raw ->
                            org.edranor.omnix.backoffice.util.runCatchingNonFatal(
                                "ReportsViewModel",
                                "Failed to decode listing payload for ${listing.inventoryItemId}",
                                null,
                            ) {
                                json.decodeFromString(
                                    org.edranor.omnix.backoffice.storefront.domain.ListingPayload.serializer(),
                                    raw,
                                )
                            }
                        }
                    }?.item
                }

                val resolvedChannel = when {
                    ord.paymentMethod.uppercase() in listOf("CHEQUE", "POSTAL_ORDER", "BACS", "CASH", "OTHER") ||
                        ord.orderNumber.startsWith("MAN-", ignoreCase = true) -> "OFFLINE"
                    else -> "DIRECT"
                }

                val sku = item.sku?.takeIf { it.isNotBlank() }
                    ?: localListing?.sku?.takeIf { it.isNotBlank() }
                    ?: whItem?.sku?.takeIf { it.isNotBlank() }
                    ?: "SKU-PENDING"
                val title = whItem?.title?.takeIf { it.isNotBlank() && it != "Untitled Item" }
                    ?: payloadItem?.title?.takeIf { it.isNotBlank() && it != "Untitled Item" }
                    ?: item.title
                val categoryName = resolveCategoryName(whItem?.categoryName, payloadItem?.categoryCode, payloadItem?.attributes, sku)
                val countryName = ReportCountryResolver.resolve(
                    whCountry = whItem?.countryName,
                    whDetails = whItem?.details,
                    payloadCountry = payloadItem?.countryName,
                    payloadAttributes = payloadItem?.attributes,
                    payloadCountryCode = payloadItem?.countryCode,
                    title = title,
                    knownWarehouseCountries = knownCountries,
                )

                // Allocate order postage and tax on the first line item of the order so order sums match exact totals
                val allocatedPostage = if (idx == 0) ord.shippingAmount else 0.0
                val allocatedTax = if (idx == 0) ord.taxAmount else 0.0
                val dateNormalized = ord.createdAt.take(10)

                result.add(
                    SalesReportLineItem(
                        orderId = ord.id,
                        orderNumber = ord.orderNumber,
                        date = dateNormalized,
                        customerName = ord.customerName,
                        customerEmail = ord.customerEmail,
                        channel = resolvedChannel,
                        paymentMethod = ord.paymentMethod,
                        status = ord.status,
                        inventoryItemId = item.inventoryItemId.ifBlank { localListing?.inventoryItemId.orEmpty() },
                        sku = sku,
                        itemTitle = title,
                        categoryName = categoryName,
                        countryName = countryName,
                        salePrice = item.price,
                        purchaseCost = whItem?.purchasePrice,
                        allocatedPostage = allocatedPostage,
                        allocatedTax = allocatedTax,
                        taxLabel = ord.taxLabel,
                        currency = item.currency.ifBlank { ord.currency },
                    ),
                )
            }
        }
        return result.sortedWith(compareByDescending<SalesReportLineItem> { it.date }.thenByDescending { it.orderNumber })
    }

    private fun resolveListingForOrderItem(
        item: org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto,
        listingsById: Map<String, org.edranor.omnix.backoffice.storefront.domain.BackofficeListing>,
        listingsByStorefrontId: Map<String, org.edranor.omnix.backoffice.storefront.domain.BackofficeListing>,
        listingsBySku: Map<String, org.edranor.omnix.backoffice.storefront.domain.BackofficeListing>,
    ): org.edranor.omnix.backoffice.storefront.domain.BackofficeListing? {
        return listingsById[item.inventoryItemId]
            ?: item.listingId?.takeIf { it.isNotBlank() }?.let { listingsByStorefrontId[it] }
            ?: item.sku?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { listingsBySku[it] }
    }

    private fun resolveCategoryName(
        whCategory: String?,
        payloadCategoryCode: String?,
        payloadAttributes: Map<String, String>?,
        sku: String,
    ): String {
        whCategory?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        payloadAttributes?.get("Category")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        when (payloadCategoryCode?.trim()?.uppercase()) {
            "COINS", "COIN" -> return "Coins"
            "BANKNOTES", "BANKNOTE", "NOTES" -> return "Banknotes"
            "STAMPS", "STAMP" -> return "Stamps"
            "POSTCARDS", "POSTCARD" -> return "Postcards"
            "TOKENS", "TOKEN" -> return "Tokens"
            "MEDALS", "MEDAL" -> return "Medals"
        }
        val upperSku = sku.trim().uppercase()
        return when {
            upperSku.startsWith("NOTE-") -> "Banknotes"
            upperSku.startsWith("STMP-") -> "Stamps"
            upperSku.startsWith("CARD-") -> "Postcards"
            else -> "Coins"
        }
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0

    fun selectCurrency(currency: String) {
        val norm = currency.trim().uppercase().takeIf { it.isNotEmpty() }
        _uiState.update { recomputeDerivedState(it.copy(selectedCurrency = norm)) }
    }

    private fun recomputeDerivedState(state: ReportsUiState): ReportsUiState {
        val today = referenceDateProvider()
        val filtered = state.allLineItems.filter { item ->
            val matchesDate = matchesDatePreset(
                dateStr = item.date,
                preset = state.datePreset,
                todayIso = today,
                customStart = state.customStartDate,
                customEnd = state.customEndDate,
            )
            val matchesChannel = when (state.channelFilter.uppercase()) {
                "ALL" -> true
                else -> item.channel.equals(state.channelFilter, ignoreCase = true)
            }
            val q = state.searchQuery.trim()
            val matchesQuery = if (q.isEmpty()) {
                true
            } else {
                item.orderNumber.contains(q, ignoreCase = true) ||
                    item.sku.contains(q, ignoreCase = true) ||
                    item.itemTitle.contains(q, ignoreCase = true) ||
                    item.customerName.contains(q, ignoreCase = true) ||
                    item.categoryName.contains(q, ignoreCase = true) ||
                    item.countryName.contains(q, ignoreCase = true)
            }
            matchesDate && matchesChannel && matchesQuery
        }

        val currencies = filtered
            .map { it.currency.trim().uppercase().ifEmpty { "GBP" } }
            .distinct()
            .sortedWith(compareBy<String> { if (it == "GBP") 0 else 1 }.thenBy { it })
            .ifEmpty { listOf("GBP") }
        val activeCurrency = state.selectedCurrency?.uppercase()?.takeIf { it in currencies } ?: currencies.first()
        val currencyFiltered = sortLineItems(
            items = filtered.filter {
                it.currency.trim().uppercase().ifEmpty { "GBP" } == activeCurrency
            },
            column = state.sortColumn,
            direction = state.sortDirection,
        )

        val distinctOrderIds = currencyFiltered.map { it.orderNumber }.distinct()
        val orderCount = distinctOrderIds.size
        val itemsSoldCount = currencyFiltered.size
        val totalNetSales = round2(currencyFiltered.sumOf { it.salePrice })
        val totalCogs = round2(currencyFiltered.sumOf { it.effectiveCost })
        val totalGrossProfit = round2(totalNetSales - totalCogs)
        val grossMarginPercent = if (totalNetSales > 0.0) round2((totalGrossProfit / totalNetSales) * 100.0) else 0.0
        val totalPostage = round2(currencyFiltered.sumOf { it.allocatedPostage })
        val totalTax = round2(currencyFiltered.sumOf { it.allocatedTax })
        val totalMarginVat = round2(currencyFiltered.sumOf { it.marginSchemeVat })
        val totalGrossRevenue = round2(totalNetSales + totalPostage + totalTax)
        val aov = if (orderCount > 0) round2(totalNetSales / orderCount) else 0.0
        val missingCostCount = currencyFiltered.count { it.purchaseCost == null }

        val summary = SalesReportSummary(
            orderCount = orderCount,
            itemsSoldCount = itemsSoldCount,
            totalNetSales = totalNetSales,
            totalCogs = totalCogs,
            totalGrossProfit = totalGrossProfit,
            grossMarginPercent = grossMarginPercent,
            totalPostage = totalPostage,
            totalTax = totalTax,
            totalMarginSchemeVat = totalMarginVat,
            totalGrossRevenue = totalGrossRevenue,
            averageOrderValue = aov,
            missingCostCount = missingCostCount,
            currency = activeCurrency,
        )

        val channelBreakdown = currencyFiltered
            .groupBy { it.channel.uppercase() }
            .map { (ch, rows) ->
                val chSales = round2(rows.sumOf { it.salePrice })
                val chProfit = round2(rows.sumOf { it.grossProfit })
                val share = if (totalNetSales > 0.0) round2((chSales / totalNetSales) * 100.0) else 0.0
                ChannelBreakdownRow(
                    channel = ch,
                    orderCount = rows.map { it.orderNumber }.distinct().size,
                    itemCount = rows.size,
                    netSales = chSales,
                    grossProfit = chProfit,
                    sharePercent = share,
                )
            }
            .sortedByDescending { it.netSales }

        val categoryBreakdown = currencyFiltered
            .groupBy { it.categoryName }
            .map { (cat, rows) ->
                val catSales = round2(rows.sumOf { it.salePrice })
                val itemShare = if (itemsSoldCount > 0) round2((rows.size.toDouble() / itemsSoldCount) * 100.0) else 0.0
                val avgPrice = if (rows.isNotEmpty()) round2(catSales / rows.size) else 0.0
                CategoryBreakdownRow(
                    categoryName = cat,
                    itemCount = rows.size,
                    netSales = catSales,
                    cogs = round2(rows.sumOf { it.effectiveCost }),
                    grossProfit = round2(rows.sumOf { it.grossProfit }),
                    itemSharePercent = itemShare,
                    averagePrice = avgPrice,
                )
            }
            .sortedWith(compareByDescending<CategoryBreakdownRow> { it.itemCount }.thenByDescending { it.netSales })

        val countryBreakdown = currencyFiltered
            .groupBy { it.countryName.ifBlank { "Various" } }
            .map { (country, rows) ->
                val countrySales = round2(rows.sumOf { it.salePrice })
                val itemShare = if (itemsSoldCount > 0) round2((rows.size.toDouble() / itemsSoldCount) * 100.0) else 0.0
                val avgPrice = if (rows.isNotEmpty()) round2(countrySales / rows.size) else 0.0
                CountryBreakdownRow(
                    countryName = country,
                    itemCount = rows.size,
                    itemSharePercent = itemShare,
                    netSales = countrySales,
                    averagePrice = avgPrice,
                    grossProfit = round2(rows.sumOf { it.grossProfit }),
                )
            }
            .sortedWith(compareByDescending<CountryBreakdownRow> { it.itemCount }.thenByDescending { it.netSales })

        val valueBandOrder = listOf("UNDER_25", "25_TO_99", "100_TO_249", "250_TO_499", "500_PLUS")
        val valueBandBreakdown = currencyFiltered
            .groupBy { item ->
                when {
                    item.salePrice < 25.0 -> "UNDER_25"
                    item.salePrice < 100.0 -> "25_TO_99"
                    item.salePrice < 250.0 -> "100_TO_249"
                    item.salePrice < 500.0 -> "250_TO_499"
                    else -> "500_PLUS"
                }
            }
            .let { grouped ->
                valueBandOrder.mapNotNull { bandId ->
                    val rows = grouped[bandId] ?: return@mapNotNull null
                    val bandSales = round2(rows.sumOf { it.salePrice })
                    ValueBandBreakdownRow(
                        bandId = bandId,
                        itemCount = rows.size,
                        itemSharePercent = if (itemsSoldCount > 0) round2((rows.size.toDouble() / itemsSoldCount) * 100.0) else 0.0,
                        netSales = bandSales,
                        revenueSharePercent = if (totalNetSales > 0.0) round2((bandSales / totalNetSales) * 100.0) else 0.0,
                        grossProfit = round2(rows.sumOf { it.grossProfit }),
                    )
                }
            }

        val monthlyBreakdown = currencyFiltered
            .groupBy { it.date.take(7).ifBlank { "Unknown" } }
            .map { (month, rows) ->
                val monthSales = round2(rows.sumOf { it.salePrice })
                MonthlyBreakdownRow(
                    monthKey = month,
                    itemCount = rows.size,
                    netSales = monthSales,
                    grossProfit = round2(rows.sumOf { it.grossProfit }),
                    revenueSharePercent = if (totalNetSales > 0.0) round2((monthSales / totalNetSales) * 100.0) else 0.0,
                )
            }
            .sortedByDescending { it.monthKey }

        return state.copy(
            filteredLineItems = currencyFiltered,
            summary = summary,
            channelBreakdown = channelBreakdown,
            categoryBreakdown = categoryBreakdown,
            countryBreakdown = countryBreakdown,
            valueBandBreakdown = valueBandBreakdown,
            monthlyBreakdown = monthlyBreakdown,
            availableCurrencies = currencies,
            selectedCurrency = activeCurrency,
        )
    }

    private fun sortLineItems(
        items: List<SalesReportLineItem>,
        column: ReportColumn,
        direction: SortDirection,
    ): List<SalesReportLineItem> {
        val baseComparator: Comparator<SalesReportLineItem> = when (column) {
            ReportColumn.DATE -> compareBy { it.date }
            ReportColumn.ORDER_NUMBER -> compareBy { it.orderNumber.lowercase() }
            ReportColumn.CUSTOMER -> compareBy { it.customerName.lowercase() }
            ReportColumn.CHANNEL -> compareBy { it.channel.lowercase() }
            ReportColumn.CATEGORY -> compareBy { it.categoryName.lowercase() }
            ReportColumn.COUNTRY -> compareBy { it.countryName.lowercase() }
            ReportColumn.SKU -> compareBy { it.sku.lowercase() }
            ReportColumn.ITEM_TITLE -> compareBy { it.itemTitle.lowercase() }
            ReportColumn.SALE_PRICE -> compareBy { it.salePrice }
            ReportColumn.PURCHASE_COST -> compareBy { it.purchaseCost ?: Double.NEGATIVE_INFINITY }
            ReportColumn.GROSS_PROFIT -> compareBy { it.grossProfit }
            ReportColumn.MARGIN_PERCENT -> compareBy { it.marginPercent }
            ReportColumn.POSTAGE -> compareBy { it.allocatedPostage }
            ReportColumn.TAX_AMOUNT -> compareBy { it.allocatedTax }
            ReportColumn.MARGIN_VAT -> compareBy { it.marginSchemeVat }
            ReportColumn.TOTAL_AMOUNT -> compareBy { it.totalCollected }
        }
        val directed = if (direction == SortDirection.DESC) baseComparator.reversed() else baseComparator
        return items.sortedWith(
            directed
                .thenByDescending { it.date }
                .thenByDescending { it.orderNumber },
        )
    }

    private fun matchesDatePreset(
        dateStr: String,
        preset: ReportDatePreset,
        todayIso: String,
        customStart: String = "",
        customEnd: String = "",
    ): Boolean {
        if (preset == ReportDatePreset.ALL_TIME) return true
        val day = dateStr.take(10)
        val daysAgo = PlatformTime.daysBetweenLocalDates(day, todayIso) ?: return true
        val itemYear = day.take(4).toIntOrNull()
        val todayYear = todayIso.take(4).toIntOrNull()
        return when (preset) {
            ReportDatePreset.LAST_30_DAYS -> daysAgo <= 30L
            ReportDatePreset.LAST_90_DAYS -> daysAgo <= 90L
            ReportDatePreset.THIS_YEAR -> itemYear != null && todayYear != null && itemYear == todayYear
            ReportDatePreset.LAST_YEAR -> itemYear != null && todayYear != null && itemYear == todayYear - 1
            ReportDatePreset.UK_TAX_YEAR_CURRENT -> matchesUkTaxYear(day, todayIso, previous = false)
            ReportDatePreset.UK_TAX_YEAR_PREVIOUS -> matchesUkTaxYear(day, todayIso, previous = true)
            ReportDatePreset.CUSTOM -> {
                val validStart = customStart.takeIf { ISO_DATE_REGEX.matches(it) }
                val validEnd = customEnd.takeIf { ISO_DATE_REGEX.matches(it) }
                (validStart == null || day >= validStart) && (validEnd == null || day <= validEnd)
            }
            ReportDatePreset.ALL_TIME -> true
        }
    }

    private fun matchesUkTaxYear(dayIso: String, todayIso: String, previous: Boolean): Boolean {
        val todayYear = todayIso.take(4).toIntOrNull() ?: return true
        val currentStartYear = if (todayIso.take(10) >= "$todayYear-04-06") todayYear else todayYear - 1
        val startYear = if (previous) currentStartYear - 1 else currentStartYear
        val startIso = "$startYear-04-06"
        val endIso = "${startYear + 1}-04-05"
        return dayIso in startIso..endIso
    }

    companion object {
        private val ISO_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
    }

    fun formatCellValue(item: SalesReportLineItem, column: ReportColumn, sym: String): String {
        return when (column) {
            ReportColumn.DATE -> item.date
            ReportColumn.ORDER_NUMBER -> item.orderNumber
            ReportColumn.CUSTOMER -> item.customerName
            ReportColumn.CHANNEL -> item.channel
            ReportColumn.CATEGORY -> item.categoryName
            ReportColumn.COUNTRY -> item.countryName
            ReportColumn.SKU -> item.sku
            ReportColumn.ITEM_TITLE -> item.itemTitle
            ReportColumn.SALE_PRICE -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.salePrice)}"
            ReportColumn.PURCHASE_COST -> if (item.purchaseCost != null) "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.purchaseCost)}" else "—"
            ReportColumn.GROSS_PROFIT -> {
                val p = item.grossProfit
                val absStr = org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(abs(p))
                if (p < 0.0 && absStr != "0.00") "-$sym$absStr" else "$sym$absStr"
            }
            ReportColumn.MARGIN_PERCENT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(item.marginPercent, decimals = 1)
            ReportColumn.POSTAGE -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.allocatedPostage)}"
            ReportColumn.TAX_AMOUNT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.allocatedTax)}"
            ReportColumn.MARGIN_VAT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.marginSchemeVat)}"
            ReportColumn.TOTAL_AMOUNT -> "$sym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.totalCollected)}"
        }
    }

    private fun formatCsvCellValue(item: SalesReportLineItem, column: ReportColumn): String {
        return when (column) {
            ReportColumn.DATE -> item.date
            ReportColumn.ORDER_NUMBER -> item.orderNumber
            ReportColumn.CUSTOMER -> item.customerName
            ReportColumn.CHANNEL -> item.channel
            ReportColumn.CATEGORY -> item.categoryName
            ReportColumn.COUNTRY -> item.countryName
            ReportColumn.SKU -> item.sku
            ReportColumn.ITEM_TITLE -> item.itemTitle
            ReportColumn.SALE_PRICE -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.salePrice)
            ReportColumn.PURCHASE_COST -> if (item.purchaseCost != null) org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.purchaseCost) else "0.00"
            ReportColumn.GROSS_PROFIT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.grossProfit)
            ReportColumn.MARGIN_PERCENT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.marginPercent, decimals = 1)
            ReportColumn.POSTAGE -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.allocatedPostage)
            ReportColumn.TAX_AMOUNT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.allocatedTax)
            ReportColumn.MARGIN_VAT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.marginSchemeVat)
            ReportColumn.TOTAL_AMOUNT -> org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(item.totalCollected)
        }
    }

    private fun escapeCsv(raw: String): String {
        val safe = if (
            raw.isNotEmpty() &&
            raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') &&
            raw.trim().toDoubleOrNull() == null
        ) {
            "'$raw"
        } else {
            raw
        }
        return if (safe.contains(',') || safe.contains('"') || safe.contains('\n') || safe.contains('\r')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    private fun escapeHtml(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        return buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(ch)
                }
            }
        }
    }

    fun generateCsvContent(): String {
        val state = _uiState.value
        val cols = state.visibleColumns
        val sb = StringBuilder()

        // Header row strictly matching active template's visible columns (no VAT/tax columns by default!)
        sb.appendLine(cols.joinToString(",") { escapeCsv(it.header) })

        for (item in state.filteredLineItems) {
            val rowStr = cols.joinToString(",") { col ->
                escapeCsv(formatCsvCellValue(item, col))
            }
            sb.appendLine(rowStr)
        }

        return sb.toString()
    }

    private fun buildReportPluginExecutionRequest(
        state: ReportsUiState,
        pluginId: String,
    ): BackofficePluginExecutionRequest {
        val columnsJson = JsonArray(state.visibleColumns.map { JsonPrimitive(it.name) })
        val lineItemsJson = buildJsonArray {
            for (item in state.filteredLineItems) {
                add(
                    buildJsonObject {
                        put("date", item.date)
                        put("orderNumber", item.orderNumber)
                        put("customerName", item.customerName)
                        put("channel", item.channel)
                        put("categoryName", item.categoryName)
                        put("countryName", item.countryName)
                        put("sku", item.sku)
                        put("itemTitle", item.itemTitle)
                        put("salePrice", item.salePrice)
                        if (item.purchaseCost != null) {
                            put("purchaseCost", item.purchaseCost)
                        }
                        put("grossProfit", item.grossProfit)
                        put("marginPercent", item.marginPercent)
                        put("allocatedPostage", item.allocatedPostage)
                        put("allocatedTax", item.allocatedTax)
                        put("marginSchemeVat", item.marginSchemeVat)
                        put("totalCollected", item.totalCollected)
                        put("currency", item.currency)
                    },
                )
            }
        }
        return BackofficePluginExecutionRequest(
            pluginId = pluginId,
            hook = BackofficePluginHook.REPORT_EXPORTER,
            parameters = mapOf(
                "templateSlug" to JsonPrimitive(state.selectedTemplate.name.lowercase()),
                "templateTitle" to JsonPrimitive(state.selectedTemplate.title),
                "periodLabel" to JsonPrimitive(state.datePreset.label),
                "channelFilter" to JsonPrimitive(state.channelFilter),
                "dateSlug" to JsonPrimitive(referenceDateProvider()),
                "currency" to JsonPrimitive(state.summary.currency),
                "columns" to columnsJson,
                "lineItems" to lineItemsJson,
            ),
        )
    }

    private suspend fun resolveDefaultExportDirectory(): String {
        val configured = engine.getSetting(BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { org.edranor.omnix.backoffice.storefront.domain.expandUserHomePath(it) }
        if (!configured.isNullOrBlank()) {
            return configured
        }
        val userHome = PlatformFiles.userHomePath().ifBlank { "." }
        return PlatformFiles.resolveChild(userHome, "Documents/Omnix/Reports")
    }

    private fun sanitizeFileName(raw: String?, fallback: String): String =
        raw?.trim()?.takeIf {
            it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..")
        } ?: fallback

    fun exportCsvToFile(targetPath: String? = null) {
        scope.launch {
            try {
                val state = _uiState.value
                val pluginResult = engine.executeBackofficePlugin(
                    buildReportPluginExecutionRequest(state, BackofficeBuiltInPluginIds.SALES_LEDGER_CSV),
                )
                val (csv, suggestedName) = pluginResult.fold(
                    onSuccess = { response ->
                        if (!response.success) {
                            throw IllegalStateException(response.errorMessage ?: "CSV export plugin failed.")
                        }
                        val content = response.outputContentText
                            ?: throw IllegalStateException("CSV export plugin returned no content.")
                        content to (response.suggestedFileName ?: suggestedCsvFileName())
                    },
                    onFailure = { err ->
                        val isLegacyEngine = err is UnsupportedOperationException ||
                            err.message?.contains("Unknown RPC method", ignoreCase = true) == true
                        if (isLegacyEngine) {
                            generateCsvContent() to suggestedCsvFileName()
                        } else {
                            throw err
                        }
                    },
                )
                val safeSuggestedName = sanitizeFileName(suggestedName, suggestedCsvFileName())
                val outPath = if (!targetPath.isNullOrBlank()) {
                    targetPath
                } else {
                    val dir = resolveDefaultExportDirectory()
                    PlatformFiles.mkdirs(dir)
                    PlatformFiles.resolveChild(dir, safeSuggestedName)
                }
                PlatformFiles.writeText(outPath, csv)
                val absPath = PlatformFiles.absolutePath(outPath)

                _uiState.update {
                    it.copy(
                        lastExportPath = absPath,
                        feedbackMessage = "Exported ${state.filteredLineItems.size} rows to $absPath",
                        isError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to export CSV: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun exportViaPlugin(plugin: BackofficePluginDescriptor, targetPath: String? = null) {
        scope.launch {
            try {
                val state = _uiState.value
                val response = engine.executeBackofficePlugin(
                    buildReportPluginExecutionRequest(state, plugin.id),
                ).getOrThrow()

                if (!response.success) {
                    throw IllegalStateException(response.errorMessage ?: "Plugin '${plugin.name}' failed.")
                }

                val ext = plugin.outputExtension?.takeIf { it.isNotBlank() } ?: ".txt"
                val fallbackName = "omnix_report_${plugin.id.replace(':', '_')}_${referenceDateProvider()}$ext"
                val safeName = sanitizeFileName(response.suggestedFileName, fallbackName)
                val outPath = if (!targetPath.isNullOrBlank()) {
                    targetPath
                } else {
                    val dir = resolveDefaultExportDirectory()
                    PlatformFiles.mkdirs(dir)
                    PlatformFiles.resolveChild(dir, safeName)
                }

                val textContent = response.outputContentText
                val base64Content = response.outputContentBase64
                when {
                    textContent != null -> PlatformFiles.writeText(outPath, textContent)
                    base64Content != null -> PlatformFiles.writeBytes(outPath, Base64.decode(base64Content))
                    else -> throw IllegalStateException("Plugin '${plugin.name}' returned no file content.")
                }

                val absPath = PlatformFiles.absolutePath(outPath)
                _uiState.update {
                    it.copy(
                        lastExportPath = absPath,
                        feedbackMessage = response.displayMessage?.takeIf { m -> m.isNotBlank() }
                            ?.let { m -> "$m Saved to $absPath" }
                            ?: "Exported via ${plugin.name} to $absPath",
                        isError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to export via ${plugin.name}: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }

    fun generatePrintableReportHtml(): String {
        val state = _uiState.value
        val sym = state.currencySymbol
        val cols = state.visibleColumns
        val sum = state.summary
        val storeName = state.storeName

        val safeStoreName = escapeHtml(storeName)
        val safeTemplateTitle = state.selectedTemplate.title
        val safeSym = escapeHtml(sym)

        val headersHtml = cols.joinToString("\n") { col ->
            val alignClass = if (col.isNumeric) " class=\"num\"" else ""
            "<th$alignClass>${escapeHtml(col.header)}</th>"
        }

        val rowsHtml = state.filteredLineItems.joinToString("\n") { item ->
            val cells = cols.joinToString("") { col ->
                val alignClass = if (col.isNumeric) " class=\"num\"" else ""
                "<td$alignClass>${escapeHtml(formatCellValue(item, col, sym))}</td>"
            }
            "<tr>$cells</tr>"
        }

        val taxKpiHtml = if (state.isTaxVisible) {
            """
            <div class="kpi">
                <div class="kpi-label">Tax / VAT</div>
                <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalTax)}</div>
            </div>
            """.trimIndent()
        } else ""

        val marginVatKpiHtml = if (state.isMarginVatVisible) {
            """
            <div class="kpi">
                <div class="kpi-label">Margin Scheme VAT (1/6)</div>
                <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalMarginSchemeVat)}</div>
            </div>
            """.trimIndent()
        } else ""

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
                <meta charset="UTF-8">
                <title>$safeTemplateTitle - $safeStoreName</title>
                <style>
                    body { font-family: 'Helvetica Neue', Arial, sans-serif; color: #1a1a1a; margin: 24px; }
                    h1 { color: #041E49; margin: 0 0 4px 0; font-size: 22px; }
                    .meta { color: #555; font-size: 13px; margin-bottom: 20px; }
                    .kpis { display: flex; gap: 16px; margin-bottom: 24px; flex-wrap: wrap; }
                    .kpi { border: 1px solid #d0d7de; border-radius: 6px; padding: 12px 16px; min-width: 130px; background: #f8fafd; }
                    .kpi-label { font-size: 11px; color: #555; text-transform: uppercase; font-weight: bold; }
                    .kpi-val { font-size: 18px; font-weight: bold; color: #041E49; margin-top: 4px; }
                    table { width: 100%; border-collapse: collapse; font-size: 12px; }
                    th { background: #041E49; color: #fff; text-align: left; padding: 8px 10px; }
                    td { padding: 8px 10px; border-bottom: 1px solid #e5e7eb; }
                    .num { text-align: right; }
                </style>
            </head>
            <body>
                <h1>$safeStoreName — $safeTemplateTitle</h1>
                <div class="meta">Period: ${escapeHtml(state.datePreset.label)} | Channel: ${escapeHtml(state.channelFilter)} | Currency: ${escapeHtml(sum.currency)} | Orders: ${sum.orderCount} | Items Sold: ${sum.itemsSoldCount}</div>
                <div class="kpis">
                    <div class="kpi">
                        <div class="kpi-label">Net Item Sales</div>
                        <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalNetSales)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Purchase Cost (COGS)</div>
                        <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalCogs)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Gross Profit (${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(sum.grossMarginPercent, decimals = 1)})</div>
                        <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalGrossProfit)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Postage Collected</div>
                        <div class="kpi-val">$safeSym${org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(sum.totalPostage)}</div>
                    </div>
                    $taxKpiHtml
                    $marginVatKpiHtml
                </div>
                <table>
                    <thead>
                        <tr>$headersHtml</tr>
                    </thead>
                    <tbody>
                        $rowsHtml
                    </tbody>
                </table>
            </body>
            </html>
        """.trimIndent()
    }

    fun printReportSummary() {
        scope.launch {
            try {
                val state = _uiState.value
                val pluginResult = engine.executeBackofficePlugin(
                    buildReportPluginExecutionRequest(state, BackofficeBuiltInPluginIds.SALES_LEDGER_HTML),
                )
                val html = pluginResult.fold(
                    onSuccess = { response ->
                        if (!response.success) {
                            throw IllegalStateException(response.errorMessage ?: "HTML report plugin failed.")
                        }
                        response.outputContentText ?: generatePrintableReportHtml()
                    },
                    onFailure = { err ->
                        val isLegacyEngine = err is UnsupportedOperationException ||
                            err.message?.contains("Unknown RPC method", ignoreCase = true) == true
                        if (isLegacyEngine) {
                            generatePrintableReportHtml()
                        } else {
                            throw err
                        }
                    },
                )
                val ok = documentPrinter?.printOrderSlipHtml(html) ?: false
                _uiState.update {
                    it.copy(
                        feedbackMessage = if (ok) "Opened printable sales report in browser/viewer." else "Printable report generated.",
                        isError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        feedbackMessage = "Failed to generate printable report: ${e.message}",
                        isError = true,
                    )
                }
            }
        }
    }
}
