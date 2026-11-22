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

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * KMP-safe currency and fixed-decimal formatting utility.
 * Eliminates JVM-specific `String.format` calls and duplicated currency-symbol switches across `commonMain`.
 */
object CurrencyFormatter {
    const val DEFAULT_CURRENCY: String = "GBP"

    fun symbolFor(currencyCode: String?): String = when (currencyCode?.trim()?.uppercase()) {
        "GBP", "", null -> "£"
        "USD" -> "$"
        "EUR" -> "€"
        "CAD" -> "CA$"
        "AUD" -> "A$"
        "CHF" -> "CHF "
        "JPY" -> "¥"
        else -> "${currencyCode.trim().uppercase()} "
    }

    fun formatDecimal(value: Double, decimals: Int = 2): String {
        val clampedDecimals = decimals.coerceIn(0, 6)
        if (value.isNaN() || value.isInfinite()) {
            return if (clampedDecimals == 0) "0" else "0." + "0".repeat(clampedDecimals)
        }
        var factor = 1L
        repeat(clampedDecimals) { factor *= 10L }
        val scaled = (abs(value) * factor).roundToLong()
        val sign = if (value < 0.0 && scaled != 0L) "-" else ""
        if (clampedDecimals == 0) {
            return "$sign$scaled"
        }
        val whole = scaled / factor
        val frac = (scaled % factor).toString().padStart(clampedDecimals, '0')
        return "$sign$whole.$frac"
    }

    fun formatMoney(
        amount: Double,
        currencyCode: String? = DEFAULT_CURRENCY,
    ): String {
        val sym = symbolFor(currencyCode)
        val formattedAbs = formatDecimal(abs(amount), decimals = 2)
        val isNegative = amount < 0.0 && formattedAbs != "0.00"
        return if (isNegative) "-$sym$formattedAbs" else "$sym$formattedAbs"
    }

    fun formatMoneyCompact(
        amount: Double,
        currencyCode: String? = DEFAULT_CURRENCY,
    ): String {
        val sym = symbolFor(currencyCode)
        val scaled = (abs(amount) * 100.0).roundToLong()
        val isNegative = amount < 0.0 && scaled != 0L
        val sign = if (isNegative) "-" else ""
        return if (scaled % 100L == 0L) {
            "$sign$sym${scaled / 100L}"
        } else {
            val whole = scaled / 100L
            val frac = (scaled % 100L).toString().padStart(2, '0')
            "$sign$sym$whole.$frac"
        }
    }

    fun formatPercent(value: Double, decimals: Int = 1): String =
        "${formatDecimal(value, decimals)}%"
}
