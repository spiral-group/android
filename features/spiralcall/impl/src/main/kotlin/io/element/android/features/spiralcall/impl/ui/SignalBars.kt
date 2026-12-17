/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.element.android.libraries.spiral.strings.SpiralStrings

/** Signal bars, 0–3 (W7 § 2): «Signal strength N of 3». */
@Composable
fun SignalBars(bars: Int, color: Color, modifier: Modifier = Modifier) {
    val description = stringResource(SpiralStrings.a11y_native_call_signal, bars)
    Canvas(modifier = modifier.size(14.dp, 12.dp).semantics { contentDescription = description }) {
        val width = size.width / 5
        for (i in 0 until 3) {
            val height = size.height * (i + 1) / 3
            drawRoundRect(
                color = if (i < bars) color else color.copy(alpha = 0.3f),
                topLeft = Offset(x = i * width * 2, y = size.height - height),
                size = Size(width, height),
                cornerRadius = CornerRadius(width / 3),
            )
        }
    }
}
