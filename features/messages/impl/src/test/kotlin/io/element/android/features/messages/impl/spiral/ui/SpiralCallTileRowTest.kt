/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.height
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.messages.impl.spiral.calltile.SpiralCallTileState
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.eventformatter.api.SpiralCallWords
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.notification.CallIntent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall.Direction.Incoming
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCall.Direction.Outgoing
import io.element.android.libraries.matrix.api.timeline.item.event.CallNotifyContent
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.json.JSONObject
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The call tile draws Rust's answer (1.0.5): its words as iOS's tiles read call-outcome.json's answers, and its two actions (W3 § 9, W7
 * § 9): Join on a running call I'm not in, and a missed call tapped to call back.
 */
@Config(qualifiers = "en")
class SpiralCallTileRowTest : RobolectricTest() {
    @Test
    fun `a running call I'm not in has Join, which joins it the way it runs`() = runAndroidComposeUiTest<ComponentActivity> {
        val asked = tile(running(startedMillis = 1_000), kind = SpiralCall.Kind.Video, members = listOf(OLENA))
        onNodeWithText("Join").performClick()
        assertThat(asked).containsExactly(false)
    }

    @Test
    fun `a running call this device is in has no Join`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(startedMillis = 1_000), members = listOf(OLENA, ME), isInCallHere = true)
        onNodeWithText("Join").assertDoesNotExist()
    }

    // K3c review L10: «mine» is this device: my other device in the call leaves Join here
    @Test
    fun `a running call only my other device is in still has Join here`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(startedMillis = 1_000), members = listOf(OLENA, ME), isInCallHere = false)
        onNodeWithText("Join").assertExists()
    }

    // Review: while my ring starts the room has no call yet, so this device isn't "in" it, but Rust says I am: no Join on my own call
    @Test
    fun `my own ring nobody joined yet has no Join`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(isCallerAlone = true, canJoin = false), direction = Outgoing, isInCallHere = false)
        onNodeWithText("Outgoing call").assertExists()
        onNodeWithText("Join").assertDoesNotExist()
    }

    @Test
    fun `a missed call is tapped to call back the same way`() = runAndroidComposeUiTest<ComponentActivity> {
        val asked = tile(SpiralCall.Outcome.Missed)
        onNodeWithText("Missed call", substring = true).performClick()
        assertThat(asked).containsExactly(true)
    }

    // Only its look is a missed call's: a tap would ring the whole group (2026-12-22)
    @Test
    fun `a group call I missed is red and no button, and doesn't offer to call back`() = runAndroidComposeUiTest<ComponentActivity> {
        val outcomes = listOf(SpiralCall.Outcome.Group(725, isOwnJoined = false), SpiralCall.Outcome.GroupDeclined(isByMe = false), SpiralCall.Outcome.Ended)
        var outcome by mutableStateOf<SpiralCall.Outcome>(outcomes.first())
        setContent {
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = OLENA, senderDisplayName = "Olena"),
                content = content(SpiralCall.Kind.Video, Incoming, emptyList()),
                state = SpiralCallTileState(
                    call = SpiralCall(outcome, SpiralCall.Kind.Video, Incoming, isMissed = true, ringsUntilMillis = null),
                    isDm = false,
                    isOwnRing = false,
                ),
                isInCallHere = false,
                onCall = { error("a group was rung") },
            )
        }
        for (missed in outcomes) {
            outcome = missed
            waitForIdle()
            onNodeWithText("Missed group call", useUnmergedTree = true).assertExists()
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(0)
            onAllNodesWithText("Tap to call back", substring = true, useUnmergedTree = true).assertCountEquals(0)
        }
    }

    // The caller's membership isn't here yet. Not «Missed call» while the phone rings, and no jump when it stops
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // real text heights
    @Config(qualifiers = "en-w411dp") // a phone where every title is one line
    fun `a ring still ringing before the room has its call names the caller, and a direct chat's tile keeps its height when it is missed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var isRinging by mutableStateOf(true)
            var isDm by mutableStateOf(true)
            setContent {
                Box(Modifier.testTag("tile")) {
                    SpiralCallTileView(
                        event = aTimelineItemEvent(senderId = OLENA, senderDisplayName = "Olena"),
                        content = content(SpiralCall.Kind.Voice, Incoming, emptyList()),
                        state = SpiralCallTileState(
                            call = SpiralCall(
                                outcome = when {
                                    isRinging -> SpiralCall.Outcome.Ringing
                                    isDm -> SpiralCall.Outcome.Missed
                                    else -> SpiralCall.Outcome.Ended
                                },
                                kind = SpiralCall.Kind.Voice,
                                direction = Incoming,
                                isMissed = !isRinging,
                                ringsUntilMillis = if (isRinging) 30_000 else null,
                            ),
                            isDm = isDm,
                            isOwnRing = false,
                        ),
                        isInCallHere = false,
                        onCall = {},
                    )
                }
            }
            for (dm in listOf(true, false)) {
                isDm = dm
                isRinging = true
                waitForIdle()
                onNodeWithText("Olena started a call", useUnmergedTree = true).assertExists()
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(0)
                val ringing = onNodeWithTag("tile").getUnclippedBoundsInRoot()
                isRinging = false
                waitForIdle()
                onNodeWithText(if (dm) "Missed call" else "Missed group call", useUnmergedTree = true).assertExists()
                // A group's loses the line of faces, as every group call's does when it ends
                if (dm) assertThat(onNodeWithTag("tile").getUnclippedBoundsInRoot().height.value).isWithin(0.5f).of(ringing.height.value)
            }
        }

    @Test
    fun `an answered call is no button`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(SpiralCall.Outcome.Answered(lengthSecs = 140))
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(0)
    }

    // iOS: my own group call nobody joined yet says so under its title, someone else's says who started it
    @Test
    fun `a group call nobody joined yet says whose it is`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(isGroup = true, isCallerAlone = true), direction = Outgoing, members = listOf(ME), isDm = false)
        onNodeWithText("Group call in progress", useUnmergedTree = true).assertExists()
        onNodeWithText("Outgoing call", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `someone else's group call nobody joined yet names who started it`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(isGroup = true, isCallerAlone = true), members = listOf(OLENA), isDm = false)
        onNodeWithText("Olena started a call", useUnmergedTree = true).assertExists()
    }

    // iOS: a person in the call with two devices is one face and counts once
    @Test
    fun `a group call counts each person once`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(running(isGroup = true, startedMillis = 1_000), members = listOf(OLENA, TARAS, OLENA), isDm = false)
        onNodeWithText("2 joined", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a call Rust has no answer for is the plain ended tile, on the side of who rang`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(outcome = null)
        onNodeWithText("Call ended").assertExists()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(0)
    }

    // call-outcome.json (the SDK's, 1.0.5): each answer's title and line, worded as iOS's vector test words them
    @Test
    fun `every call-outcome vector's tile reads its words`() = runAndroidComposeUiTest<ComponentActivity> {
        val bytes = File(CALL_VECTORS).readBytes()
        assertThat(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }).isEqualTo(CALL_VECTORS_SHA256)
        val cases = JSONObject(bytes.decodeToString()).getJSONArray("facts_cases")
        assertThat(cases.length()).isEqualTo(75)
        var case by mutableStateOf(cases.getJSONObject(0))
        setContent {
            val expect = case.getJSONObject("expect")
            val facts = case.getJSONObject("facts")
            val call = expect.toCall()
            val members = facts.optJSONArray("active_members")?.let { array -> List(array.length()) { UserId(array.getString(it)) } }.orEmpty()
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = if (call.direction == Outgoing) ME else OLENA, senderDisplayName = "Olena"),
                content = content(call.kind, call.direction, members),
                state = SpiralCallTileState(call, isDm = facts.getBoolean("is_dm"), isOwnRing = call.direction == Outgoing),
                isInCallHere = false,
                onCall = {},
            )
        }
        for (i in 0 until cases.length()) {
            case = cases.getJSONObject(i)
            waitForIdle()
            val (title, line) = tileWords(case.getJSONObject("expect"))
            assertWithMessage("${case.getString("name")}: $title").that(onAllNodesWithText(title, useUnmergedTree = true).fetchSemanticsNodes()).isNotEmpty()
            line?.let {
                assertWithMessage(
                "${case.getString("name")}: $it"
            ).that(onAllNodesWithText(it, substring = true, useUnmergedTree = true).fetchSemanticsNodes()).isNotEmpty()
            }
            // Only a direct call I missed calls back; the vectors' group ones look missed (SpiralCallWords.icon, tone) and don't
            val isMissedDm = case.getJSONObject("expect").getBoolean("is_missed") && case.getJSONObject("facts").getBoolean("is_dm")
            val callsBack = onAllNodesWithText("Tap to call back", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            assertWithMessage("${case.getString("name")}: missed").that(callsBack).isEqualTo(isMissedDm)
            // This device isn't in the call: Join is Rust's answer, whoever rang
            val canJoin = case.getJSONObject("expect").optBoolean("can_join", false)
            assertWithMessage("${case.getString("name")}: Join").that(onAllNodesWithText("Join").fetchSemanticsNodes().isNotEmpty()).isEqualTo(canJoin)
        }
    }

    // RELEASE-1.0.5: a Persian length's digits are Persian, and a «·» beside «۱» reads as one; the language's separator (iOS's string)
    @Test
    @Config(qualifiers = "fa")
    fun `a group call's length is joined by the language's separator`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(SpiralCall.Outcome.Group(lengthSecs = 725, isOwnJoined = false), isDm = false)
        val length = SpiralCallWords.lengthText(725.seconds, activity!!.resources.configuration.locales[0])
        val notJoined = activity!!.getString(SpiralStrings.screen_native_call_tile_not_joined)
        onNodeWithText("$length\u060C $notJoined", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `a running call's clock reads as iOS's timer`() {
        assertThat(callClock(42.seconds)).isEqualTo("0:42")
        assertThat(callClock(4.minutes + 12.seconds)).isEqualTo("4:12")
        assertThat(callClock(1.hours + 4.minutes + 12.seconds)).isEqualTo("1:04:12")
    }

    /** iOS's `tombstoneTitle` / `tombstoneSubtitle` and `activeTitle`, with Rust's length. */
    private fun tileWords(expect: JSONObject): Pair<String, String?> {
        val outcome = expect.getString("outcome")
        // Rust's length, as the vectors give it: the test words it, it doesn't measure it
        val length = if (expect.has("length_secs") && !expect.isNull("length_secs")) lengthInWords(expect.getLong("length_secs")) else null
        val isOutgoing = expect.getString("direction") == "outgoing"
        return when (outcome) {
            // Who rang, and no more
            "ringing" -> "Olena started a call" to null
            "declined" -> (if (expect.getBoolean("by_me")) "You declined a call" else "Call declined") to null
            "group_declined", "ended" -> (if (expect.getBoolean("is_missed")) "Missed group call" else "Call ended") to null
            "missed" -> "Missed call" to "Tap to call back"
            "cancelled" -> "Cancelled call" to null
            "answered" -> (if (isOutgoing) "Outgoing call" else "Incoming call") to length
            "group" -> (if (expect.getBoolean("is_missed")) "Missed group call" else "Group call") to
                listOfNotNull(length, "You didn't join".takeUnless { expect.getBoolean("own_joined") }).joinToString(" · ").ifEmpty { null }
            "running" -> when {
                expect.getBoolean("is_group") -> "Group call in progress"
                expect.getBoolean("caller_alone") -> if (isOutgoing) "Outgoing call" else "Olena started a call"
                else -> "Call in progress"
            } to null
            else -> error("an outcome the vectors don't define: $outcome")
        }
    }

    private fun lengthInWords(secs: Long): String =
        listOfNotNull(
            (secs / 3600).takeIf { it > 0 }?.let { "${it}h" },
            (secs / 60 % 60).takeIf { it > 0 }?.let { "${it}m" },
            (secs % 60).takeIf { it > 0 || secs < 60 }?.let { "${it}s" },
        ).joinToString(" ")

    private fun JSONObject.toCall(): SpiralCall {
        fun longOrNull(key: String) = if (isNull(key)) null else getLong(key)
        return SpiralCall(
            outcome = when (val outcome = getString("outcome")) {
                "running" -> SpiralCall.Outcome.Running(
                    startedMillis = longOrNull("started_ts"),
                    isGroup = getBoolean("is_group"),
                    isCallerAlone = getBoolean("caller_alone"),
                    isOwnInCall = getBoolean("own_in_call"),
                    canJoin = getBoolean("can_join"),
                )
                "ringing" -> SpiralCall.Outcome.Ringing
                "declined" -> SpiralCall.Outcome.Declined(getBoolean("by_me"))
                "missed" -> SpiralCall.Outcome.Missed
                "cancelled" -> SpiralCall.Outcome.Cancelled
                "answered" -> SpiralCall.Outcome.Answered(longOrNull("length_secs"))
                "group" -> SpiralCall.Outcome.Group(longOrNull("length_secs"), getBoolean("own_joined"))
                "group_declined" -> SpiralCall.Outcome.GroupDeclined(getBoolean("by_me"))
                "ended" -> SpiralCall.Outcome.Ended
                else -> error("an outcome the vectors don't define: $outcome")
            },
            kind = if (getString("kind") == "voice") SpiralCall.Kind.Voice else SpiralCall.Kind.Video,
            direction = if (getString("direction") == "outgoing") Outgoing else Incoming,
            isMissed = getBoolean("is_missed"),
            ringsUntilMillis = if (optBoolean("rings")) 30_000 else null,
        )
    }

    private fun running(isGroup: Boolean = false, isCallerAlone: Boolean = false, startedMillis: Long? = null, canJoin: Boolean = true) =
        SpiralCall.Outcome.Running(startedMillis, isGroup, isCallerAlone, isOwnInCall = false, canJoin = canJoin)

    private fun content(kind: SpiralCall.Kind, direction: SpiralCall.Direction, members: List<UserId>) = SpiralCallTileContent(
        notify = CallNotifyContent(
            callIntent = if (kind == SpiralCall.Kind.Voice) CallIntent.AUDIO else CallIntent.VIDEO,
            declinedBy = emptyList(),
            activeMembers = members,
            isJoined = ME in members,
            callStartTsMillis = null,
        ),
        sender = if (direction == Outgoing) ME else OLENA,
        ringTsMillis = 0,
        sendFailed = false,
    )

    /** Draws the tile of Rust's [outcome] (none: no answer); what it asked for, voice or not, in order. */
    private fun AndroidComposeUiTest<ComponentActivity>.tile(
        outcome: SpiralCall.Outcome?,
        kind: SpiralCall.Kind = SpiralCall.Kind.Voice,
        direction: SpiralCall.Direction = Incoming,
        members: List<UserId> = emptyList(),
        isDm: Boolean = true,
        isInCallHere: Boolean = false,
        isMissed: Boolean = outcome == SpiralCall.Outcome.Missed,
        ringsUntilMillis: Long? = null,
    ): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        val call = outcome?.let { SpiralCall(it, kind, direction, isMissed, ringsUntilMillis) }
        setContent {
            SpiralCallTileView(
                event = aTimelineItemEvent(senderId = if (direction == Outgoing) ME else OLENA, senderDisplayName = "Olena"),
                content = content(kind, direction, members),
                state = SpiralCallTileState(call, isDm = isDm, isOwnRing = direction == Outgoing),
                isInCallHere = isInCallHere,
                onCall = { asked += it },
            )
        }
        return asked
    }

    private companion object {
        val ME = UserId("@me:spiral.md")
        val OLENA = UserId("@olena:spiral.md")
        val TARAS = UserId("@taras:spiral.md")

        // The device tests' copy (libraries/matrix/impl androidTest), from the module's directory
        const val CALL_VECTORS = "../../../libraries/matrix/impl/src/androidTest/assets/vectors/call-outcome.json"

        // crates/spiral-platform/tests/vectors/SHA256 of the SDK at d359c260a (Kotlin SDK 26.12.17-spiral.19); iOS's copy is the same
        const val CALL_VECTORS_SHA256 = "a94a289a818327753357225dcf7cd8a87b34cff0b3ccb8bc203bf642e34a13c7"
    }
}
