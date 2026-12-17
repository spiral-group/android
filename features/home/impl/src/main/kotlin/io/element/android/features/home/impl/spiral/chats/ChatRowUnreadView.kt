/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text

private const val MAX_COUNT = 99L
private val markSize = 10.dp
private val badgeSize = 20.sp
private val mentionSize = 14.sp

/** For the eyes: the row says it in words. */
@Composable
internal fun ChatRowUnreadView(
    unread: ChatRowUnread,
    modifier: Modifier = Modifier,
) {
    when (unread) {
        ChatRowUnread.None -> Unit
        ChatRowUnread.Ring -> Box(
            modifier = modifier
                .size(markSize)
                .border(width = 1.5.dp, color = ElementTheme.colors.iconSecondary, shape = CircleShape)
        )
        ChatRowUnread.Dot -> Box(
            modifier = modifier
                .size(markSize)
                .background(ElementTheme.colors.iconAccentPrimary, CircleShape)
        )
        ChatRowUnread.Mention -> UnreadBadge(text = null, isMention = true, modifier = modifier)
        is ChatRowUnread.Count -> UnreadBadge(text = unread.text, isMention = unread.isMention, modifier = modifier)
    }
}

internal val ChatRowUnread.Count.text: String
    get() = if (value > MAX_COUNT) "$MAX_COUNT+" else value.toString()

/** Filled with the accent for every count, as on the board; a mention adds the "@". */
@Composable
private fun UnreadBadge(
    text: String?,
    isMention: Boolean,
    modifier: Modifier = Modifier,
) {
    val side = badgeSize.toDp()
    // "99+" has no letter that would tell its direction
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = modifier
                .sizeIn(minWidth = side, minHeight = side)
                .background(ElementTheme.colors.bgAccentRest, CircleShape)
                .padding(horizontal = if (text == null) 0.dp else 5.dp),
            horizontalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isMention) {
                Icon(
                    modifier = Modifier.size(mentionSize.toDp()),
                    imageVector = CompoundIcons.Mention(),
                    contentDescription = null,
                    tint = Color.White, // raw: white on the accent in both themes
                )
            }
            if (text != null) {
                Text(
                    text = text,
                    style = ElementTheme.typography.fontBodySmMedium,
                    color = Color.White, // raw: white on the accent in both themes
                    maxLines = 1,
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun ChatRowUnreadViewPreview() = ElementPreview {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            ChatRowUnread.Ring,
            ChatRowUnread.Dot,
            ChatRowUnread.Mention,
            ChatRowUnread.Count(2, isMention = false),
            ChatRowUnread.Count(42, isMention = false),
            ChatRowUnread.Count(100, isMention = false),
            ChatRowUnread.Count(5, isMention = true),
            ChatRowUnread.Count(100, isMention = true),
        ).forEach {
            ChatRowUnreadView(it)
        }
    }
}
