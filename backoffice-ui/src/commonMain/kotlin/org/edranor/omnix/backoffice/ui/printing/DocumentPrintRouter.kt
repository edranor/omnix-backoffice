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

package org.edranor.omnix.backoffice.ui.printing

import kotlinx.coroutines.CancellationException
import org.edranor.omnix.backoffice.platform.BackupRecoverySheetData
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.DocumentPrinter
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.storefront.data.BackofficeSettingKeys
import org.edranor.omnix.backoffice.storefront.domain.BackofficeEngine
import org.edranor.omnix.backoffice.storefront.domain.OrderSlipData
import org.edranor.omnix.backoffice.util.BackofficeLogger

internal data class PrintDispatchOutcome(
    val ok: Boolean,
    val target: PrintTarget,
    val printerUnavailable: Boolean = false,
)

/**
 * Routes document printing across all supported deployment topologies:
 * 1. Single PC (`desktopLocal`): renders and prints locally via [documentPrinter].
 * 2. PC GUI + NAS daemon (`desktopRemote` + [PrintTarget.LOCAL]): renders and prints locally on the PC.
 * 3. iPad GUI + NAS daemon (`iPadRemote` + [PrintTarget.LOCAL]): renders PDF bytes on the daemon over RPC
 *    and dispatches them to the client's [DocumentPrinter.printPdfBytes] (AirPrint / Share Sheet).
 * 4. Remote GUI + PC daemon (`isRemoteEngine` + [PrintTarget.DAEMON_HOST] when `getDaemonPrinters()` is non-empty):
 *    renders PDF bytes on the daemon and spools them directly via [BackofficeEngine.printPdfOnDaemon].
 */
internal class DocumentPrintRouter(
    private val engine: BackofficeEngine,
    private val documentPrinter: DocumentPrinter?,
    private val capabilities: ClientCapabilities,
) {
    private val shouldRenderOnDaemonForLocalDispatch: Boolean
        get() = capabilities.isRemoteEngine && !capabilities.supportsLocalPrinters && capabilities.supportsAirPrint

    suspend fun resolveEffectiveTarget(
        savedTargetOverride: PrintTarget? = null,
    ): PrintTarget {
        if (!capabilities.isRemoteEngine) return PrintTarget.LOCAL
        val requested = savedTargetOverride
            ?: PrintTarget.fromSettingValue(engine.getSetting(BackofficeSettingKeys.PRINT_TARGET))
        if (requested != PrintTarget.DAEMON_HOST) return PrintTarget.LOCAL
        val daemonPrinters = try {
            engine.getDaemonPrinters()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BackofficeLogger.warn(
                "DocumentPrintRouter",
                "Failed to query daemon printers while resolving print target: ${e.message ?: e::class.simpleName}",
                e,
            )
            emptyList()
        }
        return PrintTarget.resolveEffective(
            savedSetting = requested.settingValue,
            isRemoteEngine = true,
            daemonPrinters = daemonPrinters,
        )
    }

    suspend fun printOrderSlip(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome = dispatchDocument(
        printerName = printerName,
        directPrint = directPrint,
        jobName = "omnix_order_slip_${orderData.orderRef}",
        printTargetOverride = printTargetOverride,
        renderOnDaemon = { engine.renderOrderSlipPdfBytes(orderData) },
        printLocally = { printer -> printer.printDocumentPdf(orderData, printerName, directPrint) },
    )

    suspend fun printInvoice(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome = dispatchDocument(
        printerName = printerName,
        directPrint = directPrint,
        jobName = "omnix_invoice_${orderData.invoiceNumber ?: orderData.orderRef}",
        printTargetOverride = printTargetOverride,
        renderOnDaemon = { engine.renderInvoicePdfBytes(orderData) },
        printLocally = { printer -> printer.printInvoicePdf(orderData, printerName, directPrint) },
    )

    suspend fun printPickingList(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome = dispatchDocument(
        printerName = printerName,
        directPrint = directPrint,
        jobName = "omnix_pick_slip_${orderData.orderRef}",
        printTargetOverride = printTargetOverride,
        renderOnDaemon = { engine.renderPickingListPdfBytes(orderData) },
        printLocally = { printer -> printer.printPickingListPdf(orderData, printerName, directPrint) },
    )

    suspend fun printBatchPickingList(
        orders: List<OrderSlipData>,
        printerName: String?,
        directPrint: Boolean,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome {
        if (orders.isEmpty()) {
            return PrintDispatchOutcome(ok = false, target = PrintTarget.LOCAL)
        }
        return dispatchDocument(
            printerName = printerName,
            directPrint = directPrint,
            jobName = "omnix_batch_pick_list",
            printTargetOverride = printTargetOverride,
            renderOnDaemon = { engine.renderBatchPickingListPdfBytes(orders) },
            printLocally = { printer -> printer.printBatchPickingListPdf(orders, printerName, directPrint) },
        )
    }

    suspend fun printShippingLabel(
        orderData: OrderSlipData,
        printerName: String?,
        directPrint: Boolean,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome = dispatchDocument(
        printerName = printerName,
        directPrint = directPrint,
        jobName = "omnix_shipping_label_${orderData.orderRef}",
        printTargetOverride = printTargetOverride,
        renderOnDaemon = { engine.renderShippingLabelPdfBytes(orderData) },
        printLocally = { printer -> printer.printShippingLabel(orderData, printerName, directPrint) },
    )

    suspend fun printTestPage(
        printerName: String?,
        labelMode: Boolean,
        directPrint: Boolean = true,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome = dispatchDocument(
        printerName = printerName,
        directPrint = directPrint,
        jobName = if (labelMode) "omnix_print_test_label" else "omnix_print_test_document",
        printTargetOverride = printTargetOverride,
        renderOnDaemon = { engine.renderTestPagePdfBytes(printerName = printerName, labelMode = labelMode) },
        printLocally = { printer -> printer.printTestPage(printerName = printerName, labelMode = labelMode, directPrint = directPrint) },
    )

    suspend fun printRecoverySheet(
        data: BackupRecoverySheetData,
        outputPath: String? = null,
        printerName: String? = null,
        directPrint: Boolean = false,
        printTargetOverride: PrintTarget? = null,
    ): PrintDispatchOutcome {
        // Explicit local file export always stays on the client device.
        if (!outputPath.isNullOrBlank()) {
            val printer = documentPrinter
                ?: return PrintDispatchOutcome(ok = false, target = PrintTarget.LOCAL, printerUnavailable = true)
            val ok = printer.generateEmergencyRecoverySheetPdf(
                data = data,
                outputPath = outputPath,
                printerName = printerName,
                directPrint = directPrint,
            )
            return PrintDispatchOutcome(ok = ok, target = PrintTarget.LOCAL)
        }
        return dispatchDocument(
            printerName = printerName,
            directPrint = directPrint,
            jobName = "omnix_recovery_sheet",
            printTargetOverride = printTargetOverride,
            renderOnDaemon = { engine.renderRecoverySheetPdfBytes(data) },
            printLocally = { printer ->
                printer.generateEmergencyRecoverySheetPdf(
                    data = data,
                    outputPath = null,
                    printerName = printerName,
                    directPrint = directPrint,
                )
            },
        )
    }

    private suspend fun dispatchDocument(
        printerName: String?,
        directPrint: Boolean,
        jobName: String,
        printTargetOverride: PrintTarget?,
        renderOnDaemon: suspend () -> Result<ByteArray>,
        printLocally: suspend (DocumentPrinter) -> Boolean,
    ): PrintDispatchOutcome {
        val target = resolveEffectiveTarget(printTargetOverride)
        if (target == PrintTarget.DAEMON_HOST) {
            val pdfBytes = renderOnDaemon().getOrElse { e ->
                BackofficeLogger.warn(
                    "DocumentPrintRouter",
                    "Daemon PDF rendering failed for '$jobName': ${e.message ?: e::class.simpleName}",
                    e,
                )
                return PrintDispatchOutcome(ok = false, target = PrintTarget.DAEMON_HOST)
            }
            val hostPrinter = sanitizeHostPrinterName(printerName)
            val spooled = engine.printPdfOnDaemon(
                pdfBytes = pdfBytes,
                printerName = hostPrinter,
                jobName = jobName,
            ).getOrElse { e ->
                BackofficeLogger.warn(
                    "DocumentPrintRouter",
                    "Daemon print spooling failed for '$jobName': ${e.message ?: e::class.simpleName}",
                    e,
                )
                false
            }
            return PrintDispatchOutcome(ok = spooled, target = PrintTarget.DAEMON_HOST)
        }

        val printer = documentPrinter
            ?: return PrintDispatchOutcome(ok = false, target = PrintTarget.LOCAL, printerUnavailable = true)

        if (shouldRenderOnDaemonForLocalDispatch) {
            val pdfBytes = renderOnDaemon().getOrElse { e ->
                BackofficeLogger.warn(
                    "DocumentPrintRouter",
                    "Daemon PDF rendering for local AirPrint/Share Sheet failed for '$jobName': ${e.message ?: e::class.simpleName}",
                    e,
                )
                return PrintDispatchOutcome(ok = false, target = PrintTarget.LOCAL)
            }
            val ok = printer.printPdfBytes(
                pdfBytes = pdfBytes,
                printerName = printerName,
                directPrint = directPrint,
                outputPath = null,
                jobName = jobName,
            )
            return PrintDispatchOutcome(ok = ok, target = PrintTarget.LOCAL)
        }

        val ok = printLocally(printer)
        return PrintDispatchOutcome(ok = ok, target = PrintTarget.LOCAL)
    }

    companion object {
        internal fun sanitizeHostPrinterName(printerName: String?): String? {
            val trimmed = printerName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (
                trimmed.equals("SYSTEM_DEFAULT", ignoreCase = true) ||
                trimmed.equals("PDF_VIEWER", ignoreCase = true) ||
                trimmed.equals("AIRPRINT", ignoreCase = true)
            ) {
                null
            } else {
                trimmed
            }
        }
    }
}
