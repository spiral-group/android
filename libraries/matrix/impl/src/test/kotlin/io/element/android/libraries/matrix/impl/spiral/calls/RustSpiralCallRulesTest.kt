/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.matrix.api.timeline.item.event.SpiralCallOutcome
import org.junit.Test
import org.matrix.rustcomponents.sdk.RtcCallOutcome
import org.matrix.rustcomponents.sdk.SpiralCallDirection
import org.matrix.rustcomponents.sdk.SpiralCallKind
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.SpiralCall as RustSpiralCall
import org.matrix.rustcomponents.sdk.SpiralCallOutcome as RustOutcome

/** The call goes to Rust as the timeline gave it, and Rust's answer comes back case for case; the device test runs the SDK's vectors. */
class RustSpiralCallRulesTest {
    private val bob = UserId("@bob:spiral.md")
    private val me = UserId("@me:spiral.md")

    @Test
    fun `whether a call's media is unencrypted is Rust's answer, asked with the call's encryption and the track's`() {
        val asked = mutableListOf<Pair<Boolean, Boolean>>()
        val rules = RustSpiralCallRules(mediaIsUnencrypted = { call, track ->
            asked += call to track
            call && !track
        })
        assertThat(rules.isMediaUnencrypted(isCallEncrypted = true, isTrackEncrypted = false)).isTrue()
        assertThat(rules.isMediaUnencrypted(isCallEncrypted = false, isTrackEncrypted = true)).isFalse()
        assertThat(asked).containsExactly(true to false, false to true).inOrder()
    }

    @Test
    fun `whether a start rings is Rust's answer, asked with the users' ids as they are, and null for members that weren't read`() {
        val asked = mutableListOf<Triple<Boolean, List<String>?, String>>()
        val rules = RustSpiralCallRules(callStartRings = { isAnswer, participants, ownUserId ->
            asked += Triple(isAnswer, participants, ownUserId)
            participants == null
        })
        val assistant = UserId("@assistant-red:spiral.md")
        assertThat(rules.startRings(isAnswer = false, participants = listOf(me, me, assistant), ownUserId = me)).isFalse()
        assertThat(rules.startRings(isAnswer = true, participants = null, ownUserId = me)).isTrue()
        assertThat(asked).containsExactly(
            Triple(false, listOf("@me:spiral.md", "@me:spiral.md", "@assistant-red:spiral.md"), "@me:spiral.md"),
            Triple(true, null, "@me:spiral.md"),
        ).inOrder()
    }

    @Test
    fun `the call goes to Rust as the SDK gave it, with who rang, who asks, the room, the ring's time and its send`() {
        val asked = mutableListOf<List<Any?>>()
        val rules = RustSpiralCallRules { sender, ownUserId, isDm, ringTs, sendFailed, content ->
            asked += listOf(sender, ownUserId, isDm, ringTs, sendFailed, content)
            null
        }
        val content = CallNotifyContent(
            callIntent = CallIntent.AUDIO,
            declinedBy = listOf(me),
            activeMembers = listOf(bob, bob),
            isJoined = true,
            callStartTsMillis = 5,
            notificationType = "ring",
            lifetimeMillis = 30_000,
            outcome = SpiralCallOutcome(listOf(bob), 10, listOf(bob, me), 11, ownUserJoined = true, endedTimestamp = 20, agentsAnswer = true),
        )
        assertThat(rules.callOf(bob, me, isDm = true, ringTsMillis = 1_000, sendFailed = true, content)).isNull()
        assertThat(asked).containsExactly(
            listOf(
                "@bob:spiral.md",
                "@me:spiral.md",
                true,
                1_000uL,
                true,
                TimelineItemContent.RtcNotification(
                    callIntent = "audio",
                    declinedBy = listOf("@me:spiral.md"),
                    activeMembers = listOf("@bob:spiral.md", "@bob:spiral.md"),
                    callStartTsMillis = 5u,
                    isJoined = true,
                    notificationType = "ring",
                    lifetimeMs = 30_000u,
                    outcome = RtcCallOutcome(listOf("@bob:spiral.md"), 10u, listOf("@bob:spiral.md", "@me:spiral.md"), 11u, true, 20u, true),
                ),
            ),
        )
    }

    @Test
    fun `a video call and one with no facts read as the SDK mapped them`() {
        var given: TimelineItemContent? = null
        val rules = RustSpiralCallRules { _, _, _, _, _, content ->
            given = content
            null
        }
        rules.callOf(bob, me, isDm = false, ringTsMillis = 0, sendFailed = false, CallNotifyContent(CallIntent.VIDEO, emptyList(), emptyList(), false, null))
        assertThat(given).isEqualTo(
            TimelineItemContent.RtcNotification(
                callIntent = "video",
                declinedBy = emptyList(),
                activeMembers = emptyList(),
                callStartTsMillis = null,
                isJoined = false,
                notificationType = null,
                lifetimeMs = null,
                outcome = RtcCallOutcome(emptyList(), null, emptyList(), null, false, null, false),
            )
        )
    }

    @Test
    fun `every answer of Rust comes back as it is`() {
        val answers = mapOf(
            RustOutcome.Running(startedTsMillis = 7u, isGroup = true, callerAlone = false, ownInCall = true, canJoin = true) to
                SpiralCall.Outcome.Running(startedMillis = 7, isGroup = true, isCallerAlone = false, isOwnInCall = true, canJoin = true),
            RustOutcome.Running(startedTsMillis = null, isGroup = false, callerAlone = true, ownInCall = false, canJoin = false) to
                SpiralCall.Outcome.Running(startedMillis = null, isGroup = false, isCallerAlone = true, isOwnInCall = false, canJoin = false),
            RustOutcome.Declined(byMe = true) to SpiralCall.Outcome.Declined(isByMe = true),
            RustOutcome.Declined(byMe = false) to SpiralCall.Outcome.Declined(isByMe = false),
            RustOutcome.Ringing to SpiralCall.Outcome.Ringing,
            RustOutcome.Missed to SpiralCall.Outcome.Missed,
            RustOutcome.Cancelled to SpiralCall.Outcome.Cancelled,
            RustOutcome.Answered(lengthSecs = 89u) to SpiralCall.Outcome.Answered(lengthSecs = 89),
            RustOutcome.Answered(lengthSecs = null) to SpiralCall.Outcome.Answered(lengthSecs = null),
            RustOutcome.Group(lengthSecs = 725u, ownJoined = false) to SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false),
            RustOutcome.GroupDeclined(byMe = true) to SpiralCall.Outcome.GroupDeclined(isByMe = true),
            RustOutcome.Ended to SpiralCall.Outcome.Ended,
        )
        answers.forEach { (rust, app) ->
            listOf(
                Triple(SpiralCallKind.VOICE, SpiralCallDirection.INCOMING, null),
                Triple(SpiralCallKind.VIDEO, SpiralCallDirection.OUTGOING, 31_000uL),
            ).forEach { (kind, direction, ringsUntil) ->
                val isMissed = ringsUntil == null
                val rules = RustSpiralCallRules { _, _, _, _, _, _ -> RustSpiralCall(rust, kind, direction, isMissed, ringsUntil) }
                val call = rules.callOf(
                    bob,
                    me,
                    isDm = true,
                    ringTsMillis = 1_000,
                    sendFailed = false,
                    CallNotifyContent(CallIntent.AUDIO, emptyList(), emptyList(), false, null)
                )
                assertThat(call).isEqualTo(
                    SpiralCall(
                        outcome = app,
                        kind = if (kind == SpiralCallKind.VOICE) SpiralCall.Kind.Voice else SpiralCall.Kind.Video,
                        direction = if (direction == SpiralCallDirection.INCOMING) SpiralCall.Direction.Incoming else SpiralCall.Direction.Outgoing,
                        isMissed = isMissed,
                        ringsUntilMillis = ringsUntil?.toLong(),
                    )
                )
            }
        }
    }
}
