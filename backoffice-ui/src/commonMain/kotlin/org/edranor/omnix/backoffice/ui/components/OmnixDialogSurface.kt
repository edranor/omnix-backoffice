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

package org.edranor.omnix.backoffice.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared visual tokens for modal dialog containers matching Omnix Desktop (`OmnixDialogDefaults`).
 */
object OmnixDialogDefaults {
    /** Standard corner shape for modal dialog containers. */
    val Shape: Shape = RoundedCornerShape(16.dp)

    /** Zero tonal elevation so dialog surfaces stay neutral without primary-color tinting. */
    val TonalElevation: Dp = 0.dp

    /** Standard drop shadow elevation separating modal dialogs from the scrim. */
    val ShadowElevation: Dp = 8.dp

    /** Standard neutral container color for modal dialogs. */
    @Composable
    fun containerColor(): Color = MaterialTheme.colorScheme.surface

    /** Subtle hairline border used around modal dialogs in light and dark themes. */
    @Composable
    fun borderStroke(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

/**
 * Canonical surface container for custom Omnix modal dialogs, providing consistent shape,
 * neutral surface color, zero tonal elevation, subtle border, and drop shadow.
 */
@Composable
fun OmnixDialogSurface(
    modifier: Modifier = Modifier,
    shape: Shape = OmnixDialogDefaults.Shape,
    color: Color = OmnixDialogDefaults.containerColor(),
    contentColor: Color = contentColorFor(color),
    tonalElevation: Dp = OmnixDialogDefaults.TonalElevation,
    shadowElevation: Dp = OmnixDialogDefaults.ShadowElevation,
    border: BorderStroke? = OmnixDialogDefaults.borderStroke(),
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = color,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        content = content,
    )
}
