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

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.edranor.omnix.backoffice.database.BackofficeDatabase
import org.edranor.omnix.backoffice.storefront.data.BackofficeRepository
import org.edranor.omnix.backoffice.storefront.data.saveListing
import org.edranor.omnix.backoffice.storefront.data.saveReservation
import org.edranor.omnix.backoffice.storefront.data.StorefrontApiClient
import org.edranor.omnix.backoffice.warehouse.WarehouseGateway
import org.edranor.omnix.backoffice.warehouse.WarehouseItemSummary
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReportsViewModelTest {

    private lateinit var repository: BackofficeRepository
    private lateinit var fakeWarehouse: FakeReportWarehouseGateway
    private lateinit var apiClient: StorefrontApiClient

    private class FakeReportWarehouseGateway(
        private val items: Map<String, WarehouseItemSummary>,
    ) : WarehouseGateway {
        var getItemByIdCalls: Int = 0
        var getItemsByIdsCalls: Int = 0

        override suspend fun isAvailable(): Boolean = true
        override suspend fun getItemsForSale(): List<WarehouseItemSummary> = items.values.toList()
        override suspend fun getItemById(inventoryItemId: String): WarehouseItemSummary? {
            getItemByIdCalls++
            return items[inventoryItemId]
        }
        override suspend fun getItemsByIds(inventoryItemIds: Collection<String>): Map<String, WarehouseItemSummary> {
            getItemsByIdsCalls++
            return inventoryItemIds.mapNotNull { id -> items[id]?.let { id to it } }.toMap()
        }
        override suspend fun getImagesForItem(inventoryItemId: String): List<org.edranor.omnix.backoffice.warehouse.WarehouseImageInfo> = emptyList()
        override suspend fun getImageBytes(hash: String): ByteArray? = null
        override suspend fun markItemSold(
            inventoryItemId: String,
            soldPrice: Double?,
            soldDate: String,
            soldTo: String?,
        ): Boolean = true
        override suspend fun markItemReserved(inventoryItemId: String): Boolean = true
        override suspend fun markItemActive(inventoryItemId: String): Boolean = true
        override suspend fun addProvenanceNote(inventoryItemId: String, note: String, title: String?): Boolean = true
        override suspend fun updateStorefrontTracking(
            inventoryItemId: String,
            storefrontListingId: String?,
            sku: String?,
            status: String,
            askingPrice: Double?,
            showcaseUrl: String?,
            lastErrorMessage: String?,
        ): Boolean = true
    }

    @Before
    fun setUp() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        BackofficeDatabase.Schema.create(driver)
        val db = BackofficeDatabase(driver)
        repository = BackofficeRepository(db)

        // Seed 2 sold items in warehouse + backoffice repository
        val item1 = WarehouseItemSummary(
            inventoryItemId = "inv_1",
            sku = "COIN-001",
            title = "1887 Victoria Crown",
            categoryName = "Coins",
            countryName = "United Kingdom",
            status = "SOLD",
            storefrontStatus = "SOLD",
            targetChannel = "DIRECT",
            purchasePrice = 80.00,
            askingPrice = 120.00,
            soldPrice = 120.00,
            soldDate = "2026-11-05",
            soldTo = "Arthur Pendelton",
        )
        val item2 = WarehouseItemSummary(
            inventoryItemId = "inv_2",
            sku = "NOTE-002",
            title = "1928 White Five Pounds",
            categoryName = "Banknotes",
            countryName = "United Kingdom",
            status = "SOLD",
            storefrontStatus = "SOLD",
            targetChannel = "DIRECT",
            purchasePrice = 200.00,
            askingPrice = 310.00,
            soldPrice = 300.00,
            soldDate = "2026-11-08",
            soldTo = "Eleanor Vance",
        )
        fakeWarehouse = FakeReportWarehouseGateway(
            mapOf(
                "inv_1" to item1,
                "inv_2" to item2,
            ),
        )

        repository.saveListing(
            inventoryItemId = "inv_1",
            storefrontListingId = "sf_1",
            sku = "COIN-001",
            targetChannel = "DIRECT",
            listingStatus = "SOLD",
            askingPrice = 120.00,
            currency = "GBP",
            payloadJson = "{}",
        )
        repository.saveReservation(
            reservationId = "ORD-1001",
            inventoryItemId = "inv_1",
            storefrontListingId = "sf_1",
            sku = "COIN-001",
            itemTitle = "1887 Victoria Crown",
            buyerName = "Arthur Pendelton",
            buyerEmail = "arthur@example.co.uk",
            buyerPostalAddress = "10 High St, London",
            paymentMethod = "BACS",
            agreedPrice = 120.00,
            postageAmount = 6.50,
            currency = "GBP",
            paymentReference = "ORD-1001",
            status = "PAID_SOLD",
            reservedAt = "2026-11-05T10:15:00Z",
            holdExpiresAt = "2026-11-19",
            completedAt = "2026-11-05T10:15:00Z",
        )

        repository.saveListing(
            inventoryItemId = "inv_2",
            storefrontListingId = "sf_2",
            sku = "NOTE-002",
            targetChannel = "COLNECT",
            listingStatus = "SOLD",
            askingPrice = 310.00,
            currency = "GBP",
            payloadJson = "{}",
        )
        repository.saveReservation(
            reservationId = "ORD-2002",
            inventoryItemId = "inv_2",
            storefrontListingId = "sf_2",
            sku = "NOTE-002",
            itemTitle = "1928 White Five Pounds",
            buyerName = "Eleanor Vance",
            buyerEmail = "eleanor@example.co.uk",
            buyerPostalAddress = "22 Abbey Rd, Bath",
            paymentMethod = "PAYPAL_INVOICE",
            agreedPrice = 300.00,
            postageAmount = 8.50,
            currency = "GBP",
            paymentReference = "ORD-2002",
            status = "PAID_SOLD",
            reservedAt = "2026-11-08T14:30:00Z",
            holdExpiresAt = "2026-11-22",
            completedAt = "2026-11-08T14:30:00Z",
        )

        apiClient = StorefrontApiClient()
    }

    @Test
    fun testDefaultCollectorSalesReportOmitsTaxAndCalculatesProfitAccurately() = runTest {
        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        val state = vm.uiState.value
        assertEquals(ReportTemplateId.COLLECTOR_SALES_PROFIT, state.selectedTemplate)

        // Default template MUST omit TAX_AMOUNT and MARGIN_VAT
        assertFalse(state.visibleColumns.contains(ReportColumn.TAX_AMOUNT))
        assertFalse(state.visibleColumns.contains(ReportColumn.MARGIN_VAT))

        // KPI verification:
        // Item 1: sold 120, cost 80 -> profit 40, postage 6.50
        // Item 2: sold 300, cost 200 -> profit 100, postage 8.50
        // Total Net Sales = 420.00, Total COGS = 280.00, Gross Profit = 140.00, Postage = 15.00
        assertEquals(2, state.summary.itemsSoldCount)
        assertEquals(420.00, state.summary.totalNetSales, 0.001)
        assertEquals(280.00, state.summary.totalCogs, 0.001)
        assertEquals(140.00, state.summary.totalGrossProfit, 0.001)
        assertEquals(15.00, state.summary.totalPostage, 0.001)

        // CSV output verification: default CSV must NOT include Tax / VAT or Margin VAT headers
        val csv = vm.generateCsvContent()
        val headerLine = csv.lineSequence().first()
        assertFalse(headerLine.contains("Tax / VAT"), "Default CSV must omit Tax / VAT column")
        assertFalse(headerLine.contains("Margin VAT"), "Default CSV must omit Margin VAT column")
        assertTrue(headerLine.contains("Cost Price"))
        assertTrue(headerLine.contains("Gross Profit"))
        assertTrue(csv.contains("1887 Victoria Crown"))
        assertTrue(csv.contains("1928 White Five Pounds"))

        // Printable HTML verification: default HTML must omit Tax / VAT and Margin VAT columns
        val html = vm.generatePrintableReportHtml()
        assertFalse(html.contains("Tax / VAT"), "Default printable report must omit Tax / VAT column")
        assertFalse(html.contains("Margin VAT"), "Default printable report must omit Margin VAT column")
        assertTrue(html.contains("Collector Sales & Profit (No VAT)"))
    }

    @Test
    fun testMarginSchemeAndTaxColumnOptIn() = runTest {
        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        // Switch to Margin Scheme VAT preset
        vm.selectTemplate(ReportTemplateId.MARGIN_SCHEME_VAT)
        val marginState = vm.uiState.value
        assertTrue(marginState.visibleColumns.contains(ReportColumn.MARGIN_VAT))
        assertFalse(marginState.visibleColumns.contains(ReportColumn.TAX_AMOUNT))

        // Total profit is 140.00 -> UK 1/6th margin VAT = 23.333...
        assertEquals(140.00 / 6.0, marginState.summary.totalMarginSchemeVat, 0.01)

        val marginCsv = vm.generateCsvContent()
        assertTrue(marginCsv.lineSequence().first().contains("Margin VAT (1/6)"))

        // Toggle explicit Tax / VAT column on
        vm.toggleColumn(ReportColumn.TAX_AMOUNT)
        assertTrue(vm.uiState.value.visibleColumns.contains(ReportColumn.TAX_AMOUNT))
        val taxHtml = vm.generatePrintableReportHtml()
        assertTrue(taxHtml.contains("Tax / VAT"))
    }

    @Test
    fun testOfflineOrderReportingUsesMirroredStorefrontOrdersWithTax() = runTest {
        // Disconnect Storefront URL/token so ReportsViewModel must rely purely on backoffice.db mirror
        repository.setSetting("storefront_url", "")
        repository.setSetting("storefront_token", "")
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_mirrored_1",
                    orderNumber = "ORD-OFFLINE-77",
                    customerId = "cust_77",
                    customerEmail = "offline@example.com",
                    customerName = "Offline Collector",
                    status = "DISPATCHED",
                    paymentMethod = "PAYPAL_INVOICE",
                    subtotalAmount = 120.00,
                    shippingOptionId = "uk_signed",
                    shippingLabel = "Royal Mail Signed For",
                    shippingAmount = 6.50,
                    taxAmount = 24.00,
                    taxLabel = "UK VAT (20%)",
                    totalAmount = 150.50,
                    currency = "GBP",
                    createdAt = "2026-11-10T10:00:00Z",
                    updatedAt = "2026-11-10T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_m_1",
                            orderId = "ord_mirrored_1",
                            inventoryItemId = "inv_1",
                            sku = "COIN-001",
                            title = "1887 Victoria Crown",
                            price = 120.00,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Unconfined),
        )
        vm.toggleColumn(ReportColumn.TAX_AMOUNT)

        val state = vm.uiState.value
        val mirroredRow = kotlin.test.assertNotNull(
            state.filteredLineItems.firstOrNull { it.orderNumber == "ORD-OFFLINE-77" },
            "Offline mirrored order should appear in reports without Storefront network",
        )
        assertEquals(24.00, mirroredRow.allocatedTax, 0.001)
        assertEquals("UK VAT (20%)", mirroredRow.taxLabel)
    }

    @Test
    fun testPhase2MarginVatNullCostCurrencyIsolationCsvAndHtmlEscaping() {
        val nullCostRow = SalesReportLineItem(
            orderId = "ord_null_1",
            orderNumber = "=CMD|'/C calc'!A0",
            date = "2026-11-17",
            customerName = "=SUM(A1:A2)",
            customerEmail = "null@example.com",
            channel = "DIRECT",
            paymentMethod = "PAYPAL_INVOICE",
            status = "PAID",
            inventoryItemId = "inv_null_1",
            sku = "SKU-NULL-1",
            itemTitle = "<script>alert(1)</script> Coin",
            salePrice = 100.0,
            purchaseCost = null,
            currency = "GBP",
        )
        assertEquals(0.0, nullCostRow.marginSchemeVat, 0.001)

        repository.clearAllStorefrontRecords()
        repository.setSetting("storefront_url", "")
        repository.setSetting("storefront_token", "")
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_gbp_1",
                    orderNumber = "=CMD|'/C calc'!A0",
                    customerId = "cust_gbp_1",
                    customerEmail = "gbp@example.com",
                    customerName = "=SUM(A1:A2)",
                    status = "PAID",
                    paymentMethod = "PAYPAL_INVOICE",
                    subtotalAmount = 100.00,
                    shippingOptionId = "uk_1st",
                    shippingLabel = "Royal Mail 1st Class",
                    shippingAmount = 0.0,
                    totalAmount = 100.00,
                    currency = "GBP",
                    createdAt = "2026-11-17T12:00:00Z",
                    updatedAt = "2026-11-17T12:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_gbp_1",
                            orderId = "ord_gbp_1",
                            inventoryItemId = "inv_gbp_1",
                            sku = "SKU-GBP-1",
                            title = "<script>alert(1)</script> Sovereign",
                            price = 100.00,
                            currency = "GBP",
                        ),
                    ),
                ),
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_eur_1",
                    orderNumber = "ORD-EUR-1",
                    customerId = "cust_eur_1",
                    customerEmail = "eur@example.com",
                    customerName = "Pierre",
                    status = "PAID",
                    paymentMethod = "PAYPAL_INVOICE",
                    subtotalAmount = 250.00,
                    shippingOptionId = "europe",
                    shippingLabel = "Royal Mail Europe",
                    shippingAmount = 0.0,
                    totalAmount = 250.00,
                    currency = "EUR",
                    createdAt = "2026-11-17T11:00:00Z",
                    updatedAt = "2026-11-17T11:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_eur_1",
                            orderId = "ord_eur_1",
                            inventoryItemId = "inv_eur_1",
                            sku = "SKU-EUR-1",
                            title = "20 Francs",
                            price = 250.00,
                            currency = "EUR",
                        ),
                    ),
                ),
            ),
        )

        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Unconfined),
        )

        // Default currency isolates GBP from EUR instead of summing £100 + €250 = 350
        val initialState = vm.uiState.value
        assertEquals(listOf("GBP", "EUR"), initialState.availableCurrencies)
        assertEquals("GBP", initialState.summary.currency)
        assertEquals(100.00, initialState.summary.totalNetSales, 0.001)

        // Formula injection neutralization in CSV & HTML escaping in report
        val csv = vm.generateCsvContent()
        assertTrue(csv.contains("'=CMD|'/C calc'!A0"))
        assertTrue(csv.contains("'=SUM(A1:A2)"))
        val html = vm.generatePrintableReportHtml()
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))

        // Switching to EUR shows only EUR totals
        vm.selectCurrency("EUR")
        val eurState = vm.uiState.value
        assertEquals("EUR", eurState.summary.currency)
        assertEquals(250.00, eurState.summary.totalNetSales, 0.001)
        assertEquals(1, eurState.filteredLineItems.size)
    }

    @Test
    fun testChannelClassificationUsesOnlyDirectAndOffline() = runTest {
        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        val state = vm.uiState.value
        val channels = state.allLineItems.map { it.channel }.toSet()
        assertEquals(setOf("DIRECT", "OFFLINE"), channels)

        vm.selectChannelFilter("DIRECT")
        assertEquals(1, vm.uiState.value.filteredLineItems.size)
        assertEquals("ORD-2002", vm.uiState.value.filteredLineItems.single().orderNumber)

        vm.selectChannelFilter("OFFLINE")
        assertEquals(1, vm.uiState.value.filteredLineItems.size)
        assertEquals("ORD-1001", vm.uiState.value.filteredLineItems.single().orderNumber)
    }

    @Test
    fun testReportEnrichmentUsesBatchWarehouseLookupInsteadOfNPlusOne() = runTest {
        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )

        assertEquals(2, vm.uiState.value.allLineItems.size)
        assertEquals(0, fakeWarehouse.getItemByIdCalls, "ReportsViewModel must not issue N+1 getItemById calls")
        assertEquals(1, fakeWarehouse.getItemsByIdsCalls, "ReportsViewModel should batch-fetch warehouse items once")
    }

    @Test
    fun testSortingUkTaxYearCustomDateRangeAndMissingCostCount() = runTest {
        repository.clearAllStorefrontRecords()
        repository.setSetting("storefront_url", "")
        repository.setSetting("storefront_token", "")
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_ty_prev",
                    orderNumber = "ORD-TY-PREV",
                    customerId = "cust_1",
                    customerEmail = "a@example.com",
                    customerName = "Alice",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 50.0,
                    shippingOptionId = "std",
                    shippingLabel = "Tracked",
                    shippingAmount = 0.0,
                    totalAmount = 50.0,
                    currency = "GBP",
                    createdAt = "2026-04-05T12:00:00Z", // Last day of 2025/26 UK tax year
                    updatedAt = "2026-04-05T12:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_prev",
                            orderId = "ord_ty_prev",
                            inventoryItemId = "inv_missing_cost",
                            sku = "COIN-B",
                            title = "Item Without Cost",
                            price = 50.0,
                            currency = "GBP",
                        ),
                    ),
                ),
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_ty_curr",
                    orderNumber = "ORD-TY-CURR",
                    customerId = "cust_2",
                    customerEmail = "b@example.com",
                    customerName = "Bob",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 200.0,
                    shippingOptionId = "std",
                    shippingLabel = "Tracked",
                    shippingAmount = 0.0,
                    totalAmount = 200.0,
                    currency = "GBP",
                    createdAt = "2026-04-06T09:00:00Z", // First day of 2026/27 UK tax year
                    updatedAt = "2026-04-06T09:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_curr",
                            orderId = "ord_ty_curr",
                            inventoryItemId = "inv_1",
                            sku = "COIN-A",
                            title = "Item With Cost",
                            price = 200.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            referenceDateProvider = { "2026-11-24" },
        )

        // 1. Missing cost count accurately flags inv_missing_cost (purchaseCost == null)
        assertEquals(2, vm.uiState.value.filteredLineItems.size)
        assertEquals(1, vm.uiState.value.summary.missingCostCount)

        // 2. Column sorting: sort by SALE_PRICE (defaults to DESC, then toggles to ASC)
        vm.toggleSort(ReportColumn.SALE_PRICE)
        assertEquals(SortDirection.DESC, vm.uiState.value.sortDirection)
        assertEquals("ORD-TY-CURR", vm.uiState.value.filteredLineItems.first().orderNumber)
        vm.toggleSort(ReportColumn.SALE_PRICE)
        assertEquals(SortDirection.ASC, vm.uiState.value.sortDirection)
        assertEquals("ORD-TY-PREV", vm.uiState.value.filteredLineItems.first().orderNumber)

        // 3. Column sorting: text column SKU defaults to ASC
        vm.toggleSort(ReportColumn.SKU)
        assertEquals(SortDirection.ASC, vm.uiState.value.sortDirection)
        assertEquals("COIN-A", vm.uiState.value.filteredLineItems.first().sku)

        // 4. UK Tax Year boundary (6 Apr 2026 -> current; 5 Apr 2026 -> previous)
        vm.selectDatePreset(ReportDatePreset.UK_TAX_YEAR_CURRENT)
        assertEquals(listOf("ORD-TY-CURR"), vm.uiState.value.filteredLineItems.map { it.orderNumber })
        assertEquals(0, vm.uiState.value.summary.missingCostCount)

        vm.selectDatePreset(ReportDatePreset.UK_TAX_YEAR_PREVIOUS)
        assertEquals(listOf("ORD-TY-PREV"), vm.uiState.value.filteredLineItems.map { it.orderNumber })
        assertEquals(1, vm.uiState.value.summary.missingCostCount)

        // 5. Custom ISO date range filtering
        vm.updateCustomDateRange("2026-04-01", "2026-04-05")
        assertEquals(ReportDatePreset.CUSTOM, vm.uiState.value.datePreset)
        assertEquals(listOf("ORD-TY-PREV"), vm.uiState.value.filteredLineItems.map { it.orderNumber })
        assertTrue(vm.uiState.value.hasActiveFilters)

        // 6. Reset filters restores all rows and clears active filter flags
        vm.updateSearchQuery("nonexistent")
        assertEquals(0, vm.uiState.value.filteredLineItems.size)
        vm.resetFilters()
        assertFalse(vm.uiState.value.hasActiveFilters)
        assertEquals(ReportDatePreset.ALL_TIME, vm.uiState.value.datePreset)
        assertEquals("", vm.uiState.value.customStartDate)
        assertEquals("", vm.uiState.value.customEndDate)
        assertEquals("ALL", vm.uiState.value.channelFilter)
        assertEquals("", vm.uiState.value.searchQuery)
        assertEquals(2, vm.uiState.value.filteredLineItems.size)

        // 7. Suggested CSV filename reflects template and reference date
        assertEquals("omnix_sales_report_collector_sales_profit_2026-11-24.csv", vm.suggestedCsvFileName())

        // 8. Customized columns flag tracks divergence from active template preset
        assertFalse(vm.uiState.value.hasCustomizedColumns)
        vm.toggleColumn(ReportColumn.TAX_AMOUNT)
        assertTrue(vm.uiState.value.hasCustomizedColumns)
        vm.selectTemplate(ReportTemplateId.COLLECTOR_SALES_PROFIT)
        assertFalse(vm.uiState.value.hasCustomizedColumns)

        // 9. Collection Performance template & Country / Value Band / Monthly breakdowns
        vm.selectTemplate(ReportTemplateId.COLLECTION_PERFORMANCE)
        assertEquals(9, vm.uiState.value.visibleColumns.size)
        assertTrue(ReportColumn.COUNTRY in vm.uiState.value.visibleColumns)
        assertFalse(ReportColumn.ORDER_NUMBER in vm.uiState.value.visibleColumns)

        val countries = vm.uiState.value.countryBreakdown
        assertTrue(countries.isNotEmpty())
        assertEquals(2, countries.sumOf { it.itemCount })

        val valueBands = vm.uiState.value.valueBandBreakdown
        assertEquals(listOf("25_TO_99", "100_TO_249"), valueBands.map { it.bandId })
        assertEquals("£25–£99", valueBands[0].formatLabel("£"))
        assertEquals("£100–£249", valueBands[1].formatLabel("£"))
        assertEquals(50.0, valueBands[0].itemSharePercent, 0.1)
        assertEquals(80.0, valueBands[1].revenueSharePercent, 0.1)

        val months = vm.uiState.value.monthlyBreakdown
        assertEquals(listOf("2026-04"), months.map { it.monthKey })
        assertEquals(2, months.single().itemCount)
        assertEquals(250.0, months.single().netSales, 0.01)
    }

    @Test
    fun testCountryResolvesFromListingPayloadBySkuWhenWarehouseItemMissing() = runTest {
        repository.clearAllStorefrontRecords()
        repository.setSetting("storefront_url", "")
        repository.setSetting("storefront_token", "")
        repository.saveListing(
            org.edranor.omnix.backoffice.storefront.data.SaveListingParams(
                inventoryItemId = "db_coins::legacy_99",
                storefrontListingId = "lst_99",
                sku = "COIN-999",
                listingStatus = "SOLD",
                askingPrice = 85.0,
                payloadJson = """{"inventoryItemId":"db_coins::legacy_99","targetChannel":"DIRECT","pricing":{"askingPrice":85.0,"currency":"GBP"},"item":{"title":"1911 Sovereign","categoryCode":"COINS","countryName":"Great Britain","sku":"COIN-999"}}""",
            ),
        )
        repository.upsertStorefrontOrders(
            listOf(
                org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderDto(
                    id = "ord_sku_fallback",
                    orderNumber = "ORD-SKU-999",
                    customerId = "cust_99",
                    customerEmail = "collector@example.com",
                    customerName = "Collector",
                    status = "PAID",
                    paymentMethod = "STRIPE",
                    subtotalAmount = 85.0,
                    shippingOptionId = "std",
                    shippingLabel = "Tracked",
                    shippingAmount = 0.0,
                    totalAmount = 85.0,
                    currency = "GBP",
                    createdAt = "2026-11-20T10:00:00Z",
                    updatedAt = "2026-11-20T10:00:00Z",
                    items = listOf(
                        org.edranor.omnix.backoffice.storefront.domain.StorefrontOrderItemDto(
                            id = "oi_99",
                            orderId = "ord_sku_fallback",
                            inventoryItemId = "", // Blank ID as seen on archived/legacy orders
                            sku = "COIN-999",
                            title = "1911 Sovereign",
                            price = 85.0,
                            currency = "GBP",
                        ),
                    ),
                ),
            ),
        )

        val vm = ReportsViewModel(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        )
        val row = vm.uiState.value.filteredLineItems.single()
        assertEquals("Great Britain", row.countryName)
        assertEquals("Coins", row.categoryName)
        assertEquals("Great Britain", vm.uiState.value.countryBreakdown.single().countryName)
    }

    @Test
    fun testCountryResolvesFromArchivedTitleEvenWithoutWarehouseOrListing() {
        assertEquals(
            "Armenia",
            ReportCountryResolver.resolve(
                whCountry = null,
                whDetails = null,
                payloadCountry = null,
                payloadAttributes = null,
                payloadCountryCode = null,
                title = "ARMENIA TEN DRAM 1994 FINE PLUS",
                knownWarehouseCountries = emptyList(),
            ),
        )
        assertEquals(
            "Great Britain",
            ReportCountryResolver.resolve(null, null, null, null, null, "1902 UK Victoria Crown", emptyList()),
        )
        assertEquals(
            "United States",
            ReportCountryResolver.resolve(null, null, null, null, null, "USA 1921 Morgan Dollar", emptyList()),
        )
        assertEquals(
            "British India",
            ReportCountryResolver.resolve(null, null, null, null, null, "BRITISH INDIA 1918 ONE RUPEE", emptyList()),
        )
    }

    @Test
    fun testExportCsvToFileUsesBuiltInCsvPluginConfig() = runTest {
        val engine = org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine(
            repository = repository,
            warehouseGateway = fakeWarehouse,
            apiClient = apiClient,
        )
        engine.saveBackofficePluginConfig(
            org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate(
                pluginId = org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_CSV,
                isEnabled = true,
                config = kotlinx.serialization.json.buildJsonObject {
                    put("delimiter", kotlinx.serialization.json.JsonPrimitive(";"))
                    put("includeBom", kotlinx.serialization.json.JsonPrimitive(true))
                },
            ),
        ).getOrThrow()

        val vm = ReportsViewModel(
            engine = engine,
            documentPrinter = null,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            referenceDateProvider = { "2026-11-28" },
        )

        val tempFile = java.io.File.createTempFile("omnix-plugin-csv-export-", ".csv")
        try {
            vm.exportCsvToFile(tempFile.absolutePath)
            val content = tempFile.readText()
            assertTrue(content.startsWith("\uFEFFDate;Order #;"), "Expected BOM + semicolon header, got: ${content.take(40)}")
            assertTrue(content.contains("COIN-001;1887 Victoria Crown;120.00;80.00;40.00"))
            assertFalse(vm.uiState.value.isError)
            assertEquals(tempFile.absolutePath, vm.uiState.value.lastExportPath)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun testExportCsvToFileUsesConfiguredDefaultExportDirWhenTargetPathOmitted() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("omnix-default-export-dir-").toFile()
        try {
            repository.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR,
                tempDir.absolutePath,
            )
            val vm = ReportsViewModel(
                repository = repository,
                warehouseGateway = fakeWarehouse,
                apiClient = apiClient,
                documentPrinter = null,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                referenceDateProvider = { "2026-11-28" },
            )

            vm.exportCsvToFile(targetPath = null)

            val expectedFile = java.io.File(tempDir, "omnix_sales_report_collector_sales_profit_2026-11-28.csv")
            assertTrue(expectedFile.exists(), "Expected export file in configured default export dir: $expectedFile")
            assertEquals(expectedFile.absolutePath, vm.uiState.value.lastExportPath)
            assertFalse(vm.uiState.value.isError)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testExportViaPluginSavesHtmlReportWithConfiguredFooterNote() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("omnix-plugin-html-export-").toFile()
        try {
            val engine = org.edranor.omnix.backoffice.storefront.domain.LocalBackofficeEngine(
                repository = repository,
                warehouseGateway = fakeWarehouse,
                apiClient = apiClient,
            )
            engine.setSetting(
                org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys.DEFAULT_REPORT_EXPORT_DIR,
                tempDir.absolutePath,
            )
            engine.saveBackofficePluginConfig(
                org.edranor.omnix.backoffice.plugins.BackofficePluginConfigUpdate(
                    pluginId = org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_HTML,
                    config = kotlinx.serialization.json.buildJsonObject {
                        put("showKpiCards", kotlinx.serialization.json.JsonPrimitive(true))
                        put("accentColor", kotlinx.serialization.json.JsonPrimitive("#041E49"))
                        put("footerNote", kotlinx.serialization.json.JsonPrimitive("Accountant Copy"))
                    },
                ),
            ).getOrThrow()

            val vm = ReportsViewModel(
                engine = engine,
                documentPrinter = null,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                referenceDateProvider = { "2026-11-28" },
            )
            val htmlPlugin = vm.uiState.value.reportPlugins.first {
                it.id == org.edranor.omnix.backoffice.plugins.BackofficeBuiltInPluginIds.SALES_LEDGER_HTML
            }
            vm.exportViaPlugin(htmlPlugin)

            val expectedFile = java.io.File(tempDir, "omnix_sales_report_collector_sales_profit_2026-11-28.html")
            assertTrue(expectedFile.exists(), "Expected HTML report file at $expectedFile")
            val html = expectedFile.readText()
            assertTrue(html.contains("Accountant Copy"))
            assertTrue(html.contains("1887 Victoria Crown"))
            assertFalse(vm.uiState.value.isError)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
