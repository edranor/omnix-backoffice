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
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import java.awt.Color
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.text.Normalizer
import java.util.UUID

internal object PdfColors {
    val NAVY = Color(0x04, 0x1E, 0x49)
    val SLATE_DARK = Color(0x1E, 0x29, 0x3B)
    val SLATE_MUTED = Color(0x64, 0x74, 0x8B)
    val BORDER_LIGHT = Color(0xCB, 0xD5, 0xE1)
    val BORDER_SUBTLE = Color(0xE2, 0xE8, 0xF0)
    val ROW_DIVIDER = Color(0xF1, 0xF5, 0xF9)
    val TABLE_HEADER_BG = Color(0xEA, 0xEE, 0xF5)
    val SURFACE_TINT = Color(0xF8, 0xFA, 0xFC)
    val BLUE_TINT = Color(0xF0, 0xF4, 0xFA)
    val INSTRUCTIONS_BG = Color(0xF8, 0xFA, 0xFD)
    val INSTRUCTIONS_ACCENT = Color(0x19, 0x76, 0xD2)
    val FOREST_GREEN = Color(0x2E, 0x7D, 0x32)
    val AMBER = Color(0xD9, 0x77, 0x06)
    val AMBER_BG = Color(0xFF, 0xFB, 0xEB)
    val AMBER_DARK = Color(0x92, 0x40, 0x0E)
    val HEADER_SUBTITLE = Color(0xDA, 0xE4, 0xF5)
}

internal class PdfFonts {
    val bold: PDType1Font = PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
    val regular: PDType1Font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
    val oblique: PDType1Font = PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE)
    val monoBold: PDType1Font = PDType1Font(Standard14Fonts.FontName.COURIER_BOLD)
}

/**
 * Paginated PDFBox content-stream writer that automatically allocates continuation pages
 * whenever content approaches the bottom margin.
 */
internal class PaginatedPdfWriter(
    val doc: PDDocument,
    val pageSize: PDRectangle = PDRectangle.A4,
    val margin: Float = 45f,
) : AutoCloseable {
    val pageWidth: Float = pageSize.width
    val pageHeight: Float = pageSize.height
    val contentWidth: Float = pageWidth - margin * 2f

    var pageNumber: Int = 0
        private set
    var y: Float = pageHeight - margin

    private var currentStream: PDPageContentStream? = null

    init {
        startNewPage()
    }

    val cs: PDPageContentStream
        get() = checkNotNull(currentStream) { "PaginatedPdfWriter is closed" }

    fun startNewPage() {
        currentStream?.close()
        val page = PDPage(pageSize)
        doc.addPage(page)
        pageNumber++
        y = pageHeight - margin
        currentStream = PDPageContentStream(doc, page)
    }

    fun ensureSpace(
        requiredHeight: Float,
        minBottomY: Float = margin + 12f,
        onNewPage: (PaginatedPdfWriter) -> Unit = {},
    ) {
        if (y - requiredHeight < minBottomY) {
            startNewPage()
            onNewPage(this)
        }
    }

    fun drawText(
        text: String,
        x: Float,
        yPos: Float,
        font: PDFont,
        fontSize: Float,
        color: Color = Color.BLACK,
    ) {
        val stream = cs
        stream.beginText()
        stream.setFont(font, fontSize)
        stream.setNonStrokingColor(color)
        stream.newLineAtOffset(x, yPos)
        stream.showText(PdfTextUtils.sanitizeText(text))
        stream.endText()
    }

    fun drawLine(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        color: Color = Color.LIGHT_GRAY,
        lineWidth: Float = 0.8f,
        dashed: Boolean = false,
    ) {
        val stream = cs
        stream.setStrokingColor(color)
        stream.setLineWidth(lineWidth)
        if (dashed) {
            stream.setLineDashPattern(floatArrayOf(4f, 4f), 0f)
        }
        stream.moveTo(x1, y1)
        stream.lineTo(x2, y2)
        stream.stroke()
        if (dashed) {
            stream.setLineDashPattern(floatArrayOf(), 0f)
        }
    }

    fun fillRect(x: Float, yPos: Float, width: Float, height: Float, color: Color) {
        val stream = cs
        stream.setNonStrokingColor(color)
        stream.addRect(x, yPos, width, height)
        stream.fill()
    }

    fun strokeRect(x: Float, yPos: Float, width: Float, height: Float, color: Color, lineWidth: Float = 1f) {
        val stream = cs
        stream.setStrokingColor(color)
        stream.setLineWidth(lineWidth)
        stream.addRect(x, yPos, width, height)
        stream.stroke()
    }

    override fun close() {
        currentStream?.close()
        currentStream = null
    }
}

internal object PdfTempFileManager {
    private const val STALE_TEMP_AGE_MS = 60 * 60 * 1000L

    fun resolvePrivateTempDir(): File {
        val overrideDir = System.getProperty("omnix.print.temp.dir")?.takeIf { it.isNotBlank() }
        val baseDir = if (overrideDir != null) {
            File(overrideDir)
        } else {
            val userHome = System.getProperty("user.home") ?: ""
            val os = System.getProperty("os.name", "").lowercase()
            when {
                os.contains("win") -> {
                    val appData = System.getenv("LOCALAPPDATA") ?: System.getenv("APPDATA") ?: userHome
                    File(appData, "omnix-backoffice/tmp-print")
                }
                os.contains("mac") -> {
                    File(userHome, "Library/Caches/omnix-backoffice/tmp-print")
                }
                else -> {
                    File(userHome, ".local/share/omnix-backoffice/tmp-print")
                }
            }
        }
        baseDir.mkdirs()
        FilesystemPermissionHardener.hardenDirectoryOwnerOnly(baseDir)
        return baseDir
    }

    /**
     * Creates a private, owner-only (`0600`) temporary file *before* any sensitive bytes are written,
     * marks it for JVM exit cleanup, and prunes stale temp files older than 1 hour.
     */
    fun createSecureTempFile(prefix: String, suffix: String): File {
        val dir = resolvePrivateTempDir()
        pruneStaleTempFiles(dir)
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9._-]"), "_").take(50).ifBlank { "omnix_doc_" }
        val fileName = "${safePrefix}${UUID.randomUUID().toString().take(12)}$suffix"
        val path = File(dir, fileName).toPath()
        val created = try {
            val attrs = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
            Files.createFile(path, attrs).toFile()
        } catch (e: UnsupportedOperationException) {
            org.edranor.omnix.backoffice.util.BackofficeLogger.debug("PdfTempFileManager", "POSIX file attributes unavailable on this filesystem; falling back to owner-only hardening: ${e.message ?: e::class.simpleName}")
            val f = path.toFile()
            f.createNewFile()
            FilesystemPermissionHardener.hardenFileOwnerOnly(f)
            f
        }
        created.deleteOnExit()
        return created
    }

    fun prepareTargetFile(outputPath: String?, tempPrefix: String, suffix: String = ".pdf"): Pair<File, Boolean> {
        if (!outputPath.isNullOrBlank()) {
            val file = File(outputPath)
            file.parentFile?.mkdirs()
            return file to false
        }
        return createSecureTempFile(tempPrefix, suffix) to true
    }

    private fun pruneStaleTempFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_TEMP_AGE_MS
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) {
                try {
                    f.delete()
                } catch (e: Exception) {
                    org.edranor.omnix.backoffice.util.BackofficeLogger.warn("PdfDocumentSupport", "Failed to delete stale temp PDF '${f.name}': ${e.message ?: e::class.simpleName}", e)
                }
            }
        }
    }
}

internal object PdfTextUtils {
    private val COMBINING_MARKS = Regex("\\p{InCombiningDiacriticalMarks}+")

    fun safeTempOrderRef(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifBlank { "order" }

    fun sanitizeText(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val preNormalized = input
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2013', '-')
            .replace('\u2014', '-')
            .replace('\u2022', '-')
            .replace('\u2026', '.')
            .replace('\u00A0', ' ')
            .replace("€", "EUR ")
            .replace("Ł", "L")
            .replace("ł", "l")
            .replace("Đ", "D")
            .replace("đ", "d")
            .replace("Ø", "O")
            .replace("ø", "o")
            .replace("ß", "ss")
            .replace("Æ", "AE")
            .replace("æ", "ae")
            .replace("Œ", "OE")
            .replace("œ", "oe")

        val out = StringBuilder(preNormalized.length)
        for (ch in preNormalized) {
            val code = ch.code
            if (code in 32..126 || code in 160..255) {
                out.append(ch)
            } else if (ch == '\t' || ch == '\n' || ch == '\r') {
                out.append(' ')
            } else {
                // Transliterate accented Latin letters (e.g. č -> c, ř -> r, ž -> z, ą -> a) cleanly
                val decomposed = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKD)
                val stripped = COMBINING_MARKS.replace(decomposed, "")
                val clean = stripped.filter { it.code in 32..126 || it.code in 160..255 }
                if (clean.isNotEmpty()) {
                    out.append(clean)
                } else {
                    out.append(' ')
                }
            }
        }
        return out.toString()
    }

    fun sanitizeCurrency(sym: String): String = when (sym) {
        "£" -> "£"
        "$" -> "$"
        "€" -> "EUR "
        else -> sanitizeText(sym)
    }

    fun splitAddressLines(address: String?): List<String> {
        if (address.isNullOrBlank()) return emptyList()
        val rawLines = address.lines().map { it.trim() }.filter { it.isNotBlank() }
        return if (rawLines.size == 1 && rawLines[0].contains(",")) {
            rawLines[0].split(",").map { it.trim() }.filter { it.isNotBlank() }
        } else {
            rawLines
        }
    }

    fun formatPaymentMethod(method: String, isPaid: Boolean): String = when (method.uppercase()) {
        "PAYPAL", "PAYPAL_INVOICE", "PAYPAL_EXPRESS" -> if (isPaid) "PayPal" else "PayPal Invoice"
        "STRIPE", "CARD" -> "Card / Stripe"
        "BACS", "BANK_TRANSFER" -> "Direct Bank Transfer (BACS)"
        "CHEQUE" -> "Cheque"
        "POSTAL_ORDER" -> "Postal Order"
        "INVOICE" -> "Commercial Invoice"
        else -> method.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    }

    fun wrapWords(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        val current = StringBuilder()
        for (word in words) {
            if (current.isEmpty()) {
                current.append(word)
            } else if (current.length + 1 + word.length <= maxChars) {
                current.append(' ').append(word)
            } else {
                lines.add(current.toString())
                current.setLength(0)
                current.append(word)
            }
        }
        if (current.isNotEmpty()) {
            lines.add(current.toString())
        }
        return lines
    }
}
