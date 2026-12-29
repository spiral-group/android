/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.Icon

/** Spiral's own glyphs, beside Compound's. The lighter layer of one is half as strong as its tint. */
object SpiralIcons {
    val chats = R.drawable.ic_spiral_chats
    val feed = R.drawable.ic_spiral_feed
    val calls = R.drawable.ic_spiral_calls
    val peek = R.drawable.ic_spiral_peek
    val peekLayers = R.drawable.ic_spiral_peek_layers

    /** The strength of a glyph's lighter layer, for what is drawn beside a glyph. */
    const val LIGHTER_LAYER_ALPHA = 0.5f
}

@Preview
@Composable
internal fun SpiralIconsPreview() = ElementPreview {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        listOf(SpiralIcons.chats, SpiralIcons.feed, SpiralIcons.calls, SpiralIcons.peek, SpiralIcons.peekLayers).forEach { icon ->
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = ElementTheme.colors.iconAccentPrimary,
            )
        }
    }
}
