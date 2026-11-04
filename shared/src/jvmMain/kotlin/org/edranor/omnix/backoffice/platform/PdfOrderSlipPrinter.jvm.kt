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
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import java.awt.Color
import java.awt.Desktop
import java.io.File

class PdfOrderSlipPrinter : DocumentPrinter {

    override suspend fun printOrderSlipHtml(html: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val tempFile = File.createTempFile("omnix_order_slip_", ".html")
            tempFile.writeText(html)
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(tempFile.toURI())
                true
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(tempFile)
                true
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun generateOrderSlipPdf(
        orderData: OrderSlipData,
        outputPath: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val targetFile = if (!outputPath.isNullOrBlank()) {
                File(outputPath)
            } else {
                File.createTempFile("omnix_order_slip_${orderData.reservationId}_", ".pdf")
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
                    cs.showText(orderData.storeName)
                    cs.endText()

                    // Right header: Title
                    cs.beginText()
                    cs.setFont(fontBold, 14f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(pageWidth - margin - 220f, y)
                    cs.showText("SPECIMEN ORDER / HOLD")
                    cs.endText()

                    y -= 16f
                    if (!orderData.storeTagline.isNullOrBlank()) {
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.setNonStrokingColor(Color.GRAY)
                        cs.newLineAtOffset(margin, y)
                        cs.showText(orderData.storeTagline)
                        cs.endText()
                    }

                    // Order Reference & Date
                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.DARK_GRAY)
                    cs.newLineAtOffset(pageWidth - margin - 220f, y)
                    cs.showText("Ref: ${orderData.reservationId}  •  ${orderData.date}")
                    cs.endText()

                    // Divider line
                    y -= 20f
                    cs.setStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.setLineWidth(1.5f)
                    cs.moveTo(margin, y)
                    cs.lineTo(pageWidth - margin, y)
                    cs.stroke()

                    // Parties section
                    y -= 30f
                    val leftColX = margin
                    val rightColX = pageWidth / 2 + 10f

                    // Buyer box
                    cs.beginText()
                    cs.setFont(fontBold, 11f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(leftColX, y)
                    cs.showText("BUYER INFORMATION")
                    cs.endText()

                    cs.beginText()
                    cs.setFont(fontBold, 11f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(rightColX, y)
                    cs.showText("SELLER / REMITTANCE DETAILS")
                    cs.endText()

                    y -= 16f
                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(leftColX, y)
                    cs.showText("Name: ${orderData.buyerName}")
                    cs.endText()

                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(rightColX, y)
                    cs.showText(orderData.storeName)
                    cs.endText()

                    y -= 14f
                    if (!orderData.buyerEmail.isNullOrBlank()) {
                        cs.beginText()
                        cs.setFont(fontRegular, 10f)
                        cs.newLineAtOffset(leftColX, y)
                        cs.showText("Email: ${orderData.buyerEmail}")
                        cs.endText()
                    }

                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.newLineAtOffset(rightColX, y)
                    cs.showText("Payment: ${orderData.paymentMethod}")
                    cs.endText()

                    // Item Table Header
                    y -= 40f
                    cs.setNonStrokingColor(Color(0xF0, 0xF4, 0xFA))
                    cs.addRect(margin, y - 6f, pageWidth - margin * 2, 22f)
                    cs.fill()

                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin + 10f, y)
                    cs.showText("SKU")
                    cs.newLineAtOffset(100f, 0f)
                    cs.showText("DESCRIPTION")
                    cs.newLineAtOffset(pageWidth - margin * 2 - 200f, 0f)
                    cs.showText("AMOUNT")
                    cs.endText()

                    // Item Table Row
                    y -= 24f
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(margin + 10f, y)
                    cs.showText(orderData.sku)
                    cs.endText()

                    cs.beginText()
                    cs.setFont(fontRegular, 10f)
                    cs.newLineAtOffset(margin + 110f, y)
                    cs.showText(orderData.specimenTitle.take(50))
                    cs.endText()

                    val sym = orderData.currencySymbol
                    val agreedStr = "$sym%.2f".format(orderData.agreedPrice)
                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.newLineAtOffset(pageWidth - margin - 80f, y)
                    cs.showText(agreedStr)
                    cs.endText()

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

                    y -= 18f
                    cs.beginText()
                    cs.setFont(fontBold, 12f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(totalLabelX, y)
                    cs.showText("Total Due:")
                    cs.newLineAtOffset(totalValX - totalLabelX, 0f)
                    cs.showText("$sym%.2f".format(orderData.totalAmount))
                    cs.endText()

                    // Instructions
                    y -= 45f
                    cs.setNonStrokingColor(Color(0xF8, 0xFA, 0xFD))
                    cs.addRect(margin, y - 40f, pageWidth - margin * 2, 50f)
                    cs.fill()
                    cs.setStrokingColor(Color(0x19, 0x76, 0xD2))
                    cs.setLineWidth(3f)
                    cs.moveTo(margin, y - 40f)
                    cs.lineTo(margin, y + 10f)
                    cs.stroke()

                    cs.beginText()
                    cs.setFont(fontBold, 10f)
                    cs.setNonStrokingColor(Color(0x04, 0x1E, 0x49))
                    cs.newLineAtOffset(margin + 12f, y - 6f)
                    cs.showText("PAYMENT & DISPATCH INSTRUCTIONS:")
                    cs.endText()

                    cs.beginText()
                    cs.setFont(fontRegular, 9f)
                    cs.setNonStrokingColor(Color.DARK_GRAY)
                    cs.newLineAtOffset(margin + 12f, y - 22f)
                    cs.showText("Please quote reference ${orderData.reservationId}. Hold expires on ${orderData.holdExpiresAt}.")
                    cs.endText()

                    // Remittance slip at bottom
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
                    cs.showText("✂  Please detach and enclose this slip with your payment  ✂")
                    cs.endText()

                    cs.beginText()
                    cs.setFont(fontRegular, 9f)
                    cs.setNonStrokingColor(Color.BLACK)
                    cs.newLineAtOffset(margin, cutY - 25f)
                    cs.showText("Hold Ref: ${orderData.reservationId}  •  SKU: ${orderData.sku}  •  Buyer: ${orderData.buyerName}")
                    cs.newLineAtOffset(0f, -14f)
                    cs.showText("Amount Due: $sym%.2f".format(orderData.totalAmount))
                    cs.endText()
                }

                doc.save(targetFile)
            }

            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(targetFile)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
