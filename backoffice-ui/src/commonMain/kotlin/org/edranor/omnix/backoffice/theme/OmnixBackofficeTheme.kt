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

/**
 * Semantic design tokens used across Omnix Backoffice UI screens and dialogs.
 */
object OmnixColors {
    val Navy = OmnixNavy
    val Blue = OmnixBlue
    val Teal = OmnixTeal

    // Semantic status & feedback colors
    val Success = Color(0xFF2E7D32)
    val SuccessDark = Color(0xFF1B5E20)
    val SuccessContainer = Color(0xFFE8F5E9)
    val SuccessBorder = Color(0xFFA5D6A7)

    val Warning = Color(0xFFE65100)
    val WarningDark = Color(0xFFBF360C)
    val WarningAccent = Color(0xFFF57C00)
    val WarningAmber = Color(0xFFF57F17)
    val WarningContainer = Color(0xFFFFF3E0)
    val WarningContainerSoft = Color(0xFFFFF8E1)
    val WarningBorder = Color(0xFFFFE082)

    val Error = ErrorPillText
    val ErrorDark = Color(0xFFB71C1C)
    val ErrorContainer = ErrorPillBg
    val ErrorContainerSoft = Color(0xFFFDECEA)
    val ErrorBorder = Color(0xFFEF9A9A)

    val Info = Color(0xFF1565C0)
    val InfoContainer = Color(0xFFEFF6FF)
    val InfoContainerStrong = Color(0xFFE3F2FD)
    val InfoBorder = Color(0xFF90CAF9)
    val TealDark = Color(0xFF00695C)
    val TealAccent = Color(0xFF00796B)
    val PurpleAccent = Color(0xFF6A1B9A)
    val PurpleText = Color(0xFF7B1FA2)
    val PurpleContainer = Color(0xFFF3E5F5)
    val PurpleBorder = Color(0xFFCE93D8)
    val DeepPurple = Color(0xFF512DA8)
    val DeepPurpleContainer = Color(0xFFEDE7F6)
    val Slate = Color(0xFF546E7A)
    val SlateDark = Color(0xFF334155)
    val SlateMedium = Color(0xFF475569)
    val SlateMuted = Color(0xFF64748B)

    // Neutral surfaces & text
    val SurfaceBackground = Color(0xFFF8FAFD)
    val SurfaceCanvas = Color(0xFFF8FAFC)
    val SurfaceMuted = Color(0xFFF0F4FA)
    val SurfaceSubtle = Color(0xFFF1F5F9)
    val SurfaceTint = Color(0xFFFAFAFA)
    val SurfaceBorderSubtle = Color(0xFFE2E8F0)
    val NeutralPillBg = EndedPillBg
    val NeutralText = Color(0xFF424242)
    val NeutralMuted = Color(0xFF757575)
    val InkDark = Color(0xFF212121)
}

/**
 * Storefront CMS theme preset color swatches centralized in the theme layer.
 */
data class StorefrontThemeSwatch(
    val code: String,
    val title: String,
    val primary: Color,
    val secondary: Color,
)

object StorefrontThemeSwatches {
    val presets: List<StorefrontThemeSwatch> = listOf(
        StorefrontThemeSwatch("OMNIX_CLASSIC", "Omnix Classic", OmnixNavy, OmnixBlue),
        StorefrontThemeSwatch("DARK_VELVET", "Dark Velvet", Color(0xFF1B4D3E), OmnixColors.Success),
        StorefrontThemeSwatch("ROYAL_GOLD", "Royal Gold", Color(0xFF8B0000), Color(0xFFDAA520)),
        StorefrontThemeSwatch("HERITAGE_GOLD", "Heritage Gold", Color(0xFF78350F), Color(0xFFB45309)),
        StorefrontThemeSwatch("ROYAL_NAVY", "Royal Navy", Color(0xFF1E3A8A), Color(0xFF1D4ED8)),
        StorefrontThemeSwatch("PHILATELIC_CRIMSON", "Philatelic Crimson", Color(0xFF881337), Color(0xFF9F1239)),
        StorefrontThemeSwatch("SLATE_MODERN", "Slate Modern", Color(0xFF1E293B), OmnixColors.SlateDark),
    )
}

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
