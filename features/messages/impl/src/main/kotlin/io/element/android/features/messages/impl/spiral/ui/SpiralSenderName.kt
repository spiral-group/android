/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.theme.spiralColors
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.designsystem.text.forMatrixId
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.ui.model.toEmojiText
import io.element.android.libraries.spiral.timeline.SenderHue
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.testtags.testTag

/** A person's colour in a group, the same for them in every room and on every device (W3 § 5). Agents get one like anyone. */
@Composable
@ReadOnlyComposable
internal fun senderColor(userId: UserId): Color {
    val colors = ElementTheme.spiralColors
    return when (SenderHue.of(userId.value)) {
        SenderHue.Coral -> colors.senderCoral
        SenderHue.Amber -> colors.senderAmber
        SenderHue.Green -> colors.senderGreen
        SenderHue.Teal -> colors.senderTeal
        SenderHue.Azure -> colors.senderAzure
        SenderHue.Violet -> colors.senderViolet
        SenderHue.Magenta -> colors.senderMagenta
    }
}

/**
 * The sender's name above the first bubble of a group, in their hue: semibold inside the bubble, regular on a chip above a picture with no
 * bubble (iOS `TimelineItemBubbledStylerView.senderName`). An ambiguous name adds the id, small. TalkBack reads the sender with the row.
 */
@Composable
internal fun SpiralSenderName(
    event: TimelineItem.Event,
    isInBubble: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    val profile = event.senderProfile as? ProfileDetails.Ready
    val displayName = profile?.displayName?.takeIf { it.isNotEmpty() }
    val nameStyle = if (isInBubble) {
        ElementTheme.typography.fontBodySmMedium.copy(
            fontWeight = FontWeight.SemiBold
        )
    } else {
        ElementTheme.typography.fontBodySmRegular
    }
    Row(
        modifier = modifier
            .testTag(TestTags.timelineItemSenderName)
            .focusProperties { canFocus = false }
            // A long press on the name in the bubble is a long press on the bubble: the message's menu
            .combinedClickable(interactionSource = null, indication = null, onClick = onClick, onLongClick = onLongClick)
            .clearAndSetSemantics { hideFromAccessibility() },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = displayName ?: event.senderId.value,
            style = if (displayName == null) nameStyle.forMatrixId() else nameStyle, // without a name, the ID left to right in RTL
            color = senderColor(event.senderId),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        profile?.displayedStatus?.let { status ->
            Text(text = status.toEmojiText(), style = ElementTheme.typography.fontBodySmRegular, color = ElementTheme.colors.textPrimary, maxLines = 1)
        }
        if (displayName != null && profile.displayNameAmbiguous) {
            Text(
                text = event.senderId.value,
                style = ElementTheme.typography.fontBodyXsRegular.forMatrixId(),
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
