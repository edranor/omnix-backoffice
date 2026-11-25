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

data class AppCreditEntry(
    val name: String,
    val role: String,
)

object BackofficeAppInfo {
    const val APP_NAME = "Omnix BackOffice"
    const val VERSION = "1.0.0"
    const val AUTHOR = "Robert Scott"
    const val COPYRIGHT = "Copyright © 2026 Robert Scott"
    const val LICENSE = "GNU General Public License v3.0 (GPL-3.0-or-later)"
    const val TAGLINE = "Commercial Operations, Fulfillment, Accounting & Storefront CMS Desk for the Omnix Ecosystem"

    val CREDITS: List<AppCreditEntry> = listOf(
        AppCreditEntry("Kotlin & Compose Multiplatform", "Desktop UI & cross-platform core"),
        AppCreditEntry("SQLDelight & Xerial SQLite", "Local commercial database & Omnix warehouse bridge"),
        AppCreditEntry("Ktor Client & Server", "Storefront sync, SSE notifications, Local IPC & Remote Engine RPC"),
        AppCreditEntry("Apache PDFBox", "A4 Packing Slips, Invoices, Picking Lists, Labels & Recovery PDFs"),
        AppCreditEntry("ZXing", "Omnix Pulse QR code pairing"),
        AppCreditEntry("Material Design 3", "Iconography & design system"),
    )
}
