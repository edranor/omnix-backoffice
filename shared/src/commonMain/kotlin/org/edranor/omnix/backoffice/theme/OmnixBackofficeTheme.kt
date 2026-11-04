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

package org.edranor.omnix.backoffice.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val OmnixNavy = Color(0xFF041E49)
val OmnixBlue = Color(0xFF1976D2)
val OmnixTeal = Color(0xFF009688)

val GradientStart = Color(0xFFD8E6FD)
val GradientEnd = Color(0xFFEBF2FD)

val ActivePillBg = Color(0xFFCCE8E4)
val ActivePillText = Color(0xFF003730)

val ReservedPillBg = Color(0xFFFDF7EB)
val ReservedPillText = Color(0xFF5A4A29)

val QueuedPillBg = Color(0xFFE8F2FF)
val QueuedPillText = Color(0xFF003355)

val SoldPillBg = Color(0xFFD1F0E0)
val SoldPillText = Color(0xFF1B402D)

val EndedPillBg = Color(0xFFEEEEEE)
val EndedPillText = Color(0xFF616161)

val ErrorPillBg = Color(0xFFFFEBEE)
val ErrorPillText = Color(0xFFC62828)

private val LightColorScheme = lightColorScheme(
    primary = OmnixBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD8E6FD),
    onPrimaryContainer = OmnixNavy,
    secondary = OmnixTeal,
    onSecondary = Color.White,
    secondaryContainer = ActivePillBg,
    onSecondaryContainer = ActivePillText,
    background = Color(0xFFF8FAFD),
    surface = Color.White,
    surfaceVariant = Color(0xFFF0F4FA),
    outline = Color(0xFFC4C7D0),
    outlineVariant = Color(0xFFE0E3EB),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF004BA0),
    onPrimaryContainer = Color(0xFFD8E6FD),
    secondary = Color(0xFF80CBC4),
    onSecondary = Color(0xFF003730),
    background = Color(0xFF1A1C1E),
    surface = Color(0xFF222428),
    surfaceVariant = Color(0xFF2E3136),
    outline = Color(0xFF8E9199),
    outlineVariant = Color(0xFF44474E),
)

@Composable
fun OmnixBackofficeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
