/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.AGENT_STATE_ATTRIBUTE
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.features.spiralcall.core.CallScope
import io.element.android.features.spiralcall.core.CallState
import io.element.android.features.spiralcall.core.FreshCall
import io.element.android.features.spiralcall.core.HoldCause
import io.element.android.features.spiralcall.core.TrackKind
import io.element.android.features.spiralcall.core.TrackSource
import io.element.android.features.spiralcall.core.TransportParticipant
import io.element.android.features.spiralcall.core.TransportTrack
import io.element.android.features.spiralcall.impl.agentcenter.CallAssistants
import io.element.android.features.spiralcall.impl.agentcenter.FakeAgentCenter
import io.element.android.features.spiralcall.impl.agentcenter.FakeNeighbourLanguages
import io.element.android.features.spiralcall.impl.agentcenter.FakePickedAssistant
import io.element.android.features.spiralcall.impl.agentcenter.PocketPair
import io.element.android.features.spiralcall.impl.agentcenter.aReadSnapshot
import io.element.android.features.spiralcall.impl.agentcenter.anAgentSession
import io.element.android.features.spiralcall.impl.audio.AudioRoutes
import io.element.android.features.spiralcall.impl.language.CallLanguage
import io.element.android.features.spiralcall.impl.language.NeighbourLanguage
import io.element.android.features.spiralcall.impl.language.aCallLanguage
import io.element.android.features.spiralcall.impl.transport.LinkState
import io.element.android.features.spiralcall.impl.transport.TransportEvent
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallConnection
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallMediaParticipant
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcUpdate
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallAgents
import io.element.android.libraries.matrix.test.spiral.calls.FakeSpiralCallTranslation
import io.element.android.libraries.matrix.test.spiral.calls.aCallAgent
import io.element.android.libraries.matrix.test.spiral.calls.aCallAssistants
import io.element.android.libraries.matrix.test.spiral.calls.aCallLook
import io.element.android.libraries.matrix.test.spiral.calls.aCallTranslationState
import io.element.android.libraries.matrix.test.spiral.calls.aTranslationOption
import io.element.android.libraries.matrix.test.spiral.calls.anAgentShown
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * A call and its translation (A2a): what the session tells Rust, when it looks, and what it does with the answer. Which answer is right is
 * Rust's, run on a device by `libraries/matrix/impl` (`SpiralCallListeningVectorsTest`, `SpiralCallTranslationOnDeviceTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallTranslationSessionTest {
    @Test
    fun `Rust is told the call as it is, with the monotonic clock`() = runTest {
        val call = connected()
        val look = call.translation.looks.last()

        assertThat(look.nowMs).isEqualTo(currentTime)
        assertThat(look.facts).isEqualTo(
            SpiralCallFacts(
                link = SpiralCallLink.Up,
                memberships = listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP.copy(language = "de"), AGENT_MEMBERSHIP),
                participants = listOf(
                    SpiralCallMediaParticipant(PEER_IDENTITY, isAgent = false, agentState = null, isSpeaking = true),
                    SpiralCallMediaParticipant(AGENT_IDENTITY, isAgent = true, agentState = DOCUMENT, isSpeaking = false),
                ),
                audioTracks = listOf(
                    SpiralCallAudioTrack(
                        PEER_IDENTITY,
                        "TR_M",
                        "microphone",
                        isScreenShareAudio = false,
                        isSubscribed = true,
                        isMuted = false,
                        isEncrypted = true
                    ),
                    SpiralCallAudioTrack(PEER_IDENTITY, "TR_S", "tab", isScreenShareAudio = true, isSubscribed = false, isMuted = false, isEncrypted = true),
                    SpiralCallAudioTrack(AGENT_IDENTITY, "TR_L", LANE, isScreenShareAudio = false, isSubscribed = false, isMuted = true, isEncrypted = true),
                ),
                language = "uk",
                isLanguageChosen = false,
                appLanguage = "uk-UA",
                ownAgents = SpiralOwnAgents.NotRead,
                connections = listOf(
                    SpiralCallConnection(PEER_IDENTITY, isAgent = false, hasLiveMedia = true, isAuthorized = true),
                    SpiralCallConnection(AGENT_IDENTITY, isAgent = true, hasLiveMedia = true, isAuthorized = true),
                ),
            )
        )
    }

    @Test
    fun `a call nobody chose a language in plays its microphones and never a lane, from the start to the end`() = runTest {
        val call = connected()
        // Every step below makes the walk again: another lane comes, the link goes and returns, the call is held and resumed
        call.transport.tracks += TransportTrack(AGENT_IDENTITY, OTHER_LANE, trackId = "TR_O", isEncrypted = true)
        call.changed()
        call.reconnecting()
        call.reconnected()
        call.session.hold(HoldCause.OTHER_CALL)
        call.session.unhold(HoldCause.OTHER_CALL)
        call.languages.emit(aCallLanguage("en"))
        advanceTimeBy(60_000)
        call.session.hangUp()
        advanceTimeBy(5_000)

        assertThat(call.translation.choices).isEmpty()
        val played = call.transport.plans.map { plan -> plan.playedAudioTracks.map { it.trackId }.toSet() }.toSet()
        assertThat(played - setOf(emptySet())).containsExactly(setOf("TR_M", "TR_S"))
        for (plan in call.transport.plans) {
            assertThat(plan.isTrackExcluded(AGENT_IDENTITY, LANE, TrackKind.AUDIO, "TR_L")).isTrue()
            assertThat(plan.isTrackExcluded(AGENT_IDENTITY, OTHER_LANE, TrackKind.AUDIO, "TR_O")).isTrue()
        }
    }

    @Test
    fun `my assistant that translates by the chat's tool is told in the capsule, somebody else's or one I started isn't`() = runTest {
        val call = connected()
        call.session.setCapsuleSeen(true)
        fun lookWith(agent: SpiralCallAgent) {
            call.translation.answer = { facts, _ -> aCallLook(facts, assistants = aCallAssistants(listOf(agent))) }
            call.changed()
        }
        val translating = anAgentShown(languages = listOf("pl"))
        lookWith(aCallAgent(AGENT_USER, isOwn = false, shown = translating, isTranslationFromTool = true))
        lookWith(aCallAgent(AGENT_USER, isOwn = true, shown = translating))
        lookWith(aCallAgent(AGENT_USER, isOwn = true, isTranslationFromTool = true))
        assertThat(call.session.state.value.capsule).isNull()
        lookWith(aCallAgent(AGENT_USER, isOwn = true, shown = translating, isTranslationFromTool = true))
        assertThat(call.session.state.value.capsule?.event).isEqualTo(SpiralCapsuleEvent.ToolSwitchedOn("pl"))
    }

    @Test
    fun `the tool's assistant that doesn't name its language yet translates into mine, and mine is found behind somebody else's`() = runTest {
        val call = connected()
        call.session.setCapsuleSeen(true)
        val unnamed = anAgentShown(languages = listOf("pl")).copy(languages = emptyList())
        val agents = listOf(
            aCallAgent("@assistant-bohdan:spiral.test", isOwn = false, shown = anAgentShown(languages = listOf("de")), isTranslationFromTool = true),
            aCallAgent(AGENT_USER, isOwn = true, shown = unnamed, isTranslationFromTool = true),
        )
        call.translation.answer = { facts, _ -> aCallLook(facts, state = aCallTranslationState(myLanguage = "cs"), assistants = aCallAssistants(agents)) }
        call.changed()
        assertThat(call.session.state.value.capsule?.event).isEqualTo(SpiralCapsuleEvent.ToolSwitchedOn("cs"))
    }

    // Review (A4a)
    @Test
    fun `the original picked on the call's screen keeps a chat's language read later from coming in`() = runTest {
        var language = Result.failure<String?>(IllegalStateException())
        val call = connected(listeningLanguage = { language })
        assertThat(call.assistants.refreshTranslationFacts()).isFalse()
        call.session.listenTo(null)
        runCurrent()
        language = Result.success("uk")
        call.assistants.refreshTranslationFacts()
        runCurrent()
        assertThat(call.translation.waitedFor).isEmpty()
    }

    @Test
    fun `a choice reaches Rust and is looked at at once`() = runTest {
        val call = connected()
        call.translation.answer =
            { facts, _ -> aCallLook(facts, state = aCallTranslationState(choice = call.translation.choices.last(), playingLanguage = "uk")) }

        call.session.listenTo("uk")
        runCurrent()

        assertThat(call.translation.choices).containsExactly("uk")
        assertThat(call.session.state.value.translation).isEqualTo(aCallTranslationState(choice = "uk", playingLanguage = "uk"))
        call.session.listenTo(null)
        runCurrent()
        assertThat(call.translation.choices).containsExactly("uk", null).inOrder()
    }

    @Test
    fun `only the audio Rust plays is in the plan, and a lane that arrives later joins it with the next look`() = runTest {
        val call = connected()
        assertThat(call.isPlayed("TR_M", "microphone", PEER_IDENTITY)).isTrue()
        assertThat(call.isPlayed("TR_L", LANE, AGENT_IDENTITY)).isFalse()

        call.translation.answer = { facts, _ -> facts.playing { it.name != OTHER_LANE } }
        call.transport.tracks += TransportTrack(AGENT_IDENTITY, OTHER_LANE, trackId = "TR_O", isEncrypted = true)
        call.changed()
        assertThat(call.isPlayed("TR_L", LANE, AGENT_IDENTITY)).isTrue()
        assertThat(call.isPlayed("TR_O", OTHER_LANE, AGENT_IDENTITY)).isFalse()
    }

    @Test
    fun `each track's gain reaches the transport with the look that says so, before any subscription settles, and a voice comes back the same way`() = runTest {
        val call = connected()
        call.translation.answer = { facts, _ -> aCallLook(facts, quiet = mapOf("TR_M" to QUIET)) }
        call.changed()
        assertThat(call.transport.gains.last()).containsExactly("TR_M", QUIET, "TR_S", 1f, "TR_L", 0f)

        // The lane went with its assistant
        call.transport.participants = call.transport.participants.filter { it.identity != AGENT_IDENTITY }
        call.transport.tracks = call.transport.tracks.filter { it.identity != AGENT_IDENTITY }
        call.translation.answer =
            { facts, _ -> aCallLook(facts, quiet = if (facts.participants.any { it.isAgent }) mapOf("TR_M" to QUIET) else emptyMap()) }
        call.changed()
        assertThat(call.transport.gains.last()).containsExactly("TR_M", 1f, "TR_S", 1f)
    }

    @Test
    fun `the call is looked at again when Rust says, and each look replaces the last one's time`() = runTest {
        val call = connected()
        val start = currentTime
        call.translation.answer = { facts, now -> aCallLook(facts, nextLookAtMs = if (now < start + 5_000) start + 5_000 else null) }
        call.changed()
        // Rust now waits for something later: the look at five seconds must not come any more
        advanceTimeBy(1_000)
        call.translation.answer = { facts, now -> aCallLook(facts, nextLookAtMs = if (now < start + 8_000) start + 8_000 else null) }
        call.changed()
        val looksBefore = call.translation.looks.size
        advanceTimeBy(5_000)
        assertThat(call.translation.looks).hasSize(looksBefore)

        advanceTimeBy(10_000)
        assertThat(call.translation.looks).hasSize(looksBefore + 1)
        assertThat(call.translation.looks.last().nowMs).isEqualTo(start + 8_000)
    }

    @Test
    fun `a time already past is looked at now, once, and not again until something changes`() = runTest {
        val call = connected()
        val looksBefore = call.translation.looks.size
        val start = currentTime
        call.translation.answer = { facts, now -> aCallLook(facts, nextLookAtMs = now - 10) }
        call.changed()
        assertThat(call.translation.looks.drop(looksBefore).map { it.nowMs }).containsExactly(start, start)
        advanceTimeBy(10_000)
        assertThat(call.translation.looks).hasSize(looksBefore + 2)

        // The next change is a look like any other, and so is what it asks for
        call.changed()
        assertThat(call.translation.looks).hasSize(looksBefore + 4)
    }

    @Test
    fun `an emptied roster never comes with a link that reads as up, though what LiveKit said of the link still waits in the inbox`() = runTest {
        val call = connected()
        call.session.listenTo("uk")
        runCurrent()
        val (participants, tracks) = call.transport.participants to call.transport.tracks

        // A full reconnect: LiveKit forgets everybody until it is back, and an event of somebody who went is read before the link's own
        call.transport.link = SpiralCallLink.Reconnecting
        call.transport.participants = emptyList()
        call.transport.tracks = emptyList()
        val looksBefore = call.translation.looks.size
        call.changed()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        call.reconnecting()
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        val down = call.translation.looks.drop(looksBefore).map { it.facts }
        assertThat(down.map { it.participants }.toSet()).containsExactly(emptyList<SpiralCallMediaParticipant>())
        assertThat(down.map { it.link }.toSet()).containsExactly(SpiralCallLink.Reconnecting)
        // Who is a member is MatrixRTC's to say, link or no link
        assertThat(down.last().memberships).hasSize(3)

        // And back: the link is up again with the first look that says so, before the phase of the call moves
        advanceTimeBy(10_000)
        call.transport.link = SpiralCallLink.Up
        call.transport.participants = participants
        call.transport.tracks = tracks
        call.changed()
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        assertThat(call.translation.looks.last().facts.link).isEqualTo(SpiralCallLink.Up)
        call.reconnected()
        assertThat(call.translation.choices).containsExactly("uk")
    }

    @Test
    fun `a link that went is looked at at once, with everybody still there`() = runTest {
        val call = connected()
        call.transport.link = SpiralCallLink.Reconnecting
        call.reconnecting()
        val facts = call.translation.looks.last().facts
        assertThat(facts.link).isEqualTo(SpiralCallLink.Reconnecting)
        assertThat(facts.participants).hasSize(2)
    }

    @Test
    fun `after a drop the link is as LiveKit has it, connecting, until the call is connected again`() = runTest {
        val call = connected()
        call.rtc.credentials = {
            delay(500)
            Result.success(FakeSpiralRtcSession.CREDENTIALS)
        }
        call.transport.send(TransportEvent.Lost("STATE_MISMATCH"))
        val looksBefore = call.translation.looks.size
        advanceTimeBy(1_000)
        val looks = call.translation.looks.drop(looksBefore).map { it.facts }
        assertThat(looks.first().link).isEqualTo(SpiralCallLink.Connecting)
        assertThat(looks.first().participants).isEmpty()
        assertThat(looks.last().link).isEqualTo(SpiralCallLink.Up)
        assertThat(looks.map { it.link }.toSet()).containsExactly(SpiralCallLink.Connecting, SpiralCallLink.Up).inOrder()
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    @Test
    fun `an ending call is looked at no more, whatever was waited for`() = runTest {
        val call = connected()
        val due = currentTime + 500
        call.translation.answer = { facts, _ -> aCallLook(facts, quiet = mapOf("TR_M" to QUIET), nextLookAtMs = due) }
        call.changed()
        val (looks, orders) = call.translation.looks.size to call.transport.gains.size

        call.session.hangUp()
        runCurrent()
        call.changed()
        call.session.listenTo("uk")
        advanceTimeBy(60_000)

        assertThat(call.translation.looks).hasSize(looks)
        assertThat(call.transport.gains).hasSize(orders)
        assertThat(call.translation.choices).isEmpty()
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `behind another call nothing plays while the choice stays, and the lanes are back with the call`() = runTest {
        val call = connected()
        call.translation.answer = { facts, _ -> facts.playing { true } }
        call.session.listenTo("uk")
        runCurrent()
        assertThat(call.transport.plans.last().authorizedIdentities).contains(AGENT_IDENTITY)

        call.session.hold(HoldCause.OTHER_CALL)
        advanceTimeBy(1_000)
        assertThat(call.transport.plans.last().authorizedIdentities).isEmpty()

        call.session.unhold(HoldCause.OTHER_CALL)
        advanceTimeBy(1_000)
        assertThat(call.transport.plans.last().authorizedIdentities).containsExactly(PEER_IDENTITY, AGENT_IDENTITY)
        assertThat(call.isPlayed("TR_L", LANE, AGENT_IDENTITY)).isTrue()
        assertThat(call.translation.choices).containsExactly("uk")
    }

    @Test
    fun `another audio route changes nothing of who is quiet`() = runTest {
        val call = connected()
        call.translation.answer = { facts, _ -> aCallLook(facts, quiet = mapOf("TR_M" to QUIET)) }
        call.changed()
        val orders = call.transport.gains.toList()
        call.audio.routes.value = AudioRoutes()
        advanceTimeBy(1_000)
        assertThat(call.transport.gains).containsExactlyElementsIn(orders).inOrder()
    }

    @Test
    fun `somebody whose membership ended isn't told of, though their media is still there`() = runTest {
        val call = connected()
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, AGENT_MEMBERSHIP)))
        advanceTimeBy(1_000)
        val facts = call.translation.looks.last().facts
        assertThat(facts.participants.map { it.identity }).containsExactly(AGENT_IDENTITY)
        assertThat(facts.audioTracks.map { it.identity }).containsExactly(AGENT_IDENTITY)
    }

    /** Which are mine isn't known before the Agent Center's list was read: Rust says no cover meanwhile, and REC all the same. */
    @Test
    fun `the first looks don't say that no agent is mine`() = runTest {
        val call = connected()
        assertThat(call.translation.looks.last().facts.ownAgents).isEqualTo(SpiralOwnAgents.NotRead)
        call.center.snapshot.value = aReadSnapshot().copy(ownAgentUserIds = emptyList())
        runCurrent()
        assertThat(call.translation.looks.last().facts.ownAgents).isEqualTo(SpiralOwnAgents.Read(emptyList()))
    }

    @Test
    fun `my agents as this phone knew them hold until the call has read their list`() = runTest {
        val known = SpiralOwnAgents.Kept(listOf("@assistant-me-2:spiral.md"))
        val call = connected(ownAgents = known)
        assertThat(call.translation.looks.map { it.facts.ownAgents }.toSet()).containsExactly(known)
        call.center.snapshot.value = aReadSnapshot().copy(ownAgentUserIds = listOf(AGENT_USER))
        runCurrent()
        assertThat(call.translation.looks.last().facts.ownAgents).isEqualTo(SpiralOwnAgents.Read(listOf(AGENT_USER)))
    }

    /** Who records and who is there is Rust's answer; LiveKit has emptied its roster, as in every drop. */
    @Test
    fun `REC and the assistant's row stay through a reconnect as long as Rust keeps it, and go at once when it doesn't`() = runTest {
        val call = connected().recorded()
        call.transport.link = SpiralCallLink.Reconnecting
        call.transport.participants = emptyList()
        call.transport.tracks = emptyList()
        call.reconnecting()
        assertThat(call.derived.isRecording).isTrue()
        assertThat(call.derived.participants.single { it.isAgent }.userId).isEqualTo(AGENT_USER)

        // Taken out of the call during it
        call.recorders = emptyList()
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        advanceTimeBy(1_000)
        assertThat(call.derived.isRecording).isFalse()
        assertThat(call.derived.participants.none { it.isAgent }).isTrue()
    }

    /** A tap shows on the button at once; REC is the recorder's word (Rust's `is_recording`), for the head and the bar alike. */
    @Test
    fun `REC follows what Rust says of the call, not what an assistant is shown to do`() = runTest {
        val call = connected()
        var isRecording = true
        val stopping = aCallAgent(AGENT_USER, isOwn = true, shown = anAgentShown(isRecording = false))
        call.translation.answer = { facts, _ -> aCallLook(facts, assistants = aCallAssistants(listOf(stopping), isRecording = isRecording)) }
        call.changed()
        assertThat(call.derived.isRecording).isTrue()
        isRecording = false
        call.changed()
        assertThat(call.derived.isRecording).isFalse()
    }

    @Test
    fun `through a dropped link the pill, where mine stands and what it does stay, and all of it goes when it is taken out`() = runTest {
        val call = connected()
        val session = anAgentSession(agentUserId = AGENT_USER, translationLanguage = "uk")
        call.center.snapshot.value = aReadSnapshot(listOf(session), candidates = emptyList())
        call.recorded(listOf(aCallAgent(AGENT_USER, isOwn = true, shown = anAgentShown(languages = listOf("uk"), isRecording = true))))
        val before = checkNotNull(call.session.state.value.assistants)
        assertThat(before.stage).isEqualTo(OwnAssistantStage.InCall(AGENT_USER))
        assertThat(before.pillAgent).isEqualTo(AGENT_USER)
        assertThat(AssistantJob.entries.filter(before::isOn)).containsExactly(AssistantJob.Translation, AssistantJob.Recording)

        call.transport.link = SpiralCallLink.Reconnecting
        call.transport.participants = emptyList()
        call.transport.tracks = emptyList()
        call.reconnecting()
        assertThat(call.state).isEqualTo(CallState.RECONNECTING)
        assertThat(call.session.state.value.assistants).isEqualTo(before)
        assertThat(call.derived.isRecording).isTrue()

        call.center.stage = { own, _ -> own.firstOrNull()?.let(OwnAssistantStage::InCall) ?: OwnAssistantStage.NotInCall("mine") }
        call.recorders = emptyList()
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        runCurrent()
        val after = checkNotNull(call.session.state.value.assistants)
        assertThat(after.stage).isEqualTo(OwnAssistantStage.NotInCall("mine"))
        assertThat(after.pillAgent).isNull()
        assertThat(after.isOn(AssistantJob.Recording)).isFalse()
        assertThat(call.derived.isRecording).isFalse()
    }

    @Test
    fun `REC stays through a lost connection and the new one, and goes when the recorder is back and has stopped`() = runTest {
        val call = connected().recorded()
        val participants = call.transport.participants
        call.rtc.credentials = {
            delay(500)
            Result.success(FakeSpiralRtcSession.CREDENTIALS)
        }
        call.transport.participants = emptyList()
        call.transport.tracks = emptyList()
        call.transport.send(TransportEvent.Lost("STATE_MISMATCH"))
        runCurrent()
        assertThat(call.translation.looks.last().facts.link).isEqualTo(SpiralCallLink.Connecting)
        assertThat(call.derived.isRecording).isTrue()
        advanceTimeBy(1_000)
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
        assertThat(call.derived.isRecording).isTrue()

        call.recorders = listOf(aCallAgent(AGENT_USER))
        call.transport.participants = participants
        call.changed()
        assertThat(call.derived.isRecording).isFalse()
        assertThat(call.derived.participants.any { it.isAgent }).isTrue()
    }

    @Test
    fun `an assistant whose membership ended leaves the call at once, its row and REC, while its media is still there`() = runTest {
        val call = connected().recorded()
        assertThat(call.derived.participants.map { it.userId }).containsExactly(OWN_USER, AGENT_USER, PEER_USER)
        assertThat(call.derived.isRecording).isTrue()

        // Kicked: LiveKit still has it, and still says it is an agent
        val recorders = call.recorders
        call.recorders = emptyList()
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP)))
        advanceTimeBy(1_000)
        assertThat(call.transport.participants.map { it.identity }).contains(AGENT_IDENTITY)
        assertThat(call.derived.participants.map { it.userId }).containsExactly(OWN_USER, PEER_USER)
        assertThat(call.derived.isRecording).isFalse()
        // Rust hears of it all the same: whom the call is with, and that it isn't over, may hang on who is still connected
        assertThat(call.translation.looks.last().facts.connections)
            .contains(SpiralCallConnection(AGENT_IDENTITY, isAgent = true, hasLiveMedia = true, isAuthorized = false))

        // A membership that only blinked brings it all back
        call.recorders = recorders
        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP, AGENT_MEMBERSHIP)))
        advanceTimeBy(1_000)
        assertThat(call.derived.participants.map { it.userId }).containsExactly(OWN_USER, AGENT_USER, PEER_USER)
        assertThat(call.derived.isRecording).isTrue()
    }

    @Test
    fun `a person whose membership ended has no tile though their camera still sends, and Rust hears that it does`() = runTest {
        val call = connected()
        call.transport.participants = call.transport.participants.map { if (it.isAgent) it else it.copy(isCameraEnabled = true) }
        call.transport.tracks = call.transport.tracks.map { if (it.kind == TrackKind.VIDEO) it.copy(isSubscribed = true) else it }
        call.changed()
        assertThat(call.derived.videoTiles.map { it.source?.trackId }).contains("TR_V")

        call.rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, AGENT_MEMBERSHIP)))
        advanceTimeBy(1_000)
        assertThat(call.derived.videoTiles.map { it.participant.userId }).containsExactly(OWN_USER)
        assertThat(call.derived.hasActiveVideo).isFalse()
        assertThat(call.translation.looks.last().facts.connections)
            .contains(SpiralCallConnection(PEER_IDENTITY, isAgent = false, hasLiveMedia = true, isAuthorized = false))
        assertThat(call.state).isEqualTo(CallState.CONNECTED)
    }

    @Test
    fun `a new language of the person's is looked at at once`() = runTest {
        val call = connected()
        call.languages.emit(aCallLanguage("en"))
        runCurrent()
        assertThat(call.translation.looks.last().facts.language).isEqualTo("en")
    }

    @Test
    fun `a pick moves the translation heard into the new language when somebody makes it, else back to the original`() = runTest {
        val call = connected()
        val options = listOf(aTranslationOption("uk"), aTranslationOption("pl"))
        call.translation.answer = { facts, _ ->
            aCallLook(facts, state = aCallTranslationState(choice = call.translation.choices.lastOrNull(), options = options))
        }
        // While the original plays, a pick changes nothing that is heard
        call.languages.emit(aCallLanguage("en", isChosen = true, picks = 1))
        runCurrent()
        assertThat(call.translation.choices).isEmpty()
        assertThat(call.translation.looks.last().facts.isLanguageChosen).isTrue()

        call.session.listenTo("uk")
        runCurrent()
        call.languages.emit(aCallLanguage("pl", isChosen = true, picks = 2))
        runCurrent()
        assertThat(call.translation.choices).containsExactly("uk", "pl").inOrder()
        // The catalog or the phone's language moving the code is no pick
        call.languages.emit(aCallLanguage("de", isChosen = false, picks = 2))
        runCurrent()
        assertThat(call.translation.choices).hasSize(2)
        call.languages.emit(aCallLanguage("fr", isChosen = true, picks = 3))
        runCurrent()
        assertThat(call.translation.choices).containsExactly("uk", "pl", null).inOrder()
        assertThat(call.rtc.languages.last()).isEqualTo("fr")
    }

    @Test
    fun `what the look tells is the capsule's while the screen is seen, and its button brings the next`() = runTest {
        val call = connected()
        val available = SpiralCapsuleEvent.Available("uk", AGENT_USER, null)
        val stopped = SpiralCapsuleEvent.Stopped("pl", AGENT_USER, null, SpiralCapsuleEvent.Stopped.Reason.Ended)
        call.translation.answer = { facts, _ -> aCallLook(facts, events = listOf(available, stopped)) }
        call.changed()
        assertThat(call.session.state.value.capsule).isNull()

        call.session.setCapsuleSeen(true)
        runCurrent()
        val shown = checkNotNull(call.session.state.value.capsule)
        assertThat(shown.event).isEqualTo(available)
        call.translation.answer = { facts, _ -> aCallLook(facts) }
        call.session.capsuleDone(shown.id)
        runCurrent()
        assertThat(call.session.state.value.capsule?.event).isEqualTo(stopped)
        advanceTimeBy(5_001)
        assertThat(call.session.state.value.capsule).isNull()
    }

    @Test
    fun `an ending call tells nothing more`() = runTest {
        val call = connected()
        call.translation.answer = { facts, _ -> aCallLook(facts, events = listOf(SpiralCapsuleEvent.Available("uk", AGENT_USER, null))) }
        call.session.setCapsuleSeen(true)
        runCurrent()
        assertThat(call.session.state.value.capsule).isNotNull()
        call.session.hangUp()
        runCurrent()
        // From the hang-up on, not only once the call is taken down
        assertThat(call.state).isNotEqualTo(CallState.ENDED)
        assertThat(call.session.state.value.capsule).isNull()
        advanceTimeBy(60_000)
        assertThat(call.session.state.value.capsule).isNull()
    }

    @Test
    fun `the menu's languages are seen at once`() = runTest {
        val call = connected()
        val looks = call.translation.looks.size
        call.session.markLanguagesSeen()
        runCurrent()
        assertThat(call.translation.seenCount).isEqualTo(1)
        assertThat(call.translation.looks).hasSize(looks + 1)
    }

    @Test
    fun `the call's assistants are told who is in it, and the next look what they say of mine`() = runTest {
        val call = connected()
        val mine = aCallAssistants(listOf(aCallAgent(AGENT_USER, isOwn = true)))
        call.translation.answer = { facts, _ -> aCallLook(facts, assistants = mine) }
        call.changed()
        assertThat(call.center.asked).containsExactly("reload", "settle ", "settle $AGENT_USER", "reload").inOrder()

        call.center.block = { AgentTranslationBlock.Talking }
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession(agentUserId = AGENT_USER, translationLanguage = "uk")), candidates = emptyList())
        runCurrent()
        val facts = call.translation.looks.last().facts
        assertThat(facts.ownAgents).isEqualTo(SpiralOwnAgents.Read(listOf(AGENT_USER)))
        assertThat(facts.ownAssistants.isTranslationOn).isTrue()
        assertThat(facts.ownAssistants.block).isEqualTo(AgentTranslationBlock.Talking)
        val shown = checkNotNull(call.session.state.value.assistants)
        assertThat(shown.stage).isEqualTo(OwnAssistantStage.InCall(AGENT_USER))
        assertThat(shown.ownSession?.agentUserId).isEqualTo(AGENT_USER)
        // Told, they ask for no look of their own
        val looks = call.translation.looks.size
        advanceTimeBy(60_000)
        assertThat(call.translation.looks).hasSize(looks)
    }

    @Test
    fun `in the call with my assistant a language picked as mine moves the interpreter, whose start moves the sound`() = runTest {
        val neighbours = FakeNeighbourLanguages("fr")
        val party = SpiralCallParty(agents = listOf(AGENT_USER), areOwn = true)
        val call = Call(this, neighbours, party).apply {
            // Before anything ran: the screen's first frame has it
            assertThat(session.state.value.party).isEqualTo(party)
            session.start()
            advanceTimeBy(1_000)
        }
        val state = aCallTranslationState(isAlone = true)
        val mine = aCallAssistants(listOf(aCallAgent(AGENT_USER, isOwn = true)))
        call.translation.answer = { facts, _ -> aCallLook(facts, state = state, assistants = mine, party = party) }
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession(agentUserId = AGENT_USER)), candidates = emptyList())
        call.changed()
        assertThat(call.session.state.value.party).isEqualTo(party)
        call.session.assistantControls?.set(AssistantJob.Translation, isOn = true, AGENT_USER)
        runCurrent()
        assertThat(call.center.writes.takeLast(2)).containsExactly("pair session [uk, fr]", "translate [uk, fr]").inOrder()
        // Asked for, not accepted yet: a talk at the ear goes on there
        assertThat(call.log.count("speaker-for-interpreter")).isEqualTo(0)
        call.endLast(isDone = true)
        assertThat(call.log.count("speaker-for-interpreter")).isEqualTo(1)

        val running = aCallAssistants(listOf(aCallAgent(AGENT_USER, isOwn = true, shown = anAgentShown(languages = listOf("uk", "fr")))))
        call.translation.answer = { facts, _ -> aCallLook(facts, state = state, assistants = running, party = party) }
        call.changed()
        // The other's language, picked as mine: they change places
        call.languages.emit(aCallLanguage("fr", isChosen = true, picks = 1))
        runCurrent()
        assertThat(call.center.writes.takeLast(2)).containsExactly("pair session [fr, uk]", "translate [fr, uk]").inOrder()
        assertThat(neighbours.kept).isEqualTo("uk")
        assertThat(call.session.state.value.assistants?.pocket).isEqualTo(PocketPair("fr", "uk"))
        assertThat(call.log.count("speaker-for-interpreter")).isEqualTo(1)
    }

    @Test
    fun `a removal asked for right before hanging up goes out first, and the Agent Center stops with the call`() = runTest {
        val call = connected()
        call.session.assistantControls?.remove("session")
        call.session.hangUp()
        advanceTimeBy(5_000)
        assertThat(call.center.asked.takeLast(2)).containsExactly("remove session", "stop").inOrder()
    }

    @Test
    fun `the Agent Center stops before anything else of the call does`() = runTest {
        val call = connected()
        val before = call.log.entries.size
        var stoppedAfter: List<String>? = null
        call.center.onStop = { stoppedAfter = call.log.entries.drop(before) }
        call.session.hangUp()
        advanceTimeBy(5_000)
        assertThat(stoppedAfter).isEmpty()
        assertThat(call.log.entries.size).isGreaterThan(before)
    }

    @Test
    fun `an Agent Center that can't start leaves the call without assistants, and its screen knows`() = runTest {
        val call = Call(this) { error("no Agent Center") }
        call.session.start()
        advanceTimeBy(1_000)
        assertThat(call.session.state.value.isWithoutAssistants).isTrue()
        assertThat(call.session.assistantControls).isNull()
        call.session.hangUp()
        advanceTimeBy(5_000)
        assertThat(call.state).isEqualTo(CallState.ENDED)
    }

    @Test
    fun `my running translation moves with a language I pick, never with one the catalog moved`() = runTest {
        val call = connected()
        val shown = anAgentShown(languages = listOf("uk"))
        call.translation.answer = { facts, _ -> aCallLook(facts, assistants = aCallAssistants(listOf(aCallAgent(AGENT_USER, isOwn = true, shown = shown)))) }
        call.center.snapshot.value = aReadSnapshot(listOf(anAgentSession(agentUserId = AGENT_USER, translationLanguage = "uk")), candidates = emptyList())
        call.changed()
        call.languages.emit(aCallLanguage("de", isChosen = false, picks = 0))
        runCurrent()
        assertThat(call.center.writes).isEmpty()
        // Rust hears of it all the same, for one still being added
        assertThat(call.center.asked.last()).isEqualTo("speaks de")
        call.languages.emit(aCallLanguage("pl", isChosen = true, picks = 1))
        runCurrent()
        assertThat(call.center.writes).containsExactly("translate pl")
        // «Continue» in another language makes it mine first
        call.session.assistantControls?.continueTranslation("fr")
        runCurrent()
        assertThat(call.spoken).containsExactly("fr")
        assertThat(call.translation.waitedFor).contains("fr")
        // Its row goes with the move, not before
        assertThat(call.translation.dropped).doesNotContain("fr")
        call.languages.emit(aCallLanguage("fr", isChosen = true, picks = 2))
        runCurrent()
        assertThat(call.center.writes).containsExactly("translate pl", "translate fr").inOrder()
        assertThat(call.translation.dropped).contains("fr")
    }

    @Test
    fun `an Undo that came to nothing is told again where it was tapped, while the tool still has mine translate`() = runTest {
        val call = connected()
        call.session.setCapsuleSeen(true)
        var agent = aCallAgent(AGENT_USER, isOwn = true, shown = anAgentShown(languages = listOf("pl")), isTranslationFromTool = true)
        call.translation.answer = { facts, _ -> aCallLook(facts, assistants = aCallAssistants(listOf(agent))) }
        call.changed()
        fun undone(): SpiralCapsuleEvent? {
            call.session.capsuleDone(checkNotNull(call.session.state.value.capsule).id)
            call.session.assistantControls?.undoChatTool()
            runCurrent()
            assertThat(call.session.state.value.capsule).isNull()
            call.assistants.onUndoFailed()
            runCurrent()
            return call.session.state.value.capsule?.event
        }
        assertThat(undone()).isEqualTo(SpiralCapsuleEvent.ToolSwitchedOn("pl"))
        agent = agent.copy(isTranslationFromTool = false)
        call.changed()
        // Off by now, or on by the person's own word: there is nothing to undo
        assertThat(undone()).isNull()
    }

    @Test
    fun `seen again, the assistants look at what came due meanwhile`() = runTest {
        val call = connected()
        call.session.setSeen(false)
        call.session.setSeen(true)
        runCurrent()
        assertThat(call.center.asked).contains("look")
    }

    // region Harness

    /** A group call with the peer, who speaks, and an assistant with a lane of theirs in it. */
    private fun TestScope.connected(
        ownAgents: SpiralOwnAgents = SpiralOwnAgents.NotRead,
        listeningLanguage: () -> Result<String?> = { Result.success(null) },
    ): Call =
        Call(this, ownAgents = ownAgents, listeningLanguage = listeningLanguage).apply {
            session.start()
            advanceTimeBy(1_000)
            rtc.send(SpiralRtcUpdate.MembershipsChanged(listOf(OWN_MEMBERSHIP, PEER_MEMBERSHIP.copy(language = "de"), AGENT_MEMBERSHIP)))
            transport.participants = listOf(
                TransportParticipant(PEER_IDENTITY, isSpeaking = true),
                TransportParticipant(AGENT_IDENTITY, isAgent = true, attributes = mapOf(AGENT_STATE_ATTRIBUTE to DOCUMENT)),
            )
            transport.tracks = listOf(
                TransportTrack(PEER_IDENTITY, "microphone", isSubscribed = true, trackId = "TR_M", source = TrackSource.MICROPHONE, isEncrypted = true),
                TransportTrack(PEER_IDENTITY, "tab", trackId = "TR_S", source = TrackSource.SCREEN_SHARE_AUDIO, isEncrypted = true),
                TransportTrack(PEER_IDENTITY, "camera", kind = TrackKind.VIDEO, trackId = "TR_V", source = TrackSource.CAMERA, isEncrypted = true),
                TransportTrack(AGENT_IDENTITY, LANE, trackId = "TR_L", isMuted = true, isEncrypted = true),
            )
            changed()
            assertThat(state).isEqualTo(CallState.CONNECTED)
        }

    private class Call(
        private val test: TestScope,
        neighbours: NeighbourLanguage? = null,
        party: SpiralCallParty = SpiralCallParty(),
        ownAgents: SpiralOwnAgents = SpiralOwnAgents.NotRead,
        listeningLanguage: () -> Result<String?> = { Result.success(null) },
        createCenter: ((FakeAgentCenter) -> FakeAgentCenter) = { it },
    ) {
        private val dispatcher = StandardTestDispatcher(test.testScheduler)
        val log = CallLog()
        val rtc = FakeSpiralRtcSession(log)
        val transport = FakeCallTransport(log)
        val audio = FakeCallAudio(log)
        val translation = FakeSpiralCallTranslation().also { it.party = party }
        val languages = MutableSharedFlow<CallLanguage>()
        val center = FakeAgentCenter()
        val spoken = mutableListOf<String>()
        lateinit var assistants: CallAssistants
        val session = CallSession(
            id = "call",
            config = CallConfig(CallScope.GROUP, CallMedia.AUDIO, isRoomEncrypted = false, hasRoomCall = true, freshCall = FreshCall.RING),
            rtc = rtc,
            transportFactory = { _, _, _ -> transport },
            declines = { MutableSharedFlow<UserId>() },
            audio = audio,
            dispatcher = dispatcher,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            elapsedRealtime = { test.testScheduler.currentTime },
            isMediaUnencrypted = { _, _ -> false },
            startRings = { isAnswer, _ -> !isAnswer },
            translation = translation,
            appLanguage = { "uk-UA" },
            language = aCallLanguage("uk"),
            languages = languages,
            speak = { spoken += it },
            ownAgents = ownAgents,
            createAssistants = { host, scope ->
                CallAssistants(
                    createCenter = { createCenter(center) },
                    rules = FakeSpiralCallAgents(),
                    startFailure = { _, _, _ -> null },
                    picks = FakePickedAssistant(),
                    listeningLanguage = { listeningLanguage() },
                    host = host,
                    scope = scope,
                    neighbour = neighbours,
                ).also { assistants = it }
            },
        )

        val state get() = session.state.value.state

        /** What the Agent Center was asked last ends. */
        fun endLast(isDone: Boolean) {
            val (ask, action) = center.asks.last()
            assistants.onEnded(ask, action, isDone)
            test.runCurrent()
        }
        val derived get() = checkNotNull(session.state.value.derived)

        /** Who Rust says is in the call and what of it they do, whatever LiveKit has. */
        var recorders: List<SpiralCallAgent> = emptyList()

        fun recorded(by: List<SpiralCallAgent> = listOf(aCallAgent(AGENT_USER, shown = anAgentShown(isRecording = true)))): Call = apply {
            recorders = by
            translation.answer = { facts, _ -> aCallLook(facts, assistants = aCallAssistants(recorders)) }
            changed()
        }

        fun changed() {
            transport.send(TransportEvent.Changed)
            test.runCurrent()
        }

        fun reconnecting() {
            transport.send(TransportEvent.Connection(LinkState.RECONNECTING))
            test.runCurrent()
        }

        fun reconnected() {
            transport.send(TransportEvent.Connection(LinkState.CONNECTED))
            test.runCurrent()
        }

        fun isPlayed(sid: String, name: String, identity: String) = !transport.plans.last().isTrackExcluded(identity, name, TrackKind.AUDIO, sid)
    }

    private companion object {
        const val QUIET = 0.15f
        const val AGENT_IDENTITY = "@assistant-b:spiral.test:AGENT"
        const val LANE = "lt:uk:$PEER_USER"
        const val OTHER_LANE = "lt:pl:$PEER_USER"

        /** Whatever it says: the session passes it on unread. */
        const val DOCUMENT = """{"v":6,"agent":true,"lifecycle":"live"}"""
        const val AGENT_USER = "@assistant-b:spiral.test"
        val AGENT_MEMBERSHIP = membership(AGENT_USER, "AGENT")

        fun SpiralCallFacts.playing(isPlayed: (SpiralCallAudioTrack) -> Boolean): SpiralCallLook =
            aCallLook(this).copy(playedTracks = audioTracks.filter(isPlayed).toSet())
    }

    // endregion
}
