/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.pinned.list

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.messages.impl.R
import io.element.android.features.messages.impl.actionlist.ActionListEvent
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.actionlist.anActionListState
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.fixtures.aMessageEvent
import io.element.android.features.messages.impl.spiral.sendfailure.SpiralSendFailuresEvent
import io.element.android.features.messages.impl.spiral.sendfailure.aSpiralSendFailuresState
import io.element.android.features.messages.impl.timeline.aTimelineItemList
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemFileContent
import io.element.android.libraries.emoji.api.picker.NoOpEmojiPickerRenderer
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EnsureNeverCalledWithTwoParams
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.ensureCalledOnceWithParam
import io.element.android.tests.testutils.pressBack
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class PinnedMessagesListViewTest : RobolectricTest() {
    @Test
    fun `clicking on back calls the expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<PinnedMessagesListEvent>(expectEvents = false)
        val state = aLoadedPinnedMessagesListState(
            eventSink = eventsRecorder
        )
        ensureCalledOnce { callback ->
            setPinnedMessagesListView(
                state = state,
                onBackClick = callback
            )
            pressBack()
        }
    }

    @Test
    fun `click on an event calls the expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<PinnedMessagesListEvent>(expectEvents = false)
        val content = aTimelineItemFileContent()
        val state = aLoadedPinnedMessagesListState(
            timelineItems = aTimelineItemList(content),
            eventSink = eventsRecorder
        )

        val event = state.timelineItems.first() as TimelineItem.Event
        ensureCalledOnceWithParam(event) { callback ->
            setPinnedMessagesListView(
                state = state,
                onEventClick = callback
            )
            onAllNodesWithText(content.filename).onFirst().performClick()
        }
    }

    @Test
    fun `long click on an event emits the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ActionListEvent>(expectEvents = true)
        val content = aTimelineItemFileContent()
        val state = aLoadedPinnedMessagesListState(
            timelineItems = aTimelineItemList(content),
            actionListState = anActionListState(eventSink = eventsRecorder)
        )

        setPinnedMessagesListView(
            state = state,
        )
        onAllNodesWithText(content.filename).onFirst()
            .performTouchInput {
                longClick()
            }
        val event = state.timelineItems.first() as TimelineItem.Event
        eventsRecorder.assertSingle(ActionListEvent.ComputeForMessage(event, state.userEventPermissions))
    }

    // AGENT-PLATFORM (1.0.5): a refused edit's mark answers here as in the room (as iOS's pinned list)
    @Test
    fun `clicking on a refused edit's mark emits the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<SpiralSendFailuresEvent>()
        val event = aMessageEvent(sendState = null).copy(
            editSendState = LocalEventSendState.Failed.VerifiedUserChangedIdentity(users = listOf(A_USER_ID), isRecoverable = false),
        )
        val state = aLoadedPinnedMessagesListState(
            timelineItems = listOf(event),
            spiralSendFailures = aSpiralSendFailuresState(eventSink = eventsRecorder),
        )
        setPinnedMessagesListView(state = state)
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_sending_failed)).performClick()
        eventsRecorder.assertSingle(SpiralSendFailuresEvent.ShowSendFailure(event))
    }

    // AGENT-PLATFORM (1.0.5): the menu's banner of a refused edit opens the sheet here as in the room (was {})
    @Test
    fun `clicking on a refused edit's banner emits the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<SpiralSendFailuresEvent>()
        val event = aMessageEvent(sendState = null).copy(
            editSendState = LocalEventSendState.Failed.VerifiedUserChangedIdentity(users = listOf(A_USER_ID), isRecoverable = false),
        )
        val state = aLoadedPinnedMessagesListState(
            timelineItems = listOf(event),
            actionListState = anActionListState(
                target = ActionListState.Target.Success(
                    event = event,
                    sentTimeFull = "January 1, 1970 at 12:00 AM",
                    displayEmojiReactions = false,
                    verifiedUserSendFailure = VerifiedUserSendFailure.ChangedIdentity("Alice"),
                    actions = persistentListOf(),
                    recentEmojis = persistentListOf(),
                ),
                eventSink = EventsRecorder(expectEvents = true),
            ),
            spiralSendFailures = aSpiralSendFailuresState(eventSink = eventsRecorder),
        )
        setPinnedMessagesListView(state = state)
        onNodeWithText(activity!!.getString(R.string.screen_timeline_item_menu_send_failure_changed_identity, "Alice")).performClick()
        // The sheet hides first, then the banner's answer goes
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        eventsRecorder.assertSingle(SpiralSendFailuresEvent.ComputeVerifiedUserSendFailure(event))
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setPinnedMessagesListView(
    state: PinnedMessagesListState,
    onBackClick: () -> Unit = EnsureNeverCalled(),
    onEventClick: (event: TimelineItem.Event) -> Unit = EnsureNeverCalledWithParam(),
    onGalleryItemClick: (event: TimelineItem.Event, index: Int) -> Unit = EnsureNeverCalledWithTwoParams(),
    onUserDataClick: (MatrixUser) -> Unit = EnsureNeverCalledWithParam(),
    onLinkClick: (Link) -> Unit = EnsureNeverCalledWithParam(),
    onLinkLongClick: (Link) -> Unit = EnsureNeverCalledWithParam(),
) {
    setSafeContent(clearAndroidUiDispatcher = true) {
        PinnedMessagesListView(
            state = state,
            onBackClick = onBackClick,
            onEventClick = onEventClick,
            onGalleryItemClick = onGalleryItemClick,
            onUserDataClick = onUserDataClick,
            onLinkClick = onLinkClick,
            onLinkLongClick = onLinkLongClick,
            emojiPickerRenderer = NoOpEmojiPickerRenderer,
        )
    }
}
