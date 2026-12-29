/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui.preview

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.actionlist.ActionListViewContent
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.spiral.actions.SpiralActionRules
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemReactions
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallSummaryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.UnableToDecryptContent
import io.element.android.libraries.spiral.timeline.CallSummary
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** The message sheet (A15 § 9.1, board «D · Шторка»): someone's message, my own, a failed one, a removed one, an undecryptable one, a call summary. */
internal class SpiralActionListStatePreviewParam : PreviewParameterProvider<ActionListState> {
    private val moderator = UserEventPermissions(
        canRedactOwn = true,
        canRedactOther = false,
        canSendMessage = true,
        canSendReaction = true,
        canPinUnpin = true,
    )

    override val values = sequenceOf(
        sheet(aTimelineItemEvent(senderId = UserId("@helena:spiral.md"), senderDisplayName = "Helena Ortiz", canBeRepliedTo = true), hasReaders = true),
        sheet(aTimelineItemEvent(isMine = true, isEditable = true, canBeRepliedTo = true, content = aTimelineItemTextContent("Booked it"))),
        sheet(
            aTimelineItemEvent(
                isMine = true,
                isEditable = true,
                sendState = LocalEventSendState.Failed.Unknown("", isRecoverable = false),
                content = aTimelineItemTextContent("Packing list")
            )
        ),
        sheet(aTimelineItemEvent(content = TimelineItemRedactedContent), hasReaders = true, isPinned = true),
        sheet(aTimelineItemEvent(content = TimelineItemEncryptedContent(UnableToDecryptContent.Data.Unknown)), hasReaders = true),
        sheet(
            aTimelineItemEvent(
                senderId = UserId("@assistant-me:spiral.md"),
                senderDisplayName = "Nova",
                canBeRepliedTo = true,
                content = SpiralCallSummaryContent(
                    CallSummary("Helena books the greenhouse for Friday.", "Call with Helena", null, emptyList(), null, emptyList()),
                    "Helena books the greenhouse for Friday.",
                ),
            ),
        ),
    )

    private fun sheet(event: TimelineItem.Event, hasReaders: Boolean = false, isPinned: Boolean = false): ActionListState {
        val flags = SpiralActionRules.Flags(
            timelineMode = Timeline.Mode.Live,
            isThreadsEnabled = true,
            isDeveloperModeEnabled = false,
            isEventPinned = isPinned,
            postOpens = true,
        )
        return ActionListState(
            target = ActionListState.Target.Success(
                event = event.copy(reactionsState = aTimelineItemReactions(count = 1, isHighlighted = true)),
                sentTimeFull = "Today at 12:34",
                displayEmojiReactions = SpiralActionRules.canReact(event, moderator, flags),
                verifiedUserSendFailure = VerifiedUserSendFailure.None,
                actions = SpiralActionRules.actions(event, moderator, flags, hasReaders).toImmutableList(),
                recentEmojis = persistentListOf("❤️", "👍️", "👎️", "😂", "‼️", "❓", "🎉", "🙏", "🔥", "👀"),
            ),
            eventSink = {},
        )
    }
}

@Preview(name = "Day", heightDp = 760)
@Preview(name = "Night", heightDp = 760, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun SpiralActionSheetPreview(@PreviewParameter(SpiralActionListStatePreviewParam::class) state: ActionListState) = ElementPreview {
    // The sheet's own surface and handle, as ModalBottomSheet draws them (28 corner, 32 × 4 handle)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp)
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(ElementTheme.colors.bgCanvasDefault)
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(ElementTheme.colors.iconQuaternary))
        }
        ActionListViewContent(
            state = state,
            onActionClick = {},
            onEmojiReactionClick = {},
            onCustomReactionClick = {},
            onVerifiedUserSendFailureClick = {},
        )
    }
}
