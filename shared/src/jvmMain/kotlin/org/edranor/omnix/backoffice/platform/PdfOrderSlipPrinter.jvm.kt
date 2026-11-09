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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.printing.PDFPageable
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipGenerator
import java.awt.Color
import java.awt.Desktop
import java.awt.print.PrinterJob
import java.io.File
import javax.print.PrintServiceLookup

class PdfOrderSlipPrinter : DocumentPrinter {

    override suspend fun getAvailablePrinters(): List<String> = withContext(Dispatchers.IO) {
        try {
            PrinterJob.lookupPrintServices().map { it.name }.distinct().sorted()
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun printOrderSlipHtml(html: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val tempFile = File.createTempFile("omnix_order_slip_", ".html")
            tempFile.writeText(html)
            openFileInDesktop(tempFile)
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun generateOrderSlipPdf(
        orderData: OrderSlipData,
        outputPath: String?,
    ): Boolean = printDocumentPdf(orderData, printerName = null, directPrint = false, outputPath = outputPath)

    override suspend fun printDocumentPdf(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
    ): Boolean = printDocumentPdf(orderData, printerName, directPrint, outputPath = null)

    suspend fun printDocumentPdf(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val targetFile = if (!outputPath.isNullOrBlank()) {
                File(outputPath)
            } else {
                File.createTempFile("omnix_order_slip_${orderData.orderRef}_", ".pdf")
            }
            targetFile.parentFile?.mkdirs()

            PDDocument().use { doc ->
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)

                val fontBold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
                val fontRegular = PDType1Font(Standard14Fonts.FontName.HELVETICA)
                val fontOblique = PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE)

                PDPageContentStream(doc, page).use { cs ->
                    val pageWidth = PDRectangle.A4.width
                    val pageHeight = PDRectangle.A4.height
                    val margin = 50f
                    var y = pageHeight - margin

                    // Header: Store Name
                    cs.beginText()
                    cs.setFont(fontBold, 20f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin, y)
                    cs.showText(sanitizeText(orderData.storeName))
                    cs.endText()

                    // Right header: Document Type & Reference
                    val rightHeaderX = pageWidth - margin - 210f
                    val docTitle = if (orderData.isPaid) "PACKING SLIP & INVOICE" else "ORDER & HOLD SLIP"

                    cs.beginText()
                    cs.setFont(fontBold, 13f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(rightHeaderX, y)
                    cs.showText(docTitle)
                    cs.endText()

                    y -= 15f
                    if (!orderData.storeTagline.isNullOrBlank()) {
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(margin, y)
                        cs.showText(sanitizeText(orderData.storeTagline))
                        cs.endText()
                    }

                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(rightHeaderX, y)
                    cs.showText("Order Ref: ${sanitizeText(orderData.orderRef)}")
                    cs.endText()

                    y -= 14f
                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.DARK_GRAY)
                    cs.newLineAtOffset(rightHeaderX, y)
                    cs.showText("Date: ${sanitizeText(orderData.date)}")
                    cs.endText()

                    y -= 14f
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    if (orderData.isPaid) {
                        cs.setNonStrokingColor(Color(0x2E, 0x7D, 0x32)) // Forest Green
                        cs.newLineAtOffset(rightHeaderX, y)
                        cs.showText("STATUS: PAID")
                    } else {
                        cs.setNonStrokingColor(Color(0xD9, 0x77, 0x06)) // Amber
                        cs.newLineAtOffset(rightHeaderX, y)
                        cs.showText("Hold Due: ${sanitizeText(orderData.holdExpiresAt)}")
                    }
                    cs.endText()

                    // Divider line
                    y -= 16f
                    cs.setStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.setLineWidth(1.5f)
                    cs.moveTo(margin, y)
                    cs.lineTo(pageWidth - margin, y)
                    cs.stroke()

                    // Parties section
                    y -= 26f
                    val leftColX = margin
                    val rightColX = pageWidth / 2 + 10f

                    // Buyer / Delivery Address Column
                    cs.beginText()
                    cs.setFont(fontBold, 11f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(leftColX, y)
                    cs.showText(if (orderData.isPaid) "DELIVER TO:" else "BUYER INFORMATION:")
                    cs.endText()

                    // Seller Column
                    cs.beginText()
                    cs.setFont(fontBold, 11f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(rightColX, y)
                    cs.showText(if (orderData.isPaid) "SELLER & DISPATCH DETAILS:" else "SELLER & REMITTANCE DETAILS:")
                    cs.endText()

                    var buyerY = y - 16f
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(leftColX, buyerY)
                    cs.showText(sanitizeText(orderData.buyerName))
                    cs.endText()

                    val buyerAddrLines = splitAddressLines(orderData.buyerPostalAddress)
                    for (line in buyerAddrLines) {
                        if (line.equals(orderData.buyerName.trim(), ignoreCase = true)) continue
                        buyerY -= 13f
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(leftColX, buyerY)
                        cs.showText(sanitizeText(line))
                        cs.endText()
                    }

                    if (!orderData.buyerEmail.isNullOrBlank()) {
                        buyerY -= 13f
                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(leftColX, buyerY)
                        cs.showText(sanitizeText("Email: ${orderData.buyerEmail}"))
                        cs.endText()
                    }

                    var sellerY = y - 16f
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(rightColX, sellerY)
                    cs.showText(sanitizeText(orderData.storeName))
                    cs.endText()

                    val sellerAddrLines = splitAddressLines(orderData.sellerPostalAddress)
                    for (line in sellerAddrLines) {
                        if (line.equals(orderData.storeName.trim(), ignoreCase = true)) continue
                        sellerY -= 13f
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(rightColX, sellerY)
                        cs.showText(sanitizeText(line))
                        cs.endText()
                    }

                    sellerY -= 13f
                    val paymentFormatted = formatPaymentMethod(orderData.paymentMethod, orderData.isPaid)
                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(rightColX, sellerY)
                    cs.showText(sanitizeText("Payment: $paymentFormatted${if (orderData.isPaid) " (Paid)" else ""}"))
                    cs.endText()

                    if (!orderData.deliveryMethod.isNullOrBlank()) {
                        sellerY -= 13f
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(rightColX, sellerY)
                        cs.showText(sanitizeText("Delivery: ${orderData.deliveryMethod}"))
                        cs.endText()
                    }

                    // Advance y past whichever column is taller
                    y = minOf(buyerY, sellerY) - 24f

                    // Item Table Header
                    cs.setNonStrokingColor(Color(0xF0, 0xF4, 0xFA))
                    cs.addRect(margin, y - 6f, pageWidth - margin * 2, 22f)
                    cs.fill()

                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin + 10f, y)
                    cs.showText("SKU")
                    cs.newLineAtOffset(100f, 0f)
                    cs.showText("ITEM DESCRIPTION")
                    cs.newLineAtOffset(pageWidth - margin * 2 - 200f, 0f)
                    cs.showText("AMOUNT")
                    cs.endText()

                    // Item Table Rows
                    val sym = sanitizeCurrency(orderData.currencySymbol)
                    val items = orderData.effectiveLineItems
                    for (item in items) {
                        y -= 24f
                        cs.beginText()
                        cs.setFont(fontBold, 10f)
                        cs.setNonStrokingColor(Color.BLACK)
                        cs.newLineAtOffset(margin + 10f, y)
                        cs.showText(sanitizeText(item.sku))
                        cs.endText()

                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.newLineAtOffset(margin + 110f, y)
                        cs.showText(sanitizeText(item.title.take(50)))
                        cs.endText()

                        val agreedStr = "$sym%.2f".format(item.price)
                        cs.beginText()
                        cs.setFont(fontBold, 10f)
                        cs.newLineAtOffset(pageWidth - margin - 80f, y)
                        cs.showText(sanitizeText(agreedStr))
                        cs.endText()
                    }

                    // Table bottom line
                    y -= 14f
                    cs.setStrokingColor(Color.LIGHT_GRAY)
                    cs.setLineWidth(0.8f)
                    cs.moveTo(margin, y)
                    cs.lineTo(pageWidth - margin, y)
                    cs.stroke()

                    // Totals
                    y -= 20f
                    val totalLabelX = pageWidth - margin - 200f
                    val totalValX = pageWidth - margin - 80f

                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.DARK_GRAY)
                    cs.newLineAtOffset(totalLabelX, y)
                    cs.showText("Postage & Packaging:")
                    cs.newLineAtOffset(totalValX - totalLabelX, 0f)
                    cs.showText("$sym%.2f".format(orderData.postageAmount))
                    cs.endText()

                    if (orderData.showTaxOnSlip) {
                        y -= 16f
                        val taxHeader = if (!orderData.taxLabel.isNullOrBlank()) {
                            "Tax / VAT (${orderData.taxLabel}):"
                        } else {
                            "Tax / VAT:"
                        }
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(totalLabelX, y)
                        cs.showText(sanitizeText(taxHeader))
                        cs.newLineAtOffset(totalValX - totalLabelX, 0f)
                        cs.showText("$sym%.2f".format(orderData.taxAmount))
                        cs.endText()
                    }

                    y -= 18f
                    cs.beginText()
                    cs.setFont(fontBold, 12f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(totalLabelX, y)
                    cs.showText(if (orderData.isPaid) "Total Paid:" else "Total Due:")
                    cs.newLineAtOffset(totalValX - totalLabelX, 0f)
                    cs.showText("$sym%.2f".format(orderData.totalAmount))
                    cs.endText()

                    // Instructions Box
                    y -= 40f
                    val boxHeight = 52f
                    cs.setNonStrokingColor(Color(0xF8, 0xFA, 0xFD))
                    cs.addRect(margin, y - boxHeight + 10f, pageWidth - margin * 2, boxHeight)
                    cs.fill()
                    cs.setStrokingColor(if (orderData.isPaid) Color(0x2E, 0x7D, 0x32) else Color(0x19, 0x76, 0xD2))
                    cs.setLineWidth(3f)
                    cs.moveTo(margin, y - boxHeight + 10f)
                    cs.lineTo(margin, y + 10f)
                    cs.stroke()

                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin + 12f, y - 4f)
                    cs.showText(if (orderData.isPaid) "DISPATCH & FULFILLMENT INFORMATION:" else "PAYMENT & HOLD INSTRUCTIONS:")
                    cs.endText()

                    if (orderData.isPaid) {
                        val pMethod = formatPaymentMethod(orderData.paymentMethod, true)
                        val deliv = orderData.deliveryMethod ?: "Standard Post"
                        val customReturns = OrderSlipGenerator.interpolateSlipText(orderData.packingSlipFooterNote, orderData)?.takeIf { it.isNotBlank() }
                            ?: "Inspection: Returns accepted in original condition within 14 days of receipt."
                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(margin + 12f, y - 18f)
                        cs.showText(sanitizeText("Payment received with thanks via $pMethod. Dispatched via $deliv to the address above."))
                        cs.newLineAtOffset(0f, -12f)
                        cs.showText(sanitizeText("$customReturns Quote ref: ${orderData.orderRef}."))
                        cs.endText()
                    } else {
                        val interpolatedInstructions = OrderSlipGenerator.interpolateSlipText(orderData.sellerPaymentInstructions, orderData)
                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(margin + 12f, y - 18f)
                        cs.showText(sanitizeText("Please quote reference ${orderData.orderRef}. Payment due by ${orderData.holdExpiresAt}."))
                        cs.newLineAtOffset(0f, -12f)
                        cs.showText(sanitizeText(interpolatedInstructions ?: "Please make cheques payable to seller."))
                        cs.endText()
                    }

                    // Bottom Section: Paid Confirmation or Unpaid Remittance Tear-off
                    val showRemittance = !orderData.isPaid || !orderData.packingSlipRemittanceForHoldsOnly
                    if (!showRemittance) {
                        val footerY = 70f
                        cs.setStrokingColor(Color.LIGHT_GRAY)
                        cs.setLineWidth(1f)
                        cs.moveTo(margin, footerY + 25f)
                        cs.lineTo(pageWidth - margin, footerY + 25f)
                        cs.stroke()

                        cs.beginText()
                        cs.setFont(fontBold, 10f)
                        cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                        cs.newLineAtOffset(margin, footerY + 10f)
                        cs.showText("Thank you for your order with ${sanitizeText(orderData.storeName)}!")
                        cs.endText()

                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(margin, footerY - 4f)
                        cs.showText(sanitizeText("Order Ref: ${orderData.orderRef}  •  Date: ${orderData.date}  •  Items: ${orderData.effectiveLineItems.size}  •  Total: $sym%.2f".format(orderData.totalAmount)))
                        cs.endText()
                    } else {
                        val cutY = 120f
                        cs.setStrokingColor(Color.GRAY)
                        cs.setLineDashPattern(floatArrayOf(4f, 4f), 0f)
                        cs.setLineWidth(1f)
                        cs.moveTo(margin, cutY)
                        cs.lineTo(pageWidth - margin, cutY)
                        cs.stroke()

                        cs.beginText()
                        cs.setFont(fontOblique, 8f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(pageWidth / 2 - 120f, cutY + 6f)
                        cs.showText("--- Please detach and enclose this slip with your payment ---")
                        cs.endText()

                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.BLACK)
                        cs.newLineAtOffset(margin, cutY - 25f)
                        cs.showText(sanitizeText("Order Ref: ${orderData.orderRef}  -  SKU: ${orderData.sku}  -  Buyer: ${orderData.buyerName}"))
                        cs.newLineAtOffset(0f, -14f)
                        cs.showText(sanitizeText("Total Due: $sym%.2f  -  Method: ${formatPaymentMethod(orderData.paymentMethod, false)}".format(orderData.totalAmount)))
                        cs.endText()
                    }
                }

                doc.save(targetFile)
            }

            if (directPrint) {
                printPdfFile(targetFile, printerName)
            } else {
                openFileInDesktop(targetFile)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun printShippingLabel(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val targetFile = if (!outputPath.isNullOrBlank()) {
                File(outputPath)
            } else {
                File.createTempFile("omnix_shipping_label_${orderData.orderRef}_", ".pdf")
            }
            targetFile.parentFile?.mkdirs()

            PDDocument().use { doc ->
                // Standard 4x6 inch label: 288 x 432 pt
                val labelWidth = 288f
                val labelHeight = 432f
                val page = PDPage(PDRectangle(labelWidth, labelHeight))
                doc.addPage(page)

                val fontBold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
                val fontRegular = PDType1Font(Standard14Fonts.FontName.HELVETICA)
                val fontOblique = PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE)

                PDPageContentStream(doc, page).use { cs ->
                    val margin = 20f
                    var y = labelHeight - margin

                    // Top return address banner (small)
                    if (orderData.returnAddressEnabled) {
                        cs.beginText()
                        cs.setFont(fontOblique, 8f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(margin, y)
                        cs.showText("If undelivered, return to: ${sanitizeText(orderData.storeName)}")
                        cs.endText()

                        y -= 10f
                        val sellerLines = splitAddressLines(orderData.sellerPostalAddress)
                        val returnAddrSummary = if (sellerLines.isNotEmpty()) sellerLines.joinToString(", ") else "United Kingdom"
                        cs.beginText()
                        cs.setFont(fontRegular, 8f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(margin, y)
                        cs.showText(sanitizeText(returnAddrSummary.take(50)))
                        cs.endText()

                        // Divider
                        y -= 12f
                        cs.setStrokingColor(Color.LIGHT_GRAY)
                        cs.setLineWidth(1f)
                        cs.moveTo(margin, y)
                        cs.lineTo(labelWidth - margin, y)
                        cs.stroke()
                    }

                    // Shipping service badge
                    y -= if (orderData.returnAddressEnabled) 22f else 10f
                    val service = orderData.deliveryMethod?.takeIf { it.isNotBlank() } ?: "Royal Mail 1st Class"
                    cs.setNonStrokingColor(Color(0xF0, 0xF4, 0xFA))
                    cs.addRect(margin, y - 6f, labelWidth - margin * 2, 22f)
                    cs.fill()

                    cs.beginText()
                    cs.setFont(fontBold, 11f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin + 8f, y)
                    cs.showText(sanitizeText(service.take(36)))
                    cs.endText()

                    // DELIVER TO Section (Main body)
                    y -= 32f
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color.GRAY)
                    cs.newLineAtOffset(margin + 4f, y)
                    cs.showText("DELIVER TO:")
                    cs.endText()

                    y -= 20f
                    cs.beginText()
                    cs.setFont(fontBold, 14f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(margin + 4f, y)
                    cs.showText(sanitizeText(orderData.buyerName))
                    cs.endText()

                    val buyerLines = splitAddressLines(orderData.buyerPostalAddress)
                    for (line in buyerLines) {
                        if (line.equals(orderData.buyerName.trim(), ignoreCase = true)) continue
                        y -= 18f
                        cs.beginText()
                        val isPostcode = line.matches(Regex("^[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}$", RegexOption.IGNORE_CASE))
                        cs.setFont(if (isPostcode) fontBold else fontRegular, if (isPostcode) 14f else 13f)
                        cs.setNonStrokingColor(Color.BLACK)
                        cs.newLineAtOffset(margin + 4f, y)
                        cs.showText(sanitizeText(line))
                        cs.endText()
                    }

                    // Optional Custom Advisory / Footer Note (e.g. FRAGILE - PLEASE DO NOT BEND)
                    val bottomY = 40f
                    val advisory = orderData.shippingLabelFooterNote?.trim()
                    if (!advisory.isNullOrBlank()) {
                        cs.beginText()
                        cs.setFont(fontBold, 9f)
                        cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                        cs.newLineAtOffset(margin, bottomY + 36f)
                        cs.showText(sanitizeText(advisory.take(45)))
                        cs.endText()
                    }

                    // Bottom info block: Order Ref & Date
                    if (orderData.shippingLabelPrintOrderRef) {
                        cs.setStrokingColor(Color.BLACK)
                        cs.setLineWidth(1.5f)
                        cs.moveTo(margin, bottomY + 28f)
                        cs.lineTo(labelWidth - margin, bottomY + 28f)
                        cs.stroke()

                        cs.beginText()
                        cs.setFont(fontBold, 11f)
                        cs.setNonStrokingColor(Color.BLACK)
                        cs.newLineAtOffset(margin, bottomY + 12f)
                        cs.showText("ORDER REF: ${sanitizeText(orderData.orderRef)}")
                        cs.endText()

                        cs.beginText()
                        cs.setFont(fontRegular, 9f)
                        cs.setNonStrokingColor(Color.DARK_GRAY)
                        cs.newLineAtOffset(margin, bottomY - 2f)
                        cs.showText(sanitizeText("Date: ${orderData.date}   |   Items: ${orderData.effectiveLineItems.size}"))
                        cs.endText()
                    }
                }

                doc.save(targetFile)
            }

            if (directPrint) {
                printPdfFile(targetFile, printerName)
            } else {
                openFileInDesktop(targetFile)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun printTestPage(printerName: String?, labelMode: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val targetFile = File.createTempFile("omnix_print_test_", ".pdf")
            PDDocument().use { doc ->
                val pageSize = if (labelMode) PDRectangle(288f, 432f) else PDRectangle.A4
                val page = PDPage(pageSize)
                doc.addPage(page)

                val fontBold = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
                val fontRegular = PDType1Font(Standard14Fonts.FontName.HELVETICA)

                PDPageContentStream(doc, page).use { cs ->
                    val margin = 30f
                    var y = pageSize.height - margin

                    cs.beginText()
                    cs.setFont(fontBold, if (labelMode) 14f else 18f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin, y)
                    cs.showText("OMNIX BACKOFFICE PRINT TEST")
                    cs.endText()

                    y -= 25f
                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.DARK_GRAY)
                    cs.newLineAtOffset(margin, y)
                    cs.showText("Target: ${sanitizeText(printerName ?: "System Default")}")
                    cs.newLineAtOffset(0f, -16f)
                    cs.showText("Type: ${if (labelMode) "Label (4x6 / Shipping)" else "Document (A4 / Letter)"}")
                    cs.newLineAtOffset(0f, -16f)
                    cs.showText("Status: OK - Test pattern rendered successfully.")
                    cs.endText()

                    // Box test border
                    cs.setStrokingColor(Color.GRAY)
                    cs.setLineWidth(1f)
                    cs.addRect(margin, margin, pageSize.width - margin * 2, pageSize.height - margin * 2)
                    cs.stroke()
                }
                doc.save(targetFile)
            }

            if (!printerName.isNullOrBlank() && printerName != "PDF_VIEWER") {
                printPdfFile(targetFile, printerName)
            } else {
                openFileInDesktop(targetFile)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun printPdfFile(file: File, printerName: String?): Boolean {
        return try {
            val job = PrinterJob.getPrinterJob()
            val services = PrinterJob.lookupPrintServices()
            val service = if (!printerName.isNullOrBlank() && printerName != "SYSTEM_DEFAULT") {
                services.firstOrNull { it.name.equals(printerName, ignoreCase = true) }
            } else {
                PrintServiceLookup.lookupDefaultPrintService() ?: services.firstOrNull()
            }

            if (service != null) {
                job.printService = service
                Loader.loadPDF(file).use { doc ->
                    job.setPageable(PDFPageable(doc))
                    job.print()
                }
                true
            } else {
                openFileInDesktop(file)
            }
        } catch (_: Exception) {
            // Fallback to desktop viewer if direct spooling fails
            openFileInDesktop(file)
        }
    }

    private fun openFileInDesktop(file: File): Boolean {
        if (java.awt.GraphicsEnvironment.isHeadless() || System.getProperty("omnix.test.mode") == "true") return true
        return try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file)
                true
            } else {
                ProcessBuilder("xdg-open", file.absolutePath)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                true
            }
        } catch (_: Exception) {
            try {
                ProcessBuilder("xdg-open", file.absolutePath)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun sanitizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        return input
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2022', '-')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace('\u2702', ' ')
            .map { ch ->
                if (ch.code in 32..126 || ch.code in 160..255) ch else '?'
            }
            .joinToString("")
    }

    private fun sanitizeCurrency(sym: String?): String {
        if (sym.isNullOrBlank()) return "GBP "
        return when (sym.trim()) {
            "£" -> "£"
            "$" -> "$"
            "€" -> "EUR "
            else -> sanitizeText(sym)
        }
    }

    private fun splitAddressLines(address: String?): List<String> {
        if (address.isNullOrBlank()) return emptyList()
        val rawLines = if (address.contains('\n')) {
            address.lines()
        } else {
            address.split(",")
        }
        return rawLines.map { it.trim() }.filter { it.isNotBlank() }
    }

    private fun formatPaymentMethod(method: String, isPaid: Boolean): String {
        val upper = method.trim().uppercase()
        return when {
            upper == "PAYPAL_INVOICE" -> if (isPaid) "PayPal" else "PayPal (Invoice Request)"
            upper == "PAYPAL" -> "PayPal"
            upper in listOf("STRIPE", "CARD") -> "Card Payment (Stripe)"
            upper == "CHEQUE" -> "Cheque"
            upper == "POSTAL_ORDER" -> "Postal Order"
            upper in listOf("BACS", "BANK_TRANSFER") -> "BACS Bank Transfer"
            upper == "CASH" -> "Cash"
            else -> method.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
        }
    }
}
