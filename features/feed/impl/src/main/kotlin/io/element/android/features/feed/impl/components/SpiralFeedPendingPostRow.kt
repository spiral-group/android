/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.matrix.ui.model.getBestName
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The person's post on its way, or refused (W12 § 4): on top of Latest, under the pinned card. Refused, it says why in the server's
 * words, with Retry and Discard; nothing is sent again by itself.
 */
@Composable
internal fun SpiralFeedPendingPostRow(
    pending: PendingPost,
    ownUser: MatrixUser,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(TestTags.spiralFeedPending)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(avatarData = ownUser.getAvatarData(AvatarSize.TimelineSender), avatarType = AvatarType.User)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = ownUser.getBestName(),
                style = ElementTheme.typography.fontBodyLgMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pending.text,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
            Column(modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                when (pending.delivery) {
                    FeedDelivery.Sending -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(CommonStrings.common_sending),
                            style = ElementTheme.typography.fontBodySmRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                    }
                    is FeedDelivery.Failed -> Failed(error = pending.error, onRetry = onRetry, onDiscard = onDiscard)
                }
            }
        }
    }
}

@Composable
private fun Failed(error: FeedError?, onRetry: () -> Unit, onDiscard: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = CompoundIcons.ErrorSolid(),
                contentDescription = null,
                tint = ElementTheme.colors.iconCriticalPrimary,
                modifier = Modifier.size(16.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(SpiralStrings.screen_feed_post_send_failed),
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = ElementTheme.colors.textCriticalPrimary,
                )
                Text(
                    // Only the message: the title is the row's «Couldn't post».
                    text = feedPostRefusal(error ?: FeedError.Transport, dailyCap = null).message(),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textCriticalPrimary,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(text = stringResource(CommonStrings.action_retry), onClick = onRetry, size = ButtonSize.Small)
            TextButton(text = stringResource(CommonStrings.action_discard), onClick = onDiscard, size = ButtonSize.Small, destructive = true)
        }
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralFeedPendingPostRowPreview() = ElementPreview {
    val user = MatrixUser(UserId("@mira:spiral.md"), displayName = "Mira")
    Column {
        SpiralFeedPendingPostRow(
            pending = PendingPost("k1", "Morning walk by the river, the first frost of the year.", FeedDelivery.Sending, null),
            ownUser = user,
            onRetry = {},
            onDiscard = {},
        )
        SpiralFeedPendingPostRow(
            pending = PendingPost(
                "k2",
                "Morning walk by the river, the first frost of the year.",
                FeedDelivery.Failed(FeedFailureCode("transport")),
                FeedError.Transport
            ),
            ownUser = user,
            onRetry = {},
            onDiscard = {},
        )
    }
}
