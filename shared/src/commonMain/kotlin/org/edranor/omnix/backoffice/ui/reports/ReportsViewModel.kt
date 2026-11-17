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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import kotlinx.serialization.json.contentOrNull
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.storefront.domain.OcfArchiveParser
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto
import org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

data class ReportsUiState(
    val isLoading: Boolean = false,
    val selectedTemplate: ReportTemplateId = ReportTemplateId.COLLECTOR_SALES_PROFIT,
    val visibleColumns: List<ReportColumn> = ReportTemplateId.COLLECTOR_SALES_PROFIT.defaultColumns,
    val datePreset: ReportDatePreset = ReportDatePreset.ALL_TIME,
    val channelFilter: String = "ALL", // ALL, DIRECT, EBAY, COLNECT, OFFLINE
    val searchQuery: String = "",
    val allLineItems: List<SalesReportLineItem> = emptyList(),
    val filteredLineItems: List<SalesReportLineItem> = emptyList(),
    val summary: SalesReportSummary = SalesReportSummary(),
    val channelBreakdown: List<ChannelBreakdownRow> = emptyList(),
    val categoryBreakdown: List<CategoryBreakdownRow> = emptyList(),
    val availableCurrencies: List<String> = listOf("GBP"),
    val selectedCurrency: String? = null,
    val lastExportPath: String? = null,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
) {
    val currencySymbol: String
        get() = when (summary.currency.uppercase()) {
            "GBP" -> "£"
            "EUR" -> "€"
            else -> "$"
        }

    val isTaxVisible: Boolean
        get() = ReportColumn.TAX_AMOUNT in visibleColumns

    val isMarginVatVisible: Boolean
        get() = ReportColumn.MARGIN_VAT in visibleColumns
}

class ReportsViewModel(
    private val repository: BackofficeRepository,
    private val warehouseGateway: WarehouseGateway,
    private val apiClient: StorefrontApiClient,
    private val documentPrinter: DocumentPrinter? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val referenceDateProvider: () -> LocalDate = { LocalDate.now() },
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _uiState = MutableStateFlow(ReportsUiState())
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

    init {
        refreshReports()
    }

    fun refreshReports() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, feedbackMessage = null, isError = false) }
            try {
                val baseUrl = repository.getSetting("storefront_url") ?: ""
                val token = repository.getSetting("storefront_token") ?: ""

                val remoteOrders = if (baseUrl.isNotBlank() && token.isNotBlank()) {
                    val fetched = apiClient.getOrders(baseUrl, token).getOrNull()
                    if (!fetched.isNullOrEmpty()) {
                        repository.upsertStorefrontOrders(fetched)
                    }
                    repository.getAllStorefrontOrders()
                } else {
                    repository.getAllStorefrontOrders()
                }

                val unifiedOrders = gatherCompletedOrders(remoteOrders, baseUrl)
                val lineItems = buildEnrichedLineItems(unifiedOrders)

                _uiState.update { current ->
                    recomputeDerivedState(current.copy(isLoading = false, allLineItems = lineItems))
                }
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

    private suspend fun gatherCompletedOrders(
        remoteOrders: List<StorefrontOrderDto>,
        baseUrl: String,
    ): List<StorefrontOrderDto> {
        val byOrderNumber = mutableMapOf<String, StorefrontOrderDto>()

        for (ord in remoteOrders) {
            if (ord.status.uppercase() in listOf("PAID", "DISPATCHED", "COMPLETED", "PAID_SOLD")) {
                byOrderNumber[ord.orderNumber] = ord
            }
        }

        // Merge local PAID_SOLD reservations not already represented by a remote order
        val paidReservations = repository.getAllReservations()
            .filter { it.status.uppercase() == "PAID_SOLD" }
        val groupedReservations = paidReservations.groupBy {
            it.payment_reference?.takeIf { ref -> ref.isNotBlank() } ?: it.reservation_id
        }

        for ((ref, grp) in groupedReservations) {
            if (!byOrderNumber.containsKey(ref)) {
                val first = grp.first()
                val subtotal = grp.sumOf { it.agreed_price }
                val shipping = grp.maxOfOrNull { it.postage_amount } ?: 0.0
                val ordId = "ord_local_${first.reservation_id}"
                val dateStr = (first.completed_at ?: first.reserved_at).take(10)
                byOrderNumber[ref] = StorefrontOrderDto(
                    id = ordId,
                    orderNumber = ref,
                    customerId = "cust_local_${first.reservation_id}",
                    customerEmail = first.buyer_email ?: "",
                    customerName = first.buyer_name,
                    status = "PAID",
                    paymentMethod = first.payment_method,
                    paymentReference = ref,
                    subtotalAmount = subtotal,
                    shippingOptionId = "standard",
                    shippingLabel = "Postal Delivery",
                    shippingAmount = shipping,
                    taxAmount = 0.0,
                    taxLabel = null,
                    totalAmount = subtotal + shipping,
                    currency = first.currency,
                    createdAt = dateStr,
                    updatedAt = dateStr,
                    items = grp.mapIndexed { idx, res ->
                        StorefrontOrderItemDto(
                            id = "${ordId}_item_$idx",
                            orderId = ordId,
                            inventoryItemId = res.inventory_item_id,
                            sku = res.sku,
                            title = res.item_title,
                            price = res.agreed_price,
                            currency = res.currency,
                        )
                    },
                )
            }
        }

        // Also include SOLD listings from storefront_listing (e.g. eBay / Colnect direct sales) not already in orders
        val coveredItemIds = byOrderNumber.values.flatMap { ord -> ord.items.map { it.inventoryItemId } }.toSet()
        val soldListings = repository.getListingsByStatus("SOLD")
        for (lst in soldListings) {
            if (lst.inventory_item_id !in coveredItemIds) {
                val ordNum = lst.external_listing_id?.takeIf { it.isNotBlank() } ?: "SALE-${lst.sku}"
                if (!byOrderNumber.containsKey(ordNum)) {
                    val price = lst.asking_price ?: 0.0
                    val dateStr = (lst.last_synced_at ?: lst.updated_at).take(10)
                    val ordId = "ord_listing_${lst.inventory_item_id}"
                    byOrderNumber[ordNum] = StorefrontOrderDto(
                        id = ordId,
                        orderNumber = ordNum,
                        customerId = "cust_channel_${lst.target_channel.lowercase()}",
                        customerEmail = "",
                        customerName = "${lst.target_channel.uppercase()} Buyer",
                        status = "PAID",
                        paymentMethod = lst.target_channel.uppercase(),
                        paymentReference = ordNum,
                        subtotalAmount = price,
                        shippingOptionId = "channel",
                        shippingLabel = "${lst.target_channel} Shipping",
                        shippingAmount = 0.0,
                        taxAmount = 0.0,
                        taxLabel = null,
                        totalAmount = price,
                        currency = lst.currency,
                        createdAt = dateStr,
                        updatedAt = dateStr,
                        items = listOf(
                            StorefrontOrderItemDto(
                                id = "${ordId}_item_0",
                                orderId = ordId,
                                inventoryItemId = lst.inventory_item_id,
                                sku = lst.sku,
                                title = lst.listing_title_override ?: lst.sku,
                                price = price,
                                currency = lst.currency,
                            ),
                        ),
                    )
                }
            }
        }

        // Optional local OCF archive orders when running against production/non-mock URL
        val isLocalTestMock = baseUrl.contains("127.0.0.1") || baseUrl.contains("localhost")
        if (!isLocalTestMock && baseUrl.isNotBlank()) {
            val archivePath = repository.getSetting("ocf_import_path")?.takeIf { it.isNotBlank() }
                ?: repository.getSetting("drupal_archive_orders_path")?.takeIf { it.isNotBlank() }
            val archiveFile = archivePath?.let { File(it) }
            if (archiveFile != null && archiveFile.exists() && archiveFile.isFile) {
                try {
                    val archive = OcfArchiveParser.parse(archiveFile.readText())
                    for (ord in archive.orders) {
                        val normStatus = ord.status.trim().uppercase()
                        if (normStatus.isNotEmpty() && normStatus !in listOf("PAID", "DISPATCHED", "COMPLETED", "PAID_SOLD")) {
                            continue
                        }
                        val rawOrderId = ord.orderId?.contentOrNull?.takeIf { it.isNotBlank() }
                        val orderNum = ord.orderNumber?.takeIf { it.isNotBlank() }
                            ?: ord.orderReference?.takeIf { it.isNotBlank() }
                            ?: rawOrderId?.let { "LEGACY-$it" }
                            ?: ord.id?.takeIf { it.isNotBlank() }
                            ?: continue
                        if (!byOrderNumber.containsKey(orderNum)) {
                            val ordKey = rawOrderId ?: ord.id ?: orderNum.replace(Regex("[^A-Za-z0-9_-]"), "_")
                            val ordId = ord.id?.takeIf { it.isNotBlank() } ?: "ord_ocf_$ordKey"
                            val custId = ord.customerId?.takeIf { it.isNotBlank() } ?: "cust_ocf_$ordKey"
                            val orderDate = (ord.createdAt?.takeIf { it.isNotBlank() } ?: ord.orderDate)?.take(10).orEmpty()
                            byOrderNumber[orderNum] = StorefrontOrderDto(
                                id = ordId,
                                orderNumber = orderNum,
                                customerId = custId,
                                customerEmail = ord.customerEmail.trim(),
                                customerName = ord.customerName.ifBlank { "Archived Collector" },
                                status = ord.status.ifBlank { "DISPATCHED" },
                                paymentMethod = ord.paymentMethod.ifBlank { "ARCHIVE" },
                                subtotalAmount = ord.subtotalAmount ?: ord.totalAmount,
                                shippingOptionId = ord.shippingOptionId ?: "standard",
                                shippingLabel = ord.shippingLabel ?: "Archived Delivery",
                                shippingAmount = ord.shippingAmount,
                                taxAmount = ord.taxAmount,
                                taxLabel = ord.taxLabel,
                                totalAmount = ord.totalAmount,
                                currency = ord.currency.ifBlank { "GBP" },
                                createdAt = orderDate,
                                updatedAt = ord.updatedAt?.take(10) ?: orderDate,
                                items = ord.items.mapIndexed { idx, item ->
                                    StorefrontOrderItemDto(
                                        id = item.id?.takeIf { it.isNotBlank() } ?: "${ordId}_item_$idx",
                                        orderId = ordId,
                                        inventoryItemId = item.inventoryItemId
                                            ?: item.referenceItemId
                                            ?: "ocf_${item.drupalNid?.contentOrNull ?: idx}",
                                        listingId = item.listingId,
                                        sku = item.sku,
                                        title = item.title,
                                        price = item.resolvedPrice(),
                                        currency = item.currency.ifBlank { ord.currency.ifBlank { "GBP" } },
                                    )
                                },
                            )
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        return byOrderNumber.values.sortedByDescending { it.createdAt }
    }

    private suspend fun buildEnrichedLineItems(orders: List<StorefrontOrderDto>): List<SalesReportLineItem> {
        val result = mutableListOf<SalesReportLineItem>()
        for (ord in orders) {
            val items = ord.items
            if (items.isEmpty()) continue
            val itemCount = items.size

            for ((idx, item) in items.withIndex()) {
                val whItem = try {
                    warehouseGateway.getItemById(item.inventoryItemId)
                } catch (_: Exception) {
                    null
                }
                val localListing = try {
                    repository.getListing(item.inventoryItemId)
                } catch (_: Exception) {
                    null
                }

                val resolvedChannel = when {
                    localListing != null -> localListing.target_channel.uppercase()
                    ord.paymentMethod.uppercase() in listOf("EBAY", "COLNECT") -> ord.paymentMethod.uppercase()
                    ord.paymentMethod.uppercase() in listOf("CHEQUE", "POSTAL_ORDER", "BACS", "CASH") -> "OFFLINE"
                    else -> "DIRECT"
                }

                val categoryName = whItem?.categoryName?.takeIf { it.isNotBlank() } ?: "Coins"
                val countryName = whItem?.countryName?.takeIf { it.isNotBlank() } ?: "Various"
                val sku = item.sku?.takeIf { it.isNotBlank() }
                    ?: localListing?.sku?.takeIf { it.isNotBlank() }
                    ?: whItem?.sku?.takeIf { it.isNotBlank() }
                    ?: "SKU-PENDING"
                val title = whItem?.title?.takeIf { it.isNotBlank() && it != "Untitled Item" }
                    ?: item.title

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
                        inventoryItemId = item.inventoryItemId,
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

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0

    fun selectCurrency(currency: String) {
        val norm = currency.trim().uppercase().takeIf { it.isNotEmpty() }
        _uiState.update { recomputeDerivedState(it.copy(selectedCurrency = norm)) }
    }

    private fun recomputeDerivedState(state: ReportsUiState): ReportsUiState {
        val today = referenceDateProvider()
        val filtered = state.allLineItems.filter { item ->
            val matchesDate = matchesDatePreset(item.date, state.datePreset, today)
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
        val currencyFiltered = filtered.filter {
            it.currency.trim().uppercase().ifEmpty { "GBP" } == activeCurrency
        }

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
                CategoryBreakdownRow(
                    categoryName = cat,
                    itemCount = rows.size,
                    netSales = round2(rows.sumOf { it.salePrice }),
                    cogs = round2(rows.sumOf { it.effectiveCost }),
                    grossProfit = round2(rows.sumOf { it.grossProfit }),
                )
            }
            .sortedByDescending { it.netSales }

        return state.copy(
            filteredLineItems = currencyFiltered,
            summary = summary,
            channelBreakdown = channelBreakdown,
            categoryBreakdown = categoryBreakdown,
            availableCurrencies = currencies,
            selectedCurrency = activeCurrency,
        )
    }

    private fun matchesDatePreset(
        dateStr: String,
        preset: ReportDatePreset,
        today: LocalDate,
    ): Boolean {
        if (preset == ReportDatePreset.ALL_TIME) return true
        val itemDate = try {
            LocalDate.parse(dateStr.take(10))
        } catch (_: Exception) {
            return true
        }
        return when (preset) {
            ReportDatePreset.LAST_30_DAYS -> !itemDate.isBefore(today.minusDays(30))
            ReportDatePreset.LAST_90_DAYS -> !itemDate.isBefore(today.minusDays(90))
            ReportDatePreset.THIS_YEAR -> itemDate.year == today.year
            ReportDatePreset.LAST_YEAR -> itemDate.year == today.year - 1
            ReportDatePreset.ALL_TIME -> true
        }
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
            ReportColumn.SALE_PRICE -> "$sym%.2f".format(item.salePrice)
            ReportColumn.PURCHASE_COST -> if (item.purchaseCost != null) "$sym%.2f".format(item.purchaseCost) else "—"
            ReportColumn.GROSS_PROFIT -> {
                val p = item.grossProfit
                if (p >= 0.0) "$sym%.2f".format(p) else "-$sym%.2f".format(abs(p))
            }
            ReportColumn.MARGIN_PERCENT -> "%.1f%%".format(item.marginPercent)
            ReportColumn.POSTAGE -> "$sym%.2f".format(item.allocatedPostage)
            ReportColumn.TAX_AMOUNT -> "$sym%.2f".format(item.allocatedTax)
            ReportColumn.MARGIN_VAT -> "$sym%.2f".format(item.marginSchemeVat)
            ReportColumn.TOTAL_AMOUNT -> "$sym%.2f".format(item.totalCollected)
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
            ReportColumn.SALE_PRICE -> "%.2f".format(item.salePrice)
            ReportColumn.PURCHASE_COST -> if (item.purchaseCost != null) "%.2f".format(item.purchaseCost) else "0.00"
            ReportColumn.GROSS_PROFIT -> "%.2f".format(item.grossProfit)
            ReportColumn.MARGIN_PERCENT -> "%.1f".format(item.marginPercent)
            ReportColumn.POSTAGE -> "%.2f".format(item.allocatedPostage)
            ReportColumn.TAX_AMOUNT -> "%.2f".format(item.allocatedTax)
            ReportColumn.MARGIN_VAT -> "%.2f".format(item.marginSchemeVat)
            ReportColumn.TOTAL_AMOUNT -> "%.2f".format(item.totalCollected)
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

    fun exportCsvToFile(targetPath: String? = null) {
        scope.launch {
            try {
                val csv = generateCsvContent()
                val file = if (!targetPath.isNullOrBlank()) {
                    File(targetPath)
                } else {
                    val userHome = System.getProperty("user.home") ?: "."
                    val dir = File(userHome, "Documents/Omnix/Reports")
                    dir.mkdirs()
                    val tplSlug = _uiState.value.selectedTemplate.name.lowercase()
                    val dateSlug = referenceDateProvider().toString()
                    File(dir, "omnix_sales_report_${tplSlug}_$dateSlug.csv")
                }
                file.parentFile?.mkdirs()
                file.writeText(csv)

                _uiState.update {
                    it.copy(
                        lastExportPath = file.absolutePath,
                        feedbackMessage = "Exported ${_uiState.value.filteredLineItems.size} rows to ${file.absolutePath}",
                        isError = false,
                    )
                }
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

    fun generatePrintableReportHtml(): String {
        val state = _uiState.value
        val sym = state.currencySymbol
        val cols = state.visibleColumns
        val sum = state.summary
        val storeName = repository.getSetting("packing_slip_header")?.takeIf { it.isNotBlank() }
            ?: repository.getSetting("storefront_name") ?: "Omnix BackOffice"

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
                <div class="kpi-val">$safeSym${"%.2f".format(sum.totalTax)}</div>
            </div>
            """.trimIndent()
        } else ""

        val marginVatKpiHtml = if (state.isMarginVatVisible) {
            """
            <div class="kpi">
                <div class="kpi-label">Margin Scheme VAT (1/6)</div>
                <div class="kpi-val">$safeSym${"%.2f".format(sum.totalMarginSchemeVat)}</div>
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
                        <div class="kpi-val">$safeSym${"%.2f".format(sum.totalNetSales)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Purchase Cost (COGS)</div>
                        <div class="kpi-val">$safeSym${"%.2f".format(sum.totalCogs)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Gross Profit (${"%.1f".format(sum.grossMarginPercent)}%)</div>
                        <div class="kpi-val">$safeSym${"%.2f".format(sum.totalGrossProfit)}</div>
                    </div>
                    <div class="kpi">
                        <div class="kpi-label">Postage Collected</div>
                        <div class="kpi-val">$safeSym${"%.2f".format(sum.totalPostage)}</div>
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
            val html = generatePrintableReportHtml()
            val ok = documentPrinter?.printOrderSlipHtml(html) ?: false
            _uiState.update {
                it.copy(
                    feedbackMessage = if (ok) "Opened printable sales report in browser/viewer." else "Printable report generated.",
                    isError = false,
                )
            }
        }
    }
}
