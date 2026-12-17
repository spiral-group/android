/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.messages.impl.spiral.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.SpiralCallTileContent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiral.timeline.CallFacts
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The call tiles' two actions (W3 § 9, W7 § 9): Join on a running call I'm not in, and a missed call tapped to call back. */
class SpiralCallTileRowTest : RobolectricTest() {
    @Test
    fun `a running call I'm not in has Join, which joins it the way it runs`() = runAndroidComposeUiTest<ComponentActivity> {
        val asked = tile(aCall(OLENA, activeMembers = listOf(OLENA), answeredTs = 1_000, endedTs = null, isVoice = false))
        onNodeWithText("Join").performClick()
        assertThat(asked).containsExactly(false)
    }

    @Test
    fun `a running call this device is in has no Join`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(aCall(OLENA, activeMembers = listOf(OLENA, ME.value), answeredTs = 1_000, endedTs = null, isJoined = true), isInCallHere = true)
        onNodeWithText("Join").assertDoesNotExist()
    }

    // K3c review L10: «mine» is this device: my other device in the call leaves Join here
    @Test
    fun `a running call only my other device is in still has Join here`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(aCall(OLENA, activeMembers = listOf(OLENA, ME.value), answeredTs = 1_000, endedTs = null, isJoined = true), isInCallHere = false)
        onNodeWithText("Join").assertExists()
    }

    @Test
    fun `a missed call is tapped to call back the same way`() = runAndroidComposeUiTest<ComponentActivity> {
        val asked = tile(aCall(OLENA, isVoice = true))
        onNodeWithText("Missed call", substring = true).performClick()
        assertThat(asked).containsExactly(true)
    }

    @Test
    fun `an answered call is no button`() = runAndroidComposeUiTest<ComponentActivity> {
        tile(aCall(OLENA, answeredTs = 1_000, endedTs = 141_000))
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(0)
    }

    @Test
    fun `a running call's clock reads as iOS's timer`() {
        assertThat(callClock(42.seconds)).isEqualTo("0:42")
        assertThat(callClock(4.minutes + 12.seconds)).isEqualTo("4:12")
        assertThat(callClock(1.hours + 4.minutes + 12.seconds)).isEqualTo("1:04:12")
    }

    /** Draws the tile of [facts] in a DM; what it asked for, voice or not, in order. */
    private fun AndroidComposeUiTest<ComponentActivity>.tile(facts: CallFacts, isInCallHere: Boolean = false): List<Boolean> {
        val asked = mutableListOf<Boolean>()
        setContent {
            SpiralCallTileRow(
                event = aTimelineItemEvent(senderId = UserId(facts.sender), senderDisplayName = "Olena"),
                content = SpiralCallTileContent(facts),
                isDm = true,
                ownUserId = ME,
                isInCallHere = isInCallHere,
                onCall = { asked += it },
            )
        }
        return asked
    }

    private fun aCall(
        sender: String,
        activeMembers: List<String> = emptyList(),
        answeredTs: Long? = null,
        endedTs: Long? = 20_000,
        isVoice: Boolean = true,
        isJoined: Boolean = false,
    ) = CallFacts(
        sender = sender,
        notificationType = "ring",
        isVoice = isVoice,
        declinedBy = emptyList(),
        activeMembers = activeMembers,
        isJoined = isJoined,
        answeredBy = listOfNotNull(answeredTs?.let { OLENA }),
        answeredTs = answeredTs,
        firstJoinedTs = null,
        ownJoined = false,
        endedTs = endedTs,
    )

    private companion object {
        val ME = UserId("@me:spiral.md")
        const val OLENA = "@olena:spiral.md"
    }
}
