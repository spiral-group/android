/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.Button

private val readableWidth = 640.dp

/**
 * The content column of a settings, entry, join or welcome page: as wide as the screen up to 640 dp, then centred (AD19).
 * Lists, the feed and the chat use the whole width.
 */
fun Modifier.spiralReadableWidth(): Modifier = fillMaxWidth()
    .wrapContentWidth()
    .widthIn(max = readableWidth)
    .fillMaxWidth()

@Preview(widthDp = 800)
@Composable
internal fun SpiralReadableWidthPreview() = ElementPreview {
    Box(modifier = Modifier.spiralReadableWidth()) {
        Button(
            text = "640 dp",
            onClick = {},
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
