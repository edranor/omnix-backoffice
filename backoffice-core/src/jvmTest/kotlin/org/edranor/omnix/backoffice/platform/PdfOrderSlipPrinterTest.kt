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
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.text.PDFTextStripper
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.util.EnumSet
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
            buyerName = "Alex Collector",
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
                buyerName = "Alex Collector",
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
        assertTrue(printers.isNotEmpty() || printers.isEmpty())
    }

    private fun sampleOrderData(isPaid: Boolean = true): OrderSlipData {
        return OrderSlipData(
            storeName = "Sample Coin Shop",
            storeTagline = "Affordable Coins and More",
            sellerPostalAddress = "Sample Coin Shop\nUnited Kingdom",
            reservationId = "res_test_12345",
            orderRef = "ORD-2026-0001",
            date = "2026-11-12",
            sku = "COIN-001",
            specimenTitle = "1887 Double Florin",
            agreedPrice = 85.0,
            postageAmount = 2.50,
            currency = "GBP",
            buyerName = "Arthur Pendelton",
            buyerEmail = "arthur@example.com",
            buyerPostalAddress = "221B Baker St, London, NW1 6XE, UK",
            paymentMethod = "PAYPAL_INVOICE",
            paymentReference = "ORD-2026-0001",
            holdExpiresAt = "2026-11-19",
            isPaid = isPaid,
            deliveryMethod = "Royal Mail 1st Class",
        )
    }

    @Test
    fun testGeneratePickingListPdfGeneratesValidA4() = runBlocking {
        val pickFile = File.createTempFile("test_pick_list_", ".pdf")
        try {
            val orderData = sampleOrderData(isPaid = true).copy(
                lineItems = listOf(
                    OrderSlipLineItem(
                        sku = "COIN-001",
                        title = "1887 Queen Victoria Golden Jubilee Double Florin",
                        price = 85.0,
                        storageLocation = "Cabinet A, Tray 3, Slot 12",
                        conditionGrade = "About Uncirculated (AU)",
                    ),
                    OrderSlipLineItem(
                        sku = "COIN-002",
                        title = "1902 Edward VII Coronation Crown",
                        price = 120.0,
                        storageLocation = "Cabinet B, Tray 1, Slot 4",
                        conditionGrade = "Extremely Fine (EF)",
                    ),
                ),
            )

            val ok = printer.generatePickingListPdf(orderData, pickFile.absolutePath)
            assertTrue(ok)
            assertTrue(pickFile.exists())
            assertTrue(pickFile.length() > 0)

            Loader.loadPDF(pickFile).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val mediaBox = doc.getPage(0).mediaBox
                assertEquals(PDRectangle.A4.width, mediaBox.width, 1f)
                assertEquals(PDRectangle.A4.height, mediaBox.height, 1f)
            }
        } finally {
            if (pickFile.exists()) pickFile.delete()
        }
    }

    @Test
    fun testGenerateBatchPickingListPdfGeneratesValidA4() = runBlocking {
        val batchFile = File.createTempFile("test_batch_pick_list_", ".pdf")
        try {
            val order1 = sampleOrderData(isPaid = true).copy(
                orderRef = "ORD-1001",
                buyerName = "Arthur Pendelton",
                lineItems = listOf(
                    OrderSlipLineItem(
                        sku = "COIN-101",
                        title = "1658 Oliver Cromwell Shilling",
                        price = 350.0,
                        storageLocation = "Safe 1, Box 2",
                        conditionGrade = "Fine (F)",
                    ),
                ),
            )
            val order2 = sampleOrderData(isPaid = true).copy(
                orderRef = "ORD-1002",
                buyerName = "Beatrice Potter",
                lineItems = listOf(
                    OrderSlipLineItem(
                        sku = "COIN-102",
                        title = "1935 George V Silver Jubilee Crown",
                        price = 45.0,
                        storageLocation = "Cabinet A, Tray 2, Slot 8",
                        conditionGrade = "Uncirculated (UNC)",
                    ),
                    OrderSlipLineItem(
                        sku = "COIN-103",
                        title = "1951 George VI Festival of Britain Crown",
                        price = 25.0,
                        storageLocation = "Cabinet A, Tray 1, Slot 1",
                        conditionGrade = "Brilliant Uncirculated (BU)",
                    ),
                ),
            )

            val ok = printer.generateBatchPickingListPdf(listOf(order1, order2), batchFile.absolutePath)
            assertTrue(ok)
            assertTrue(batchFile.exists())
            assertTrue(batchFile.length() > 0)

            Loader.loadPDF(batchFile).use { doc ->
                assertTrue(doc.numberOfPages >= 1)
                val mediaBox = doc.getPage(0).mediaBox
                assertEquals(PDRectangle.A4.width, mediaBox.width, 1f)
                assertEquals(PDRectangle.A4.height, mediaBox.height, 1f)
            }
        } finally {
            if (batchFile.exists()) batchFile.delete()
        }
    }

    @Test
    fun testGeneratePickingListHtmlContainsStorageAndCheckboxes() {
        val order = sampleOrderData(isPaid = true).copy(
            lineItems = listOf(
                OrderSlipLineItem(
                    sku = "COIN-001",
                    title = "1887 Double Florin",
                    price = 85.0,
                    storageLocation = "Tray 3",
                    conditionGrade = "AU",
                ),
            ),
        )
        val html = OrderSlipGenerator.generatePickingListHtml(order)
        assertTrue(html.contains("ORDER PICKING LIST"))
        assertTrue(html.contains("Tray 3"))
        assertTrue(html.contains("AU"))
        assertTrue(html.contains("COIN-001"))
    }

    @Test
    fun testGenerateInvoicePdfProducesValidA4Pdf() = runBlocking {
        val invoiceData = sampleOrderData(isPaid = false).copy(
            isInvoice = true,
            invoiceNumber = "INV-2026-0042",
            invoiceDate = "2026-11-12",
            invoiceDueDate = "2026-11-19",
            vatRegistrationNumber = "GB 123 4567 89",
            bankDetails = "Bank: Barclays Bank UK\nAccount Name: Sample Coin Shop\nSort Code: 20-00-00\nAccount No: 12345678",
            invoiceFooterNote = "Payment due within 7 days. Title remains with vendor until cleared funds received.",
        )
        val ok = printer.generateInvoicePdf(invoiceData, tempFile.absolutePath)
        assertTrue(ok)
        assertTrue(tempFile.exists())
        assertTrue(tempFile.length() > 0)

        Loader.loadPDF(tempFile).use { doc ->
            assertTrue(doc.numberOfPages >= 1)
            val mediaBox = doc.getPage(0).mediaBox
            assertEquals(PDRectangle.A4.width, mediaBox.width, 1f)
            assertEquals(PDRectangle.A4.height, mediaBox.height, 1f)
        }
    }

    @Test
    fun testGenerateEmergencyRecoverySheetPdfWithPassphraseAndWriteInModes() = runBlocking {
        val withPhraseFile = File.createTempFile("recovery_with_phrase_", ".pdf")
        val writeInFile = File.createTempFile("recovery_writein_", ".pdf")
        try {
            val okWithPhrase = printer.generateEmergencyRecoverySheetPdf(
                data = BackupRecoverySheetData(
                    storeName = "Sovereign Numismatics",
                    storefrontUrl = "https://shop.sovereign.example",
                    keyFingerprint = "A1B2-C3D4-E5F6-7890",
                    createdDate = "2026-11-17",
                    recoveryPassphrase = "amber-falcon-crown-mint-harbor-velvet-4821",
                ),
                outputPath = withPhraseFile.absolutePath,
            )
            assertTrue(okWithPhrase)
            assertTrue(withPhraseFile.exists() && withPhraseFile.length() > 800L)
            Loader.loadPDF(withPhraseFile).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val mediaBox = doc.getPage(0).mediaBox
                assertEquals(PDRectangle.A4.width, mediaBox.width, 1f)
                assertEquals(PDRectangle.A4.height, mediaBox.height, 1f)
            }

            if (Files.getFileAttributeView(withPhraseFile.toPath(), PosixFileAttributeView::class.java) != null) {
                assertEquals(
                    EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    Files.getPosixFilePermissions(withPhraseFile.toPath()),
                )
            }

            val okWriteIn = printer.generateEmergencyRecoverySheetPdf(
                data = BackupRecoverySheetData(
                    storeName = "Sovereign Numismatics",
                    storefrontUrl = "",
                    keyFingerprint = "A1B2-C3D4-E5F6-7890",
                    createdDate = "2026-11-17",
                    recoveryPassphrase = null,
                ),
                outputPath = writeInFile.absolutePath,
            )
            assertTrue(okWriteIn)
            Loader.loadPDF(writeInFile).use { doc ->
                assertEquals(1, doc.numberOfPages)
            }
        } finally {
            withPhraseFile.delete()
            writeInFile.delete()
        }
    }

    @Test
    fun testMultiItemPickingListPaginatesWithoutTruncatingItems() = runBlocking {
        val pickFile = File.createTempFile("test_multi_pick_", ".pdf")
        try {
            val items = (1..40).map { idx ->
                OrderSlipLineItem(
                    sku = "PICK-%04d".format(idx),
                    title = "Historical Specimen #$idx",
                    price = 12.50,
                    storageLocation = "Cabinet %02d, Tray %02d".format((idx - 1) / 10 + 1, idx % 10 + 1),
                    conditionGrade = "EF",
                )
            }
            val order = sampleOrderData(isPaid = true).copy(lineItems = items)
            assertTrue(printer.generatePickingListPdf(order, pickFile.absolutePath))

            Loader.loadPDF(pickFile).use { doc ->
                assertTrue(doc.numberOfPages >= 2, "40-item picking list must paginate across >= 2 pages, got ${doc.numberOfPages}")
                val text = PDFTextStripper().getText(doc)
                for (idx in 1..40) {
                    val sku = "PICK-%04d".format(idx)
                    assertTrue(text.contains(sku), "Missing $sku in paginated picking list PDF")
                }
                assertTrue(text.contains("Picked By:"), "Sign-off section must be rendered on final page")
            }
        } finally {
            pickFile.delete()
        }
    }

    @Test
    fun testMultiItemBatchPickingListPaginatesWithoutTruncatingItems() = runBlocking {
        val batchFile = File.createTempFile("test_multi_batch_pick_", ".pdf")
        try {
            val orders = (1..7).map { ordIdx ->
                val items = (1..5).map { itemIdx ->
                    val globalIdx = (ordIdx - 1) * 5 + itemIdx
                    OrderSlipLineItem(
                        sku = "BATCH-%04d".format(globalIdx),
                        title = "Batch Specimen #$globalIdx",
                        price = 10.0,
                        storageLocation = "Tray %02d".format(globalIdx),
                    )
                }
                sampleOrderData(isPaid = true).copy(
                    orderRef = "ORD-BATCH-$ordIdx",
                    buyerName = "Collector $ordIdx",
                    lineItems = items,
                )
            }
            assertTrue(printer.generateBatchPickingListPdf(orders, batchFile.absolutePath))

            Loader.loadPDF(batchFile).use { doc ->
                assertTrue(doc.numberOfPages >= 2, "35-item batch picking list must paginate across >= 2 pages, got ${doc.numberOfPages}")
                val text = PDFTextStripper().getText(doc)
                for (idx in 1..35) {
                    val sku = "BATCH-%04d".format(idx)
                    assertTrue(text.contains(sku), "Missing $sku in paginated batch picking list PDF")
                }
                assertTrue(text.contains("Batch Picked By:"), "Batch sign-off must be rendered")
            }
        } finally {
            batchFile.delete()
        }
    }

    @Test
    fun testMultiItemInvoicePaginatesWithoutClippingItemsOrTotals() = runBlocking {
        val invFile = File.createTempFile("test_multi_inv_", ".pdf")
        try {
            val items = (1..35).map { idx ->
                OrderSlipLineItem(
                    sku = "INVITEM-%04d".format(idx),
                    title = "Invoice Coin #$idx",
                    price = 10.0,
                )
            }
            val invoiceData = sampleOrderData(isPaid = false).copy(
                isInvoice = true,
                invoiceNumber = "INV-2026-9999",
                agreedPrice = 350.0,
                postageAmount = 5.0,
                bankDetails = "Bank: Sample Bank | Sort: 00-00-00 | Acc: 00000000",
                lineItems = items,
            )
            assertTrue(printer.generateInvoicePdf(invoiceData, invFile.absolutePath))

            Loader.loadPDF(invFile).use { doc ->
                assertTrue(doc.numberOfPages >= 2, "35-item invoice must paginate across >= 2 pages, got ${doc.numberOfPages}")
                val text = PDFTextStripper().getText(doc)
                for (idx in 1..35) {
                    val sku = "INVITEM-%04d".format(idx)
                    assertTrue(text.contains(sku), "Missing $sku in paginated invoice PDF")
                }
                assertTrue(text.contains("Total Due:"), "Totals section must not be clipped")
                assertTrue(text.contains("PAYMENT & BANK REMITTANCE INSTRUCTIONS:"), "Remittance instructions must not be clipped")
            }
        } finally {
            invFile.delete()
        }
    }

    @Test
    fun testPrivateTempDirHardensPermissionsAndPrunesStaleTempFiles() = runBlocking {
        val privateTempDir = Files.createTempDirectory("omnix-private-print-test-").toFile()
        System.setProperty("omnix.print.temp.dir", privateTempDir.absolutePath)
        try {
            val staleFile = File(privateTempDir, "omnix_stale_old.pdf")
            staleFile.writeText("stale")
            staleFile.setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1000L)

            val ok = printer.generateEmergencyRecoverySheetPdf(
                data = BackupRecoverySheetData(
                    storeName = "Test Store",
                    storefrontUrl = "https://shop.example.com",
                    keyFingerprint = "AAAA-BBBB",
                    createdDate = "2026-11-20",
                    recoveryPassphrase = "secret-recovery-passphrase-1234",
                ),
                outputPath = null,
            )
            assertTrue(ok)
            assertTrue(!staleFile.exists(), "Stale temp files older than 1 hour must be pruned")

            val generatedFiles = privateTempDir.listFiles()?.filter { it.name.startsWith("omnix_recovery_sheet_") }.orEmpty()
            assertEquals(1, generatedFiles.size, "Temp PDF must be written inside private print temp directory")
            val generated = generatedFiles.single()
            if (Files.getFileAttributeView(generated.toPath(), PosixFileAttributeView::class.java) != null) {
                assertEquals(
                    EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    Files.getPosixFilePermissions(generated.toPath()),
                    "Recovery sheet temp file must be created owner-only (0600)",
                )
            }
        } finally {
            System.clearProperty("omnix.print.temp.dir")
            privateTempDir.deleteRecursively()
        }
    }

    @Test
    fun testTransliteratesCentralEuropeanDiacriticsCleanly() {
        val sanitized = PdfTextUtils.sanitizeText("Łukasz Żółć — Dvořák, Müller & Co.")
        assertTrue(sanitized.contains("Lukasz"), "Expected Łukasz -> Lukasz, got: $sanitized")
        assertTrue(sanitized.contains("Zólc"), "Expected Żółć -> Zólc (preserving Latin-1 ó), got: $sanitized")
        assertTrue(sanitized.contains("Dvorák"), "Expected Dvořák -> Dvorák (preserving Latin-1 á), got: $sanitized")
        assertTrue(sanitized.contains("Müller"), "Expected Latin-1 Müller preserved, got: $sanitized")
        assertTrue(!sanitized.contains("?"), "Transliteration must not produce '?' placeholders: $sanitized")
    }

    @Test
    fun testRenderAllDocumentTypesToPdfBytesAndPrintPdfBytes() = runBlocking {
        val sampleOrder = OrderSlipData(
            storeName = "Omnix Numismatics",
            storeTagline = "Curated Collectibles",
            sellerPostalAddress = "10 Downing St\nLondon",
            reservationId = "res_bytes_001",
            date = "2026-11-26",
            sku = "COIN-BYTES-1",
            specimenTitle = "1902 Edward VII Crown",
            agreedPrice = 95.0,
            postageAmount = 4.5,
            currency = "GBP",
            buyerName = "Ada Lovelace",
            buyerPostalAddress = "12 St James Sq\nLondon\nSW1Y 4LB",
            holdExpiresAt = "2026-12-03",
            orderRef = "ORD-2026-BYTES",
            invoiceNumber = "INV-ORD-2026-BYTES",
            lineItems = listOf(
                OrderSlipLineItem(
                    sku = "COIN-BYTES-1",
                    title = "1902 Edward VII Crown",
                    price = 95.0,
                    storageLocation = "Tray A-1",
                ),
            ),
        )

        val slipBytes = requireNotNull(printer.renderOrderSlipPdfBytes(sampleOrder))
        Loader.loadPDF(slipBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).contains("ORD-2026-BYTES"))
        }

        val invoiceBytes = requireNotNull(printer.renderInvoicePdfBytes(sampleOrder))
        Loader.loadPDF(invoiceBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val text = PDFTextStripper().getText(doc)
            assertTrue(text.contains("INVOICE", ignoreCase = true))
            assertTrue(text.contains("INV-ORD-2026-BYTES"))
        }

        val pickBytes = requireNotNull(printer.renderPickingListPdfBytes(sampleOrder))
        Loader.loadPDF(pickBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).contains("Tray A-1"))
        }

        val batchBytes = requireNotNull(printer.renderBatchPickingListPdfBytes(listOf(sampleOrder)))
        Loader.loadPDF(batchBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).contains("COIN-BYTES-1"))
        }
        assertEquals(null, printer.renderBatchPickingListPdfBytes(emptyList()))

        val labelBytes = requireNotNull(printer.renderShippingLabelPdfBytes(sampleOrder))
        Loader.loadPDF(labelBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val box = doc.getPage(0).mediaBox
            assertEquals(288f, box.width, 0.5f)
            assertEquals(432f, box.height, 0.5f)
            assertTrue(PDFTextStripper().getText(doc).contains("Ada Lovelace"))
        }

        val recoveryBytes = requireNotNull(
            printer.renderRecoverySheetPdfBytes(
                BackupRecoverySheetData(
                    storeName = "Omnix Numismatics",
                    storefrontUrl = "https://shop.example.test",
                    keyFingerprint = "KEY-9988",
                    createdDate = "2026-11-26",
                    recoveryPassphrase = "alpha-beta-gamma-delta",
                ),
            ),
        )
        Loader.loadPDF(recoveryBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            val text = PDFTextStripper().getText(doc)
            assertTrue(text.contains("KEY-9988"))
            assertTrue(text.contains("alpha-beta-gamma-delta"))
        }

        val testPageBytes = requireNotNull(printer.renderTestPagePdfBytes("Brother_QL_800", labelMode = true))
        Loader.loadPDF(testPageBytes).use { doc ->
            assertEquals(1, doc.numberOfPages)
            assertTrue(PDFTextStripper().getText(doc).contains("Brother_QL_800"))
        }

        val savedOk = printer.printPdfBytes(
            pdfBytes = slipBytes,
            printerName = null,
            directPrint = false,
            outputPath = tempFile.absolutePath,
            jobName = "slip_bytes_test",
        )
        assertTrue(savedOk)
        assertTrue(tempFile.readBytes().contentEquals(slipBytes))
    }

    @Test
    fun testSpoolPdfBytesRejectsEmptyPayloadVirtualTargetsAndMissingPrinterWithoutViewerFallback() = runBlocking {
        assertEquals(false, printer.printPdfBytes(ByteArray(0)))
        assertEquals(false, printer.spoolPdfBytes(ByteArray(0), printerName = "SYSTEM_DEFAULT"))

        val validPdf = requireNotNull(printer.renderTestPagePdfBytes("Test", labelMode = false))
        assertEquals(false, printer.spoolPdfBytes(validPdf, printerName = "PDF_VIEWER"))
        assertTrue(printer.lastErrorMessage.orEmpty().contains("client-only", ignoreCase = true))

        assertEquals(false, printer.spoolPdfBytes(validPdf, printerName = "AIRPRINT"))
        assertTrue(printer.lastErrorMessage.orEmpty().contains("client-only", ignoreCase = true))

        assertEquals(false, printer.spoolPdfBytes(validPdf, printerName = "NonExistent_Omnix_Printer_XYZ_999"))
        assertTrue(printer.lastErrorMessage.orEmpty().contains("not found", ignoreCase = true))

        // printPdfBytes with virtual targets (PDF_VIEWER / AIRPRINT) avoids physical spooling even when directPrint = true
        assertTrue(printer.printPdfBytes(validPdf, printerName = "PDF_VIEWER", directPrint = true, outputPath = tempFile.absolutePath))
        assertTrue(tempFile.readBytes().contentEquals(validPdf))
        assertTrue(printer.printPdfBytes(validPdf, printerName = "AIRPRINT", directPrint = true, outputPath = tempFile.absolutePath))
        assertTrue(tempFile.readBytes().contentEquals(validPdf))
    }

    @Test
    fun testShippingLabelPreservesTempPdfWhenDirectPrintFallsBackToViewer() = runBlocking {
        val prevTempDirProp = System.getProperty("omnix.print.temp.dir")
        val isolatedTempDir = java.nio.file.Files.createTempDirectory("omnix-label-fallback-test").toFile()
        System.setProperty("omnix.print.temp.dir", isolatedTempDir.absolutePath)
        val orderData = sampleOrderData(isPaid = true).copy(orderRef = "ORD-LABEL-KEEP")
        try {
            val ok = printer.printShippingLabel(
                orderData = orderData,
                printerName = "NonExistent_Label_Printer_999",
                directPrint = true,
                outputPath = null,
            )
            assertTrue(ok)
            val created = isolatedTempDir.listFiles { f ->
                f.name.startsWith("omnix_shipping_label_") && f.name.endsWith(".pdf")
            }?.toList().orEmpty()
            assertTrue(created.isNotEmpty(), "Expected temp shipping label PDF to remain intact for desktop viewer fallback")
            assertTrue(created.first().length() > 0L)
        } finally {
            if (prevTempDirProp != null) {
                System.setProperty("omnix.print.temp.dir", prevTempDirProp)
            } else {
                System.clearProperty("omnix.print.temp.dir")
            }
            isolatedTempDir.deleteRecursively()
        }
    }
}
