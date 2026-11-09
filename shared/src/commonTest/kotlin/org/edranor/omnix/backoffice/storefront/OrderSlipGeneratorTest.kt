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

package org.edranor.omnix.backoffice.storefront

import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OrderSlipGeneratorTest {

    @Test
    fun testOrderSlipDataCalculations() {
        val dataGbp = OrderSlipData(
            reservationId = "RES-12345",
            date = "2026-11-04",
            sku = "GB-VIC-1887-HALF-CRN",
            specimenTitle = "1887 Queen Victoria Jubilee Head Half Crown",
            agreedPrice = 125.50,
            postageAmount = 4.50,
            currency = "GBP",
            buyerName = "Arthur Pendelton",
            holdExpiresAt = "2026-11-18",
        )

        assertEquals(130.00, dataGbp.totalAmount, 0.001)
        assertEquals("£", dataGbp.currencySymbol)

        val dataEur = dataGbp.copy(currency = "EUR")
        assertEquals("€", dataEur.currencySymbol)

        val dataUsd = dataGbp.copy(currency = "USD")
        assertEquals("$", dataUsd.currencySymbol)
    }

    @Test
    fun testGenerateOrderSlipHtml() {
        val data = OrderSlipData(
            storeName = "Antiquities Vault",
            storeTagline = "Finest Ancient Coins",
            sellerPostalAddress = "10 Downing Street\nLondon\nSW1A 2AA",
            sellerPaymentInstructions = "Make cheque payable to Antiquities Vault Ltd.",
            reservationId = "RES-99881",
            date = "2026-11-04",
            sku = "ROM-DEN-NERO-64",
            specimenTitle = "Nero Silver Denarius AD 64",
            agreedPrice = 450.00,
            postageAmount = 12.00,
            currency = "GBP",
            buyerName = "Marcus Aurelius",
            buyerEmail = "marcus@rome.org",
            buyerPostalAddress = "Palatine Hill\nRome\nItaly",
            paymentMethod = "CHEQUE",
            holdExpiresAt = "2026-11-20",
        )

        val html = OrderSlipGenerator.generateOrderSlipHtml(data)

        assertTrue(html.contains("Antiquities Vault"), "HTML should include store name")
        assertTrue(html.contains("RES-99881"), "HTML should include reservation reference")
        assertTrue(html.contains("ROM-DEN-NERO-64"), "HTML should include item SKU")
        assertTrue(html.contains("Nero Silver Denarius AD 64"), "HTML should include specimen title")
        assertTrue(html.contains("Marcus Aurelius"), "HTML should include buyer name")
        assertTrue(html.contains("marcus@rome.org"), "HTML should include buyer email")
        assertTrue(html.contains("Cheque"), "HTML should include human-readable payment method")
        assertTrue(html.contains("£462.00"), "HTML should include formatted total amount")
        assertTrue(html.contains("✂ Please detach and enclose this slip"), "HTML should include remittance cut-off section")
        assertFalse(html.contains("Tax / VAT"), "Default order slip HTML must omit Tax / VAT row")
    }

    @Test
    fun testOrderSlipTaxOmittedByDefaultAndRenderedWhenOptedIn() {
        val baseData = OrderSlipData(
            reservationId = "RES-TAX-01",
            date = "2026-11-09",
            sku = "GB-SOV-1911",
            specimenTitle = "1911 George V Gold Sovereign",
            agreedPrice = 400.00,
            postageAmount = 10.00,
            taxAmount = 82.00,
            taxLabel = "VAT (20%)",
            showTaxOnSlip = false,
            currency = "GBP",
            buyerName = "Collector Jane",
            holdExpiresAt = "2026-11-23",
            sellerPaymentInstructions = "Tax label: {taxLabel} | Tax amount: {taxAmount}",
        )

        // Default: showTaxOnSlip = false -> omits tax from totalAmount and HTML table row,
        // but still exposes {taxAmount} and {taxLabel} in template interpolation if referenced
        assertEquals(410.00, baseData.totalAmount, 0.001)
        val defaultHtml = OrderSlipGenerator.generateOrderSlipHtml(baseData)
        assertFalse(defaultHtml.contains("Tax / VAT (VAT (20%)):"), "Default slip must omit tax totals row")
        assertTrue(defaultHtml.contains("Tax label: VAT (20%) | Tax amount: £82.00"), "Template variables {taxLabel} and {taxAmount} must be interpolated when referenced")

        // Opt-in: showTaxOnSlip = true -> includes tax row and adds taxAmount to totalAmount
        val optInData = baseData.copy(showTaxOnSlip = true)
        assertEquals(492.00, optInData.totalAmount, 0.001)
        val optInHtml = OrderSlipGenerator.generateOrderSlipHtml(optInData)
        assertTrue(optInHtml.contains("Tax / VAT (VAT (20%)):"), "Opt-in slip must include tax totals row")
        assertTrue(optInHtml.contains("£82.00"), "Opt-in slip must display formatted tax amount")
        assertTrue(optInHtml.contains("£492.00"), "Opt-in slip must display total including tax")
    }
}
