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

@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.edranor.omnix.backoffice.util

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGColorSpaceCreateDeviceGray
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreImage.CIContext
import platform.CoreImage.CIFilter
import platform.CoreImage.filterWithName
import platform.CoreImage.kCIFormatR8
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Foundation.setValue

actual fun generateQrCodeMatrix(content: String, size: Int): Array<BooleanArray>? {
    if (content.isBlank()) return null
    return try {
        val filter = CIFilter.filterWithName("CIQRCodeGenerator") ?: return null
        val utf8Bytes = content.encodeToByteArray()
        val inputData = utf8Bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = utf8Bytes.size.convert())
        }
        filter.setValue(inputData, forKey = "inputMessage")
        filter.setValue("M", forKey = "inputCorrectionLevel")
        val ciImage = filter.outputImage ?: return null
        val extent = ciImage.extent
        val width = extent.useContents { this.size.width.toInt() }
        val height = extent.useContents { this.size.height.toInt() }
        if (width <= 0 || height <= 0) return null

        val pixels = ByteArray(width * height)
        val colorSpace = CGColorSpaceCreateDeviceGray() ?: return null
        try {
            val ciContext = CIContext.context()
            pixels.usePinned { pinned ->
                ciContext.render(
                    image = ciImage,
                    toBitmap = pinned.addressOf(0),
                    rowBytes = width.convert(),
                    bounds = extent,
                    format = kCIFormatR8,
                    colorSpace = colorSpace,
                )
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }

        // CoreImage renders into raw bitmaps with a bottom-left origin, whereas QrCodeCanvas
        // draws row 0 at the top; flip vertically so QR finder-pattern chirality is preserved.
        Array(height) { y ->
            val srcRow = height - 1 - y
            BooleanArray(width) { x ->
                (pixels[srcRow * width + x].toInt() and 0xff) < 128
            }
        }
    } catch (e: Exception) {
        BackofficeLogger.warn("QrCodeGenerator", "Failed to encode iOS CoreImage QR matrix: ${e.message ?: e::class.simpleName}", e)
        null
    }
}
