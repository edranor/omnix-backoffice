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

package org.edranor.omnix.backoffice.storefront

import org.edranor.omnix.backoffice.storefront.domain.formatNumismaticTitle
import kotlin.test.Test
import kotlin.test.assertEquals

class SpecimenDescriptionFormatterTest {

    @Test
    fun testFormatNumismaticTitleReordersYearBeforeFaceValue() {
        assertEquals(
            "Great Britain 1944 Half Crown (GVF)",
            formatNumismaticTitle("Great Britain Half Crown 1944 (GVF)")
        )
        assertEquals(
            "Bahrain 1965 5 Fils",
            formatNumismaticTitle("Bahrain 5 Fils 1965")
        )
        assertEquals(
            "Chile 1982 10 Peso",
            formatNumismaticTitle("Chile 10 Peso 1982")
        )
        assertEquals(
            "Indonesia 1994 25 Rupiah",
            formatNumismaticTitle("Indonesia 25 Rupiah 1994")
        )
        assertEquals(
            "Sweden 1970 50 Ore",
            formatNumismaticTitle("Sweden 50 Ore 1970")
        )
        assertEquals(
            "South Africa 1987 50 Cents",
            formatNumismaticTitle("South Africa 50 Cents 1987")
        )
    }

    @Test
    fun testFormatNumismaticTitlePreservesAlreadyReorderedOrYearFirstTitles() {
        assertEquals(
            "1902 Great Britain Edward VII Gold Sovereign - Matte Proof",
            formatNumismaticTitle("1902 Great Britain Edward VII Gold Sovereign - Matte Proof")
        )
        assertEquals(
            "Great Britain 1944 Half Crown",
            formatNumismaticTitle("Great Britain 1944 Half Crown")
        )
    }
}
