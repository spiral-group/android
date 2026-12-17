/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.timeline.item.event.getAvatarUrl
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import io.element.android.libraries.ui.strings.CommonPlurals

/**
 * The thread's line under its root (W3 § 6.4; iOS `TimelineThreadSummaryView`): the thread icon, the count in the accent, the latest
 * replier and what they wrote. A chip on the picture. At large text sizes the count goes above the rest. Shown only with replies.
 */
@Composable
internal fun SpiralThreadSummary(
    threadInfo: TimelineItemThreadInfo.ThreadRoot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val replies = threadInfo.summary.numberOfReplies.toInt()
    val isLargeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
    val count = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = CompoundIcons.Threads(),
                contentDescription = null,
                tint = ElementTheme.colors.iconAccentPrimary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = pluralStringResource(CommonPlurals.common_replies, replies, replies),
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textActionAccent,
            )
        }
    }
    val latest = @Composable {
        threadInfo.summary.latestEvent.dataOrNull()?.let { event ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(
                    avatarData = AvatarData(
                        id = event.senderId.value,
                        name = event.senderProfile.getDisplayName(),
                        url = event.senderProfile.getAvatarUrl(),
                        size = AvatarSize.TimelineThreadLatestEventSender,
                    ),
                    avatarType = AvatarType.User,
                )
                Text(
                    text = event.senderProfile.getDisambiguatedDisplayName(event.senderId),
                    style = ElementTheme.typography.fontBodySmMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = ElementTheme.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                threadInfo.latestEventText?.let {
                    Text(
                        text = it,
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    // The line is as tall as its chip; its target is 48 dp
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        // Its target clips round the chip, which would cut the chip's shadow
        val chip = Modifier
            .chatBackgroundChip(isElevated = false)
            .padding(horizontal = 6.dp, vertical = 4.dp)
        if (isLargeText) {
            Column(modifier = chip, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                count()
                latest()
            }
        } else {
            Row(modifier = chip, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                count()
                latest()
            }
        }
    }
}
