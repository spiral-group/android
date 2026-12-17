/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.SelectionAction
import io.element.android.features.messages.impl.timeline.SelectionState
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.TimelineState
import io.element.android.features.messages.impl.timeline.TimelineView
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineState
import io.element.android.features.messages.impl.timeline.components.MessageShieldData
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import org.junit.Test

/**
 * The rows' callbacks stay the same objects (A15 § 10.2), so they must still reach the latest state, callbacks and event sink: a row
 * composed before a change acts on what came after it.
 */
class StableRowCallbacksTest : RobolectricTest() {
    private val message = aMessage(shield = null)
    private val shieldedMessage = aMessage(shield = MessageShield.UnverifiedIdentity(true))

    @Test
    fun `a tap after selection mode starts toggles the selection, through the latest state's sink`() = runAndroidComposeUiTest {
        val firstSink = Recorder()
        val holder = mutableStateOf(aTimelineState(timelineItems = persistentListOf<TimelineItem>(message), eventSink = firstSink))
        val contentClicks = mutableListOf<TimelineItem.Event>()
        setTimeline(holder, onContentClick = mutableStateOf({ contentClicks += it }))

        val latestSink = Recorder()
        holder.value = holder.value.copy(selectionState = SelectionState.Active(SelectionAction.Forward, persistentSetOf()), eventSink = latestSink)
        waitForIdle()
        // Text isn't found in a merged row: the tag is
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performClick()

        assertThat(latestSink.events).contains(TimelineEvent.ToggleSelection(EventId(MESSAGE_ID)))
        assertThat(firstSink.events.filterIsInstance<TimelineEvent.ToggleSelection>()).isEmpty()
        assertThat(contentClicks).isEmpty()
    }

    @Test
    fun `a long press reaches the latest long-press callback`() = runAndroidComposeUiTest {
        val holder = mutableStateOf(aTimelineState(timelineItems = persistentListOf<TimelineItem>(message), eventSink = Recorder()))
        val first = mutableListOf<TimelineItem.Event>()
        val latest = mutableListOf<TimelineItem.Event>()
        val onLongClick = mutableStateOf<(TimelineItem.Event) -> Unit>({ first += it })
        setTimeline(holder, onMessageLongClick = onLongClick)

        onLongClick.value = { latest += it }
        waitForIdle()
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performTouchInput { longClick() }

        assertThat(latest.map { it.eventId }).containsExactly(EventId(MESSAGE_ID))
        assertThat(first).isEmpty()
    }

    @Test
    fun `a row's own event reaches the latest event sink`() = runAndroidComposeUiTest {
        val firstSink = Recorder()
        val holder = mutableStateOf(aTimelineState(timelineItems = persistentListOf<TimelineItem>(shieldedMessage), eventSink = firstSink))
        setTimeline(holder)

        val latestSink = Recorder()
        holder.value = holder.value.copy(eventSink = latestSink)
        waitForIdle()
        onNodeWithContentDescription(activity!!.getString(CommonStrings.a11y_encryption_details)).performClick()

        val shown = TimelineEvent.ShowShieldDialog(MessageShieldData(MessageShield.UnverifiedIdentity(true)))
        assertThat(latestSink.events).contains(shown)
        assertThat(firstSink.events).doesNotContain(shown)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setTimeline(
        holder: MutableState<TimelineState>,
        onContentClick: MutableState<(TimelineItem.Event) -> Unit> = mutableStateOf({}),
        onMessageLongClick: MutableState<(TimelineItem.Event) -> Unit> = mutableStateOf({}),
    ) {
        val protection = aTimelineProtectionState()
        setSafeContent(clearAndroidUiDispatcher = true) {
            TimelineView(
                state = holder.value,
                timelineProtectionState = protection,
                onUserDataClick = {},
                onLinkClick = {},
                onContentClick = onContentClick.value,
                onGalleryItemClick = { _, _ -> },
                onMessageLongClick = onMessageLongClick.value,
                onSwipeToReply = {},
                onReactionClick = { _, _ -> },
                onReactionLongClick = { _, _ -> },
                onMoreReactionsClick = {},
                onReadReceiptClick = {},
                onJoinCallClick = {},
            )
        }
    }

    private class Recorder : (TimelineEvent) -> Unit {
        val events = mutableListOf<TimelineEvent>()
        override fun invoke(event: TimelineEvent) {
            events += event
        }
    }
}

private const val MESSAGE_ID = "\$message"

private fun aMessage(shield: MessageShield?) = aTimelineItemEvent(
    eventId = EventId(MESSAGE_ID),
    isMine = true,
    content = aTimelineItemTextContent(body = "Forward me, it's a long enough message to be pressed away from its time"),
    messageShield = shield,
)
