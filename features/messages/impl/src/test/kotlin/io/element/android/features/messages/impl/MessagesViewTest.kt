/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.text.SpannableString
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.core.view.children
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.emojibasebindings.Emoji
import io.element.android.emojibasebindings.EmojibaseCategory
import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerEvent
import io.element.android.features.messages.api.timeline.voicemessages.composer.aVoiceMessageComposerState
import io.element.android.features.messages.impl.actionlist.ActionListEvent
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.actionlist.anActionListState
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.resolve.aChangedIdentitySendFailure
import io.element.android.features.messages.impl.link.LinkEvent
import io.element.android.features.messages.impl.link.aLinkState
import io.element.android.features.messages.impl.messagecomposer.ComposerEmojiPicker
import io.element.android.features.messages.impl.messagecomposer.aMessageComposerState
import io.element.android.features.messages.impl.pinned.banner.PinnedMessagesBannerItem
import io.element.android.features.messages.impl.pinned.banner.aLoadedPinnedMessagesBannerState
import io.element.android.features.messages.impl.spiral.anOnlinePresence // AGENT-PLATFORM
import io.element.android.features.messages.impl.spiral.ui.SpiralEventRow
import io.element.android.features.messages.impl.spiral.ui.SpiralReadProgress
import io.element.android.features.messages.impl.timeline.FOCUS_ON_PINNED_EVENT_DEBOUNCE_DURATION_IN_MILLIS
import io.element.android.features.messages.impl.timeline.SelectionAction
import io.element.android.features.messages.impl.timeline.SelectionState
import io.element.android.features.messages.impl.timeline.TimelineEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.aTimelineItemList
import io.element.android.features.messages.impl.timeline.aTimelineItemReactions
import io.element.android.features.messages.impl.timeline.aTimelineRoomInfo
import io.element.android.features.messages.impl.timeline.aTimelineState
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionBottomSheet
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionEvent
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionState
import io.element.android.features.messages.impl.timeline.components.reactionsummary.ReactionSummaryEvent
import io.element.android.features.messages.impl.timeline.components.receipt.aReadReceiptData
import io.element.android.features.messages.impl.timeline.di.LocalTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.di.aFakeTimelineItemPresenterFactories
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemSelectionData
import io.element.android.features.messages.impl.timeline.model.event.SpiralPostContent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.features.messages.impl.timeline.protection.aTimelineProtectionState
import io.element.android.features.messages.impl.timeline.sendfailure.SendFailureDialogState
import io.element.android.features.roomcall.api.aStandByCallState
import io.element.android.features.spiralpost.api.LocalSpiralPostSelecting
import io.element.android.features.spiralpost.api.LocalSpiralPostTimeline
import io.element.android.features.spiralpost.api.SpiralPostCover
import io.element.android.features.spiralpost.api.SpiralPostRef
import io.element.android.features.spiralpost.api.SpiralPostTimeline
import io.element.android.libraries.emoji.impl.picker.DefaultEmojiPickerRenderer
import io.element.android.libraries.emoji.impl.picker.anEmojiPickerState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.room.tombstone.SuccessorRoom
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.LocalEventSendState
import io.element.android.libraries.matrix.api.timeline.item.event.getAvatarUrl
import io.element.android.libraries.matrix.api.timeline.item.event.getDisplayName
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.AN_EVENT_ID
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiral.timeline.ReadProgressState
import io.element.android.libraries.spiral.timeline.Reader
import io.element.android.libraries.testtags.TestTags
import io.element.android.libraries.textcomposer.model.VoiceMessageRecorderEvent
import io.element.android.libraries.textcomposer.model.VoiceMessageState
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureCalledOnceWithTwoParamsAndResult
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EnsureNeverCalledWithThreeParamsAndResult
import io.element.android.tests.testutils.EnsureNeverCalledWithTwoParams
import io.element.android.tests.testutils.EnsureNeverCalledWithTwoParamsAndResult
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.assertNoNodeWithText
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.ensureCalledOnceWithParam
import io.element.android.tests.testutils.pressBack
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import io.element.android.wysiwyg.link.Link
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MessagesViewTest : RobolectricTest() {
    @Test
    fun `clicking on back invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            eventSink = eventsRecorder
        )
        ensureCalledOnce { callback ->
            setMessagesView(
                state = state,
                onBackClick = callback,
            )
            pressBack()
        }
    }

    @Test
    fun `clicking on room name invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            eventSink = eventsRecorder
        )
        ensureCalledOnce { callback ->
            setMessagesView(
                state = state,
                onRoomDetailsClick = callback,
            )
            onNodeWithText(state.roomName.orEmpty(), useUnmergedTree = true).performClick()
        }
    }

    @Test
    fun `clicking on join call invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            eventSink = eventsRecorder
        )
        ensureCalledOnceWithParam(false) { callback ->
            setMessagesView(
                state = state,
                onJoinCallClick = callback,
            )
            // AGENT-PLATFORM: a group's call button opens a voice/video menu, as on iOS (operator, 2026-12-12)
            val activity = activity!! // AGENT-PLATFORM
            onNodeWithContentDescription(activity.getString(CommonStrings.a11y_start_call)).performClick() // AGENT-PLATFORM
            onNodeWithText(activity.getString(CommonStrings.action_video_call)).performClick() // AGENT-PLATFORM
        }
    }

    @Test
    fun `clicking on join voice call invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            eventSink = eventsRecorder,
            roomCallState = aStandByCallState(isDM = true)
        )
        ensureCalledOnceWithParam(true) { callback ->
            setMessagesView(
                state = state,
                onJoinCallClick = callback,
            )
            val joinVoiceCallContentDescription = activity!!.getString(CommonStrings.a11y_start_voice_call)
            onNodeWithContentDescription(joinVoiceCallContentDescription).performClick()
        }
    }

    @Test
    fun `clicking on an Event invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
            eventSink = eventsRecorder
        )
        val timelineItem = state.timelineState.timelineItems.first()
        val callback = EnsureCalledOnceWithTwoParamsAndResult(
            expectedParam1 = true,
            expectedParam2 = timelineItem,
            result = true,
        )
        setMessagesView(
            state = state,
            onEventClick = callback,
        )
        // Cannot perform click on "Text", it's not detected. Use tag instead
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performClick()
        callback.assertSuccess()
    }

    @Test
    fun `clicking on an Event which has not been sent yet invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val localEcho = aTimelineItemEvent(
            isMine = true,
            content = aTimelineItemTextContent(),
        ).copy(eventId = null)
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = persistentListOf(localEcho),
            ),
            eventSink = eventsRecorder
        )
        val callback = EnsureCalledOnceWithTwoParamsAndResult(
            expectedParam1 = true,
            expectedParam2 = localEcho,
            result = true,
        )
        setMessagesView(
            state = state,
            onEventClick = callback,
        )
        // Cannot perform click on "Text", it's not detected. Use tag instead
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performClick()
        callback.assertSuccess()
    }

    @Test
    fun `long clicking on an Event emits the expected Event userHasPermissionToSendMessage`() {
        `long clicking on an Event emits the expected Event`(userHasPermissionToSendMessage = true)
    }

    @Test
    fun `long clicking on an Event emits the expected Event userHasPermissionToRedactOwn`() {
        `long clicking on an Event emits the expected Event`(userHasPermissionToRedactOwn = true)
    }

    @Test
    fun `long clicking on an Event emits the expected Event userHasPermissionToRedactOther`() {
        `long clicking on an Event emits the expected Event`(userHasPermissionToRedactOther = true)
    }

    @Test
    fun `long clicking on an Event emits the expected Event userHasPermissionToSendReaction`() {
        `long clicking on an Event emits the expected Event`(userHasPermissionToSendReaction = true)
    }

    private fun `long clicking on an Event emits the expected Event`(
        userHasPermissionToSendMessage: Boolean = false,
        userHasPermissionToRedactOwn: Boolean = false,
        userHasPermissionToRedactOther: Boolean = false,
        userHasPermissionToSendReaction: Boolean = false,
        userCanPinEvent: Boolean = false,
    ) = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ActionListEvent>()
        val state = aMessagesState(
            actionListState = anActionListState(
                eventSink = eventsRecorder
            ),
            userEventPermissions = UserEventPermissions(
                canSendMessage = userHasPermissionToSendMessage,
                canRedactOwn = userHasPermissionToRedactOwn,
                canRedactOther = userHasPermissionToRedactOther,
                canSendReaction = userHasPermissionToSendReaction,
                canPinUnpin = userCanPinEvent,
            ),
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(
            state = state,
        )
        // Cannot perform click on "Text", it's not detected. Use tag instead
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performTouchInput { longClick() }
        eventsRecorder.assertSingle(
            ActionListEvent.ComputeForMessage(
                event = timelineItem,
                userEventPermissions = state.userEventPermissions,
            )
        )
    }

    // AGENT-PLATFORM: upstream's read receipts under the row are Spiral's ticks; Seen by is in the message's menu (W3 § 4)
    @Test
    fun `a long press on an own message someone read asks the menu for Seen by`() {
        longPressOnARead(isMine = true, expectedHasReaders = true)
    }

    // AGENT-PLATFORM: anyone's message offers it, as on iOS
    @Test
    fun `a long press on someone else's message someone read asks the menu for Seen by too`() {
        longPressOnARead(isMine = false, expectedHasReaders = true)
    }

    // AGENT-PLATFORM
    private fun longPressOnARead(isMine: Boolean, expectedHasReaders: Boolean) = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ActionListEvent>()
        val read = EventId("\$read")
        val state = aMessagesState(
            actionListState = anActionListState(eventSink = eventsRecorder),
            timelineState = aTimelineState(
                timelineItems = persistentListOf(aTimelineItemEvent(eventId = read, isMine = isMine)),
                // AGENT-PLATFORM: someone reached the message
                readProgress = SpiralReadProgress(
                    state = ReadProgressState(
                        readersByEvent = mapOf(read.value to listOf(Reader("@alice:server.org", 0))),
                        readOwnMessages = setOf(read.value)
                    ),
                    isShown = true,
                    seenBy = { persistentListOf(aReadReceiptData(0)) },
                ),
            ),
        )
        // AGENT-PLATFORM: a long press on the bubble asks the menu
        val event = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(state = state)
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performTouchInput { longClick() }
        // AGENT-PLATFORM: the menu is asked with whether Seen by applies
        eventsRecorder.assertSingle(
            ActionListEvent.ComputeForMessage(event = event, userEventPermissions = state.userEventPermissions, hasReaders = expectedHasReaders)
        )
    }

    @Test
    fun `swiping on an Event emits the expected Event`() {
        swipeTest(userHasPermissionToSendMessage = true)
    }

    @Test
    fun `swiping on an Event emits no Event if user does not have permission to send message`() {
        swipeTest(userHasPermissionToSendMessage = false)
    }

    private fun swipeTest(userHasPermissionToSendMessage: Boolean) = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val canBeRepliedEvent = aTimelineItemEvent(canBeRepliedTo = true)
        val cannotBeRepliedEvent = aTimelineItemEvent(canBeRepliedTo = false)
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = persistentListOf(canBeRepliedEvent, cannotBeRepliedEvent),
                timelineRoomInfo = aTimelineRoomInfo(
                    userHasPermissionToSendMessage = userHasPermissionToSendMessage
                ),
            ),
            eventSink = eventsRecorder,
        )
        setMessagesView(
            state = state,
        )
        onAllNodesWithTag(TestTags.messageBubble.value).apply {
            onFirst().performTouchInput { swipeRight(endX = 200f) }
            onLast().performTouchInput { swipeRight(endX = 200f) }
        }
        if (userHasPermissionToSendMessage) {
            eventsRecorder.assertSingle(MessagesEvent.HandleAction(TimelineItemAction.Reply, canBeRepliedEvent))
        } else {
            eventsRecorder.assertEmpty()
        }
    }

    // AGENT-PLATFORM: a tick when the swipe reaches the reply distance (W3 § 15.2)
    @Test
    fun `swiping past the reply distance ticks once`() = runAndroidComposeUiTest {
        val haptics = mutableListOf<HapticFeedbackType>()
        val state = aMessagesState(
            timelineState = aTimelineState(timelineItems = persistentListOf(aTimelineItemEvent(canBeRepliedTo = true))),
            eventSink = EventsRecorder(expectEvents = true),
        )
        setMessagesView(
            state = state,
            hapticFeedback = object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics += hapticFeedbackType
                }
            },
        )
        onAllNodesWithTag(TestTags.messageBubble.value).onFirst().performTouchInput { swipeRight(endX = 300f) }
        assertThat(haptics).containsExactly(HapticFeedbackType.GestureThresholdActivate)
    }

    // AGENT-PLATFORM: each link of a message is a TalkBack action, and goes through the link check (W3 § 15.5)
    @Test
    fun `a link in a message is a TalkBack action of its row`() = runAndroidComposeUiTest {
        talkBack(on = true)
        val linkEvents = mutableListOf<LinkEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = persistentListOf(aTimelineItemEvent(content = aTimelineItemTextContent(body = "Tickets at https://example.com/tickets today"))),
            ),
            linkState = aLinkState(eventSink = { linkEvents += it }),
            eventSink = EventsRecorder(expectEvents = false),
        )
        setMessagesView(state = state)
        val url = "https://example.com/tickets"
        onNode(hasLinkAction(url))
            .performCustomAccessibilityActionWithLabel(url)
        assertThat(linkEvents).containsExactly(LinkEvent.OnLinkClick(Link("https://example.com/tickets")))
    }

    // AGENT-PLATFORM: without TalkBack nobody reaches links as actions, so no row looks for them, and the message's text is left as it was
    @Test
    fun `without TalkBack a row has no link actions and its text is untouched`() = runAndroidComposeUiTest {
        talkBack(on = false)
        val text = SpannableString("Tickets at https://example.com/tickets today")
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = persistentListOf(aTimelineItemEvent(content = aTimelineItemTextContent(body = text.toString(), formattedBody = text))),
            ),
            eventSink = EventsRecorder(expectEvents = false),
        )
        setMessagesView(state = state)
        val url = "https://example.com/tickets"
        onAllNodes(hasLinkAction(url))
            .assertCountEquals(0)
        assertThat(text.getSpans(0, text.length, Any::class.java)).isEmpty()
    }

    // AGENT-PLATFORM: a post's row is a container TalkBack enters (TalkBack inside a live post): its own stop names the post, its sender
    // and time, and carries the row's actions; the post's own nodes are stops after it
    @Test
    fun `a post's row is a screen reader's container, its first stop naming the post`() = runAndroidComposeUiTest {
        talkBack(on = true)
        val events = EventsRecorder<MessagesEvent>(expectEvents = false)
        val post = aTimelineItemEvent(
            senderDisplayName = "Olena",
            content = SpiralPostContent(
                title = "Where shall we eat?",
                appId = "tpl-poll",
                displayAspect = 4.0 / 3,
                runtime = "1",
                isRuntimeSupported = true,
                plainBody = "Poll",
                eventId = EventId("\$post"),
                senderId = UserId("@olena:server.org"),
                artifactSha256 = "0".repeat(64),
            ),
        )
        val tapped = mutableListOf<TimelineItem.Event>()
        setMessagesView(
            state = aMessagesState(timelineState = aTimelineState(timelineItems = persistentListOf(post)), eventSink = events),
            onEventClick = { _, event ->
                tapped += event
                true
            },
        )
        val postWords = activity!!.getString(SpiralStrings.a11y_spiral_app_post, "Where shall we eat?")
        val row = onNode(hasContentDescription("Olena, $postWords, 12:34"))
        // A speaking leaf, so the timeline's order keeps it (a container that neither merges nor is a leaf is left out of it, and a swipe
        // from the message above went straight into the post), inside the traversal group that holds the post's own nodes
        row.onChildren().assertCountEquals(0)
        row.onParent().assert(SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true))
        row.assert(hasClickAction())
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .assert(SemanticsMatcher("has the message's actions") { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() })
        // Not merged: the post's card is a stop of its own inside it
        onAllNodes(hasContentDescription(postWords, substring = true)).assertCountEquals(2)
        // TalkBack's double-tap on the row's stop is the row's tap, not a tap injected into the post's middle
        row.performSemanticsAction(SemanticsActions.OnClick)
        assertThat(tapped.map { it.eventId }).containsExactly(post.eventId)
    }

    // AGENT-PLATFORM: a swipe from the message above lands on the post's row before anything inside it. Geometry alone put the row's stop
    // after the post's last node (its row of nodes narrows to the first overlap), so the stop is placed first in its group by index
    @Test
    fun `a screen reader meets a post's row before anything inside it`() = runAndroidComposeUiTest {
        talkBack(on = true)
        // A service listed as on, so the timeline's view works out the screen reader's order at all
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setEnabled(true)
        shadowOf(manager).setEnabledAccessibilityServiceList(listOf(AccessibilityServiceInfo()))
        // The newest first: the text message is drawn above the post, with nothing under it
        val above = aTimelineItemEvent(
            senderDisplayName = "Taras",
            content = aTimelineItemTextContent(body = "Shall we vote?"),
            timelineItemReactions = aTimelineItemReactions(count = 0),
        )
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(timelineItems = persistentListOf(aPostItem(), above)),
                eventSink = EventsRecorder(expectEvents = false),
            ),
        )
        val postWords = activity!!.getString(SpiralStrings.a11y_spiral_app_post, "Where shall we eat?")
        val stop = onNode(hasContentDescription("Olena, $postWords, 12:34")).fetchSemanticsNode()
        // A swipe from the message above lands on the post's row, not inside the post
        val aboveStop = onNode(hasContentDescription("Taras") and hasClickAction()).fetchSemanticsNode().id
        assertThat(nextInScreenReaderOrder(aboveStop)).isEqualTo(stop.id)
        val root = generateSequence(stop) { it.parent }.last()
        // The row's nodes a screen reader stops on (not those merged into another stop, which no order names)
        val ordered = generateSequence(listOf(root)) { nodes -> nodes.flatMap { it.children }.ifEmpty { null } }.flatten()
            .flatMap { node -> nextInScreenReaderOrder(node.id)?.let { next -> listOf(node.id, next) }.orEmpty() }
            .toSet()
        val inside = speakingLeaves(stop.parent!!).map { it.id }.filter { it != stop.id && it in ordered }
        assertThat(inside).isNotEmpty()
        assertThat(screenReaderOrderFrom(stop.id)).containsAtLeastElementsIn(inside)
    }

    // AGENT-PLATFORM: a post its row can select is told the timeline selects (a screen reader's finger on it selects the row rather than
    // exploring the post); a post the selection can't take is not, as `a post a selecting timeline can't take stays the reader's to explore`
    @Test
    fun `a post its selecting row can take is told the timeline selects`() = runAndroidComposeUiTest {
        talkBack(on = true)
        val timeline = RecordingSpiralPostTimeline()
        setSafeContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(),
                LocalSpiralPostTimeline provides timeline,
            ) {
                SpiralEventRow(
                    event = aPostItem(),
                    timelineMode = Timeline.Mode.Live,
                    timelineRoomInfo = aTimelineRoomInfo(),
                    timelineProtectionState = aTimelineProtectionState(),
                    displayThreadSummaries = false,
                    onEventClick = {},
                    onGalleryItemClick = {},
                    onLongClick = {},
                    onLinkClick = {},
                    onLinkLongClick = {},
                    onUserDataClick = {},
                    inReplyToClick = {},
                    onReactionClick = { _, _ -> },
                    onReactionLongClick = { _, _ -> },
                    onMoreReactionsClick = {},
                    onSwipeToReply = {},
                    eventSink = {},
                    selectionData = TimelineItemSelectionData(isSelectionModeActive = true, canBeSelected = true),
                )
            }
        }
        assertThat(timeline.selecting).isNotEmpty()
        assertThat(timeline.selecting.last()).isTrue()
    }

    // AGENT-PLATFORM: a post is told the timeline selects only when its row is the selection's toggle (TalkBack inside a live post). A post
    // can't be forwarded, so a selection never takes it: like every row a selection can't take, it stays as it is, its page the reader's
    @Test
    fun `a post a selecting timeline can't take stays the reader's to explore`() = runAndroidComposeUiTest {
        talkBack(on = true)
        val post = aPostItem()
        val timeline = RecordingSpiralPostTimeline()
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(
                    timelineItems = persistentListOf(post),
                    selectionState = SelectionState.Active(SelectionAction.Forward, persistentSetOf()),
                ),
                eventSink = EventsRecorder(expectEvents = false),
            ),
            postTimeline = timeline,
        )
        assertThat(timeline.selecting).isNotEmpty()
        assertThat(timeline.selecting.last()).isFalse()
        // Its row stays the post's container, with its own stop
        val postWords = activity!!.getString(SpiralStrings.a11y_spiral_app_post, "Where shall we eat?")
        onNode(hasContentDescription("Olena, $postWords, 12:34")).assert(hasClickAction())
    }

    // AGENT-PLATFORM
    @Test
    fun `a post outside selection is told the timeline doesn't select`() = runAndroidComposeUiTest {
        talkBack(on = true)
        val timeline = RecordingSpiralPostTimeline()
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(timelineItems = persistentListOf(aPostItem())),
                eventSink = EventsRecorder(expectEvents = false),
            ),
            postTimeline = timeline,
        )
        assertThat(timeline.selecting).isNotEmpty()
        assertThat(timeline.selecting.last()).isFalse()
    }

    // AGENT-PLATFORM
    private fun aPostItem() = aTimelineItemEvent(
        senderDisplayName = "Olena",
        content = SpiralPostContent(
            title = "Where shall we eat?",
            appId = "tpl-poll",
            displayAspect = 4.0 / 3,
            runtime = "1",
            isRuntimeSupported = true,
            plainBody = "Poll",
            eventId = EventId("\$post"),
            senderId = UserId("@olena:server.org"),
            artifactSha256 = "0".repeat(64),
            artifactSource = MediaSource("mxc://server.org/post"),
        ),
    )

    // AGENT-PLATFORM: a timeline whose rows only record whether the timeline selects as they draw
    private class RecordingSpiralPostTimeline : SpiralPostTimeline {
        val selecting = mutableListOf<Boolean>()

        @Composable
        override fun Post(post: SpiralPostRef, modifier: Modifier, onLongClick: (() -> Unit)?, cover: @Composable (SpiralPostCover) -> Unit) {
            selecting += LocalSpiralPostSelecting.current
            Box(modifier) { cover(SpiralPostCover()) }
        }

        override fun expand(post: SpiralPostRef) = Unit

        @Composable
        override fun Viewer(over: @Composable () -> Unit) = over()

        override val isViewerOpen: StateFlow<Boolean> = MutableStateFlow(false)

        override fun tapToOpen(post: SpiralPostRef) = Unit

        override fun retry(post: SpiralPostRef) = Unit

        override fun setCovered(covered: Boolean) = Unit

        override fun close() = Unit
    }

    // AGENT-PLATFORM
    private fun hasLinkAction(url: String) = SemanticsMatcher("has the link's action") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == url }
    }

    // AGENT-PLATFORM: the speaking leaves under [node], which a screen reader's order keeps
    private fun speakingLeaves(node: SemanticsNode): List<SemanticsNode> = node.children.flatMap { child ->
        val speaks = child.config.getOrNull(SemanticsProperties.ContentDescription) != null || child.config.getOrNull(SemanticsProperties.Text) != null
        if (child.children.isEmpty() && speaks) listOf(child) else speakingLeaves(child)
    }

    // AGENT-PLATFORM: the screen reader's order onwards from [id]
    private fun AndroidComposeUiTest<*>.screenReaderOrderFrom(id: Int): List<Int> =
        generateSequence(nextInScreenReaderOrder(id)) { nextInScreenReaderOrder(it) }.take(200).toList()

    // AGENT-PLATFORM: the node a screen reader reaches after [id], as the timeline's view tells it
    private fun AndroidComposeUiTest<*>.nextInScreenReaderOrder(id: Int): Int? {
        val view = generateSequence(listOf<View>(activity!!.window.decorView)) { views ->
            views.flatMap { (it as? ViewGroup)?.children?.toList().orEmpty() }.ifEmpty { null }
        }.flatten().first { it.javaClass.simpleName == "AndroidComposeView" }
        return view.accessibilityNodeProvider.createAccessibilityNodeInfo(id)?.extras?.getInt(TRAVERSAL_BEFORE_KEY, -1)?.takeIf { it != -1 }
    }

    // AGENT-PLATFORM: Switch Access or Voice Access on, TalkBack off (operator, 2026-12-09: any action through an accessibility service touches
    // a post): no bubble-wide click merging the post into one node the service can't enter, and the row's own stop carries the message's actions
    @Test
    fun `with a service other than TalkBack on, a post's bubble merges nothing and its row offers the message's actions`() = runAndroidComposeUiTest {
        anotherService(on = true)
        val post = aPostItem()
        val text = aTimelineItemEvent(senderDisplayName = "Taras", content = aTimelineItemTextContent(body = "Shall we vote?"))
        val tapped = mutableListOf<TimelineItem.Event>()
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(timelineItems = persistentListOf(post, text)),
                eventSink = EventsRecorder(expectEvents = false),
            ),
            onEventClick = { _, event ->
                tapped += event
                true
            },
        )
        val bubbles = onAllNodesWithTag(TestTags.messageBubble.value, useUnmergedTree = true)
        bubbles.assertCountEquals(2)
        // The post's bubble has no click of its own (a clickable merges what it holds); a text message's is as before
        val isPosts = hasAnyDescendant(hasContentDescription("Where shall we eat?", substring = true))
        bubbles.filterToOne(isPosts)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        bubbles.filterToOne(!isPosts).assert(hasClickAction())
        val postWords = activity!!.getString(SpiralStrings.a11y_spiral_app_post, "Where shall we eat?")
        val row = onNode(hasContentDescription("Olena, $postWords, 12:34"))
        row.assert(hasClickAction())
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .assert(SemanticsMatcher("has the message's actions") { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() })
        row.performSemanticsAction(SemanticsActions.OnClick)
        assertThat(tapped.map { it.eventId }).containsExactly(post.eventId)
    }

    // AGENT-PLATFORM: whatever services are on (a password manager, a launcher, none), a post's bubble is the same: no bubble-wide click that
    // would merge the post into one node, its tap and long press taken by touch alone, and the row's own stop carrying the message's actions
    @Test
    fun `with no accessibility service on, a post's bubble merges nothing and its row offers the message's actions`() = runAndroidComposeUiTest {
        anotherService(on = false)
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(timelineItems = persistentListOf(aPostItem())),
                eventSink = EventsRecorder(expectEvents = false),
            ),
        )
        onNode(hasTestTag(TestTags.messageBubble.value), useUnmergedTree = true)
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        val postWords = activity!!.getString(SpiralStrings.a11y_spiral_app_post, "Where shall we eat?")
        onNode(hasContentDescription("Olena, $postWords, 12:34"))
            .assert(hasClickAction())
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .assert(SemanticsMatcher("has the message's actions") { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty().isNotEmpty() })
    }

    // AGENT-PLATFORM: with no service on, a finger's long press on a post's bubble opens the message's menu and its tap is the row's tap, as on
    // every other bubble
    @Test
    fun `with no accessibility service on, a touch long press on a post's bubble opens the message's menu`() = runAndroidComposeUiTest {
        anotherService(on = false)
        val events = EventsRecorder<ActionListEvent>()
        val post = aPostItem()
        val tapped = mutableListOf<TimelineItem.Event>()
        val state = aMessagesState(
            actionListState = anActionListState(eventSink = events),
            timelineState = aTimelineState(timelineItems = persistentListOf(post)),
        )
        setMessagesView(
            state = state,
            onEventClick = { _, event ->
                tapped += event
                true
            },
        )
        val bubble = onNode(hasTestTag(TestTags.messageBubble.value), useUnmergedTree = true)
        bubble.performTouchInput { longClick() }
        events.assertSingle(ActionListEvent.ComputeForMessage(event = post, userEventPermissions = state.userEventPermissions))
        bubble.performTouchInput { click() }
        assertThat(tapped.map { it.eventId }).containsExactly(post.eventId)
    }

    // AGENT-PLATFORM: an accessibility service that doesn't explore by touch (Switch Access, Voice Access), or none
    private fun anotherService(on: Boolean) {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setTouchExplorationEnabled(false)
        shadowOf(manager).setEnabled(on)
        shadowOf(manager).setEnabledAccessibilityServiceList(if (on) listOf(AccessibilityServiceInfo()) else emptyList())
    }

    // AGENT-PLATFORM
    private fun talkBack(on: Boolean) {
        val manager = ApplicationProvider.getApplicationContext<Context>().getSystemService(AccessibilityManager::class.java)
        shadowOf(manager).setTouchExplorationEnabled(on)
    }

    // AGENT-PLATFORM: no location in the "+" sheet (W3 § 15.4, A15 § 9.3)
    @Test
    fun `the attachment sheet offers no location`() = runAndroidComposeUiTest {
        val state = aMessagesState(
            composerState = aMessageComposerState(
                canShareLocation = true,
                showAttachmentSourcePicker = true,
            ),
            eventSink = EventsRecorder(expectEvents = false),
        )
        setMessagesView(state = state)
        onNodeWithText(activity!!.getString(R.string.screen_room_attachment_source_poll)).assertExists()
        onNodeWithText("Share location").assertDoesNotExist()
    }

    @Test
    fun `clicking on create poll invoke expected callback`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            composerState = aMessageComposerState(
                showAttachmentSourcePicker = true
            ),
            eventSink = eventsRecorder
        )
        ensureCalledOnce { callback ->
            setMessagesView(
                state = state,
                onCreatePollClick = callback,
            )
            // Then click on the poll action
            clickOn(R.string.screen_room_attachment_source_poll)
        }
    }

    @Test
    @Config(qualifiers = "h1024dp")
    fun `clicking on the avatar of the sender of an Event emits the expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            eventSink = eventsRecorder
        )
        val timelineEvent = state.timelineState.timelineItems.filterIsInstance<TimelineItem.Event>().first()
        setMessagesView(state = state)
        onNodeWithTag(TestTags.timelineItemSenderAvatar.value, useUnmergedTree = true).performClick()
        eventsRecorder.assertSingle(
            MessagesEvent.OnUserClicked(
                MatrixUser(
                    userId = timelineEvent.senderId,
                    displayName = timelineEvent.senderProfile.getDisplayName(),
                    avatarUrl = timelineEvent.senderProfile.getAvatarUrl()
                )
            )
        )
    }

    @Test
    @Config(qualifiers = "h1024dp")
    fun `clicking on the display name of the sender of an Event emits expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(eventSink = eventsRecorder)
        val timelineEvent = state.timelineState.timelineItems.filterIsInstance<TimelineItem.Event>().first()
        setMessagesView(state = state)
        onNodeWithTag(TestTags.timelineItemSenderAvatar.value, useUnmergedTree = true).performClick()
        eventsRecorder.assertSingle(
            MessagesEvent.OnUserClicked(
                MatrixUser(
                    userId = timelineEvent.senderId,
                    displayName = timelineEvent.senderProfile.getDisplayName(),
                    avatarUrl = timelineEvent.senderProfile.getAvatarUrl()
                )
            )
        )
    }

    @Test
    fun `selecting a action on a message emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            eventSink = eventsRecorder
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        val stateWithMessageAction = state.copy(
            actionListState = anActionListState(
                target = ActionListState.Target.Success(
                    event = timelineItem,
                    sentTimeFull = "",
                    displayEmojiReactions = true,
                    actions = persistentListOf(TimelineItemAction.Edit),
                    verifiedUserSendFailure = VerifiedUserSendFailure.None,
                    recentEmojis = persistentListOf(),
                )
            ),
        )
        setMessagesView(
            state = stateWithMessageAction,
        )
        clickOn(CommonStrings.action_edit)
        // Give time for the close animation to complete
        mainClock.advanceTimeBy(milliseconds = 1_000)
        eventsRecorder.assertSingle(MessagesEvent.HandleAction(TimelineItemAction.Edit, timelineItem))
    }

    // AGENT-PLATFORM: the sheet closes, then the action runs (A15 § 9.1)
    @Test
    fun `selecting an action clears the sheet before the action runs`() = runAndroidComposeUiTest {
        val order = mutableListOf<String>()
        val state = aMessagesState(eventSink = { if (it is MessagesEvent.HandleAction) order += "action" })
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(
            state = state.copy(
                actionListState = anActionListState(
                    target = ActionListState.Target.Success(
                        event = timelineItem,
                        sentTimeFull = "",
                        displayEmojiReactions = false,
                        actions = persistentListOf(TimelineItemAction.CopyText),
                        verifiedUserSendFailure = VerifiedUserSendFailure.None,
                        recentEmojis = persistentListOf(),
                    ),
                    eventSink = { if (it == ActionListEvent.Clear) order += "clear" },
                ),
            ),
        )
        clickOn(CommonStrings.action_copy_text)
        mainClock.advanceTimeBy(milliseconds = 1_000)
        assertThat(order).containsExactly("clear", "action").inOrder()
    }

    // AGENT-PLATFORM: W3 § 15.3
    @Test
    fun `entering selection mode cancels a voice recording`() = runAndroidComposeUiTest {
        val voiceEvents = mutableListOf<VoiceMessageComposerEvent>()
        val state = aMessagesState(
            voiceMessageComposerState = aVoiceMessageComposerState(
                voiceMessageState = VoiceMessageState.Recording(duration = 3.seconds, levels = persistentListOf()),
            ).copy(eventSink = { voiceEvents += it }),
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
                selectionState = SelectionState.Active(SelectionAction.Forward, persistentSetOf()),
            ),
            eventSink = EventsRecorder(expectEvents = false),
        )
        setMessagesView(state = state)
        assertThat(voiceEvents.filterIsInstance<VoiceMessageComposerEvent.RecorderEvent>())
            .containsExactly(VoiceMessageComposerEvent.RecorderEvent(VoiceMessageRecorderEvent.Cancel))
    }

    @Test
    fun `clicking on a reaction emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
            eventSink = eventsRecorder,
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(
            state = state,
        )
        onAllNodesWithText(
            text = "👍️",
            useUnmergedTree = true,
        ).onFirst().performClick()
        eventsRecorder.assertSingle(MessagesEvent.ToggleReaction("👍️", timelineItem.eventOrTransactionId))
    }

    @Test
    fun `long clicking on a reaction emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<ReactionSummaryEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
            reactionSummaryState = aReactionSummaryState(
                target = null,
                eventSink = eventsRecorder,
            ),
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(
            state = state,
        )
        onAllNodesWithText(
            text = "👍️",
            useUnmergedTree = true,
        ).onFirst().performTouchInput { longClick() }
        eventsRecorder.assertSingle(ReactionSummaryEvent.ShowReactionSummary(timelineItem.eventId!!, timelineItem.reactionsState.reactions, "👍️"))
    }

    @Test
    fun `clicking on more reaction emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<CustomReactionEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
            customReactionState = aCustomReactionState(
                eventSink = eventsRecorder,
            ),
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        setMessagesView(
            state = state,
        )
        val moreReactionContentDescription = activity!!.getString(R.string.screen_room_timeline_add_reaction)
        onAllNodesWithContentDescription(moreReactionContentDescription).onFirst().performClick()
        eventsRecorder.assertSingle(CustomReactionEvent.ShowCustomReactionSheet(timelineItem))
    }

    @Test
    fun `clicking on more reaction from action list emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<CustomReactionEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(
                timelineItems = aTimelineItemList(aTimelineItemTextContent()),
            ),
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        val stateWithActionListState = state.copy(
            actionListState = anActionListState(
                target = ActionListState.Target.Success(
                    event = timelineItem,
                    sentTimeFull = "",
                    displayEmojiReactions = true,
                    verifiedUserSendFailure = VerifiedUserSendFailure.None,
                    actions = persistentListOf(TimelineItemAction.Edit),
                    recentEmojis = persistentListOf(),
                ),
            ),
            customReactionState = aCustomReactionState(
                eventSink = eventsRecorder
            ),
        )
        setMessagesView(
            state = stateWithActionListState,
        )
        val moreReactionContentDescription = activity!!.getString(CommonStrings.a11y_react_with_other_emojis)
        onNodeWithContentDescription(moreReactionContentDescription).performClick()
        // Give time for the close animation to complete
        mainClock.advanceTimeBy(milliseconds = 1_000)
        eventsRecorder.assertSingle(CustomReactionEvent.ShowCustomReactionSheet(timelineItem))
    }

    @Test
    fun `clicking on verified user send failure from action list emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<TimelineEvent>()
        val state = aMessagesState()
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        val stateWithActionListState = state.copy(
            actionListState = anActionListState(
                target = ActionListState.Target.Success(
                    event = timelineItem,
                    sentTimeFull = "",
                    displayEmojiReactions = true,
                    verifiedUserSendFailure = aChangedIdentitySendFailure(),
                    actions = persistentListOf(),
                    recentEmojis = persistentListOf(),
                ),
            ),
            timelineState = aTimelineState(eventSink = eventsRecorder)
        )
        setMessagesView(
            state = stateWithActionListState,
        )
        // Clear initial 'LoadMore' event emitted when setting the state
        eventsRecorder.clear()

        val verifiedUserSendFailure = activity!!.getString(R.string.screen_timeline_item_menu_send_failure_changed_identity, "Alice")
        onNodeWithText(verifiedUserSendFailure).performClick()
        // Give time for the close animation to complete
        mainClock.advanceTimeBy(milliseconds = 1_000)
        eventsRecorder.assertSingle(TimelineEvent.ComputeVerifiedUserSendFailure(timelineItem))
    }

    @Test
    fun `clicking on retry in the send failure dialog emits the expected Events`() = runAndroidComposeUiTest {
        val messagesEventsRecorder = EventsRecorder<MessagesEvent>()
        val timelineEventsRecorder = EventsRecorder<TimelineEvent>()
        val timelineItem = aTimelineItemEvent(sendState = LocalEventSendState.Failed.Unknown("Error", isRecoverable = false))
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(
                    sendFailureDialogState = SendFailureDialogState.Show(
                        event = timelineItem,
                        sendFailureType = SendFailureDialogState.SendFailureType.Error("Error"),
                    ),
                    eventSink = timelineEventsRecorder,
                ),
                eventSink = messagesEventsRecorder,
            ),
        )
        // Clear initial 'LoadMore' event emitted when setting the state
        timelineEventsRecorder.clear()

        clickOn(CommonStrings.action_retry)
        messagesEventsRecorder.assertSingle(MessagesEvent.HandleAction(TimelineItemAction.RetrySending, timelineItem))
        timelineEventsRecorder.assertSingle(TimelineEvent.HideSendFailureDialog)
    }

    @Test
    fun `clicking on remove message in the send failure dialog emits the expected Events`() = runAndroidComposeUiTest {
        val messagesEventsRecorder = EventsRecorder<MessagesEvent>()
        val timelineEventsRecorder = EventsRecorder<TimelineEvent>()
        val timelineItem = aTimelineItemEvent(sendState = LocalEventSendState.Failed.Unknown("Error", isRecoverable = false))
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(
                    sendFailureDialogState = SendFailureDialogState.Show(
                        event = timelineItem,
                        sendFailureType = SendFailureDialogState.SendFailureType.Error("Error"),
                    ),
                    eventSink = timelineEventsRecorder,
                ),
                eventSink = messagesEventsRecorder,
            ),
        )
        // Clear initial 'LoadMore' event emitted when setting the state
        timelineEventsRecorder.clear()

        clickOn(CommonStrings.action_remove_message)
        messagesEventsRecorder.assertSingle(MessagesEvent.HandleAction(TimelineItemAction.AbortSending, timelineItem))
        timelineEventsRecorder.assertSingle(TimelineEvent.HideSendFailureDialog)
    }

    @Test
    fun `cancelling the send failure dialog emits the expected Event`() = runAndroidComposeUiTest {
        val messagesEventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val timelineEventsRecorder = EventsRecorder<TimelineEvent>()
        val timelineItem = aTimelineItemEvent(sendState = LocalEventSendState.Failed.Unknown("Error", isRecoverable = false))
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(
                    sendFailureDialogState = SendFailureDialogState.Show(
                        event = timelineItem,
                        sendFailureType = SendFailureDialogState.SendFailureType.Error("Error"),
                    ),
                    eventSink = timelineEventsRecorder,
                ),
                eventSink = messagesEventsRecorder,
            ),
        )
        // Clear initial 'LoadMore' event emitted when setting the state
        timelineEventsRecorder.clear()

        clickOn(CommonStrings.action_cancel)
        timelineEventsRecorder.assertSingle(TimelineEvent.HideSendFailureDialog)
    }

    @Test
    fun `clicking on a custom emoji emits the expected Events`() = runAndroidComposeUiTest {
        val aUnicode = "🙈"
        val customReactionStateEventsRecorder = EventsRecorder<CustomReactionEvent>()
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            eventSink = eventsRecorder,
        )
        val timelineItem = state.timelineState.timelineItems.first() as TimelineItem.Event
        val emojisByCategory = persistentMapOf(
            EmojibaseCategory.People to persistentListOf(
                Emoji(
                    hexcode = "",
                    label = "",
                    tags = persistentListOf(),
                    shortcodes = persistentListOf(),
                    unicode = aUnicode,
                    skins = null,
                )
            )
        )
        val stateWithCustomReactionState = state.copy(
            customReactionState = aCustomReactionState(
                target = CustomReactionState.Target.Success(
                    event = timelineItem,
                    emojiPickerState = anEmojiPickerState(emojis = emojisByCategory),
                ),
                eventSink = customReactionStateEventsRecorder
            ),
        )
        setMessagesView(
            state = stateWithCustomReactionState,
        )
        onNodeWithText(aUnicode, useUnmergedTree = true).performClick()
        // Give time for the close animation to complete
        mainClock.advanceTimeBy(milliseconds = 1_000)
        customReactionStateEventsRecorder.assertSingle(CustomReactionEvent.DismissCustomReactionSheet)
        eventsRecorder.assertSingle(MessagesEvent.ToggleReaction(aUnicode, timelineItem.eventOrTransactionId))
    }

    @Test
    fun `clicking on pinned messages banner emits the expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<TimelineEvent>()
        val state = aMessagesState(
            timelineState = aTimelineState(eventSink = eventsRecorder),
            pinnedMessagesBannerState = aLoadedPinnedMessagesBannerState(
                knownPinnedMessagesCount = 2,
                currentPinnedMessageIndex = 0,
                currentPinnedMessage = PinnedMessagesBannerItem(
                    eventId = AN_EVENT_ID,
                    formatted = AnnotatedString("This is a pinned message")
                ),
            ),
        )
        setMessagesView(state = state)
        // Clear initial 'LoadMore' event emitted when setting the state
        eventsRecorder.clear()

        onNodeWithText("This is a pinned message").performClick()
        eventsRecorder.assertSingle(TimelineEvent.FocusOnEvent(AN_EVENT_ID, debounce = FOCUS_ON_PINNED_EVENT_DEBOUNCE_DURATION_IN_MILLIS.milliseconds))
    }

    @Test
    fun `clicking on successor room button emits expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<TimelineEvent>()
        val successorRoomId = RoomId("!successor:server.org")
        val state = aMessagesState(
            successorRoom = SuccessorRoom(
                roomId = successorRoomId,
                reason = "This room has been upgraded"
            ),
            timelineState = aTimelineState(eventSink = eventsRecorder)
        )
        setMessagesView(state = state)
        // Clear initial 'LoadMore' event emitted when setting the state
        eventsRecorder.clear()

        val text = activity!!.getString(R.string.screen_room_timeline_tombstoned_room_action)
        // The bottomsheet subcompose seems to make the node to appear twice
        onAllNodesWithText(text).onFirst().performClick()
        eventsRecorder.assertSingle(TimelineEvent.NavigateToPredecessorOrSuccessorRoom(successorRoomId))
    }

    // AGENT-PLATFORM: the threads list opens from room details' Threads row, not from the room's header (decision 344)
    @Test
    fun `the room's header has no threads button`() = runAndroidComposeUiTest {
        setMessagesView(state = aMessagesState())
        onNodeWithContentDescription(activity!!.getString(CommonStrings.common_threads)).assertDoesNotExist()
    }

    @Test
    fun `no banner shown when there is no successor room`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>(expectEvents = false)
        val state = aMessagesState(
            successorRoom = null,
            eventSink = eventsRecorder
        )
        setMessagesView(state = state)
        assertNoNodeWithText(R.string.screen_room_timeline_tombstoned_room_message)
        assertNoNodeWithText(R.string.screen_room_timeline_tombstoned_room_action)
    }

    @Test
    fun `live location banner is visible when current room is sharing`() = runAndroidComposeUiTest {
        val state = aMessagesState(isCurrentlySharingLiveLocationInRoom = true)
        setMessagesView(state = state)
        onNodeWithText(activity!!.getString(CommonStrings.screen_room_live_location_banner)).assertExists()
    }

    @Test
    fun `live location banner is hidden when current room is not sharing`() = runAndroidComposeUiTest {
        val state = aMessagesState(isCurrentlySharingLiveLocationInRoom = false)
        setMessagesView(state = state)
        onNodeWithText(activity!!.getString(CommonStrings.screen_room_live_location_banner)).assertDoesNotExist()
    }

    @Test
    fun `clicking stop on live location banner emits expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            isCurrentlySharingLiveLocationInRoom = true,
            eventSink = eventsRecorder,
        )
        setMessagesView(state = state)
        clickOn(CommonStrings.action_stop)
        eventsRecorder.assertSingle(MessagesEvent.StopLiveLocationShare)
    }

    @Test
    fun `clicking live location banner emit expected event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<MessagesEvent>()
        val state = aMessagesState(
            isCurrentlySharingLiveLocationInRoom = true,
            eventSink = eventsRecorder,
        )
        setMessagesView(state = state)
        clickOn(CommonStrings.screen_room_live_location_banner)
        eventsRecorder.assertSingle(MessagesEvent.ShowLiveLocationShare)
    }

    @Test
    fun `the knock requests banner is hidden in selection mode`() = runAndroidComposeUiTest {
        val state = aMessagesState(
            timelineState = aTimelineState(
                selectionState = SelectionState.Active(SelectionAction.Forward, persistentSetOf(AN_EVENT_ID)),
            ),
        )
        setMessagesView(
            state = state,
            knockRequestsBannerView = { Text("Knock requests banner") },
        )
        onNodeWithText("Knock requests banner").assertDoesNotExist()
    }

    @Test
    fun `the knock requests banner is visible outside of selection mode`() = runAndroidComposeUiTest {
        val state = aMessagesState()
        setMessagesView(
            state = state,
            knockRequestsBannerView = { Text("Knock requests banner") },
        )
        onNodeWithText("Knock requests banner").assertExists()
    }

    // AGENT-PLATFORM: a direct chat's header says its other person's presence in words (W3 § 14)
    @Test
    fun `a direct chat's header says its person is online`() = runAndroidComposeUiTest {
        setMessagesView(
            state = aMessagesState(
                timelineState = aTimelineState(timelineRoomInfo = aTimelineRoomInfo(isDm = true)),
                peopleCount = null,
                dmPresence = anOnlinePresence(),
            ),
        )
        onNodeWithText("online").assertExists()
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setMessagesView(
    state: MessagesState,
    onBackClick: () -> Unit = EnsureNeverCalled(),
    onRoomDetailsClick: () -> Unit = EnsureNeverCalled(),
    onEventClick: (isLive: Boolean, event: TimelineItem.Event) -> Boolean = EnsureNeverCalledWithTwoParamsAndResult(),
    onGalleryEventItemClick: (isLive: Boolean, event: TimelineItem.Event, index: Int) -> Boolean = EnsureNeverCalledWithThreeParamsAndResult(),
    onUserDataClick: (UserId) -> Unit = EnsureNeverCalledWithParam(),
    onLinkClick: (String, Boolean) -> Unit = EnsureNeverCalledWithTwoParams(),
    onSendLocationClick: () -> Unit = EnsureNeverCalled(),
    onCreatePollClick: () -> Unit = EnsureNeverCalled(),
    onJoinCallClick: (Boolean) -> Unit = EnsureNeverCalledWithParam(),
    onViewAllPinnedMessagesClick: () -> Unit = EnsureNeverCalled(),
    knockRequestsBannerView: @Composable () -> Unit = {},
    hapticFeedback: HapticFeedback? = null, // AGENT-PLATFORM
    postTimeline: SpiralPostTimeline? = null, // AGENT-PLATFORM
) {
    val emojiPickerRenderer = DefaultEmojiPickerRenderer()
    setSafeContent {
        // Cannot use the RichTextEditor, so simulate a LocalInspectionMode
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalHapticFeedback provides (hapticFeedback ?: LocalHapticFeedback.current), // AGENT-PLATFORM
            LocalTimelineItemPresenterFactories provides aFakeTimelineItemPresenterFactories(), // AGENT-PLATFORM: a post's card reads its state
            LocalSpiralPostTimeline provides postTimeline, // AGENT-PLATFORM: the timeline a live post's row draws through
        ) {
            MessagesView(
                state = state,
                onBackClick = onBackClick,
                onRoomDetailsClick = onRoomDetailsClick,
                onEventContentClick = onEventClick,
                onGalleryEventItemClick = onGalleryEventItemClick,
                onUserDataClick = onUserDataClick,
                onLinkClick = onLinkClick,
                onSendLocationClick = onSendLocationClick,
                onCreatePollClick = onCreatePollClick,
                onJoinCallClick = onJoinCallClick,
                onViewAllPinnedMessagesClick = onViewAllPinnedMessagesClick,
                knockRequestsBannerView = knockRequestsBannerView,
                customReactionBottomSheet = {
                    CustomReactionBottomSheet(
                        state = state.customReactionState,
                        onSelectEmoji = { uniqueId, emoji ->
                            state.eventSink(MessagesEvent.ToggleReaction(emoji.unicode, uniqueId))
                        },
                        emojiPickerRenderer = emojiPickerRenderer,
                    )
                },
                composerEmojiPicker = { height ->
                    ComposerEmojiPicker(
                        state = state.composerState,
                        emojiPickerRenderer = emojiPickerRenderer,
                        height = height,
                    )
                },
            )
        }
    }
}

// AGENT-PLATFORM: what Compose's accessibility delegate puts in a node's extras for tests: the node a screen reader reaches next
private const val TRAVERSAL_BEFORE_KEY = "android.view.accessibility.extra.EXTRA_DATA_TEST_TRAVERSALBEFORE_VAL"
