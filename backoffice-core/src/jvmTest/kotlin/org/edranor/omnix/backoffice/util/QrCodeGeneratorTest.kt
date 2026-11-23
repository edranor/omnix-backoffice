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

package org.edranor.omnix.backoffice.util

import org.junit.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class QrCodeGeneratorTest {

    @Test
    fun testGenerateQrCodeMatrixReturnsValidMatrix() {
        val payload = """{"v":1,"name":"Sample Coin Shop","url":"https://store.example.com","token":"test_token"}"""
        val matrix = generateQrCodeMatrix(payload, size = 33)
        assertNotNull(matrix, "QR code matrix should be successfully generated")
        assertTrue(matrix.isNotEmpty())
        assertTrue(matrix[0].isNotEmpty())
        assertTrue(matrix.size >= 21) // QR codes are at least 21x21 modules
    }
}
