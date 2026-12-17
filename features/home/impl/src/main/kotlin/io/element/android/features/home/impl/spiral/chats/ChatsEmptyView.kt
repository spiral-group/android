/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.chats

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.R
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralIcons
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.ui.strings.CommonStrings

/** No chats, whatever the filters. */
@Composable
internal fun ChatsEmptyView(
    banner: ChatsBanner?,
    onBannerAction: (ChatsBanner, ChatsBannerAction) -> Unit,
    onStartChatClick: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    EmptyLayout(
        banner = banner,
        onBannerAction = onBannerAction,
        title = stringResource(R.string.screen_roomlist_empty_title),
        message = stringResource(R.string.screen_roomlist_empty_message),
        contentPadding = contentPadding,
        modifier = modifier,
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            text = stringResource(CommonStrings.action_start_chat),
            leadingIcon = IconSource.Vector(CompoundIcons.Plus()),
            onClick = onStartChatClick,
        )
    }
}

/** Nothing is left by the filters. */
@Composable
internal fun ChatsNoMatchesView(
    title: String,
    message: String,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    EmptyLayout(
        title = title,
        message = message,
        contentPadding = contentPadding,
        modifier = modifier,
    )
}

/** Centred, and scrolls when it doesn't fit. */
@Composable
private fun EmptyLayout(
    title: String,
    message: String,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    banner: ChatsBanner? = null,
    onBannerAction: (ChatsBanner, ChatsBannerAction) -> Unit = { _, _ -> },
    action: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ChatsBannerSlot(banner = banner, onAction = onBannerAction)
            Spacer(modifier = Modifier.weight(1f))
            Column(
                modifier = Modifier
                    .widthIn(max = 424.dp)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    modifier = Modifier.size(48.dp),
                    painter = painterResource(SpiralIcons.chats),
                    contentDescription = null,
                    tint = ElementTheme.colors.iconSecondary,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    modifier = Modifier.semantics { heading() },
                    text = title,
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    color = ElementTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                action()
            }
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@PreviewsDayNight
@Composable
internal fun ChatsEmptyViewPreview() = ElementPreview {
    ChatsEmptyView(
        banner = null,
        onBannerAction = { _, _ -> },
        onStartChatClick = {},
        contentPadding = PaddingValues(),
    )
}
