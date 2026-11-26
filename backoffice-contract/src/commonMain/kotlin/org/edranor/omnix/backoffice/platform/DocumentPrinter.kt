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

import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData

enum class PrintTarget(val settingValue: String) {
    /** Print on this client device (local OS/CUPS/viewer on Desktop, AirPrint/Share Sheet on iPad). */
    LOCAL("LOCAL"),

    /** Spool directly on the remote BackOffice host service machine (only available when daemon has printers). */
    DAEMON_HOST("DAEMON_HOST"),
    ;

    companion object {
        fun fromSettingValue(raw: String?): PrintTarget = when (raw?.trim()?.uppercase()) {
            "DAEMON_HOST", "HOST", "DAEMON" -> DAEMON_HOST
            else -> LOCAL
        }

        fun resolveEffective(
            savedSetting: String?,
            isRemoteEngine: Boolean,
            daemonPrinters: List<String>,
        ): PrintTarget {
            if (!isRemoteEngine) return LOCAL
            if (daemonPrinters.none { it.isNotBlank() }) return LOCAL
            return fromSettingValue(savedSetting)
        }
    }
}

interface DocumentPrinter {
    suspend fun printOrderSlipHtml(html: String): Boolean

    suspend fun generateOrderSlipPdf(orderData: OrderSlipData, outputPath: String? = null): Boolean

    suspend fun getAvailablePrinters(): List<String> = emptyList()

    suspend fun renderOrderSlipPdfBytes(orderData: OrderSlipData): ByteArray? = null

    suspend fun renderShippingLabelPdfBytes(orderData: OrderSlipData): ByteArray? = null

    suspend fun renderPickingListPdfBytes(orderData: OrderSlipData): ByteArray? = null

    suspend fun renderBatchPickingListPdfBytes(orders: List<OrderSlipData>): ByteArray? = null

    suspend fun renderInvoicePdfBytes(orderData: OrderSlipData): ByteArray? =
        renderOrderSlipPdfBytes(orderData.copy(isInvoice = true))

    suspend fun renderRecoverySheetPdfBytes(data: BackupRecoverySheetData): ByteArray? = null

    suspend fun renderTestPagePdfBytes(printerName: String? = null, labelMode: Boolean = false): ByteArray? = null

    /**
     * Dispatches pre-rendered PDF bytes on this client device (direct OS print, viewer, AirPrint, or save to [outputPath]).
     */
    suspend fun printPdfBytes(
        pdfBytes: ByteArray,
        printerName: String? = null,
        directPrint: Boolean = false,
        outputPath: String? = null,
        jobName: String = "omnix_document",
    ): Boolean = false

    /**
     * Spools pre-rendered PDF bytes directly to a physical OS print queue without falling back to an interactive viewer.
     * Used by headless daemon host spooling (`printPdfOnDaemon`).
     */
    suspend fun spoolPdfBytes(
        pdfBytes: ByteArray,
        printerName: String? = null,
        jobName: String = "omnix_document",
    ): Boolean = false

    suspend fun printDocumentPdf(orderData: OrderSlipData, printerName: String? = null, directPrint: Boolean = false): Boolean =
        generateOrderSlipPdf(orderData)

    suspend fun generatePickingListPdf(orderData: OrderSlipData, outputPath: String? = null): Boolean = false

    suspend fun printPickingListPdf(
        orderData: OrderSlipData,
        printerName: String? = null,
        directPrint: Boolean = false,
        outputPath: String? = null,
    ): Boolean = generatePickingListPdf(orderData, outputPath)

    suspend fun generateBatchPickingListPdf(orders: List<OrderSlipData>, outputPath: String? = null): Boolean = false

    suspend fun printBatchPickingListPdf(
        orders: List<OrderSlipData>,
        printerName: String? = null,
        directPrint: Boolean = false,
        outputPath: String? = null,
    ): Boolean = generateBatchPickingListPdf(orders, outputPath)

    suspend fun generateInvoicePdf(orderData: OrderSlipData, outputPath: String? = null): Boolean =
        generateOrderSlipPdf(orderData.copy(isInvoice = true), outputPath)

    suspend fun printInvoicePdf(
        orderData: OrderSlipData,
        printerName: String? = null,
        directPrint: Boolean = false,
        outputPath: String? = null,
    ): Boolean = printDocumentPdf(orderData.copy(isInvoice = true), printerName, directPrint)

    suspend fun printShippingLabel(
        orderData: OrderSlipData,
        printerName: String? = null,
        directPrint: Boolean = false,
        outputPath: String? = null,
    ): Boolean = false

    suspend fun printTestPage(
        printerName: String? = null,
        labelMode: Boolean = false,
        directPrint: Boolean = true,
    ): Boolean = false

    suspend fun generateEmergencyRecoverySheetPdf(
        data: BackupRecoverySheetData,
        outputPath: String? = null,
        printerName: String? = null,
        directPrint: Boolean = false,
    ): Boolean = false
}
