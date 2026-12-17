/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Text

/**
 * "New" between two hairlines, centred and in sentence case as the day is (W3 § 3; iOS `ReadMarkerRoomTimelineView`). Upstream drew it in
 * capitals at the end, over one rule.
 */
@Composable
internal fun SpiralReadMarker(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Rule(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.screen_room_timeline_read_marker_title),
            style = ElementTheme.typography.fontBodyXsMedium.copy(fontWeight = FontWeight.SemiBold),
            // textActionAccent reads 4.65:1 on the dark surface, under the floor (iOS)
            color = ElementTheme.colors.textLinkExternal,
            modifier = Modifier.chatBackgroundChip(),
        )
        Rule(Modifier.weight(1f))
    }
}

@Composable
private fun Rule(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier.height(0.5.dp), thickness = 0.5.dp, color = ElementTheme.colors.borderAccentPrimary)
}

@PreviewsDayNight
@Composable
internal fun SpiralReadMarkerPreview() = ElementPreview {
    SpiralChatBackground {
        SpiralReadMarker()
    }
}
