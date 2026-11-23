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
import org.edranor.omnix.backoffice.storefront.data.MerchantDefaults
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import java.awt.Color
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal object PdfPickingListRenderer {

    fun renderSinglePickingList(doc: PDDocument, orderData: OrderSlipData) {
        val fonts = PdfFonts()
        PaginatedPdfWriter(doc, PDRectangle.A4, margin = 45f).use { w ->
            val rightHeaderX = w.pageWidth - w.margin - 220f

            // Page 1 header
            w.drawText(orderData.storeName, w.margin, w.y, fonts.bold, 18f, PdfColors.NAVY)
            w.drawText("ORDER PICKING LIST", rightHeaderX, w.y, fonts.bold, 14f, PdfColors.NAVY)

            w.y -= 15f
            w.drawText("Warehouse & Cabinet Retrieval Sheet", w.margin, w.y, fonts.regular, 9.5f, Color.GRAY)
            w.drawText("Order Ref: ${orderData.orderRef}", rightHeaderX, w.y, fonts.bold, 10f, Color.BLACK)

            w.y -= 14f
            w.drawText("Date: ${orderData.date}", rightHeaderX, w.y, fonts.regular, 10f, Color.DARK_GRAY)

            w.y -= 14f
            w.drawText("Delivery: ${orderData.deliveryMethod ?: "Standard Post"}", rightHeaderX, w.y, fonts.regular, 10f, Color.DARK_GRAY)

            w.y -= 16f
            w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, PdfColors.NAVY, 1.5f)

            // Meta Summary Bar
            w.y -= 22f
            w.fillRect(w.margin, w.y - 6f, w.contentWidth, 24f, PdfColors.SURFACE_TINT)
            w.strokeRect(w.margin, w.y - 6f, w.contentWidth, 24f, PdfColors.BORDER_SUBTLE, 0.8f)

            w.drawText("Buyer: ${orderData.buyerName.take(28)}", w.margin + 10f, w.y + 2f, fonts.bold, 10f, Color.BLACK)
            w.drawText("Items to Pick: ${orderData.effectiveLineItems.size}", w.margin + 230f, w.y + 2f, fonts.bold, 10f, Color.BLACK)
            w.drawText("Status: ${if (orderData.isPaid) "PAID" else "ON HOLD"}", w.margin + 380f, w.y + 2f, fonts.bold, 10f, Color.BLACK)

            fun drawTableHeader(writer: PaginatedPdfWriter) {
                writer.y -= 24f
                writer.fillRect(writer.margin, writer.y - 6f, writer.contentWidth, 22f, PdfColors.TABLE_HEADER_BG)
                writer.drawText("PICK", writer.margin + 8f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
                writer.drawText("STORAGE LOCATION", writer.margin + 43f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
                writer.drawText("SKU", writer.margin + 188f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
                writer.drawText("ITEM DESCRIPTION", writer.margin + 273f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
                writer.drawText("GRADE", writer.margin + 453f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
                writer.drawText("QTY", writer.margin + 508f, writer.y, fonts.bold, 9.5f, PdfColors.NAVY)
            }

            fun drawContinuationHeader(writer: PaginatedPdfWriter) {
                writer.drawText(
                    "${orderData.storeName} — ORDER PICKING LIST (${orderData.orderRef}) — Page ${writer.pageNumber}",
                    writer.margin,
                    writer.y,
                    fonts.bold,
                    10.5f,
                    PdfColors.NAVY,
                )
                writer.y -= 10f
                writer.drawLine(writer.margin, writer.y, writer.pageWidth - writer.margin, writer.y, PdfColors.NAVY, 1f)
                drawTableHeader(writer)
            }

            drawTableHeader(w)

            val sortedItems = orderData.effectiveLineItems.sortedBy { it.storageLocation ?: "ZZZ" }
            for (item in sortedItems) {
                w.ensureSpace(requiredHeight = 28f, minBottomY = 65f) { drawContinuationHeader(it) }
                w.y -= 24f

                w.strokeRect(w.margin + 12f, w.y - 1f, 11f, 11f, PdfColors.SLATE_MUTED, 1f)

                val loc = item.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified"
                w.drawText(loc.take(22), w.margin + 43f, w.y, fonts.bold, 9.5f, PdfColors.SLATE_DARK)
                w.drawText(item.sku, w.margin + 188f, w.y, fonts.bold, 9.5f, Color.BLACK)
                w.drawText(item.title.take(36), w.margin + 273f, w.y, fonts.regular, 9.5f, Color.BLACK)
                w.drawText(item.conditionGrade?.take(10) ?: "-", w.margin + 453f, w.y, fonts.regular, 9f, Color.DARK_GRAY)
                w.drawText("1", w.margin + 508f, w.y, fonts.bold, 9.5f, Color.BLACK)

                w.drawLine(w.margin, w.y - 5f, w.pageWidth - w.margin, w.y - 5f, PdfColors.ROW_DIVIDER, 0.5f)
            }

            // Sign-off box (moves cleanly to next page if insufficient room)
            w.ensureSpace(requiredHeight = 65f, minBottomY = 50f) {
                it.drawText(
                    "${orderData.storeName} — ORDER PICKING LIST (${orderData.orderRef}) — Page ${it.pageNumber}",
                    it.margin,
                    it.y,
                    fonts.bold,
                    10.5f,
                    PdfColors.NAVY,
                )
                it.y -= 18f
            }
            val signY = minOf(w.y - 50f, 65f).coerceAtLeast(55f)
            w.strokeRect(w.margin, signY - 10f, w.contentWidth, 45f, PdfColors.BORDER_LIGHT, 1f)
            w.drawText("Picked By: ____________________________________   Date/Time: _________________________", w.margin + 15f, signY + 16f, fonts.regular, 9.5f, Color.DARK_GRAY)
            w.drawText("Checked & Verified By: __________________________   Notes: _____________________________", w.margin + 15f, signY, fonts.regular, 9.5f, Color.DARK_GRAY)
        }
    }

    fun renderBatchPickingList(doc: PDDocument, orders: List<OrderSlipData>) {
        val fonts = PdfFonts()
        val allItems = orders.flatMap { order ->
            order.effectiveLineItems.map { item ->
                item.copy(
                    orderRef = item.orderRef ?: order.orderRef,
                    buyerName = item.buyerName ?: order.buyerName,
                )
            }
        }.sortedBy { it.storageLocation ?: "ZZZ" }

        val storeName = orders.firstOrNull()?.storeName ?: MerchantDefaults.STORE_NAME
        val nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

        PaginatedPdfWriter(doc, PDRectangle.A4, margin = 40f).use { w ->
            val rightHeaderX = w.pageWidth - w.margin - 220f

            // Page 1 header
            w.drawText(storeName, w.margin, w.y, fonts.bold, 18f, PdfColors.NAVY)
            w.drawText("BATCH PICKING LIST", rightHeaderX, w.y, fonts.bold, 13f, PdfColors.NAVY)

            w.y -= 14f
            w.drawText("Multi-Order Warehouse & Cabinet Retrieval", w.margin, w.y, fonts.regular, 9.5f, Color.GRAY)
            w.drawText("Generated: $nowStr", rightHeaderX, w.y, fonts.bold, 9.5f, Color.BLACK)

            w.y -= 14f
            w.drawText("${orders.size} Orders | ${allItems.size} Total Items", rightHeaderX, w.y, fonts.bold, 9.5f, PdfColors.NAVY)

            w.y -= 14f
            w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, PdfColors.NAVY, 1.5f)

            fun drawTableHeader(writer: PaginatedPdfWriter) {
                writer.y -= 22f
                writer.fillRect(writer.margin, writer.y - 5f, writer.contentWidth, 20f, PdfColors.TABLE_HEADER_BG)
                writer.drawText("PICK", writer.margin + 6f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
                writer.drawText("STORAGE LOCATION", writer.margin + 38f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
                writer.drawText("SKU", writer.margin + 178f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
                writer.drawText("ITEM DESCRIPTION", writer.margin + 258f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
                writer.drawText("ORDER REF", writer.margin + 423f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
                writer.drawText("BUYER", writer.margin + 508f, writer.y, fonts.bold, 9f, PdfColors.NAVY)
            }

            fun drawContinuationHeader(writer: PaginatedPdfWriter) {
                writer.drawText(
                    "$storeName — BATCH PICKING LIST (${orders.size} Orders | ${allItems.size} Items) — Page ${writer.pageNumber}",
                    writer.margin,
                    writer.y,
                    fonts.bold,
                    10f,
                    PdfColors.NAVY,
                )
                writer.y -= 10f
                writer.drawLine(writer.margin, writer.y, writer.pageWidth - writer.margin, writer.y, PdfColors.NAVY, 1f)
                drawTableHeader(writer)
            }

            drawTableHeader(w)

            for (item in allItems) {
                w.ensureSpace(requiredHeight = 26f, minBottomY = 60f) { drawContinuationHeader(it) }
                w.y -= 22f

                w.strokeRect(w.margin + 10f, w.y - 1f, 10f, 10f, PdfColors.SLATE_MUTED, 1f)
                val loc = item.storageLocation?.takeIf { it.isNotBlank() } ?: "Not Specified"
                w.drawText(loc.take(22), w.margin + 38f, w.y, fonts.bold, 9f, PdfColors.SLATE_DARK)
                w.drawText(item.sku, w.margin + 178f, w.y, fonts.bold, 9f, Color.BLACK)
                w.drawText(item.title.take(30), w.margin + 258f, w.y, fonts.regular, 9f, Color.BLACK)
                w.drawText((item.orderRef ?: "").take(14), w.margin + 423f, w.y, fonts.bold, 8.5f, PdfColors.NAVY)
                w.drawText((item.buyerName ?: "").take(15), w.margin + 508f, w.y, fonts.regular, 8.5f, Color.DARK_GRAY)

                w.drawLine(w.margin, w.y - 4f, w.pageWidth - w.margin, w.y - 4f, PdfColors.ROW_DIVIDER, 0.5f)
            }

            // Sign-off block
            w.ensureSpace(requiredHeight = 58f, minBottomY = 45f) {
                it.drawText(
                    "$storeName — BATCH PICKING LIST — Page ${it.pageNumber}",
                    it.margin,
                    it.y,
                    fonts.bold,
                    10f,
                    PdfColors.NAVY,
                )
                it.y -= 18f
            }
            val signY = minOf(w.y - 42f, 55f).coerceAtLeast(48f)
            w.strokeRect(w.margin, signY - 8f, w.contentWidth, 38f, PdfColors.BORDER_LIGHT, 0.8f)
            w.drawText("Batch Picked By: ____________________________________   Date/Time: _________________________", w.margin + 15f, signY + 14f, fonts.regular, 9f, Color.DARK_GRAY)
            w.drawText("Verification & Sorting Completed By: __________________   Notes: _____________________________", w.margin + 15f, signY, fonts.regular, 9f, Color.DARK_GRAY)
        }
    }
}
