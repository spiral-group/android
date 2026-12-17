/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The quiet line under a message one of our agents' translation Tool skipped (docs/DESIGNS/skipped-translation-marker.md § 5): no reason,
 * no tap target and nothing about who, one line however many agents marked it.
 */
@Composable
internal fun SpiralNotTranslatedLine(modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(
            text = stringResource(SpiralStrings.screen_room_timeline_not_translated),
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.chatBackgroundChip(),
        )
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralNotTranslatedLinePreview() = ElementPreview {
    Column(modifier = Modifier.padding(16.dp)) {
        SpiralNotTranslatedLine()
    }
}
