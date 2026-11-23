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

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import java.awt.Color

internal object PdfInvoiceAndSlipRenderer {

    fun renderOrderSlipOrInvoice(doc: PDDocument, orderData: OrderSlipData) {
        val fonts = PdfFonts()
        PaginatedPdfWriter(doc, PDRectangle.A4, margin = 50f).use { w ->
            val docTitle = when {
                orderData.isInvoice -> "COMMERCIAL INVOICE"
                orderData.isPaid -> "PACKING SLIP & INVOICE"
                else -> "ORDER & HOLD SLIP"
            }
            val sym = PdfTextUtils.sanitizeCurrency(orderData.currencySymbol)
            val showInstructions = orderData.isInvoice || !orderData.isPaid
            val showRemittance = !orderData.isPaid || !orderData.packingSlipRemittanceForHoldsOnly

            drawDocumentHeader(w, fonts, orderData, docTitle)
            drawPartiesSection(w, fonts, orderData)
            drawLineItemsSection(w, fonts, orderData, docTitle, sym)
            drawTotalsAndInstructionsSection(w, fonts, orderData, docTitle, sym, showInstructions, showRemittance)
            drawBottomFooterOrRemittance(w, fonts, orderData, sym, showRemittance)
        }
    }

    private fun drawDocumentHeader(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
        docTitle: String,
    ) {
        val rightHeaderX = w.pageWidth - w.margin - 210f
        w.drawText(orderData.storeName, w.margin, w.y, fonts.bold, 20f, PdfColors.NAVY)
        w.drawText(docTitle, rightHeaderX, w.y, fonts.bold, 13f, PdfColors.NAVY)

        w.y -= 15f
        orderData.storeTagline?.takeIf { it.isNotBlank() }?.let { tagline ->
            w.drawText(tagline, w.margin, w.y, fonts.regular, 10f, Color.GRAY)
        }
        val refLabel = if (orderData.isInvoice) {
            "Invoice No: ${orderData.invoiceNumber ?: "INV-${orderData.orderRef}"}"
        } else {
            "Order Ref: ${orderData.orderRef}"
        }
        w.drawText(refLabel, rightHeaderX, w.y, fonts.bold, 10f, Color.BLACK)

        w.y -= 14f
        val dateLabel = if (orderData.isInvoice) {
            "Invoice Date: ${orderData.invoiceDate ?: orderData.date}"
        } else {
            "Date: ${orderData.date}"
        }
        w.drawText(dateLabel, rightHeaderX, w.y, fonts.regular, 10f, Color.DARK_GRAY)

        w.y -= 14f
        when {
            orderData.isPaid -> w.drawText("STATUS: PAID", rightHeaderX, w.y, fonts.bold, 10f, PdfColors.FOREST_GREEN)
            orderData.isInvoice -> w.drawText("Payment Due: ${orderData.invoiceDueDate ?: orderData.holdExpiresAt}", rightHeaderX, w.y, fonts.bold, 10f, PdfColors.NAVY)
            else -> w.drawText("Hold Due: ${orderData.holdExpiresAt}", rightHeaderX, w.y, fonts.bold, 10f, PdfColors.AMBER)
        }

        w.y -= 16f
        w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, PdfColors.NAVY, 1.5f)
    }

    private fun drawPartiesSection(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
    ) {
        w.y -= 26f
        val leftColX = w.margin
        val rightColX = w.pageWidth / 2f + 10f

        w.drawText(if (orderData.isPaid) "DELIVER TO:" else "BUYER INFORMATION:", leftColX, w.y, fonts.bold, 11f, PdfColors.NAVY)
        w.drawText(if (orderData.isPaid) "SELLER & DISPATCH DETAILS:" else "SELLER & REMITTANCE DETAILS:", rightColX, w.y, fonts.bold, 11f, PdfColors.NAVY)

        var buyerY = w.y - 16f
        w.drawText(orderData.buyerName, leftColX, buyerY, fonts.bold, 10f, Color.BLACK)
        for (line in PdfTextUtils.splitAddressLines(orderData.buyerPostalAddress)) {
            if (line.equals(orderData.buyerName.trim(), ignoreCase = true)) continue
            buyerY -= 13f
            w.drawText(line, leftColX, buyerY, fonts.regular, 10f, Color.DARK_GRAY)
        }
        if (!orderData.buyerEmail.isNullOrBlank()) {
            buyerY -= 13f
            w.drawText("Email: ${orderData.buyerEmail}", leftColX, buyerY, fonts.regular, 9f, Color.GRAY)
        }

        var sellerY = w.y - 16f
        w.drawText(orderData.storeName, rightColX, sellerY, fonts.bold, 10f, Color.BLACK)
        for (line in PdfTextUtils.splitAddressLines(orderData.sellerPostalAddress)) {
            if (line.equals(orderData.storeName.trim(), ignoreCase = true)) continue
            sellerY -= 13f
            w.drawText(line, rightColX, sellerY, fonts.regular, 10f, Color.DARK_GRAY)
        }
        sellerY -= 13f
        val paymentFormatted = PdfTextUtils.formatPaymentMethod(orderData.paymentMethod, orderData.isPaid)
        w.drawText("Payment: $paymentFormatted${if (orderData.isPaid) " (Paid)" else ""}", rightColX, sellerY, fonts.regular, 10f, Color.BLACK)
        if (!orderData.deliveryMethod.isNullOrBlank()) {
            sellerY -= 13f
            w.drawText("Delivery: ${orderData.deliveryMethod}", rightColX, sellerY, fonts.regular, 10f, Color.DARK_GRAY)
        }

        w.y = minOf(buyerY, sellerY) - 24f
    }

    private fun drawItemsTableHeader(writer: PaginatedPdfWriter, fonts: PdfFonts) {
        writer.fillRect(writer.margin, writer.y - 6f, writer.contentWidth, 22f, PdfColors.BLUE_TINT)
        writer.drawText("SKU", writer.margin + 10f, writer.y, fonts.bold, 10f, PdfColors.NAVY)
        writer.drawText("ITEM DESCRIPTION", writer.margin + 110f, writer.y, fonts.bold, 10f, PdfColors.NAVY)
        writer.drawText("AMOUNT", writer.pageWidth - writer.margin - 90f, writer.y, fonts.bold, 10f, PdfColors.NAVY)
    }

    private fun drawLineItemsSection(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
        docTitle: String,
        sym: String,
    ) {
        drawItemsTableHeader(w, fonts)
        for (item in orderData.effectiveLineItems) {
            w.ensureSpace(requiredHeight = 26f, minBottomY = 60f) { writer ->
                writer.drawText(
                    "${orderData.storeName} — $docTitle (${orderData.orderRef}) — Page ${writer.pageNumber}",
                    writer.margin,
                    writer.y,
                    fonts.bold,
                    10f,
                    PdfColors.NAVY,
                )
                writer.y -= 10f
                writer.drawLine(writer.margin, writer.y, writer.pageWidth - writer.margin, writer.y, PdfColors.NAVY, 1f)
                writer.y -= 24f
                drawItemsTableHeader(writer, fonts)
            }
            w.y -= 24f
            w.drawText(item.sku, w.margin + 10f, w.y, fonts.bold, 10f, Color.BLACK)
            w.drawText(item.title.take(50), w.margin + 110f, w.y, fonts.regular, 10f, Color.BLACK)
            w.drawText("$sym%.2f".format(item.price), w.pageWidth - w.margin - 80f, w.y, fonts.bold, 10f, Color.BLACK)
        }
    }

    private fun drawTotalsAndInstructionsSection(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
        docTitle: String,
        sym: String,
        showInstructions: Boolean,
        showRemittance: Boolean,
    ) {
        val totalsAndInstructionsHeight = 76f + (if (orderData.showTaxOnSlip) 16f else 0f) + (if (showInstructions) 105f else 0f)
        val footerReservedHeight = if (showRemittance) 130f else 65f

        w.ensureSpace(requiredHeight = totalsAndInstructionsHeight, minBottomY = footerReservedHeight) {
            it.drawText(
                "${orderData.storeName} — $docTitle (${orderData.orderRef}) — Page ${it.pageNumber}",
                it.margin,
                it.y,
                fonts.bold,
                10f,
                PdfColors.NAVY,
            )
            it.y -= 14f
        }

        w.y -= 14f
        w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, Color.LIGHT_GRAY, 0.8f)

        val totalLabelX = w.pageWidth - w.margin - 200f
        val totalValX = w.pageWidth - w.margin - 80f

        w.y -= 20f
        w.drawText("Postage & Packaging:", totalLabelX, w.y, fonts.regular, 10f, Color.DARK_GRAY)
        w.drawText("$sym%.2f".format(orderData.postageAmount), totalValX, w.y, fonts.regular, 10f, Color.DARK_GRAY)

        if (orderData.showTaxOnSlip) {
            w.y -= 16f
            val taxHeader = if (!orderData.taxLabel.isNullOrBlank()) "Tax / VAT (${orderData.taxLabel}):" else "Tax / VAT:"
            w.drawText(taxHeader, totalLabelX, w.y, fonts.regular, 10f, Color.DARK_GRAY)
            w.drawText("$sym%.2f".format(orderData.taxAmount), totalValX, w.y, fonts.regular, 10f, Color.DARK_GRAY)
        }

        w.y -= 18f
        w.drawText(if (orderData.isPaid) "Total Paid:" else "Total Due:", totalLabelX, w.y, fonts.bold, 12f, PdfColors.NAVY)
        w.drawText("$sym%.2f".format(orderData.totalAmount), totalValX, w.y, fonts.bold, 12f, PdfColors.NAVY)

        if (showInstructions) {
            drawPaymentInstructionsBox(w, fonts, orderData)
        }
    }

    private fun drawPaymentInstructionsBox(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
    ) {
        w.y -= 38f
        val hasBank = !orderData.bankDetails.isNullOrBlank()
        val boxHeight = if (hasBank) 68f else 52f
        w.fillRect(w.margin, w.y - boxHeight + 10f, w.contentWidth, boxHeight, PdfColors.INSTRUCTIONS_BG)
        w.drawLine(w.margin, w.y - boxHeight + 10f, w.margin, w.y + 10f, PdfColors.INSTRUCTIONS_ACCENT, 3f)

        w.drawText(
            if (orderData.isInvoice) "PAYMENT & BANK REMITTANCE INSTRUCTIONS:" else "PAYMENT & HOLD INSTRUCTIONS:",
            w.margin + 12f,
            w.y - 4f,
            fonts.bold,
            10f,
            PdfColors.NAVY,
        )

        val refToQuote = orderData.invoiceNumber ?: orderData.orderRef
        val dueStr = orderData.invoiceDueDate ?: orderData.holdExpiresAt
        w.drawText("Please quote reference $refToQuote. Payment due by $dueStr.", w.margin + 12f, w.y - 18f, fonts.regular, 9f, Color.DARK_GRAY)

        val secondLine = if (hasBank) {
            orderData.bankDetails.orEmpty()
        } else {
            OrderSlipGenerator.interpolateSlipText(orderData.sellerPaymentInstructions, orderData)
                ?: "Please make payment payable to seller."
        }
        w.drawText(secondLine, w.margin + 12f, w.y - 30f, fonts.regular, 9f, Color.DARK_GRAY)

        orderData.invoiceFooterNote?.takeIf { it.isNotBlank() }?.let { footerNote ->
            w.drawText(footerNote, w.margin + 12f, w.y - 42f, fonts.oblique, 8.5f, Color.DARK_GRAY)
        }
        w.y -= boxHeight
    }

    private fun drawBottomFooterOrRemittance(
        w: PaginatedPdfWriter,
        fonts: PdfFonts,
        orderData: OrderSlipData,
        sym: String,
        showRemittance: Boolean,
    ) {
        if (!showRemittance) {
            val footerY = minOf(w.y - 30f, 70f).coerceAtLeast(50f)
            w.drawLine(w.margin, footerY + 25f, w.pageWidth - w.margin, footerY + 25f, Color.LIGHT_GRAY, 1f)
            w.drawText("Thank you for your order with ${orderData.storeName}!", w.margin, footerY + 10f, fonts.bold, 10f, PdfColors.NAVY)
        } else {
            val cutY = minOf(w.y - 25f, 120f).coerceAtLeast(75f)
            w.drawLine(w.margin, cutY, w.pageWidth - w.margin, cutY, Color.GRAY, 1f, dashed = true)
            w.drawText("--- Please detach and enclose this slip with your payment ---", w.pageWidth / 2f - 120f, cutY + 6f, fonts.oblique, 8f, Color.GRAY)
            w.drawText("Order Ref: ${orderData.orderRef}  -  SKU: ${orderData.sku}  -  Buyer: ${orderData.buyerName}", w.margin, cutY - 25f, fonts.regular, 9f, Color.BLACK)
            w.drawText("Total Due: $sym%.2f  -  Method: ${PdfTextUtils.formatPaymentMethod(orderData.paymentMethod, false)}".format(orderData.totalAmount), w.margin, cutY - 39f, fonts.regular, 9f, Color.BLACK)
        }
    }
}
