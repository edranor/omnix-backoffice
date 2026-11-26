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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.window.DialogProperties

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

    /**
     * Dialog properties disabling narrow platform-default width caps so responsive
     * [omnixDialogSize] bounds work consistently on desktop and iPad portrait/Split View.
     */
    val dialogProperties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false)

    /** Standard neutral container color for modal dialogs. */
    @Composable
    fun containerColor(): Color = MaterialTheme.colorScheme.surface

    /** Subtle hairline border used around modal dialogs in light and dark themes. */
    @Composable
    fun borderStroke(): BorderStroke = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

/**
 * Responsive dialog sizing modifier that caps width/height on desktop while shrinking gracefully
 * on iPad portrait, Split View, and when the on-screen keyboard is presented.
 */
fun Modifier.omnixDialogSize(
    maxWidth: Dp,
    maxHeight: Dp = 780.dp,
    widthFraction: Float = 0.94f,
): Modifier = this
    .fillMaxWidth(widthFraction)
    .widthIn(max = maxWidth)
    .heightIn(max = maxHeight)
    .imePadding()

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
