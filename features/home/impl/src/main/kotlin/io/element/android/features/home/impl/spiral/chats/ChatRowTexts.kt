/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.core.extensions.toSafeLength
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.roomListRoomName
import io.element.android.libraries.ui.strings.CommonStrings

/** The name, and the time at the end of its line. With a large font the time is under the name, so that neither is cut. */
@Composable
internal fun ChatRowNameLine(
    name: String?,
    time: String?,
    modifier: Modifier = Modifier,
    isHighlighted: Boolean = false,
    isMuted: Boolean = false,
    statusEmoji: String? = null,
) {
    if (hasLargeFont) {
        Column(modifier = modifier.fillMaxWidth()) {
            ChatRowName(name = name, isMuted = isMuted, statusEmoji = statusEmoji, maxLines = 2)
            if (time != null) {
                ChatRowTime(time = time, isHighlighted = isHighlighted)
            }
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ChatRowName(name = name, isMuted = isMuted, statusEmoji = statusEmoji, maxLines = 1, modifier = Modifier.weight(1f))
            if (time != null) {
                ChatRowTime(time = time, isHighlighted = isHighlighted)
            }
        }
    }
}

@Composable
private fun ChatRowName(
    name: String?,
    isMuted: Boolean,
    statusEmoji: String?,
    maxLines: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            modifier = Modifier
                .weight(1f, fill = false)
                .alignByBaseline()
                .clipToBounds(),
            text = name.orNoRoomName(),
            style = ElementTheme.typography.fontBodyLgMedium,
            fontStyle = FontStyle.Italic.takeIf { name == null },
            color = ElementTheme.colors.roomListRoomName,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
        // The other person's status in a DM, at the name's size, as iOS 1.0.4; the name gives way first
        if (statusEmoji != null) {
            Spacer(modifier = Modifier.width(4.dp))
            // On the name's first line when a large font wraps it
            Text(text = statusEmoji, style = ElementTheme.typography.fontBodyLgMedium, maxLines = 1, modifier = Modifier.alignByBaseline())
        }
        if (isMuted) {
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                modifier = Modifier.size(16.dp),
                imageVector = CompoundIcons.NotificationsOffSolid(),
                // The row says it
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
            )
        }
    }
}

@Composable
private fun ChatRowTime(
    time: String,
    isHighlighted: Boolean,
) {
    Text(
        text = time,
        style = ElementTheme.typography.fontBodySmMedium,
        color = if (isHighlighted) ElementTheme.colors.textActionAccent else ElementTheme.colors.textSecondary,
        maxLines = 1,
    )
}

@Composable
internal fun String?.orNoRoomName(): String = this?.toSafeLength(ellipsize = true) ?: stringResource(CommonStrings.common_no_room_name)
