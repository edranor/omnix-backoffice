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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.printing.PDFPageable
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import java.awt.Color
import java.awt.Desktop
import java.awt.print.PrinterJob
import java.io.ByteArrayOutputStream
import java.io.File
import javax.print.PrintService
import javax.print.PrintServiceLookup

class PdfOrderSlipPrinter : DocumentPrinter {

    @Volatile
    var lastErrorMessage: String? = null
        private set

    private inline fun runPrintOperation(operation: String, block: () -> Boolean): Boolean {
        return try {
            lastErrorMessage = null
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = "${e.javaClass.simpleName}: ${e.message ?: "unknown error"}"
            lastErrorMessage = "$operation failed ($detail)"
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "$operation failed: $detail", e)
            false
        }
    }

    private fun dispatchOutput(
        file: File,
        isTempFile: Boolean,
        printerName: String?,
        directPrint: Boolean,
    ): Boolean {
        val normalizedPrinter = printerName?.trim()?.takeIf { it.isNotEmpty() }
        val shouldDirectPrint = directPrint &&
            !normalizedPrinter.equals("PDF_VIEWER", ignoreCase = true) &&
            !normalizedPrinter.equals("AIRPRINT", ignoreCase = true)
        return if (shouldDirectPrint) {
            try {
                printPdfFile(file, normalizedPrinter)
            } finally {
                if (isTempFile) {
                    try {
                        file.delete()
                    } catch (e: Exception) {
                        org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "Failed to delete temp print file '${file.name}': ${e.message ?: e::class.simpleName}", e)
                    }
                }
            }
        } else {
            openFileInDesktop(file)
        }
    }

    override suspend fun getAvailablePrinters(): List<String> = withContext(Dispatchers.IO) {
        try {
            PrinterJob.lookupPrintServices().map { it.name }.distinct().sorted()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastErrorMessage = "Failed to list printers: ${e.message}"
            emptyList()
        }
    }

    override suspend fun printOrderSlipHtml(html: String): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("printOrderSlipHtml") {
            val tempFile = PdfTempFileManager.createSecureTempFile("omnix_order_slip_", ".html")
            tempFile.writeText(html)
            openFileInDesktop(tempFile)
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

    override suspend fun generatePickingListPdf(
        orderData: OrderSlipData,
        outputPath: String?,
    ): Boolean = printPickingListPdf(orderData, printerName = null, directPrint = false, outputPath = outputPath)

    override suspend fun generateInvoicePdf(
        orderData: OrderSlipData,
        outputPath: String?,
    ): Boolean = printDocumentPdf(orderData.copy(isInvoice = true), printerName = null, directPrint = false, outputPath = outputPath)

    override suspend fun printInvoicePdf(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
    ): Boolean = printDocumentPdf(orderData.copy(isInvoice = true), printerName = printerName, directPrint = directPrint, outputPath = outputPath)

    private inline fun renderPdfDocumentToBytes(
        operation: String,
        render: (PDDocument) -> Unit,
    ): ByteArray? {
        return try {
            lastErrorMessage = null
            PDDocument().use { doc ->
                render(doc)
                ByteArrayOutputStream().use { baos ->
                    doc.save(baos)
                    baos.toByteArray()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val detail = "${e.javaClass.simpleName}: ${e.message ?: "unknown error"}"
            lastErrorMessage = "$operation failed ($detail)"
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "$operation failed: $detail", e)
            null
        }
    }

    override suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): ByteArray? = withContext(Dispatchers.IO) {
        renderPdfDocumentToBytes("renderOrderSlipPdfBytes") { doc ->
            PdfInvoiceAndSlipRenderer.renderOrderSlipOrInvoice(doc, orderData)
        }
    }

    override suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): ByteArray? =
        renderOrderSlipPdfBytes(orderData.copy(isInvoice = true))

    override suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): ByteArray? = withContext(Dispatchers.IO) {
        renderPdfDocumentToBytes("renderPickingListPdfBytes") { doc ->
            PdfPickingListRenderer.renderSinglePickingList(doc, orderData)
        }
    }

    override suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): ByteArray? = withContext(Dispatchers.IO) {
        if (orders.isEmpty()) return@withContext null
        renderPdfDocumentToBytes("renderBatchPickingListPdfBytes") { doc ->
            PdfPickingListRenderer.renderBatchPickingList(doc, orders)
        }
    }

    override suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): ByteArray? = withContext(Dispatchers.IO) {
        renderPdfDocumentToBytes("renderShippingLabelPdfBytes") { doc ->
            renderShippingLabelDocument(doc, orderData)
        }
    }

    override suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): ByteArray? = withContext(Dispatchers.IO) {
        renderPdfDocumentToBytes("renderRecoverySheetPdfBytes") { doc ->
            renderRecoverySheetDocument(doc, data)
        }
    }

    override suspend fun renderTestPagePdfBytes(
        printerName: String?,
        labelMode: Boolean,
    ): ByteArray? = withContext(Dispatchers.IO) {
        renderPdfDocumentToBytes("renderTestPagePdfBytes") { doc ->
            renderTestPageDocument(doc, printerName, labelMode)
        }
    }

    override suspend fun printPdfBytes(
        pdfBytes: ByteArray,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
        jobName: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (pdfBytes.isEmpty()) {
            lastErrorMessage = "printPdfBytes failed: empty PDF payload"
            return@withContext false
        }
        runPrintOperation("printPdfBytes") {
            val safePrefix = "${PdfTextUtils.safeTempOrderRef(jobName)}_"
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = safePrefix,
            )
            targetFile.writeBytes(pdfBytes)
            dispatchOutput(targetFile, isTemp, printerName, directPrint)
        }
    }

    override suspend fun spoolPdfBytes(
        pdfBytes: ByteArray,
        printerName: String?,
        jobName: String,
    ): Boolean = withContext(Dispatchers.IO) {
        if (pdfBytes.isEmpty()) {
            lastErrorMessage = "spoolPdfBytes failed: empty PDF payload"
            return@withContext false
        }
        val normalizedPrinter = printerName?.trim()?.takeIf { it.isNotEmpty() }
        if (normalizedPrinter != null &&
            (normalizedPrinter.equals("PDF_VIEWER", ignoreCase = true) ||
                normalizedPrinter.equals("AIRPRINT", ignoreCase = true))
        ) {
            lastErrorMessage = "spoolPdfBytes failed: '$normalizedPrinter' is a client-only print target, not a host printer queue"
            return@withContext false
        }
        runPrintOperation("spoolPdfBytes") {
            val service = resolvePrintService(normalizedPrinter)
            if (service == null) {
                lastErrorMessage = if (normalizedPrinter != null && !normalizedPrinter.equals("SYSTEM_DEFAULT", ignoreCase = true)) {
                    "Host printer '$normalizedPrinter' was not found."
                } else {
                    "No host printer is available on the BackOffice service."
                }
                return@runPrintOperation false
            }
            val job = PrinterJob.getPrinterJob()
            job.jobName = jobName.ifBlank { "omnix_document" }
            job.printService = service
            Loader.loadPDF(pdfBytes).use { doc ->
                job.setPageable(PDFPageable(doc))
                job.print()
            }
            true
        }
    }

    override suspend fun printPickingListPdf(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("printPickingListPdf") {
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = "omnix_pick_slip_${PdfTextUtils.safeTempOrderRef(orderData.orderRef)}_",
            )
            PDDocument().use { doc ->
                PdfPickingListRenderer.renderSinglePickingList(doc, orderData)
                doc.save(targetFile)
            }
            dispatchOutput(targetFile, isTemp, printerName, directPrint)
            true
        }
    }

    override suspend fun generateBatchPickingListPdf(
        orders: List<OrderSlipData>,
        outputPath: String?,
    ): Boolean = printBatchPickingListPdf(orders, printerName = null, directPrint = false, outputPath = outputPath)

    override suspend fun printBatchPickingListPdf(
        orders: List<OrderSlipData>,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        if (orders.isEmpty()) return@withContext false
        runPrintOperation("printBatchPickingListPdf") {
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = "omnix_batch_pick_list_",
            )
            PDDocument().use { doc ->
                PdfPickingListRenderer.renderBatchPickingList(doc, orders)
                doc.save(targetFile)
            }
            dispatchOutput(targetFile, isTemp, printerName, directPrint)
            true
        }
    }

    suspend fun printDocumentPdf(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("printDocumentPdf") {
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = "omnix_order_slip_${PdfTextUtils.safeTempOrderRef(orderData.orderRef)}_",
            )
            PDDocument().use { doc ->
                PdfInvoiceAndSlipRenderer.renderOrderSlipOrInvoice(doc, orderData)
                doc.save(targetFile)
            }
            if (directPrint) {
                try {
                    printPdfFile(targetFile, printerName)
                } finally {
                    if (isTemp) {
                        try { targetFile.delete() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "Failed to delete temp PDF '${targetFile.name}': ${e.message ?: e::class.simpleName}", e) }
                    }
                }
            } else {
                openFileInDesktop(targetFile)
            }
            true
        }
    }

    private fun renderShippingLabelDocument(doc: PDDocument, orderData: OrderSlipData) {
        val fonts = PdfFonts()
        val labelSize = PDRectangle(288f, 432f)
        PaginatedPdfWriter(doc, labelSize, margin = 20f).use { w ->
            if (orderData.returnAddressEnabled) {
                w.drawText("If undelivered, return to: ${orderData.storeName}", w.margin, w.y, fonts.oblique, 8f, Color.DARK_GRAY)
                w.y -= 10f
                val sellerLines = PdfTextUtils.splitAddressLines(orderData.sellerPostalAddress)
                val returnAddrSummary = if (sellerLines.isNotEmpty()) sellerLines.joinToString(", ") else "United Kingdom"
                w.drawText(returnAddrSummary.take(50), w.margin, w.y, fonts.regular, 8f, Color.GRAY)
                w.y -= 12f
                w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, Color.LIGHT_GRAY, 1f)
            }

            w.y -= if (orderData.returnAddressEnabled) 22f else 10f
            val service = orderData.deliveryMethod?.takeIf { it.isNotBlank() } ?: "Royal Mail 1st Class"
            w.fillRect(w.margin, w.y - 6f, w.contentWidth, 22f, PdfColors.BLUE_TINT)
            w.drawText(service.take(36), w.margin + 8f, w.y, fonts.bold, 11f, PdfColors.NAVY)

            w.y -= 32f
            w.drawText("DELIVER TO:", w.margin + 4f, w.y, fonts.bold, 10f, Color.GRAY)

            w.y -= 20f
            w.drawText(orderData.buyerName, w.margin + 4f, w.y, fonts.bold, 14f, Color.BLACK)

            for (line in PdfTextUtils.splitAddressLines(orderData.buyerPostalAddress)) {
                if (line.equals(orderData.buyerName.trim(), ignoreCase = true)) continue
                w.y -= 18f
                val isPostcode = line.matches(Regex("^[A-Z]{1,2}\\d[A-Z\\d]?\\s*\\d[A-Z]{2}$", RegexOption.IGNORE_CASE))
                w.drawText(line, w.margin + 4f, w.y, if (isPostcode) fonts.bold else fonts.regular, if (isPostcode) 14f else 13f, Color.BLACK)
            }

            val bottomY = 40f
            val advisory = orderData.shippingLabelFooterNote?.trim()
            if (!advisory.isNullOrBlank()) {
                w.drawText(advisory.take(45), w.margin, bottomY + 36f, fonts.bold, 9f, PdfColors.NAVY)
            }
            if (orderData.shippingLabelPrintOrderRef) {
                w.drawLine(w.margin, bottomY + 28f, w.pageWidth - w.margin, bottomY + 28f, Color.BLACK, 1.5f)
                w.drawText("ORDER REF: ${orderData.orderRef}", w.margin, bottomY + 12f, fonts.bold, 11f, Color.BLACK)
                w.drawText("Date: ${orderData.date}   |   Items: ${orderData.effectiveLineItems.size}", w.margin, bottomY - 2f, fonts.regular, 9f, Color.DARK_GRAY)
            }
        }
    }

    override suspend fun printShippingLabel(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        outputPath: String?,
    ): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("printShippingLabel") {
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = "omnix_shipping_label_${PdfTextUtils.safeTempOrderRef(orderData.orderRef)}_",
            )
            PDDocument().use { doc ->
                renderShippingLabelDocument(doc, orderData)
                doc.save(targetFile)
            }
            if (directPrint) {
                try {
                    printPdfFile(targetFile, printerName)
                } finally {
                    if (isTemp) {
                        try { targetFile.delete() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "Failed to delete temp PDF '${targetFile.name}': ${e.message ?: e::class.simpleName}", e) }
                    }
                }
            } else {
                openFileInDesktop(targetFile)
            }
            true
        }
    }

    private fun renderTestPageDocument(doc: PDDocument, printerName: String?, labelMode: Boolean) {
        val fonts = PdfFonts()
        val pageSize = if (labelMode) PDRectangle(288f, 432f) else PDRectangle.A4
        PaginatedPdfWriter(doc, pageSize, margin = 30f).use { w ->
            w.drawText("OMNIX BACKOFFICE PRINT TEST", w.margin, w.y, fonts.bold, if (labelMode) 14f else 18f, PdfColors.NAVY)
            w.y -= 25f
            w.drawText("Target: ${printerName ?: "System Default"}", w.margin, w.y, fonts.regular, 10f, Color.DARK_GRAY)
            w.y -= 16f
            w.drawText("Type: ${if (labelMode) "Label (4x6 / Shipping)" else "Document (A4 / Letter)"}", w.margin, w.y, fonts.regular, 10f, Color.DARK_GRAY)
            w.y -= 16f
            w.drawText("Status: OK - Test pattern rendered successfully.", w.margin, w.y, fonts.regular, 10f, Color.DARK_GRAY)
            w.strokeRect(w.margin, w.margin, w.contentWidth, w.pageHeight - w.margin * 2f, Color.GRAY, 1f)
        }
    }

    override suspend fun printTestPage(printerName: String?, labelMode: Boolean): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("printTestPage") {
            val targetFile = PdfTempFileManager.createSecureTempFile("omnix_print_test_", ".pdf")
            PDDocument().use { doc ->
                renderTestPageDocument(doc, printerName, labelMode)
                doc.save(targetFile)
            }
            dispatchOutput(targetFile, isTempFile = true, printerName = printerName, directPrint = true)
            true
        }
    }

    private fun renderRecoverySheetDocument(doc: PDDocument, data: BackupRecoverySheetData) {
        val fonts = PdfFonts()
        PaginatedPdfWriter(doc, PDRectangle.A4, margin = 45f).use { w ->
            w.fillRect(w.margin, w.y - 42f, w.contentWidth, 46f, PdfColors.NAVY)
            w.drawText("OMNIX BACKOFFICE - EMERGENCY RECOVERY SHEET", w.margin + 14f, w.y - 16f, fonts.bold, 14f, Color.WHITE)
            w.drawText("Store this printed sheet safely in a physical binder or safe alongside collection records.", w.margin + 14f, w.y - 32f, fonts.regular, 9.5f, PdfColors.HEADER_SUBTITLE)

            w.y -= 64f
            w.fillRect(w.margin, w.y - 74f, w.contentWidth, 78f, PdfColors.SURFACE_TINT)
            w.strokeRect(w.margin, w.y - 74f, w.contentWidth, 78f, PdfColors.BORDER_LIGHT, 1f)

            val metaRows = listOf(
                "Store / Collection:" to (data.storeName.ifBlank { "Omnix BackOffice" }),
                "Storefront URL:" to (data.storefrontUrl.ifBlank { "(Offline / Local Master)" }),
                "Backup Key Fingerprint:" to data.keyFingerprint,
                "Sheet Created Date:" to data.createdDate,
            )
            var metaY = w.y - 12f
            for ((label, value) in metaRows) {
                w.drawText(label, w.margin + 12f, metaY, fonts.bold, 10f, PdfColors.NAVY)
                w.drawText(value.take(74), w.margin + 150f, metaY, fonts.regular, 10f, Color.BLACK)
                metaY -= 17f
            }

            w.y -= 96f
            val passphraseProvided = !data.recoveryPassphrase.isNullOrBlank()
            val boxHeight = if (passphraseProvided) 86f else 108f
            w.fillRect(w.margin, w.y - boxHeight, w.contentWidth, boxHeight, PdfColors.AMBER_BG)
            w.strokeRect(w.margin, w.y - boxHeight, w.contentWidth, boxHeight, PdfColors.AMBER, 1.5f)
            w.drawText(
                if (passphraseProvided) {
                    "RECOVERY PASSPHRASE (REQUIRED TO DECRYPT .OMNIXBAK ARCHIVES)"
                } else {
                    "HAND-WRITE YOUR RECOVERY PASSPHRASE HERE (DO NOT STORE DIGITALLY)"
                },
                w.margin + 12f,
                w.y - 18f,
                fonts.bold,
                11f,
                PdfColors.AMBER_DARK,
            )

            if (passphraseProvided) {
                val phrase = PdfTextUtils.sanitizeText(data.recoveryPassphrase)
                var py = w.y - 42f
                for (line in PdfTextUtils.wrapWords(phrase, 52).take(2)) {
                    w.drawText(line, w.margin + 14f, py, fonts.monoBold, 13f, Color.BLACK)
                    py -= 18f
                }
            } else {
                w.drawLine(w.margin + 14f, w.y - 54f, w.pageWidth - w.margin - 14f, w.y - 54f, Color(0x94, 0xA3, 0xB8), 0.9f)
                w.drawLine(w.margin + 14f, w.y - 84f, w.pageWidth - w.margin - 14f, w.y - 84f, Color(0x94, 0xA3, 0xB8), 0.9f)
            }

            w.y -= (boxHeight + 26f)
            w.drawText("DISASTER RECOVERY INSTRUCTIONS (NEW OR WIPED COMPUTER)", w.margin, w.y, fonts.bold, 12f, PdfColors.NAVY)
            w.y -= 18f

            val steps = listOf(
                "1. Install Omnix BackOffice on your replacement or repaired computer.",
                "2. Locate your latest encrypted backup (.omnixbak) from your USB drive, cloud-synced folder (OneDrive / Dropbox / Google Drive / iCloud), or Storefront Vault.",
                "3. Open Settings -> Connectivity -> BackOffice Master Backup & Disaster Recovery.",
                "4. Click 'Restore Backup...' (for a local/cloud/USB .omnixbak file) or 'Restore from Storefront Vault...' (using your Storefront URL + API Key).",
                "5. Enter the Recovery Passphrase recorded above when prompted. BackOffice automatically verifies archive integrity before touching live data.",
                "6. If restoring a Complete Suite (.omnixbak) archive, keep 'Also restore Omnix collection database(s)' ticked to restore your warehouse catalog databases alongside BackOffice.",
                "7. Once restored, verify your settings and, if rebuilding a public storefront server, click 'Rebuild Storefront from Master'.",
            )
            for (step in steps) {
                for (line in PdfTextUtils.wrapWords(PdfTextUtils.sanitizeText(step), 88)) {
                    w.drawText(line, w.margin + 4f, w.y, fonts.regular, 10f, PdfColors.SLATE_DARK)
                    w.y -= 15f
                }
                w.y -= 6f
            }

            w.y -= 10f
            w.drawLine(w.margin, w.y, w.pageWidth - w.margin, w.y, PdfColors.BORDER_SUBTLE, 0.8f)
            w.y -= 16f
            val notice = "Security Note: Every .omnixbak archive is self-contained (encrypted with AES-256-GCM and RSA-3072-OAEP) and cannot be decrypted by cloud providers, Storefront servers, or Omnix support without this Recovery Passphrase."
            for (line in PdfTextUtils.wrapWords(PdfTextUtils.sanitizeText(notice), 92)) {
                w.drawText(line, w.margin, w.y, fonts.regular, 8.8f, Color.DARK_GRAY)
                w.y -= 13f
            }
        }
    }

    override suspend fun generateEmergencyRecoverySheetPdf(
        data: BackupRecoverySheetData,
        outputPath: String?,
        printerName: String?,
        directPrint: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        runPrintOperation("generateEmergencyRecoverySheetPdf") {
            // Pre-create with owner-only 0600 permissions BEFORE writing plaintext recovery passphrase
            val (targetFile, isTemp) = PdfTempFileManager.prepareTargetFile(
                outputPath = outputPath,
                tempPrefix = "omnix_recovery_sheet_",
            )
            if (!isTemp) {
                if (!targetFile.exists()) {
                    targetFile.createNewFile()
                }
                FilesystemPermissionHardener.hardenFileOwnerOnly(targetFile)
            }

            PDDocument().use { doc ->
                renderRecoverySheetDocument(doc, data)
                doc.save(targetFile)
            }

            FilesystemPermissionHardener.hardenFileOwnerOnly(targetFile)
            dispatchOutput(targetFile, isTemp, printerName, directPrint)
            true
        }
    }

    private fun resolvePrintService(printerName: String?): PrintService? {
        val services = PrinterJob.lookupPrintServices()
        return if (!printerName.isNullOrBlank() && !printerName.equals("SYSTEM_DEFAULT", ignoreCase = true)) {
            services.firstOrNull { it.name.equals(printerName, ignoreCase = true) }
        } else {
            PrintServiceLookup.lookupDefaultPrintService() ?: services.firstOrNull()
        }
    }

    private fun printPdfFile(file: File, printerName: String?): Boolean {
        return try {
            val job = PrinterJob.getPrinterJob()
            val service = resolvePrintService(printerName)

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
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "Direct print failed (${e.message ?: e::class.simpleName}), falling back to viewer.", e)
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
        } catch (e: Exception) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfOrderSlipPrinter", "Desktop.open failed (${e.message ?: e::class.simpleName}), trying xdg-open.", e)
            try {
                ProcessBuilder("xdg-open", file.absolutePath)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                true
            } catch (e2: Exception) {
                lastErrorMessage = "Failed to open PDF viewer: ${e2.message}"
                false
            }
        }
    }
}
