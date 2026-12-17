/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/** The bottom row (W12 § 5): loading, a button after a failure or ten empty pages, nothing at the end. One height for all. */
@Composable
internal fun FeedBottomRow(more: FeedMoreRow, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (more) {
            is FeedMoreRow.Failed -> TextButton(
                text = stringResource(SpiralStrings.screen_agent_activity_load_more_failed),
                onClick = onClick,
                size = ButtonSize.Medium,
            )
            FeedMoreRow.Paused -> TextButton(
                text = stringResource(CommonStrings.action_load_more),
                onClick = onClick,
                size = ButtonSize.Medium,
            )
            FeedMoreRow.Idle, FeedMoreRow.Loading -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(SpiralStrings.screen_agent_activity_load_more),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            FeedMoreRow.Exhausted -> Unit
        }
    }
}

/** Unavailable and failed: words and Retry, centred, scrolled when the font is large; never an empty feed. Empty states have no Retry. */
@Composable
internal fun FeedEmptyState(icon: ImageVector, title: String, message: String, contentPadding: PaddingValues, onRetry: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconSecondary, modifier = Modifier.size(32.dp))
        Text(
            text = title,
            style = ElementTheme.typography.fontHeadingSmMedium,
            color = ElementTheme.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = message,
            style = ElementTheme.typography.fontBodyMdRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (onRetry != null) {
            Button(
                text = stringResource(CommonStrings.action_retry),
                onClick = onRetry,
                modifier = Modifier.testTag(TestTags.spiralFeedRetry),
            )
        }
    }
}

/** «Updating…» or «No connection» in a capsule over the list's top: it never moves a row. */
@Composable
internal fun FeedSyncCapsule(line: SyncLine?) {
    AnimatedVisibility(visible = line != null, enter = fadeIn(), exit = fadeOut()) {
        Row(
            modifier = Modifier
                .background(ElementTheme.colors.bgSubtleSecondary, CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (line == SyncLine.NoConnection) {
                Icon(
                    imageVector = CompoundIcons.Offline(),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(14.dp)
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
            }
            Text(
                text = stringResource(
                    if (line == SyncLine.NoConnection) SpiralStrings.screen_feed_sync_no_connection else SpiralStrings.screen_feed_sync_updating
                ),
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textSecondary,
            )
        }
    }
}
