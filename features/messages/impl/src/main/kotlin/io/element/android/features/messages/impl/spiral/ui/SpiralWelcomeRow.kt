/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.compound.tokens.spiral.generated.SpiralRadius
import io.element.android.features.messages.impl.spiral.welcome.SpiralWelcomeEvent
import io.element.android.features.messages.impl.spiral.welcome.SpiralWelcomeExtras
import io.element.android.features.messages.impl.spiral.welcome.SpiralWelcomeStarter
import io.element.android.features.messages.impl.spiral.welcome.SpiralWelcomeState
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.rememberPresenter
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralWelcomeContent
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.messageFromOtherBackground
import io.element.android.libraries.spiral.strings.SpiralStrings

/**
 * The assistant's welcome (W3 § 10.5): not a card, a bubble on the incoming side with the owner's first name. Under it, until the person
 * writes, three starters that send their request as the person's own message, or, without their AI consent, the way to allow AI. Only a
 * welcome that awaits its owner has a presenter: the others read nothing.
 */
@Composable
internal fun SpiralWelcomeRow(event: TimelineItem.Event, content: SpiralWelcomeContent, modifier: Modifier = Modifier) {
    val state = if (content.isPersonalAssistant && content.awaitsOwner) {
        val presenter: Presenter<SpiralWelcomeState> = LocalTimelineItemPresenterFactories.current.rememberPresenter(content)
        presenter.present()
    } else {
        null
    }
    SpiralWelcomeView(
        event = event,
        content = content,
        extras = state?.extras ?: SpiralWelcomeExtras.None,
        onEvent = { state?.eventSink?.invoke(it) },
        modifier = modifier,
    )
}

/** The welcome with what its presenter offers under it; nothing while the consent is read, as iOS. */
@Composable
internal fun SpiralWelcomeView(
    event: TimelineItem.Event,
    content: SpiralWelcomeContent,
    extras: SpiralWelcomeExtras,
    onEvent: (SpiralWelcomeEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 64.dp, top = 5.dp, bottom = 5.dp),
    ) {
        Hello(event, content)
        when (extras) {
            SpiralWelcomeExtras.None -> Unit
            SpiralWelcomeExtras.Starters -> Column {
                SpiralWelcomeStarter.entries.forEach { starter ->
                    WelcomeAction(stringResource(starter.title), CompoundIcons.Host()) { onEvent(SpiralWelcomeEvent.SendStarter(starter)) }
                }
            }
            SpiralWelcomeExtras.AllowAi -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(SpiralStrings.notice_welcome_allow_ai_reason),
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier
                        .chatBackgroundChip()
                        .padding(vertical = 4.dp),
                )
                WelcomeAction(stringResource(SpiralStrings.notice_welcome_allow_ai_action), CompoundIcons.Lock()) {
                    onEvent(SpiralWelcomeEvent.OpenAiSettings)
                }
            }
        }
    }
}

@Composable
private fun Hello(event: TimelineItem.Event, content: SpiralWelcomeContent) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .widthIn(max = 340.dp)
            .clip(RoundedCornerShape(SpiralRadius.bubble))
            .background(ElementTheme.colors.messageFromOtherBackground)
            .semantics(mergeDescendants = true) {}
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp),
    ) {
        Text(
            text = stringResource(SpiralStrings.notice_welcome_title, content.ownerFirstName),
            style = ElementTheme.typography.fontBodyLgMedium,
            color = ElementTheme.colors.textPrimary,
        )
        Text(
            text = stringResource(SpiralStrings.notice_welcome_body),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textPrimary,
        )
        Text(
            text = event.sentTime,
            style = ElementTheme.typography.fontBodyXsRegular,
            color = ElementTheme.colors.textSecondary,
            textAlign = TextAlign.End,
            modifier = Modifier.align(Alignment.End),
        )
    }
}

/**
 * A chip under the hello in the link colour, on the chat surface where the room's picture is drawn (iOS: on the picture itself the link
 * colour reads under 4.5:1). The whole 48 dp line takes the tap; the ripple stays on the chip. One button for TalkBack, read by its words.
 */
@Composable
private fun WelcomeAction(title: String, icon: ImageVector, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Button, onClick = onClick),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            // The shadow outside the clip that bounds the ripple
            modifier = Modifier
                .chatElevation(corner = null, isCovered = ElementTheme.spiralColors.chatBackgroundSurface.alpha == 1f)
                .clip(CircleShape)
                .indication(interactionSource, ripple())
                .chatBackgroundChip(isElevated = false)
                .padding(vertical = 6.dp),
        ) {
            // Grows with the text, as iOS sizes it relative to its font
            val iconSize = with(LocalDensity.current) { 18.sp.toDp() }
            Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.textLinkExternal, modifier = Modifier.size(iconSize))
            // iOS bodyLGSemibold
            Text(
                text = title,
                style = ElementTheme.typography.fontBodyLgMedium.copy(fontWeight = FontWeight.SemiBold),
                color = ElementTheme.colors.textLinkExternal,
            )
        }
    }
}
