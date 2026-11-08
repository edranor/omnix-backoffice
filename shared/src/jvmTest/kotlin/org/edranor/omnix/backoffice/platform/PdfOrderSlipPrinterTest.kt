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

package org.edranor.omnix.backoffice.platform

import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PdfOrderSlipPrinterTest {

    private lateinit var tempFile: File
    private lateinit var printer: PdfOrderSlipPrinter

    @Before
    fun setUp() {
        System.setProperty("omnix.test.mode", "true")
        tempFile = File.createTempFile("test_slip_", ".pdf")
        printer = PdfOrderSlipPrinter()
    }

    @After
    fun tearDown() {
        System.clearProperty("omnix.test.mode")
        if (tempFile.exists()) {
            tempFile.delete()
        }
    }

    @Test
    fun testGenerateOrderSlipPdfDoesNotCrashOnUnicodeCharacters() = runBlocking {
        val data = OrderSlipData(
            storeName = "Numismatic Treasures • London",
            storeTagline = "Curated Rare Collectibles & Ephemera ‘Special’",
            sellerPostalAddress = "10 Downing St, London",
            sellerPaymentInstructions = "Cheques payable to 'Numismatics Ltd'",
            reservationId = "res_01M6X69HV27VMRTQKVQMVWHAYS",
            date = "2026-11-08",
            sku = "COIN-10001",
            specimenTitle = "1887 Victoria Golden Jubilee Crown “Stunning” ✂ Proof-like",
            agreedPrice = 125.00,
            postageAmount = 4.50,
            currency = "GBP",
            buyerName = "Lord Sterling ‘collector’",
            buyerEmail = "sterling@example.co.uk",
            buyerPostalAddress = "Highfield Manor, Surrey",
            paymentMethod = "CHEQUE",
            paymentReference = "CHQ-88912",
            holdExpiresAt = "2026-11-22",
            lineItems = listOf(
                OrderSlipLineItem("COIN-10001", "1887 Victoria Crown", 100.00),
                OrderSlipLineItem("COIN-10002", "1890 Shilling", 25.00),
            ),
        )

        val ok = printer.generateOrderSlipPdf(data, outputPath = tempFile.absolutePath)
        assertTrue(ok, "PDF generation should succeed")
        assertTrue(tempFile.exists(), "Target PDF file should exist")
        assertTrue(tempFile.length() > 500, "Target PDF should have content, but size was ${tempFile.length()}")

        // Verify PDF can be loaded with PDFBox and has 1 page
        Loader.loadPDF(tempFile).use { doc ->
            assertEquals(1, doc.numberOfPages)
        }
    }

    @Test
    fun testGenerateOrderSlipPdfForPaidOrder() = runBlocking {
        val data = OrderSlipData(
            storeName = "Sample Coin Shop",
            storeTagline = "Affordable Coins and More",
            sellerPostalAddress = "Sample Coin Shop\nUnited Kingdom",
            reservationId = "res_01M6V89TP3XCYWSP4WHCP5MYT2",
            orderRef = "ORD-2026-0269",
            date = "2026-11-08",
            sku = "COIN-17946",
            specimenTitle = "Bahrain 5 Fils 1965",
            agreedPrice = 3.30,
            postageAmount = 1.25,
            currency = "GBP",
            buyerName = "Robert Scott",
            buyerEmail = "alex@example.com",
            buyerPostalAddress = "Alex Collector, 14 Sample Street, Example Town, EX1 1AA, United Kingdom",
            paymentMethod = "PAYPAL_INVOICE",
            paymentReference = "ORD-2026-0269",
            holdExpiresAt = "2026-11-15",
            isPaid = true,
            deliveryMethod = "Royal Mail 1st Class (UK only)",
        )

        val ok = printer.generateOrderSlipPdf(data, outputPath = tempFile.absolutePath)
        assertTrue(ok, "PDF generation for paid order should succeed")
        assertTrue(tempFile.exists())
        Loader.loadPDF(tempFile).use { doc ->
            assertEquals(1, doc.numberOfPages)
        }
    }

    @Test
    fun testPrintShippingLabelGeneratesValidPdf() = runBlocking {
        val labelFile = File.createTempFile("test_label_", ".pdf")
        try {
            val data = OrderSlipData(
                storeName = "Sample Coin Shop",
                storeTagline = "Affordable Coins and More",
                sellerPostalAddress = "Sample Coin Shop\nUnited Kingdom",
                reservationId = "res_01M6V89TP3XCYWSP4WHCP5MYT2",
                orderRef = "ORD-2026-0269",
                date = "2026-11-08",
                sku = "COIN-17946",
                specimenTitle = "Bahrain 5 Fils 1965",
                agreedPrice = 3.30,
                postageAmount = 1.25,
                currency = "GBP",
                buyerName = "Robert Scott",
                buyerPostalAddress = "Alex Collector, 14 Sample Street, Example Town, EX1 1AA, United Kingdom",
                paymentMethod = "PAYPAL_INVOICE",
                paymentReference = "ORD-2026-0269",
                holdExpiresAt = "2026-11-15",
                isPaid = true,
                deliveryMethod = "Royal Mail 1st Class (UK only)",
            )

            val ok = printer.printShippingLabel(data, printerName = null, directPrint = false, outputPath = labelFile.absolutePath)
            assertTrue(ok, "Shipping label PDF generation should succeed")
            assertTrue(labelFile.exists())
            assertTrue(labelFile.length() > 500)
            Loader.loadPDF(labelFile).use { doc ->
                assertEquals(1, doc.numberOfPages)
                // Verify 4x6 label dimensions (288 x 432 pt)
                val mediaBox = doc.getPage(0).mediaBox
                assertEquals(288f, mediaBox.width, 1f)
                assertEquals(432f, mediaBox.height, 1f)
            }
        } finally {
            if (labelFile.exists()) labelFile.delete()
        }
    }

    @Test
    fun testPrintTestPageGeneratesValidPdf() = runBlocking {
        val testPdf = File.createTempFile("test_page_", ".pdf")
        try {
            val ok = printer.printTestPage(printerName = "PDF_VIEWER", labelMode = false)
            assertTrue(ok)
        } finally {
            if (testPdf.exists()) testPdf.delete()
        }
    }

    @Test
    fun testGetAvailablePrintersDoesNotThrow() = runBlocking {
        val printers = printer.getAvailablePrinters()
        // Printers might be empty on a CI server or contain local printers like HP / Canon
        assertTrue(printers is List<String>)
    }
}
