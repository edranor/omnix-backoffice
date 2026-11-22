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
import org.edranor.omnix.backoffice.theme.OmnixNavy

@Composable
internal fun PrintersHardwareTab(
    viewModel: SettingsViewModel,
) {
    val state by viewModel.printersAndTemplatesState.collectAsState()
    var docPrinter by remember(state.documentPrinter) { mutableStateOf(state.documentPrinter) }
    var lblPrinter by remember(state.labelPrinter) { mutableStateOf(state.labelPrinter) }
    var invPrinter by remember(state.printerInvoice) { mutableStateOf(state.printerInvoice) }
    var outputMode by remember(state.printOutputMode) { mutableStateOf(state.printOutputMode) }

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
            Text(
                text = "Printer Routing & Hardware Configuration",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = OmnixNavy,
            )
            Text(
                text = "Configure dedicated printers for delivery notes, customer invoices, remittance order slips, and thermal parcel/cabinet labels.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Printer Options list: detected system printers + standard fallbacks
            val printerOptions = remember(state.availablePrinters) {
                val detected = state.availablePrinters.filter { it.isNotBlank() }
                val defaults = listOf("SYSTEM_DEFAULT", "PDF_VIEWER")
                defaults + detected.filterNot { it in defaults }
            }

            // 1. Output Mode Selection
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "VIEWER" },
                        ) {
                            RadioButton(
                                selected = outputMode == "VIEWER",
                                onClick = { outputMode = "VIEWER" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Preview in Default PDF App (e.g. Evince / Acrobat)", fontSize = 13.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { outputMode = "DIRECT" },
                        ) {
                            RadioButton(
                                selected = outputMode == "DIRECT",
                                onClick = { outputMode = "DIRECT" },
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Direct to Physical Printer (CUPS / Spooler)", fontSize = 13.sp)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 2. Document & Delivery Note Printer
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
                            Text("Document & Delivery Note Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for Order Packing Slips, Remittance Advice, Dispatch Notes, and Stock Audit Reports.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(docPrinter, isLabel = false) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Document Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = docPrinter,
                        options = printerOptions,
                        onSelected = { docPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 3. Customer Commercial Invoice Printer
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
                            Text("Customer Invoice Printer (A4)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Dedicated A4 printer for formal Commercial Invoices with payment remittance details.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrintInvoice() },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Invoice Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = invPrinter,
                        options = printerOptions,
                        onSelected = { invPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 4. Label Printer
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
                            Text("Thermal Label Printer (Shipping & Item Labels)", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = OmnixNavy)
                            Text(
                                "Used for 4x6\" Postal Mailing Labels, 2x2 Coin / Item Flip Tags, and Storage Bin Barcodes.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { viewModel.testPrint(lblPrinter, isLabel = true) },
                            shape = RoundedCornerShape(6.dp),
                            enabled = !state.isTestingPrinter,
                        ) {
                            Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Test Label Print", fontSize = 12.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    PrinterDropdownSelector(
                        selected = lblPrinter,
                        options = printerOptions,
                        onSelected = { lblPrinter = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Save Button
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        viewModel.savePrinterSettings(
                            documentPrinter = docPrinter,
                            labelPrinter = lblPrinter,
                            invoicePrinter = invPrinter,
                            outputMode = outputMode,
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
internal fun PrinterDropdownSelector(
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    val displayLabel = when (selected) {
        "SYSTEM_DEFAULT" -> "System Default Printer"
        "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
        else -> selected
    }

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
                val optLabel = when (option) {
                    "SYSTEM_DEFAULT" -> "System Default Printer"
                    "PDF_VIEWER" -> "None / External PDF Viewer (Evince / Acrobat)"
                    else -> option
                }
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

