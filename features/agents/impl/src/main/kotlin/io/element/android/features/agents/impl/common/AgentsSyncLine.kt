/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The line at the top of the screens that follow the platform (W5 § 1): «Updating…» while it catches up, «No connection» while it
 * waits for the network, nothing otherwise. The content moves down for it.
 */
@Composable
internal fun AgentsSyncLine(
    line: SyncLine?,
    modifier: Modifier = Modifier,
) {
    // The line that leaves keeps its words while it shrinks
    var shown by remember { mutableStateOf(line) }
    if (line != null) shown = line
    AnimatedVisibility(
        visible = line != null,
        modifier = modifier,
        enter = expandVertically(),
        exit = shrinkVertically(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (shown) {
                SyncLine.NoConnection -> Icon(
                    imageVector = CompoundIcons.Offline(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(16.sp.toDp()),
                )
                SyncLine.Updating, null -> CircularProgressIndicator(modifier = Modifier.size(14.sp.toDp()), strokeWidth = 2.dp)
            }
            Text(
                text = stringResource(
                    if (shown == SyncLine.NoConnection) SpiralStrings.screen_feed_sync_no_connection else SpiralStrings.screen_feed_sync_updating
                ),
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun AgentsSyncLinePreview() = ElementPreview {
    Column {
        AgentsSyncLine(line = SyncLine.Updating)
        AgentsSyncLine(line = SyncLine.NoConnection)
    }
}
