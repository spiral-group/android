/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.designsystem.spiral

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * «Try it — nothing is sent», over a catalogue template tried before it is sent: on its page and in its viewer (I7 § 1.4; iOS
 * `SpiralAppTryBanner`). One line in a capsule with a green dot; at large text the words wrap inside the width, the dot on the first line.
 */
@Composable
fun SpiralTryBanner(modifier: Modifier = Modifier) {
    val text = stringResource(SpiralStrings.screen_interactive_catalog_preview_try)
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
        modifier = modifier
            .background(ElementTheme.colors.bgSubtleSecondary, CircleShape) // a capsule, as iOS's SpiralAppTryBanner
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        // The dot on the middle of the first line's lower-case letters
        Box(Modifier.padding(top = 6.dp).size(8.dp).background(ElementTheme.colors.iconSuccessPrimary, CircleShape))
        Text(text = text, style = ElementTheme.typography.fontBodySmMedium, color = ElementTheme.colors.textPrimary)
    }
}

@Preview
@Composable
internal fun SpiralTryBannerPreview() = ElementPreview {
    SpiralTryBanner(Modifier.padding(16.dp))
}
