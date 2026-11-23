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

package org.edranor.omnix.backoffice

import org.edranor.omnix.backoffice.storefront.data.toDomain
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UiHelpersAndBudgetRegressionTest {

    @Test
    fun `CurrencyFormatter formats decimals, currencies, compact amounts, and percentages safely`() {
        assertEquals("£", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("GBP"))
        assertEquals("£", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor(null))
        assertEquals("€", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("eur"))
        assertEquals("$", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("USD"))
        assertEquals("CHF ", org.edranor.omnix.backoffice.util.CurrencyFormatter.symbolFor("CHF"))

        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(0.0))
        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(-0.001))
        assertEquals("12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(12.5))
        assertEquals("-4.75", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(-4.75))
        assertEquals("0.00", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatDecimal(Double.NaN))

        assertEquals("£12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(12.5, "GBP"))
        assertEquals("-€5.25", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoney(-5.25, "EUR"))
        assertEquals("£12", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoneyCompact(12.0, "GBP"))
        assertEquals("£12.50", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatMoneyCompact(12.5, "GBP"))
        assertEquals("42.5%", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(42.54, decimals = 1))
        assertEquals("43%", org.edranor.omnix.backoffice.util.CurrencyFormatter.formatPercent(42.6, decimals = 0))
    }

    @Test
    fun `Decomposed screen and dialog helpers preserve filtering, sorting, and form validation`() {
        val activeListing = org.edranor.omnix.backoffice.database.Storefront_listing(
            inventory_item_id = "item_1",
            storefront_listing_id = "sf_1",
            sku = "COIN-001",
            target_channel = "DIRECT",
            channel_custom_name = null,
            external_listing_id = null,
            external_listing_url = null,
            showcase_url = null,
            listing_status = "ACTIVE",
            asking_price = 45.0,
            currency = "GBP",
            allow_best_offer = 0L,
            auto_accept_price = null,
            minimum_offer_price = null,
            listing_title_override = "1887 Victoria Crown",
            seller_notes = null,
            payload_json = "{}",
            last_error_message = null,
            last_synced_at = "2026-11-20T10:00:00Z",
            created_at = "2026-11-20T10:00:00Z",
            updated_at = "2026-11-20T10:00:00Z",
        )
        val soldListing = activeListing.copy(
            inventory_item_id = "item_2",
            sku = "COIN-002",
            listing_status = "SOLD",
            asking_price = 12.75,
            listing_title_override = "1935 George V Crown",
        )
        val activeDomain = activeListing.toDomain()
        val soldDomain = soldListing.toDomain()
        val filteredByOrder = org.edranor.omnix.backoffice.ui.listings.filterListingsForTab(
            listings = listOf(activeDomain, soldDomain),
            searchQuery = "ORD-99",
            statusFilter = "SOLD",
            itemDescriptions = emptyMap(),
            orderRefByItemId = mapOf("item_2" to "ORD-99"),
        )
        assertEquals(listOf("item_2"), filteredByOrder.map { it.inventoryItemId })
        assertEquals("45", org.edranor.omnix.backoffice.ui.listings.formatSellPriceSeed(activeDomain, emptyMap()))
        assertEquals("12.75", org.edranor.omnix.backoffice.ui.listings.formatSellPriceSeed(soldDomain, emptyMap()))

        val (missingBuyer, buyerErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = "   ",
            agreedPriceText = "25.00",
            postageText = "2.50",
            buyerEmail = "a@b.com",
            buyerPostalAddress = "",
            reservationNotes = "",
        )
        assertNull(missingBuyer)
        assertEquals("Buyer Name is required.", buyerErr)

        val (badPrice, priceErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = "Alice",
            agreedPriceText = "-5.00",
            postageText = "2.50",
            buyerEmail = "",
            buyerPostalAddress = "",
            reservationNotes = "",
        )
        assertNull(badPrice)
        assertEquals("Please enter a valid agreed price.", priceErr)

        val (validForm, validErr) = org.edranor.omnix.backoffice.ui.fulfillment.validateReservationHoldForm(
            buyerName = " Alice ",
            agreedPriceText = "25.50",
            postageText = "2.50",
            buyerEmail = " alice@example.com ",
            buyerPostalAddress = " ",
            reservationNotes = " Hold note ",
        )
        assertNull(validErr)
        assertNotNull(validForm)
        assertEquals("Alice", validForm.buyerName)
        assertEquals(25.50, validForm.agreedPrice)
        assertEquals(2.50, validForm.postageAmount)
        assertEquals("alice@example.com", validForm.buyerEmail)
        assertNull(validForm.buyerPostalAddress)
        assertEquals("Hold note", validForm.notes)

        val ev1 = org.edranor.omnix.backoffice.database.Sync_event_log(
            event_id = "e1",
            timestamp = "2026-11-20T09:00:00Z",
            event_type = "LISTING_PUBLISHED",
            inventory_item_id = "item_1",
            channel = "DIRECT",
            summary = "Published coin",
            raw_payload_json = "{}",
            processed_at = "2026-11-20T09:00:00Z",
        )
        val ev2 = org.edranor.omnix.backoffice.database.Sync_event_log(
            event_id = "e2",
            timestamp = "2026-11-21T12:00:00Z",
            event_type = "ORDER_CREATED",
            inventory_item_id = "item_2",
            channel = "DIRECT",
            summary = "New order",
            raw_payload_json = "{}",
            processed_at = "2026-11-21T12:00:00Z",
        )
        val ev1Domain = ev1.toDomain()
        val ev2Domain = ev2.toDomain()
        val byTimeDesc = org.edranor.omnix.backoffice.ui.dashboard.sortDashboardEvents(
            events = listOf(ev1Domain, ev2Domain),
            itemDescriptions = emptyMap(),
            sortColumn = org.edranor.omnix.backoffice.ui.dashboard.EventSortColumn.TIMESTAMP,
            sortDescending = true,
        )
        assertEquals(listOf("e2", "e1"), byTimeDesc.map { it.eventId })
        val byTypeAsc = org.edranor.omnix.backoffice.ui.dashboard.sortDashboardEvents(
            events = listOf(ev2Domain, ev1Domain),
            itemDescriptions = emptyMap(),
            sortColumn = org.edranor.omnix.backoffice.ui.dashboard.EventSortColumn.EVENT_TYPE,
            sortDescending = false,
        )
        assertEquals(listOf("e1", "e2"), byTypeAsc.map { it.eventId })

        val countries = org.edranor.omnix.backoffice.ui.listings.normalizeValidationCountryOptions(
            listOf("United Kingdom", "Unknown", "Unknown Country", "france", "France", " "),
        )
        assertEquals(listOf("france", "United Kingdom", "Various"), countries)

        val evalFixed = org.edranor.omnix.backoffice.ui.listings.evaluateValidationFixInputs(
            org.edranor.omnix.backoffice.ui.listings.ValidationFixInputs(
                isTitleError = true,
                titleInput = "1902 Florin",
                isCountryError = true,
                countryInput = "United Kingdom",
                isYearError = true,
                yearInput = "1902",
                isDenomError = false,
                faceValueInput = "2 Shillings",
                isPriceError = true,
                priceInput = "",
                allowZeroPrice = true,
            ),
        )
        assertTrue(evalFixed.hasAnyEdit)
        assertTrue(evalFixed.allErrorsResolved)
        assertEquals(1902L, evalFixed.parsedYear)
    }

    @Test
    fun `Decomposed screen and dialog composables remain below size budget`() {
        val uiSrcRoot = File("src").takeIf { it.exists() } ?: File("backoffice-ui/src")
        val budgets = listOf(
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ListingsManagerScreen.kt", "fun ListingsManagerScreen(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/customers/CustomerDetailPane.kt", "internal fun CustomerDetailPane(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/ReservationHoldDialog.kt", "fun ReservationHoldDialog(", 220),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/App.kt", "fun App(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/dashboard/DashboardScreen.kt", "fun DashboardScreen(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/InventoryDetailsDialog.kt", "fun InventoryDetailsDialog(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/fulfillment/InquiryDetailPanel.kt", "internal fun InquiryDetailPanel(", 200),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/listings/ValidationFixDialog.kt", "fun ValidationFixDialog(", 200),
        )
        for ((relPath, signaturePrefix, maxLines) in budgets) {
            val lines = File(uiSrcRoot, relPath).readLines()
            val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
            assertTrue(startIdx >= 0, "Could not locate '$signaturePrefix' in $relPath")
            val indent = lines[startIdx].takeWhile { it == ' ' }
            val endIdx = (startIdx + 1 until lines.size).firstOrNull { lines[it] == "$indent}" } ?: (lines.size - 1)
            val fnLines = endIdx - startIdx + 1
            assertTrue(
                fnLines <= maxLines,
                "Expected $signaturePrefix in $relPath to stay <= $maxLines lines, but was $fnLines lines",
            )
        }
    }
}
