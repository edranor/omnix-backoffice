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

import org.apache.pdfbox.pdmodel.PDDocument
import org.edranor.omnix.backoffice.platform.PdfInvoiceAndSlipRenderer
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipLineItem
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogicGodFunctionsDecompositionTest {

    @Test
    fun `OrderSlipGenerator generateOrderSlipHtml renders paid receipt and unpaid hold slips accurately`() {
        val unpaidSlip = OrderSlipData(
            reservationId = "res-500",
            storeName = "Omnix & Sons",
            storeTagline = "Rare Coins",
            orderRef = "ORD-500",
            date = "2026-11-23",
            holdExpiresAt = "2026-12-07",
            buyerName = "Alice <Collector>",
            buyerEmail = "alice@example.com",
            buyerPostalAddress = "10 High St\nLondon",
            sellerPostalAddress = "1 Mint Way\nYork",
            sku = "SKU-1",
            specimenTitle = "1902 Crown",
            agreedPrice = 50.0,
            postageAmount = 2.50,
            taxAmount = 5.0,
            taxLabel = "VAT 20%",
            showTaxOnSlip = true,
            paymentMethod = "PAYPAL_INVOICE",
            isPaid = false,
            lineItems = listOf(
                OrderSlipLineItem(sku = "SKU-1", title = "1902 Crown", price = 30.0),
                OrderSlipLineItem(sku = "SKU-2", title = "1935 Crown", price = 20.0),
            ),
        )
        val unpaidHtml = OrderSlipGenerator.generateOrderSlipHtml(unpaidSlip)
        assertTrue(unpaidHtml.contains("ORDER / HOLD SLIP"))
        assertTrue(unpaidHtml.contains("Omnix &amp; Sons"))
        assertTrue(unpaidHtml.contains("Alice &lt;Collector&gt;"))
        assertTrue(unpaidHtml.contains("PayPal Invoice / Request"))
        assertTrue(unpaidHtml.contains("Items Subtotal (2):"))
        assertTrue(unpaidHtml.contains("Tax / VAT (VAT 20%):"))
        assertTrue(unpaidHtml.contains("remittance-slip"))

        val paidHtml = OrderSlipGenerator.generateOrderSlipHtml(
            unpaidSlip.copy(isPaid = true, paymentMethod = "STRIPE", packingSlipFooterNote = "Packed for {orderNumber}"),
        )
        assertTrue(paidHtml.contains("ORDER PACKING SLIP & RECEIPT"))
        assertTrue(paidHtml.contains("PAID IN FULL"))
        assertTrue(paidHtml.contains("Credit/Debit Card (Stripe)"))
        assertTrue(paidHtml.contains("Packed for ORD-500"))
        assertFalse(paidHtml.contains("class=\"remittance-slip\""))
    }

    @Test
    fun `PdfInvoiceAndSlipRenderer renders multi-page invoice and paid packing slip cleanly`() {
        val manyItems = (1..30).map { idx ->
            OrderSlipLineItem(
                sku = "SKU-${idx.toString().padStart(3, '0')}",
                title = "Collectible Coin Lot #$idx",
                price = 10.0,
            )
        }
        val invoiceData = OrderSlipData(
            reservationId = "res-900",
            storeName = "Omnix Coins",
            storeTagline = "Numismatics",
            orderRef = "ORD-900",
            date = "2026-11-23",
            holdExpiresAt = "2026-12-01",
            buyerName = "Bob Buyer",
            buyerEmail = "bob@example.com",
            buyerPostalAddress = "22 Baker St\nLondon",
            sellerPostalAddress = "1 Mint Way\nYork",
            sku = "SKU-001",
            specimenTitle = "Collectible Coin Lot #1",
            agreedPrice = 300.0,
            postageAmount = 4.0,
            taxAmount = 15.0,
            taxLabel = "VAT",
            showTaxOnSlip = true,
            paymentMethod = "BACS",
            isPaid = false,
            isInvoice = true,
            invoiceNumber = "INV-900",
            invoiceDate = "2026-11-23",
            invoiceDueDate = "2026-11-30",
            bankDetails = "Sort: 00-00-00 | Acc: 12345678",
            invoiceFooterNote = "Thank you for your business.",
            lineItems = manyItems,
        )

        PDDocument().use { doc ->
            PdfInvoiceAndSlipRenderer.renderOrderSlipOrInvoice(doc, invoiceData)
            assertTrue(doc.numberOfPages >= 2, "Expected multi-page PDF for 30 line items, got ${doc.numberOfPages}")
            val out = ByteArrayOutputStream()
            doc.save(out)
            assertTrue(out.size() > 1000, "Expected non-empty PDF output")
        }

        PDDocument().use { doc ->
            PdfInvoiceAndSlipRenderer.renderOrderSlipOrInvoice(
                doc,
                invoiceData.copy(isPaid = true, isInvoice = false, lineItems = manyItems.take(2)),
            )
            assertTrue(doc.numberOfPages == 1, "Expected single-page PDF for 2 line items, got ${doc.numberOfPages}")
        }
    }

    @Test
    fun `Decomposed logic and domain god functions stay within line budgets`() {
        val repoRoot = File(".").canonicalFile.let { cwd ->
            if (File(cwd, "backoffice-core").exists()) cwd else cwd.parentFile
        }
        val moduleSrcRoots = listOf(
            File(repoRoot, "backoffice-contract/src"),
            File(repoRoot, "backoffice-core/src"),
            File(repoRoot, "backoffice-ui/src"),
        )
        val budgets = listOf(
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/OrderSlipGenerator.kt", "fun generateOrderSlipHtml(", 120),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/settings/SettingsViewModel.kt", "private suspend fun executeLoadSettings(", 40),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/ui/cms/StorefrontCmsViewModel.kt", "internal suspend fun saveAndPublishInternal(", 30),
            Triple("jvmMain/kotlin/org/edranor/omnix/backoffice/platform/PdfInvoiceAndSlipRenderer.jvm.kt", "fun renderOrderSlipOrInvoice(", 40),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/StorefrontEventProcessor.kt", "private suspend fun handleAutoHoldFromOrderEvent(", 80),
            Triple("commonMain/kotlin/org/edranor/omnix/backoffice/storefront/domain/WarehouseCatalogPushService.kt", "suspend fun propagateWarehouseRevisions(", 45),
        )
        for ((relPath, signaturePrefix, maxLines) in budgets) {
            val file = moduleSrcRoots.map { File(it, relPath) }.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath under $moduleSrcRoots")
            val lines = file.readLines()
            val startIdx = lines.indexOfFirst { it.trimStart().startsWith(signaturePrefix) }
            assertTrue(startIdx >= 0, "Could not locate '$signaturePrefix' in $relPath")
            val indent = lines[startIdx].takeWhile { it == ' ' }
            val endIdx = (startIdx + 1 until lines.size).firstOrNull { lines[it] == "$indent}" }
                ?: (lines.size - 1)
            val fnLines = endIdx - startIdx + 1
            assertTrue(
                fnLines <= maxLines,
                "Expected $signaturePrefix in $relPath <= $maxLines lines, but was $fnLines",
            )
        }
    }
}
