/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.spiral.chats

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.R
import io.element.android.features.home.impl.model.LatestEvent
import io.element.android.features.home.impl.model.aRoomListRoomSummary
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.matrix.api.user.UserStatus
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.lambda.lambdaError
import io.element.android.tests.testutils.lambda.lambdaRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.annotation.GraphicsMode

/** With the real metrics of the fonts. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatRowTest : RobolectricTest() {
    @Test
    fun `the row is one element, which says the name first and the message last`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aDmRowState(userId = "@assistant-olena:server", isOnline = true, mode = RoomNotificationMode.ALL_MESSAGES))
        assertThat(description()).isEqualTo(
            "Olena, Agent, online, 2 new messages, 10:15, See you at the kiosk by the river, the one with the blue roof, at seven"
        )
        onNode(hasClickAction()).assertHasClickAction()
    }

    @Test
    fun `a person is no agent, and a muted chat says so`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aDmRowState(mode = RoomNotificationMode.MUTE))
        assertThat(description()).startsWith("Olena, Unread, Muted, 10:15, ")
    }

    @Test
    fun `a mention, a call, a failure and a room without a name are said`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(
            aChatRowState(
                aRoomListRoomSummary(
                    name = null,
                    numberOfUnreadNotifications = 1,
                    numberOfUnreadMentions = 1,
                    hasRoomCall = true,
                    timestamp = "9:02",
                    latestEvent = LatestEvent.Error,
                )
            )
        )
        val resources = activity!!.resources
        assertThat(description()).isEqualTo(
            listOf(
                resources.getString(CommonStrings.common_no_room_name),
                "1 new message",
                resources.getString(CommonStrings.a11y_notifications_new_mentions),
                resources.getString(CommonStrings.a11y_notifications_ongoing_call),
                "9:02",
                resources.getString(CommonStrings.common_message_failed_to_send),
            ).joinToString()
        )
    }

    @Test
    fun `a message that is on its way, and a room that moved`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aChatRowState(aRoomListRoomSummary(name = "Room", latestEvent = LatestEvent.Sending("Hello"), timestamp = null)))
        assertThat(description()).isEqualTo("Room, " + activity!!.getString(CommonStrings.common_sending) + ", Hello")
    }

    // AGENT-PLATFORM (1.0.5): my own ring still sending reads as the call, as it is drawn, with no clock
    @Test
    fun `a call's line says the call's words, my own sending ring too`() = runAndroidComposeUiTest<ComponentActivity> {
        val outgoing = SpiralCall(
            outcome = SpiralCall.Outcome.Running(startedMillis = null, isGroup = false, isCallerAlone = true, isOwnInCall = true, canJoin = false),
            kind = SpiralCall.Kind.Voice,
            direction = SpiralCall.Direction.Outgoing,
            isMissed = false,
            ringsUntilMillis = null,
        )
        setRow(
            aChatRowState(
                aRoomListRoomSummary(name = "Room", latestEvent = LatestEvent.Sending("Outgoing call"), timestamp = null, latestCall = outgoing)
            )
        )
        assertThat(description()).isEqualTo("Room, Outgoing call")
    }

    // Review: the visual badge hides when the line is the live call; the spoken one does too, or TalkBack says the call twice
    @Test
    fun `a call's length is said in full words, as long as it is written`() = runAndroidComposeUiTest<ComponentActivity> {
        val call = SpiralCall(SpiralCall.Outcome.Answered(299), SpiralCall.Kind.Voice, SpiralCall.Direction.Incoming, isMissed = false, ringsUntilMillis = null)
        val summary = aRoomListRoomSummary(name = "Room", latestEvent = LatestEvent.Synced("Incoming call · 4m"), timestamp = null, latestCall = call)
        setRow(aChatRowState(summary))
        assertThat(description()).isEqualTo("Room, Incoming call, 4 minutes")
    }

    @Test
    fun `a live call's line isn't preceded by an ongoing call`() = runAndroidComposeUiTest<ComponentActivity> {
        val live = SpiralCall(
            outcome = SpiralCall.Outcome.Running(startedMillis = 1_000, isGroup = false, isCallerAlone = false, isOwnInCall = false, canJoin = true),
            kind = SpiralCall.Kind.Voice,
            direction = SpiralCall.Direction.Incoming,
            isMissed = false,
            ringsUntilMillis = null,
        )
        setRow(
            aChatRowState(
                aRoomListRoomSummary(
                    name = "Room",
                    latestEvent = LatestEvent.Synced("Call in progress"),
                    timestamp = null,
                    hasRoomCall = true,
                    latestCall = live,
                )
            )
        )
        assertThat(description()).isEqualTo("Room, Call in progress")
    }

    @Test
    fun `a room that moved says where it went`() = runAndroidComposeUiTest<ComponentActivity> {
        setRow(aChatRowState(aRoomListRoomSummary(name = "Room", isTombstoned = true, timestamp = null)))
        assertThat(description()).isEqualTo("Room, " + activity!!.getString(R.string.screen_roomlist_tombstoned_room_description))
    }

    @Test
    fun `the row's actions are the sheet's`() = runAndroidComposeUiTest<ComponentActivity> {
        val actions = EventsRecorder<ChatRowAction>()
        setRow(aDmRowState(), onAction = actions)
        val custom = onNode(hasClickAction()).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertThat(custom.map { it.label }).containsExactly(
            activity!!.getString(CommonStrings.action_mark_as_read),
            activity!!.getString(CommonStrings.common_favourite),
            activity!!.getString(CommonStrings.common_settings),
            activity!!.getString(CommonStrings.action_report_room),
            activity!!.getString(CommonStrings.action_leave_room),
        ).inOrder()
        custom.forEach { it.action() }
        actions.assertList(
            listOf(ChatRowAction.MarkAsRead, ChatRowAction.AddFavourite, ChatRowAction.Settings, ChatRowAction.Report, ChatRowAction.Leave)
        )
    }

    @Test
    fun `what the row offers follows the room`() {
        val read = aDmRowState(notifications = 0)
        assertThat(read.actions(canReportRoom = true).first()).isEqualTo(ChatRowAction.MarkAsUnread)
        assertThat(read.actions(canReportRoom = false)).doesNotContain(ChatRowAction.Report)
        assertThat(aChatRowState(aRoomListRoomSummary(isFavorite = true)).actions(canReportRoom = true)).contains(ChatRowAction.RemoveFavourite)
        assertThat(aDmRowState(userId = "@assistant-olena:server").actions(canReportRoom = true)).doesNotContain(ChatRowAction.Leave)
        assertThat(aDmRowState(userId = "@agent-olena:server").actions(canReportRoom = true)).contains(ChatRowAction.Leave)
    }

    @Test
    fun `a tap opens the chat, a long press its sheet`() = runAndroidComposeUiTest<ComponentActivity> {
        val onClick = lambdaRecorder<Unit> {}
        val onLongClick = lambdaRecorder<Unit> {}
        setRow(aDmRowState(), onClick = onClick, onLongClick = onLongClick)
        onNode(hasClickAction()).performClick()
        onClick.assertions().isCalledOnce()
        onLongClick.assertions().isNeverCalled()
        onNode(hasClickAction()).performSemanticsAction(SemanticsActions.OnLongClick)
        onLongClick.assertions().isCalledOnce()
    }

    @Test
    fun `a placeholder is as high as a row, whatever the font`() = runAndroidComposeUiTest<ComponentActivity> {
        val fontScales = listOf(0.85f, 1f, 1.3f, 1.5f, 1.8f, 2f)
        setSafeContent {
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                fontScales.forEach { fontScale ->
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        Box(Modifier.testTag("row$fontScale")) { Row(aDmRowState()) }
                        Box(Modifier.testTag("empty$fontScale")) {
                            Row(aChatRowState(aRoomListRoomSummary(name = "R", timestamp = null, latestEvent = LatestEvent.None)))
                        }
                        Box(Modifier.testTag("placeholder$fontScale")) { ChatRowPlaceholder() }
                    }
                }
            }
        }
        fontScales.forEach { fontScale ->
            val row = height("row$fontScale")
            assertThat(row.value).isAtLeast(84f)
            assertThat(height("placeholder$fontScale")).isEqualTo(row)
            assertThat(height("empty$fontScale")).isEqualTo(row)
        }
    }

    @Test
    fun `a name of two lines is one line more, and only with a large font`() = runAndroidComposeUiTest<ComponentActivity> {
        val fontScales = listOf(1f, 1.3f, 1.5f, 2f)
        setSafeContent {
            Column(Modifier.width(360.dp).verticalScroll(rememberScrollState())) {
                fontScales.forEach { fontScale ->
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        Box(Modifier.testTag("placeholder$fontScale")) { ChatRowPlaceholder() }
                        Box(Modifier.testTag("row$fontScale")) { Row(aDmRowState(name = "A name that is too long for a line of a row")) }
                    }
                }
            }
        }
        listOf(1f, 1.3f).forEach { assertThat(height("row$it")).isEqualTo(height("placeholder$it")) }
        // The font scale isn't linear: a line of 24 sp is 32 dp at 1.5
        listOf(1.5f, 2f).forEach { assertThat((height("row$it") - height("placeholder$it")).value).isIn(Range.closed(30f, 48f)) }
    }

    // 1.0.4 (DECISIONS 2026-11-30): a DM's person's status is said after the name, as it is drawn there
    @Test
    fun `a person's status is said after the name, its text or else its emoji`() = runAndroidComposeUiTest<ComponentActivity> {
        val status = mutableStateOf<DisplayedStatus?>(DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = "On holiday")))
        setSafeContent { Row(aDmRowState(status = status.value)) }
        assertThat(description()).startsWith("Olena, On holiday, ")
        status.value = DisplayedStatus.UserSet(UserStatus(emoji = "🌴", text = ""))
        waitForIdle()
        assertThat(description()).startsWith("Olena, 🌴, ")
        status.value = DisplayedStatus.InCall(callJoinedTs = null)
        waitForIdle()
        assertThat(description()).startsWith("Olena, ${activity!!.getString(CommonStrings.common_on_a_call)}, ")
        status.value = null
        waitForIdle()
        assertThat(description()).doesNotContain("🌴")
    }

    @Test
    fun `the status emoji is drawn after the name, on its first line when a large font wraps it`() = runAndroidComposeUiTest<ComponentActivity> {
        val name = "A name that is too long for a line of a row"
        setSafeContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.width(360.dp)) { ChatRowNameLine(name = name, time = "10:15", statusEmoji = "🌴") }
            }
        }
        val emoji = onNodeWithText("🌴").getUnclippedBoundsInRoot()
        val text = onNodeWithText(name).getUnclippedBoundsInRoot()
        // The name wraps, and the emoji stands after it, at the height of its first line, not between its lines
        assertThat(text.height.value).isGreaterThan(emoji.height.value * 1.5f)
        assertThat(emoji.left.value).isAtLeast(text.right.value)
        assertThat(((emoji.top + emoji.bottom) / 2).value).isLessThan((text.top + text.height * 0.4f).value)
    }

    @Test
    fun `the counts`() {
        assertThat(ChatRowUnread.Count(1, isMention = false).text).isEqualTo("1")
        assertThat(ChatRowUnread.Count(99, isMention = false).text).isEqualTo("99")
        assertThat(ChatRowUnread.Count(100, isMention = false).text).isEqualTo("99+")
    }

    private fun AndroidComposeUiTest<ComponentActivity>.height(tag: String): Dp = onNodeWithTag(tag).getUnclippedBoundsInRoot().height

    private fun AndroidComposeUiTest<ComponentActivity>.description(): String? =
        onNode(hasClickAction()).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.single()

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(
        row: ChatRowState,
        onClick: () -> Unit = { lambdaError() },
        onLongClick: () -> Unit = { lambdaError() },
        onAction: (ChatRowAction) -> Unit = { lambdaError() },
    ) = setSafeContent {
        Row(row, onClick, onLongClick, onAction)
    }

    @Composable
    private fun Row(
        row: ChatRowState,
        onClick: () -> Unit = {},
        onLongClick: () -> Unit = {},
        onAction: (ChatRowAction) -> Unit = {},
    ) {
        ChatRow(
            row = row,
            canReportRoom = true,
            onClick = onClick,
            onLongClick = onLongClick,
            onAction = onAction,
        )
    }
}
