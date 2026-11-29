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

package org.edranor.omnix.backoffice.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.edranor.omnix.backoffice.platform.ClientCapabilities
import org.edranor.omnix.backoffice.platform.PrintTarget
import org.edranor.omnix.backoffice.theme.OmnixNavy

internal fun shouldShowPrintTargetSelector(
    capabilities: ClientCapabilities,
    daemonPrinters: List<String>,
): Boolean = capabilities.isRemoteEngine && daemonPrinters.any { it.isNotBlank() }

internal fun buildAvailablePrinterOptions(
    detectedPrinters: List<String>,
    capabilities: ClientCapabilities,
    printTarget: PrintTarget = PrintTarget.LOCAL,
    daemonPrinters: List<String> = emptyList(),
): List<String> {
    if (printTarget == PrintTarget.DAEMON_HOST && shouldShowPrintTargetSelector(capabilities, daemonPrinters)) {
        val hostPrinters = daemonPrinters.filter { it.isNotBlank() && it != "SYSTEM_DEFAULT" }.distinct()
        return listOf("SYSTEM_DEFAULT") + hostPrinters
    }
    val defaults = buildList {
        add("SYSTEM_DEFAULT")
        if (capabilities.supportsAirPrint) {
            add("AIRPRINT")
        }
        add("PDF_VIEWER")
    }
    if (!capabilities.supportsLocalPrinters) {
        return defaults
    }
    val detected = detectedPrinters.filter { it.isNotBlank() }
    return defaults + detected.filterNot { it in defaults }
}

internal fun formatPrinterOptionLabel(option: String): String = when (option) {
    "SYSTEM_DEFAULT" -> "System Default Printer"
    "AIRPRINT" -> "AirPrint (iOS / iPadOS)"
    "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
    else -> option
}

internal fun reconcilePrinterSelectionForTarget(
    selected: String,
    availableOptions: List<String>,
): String = if (selected in availableOptions) {
    selected
} else {
    "SYSTEM_DEFAULT".takeIf { it in availableOptions }
        ?: availableOptions.firstOrNull()
        ?: "SYSTEM_DEFAULT"
}

@Composable
internal fun PrintersHardwareTab(
    viewModel: SettingsViewModel,
    capabilities: ClientCapabilities = viewModel.capabilities,
) {
    val state by viewModel.printersAndTemplatesState.collectAsState()
    var docPrinter by remember(state.documentPrinter) { mutableStateOf(state.documentPrinter) }
    var lblPrinter by remember(state.labelPrinter) { mutableStateOf(state.labelPrinter) }
    var invPrinter by remember(state.printerInvoice) { mutableStateOf(state.printerInvoice) }
    var outputMode by remember(state.printOutputMode) { mutableStateOf(state.printOutputMode) }
    var printTarget by remember(state.printTarget) { mutableStateOf(state.printTarget) }

    val showPrintTargetSelector = remember(capabilities, state.daemonPrinters) {
        shouldShowPrintTargetSelector(capabilities, state.daemonPrinters)
    }
    val effectivePrintTarget = if (showPrintTargetSelector) printTarget else PrintTarget.LOCAL

    val printerOptions = remember(state.availablePrinters, state.daemonPrinters, capabilities, effectivePrintTarget) {
        buildAvailablePrinterOptions(
            detectedPrinters = state.availablePrinters,
            capabilities = capabilities,
            printTarget = effectivePrintTarget,
            daemonPrinters = state.daemonPrinters,
        )
    }

    Card(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(text = "Printer Routing & Hardware Configuration", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = OmnixNavy)
            Text(
                text = "Configure dedicated printers for delivery notes, customer invoices, remittance order slips, and thermal parcel/cabinet labels.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            if (showPrintTargetSelector) {
                PrintTargetSelectionCard(
                    selectedTarget = effectivePrintTarget,
                    capabilities = capabilities,
                    daemonPrinterCount = state.daemonPrinters.size,
                    onSelectTarget = { newTarget ->
                        printTarget = newTarget
                        val nextOptions = buildAvailablePrinterOptions(
                            detectedPrinters = state.availablePrinters,
                            capabilities = capabilities,
                            printTarget = newTarget,
                            daemonPrinters = state.daemonPrinters,
                        )
                        docPrinter = reconcilePrinterSelectionForTarget(docPrinter, nextOptions)
                        lblPrinter = reconcilePrinterSelectionForTarget(lblPrinter, nextOptions)
                        invPrinter = reconcilePrinterSelectionForTarget(invPrinter, nextOptions)
                    },
                )
                Spacer(modifier = Modifier.height(16.dp))
            }

            if (effectivePrintTarget == PrintTarget.LOCAL && capabilities.supportsLocalPrinters) {
                PrintOutputDestinationCard(outputMode = outputMode, onSelectOutputMode = { outputMode = it })
                Spacer(modifier = Modifier.height(16.dp))
            }

            PrinterAssignmentsSection(
                isTestingPrinter = state.isTestingPrinter,
                docPrinter = docPrinter,
                invPrinter = invPrinter,
                lblPrinter = lblPrinter,
                printerOptions = printerOptions,
                onDocPrinterSelected = { docPrinter = it },
                onInvPrinterSelected = { invPrinter = it },
                onLblPrinterSelected = { lblPrinter = it },
                onTestDocPrint = { viewModel.testPrint(docPrinter, isLabel = false, outputModeOverride = outputMode, printTargetOverride = effectivePrintTarget) },
                onTestInvPrint = {
                    val selectedInvPrinter = invPrinter.takeIf { it != "SYSTEM_DEFAULT" } ?: docPrinter
                    viewModel.testPrintInvoice(selectedInvPrinter, outputMode, effectivePrintTarget)
                },
                onTestLblPrint = { viewModel.testPrint(lblPrinter, isLabel = true, outputModeOverride = outputMode, printTargetOverride = effectivePrintTarget) },
            )

            Spacer(modifier = Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        viewModel.savePrinterSettings(
                            documentPrinter = docPrinter,
                            labelPrinter = lblPrinter,
                            invoicePrinter = invPrinter,
                            outputMode = outputMode,
                            printTarget = effectivePrintTarget,
                        )
                    },
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = OmnixNavy),
                ) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save Printer Settings")
                }
            }
        }
    }
}

@Composable
private fun PrinterAssignmentsSection(
    isTestingPrinter: Boolean,
    docPrinter: String,
    invPrinter: String,
    lblPrinter: String,
    printerOptions: List<String>,
    onDocPrinterSelected: (String) -> Unit,
    onInvPrinterSelected: (String) -> Unit,
    onLblPrinterSelected: (String) -> Unit,
    onTestDocPrint: () -> Unit,
    onTestInvPrint: () -> Unit,
    onTestLblPrint: () -> Unit,
) {
    PrinterAssignmentCard(
        title = "Document & Delivery Note Printer (A4)",
        description = "Used for Order Packing Slips, Remittance Advice, Dispatch Notes, and Stock Audit Reports.",
        testButtonLabel = "Test Document Print",
        testButtonIcon = Icons.Outlined.Print,
        isTestingPrinter = isTestingPrinter,
        selectedPrinter = docPrinter,
        printerOptions = printerOptions,
        onTestPrint = onTestDocPrint,
        onSelectedPrinter = onDocPrinterSelected,
    )

    Spacer(modifier = Modifier.height(16.dp))

    PrinterAssignmentCard(
        title = "Customer Invoice Printer (A4)",
        description = "Dedicated A4 printer for formal Commercial Invoices with payment remittance details.",
        testButtonLabel = "Test Invoice Print",
        testButtonIcon = Icons.AutoMirrored.Outlined.ReceiptLong,
        isTestingPrinter = isTestingPrinter,
        selectedPrinter = invPrinter,
        printerOptions = printerOptions,
        onTestPrint = onTestInvPrint,
        onSelectedPrinter = onInvPrinterSelected,
    )

    Spacer(modifier = Modifier.height(16.dp))

    PrinterAssignmentCard(
        title = "Thermal Label Printer (Shipping & Item Labels)",
        description = "Used for 4x6\" Postal Mailing Labels, 2x2 Coin / Item Flip Tags, and Storage Bin Barcodes.",
        testButtonLabel = "Test Label Print",
        testButtonIcon = Icons.Outlined.Print,
        isTestingPrinter = isTestingPrinter,
        selectedPrinter = lblPrinter,
        printerOptions = printerOptions,
        onTestPrint = onTestLblPrint,
        onSelectedPrinter = onLblPrinterSelected,
    )
}

@Composable
private fun PrintTargetSelectionCard(
    selectedTarget: PrintTarget,
    capabilities: ClientCapabilities,
    daemonPrinterCount: Int,
    onSelectTarget: (PrintTarget) -> Unit,
) {
    val localSubtitle = if (capabilities.supportsAirPrint && !capabilities.supportsLocalPrinters) {
        "AirPrint / Share Sheet on this device"
    } else {
        "Local OS printers (CUPS / Spooler) or PDF viewer on this device"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Print Target (Remote Service Mode)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Choose whether documents print on this device or spool directly to a printer attached to the BackOffice Host Service ($daemonPrinterCount host printer(s) available).",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectTarget(PrintTarget.LOCAL) },
                ) {
                    RadioButton(
                        selected = selectedTarget == PrintTarget.LOCAL,
                        onClick = { onSelectTarget(PrintTarget.LOCAL) },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Column {
                        Text("Local / This Device", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(localSubtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onSelectTarget(PrintTarget.DAEMON_HOST) },
                ) {
                    RadioButton(
                        selected = selectedTarget == PrintTarget.DAEMON_HOST,
                        onClick = { onSelectTarget(PrintTarget.DAEMON_HOST) },
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Column {
                        Text("BackOffice Host Service", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "Spool directly to printers attached to the machine running the BackOffice daemon",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrintOutputDestinationCard(
    outputMode: String,
    onSelectOutputMode: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Print Output Destination", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Choose whether slips and delivery notes open directly in an external viewer or spool automatically to the physical printer.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onSelectOutputMode("VIEWER") }) {
                    RadioButton(selected = outputMode == "VIEWER", onClick = { onSelectOutputMode("VIEWER") })
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Preview in Default PDF App (e.g. Evince / Acrobat)", fontSize = 13.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { onSelectOutputMode("DIRECT") }) {
                    RadioButton(selected = outputMode == "DIRECT", onClick = { onSelectOutputMode("DIRECT") })
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Direct to Physical Printer (CUPS / Spooler)", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun PrinterAssignmentCard(
    title: String,
    description: String,
    testButtonLabel: String,
    testButtonIcon: androidx.compose.ui.graphics.vector.ImageVector,
    isTestingPrinter: Boolean,
    selectedPrinter: String,
    printerOptions: List<String>,
    onTestPrint: () -> Unit,
    onSelectedPrinter: (String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                    Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = onTestPrint, shape = RoundedCornerShape(6.dp), enabled = !isTestingPrinter) {
                    Icon(testButtonIcon, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(testButtonLabel, fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            PrinterDropdownSelector(selected = selectedPrinter, options = printerOptions, onSelected = onSelectedPrinter)
        }
    }
}

@Composable
internal fun PrinterDropdownSelector(
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    val displayLabel = formatPrinterOptionLabel(selected)

    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(0.55f),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayLabel,
                    fontSize = 13.sp,
                    color = OmnixNavy,
                    fontWeight = FontWeight.Medium,
                )
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                val optLabel = formatPrinterOptionLabel(option)
                DropdownMenuItem(
                    text = {
                        Text(
                            text = optLabel,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

