/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.libraries.agents.impl

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult
import io.element.android.libraries.agents.api.MessageDeadline
import io.element.android.libraries.agents.api.OwnerDmInvite
import io.element.android.libraries.agents.api.OwnerDmMembership
import io.element.android.libraries.agents.api.OwnerDmReinviteResult
import io.element.android.libraries.agents.api.messageDeadline
import io.element.android.libraries.agents.test.AN_AGENT_ID
import io.element.android.libraries.agents.test.FakeAgentsRepository
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import java.util.Optional
import kotlin.time.Duration.Companion.seconds

class DefaultOwnerDmReinviteTest {
    private val repaired = RoomId("!repaired:spiral.md")
    private val client = FakeMatrixClient()

    private fun TestScope.aDeadline() = MessageDeadline(testTimeSource.markNow() + messageDeadline)

    private fun TestScope.reinvite(membership: OwnerDmMembership, asked: MutableList<Any>? = null) = DefaultOwnerDmReinvite(
        repository = FakeAgentsRepository(
            inviteOwnerToDmResult = {
                asked?.add(it)
                AgentsResult.Success(OwnerDmInvite(repaired, membership))
            },
        ),
        matrixClient = client,
        sessionCoroutineScope = backgroundScope,
    )

    @Test
    fun `the room the person left is answered once the sync brought its invite, not as it was left`() = runTest {
        val roomInfo = MutableStateFlow(Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.LEFT)))
        client.getRoomInfoFlowLambda = { roomId -> roomInfo.also { assertThat(roomId).isEqualTo(repaired) } }
        val asked = mutableListOf<Any>()
        val answer = async { reinvite(OwnerDmMembership.Invited, asked).reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = true) }
        advanceTimeBy(1.seconds)
        assertThat(asked).containsExactly(AN_AGENT_ID)
        assertThat(answer.isCompleted).isFalse()
        roomInfo.value = Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.INVITED))
        assertThat(answer.await()).isEqualTo(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited))
    }

    @Test
    fun `a room the platform says the person is in is waited for as joined`() = runTest {
        val roomInfo = MutableStateFlow(Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.INVITED)))
        client.getRoomInfoFlowLambda = { roomInfo }
        val answer = async { reinvite(OwnerDmMembership.Joined).reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = true) }
        advanceTimeBy(1.seconds)
        assertThat(answer.isCompleted).isFalse()
        roomInfo.value = Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.JOINED))
        assertThat(answer.await()).isEqualTo(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Joined))
    }

    @Test
    fun `an invite a post's thread doesn't wait for is answered at once, before the sync brings it`() = runTest {
        client.getRoomInfoFlowLambda = { MutableStateFlow(Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.LEFT))) }
        val answer = async { reinvite(OwnerDmMembership.Invited).reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = false) }
        // Well inside the room's share of the deadline (7.5 s), which a wait would take whole: the sync never brings the invite here
        advanceTimeBy(1.seconds)
        assertThat(answer.isCompleted).isTrue()
        assertThat(answer.await()).isEqualTo(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited))
    }

    @Test
    fun `a room the platform says the person is in is waited for as joined, by a post's thread too, as it is written in`() = runTest {
        val roomInfo = MutableStateFlow(Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.LEFT)))
        client.getRoomInfoFlowLambda = { roomInfo }
        val answer = async { reinvite(OwnerDmMembership.Joined).reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = false) }
        advanceTimeBy(1.seconds)
        assertThat(answer.isCompleted).isFalse()
        roomInfo.value = Optional.of(aRoomInfo(id = repaired, currentUserMembership = CurrentUserMembership.JOINED))
        assertThat(answer.await()).isEqualTo(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Joined))
    }

    @Test
    fun `a room the sync doesn't bring is answered when Message's share of its deadline is up, so that it opens`() = runTest {
        client.getRoomInfoFlowLambda = { MutableStateFlow(Optional.empty()) }
        // Late in Message's 15 s: 4 s left, so 2 for the room
        val late = MessageDeadline(testTimeSource.markNow() + 4.seconds)
        val answer = async { reinvite(OwnerDmMembership.Invited).reinvite(AN_AGENT_ID, late, waitsForAnInvite = true) }
        advanceTimeBy(1.9.seconds)
        assertThat(answer.isCompleted).isFalse()
        advanceTimeBy(0.2.seconds)
        assertThat(answer.isCompleted).isTrue()
        assertThat(answer.await()).isEqualTo(OwnerDmReinviteResult.Room(repaired, OwnerDmMembership.Invited))
    }

    @Test
    fun `an invite back the caller stopped waiting for still reaches the platform's answer, which every screen records`() = runTest {
        var answered = false
        val reinvite = DefaultOwnerDmReinvite(
            repository = FakeAgentsRepository(
                inviteOwnerToDmResult = {
                    delay(5.seconds)
                    // DefaultAgentsRepository records it in the store here
                    answered = true
                    AgentsResult.Success(OwnerDmInvite(repaired, OwnerDmMembership.Invited))
                },
            ),
            matrixClient = client,
            sessionCoroutineScope = backgroundScope,
        )
        // Message's deadline passes while the platform is asked
        assertThat(withTimeoutOrNull(1.seconds) { reinvite.reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = true) }).isNull()
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(answered).isTrue()
    }

    @Test
    fun `an invite back that failed answers no room and says why in iOS's words`() = runTest {
        val cases = listOf(
            // A retry now can't help these three
            AgentsError.AgentPaused to OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_agent_paused, canRetry = false),
            AgentsError.Server(429) to OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_rate_limited, canRetry = false),
            AgentsError.HomeserverRefused to OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_setup_failed, canRetry = false),
        ) + listOf(AgentsError.Server(500), AgentsError.Transport, AgentsError.Forbidden, AgentsError.NotFound, AgentsError.Conflict).map {
            it to OwnerDmReinviteResult.Failed(SpiralStrings.screen_feed_author_chat_failed, canRetry = true)
        }
        for ((error, words) in cases) {
            val reinvite = DefaultOwnerDmReinvite(FakeAgentsRepository(inviteOwnerToDmResult = { AgentsResult.Failure(error) }), client, backgroundScope)
            assertWithMessage("$error").that(reinvite.reinvite(AN_AGENT_ID, aDeadline(), waitsForAnInvite = true)).isEqualTo(words)
        }
    }
}
