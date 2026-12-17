/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider

private val minHeight = 84.dp
private val horizontalPadding = 16.dp
private val verticalPadding = 11.dp
private val avatarGap = 16.dp
private const val LARGE_FONT_SCALE = 1.5f
private const val LARGEST_FONT_SCALE = 2f

/** The time goes under the name, which takes two lines. */
internal val hasLargeFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGE_FONT_SCALE

/** The avatar gives its place to the text. */
private val hasLargestFont: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDensity.current.fontScale >= LARGEST_FONT_SCALE

/** The geometry of every row of Chats, which is Element's (AD32): the avatar, and what stands beside it. */
@Composable
internal fun ChatRowLayout(
    avatar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .padding(horizontal = horizontalPadding, vertical = verticalPadding)
            .height(IntrinsicSize.Min),
    ) {
        if (!hasLargestFont) {
            avatar()
            Spacer(modifier = Modifier.width(avatarGap))
        }
        Column(
            modifier = Modifier.weight(1f),
            content = content,
        )
    }
}

/** From the text, as on the board. */
@Composable
internal fun ChatRowDivider(modifier: Modifier = Modifier) {
    val start = if (hasLargestFont) horizontalPadding else horizontalPadding + AvatarSize.RoomListItem.dp + avatarGap
    HorizontalDivider(modifier = modifier.padding(start = start))
}
