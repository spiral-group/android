/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.roomlist

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.RoomMembershipContent
import io.element.android.libraries.matrix.api.timeline.item.event.StateContent
import io.element.android.libraries.matrix.api.timeline.item.event.UnknownContent
import io.element.android.libraries.matrix.impl.fixtures.factories.aRoomInfoMapper
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.LatestEventValue
import org.matrix.rustcomponents.sdk.MsgLikeContent
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.NoHandle
import org.matrix.rustcomponents.sdk.OtherState
import org.matrix.rustcomponents.sdk.ProfileDetails
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomInfo
import org.matrix.rustcomponents.sdk.RtcCallOutcome
import org.matrix.rustcomponents.sdk.SpiralCall
import org.matrix.rustcomponents.sdk.SpiralCallDirection
import org.matrix.rustcomponents.sdk.SpiralCallKind
import org.matrix.rustcomponents.sdk.SpiralCallOutcome
import org.matrix.rustcomponents.sdk.SpiralLatestEventToolsRow
import org.matrix.rustcomponents.sdk.SpiralMoveLine
import org.matrix.rustcomponents.sdk.SpiralMoveSender
import org.matrix.rustcomponents.sdk.SpiralToolKind
import org.matrix.rustcomponents.sdk.SpiralToolLabel
import org.matrix.rustcomponents.sdk.SpiralToolsRow
import org.matrix.rustcomponents.sdk.SpiralToolsRowLine
import org.matrix.rustcomponents.sdk.TimelineItemContent
import uniffi.matrix_sdk_ui.LatestEventValueLocalState
import uniffi.ruma_events.MessageLikeEventType
import io.element.android.libraries.matrix.api.roomlist.LatestEventValue as ApiLatestEventValue
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveLine as ApiSpiralMoveLine
import io.element.android.libraries.matrix.api.roomlist.SpiralMoveSender as ApiSpiralMoveSender
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall as ApiSpiralCall

/** A room's latest event: an agent's tools change reads as the SDK's row of it, and everything else as Element maps it. */
class RoomSummaryFactoryTest {
    /** A room whose latest event and tools row are what the test says; [rowsAsked] counts the SDK asked for the row. */
    private class ToolsRoom(
        private val latest: LatestEventValue,
        private val row: SpiralToolsRow?,
        private val move: SpiralMoveLine? = null,
        // The time of the event the SDK's one read found latest: the same event as `latest` unless the room moved on in between
        private val rowAt: ULong = 100u,
        private val rowBy: String = "@nova:matrix.org",
        private val call: SpiralCall? = null,
    ) : Room(NoHandle) {
        var rowsAsked = 0

        /** How many times the SDK was asked how the latest call went. */
        var callsAsked = 0

        override suspend fun spiralLatestCall(): SpiralCall? {
            callsAsked++
            return call
        }

        /** The languages the SDK was asked a move line in. */
        val moveLinesAsked = mutableListOf<String>()

        override suspend fun spiralLatestMoveLine(language: String): SpiralMoveLine? {
            moveLinesAsked += language
            return move
        }

        override suspend fun roomInfo(): RoomInfo = aRustRoomInfo()

        override suspend fun latestEvent(): LatestEventValue = latest

        override fun spiralLatestToolsRowWithEvent(): SpiralLatestEventToolsRow {
            rowsAsked++
            return SpiralLatestEventToolsRow(eventId = "\$latest", timestamp = rowAt, sender = rowBy, row = row)
        }
    }

    private val toolsChange = TimelineItemContent.State(stateKey = "@nova:matrix.org", content = OtherState.Custom("com.spiral.tools"))
    private val turnedOn = SpiralToolsRow(
        lines = listOf(
            SpiralToolsRowLine.TurnedOn(
                byYou = false,
                tool = SpiralToolLabel(kind = "translate", toolKind = SpiralToolKind.TRANSLATE, language = "uk", instruction = null),
            ),
        ),
        isByYou = false,
    )

    private fun remote(content: TimelineItemContent) = LatestEventValue.Remote(
        timestamp = 100u,
        sender = "@nova:matrix.org",
        isOwn = false,
        profile = ProfileDetails.Unavailable,
        content = content,
    )

    private suspend fun latestOf(room: ToolsRoom): ApiLatestEventValue.Remote {
        val factory = RoomSummaryFactory(language = { "uk" }, roomInfoMapper = aRoomInfoMapper())
        return factory.create(room).latestEvent as ApiLatestEventValue.Remote
    }

    // What Element has no content for, as a post's action
    private val action = TimelineItemContent.MsgLike(
        content = MsgLikeContent(
            kind = MsgLikeKind.Other(eventType = MessageLikeEventType.CallAnswer),
            threadRoot = null,
            inReplyTo = null,
            threadSummary = null,
        ),
    )

    @Test
    fun `a post's move reads as the SDK's line, asked in the app's language, its mover as the SDK names them`() = runTest {
        val room = ToolsRoom(
            remote(action),
            row = null,
            move = SpiralMoveLine(line = "Зіграв e4", sender = SpiralMoveSender(userId = "@nova:matrix.org", displayName = "\u2068Nova\u2069", isOwn = false)),
        )
        val latest = latestOf(room)
        assertThat(latest.spiralMoveLine).isEqualTo(
            ApiSpiralMoveLine("Зіграв e4", ApiSpiralMoveSender(UserId("@nova:matrix.org"), "\u2068Nova\u2069", isOwn = false))
        )
        assertThat(room.moveLinesAsked).containsExactly("uk")
    }

    @Test
    fun `a move with nobody to name comes as the bare line, and an unknown event without a line is Element's`() = runTest {
        val bare = latestOf(ToolsRoom(remote(action), row = null, move = SpiralMoveLine(line = "Played e4", sender = null)))
        assertThat(bare.spiralMoveLine).isEqualTo(ApiSpiralMoveLine("Played e4", sender = null))
        val none = ToolsRoom(remote(action), row = null, move = null)
        assertThat(latestOf(none).spiralMoveLine).isNull()
        assertThat(latestOf(none).content).isEqualTo(UnknownContent)
    }

    @Test
    fun `a tools change the SDK has a row for reads as that row`() = runTest {
        val room = ToolsRoom(remote(toolsChange), turnedOn)
        val latest = latestOf(room)
        assertThat(latest.spiralRow).isEqualTo(
            ToolsRow(lines = listOf(ToolsRowLine.TurnedOn(false, ToolLabel(RoomToolKind.Translate, language = "uk"))), isByYou = false)
        )
        assertThat(room.rowsAsked).isEqualTo(1)
    }

    @Test
    fun `a row the SDK read for a newer event than the latest one is not drawn under the latest one's sender`() = runTest {
        // Another agent's change came in between: the row names no actor of its own, so the latest event keeps its own line
        val room = ToolsRoom(remote(toolsChange), turnedOn, rowAt = 101u)
        val latest = latestOf(room)
        assertThat(latest.spiralRow).isNull()
        assertThat(latest.content).isInstanceOf(StateContent::class.java)
        assertThat(latest.timestamp).isEqualTo(100L)
        assertThat(room.rowsAsked).isEqualTo(1)
    }

    @Test
    fun `a row the SDK read for another sender's event in the same millisecond is not drawn under the latest one's sender`() = runTest {
        // Two agents changed tools within one millisecond: the time alone can't tell the events apart, the sender can
        val room = ToolsRoom(remote(toolsChange), turnedOn, rowBy = "@echo:matrix.org")
        val latest = latestOf(room)
        assertThat(latest.spiralRow).isNull()
        assertThat(latest.content).isInstanceOf(StateContent::class.java)
        assertThat(room.rowsAsked).isEqualTo(1)
    }

    @Test
    fun `a tools change the SDK has no row for is Element's state event`() = runTest {
        val room = ToolsRoom(remote(toolsChange), row = null)
        val latest = latestOf(room)
        assertThat(latest.spiralRow).isNull()
        assertThat(latest.content).isInstanceOf(StateContent::class.java)
        assertThat(room.rowsAsked).isEqualTo(1)
    }

    @Test
    fun `any other latest event is Element's, the SDK never asked for a row`() = runTest {
        val membership = TimelineItemContent.RoomMembership(userId = "@nova:matrix.org", userDisplayName = null, change = null, reason = null)
        val room = ToolsRoom(remote(membership), turnedOn)
        val latest = latestOf(room)
        assertThat(latest.spiralRow).isNull()
        assertThat(latest.content).isInstanceOf(RoomMembershipContent::class.java)
        assertThat(room.rowsAsked).isEqualTo(0)
        assertThat(room.moveLinesAsked).isEmpty()
        assertThat(latest.spiralMoveLine).isNull()
        assertThat(room.callsAsked).isEqualTo(0)
    }

    private val ring = TimelineItemContent.RtcNotification(
        callIntent = "audio",
        declinedBy = emptyList(),
        activeMembers = emptyList(),
        callStartTsMillis = null,
        isJoined = false,
        notificationType = "ring",
        lifetimeMs = 30_000u,
        outcome = RtcCallOutcome(emptyList(), null, emptyList(), null, false, null, false),
    )

    @Test
    fun `a call reads as Rust's answer for it`() = runTest {
        val room = ToolsRoom(
            remote(ring),
            row = null,
            call = SpiralCall(SpiralCallOutcome.Answered(lengthSecs = 89u), SpiralCallKind.VOICE, SpiralCallDirection.INCOMING, false, null),
        )
        assertThat(latestOf(room).spiralCall).isEqualTo(
            ApiSpiralCall(ApiSpiralCall.Outcome.Answered(lengthSecs = 89), ApiSpiralCall.Kind.Voice, ApiSpiralCall.Direction.Incoming, false, null)
        )
        assertThat(room.callsAsked).isEqualTo(1)
    }

    @Test
    fun `my own ring, still sending, reads as Rust's answer for it too`() = runTest {
        val local = LatestEventValue.Local(
            timestamp = 100u,
            sender = "@me:matrix.org",
            profile = ProfileDetails.Unavailable,
            content = ring,
            state = LatestEventValueLocalState.IS_SENDING,
        )
        val ringing = SpiralCall(
            SpiralCallOutcome.Running(startedTsMillis = null, isGroup = false, callerAlone = true, ownInCall = true, canJoin = false),
            SpiralCallKind.VIDEO,
            SpiralCallDirection.OUTGOING,
            isMissed = false,
            ringsUntilTsMillis = 30_100u,
        )
        val room = ToolsRoom(local, row = null, call = ringing)
        val latest = RoomSummaryFactory(language = { "uk" }, roomInfoMapper = aRoomInfoMapper()).create(room).latestEvent as ApiLatestEventValue.Local
        assertThat(latest.spiralCall).isEqualTo(
            ApiSpiralCall(
                ApiSpiralCall.Outcome.Running(startedMillis = null, isGroup = false, isCallerAlone = true, isOwnInCall = true, canJoin = false),
                ApiSpiralCall.Kind.Video,
                ApiSpiralCall.Direction.Outgoing,
                isMissed = false,
                ringsUntilMillis = 30_100,
            )
        )
    }

    @Test
    fun `my own ring just sent, before the remote echo, reads as Rust's answer too`() = runTest {
        val sent = LatestEventValue.Local(
            timestamp = 100u,
            sender = "@me:matrix.org",
            profile = ProfileDetails.Unavailable,
            content = ring,
            state = LatestEventValueLocalState.HAS_BEEN_SENT,
        )
        val ringing = SpiralCall(
            SpiralCallOutcome.Running(startedTsMillis = null, isGroup = false, callerAlone = true, ownInCall = true, canJoin = false),
            SpiralCallKind.VOICE,
            SpiralCallDirection.OUTGOING,
            isMissed = false,
            ringsUntilTsMillis = 30_100u,
        )
        val room = ToolsRoom(sent, row = null, call = ringing)
        val latest = RoomSummaryFactory(language = { "uk" }, roomInfoMapper = aRoomInfoMapper()).create(room).latestEvent as ApiLatestEventValue.Remote
        assertThat(latest.spiralCall).isEqualTo(
            ApiSpiralCall(
                ApiSpiralCall.Outcome.Running(startedMillis = null, isGroup = false, isCallerAlone = true, isOwnInCall = true, canJoin = false),
                ApiSpiralCall.Kind.Voice,
                ApiSpiralCall.Direction.Outgoing,
                isMissed = false,
                ringsUntilMillis = 30_100,
            )
        )
    }

    @Test
    fun `a call Rust has no answer for keeps Element's line`() = runTest {
        val room = ToolsRoom(remote(ring), row = null, call = null)
        val latest = latestOf(room)
        assertThat(latest.spiralCall).isNull()
        assertThat(room.callsAsked).isEqualTo(1)
    }
}
