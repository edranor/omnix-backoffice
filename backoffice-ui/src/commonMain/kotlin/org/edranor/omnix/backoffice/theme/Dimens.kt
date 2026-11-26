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

import androidx.compose.ui.unit.dp

object Dimens {
    val paddingTiny = 4.dp
    val paddingSmall = 8.dp
    val paddingMedium = 16.dp
    val paddingLarge = 24.dp
    val paddingExtraLarge = 32.dp

    val cardElevation = 1.dp
    val dividerThickness = 1.dp
    val borderThickness = 1.dp

    val spacingTiny = 4.dp
    val spacingSmall = 8.dp
    val spacingMedium = 12.dp
    val spacingLarge = 16.dp
    val spacingExtraLarge = 24.dp

    val navRailWidth = 72.dp
    val statusPillHeight = 28.dp
    val badgePaddingHorizontal = 8.dp
    val badgePaddingVertical = 4.dp

    /** Minimum touch target dimension for iPad / touch-screen ergonomics (HIG 44pt / Material 48dp). */
    val minTouchTarget = 48.dp
    /** Comfortable minimum height for primary/secondary interactive buttons on touch and desktop. */
    val buttonMinHeight = 44.dp
    /** Minimum height for interactive filter chips / segmented toggles. */
    val touchChipMinHeight = 40.dp
}
