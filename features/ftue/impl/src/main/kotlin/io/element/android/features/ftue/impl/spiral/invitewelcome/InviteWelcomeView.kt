/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.spiral.SpiralIconTile
import io.element.android.libraries.designsystem.spiral.spiralReadableWidth
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The invite welcome (W10 § 3.7, iOS `InviteWelcomeScreen`): the two avatars, the title, three cards (Say hello opens the chat; the
 * assistant and the games only tell), Message and Later. Back does nothing; while the chat opens both buttons wait.
 */
@Composable
fun InviteWelcomeView(
    state: InviteWelcomeState,
    onLater: () -> Unit,
    onOpenChat: (RoomId) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler {}
    val opening = state.opening
    val latestOnOpenChat by rememberUpdatedState(onOpenChat)
    LaunchedEffect(opening) { if (opening is AsyncAction.Success) latestOnOpenChat(opening.data) }
    val isOpening = opening.isLoading() || opening is AsyncAction.Success
    val colors = inviteWelcomeColors()
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .systemBarsPadding(),
    ) {
        val pageHeight = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = pageHeight)
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .spiralReadableWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(32.dp))
            AvatarPair(state, colors.ring)
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(SpiralStrings.screen_invite_welcome_together_title, state.inviterName),
                style = ElementTheme.typography.fontHeadingXlBold,
                color = ElementTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepCard(
                    color = colors.card,
                    icon = CompoundIcons.Chat(),
                    title = stringResource(SpiralStrings.screen_invite_welcome_step_say_hello_title, state.inviterName),
                    subtitle = stringResource(SpiralStrings.screen_invite_welcome_step_say_hello_subtitle, state.inviterName),
                    onClick = { state.eventSink(InviteWelcomeEvent.Message) }.takeUnless { isOpening },
                )
                // The assistant's invitation and the games live in Chats: these two tell, they open nothing
                StepCard(
                    color = colors.card,
                    icon = CompoundIcons.Host(),
                    title = stringResource(SpiralStrings.screen_invite_welcome_step_assistant_title),
                    subtitle = stringResource(SpiralStrings.screen_invite_welcome_step_assistant_subtitle),
                    onClick = null,
                )
                StepCard(
                    color = colors.card,
                    icon = CompoundIcons.Extensions(),
                    title = stringResource(SpiralStrings.screen_invite_welcome_step_play_title),
                    subtitle = stringResource(SpiralStrings.screen_invite_welcome_step_play_subtitle),
                    onClick = null,
                )
            }
            Spacer(modifier = Modifier.weight(1f).heightIn(min = 24.dp))
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    text = stringResource(SpiralStrings.screen_invite_welcome_message_action, state.inviterName),
                    onClick = { state.eventSink(InviteWelcomeEvent.Message) },
                    enabled = !isOpening,
                    showProgress = isOpening,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.spiralInviteWelcomeMessage),
                )
                OutlinedButton(
                    text = stringResource(SpiralStrings.screen_invite_welcome_later),
                    onClick = onLater,
                    enabled = !isOpening,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.spiralInviteWelcomeLater),
                )
            }
        }
    }
    if (opening is AsyncAction.Failure) {
        ErrorDialog(
            title = stringResource(CommonStrings.common_error),
            content = stringResource(SpiralStrings.spiral_screen_start_chat_error_starting_chat),
            onSubmit = { state.eventSink(InviteWelcomeEvent.DismissError) },
        )
    }
}

/** The inviter, and the person in front of them on a ring of the page's colour; one label for both. */
@Composable
private fun AvatarPair(state: InviteWelcomeState, ring: Color) {
    val label = stringResource(SpiralStrings.a11y_invite_welcome_avatars, state.inviterName)
    val overlap = AvatarSize.UserHeader.dp * 0.22f
    Row(modifier = Modifier.clearAndSetSemantics { contentDescription = label }) {
        Avatar(avatarData = state.inviterAvatar, avatarType = AvatarType.User)
        Box(
            modifier = Modifier
                .offset(x = -overlap)
                .background(ring, CircleShape)
                .padding(4.dp),
        ) {
            Avatar(avatarData = state.ownAvatar, avatarType = AvatarType.User)
        }
    }
}

@Composable
private fun StepCard(color: Color, icon: ImageVector, title: String, subtitle: String, onClick: (() -> Unit)?) {
    val shape = RoundedCornerShape(SpiralRadius.listCard)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(color, shape)
            // Read as one, a tappable card as its button
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SpiralIconTile(icon = icon)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = ElementTheme.typography.fontBodyLgMedium, color = ElementTheme.colors.textPrimary)
            Text(subtitle, style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textSecondary)
        }
        if (onClick != null) {
            Icon(imageVector = CompoundIcons.ChevronRight(), contentDescription = null, tint = ElementTheme.colors.iconTertiary)
        }
    }
}

internal class InviteWelcomeStatePreviewParam : PreviewParameterProvider<InviteWelcomeState> {
    override val values = sequenceOf(
        anInviteWelcomeState(),
        anInviteWelcomeState(inviterName = "emma"),
        anInviteWelcomeState(opening = AsyncAction.Loading),
        anInviteWelcomeState(opening = AsyncAction.Failure(IllegalStateException("offline"))),
    )
}

internal fun anInviteWelcomeState(
    inviterName: String = "Emma",
    opening: AsyncAction<RoomId> = AsyncAction.Uninitialized,
    eventSink: (InviteWelcomeEvent) -> Unit = {},
) = InviteWelcomeState(
    inviterName = inviterName,
    inviterAvatar = AvatarData("@emma:spiral.md", inviterName, null, AvatarSize.UserHeader),
    ownAvatar = AvatarData("@nina:spiral.md", "Nina", null, AvatarSize.UserHeader),
    opening = opening,
    eventSink = eventSink,
)

@PreviewsDayNight
@Composable
internal fun InviteWelcomeViewPreview(@PreviewParameter(InviteWelcomeStatePreviewParam::class) state: InviteWelcomeState) = ElementPreview {
    InviteWelcomeView(state = state, onLater = {}, onOpenChat = {})
}
