/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.joinroom.impl

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.agents.api.rules.AssistantInvite
import io.element.android.libraries.designsystem.atomic.pages.HeaderFooterPage
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.designsystem.R as DesignSystemR

/**
 * What the join screen draws (W10 § 5.7): the person's own assistant's page, a blank wait while whose assistant asks is read, else
 * Element's page, [joinRoomView]. Start sends the accept; nothing here accepts by itself.
 */
@Composable
internal fun SpiralJoinRoomContent(
    state: JoinRoomState,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    joinRoomView: @Composable () -> Unit,
) {
    val invite = (state.joinAuthorisationStatus as? JoinAuthorisationStatus.IsInvited)?.inviteData
    when {
        state.assistantInvite == AssistantInvite.Own && invite != null -> AssistantJoinView(
            onStartClick = { state.eventSink(JoinRoomEvent.AcceptInvite(invite)) },
            onBackClick = onBackClick,
            modifier = modifier,
        )
        state.assistantInvite == AssistantInvite.Unconfirmed(isReading = true) -> AssistantJoinWaitView(onBackClick = onBackClick, modifier = modifier)
        else -> joinRoomView()
    }
}

/**
 * The person's own assistant's invite, opened from Chats (W10 § 5.7): what the assistant does, and Start, which is the only way in.
 * Nothing declines it, and nothing here joins by itself (ADR-0017).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantJoinView(
    onStartClick: () -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HeaderFooterPage(
        modifier = modifier,
        isScrollable = true,
        contentPadding = PaddingValues(all = 24.dp),
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBackClick) },
                title = { Text(text = stringResource(SpiralStrings.screen_roomlist_assistant_invite_name)) },
            )
        },
        content = {
            Column(
                modifier = Modifier.spiralReadableWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                // Smaller with a large font, so that the words come first
                val sparkHeight = if (LocalDensity.current.fontScale > 1.5f) 112.dp else 168.dp
                Image(
                    painter = painterResource(DesignSystemR.drawable.spiral_spark),
                    contentDescription = null,
                    modifier = Modifier.heightIn(max = sparkHeight),
                )
                Text(
                    text = stringResource(SpiralStrings.screen_assistant_invite_title),
                    style = ElementTheme.typography.fontHeadingLgBold,
                    color = ElementTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Feature(text = stringResource(SpiralStrings.screen_assistant_invite_reminders), icon = CompoundIcons.Time())
                    Feature(text = stringResource(SpiralStrings.screen_assistant_invite_contacts), icon = CompoundIcons.User())
                    Feature(text = stringResource(SpiralStrings.screen_assistant_invite_summaries), icon = CompoundIcons.ListBulleted())
                }
                Text(
                    text = stringResource(SpiralStrings.screen_assistant_invite_privacy),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        },
        footer = {
            val hint = stringResource(SpiralStrings.a11y_assistant_invite_start_hint)
            Button(
                text = stringResource(SpiralStrings.screen_assistant_invite_start),
                onClick = onStartClick,
                size = ButtonSize.Large,
                modifier = Modifier
                    .spiralReadableWidth()
                    .padding(top = 12.dp)
                    .semantics { onClick(label = hint, action = null) },
            )
        },
    )
}

@Composable
private fun Feature(text: String, icon: ImageVector) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(ElementTheme.colors.iconAccentPrimary.copy(alpha = 0.12f), RoundedCornerShape(SpiralRadius.block)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary)
        }
        Text(
            text = text,
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Whose assistant asks isn't known yet: a page of the final size with nothing on it, so that no stranger's invite flashes before the
 * person's own assistant's page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantJoinWaitView(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    HeaderFooterPage(
        modifier = modifier,
        topBar = { TopAppBar(navigationIcon = { BackButton(onClick = onBackClick) }, title = {}) },
        content = { Box(Modifier.fillMaxSize()) },
    )
}

@PreviewsDayNight
@Composable
internal fun AssistantJoinViewPreview() = ElementPreview {
    AssistantJoinView(onStartClick = {}, onBackClick = {})
}

@PreviewsDayNight
@Composable
internal fun AssistantJoinWaitViewPreview() = ElementPreview {
    AssistantJoinWaitView(onBackClick = {})
}
