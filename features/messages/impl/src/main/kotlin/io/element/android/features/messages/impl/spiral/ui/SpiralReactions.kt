/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.timeline.a11y.a11yReactionAction
import io.element.android.features.messages.impl.timeline.a11y.a11yReactionDetails
import io.element.android.features.messages.impl.timeline.components.TimelineItemReactionsLayout
import io.element.android.features.messages.impl.timeline.model.AggregatedReaction
import io.element.android.features.messages.impl.timeline.model.TimelineItemReactions
import io.element.android.libraries.designsystem.modifiers.onKeyboardContextMenuAction
import io.element.android.libraries.designsystem.text.toDp
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrixmedia.api.MediaRequestData
import io.element.android.libraries.ui.strings.CommonStrings

/**
 * The reactions under the bubble, not over its edge (W3 § 6.3; iOS `TimelineReactionsView`): capsules, yours tinted with the accent (and
 * ringed in dark, where the tint sits close to the grey), then the add glyph alone. Order and Show more / less as upstream. TalkBack reaches
 * them through the message's menu, as upstream.
 */
@Composable
internal fun SpiralReactions(
    reactionsState: TimelineItemReactions,
    isOutgoing: Boolean,
    userCanSendReaction: Boolean,
    onReactionClick: (emoji: String) -> Unit,
    onReactionLongClick: (emoji: String) -> Unit,
    onMoreReactionsClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded: Boolean by rememberSaveable { mutableStateOf(false) }
    // An own message's reactions start at its side, as the bubble does
    val layoutDirection = LocalLayoutDirection.current
    val reactionsDirection = when {
        !isOutgoing -> layoutDirection
        layoutDirection == LayoutDirection.Ltr -> LayoutDirection.Rtl
        else -> LayoutDirection.Ltr
    }
    CompositionLocalProvider(LocalLayoutDirection provides reactionsDirection) {
        TimelineItemReactionsLayout(
            modifier = modifier.semantics { hideFromAccessibility() },
            itemSpacing = 4.dp,
            rowSpacing = 4.dp,
            expanded = expanded,
            expandButton = {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    ReactionCapsule(
                        isHighlighted = false,
                        label = stringResource(
                            if (expanded) R.string.screen_room_timeline_reactions_show_less else R.string.screen_room_timeline_reactions_show_more
                        ),
                        onClick = { expanded = !expanded },
                        onLongClick = {},
                    ) {
                        Text(
                            text = stringResource(
                                if (expanded) R.string.screen_room_timeline_reactions_show_less else R.string.screen_room_timeline_reactions_show_more
                            ),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textPrimary,
                        )
                    }
                }
            },
            addMoreButton = if (userCanSendReaction) {
                { CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) { AddReactionButton(onClick = onMoreReactionsClick) } }
            } else {
                null
            },
            reactions = {
                reactionsState.reactions.forEach { reaction ->
                    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                        ReactionCapsule(
                            isHighlighted = reaction.isHighlighted,
                            label = a11yReactionDetails(emoji = reaction.key, userAlreadyReacted = reaction.isHighlighted, reactionCount = reaction.count),
                            clickLabel = a11yReactionAction(emoji = reaction.key, userAlreadyReacted = reaction.isHighlighted),
                            // Your own reaction can always be taken back
                            onClick = { if (reaction.isHighlighted || userCanSendReaction) onReactionClick(reaction.key) },
                            onLongClick = { onReactionLongClick(reaction.key) },
                        ) {
                            ReactionContent(reaction)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ReactionCapsule(
    isHighlighted: Boolean,
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    clickLabel: String? = null,
    content: @Composable () -> Unit,
) {
    // On the picture a reaction takes the chat surface, as everything that lies on it
    val fill = when {
        isHighlighted -> ElementTheme.colors.bgBadgeAccent
        LocalChatBackgroundDrawn.current -> ElementTheme.spiralColors.chatBackgroundSurface
        else -> ElementTheme.colors.bgSubtleSecondary
    }
    val ring = if (isHighlighted && !ElementTheme.isLightTheme) ElementTheme.colors.iconAccentPrimary else null
    Box(
        modifier = modifier
            .chatElevation(corner = null, isCovered = fill.alpha == 1f)
            .clip(CircleShape)
            .background(fill, CircleShape)
            .then(if (ring != null) Modifier.border(1.dp, ring, CircleShape) else Modifier)
            .combinedClickable(
                interactionSource = null,
                indication = ripple(),
                onClick = onClick,
                onClickLabel = clickLabel,
                onLongClickLabel = stringResource(CommonStrings.action_open_context_menu),
                onLongClick = onLongClick,
            )
            .onKeyboardContextMenuAction(onLongClick)
            .padding(vertical = 6.dp, horizontal = 10.dp)
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun ReactionContent(reaction: AggregatedReaction) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // A custom reaction (MSC4027) is a picture
        if (reaction.key.startsWith("mxc://")) {
            AsyncImage(
                modifier = Modifier
                    .heightIn(min = LINE.toDp(), max = LINE.toDp())
                    .aspectRatio(1f, false),
                model = MediaRequestData(MediaSource(reaction.key), MediaRequestData.Kind.Content),
                contentDescription = null,
            )
        } else {
            Text(text = reaction.displayKey, style = ElementTheme.typography.fontBodyMdRegular.copy(lineHeight = LINE))
        }
        Text(
            text = reaction.count.toString(),
            style = ElementTheme.typography.fontBodySmMedium,
            color = if (reaction.isHighlighted) ElementTheme.colors.textBadgeAccent else ElementTheme.colors.textSecondary,
        )
    }
}

/** The add glyph alone, at a reaction's height, so it reads as an action beside them; its target is 48 dp. */
@Composable
private fun AddReactionButton(onClick: () -> Unit) {
    val label = stringResource(R.string.screen_room_timeline_add_reaction)
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 32.dp)
            .clip(CircleShape)
            .combinedClickable(interactionSource = null, indication = ripple(), onClick = onClick)
            .clearAndSetSemantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = CompoundIcons.ReactionAdd(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

private val LINE = 20.sp
