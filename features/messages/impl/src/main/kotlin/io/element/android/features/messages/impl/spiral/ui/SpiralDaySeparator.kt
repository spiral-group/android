/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.timeline.model.virtual.TimelineItemDaySeparatorModel
import io.element.android.features.messages.impl.timeline.model.virtual.aTimelineItemDaySeparatorModel
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text

/** The day, small and quiet, on a chip where the picture is drawn; more room above than below (iOS `SeparatorRoomTimelineView`). */
@Composable
internal fun SpiralDaySeparator(model: TimelineItemDaySeparatorModel, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 36.dp, end = 36.dp, top = 16.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = model.formattedDate,
            style = ElementTheme.typography.fontBodyXsMedium.copy(fontWeight = FontWeight.SemiBold),
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier
                .chatBackgroundChip()
                .semantics { heading() },
        )
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralDaySeparatorPreview() = ElementPreview {
    SpiralChatBackground {
        SpiralDaySeparator(aTimelineItemDaySeparatorModel("Monday, 8 January 2007"))
    }
}
