/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallConnection
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallMediaParticipant
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Who answers a call, whom it is with and when it is over, from the call's facts through the SDK's own library, as the call's session has it
 * (`CallSession`). Every case of the rule is in call-presentation.json (`party`); here are those that a person meets.
 */
@RunWith(AndroidJUnit4::class)
class SpiralCallPartyOnDeviceTest {
    @Test
    fun aCallNobodyAnsweredIsNotOverWhoeverComesAndGoes() {
        val call = Call(chat = null)
        // Bob's phone joins before its key, and gives up
        call.here = mapOf(BOB to Seat(isAuthorized = false))
        call.look(0).expect(isAnswered = false, isOver = false)
        call.here = emptyMap()
        call.look(1_000).expect(isAnswered = false, isOver = false)
        call.here = mapOf(BOB to Seat())
        call.look(2_000).expect(isAnswered = true, isOver = false)
        call.here = emptyMap()
        call.look(3_000).expect(isAnswered = true, isOver = true)
    }

    @Test
    fun myHelperInAChatWithSomebodyElsesAssistantNeitherAnswersNorHoldsTheCall() {
        val call = Call(SpiralAssistantChat(joined = listOf(ME, MINE, BOBS), hinted = listOf(MINE, BOBS)))
        // An ordinary call from its first frame, and with Bob's
        assertThat(call.translation.party.agents).containsExactly(BOBS)
        assertThat(call.translation.party.areOwn).isFalse()
        call.here = mapOf(MINE to AGENT_SEAT)
        call.look(0).expect(isAnswered = false, isOver = false)
        call.here = emptyMap()
        call.look(1_000).expect(isAnswered = false, isOver = false)
        call.here = mapOf(MINE to AGENT_SEAT, BOBS to AGENT_SEAT)
        val answered = call.look(2_000)
        answered.expect(isAnswered = true, isOver = false)
        assertThat(answered.party.areOwn).isFalse()
        call.here = mapOf(MINE to AGENT_SEAT)
        call.look(3_000).expect(isAnswered = true, isOver = true)
    }

    @Test
    fun anAnsweredCallOutlivesALostLinkByThreeSecondsAndNoMore() {
        val withMine = Call(SpiralAssistantChat(joined = listOf(ME, MINE), hinted = listOf(MINE)))
        // Bob is known by his media alone: his membership isn't synced yet
        val withBob = Call(chat = null, isJoined = true)
        for ((call, peer) in listOf(withMine to mapOf(MINE to AGENT_SEAT), withBob to mapOf(BOB to Seat(isMember = false, isAuthorized = false)))) {
            call.here = peer
            // MatrixRTC goes on without the media server: who is a member stays one
            call.members = peer.filterValues { it.isMember }.keys
            call.look(0).expect(isAnswered = true, isOver = false)
            for (isBack in listOf(true, false)) {
                call.link = SpiralCallLink.Reconnecting
                call.here = emptyMap()
                val start = if (isBack) 10_000L else 100_000L
                for (at in listOf(0L, 2_000L, 20_000L)) call.look(start + at).expect(isAnswered = true, isOver = false)
                call.link = SpiralCallLink.Up
                val up = call.look(start + 21_000)
                up.expect(isAnswered = true, isOver = false)
                assertThat(up.nextLookAtMs).isEqualTo(start + 24_000)
                if (isBack) call.here = peer
                call.look(start + 23_999).expect(isAnswered = true, isOver = false)
                call.look(start + 24_000).expect(isAnswered = true, isOver = !isBack)
            }
        }
    }

    /** Their network blinks while I still connect: the server takes their membership back, and their phone publishes it again. */
    @Test
    fun aCallIAnswerWaitsEightSecondsForACallerWhoIsGoneBeforeIAmConnectedAndNoLongerOnceIAm() {
        val call = Call(chat = null, isJoined = true)
        call.link = SpiralCallLink.Connecting
        call.members = setOf(BOB)
        call.look(0).expect(isAnswered = true, isOver = false)
        call.members = emptySet()
        val gone = call.look(1_000)
        gone.expect(isAnswered = true, isOver = false)
        assertThat(gone.nextLookAtMs).isEqualTo(9_000)
        call.look(8_999).expect(isAnswered = true, isOver = false)
        call.members = setOf(BOB)
        call.look(8_999).expect(isAnswered = true, isOver = false)
        call.members = emptySet()
        call.look(20_000).expect(isAnswered = true, isOver = false)
        // The first look over the link decides at once
        call.link = SpiralCallLink.Up
        call.look(21_000).expect(isAnswered = true, isOver = true)
        val left = Call(chat = null, isJoined = true)
        left.link = SpiralCallLink.Connecting
        left.members = setOf(BOB)
        left.look(0)
        left.members = emptySet()
        left.look(1_000)
        left.look(9_000).expect(isAnswered = true, isOver = true)
    }

    @Test
    fun aPersonWhoJoinsChangesNothingOfWhomAnAssistantsCallIsWith() {
        val call = Call(SpiralAssistantChat(joined = listOf(ME, MINE), hinted = listOf(MINE)))
        call.ownAgents = SpiralOwnAgents.Read(listOf(MINE))
        call.here = mapOf(MINE to AGENT_SEAT)
        val before = call.look(0).party
        assertThat(before.agents).containsExactly(MINE)
        assertThat(before.areOwn).isTrue()
        call.chat = SpiralAssistantChat(joined = listOf(ME, MINE, BOB, BOBS), hinted = listOf(MINE))
        call.here = mapOf(MINE to AGENT_SEAT, BOB to Seat(), BOBS to AGENT_SEAT)
        assertThat(call.look(1_000).party).isEqualTo(before)
        // But it isn't over while he is there, once whom it is with has gone
        call.here = mapOf(BOB to Seat())
        call.look(2_000).expect(isAnswered = true, isOver = false)
        call.here = emptyMap()
        call.look(3_000).expect(isAnswered = true, isOver = true)
    }

    /** Silent, he may be there though the server took his membership back; his phone has eight seconds to publish it again. */
    @Test
    fun aMutedPersonWhoseMembershipIsGoneIsWaitedForWhileTheirConnectionStands() {
        val call = Call(chat = null)
        val muted = Seat(isMuted = true)
        call.here = mapOf(BOB to muted)
        call.look(0).expect(isAnswered = true, isOver = false)
        call.here = mapOf(BOB to muted.copy(isMember = false))
        val gone = call.look(60_000)
        gone.expect(isAnswered = true, isOver = false)
        assertThat(gone.nextLookAtMs).isEqualTo(68_000)
        call.here = mapOf(BOB to muted)
        val back = call.look(63_000)
        back.expect(isAnswered = true, isOver = false)
        assertThat(back.nextLookAtMs).isNull()
        call.here = mapOf(BOB to muted.copy(isMember = false))
        call.look(70_000).expect(isAnswered = true, isOver = false)
        call.look(78_000).expect(isAnswered = true, isOver = true)
    }

    /** An agent whose name says nothing of whose it is: not mine by a list that was read, and nobody knows by one that wasn't. */
    @Test
    fun aListThatWasNotReadIsNoEmptyList() {
        val chat = SpiralAssistantChat(joined = listOf(ME, MINE, SOME_AGENT), hinted = emptyList())
        val lists = listOf(SpiralOwnAgents.NotRead to true, SpiralOwnAgents.Kept(emptyList()) to true, SpiralOwnAgents.Read(emptyList()) to false)
        for ((ownAgents, isAnsweredByMine) in lists) {
            val call = Call(chat)
            call.ownAgents = ownAgents
            call.here = mapOf(MINE to AGENT_SEAT)
            assertWithMessage("$ownAgents").that(call.look(0).party.isAnswered).isEqualTo(isAnsweredByMine)
        }
        // Mine by the list alone: its page is there once that was read
        val call = Call(SpiralAssistantChat(joined = listOf(ME, SOME_AGENT), hinted = emptyList()))
        assertThat(call.look(0).party.areOwn).isFalse()
        call.ownAgents = SpiralOwnAgents.Read(listOf(SOME_AGENT))
        assertThat(call.look(1).party.areOwn).isTrue()
    }

    @Test
    fun mineWithAnotherNameIsMineFromTheFirstFrameWhenThisPhoneKnowsMyAgents() {
        val alone = SpiralAssistantChat(joined = listOf(ME, MY_SECOND), hinted = emptyList())
        assertThat(Call(alone).translation.party.areOwn).isFalse()
        assertThat(Call(alone, known = SpiralOwnAgents.Kept(listOf(MY_SECOND))).translation.party.areOwn).isTrue()
        // Beside Bob's it is only a helper: one agent to name the call by, and to log
        val withBobs = SpiralAssistantChat(joined = listOf(ME, MY_SECOND, BOBS), hinted = emptyList())
        assertThat(Call(withBobs).translation.party.agents).containsExactly(MY_SECOND, BOBS)
        val known = Call(withBobs, known = SpiralOwnAgents.Kept(listOf(MY_SECOND))).translation.party
        assertThat(known.agents).containsExactly(BOBS)
        assertThat(known.areOwn).isFalse()
    }

    /** Made on another device since the list was kept: nobody's until the list is read, and mine then, though it has answered. */
    @Test
    fun mineThatAKeptListDoesntHaveYetIsMineOnceTheListIsRead() {
        val call = Call(SpiralAssistantChat(joined = listOf(ME, SOME_AGENT), hinted = emptyList()), known = SpiralOwnAgents.Kept(listOf(MINE)))
        call.here = mapOf(SOME_AGENT to AGENT_SEAT)
        val answered = call.look(0)
        answered.expect(isAnswered = true, isOver = false)
        assertThat(answered.party.areOwn).isFalse()
        call.ownAgents = SpiralOwnAgents.Read(listOf(MINE, SOME_AGENT))
        assertThat(call.look(1_000).party.areOwn).isTrue()
    }

    @Test
    fun anAssistantWaitsUntilSomebodyAnswered() {
        val call = Call(chat = null)
        call.here = mapOf(MINE to AGENT_SEAT)
        assertThat(call.look(0).assistants.agents.single().shown.presence).isEqualTo(AgentShown.Presence.Waiting)
        call.here = mapOf(MINE to AGENT_SEAT, BOB to Seat())
        assertThat(call.look(1_000).assistants.agents.single().shown.presence).isEqualTo(AgentShown.Presence.Present)
        // It is there for whoever comes back, too
        call.link = SpiralCallLink.Reconnecting
        assertThat(call.look(2_000).assistants.agents.single().shown.presence).isEqualTo(AgentShown.Presence.Present)
    }

    private fun SpiralCallLook.expect(isAnswered: Boolean, isOver: Boolean) =
        assertThat(party.isAnswered to party.isOver).isEqualTo(isAnswered to isOver)

    /** Somebody on the media server. */
    private data class Seat(
        val isAgent: Boolean = false,
        val isMember: Boolean = true,
        val isAuthorized: Boolean = true,
        val isMuted: Boolean = isAgent,
    )

    private class Call(var chat: SpiralAssistantChat?, private val isJoined: Boolean = false, known: SpiralOwnAgents = SpiralOwnAgents.NotRead) {
        val translation = RustSpiralCallTranslation(SpiralTranslatedCall(UserId(ME), "$ME:PHONE", isEncrypted = true, chat = chat, ownAgents = known))
        var here: Map<String, Seat> = emptyMap()

        /** Members of the call wherever they are; whoever is [here] with a membership is one too. */
        var members: Set<String> = emptySet()
        var link = SpiralCallLink.Up
        var ownAgents: SpiralOwnAgents = known

        fun look(at: Long): SpiralCallLook = translation.look(
            SpiralCallFacts(
                link = link,
                memberships = (setOf(ME) + members + here.filterValues { it.isMember }.keys)
                    .map { SpiralRtcMembership(UserId(it), DeviceId("D"), "$it:D", null) },
                participants = here.map { (user, seat) ->
                    SpiralCallMediaParticipant("$user:D", isAgent = seat.isAgent, agentState = DOCUMENT.takeIf { seat.isAgent }, isSpeaking = false)
                },
                audioTracks = emptyList(),
                language = "uk",
                isLanguageChosen = false,
                appLanguage = "uk-UA",
                ownAgents = ownAgents,
                isJoined = isJoined,
                chat = chat,
                connections = here.map { (user, seat) ->
                    SpiralCallConnection("$user:D", isAgent = seat.isAgent, hasLiveMedia = !seat.isMuted, isAuthorized = seat.isAuthorized)
                },
            ),
            at,
        )
    }

    private companion object {
        const val ME = "@me:h.test"
        const val BOB = "@bob:h.test"
        const val MINE = "@assistant-me:h.test"
        const val BOBS = "@assistant-bob:h.test"
        const val MY_SECOND = "@assistant-me-2:h.test"
        const val SOME_AGENT = "@agent-nova:h.test"
        val AGENT_SEAT = Seat(isAgent = true)
        const val DOCUMENT = """{"v":6,"agent":true,"lifecycle":"live","leaving_reason":null,"call":"live","functions":[]}"""
    }
}
