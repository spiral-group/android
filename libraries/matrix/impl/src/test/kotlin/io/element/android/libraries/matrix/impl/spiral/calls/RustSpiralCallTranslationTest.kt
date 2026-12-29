/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallConnection
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallMediaParticipant
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership
import org.junit.Test
import org.matrix.rustcomponents.sdk.SpiralAgentEvent
import org.matrix.rustcomponents.sdk.SpiralAgentLifecycle
import org.matrix.rustcomponents.sdk.SpiralAgentLive
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralAgentPresence
import org.matrix.rustcomponents.sdk.SpiralAgentShown
import org.matrix.rustcomponents.sdk.SpiralAgentState
import org.matrix.rustcomponents.sdk.SpiralAgentTranslation
import org.matrix.rustcomponents.sdk.SpiralCallAgentDocument
import org.matrix.rustcomponents.sdk.SpiralCallAudioVerdict
import org.matrix.rustcomponents.sdk.SpiralCallListening
import org.matrix.rustcomponents.sdk.SpiralCallListeningInputs
import org.matrix.rustcomponents.sdk.SpiralCallListeningMemory
import org.matrix.rustcomponents.sdk.SpiralCallPartyFold
import org.matrix.rustcomponents.sdk.SpiralCallPartyInputs
import org.matrix.rustcomponents.sdk.SpiralCallPartyMemory
import org.matrix.rustcomponents.sdk.SpiralCallRosterFold
import org.matrix.rustcomponents.sdk.SpiralCallRosterInputs
import org.matrix.rustcomponents.sdk.SpiralCallRosterMemory
import org.matrix.rustcomponents.sdk.SpiralCallTrackGain
import org.matrix.rustcomponents.sdk.SpiralListeningFollow
import org.matrix.rustcomponents.sdk.SpiralListeningFollowMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingCover
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverFold
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverInputs
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverPhase
import org.matrix.rustcomponents.sdk.SpiralRecordingRefusal
import org.matrix.rustcomponents.sdk.SpiralTranslationBlock
import org.matrix.rustcomponents.sdk.SpiralTranslationInputs
import org.matrix.rustcomponents.sdk.SpiralTranslationLane
import org.matrix.rustcomponents.sdk.SpiralTranslationOption
import org.matrix.rustcomponents.sdk.SpiralTranslationState
import org.matrix.rustcomponents.sdk.SpiralTranslationStop
import org.matrix.rustcomponents.sdk.SpiralTranslationStopKind
import org.matrix.rustcomponents.sdk.SpiralTranslationStops
import org.matrix.rustcomponents.sdk.SpiralAssistantChat as RustAssistantChat
import org.matrix.rustcomponents.sdk.SpiralCallConnection as RustCallConnection
import org.matrix.rustcomponents.sdk.SpiralCallLink as RustCallLink
import org.matrix.rustcomponents.sdk.SpiralCallRoster as RustCallRoster
import org.matrix.rustcomponents.sdk.SpiralCapsuleEvent as RustCapsuleEvent
import org.matrix.rustcomponents.sdk.SpiralOwnAgents as RustOwnAgents
import org.matrix.rustcomponents.sdk.SpiralTranslateMenuItem as RustMenuItem

/**
 * How the call's facts and Rust's memories go round between the SDK's functions; what the functions answer is the SDK's, and the whole of it
 * with the real ones is `SpiralCallTranslationOnDeviceTest`.
 */
class RustSpiralCallTranslationTest {
    private val follows = mutableListOf<Follow>()
    private val rosters = mutableListOf<Triple<SpiralCallRosterMemory, SpiralCallRosterInputs, ULong>>()

    /** Who is in the call after the look: by default everybody LiveKit has, with one agent's document. */
    private var present: (SpiralCallRosterMemory, SpiralCallRosterInputs) -> SpiralCallRosterFold = { memory, inputs ->
        SpiralCallRosterFold(memory, roster(link = inputs.link), null, isKeepingTheMissing = false, keepsTheMissingUntilMs = null)
    }
    private data class PartyAsk(
        val memory: SpiralCallPartyMemory,
        val inputs: SpiralCallPartyInputs,
        val roster: RustCallRoster,
        val nowMs: ULong,
    )

    private val parties = mutableListOf<PartyAsk>()
    private var party: (SpiralCallPartyMemory) -> SpiralCallPartyFold = { partyFold(it) }
    private val answeredAsks = mutableListOf<Boolean>()
    private val stateInputs = mutableListOf<SpiralTranslationInputs>()
    private val stateRosters = mutableListOf<RustCallRoster>()
    private val listenRosters = mutableListOf<RustCallRoster>()
    private val stopRosters = mutableListOf<RustCallRoster>()
    private val listens = mutableListOf<Pair<SpiralCallListeningInputs, SpiralCallListeningMemory>>()
    private val verdicts = mutableListOf<List<Any?>>()

    /** What the follow and the listening answer. */
    private var followed: (SpiralListeningFollowMemory) -> SpiralListeningFollow = { SpiralListeningFollow(it, null) }
    private var heard: SpiralCallListening = listening()

    private data class Follow(val memory: SpiralListeningFollowMemory, val previous: String?, val next: String?, val intended: List<String>, val nowMs: ULong)

    /** What the stops and the capsule answer, and what the capsule was asked with. */
    private var newStops: List<SpiralTranslationStop> = emptyList()
    private var capsule: List<RustCapsuleEvent> = emptyList()
    private val capsuleAsks = mutableListOf<CapsuleAsk>()
    private var options: List<SpiralTranslationOption> = emptyList()

    private data class CapsuleAsk(
        val previous: String?,
        val next: String?,
        val stops: List<SpiralTranslationStop>,
        val heard: String?,
        val ownAgents: List<String>,
    )

    /** The picks as Rust was asked: the language, the options picked from and the clock. */
    private val picks = mutableListOf<Triple<String?, List<String>, ULong>>()

    private data class CoverAsk(
        val memory: SpiralRecordingCoverMemory,
        val roster: RustCallRoster,
        val inputs: SpiralRecordingCoverInputs,
        val nowMs: ULong,
    )

    private val covers = mutableListOf<CoverAsk>()
    private var recorded: (SpiralRecordingCoverMemory) -> SpiralRecordingCoverFold = { SpiralRecordingCoverFold(it, null, isRecording = false, null) }

    private val call = translation(ownUserId = ME)

    private fun translation(ownUserId: String) = RustSpiralCallTranslation(
        SpiralTranslatedCall(UserId(ownUserId), "$ownUserId:PHONE", isEncrypted = true, chat = CHAT),
        CallTranslationCores(
            roster = { memory, inputs, now ->
                rosters += Triple(memory, inputs, now)
                present(memory, inputs)
            },
            party = { memory, inputs, roster, now ->
                parties += PartyAsk(memory, inputs, roster, now)
                party(memory)
            },
            state = { roster, inputs ->
                stateRosters += roster
                stateInputs += inputs
                state(roster, inputs)
            },
            follow = { memory, previous, next, intended, now ->
                follows += Follow(memory, previous?.choice, next.choice, intended, now)
                followed(memory)
            },
            pick = { memory, choice, options, now ->
                picks += Triple(choice, options.map { it.language }, now)
                SpiralListeningFollow(memory.copy(choice = choice), null)
            },
            listening = { inputs, roster, memory, _ ->
                listens += inputs to memory
                listenRosters += roster
                heard
            },
            audioTrack = { name, isScreenShare, publisher, channel, own, isCallEncrypted, isTrackEncrypted ->
                verdicts += listOf(name, isScreenShare, publisher?.agentState, channel, own, isCallEncrypted, isTrackEncrypted)
                if (name == "microphone") SpiralCallAudioVerdict.PLAY else SpiralCallAudioVerdict.entries.first { it != SpiralCallAudioVerdict.PLAY }
            },
            stops = { memory, roster ->
                stopRosters += roster
                SpiralTranslationStops(memory.copy(serial = memory.serial + 1u), newStops)
            },
            capsuleEvents = { previous, next, stops, heardLanguage, ownAgents ->
                capsuleAsks += CapsuleAsk(previous.choice, next.choice, stops, heardLanguage, ownAgents)
                capsule
            },
            spokenLanguageEvent = { state, announced, isChosen ->
                RustCapsuleEvent.TranslatingYou("${state.myLanguage} $announced $isChosen", AGENT, null, isConfirmation = announced != null)
            },
            isStale = { event, state -> event is RustCapsuleEvent.TranslatingYou && event.language != state.myLanguage },
            agentLive = { roster, agent, isSpeaking, _ -> live(roster.documents.firstOrNull { it.userId == agent }?.state, isSpeaking) },
            agentShown = { roster, live, overrides, isAnswered, isFaltered, hasDeliveryFailure ->
                answeredAsks += isAnswered
                shownAsks += ShownAsk(roster, live.isSpeaking, overrides, isFaltered, hasDeliveryFailure)
                shown(overrides.languages ?: live.languages)
            },
            recordingCover = { memory, roster, inputs, now ->
                covers += CoverAsk(memory, roster, inputs, now)
                recorded(memory)
            },
            pillAgent = { roster, ownAgents, _ -> roster.agents.firstOrNull { it in ownAgents } },
            hasNothingToTranslate = { language, roster, _ -> language == "de" && roster.languages[BOB] == "de" },
            userOfIdentity = { it.removeSuffix(":A") },
        ),
    )

    @Test
    fun `the call goes to Rust whole, my language over the one I published`() {
        call.look(facts(), 5)
        val inputs = stateInputs.last()
        assertThat(inputs.ownUserId).isEqualTo(ME)
        assertThat(inputs.myLanguage).isEqualTo("uk")
        assertThat(inputs.canProduceMyLanguage).isTrue()
        val (_, asked, now) = rosters.single()
        assertThat(now).isEqualTo(5uL)
        assertThat(asked.ownUserId).isEqualTo(ME)
        assertThat(asked.link).isEqualTo(RustCallLink.UP)
        assertThat(asked.memberships.map { listOf(it.userId, it.identity, it.language) })
            .containsExactly(listOf(ME, "$ME:PHONE", "en"), listOf(BOB, "$BOB:B", "de"), listOf(AGENT, "$AGENT:A", null))
            .inOrder()
        val (listened, _) = listens.single()
        assertThat(listened.participants).isEqualTo(asked.participants)
        assertThat(listened.memberships).isEqualTo(asked.memberships)
        assertThat(listened.isCallEncrypted).isTrue()
        assertThat(listened.participants.map { it.agentState }).containsExactly(null, "document").inOrder()
        assertThat(listened.tracks.map { it.sid }).containsExactly("TR_M", "TR_L").inOrder()

        call.look(facts().copy(language = null), 6)
        assertThat(stateInputs.last().myLanguage).isEqualTo("en-GB")
        assertThat(stateInputs.last().canProduceMyLanguage).isFalse()
    }

    @Test
    fun `who is in the call is asked first, once a look, and its answer goes to everything the call shows`() {
        call.look(facts(), 5)
        val answer = roster()
        val look = call.look(facts(), 6)
        assertThat(rosters).hasSize(2)
        assertThat((stateRosters + listenRosters + stopRosters).toSet()).containsExactly(answer)
        assertThat(look.roster.agents).containsExactly(AGENT)
        assertThat(look.roster.link).isEqualTo(SpiralCallLink.Up)
        // The Agent Center gives it back to Rust whole
        assertThat(look.roster.toRust()).isSameInstanceAs(stateRosters.last())
    }

    @Test
    fun `who was in the call is remembered from look to look, and when they go is a time to look again`() {
        val kept = SpiralCallRosterMemory(5u, emptyList(), RustCallLink.RECONNECTING, 3_005u)
        present = { _, inputs -> SpiralCallRosterFold(kept, roster(link = inputs.link), 3_005u, isKeepingTheMissing = false, keepsTheMissingUntilMs = null) }
        heard = listening(next = 4_000u)
        assertThat(call.look(facts(), 5).nextLookAtMs).isEqualTo(3_005)
        call.look(facts(), 6)
        // A new call starts with a fresh memory: neither the first call's nor what another on hold keeps
        val second = translation(ownUserId = ME)
        second.look(facts(), 7)
        call.look(facts(), 8)
        val fresh = SpiralCallRosterMemory(0u, emptyList(), RustCallLink.CONNECTING, null)
        assertThat(rosters.map { it.first }).containsExactly(fresh, kept, fresh, kept).inOrder()
    }

    @Test
    fun `whom the call is with is asked with the look's own roster, everybody on the media server as they are, and its memory goes back`() {
        val kept = freshParty().copy(seenAgents = listOf(AGENT))
        party = { partyFold(kept, agents = listOf(AGENT), isAnswered = true) }
        val facts = facts().copy(
            isJoined = true,
            chat = SpiralAssistantChat(joined = listOf(ME, AGENT), hinted = listOf(AGENT)),
            ownAgents = SpiralOwnAgents.NotRead,
            connections = listOf(
                SpiralCallConnection("$AGENT:A", isAgent = true, hasLiveMedia = false, isAuthorized = true),
                // Their membership ended: known by the identity alone
                SpiralCallConnection("@gone:h:A", isAgent = false, hasLiveMedia = true, isAuthorized = false),
            ),
        )
        present = { memory, inputs ->
            SpiralCallRosterFold(memory, roster(link = inputs.link), null, isKeepingTheMissing = true, keepsTheMissingUntilMs = null)
        }
        parties.clear()
        val look = call.look(facts, 5)
        val asked = parties.single()
        assertThat(asked.memory).isEqualTo(freshParty())
        assertThat(asked.roster).isSameInstanceAs(look.roster.toRust())
        assertThat(asked.inputs).isEqualTo(
            SpiralCallPartyInputs(
                ownUserId = ME,
                isJoined = true,
                chat = RustAssistantChat(joined = listOf(ME, AGENT), hinted = listOf(AGENT)),
                ownAgents = RustOwnAgents.NotRead,
                connections = listOf(
                    RustCallConnection(AGENT, isLivekitAgent = true, hasLiveMedia = false, isAuthorized = true),
                    RustCallConnection("@gone:h", isLivekitAgent = false, hasLiveMedia = true, isAuthorized = false),
                ),
                isKeepingTheMissing = true,
            )
        )
        assertThat(look.party).isEqualTo(SpiralCallParty(agents = listOf(AGENT), isAnswered = true))
        assertThat(call.party).isEqualTo(look.party)
        call.look(facts.copy(ownAgents = SpiralOwnAgents.Read(emptyList())), 6)
        assertThat(parties.last().memory).isEqualTo(kept)
        // Read and empty isn't unread
        assertThat(parties.last().inputs.ownAgents).isEqualTo(RustOwnAgents.Read(emptyList()))
    }

    @Test
    fun `whom the call is with is asked by the roster's clock, and when it would be over is a time to look again`() {
        party = { partyFold(it, isAnswered = true, overAtMs = 9_005u) }
        assertThat(translation(ownUserId = ME).look(facts(), 1_005).nextLookAtMs).isEqualTo(9_005)
        assertThat(parties.last().nowMs).isEqualTo(1_005uL)
    }

    @Test
    fun `before the first look it is with whom the chat says, and that look starts afresh`() {
        party = { partyFold(it.copy(isAnswered = true), agents = listOf(AGENT), areOwn = true) }
        val opened = translation(ownUserId = ME)
        assertThat(opened.party).isEqualTo(SpiralCallParty(agents = listOf(AGENT), areOwn = true))
        assertThat(parties.last().inputs.chat).isEqualTo(RustAssistantChat(joined = CHAT.joined, hinted = CHAT.hinted))
        assertThat(parties.last().inputs.connections).isEmpty()
        opened.look(facts(), 1)
        assertThat(parties.last().memory).isEqualTo(freshParty())
    }

    @Test
    fun `when whoever a lost link hid counts as gone is a time to look again, with no agent missing`() {
        present = { memory, inputs ->
            SpiralCallRosterFold(memory, roster(link = inputs.link), null, isKeepingTheMissing = true, keepsTheMissingUntilMs = 3_005u)
        }
        assertThat(call.look(facts(), 5).nextLookAtMs).isEqualTo(3_005)
    }

    @Test
    fun `an assistant is shown by whether the call was answered in this look, and the private call is the one with my own`() {
        for (isMet in listOf(false, true)) {
            party = { partyFold(it, areOwn = isMet, isAnswered = isMet) }
            answeredAsks.clear()
            call.look(facts(), if (isMet) 6 else 5)
            assertThat(answeredAsks.toSet()).containsExactly(isMet)
            assertThat(stateInputs.last().isPrivateCall).isEqualTo(isMet)
        }
    }

    @Test
    fun `each track is asked about with its publisher's document as it is live and the language heard, and only the played ones come back`() {
        heard = listening(channel = "uk", gains = mapOf("TR_M" to 0.15f, "TR_L" to 1f))
        val look = call.look(facts(), 5)
        assertThat(verdicts).containsExactly(
            listOf("microphone", false, null, "uk", ME, true, true),
            listOf("lt:uk:$BOB", false, "document", "uk", ME, true, false),
        ).inOrder()
        assertThat(look.playedTracks.map { it.sid }).containsExactly("TR_M")
        assertThat(look.trackGains).containsExactly("TR_M", 0.15f, "TR_L", 1f)
        assertThat(look.state.playingLanguage).isEqualTo("uk")
    }

    @Test
    fun `both memories go back with the next look, and the translation is derived again with the choice the follow left`() {
        call.choose("uk", 4)
        followed = { SpiralListeningFollow(it.copy(takeoverLanguage = "uk", takeoverUntilMs = 3_005u), 3_005u) }
        heard = listening(now = 5u, next = 2_000u)
        val look = call.look(facts(), 5)
        assertThat(follows.single().next).isEqualTo("uk")
        assertThat(stateInputs.last().heldLanguage).isEqualTo("uk")
        assertThat(look.state.choice).isEqualTo("uk")
        assertThat(look.state.heldLanguage).isEqualTo("uk")
        // The sooner of the two
        assertThat(look.nextLookAtMs).isEqualTo(2_000)

        heard = listening()
        assertThat(call.look(facts(), 2_000).nextLookAtMs).isEqualTo(3_005)
        assertThat(follows.last().memory.takeoverUntilMs).isEqualTo(3_005uL)
        assertThat(follows.last().previous).isEqualTo("uk")
        assertThat(listens.last().second.nowMs).isEqualTo(5uL)
    }

    @Test
    fun `with the link down everything is asked as ever, of who Rust keeps, while the media is read as it is`() {
        call.look(facts(), 5)
        followed = { SpiralListeningFollow(it, 70_000u) }
        val links = listOf(SpiralCallLink.Reconnecting to RustCallLink.RECONNECTING, SpiralCallLink.Connecting to RustCallLink.CONNECTING)
        for ((link, rust) in links) {
            val look = call.look(facts().copy(link = link, participants = emptyList(), audioTracks = emptyList()), 60_000)
            assertThat(rosters.last().second.link).isEqualTo(rust)
            assertThat(rosters.last().second.participants).isEmpty()
            assertThat(stateRosters.last().documents).hasSize(1)
            assertThat(look.nextLookAtMs).isEqualTo(70_000)
            assertThat(look.playedTracks).isEmpty()
            assertThat(listens.last().first.participants).isEmpty()
            assertThat(listenRosters.last().agents).containsExactly(AGENT)
        }
        assertThat(follows).hasSize(3)
        assertThat(capsuleAsks).hasSize(2)
    }

    @Test
    fun `my own assistants are the ones I'm told of, never the owner a document names`() {
        // The document names this account as its owner
        val mine = translation(ownUserId = OWNER)
        mine.look(facts(), 5)
        assertThat(stateInputs.last().ownAgents).isEmpty()
        assertThat(follows.last().intended).isEmpty()

        mine.look(facts().copy(ownAgents = SpiralOwnAgents.Read(listOf(AGENT))), 6)
        assertThat(stateInputs.last().ownAgents).containsExactly(AGENT)
        assertThat(follows.last().intended).containsExactly("uk")
    }

    @Test
    fun `the translation is derived once a look, and again only when the follow moved the choice or its hold`() {
        call.look(facts(), 5)
        assertThat(stateInputs).hasSize(1)
        call.look(facts().copy(link = SpiralCallLink.Reconnecting), 6)
        assertThat(stateInputs).hasSize(2)

        followed = { SpiralListeningFollow(it.copy(choice = "uk", pendingListen = null), null) }
        call.look(facts(), 7)
        assertThat(stateInputs.drop(2).map { it.choice }).containsExactly(null, "uk").inOrder()
        call.look(facts(), 8)
        assertThat(stateInputs).hasSize(5)
        // What the next follow compares with is the one derived with the choice this one left
        assertThat(follows.last().previous).isEqualTo("uk")
    }

    @Test
    fun `the capsule is told of every change but the first look, with what was heard before`() {
        capsule = listOf(RustCapsuleEvent.Available("uk", AGENT, OWNER))
        assertThat(call.look(facts(), 1).events).isEmpty()
        assertThat(capsuleAsks).isEmpty()

        call.choose("uk", 1)
        val mine = facts().copy(ownAgents = SpiralOwnAgents.Read(listOf(AGENT)))
        assertThat(call.look(mine, 2).events).containsExactly(SpiralCapsuleEvent.Available("uk", AGENT, OWNER))
        assertThat(capsuleAsks.last()).isEqualTo(CapsuleAsk(null, "uk", emptyList(), heard = null, ownAgents = listOf(AGENT)))
        call.look(facts(), 3)
        assertThat(capsuleAsks.last().heard).isEqualTo("uk")
    }

    @Test
    fun `a language dropped by the hold is what was heard, until its stop went to the capsule`() {
        followed = { SpiralListeningFollow(it.copy(choice = null, droppedLanguage = it.droppedLanguage ?: "uk"), null) }
        call.look(facts(), 1)
        call.look(facts(), 2)
        assertThat(capsuleAsks.last().heard).isEqualTo("uk")
        newStops = listOf(SpiralTranslationStop(1u, "uk", AGENT, OWNER, listOf(BOB), SpiralTranslationStopKind.OWNER_LEFT))
        followed = { SpiralListeningFollow(it, null) }
        call.look(facts(), 3)
        assertThat(capsuleAsks.last().stops).hasSize(1)
        assertThat(capsuleAsks.last().heard).isEqualTo("uk")
        newStops = emptyList()
        call.look(facts(), 4)
        assertThat(capsuleAsks.last().heard).isNull()
    }

    @Test
    fun `a language that stopped is in the menu with the same look, once, until somebody makes it again`() {
        call.look(facts(), 1)
        capsule = listOf(RustCapsuleEvent.Stopped("uk", AGENT, OWNER, SpiralTranslationStopKind.LIMIT))
        val look = call.look(facts(), 2)
        assertThat(look.events).containsExactly(SpiralCapsuleEvent.Stopped("uk", AGENT, OWNER, SpiralCapsuleEvent.Stopped.Reason.Limit))
        assertThat(look.state.menu).containsExactly(SpiralTranslateMenuItem.Stopped("uk", canContinue = false))
        assertThat(call.look(facts(), 3).state.menu).hasSize(1)

        capsule = emptyList()
        call.dropStopped("pl")
        assertThat(call.look(facts(), 3).state.menu).hasSize(1)
        // «Continue» takes it out before anybody makes it
        call.dropStopped("uk")
        assertThat(call.look(facts(), 3).state.menu).isEmpty()
        capsule = listOf(RustCapsuleEvent.Stopped("uk", AGENT, OWNER, SpiralTranslationStopKind.LIMIT))
        assertThat(call.look(facts(), 3).state.menu).hasSize(1)
        capsule = emptyList()
        options = listOf(option("uk"))
        assertThat(call.look(facts(), 4).state.menu).isEmpty()
        options = emptyList()
        assertThat(call.look(facts(), 5).state.menu).isEmpty()
    }

    @Test
    fun `the languages the menu showed are seen, and one that comes later is new`() {
        options = listOf(option("uk"))
        assertThat(call.look(facts(), 1).state.hasNewLanguage).isTrue()
        call.markSeen()
        assertThat(call.look(facts(), 2).state.hasNewLanguage).isFalse()
        options = listOf(option("uk"), option("pl"))
        assertThat(call.look(facts(), 3).state.hasNewLanguage).isTrue()
        assertThat(stateInputs.last().seenLanguages).containsExactly("uk")
    }

    @Test
    fun `whether somebody translates me and whether that still holds are asked of the last look`() {
        assertThat(call.spokenLanguageEvent(null)).isNull()
        call.look(facts().copy(isLanguageChosen = true), 1)
        assertThat(call.spokenLanguageEvent(null)).isEqualTo(SpiralCapsuleEvent.TranslatingYou("uk null true", AGENT, null, isConfirmation = false))
        assertThat(call.spokenLanguageEvent("en")?.isConfirmation).isTrue()

        val event = SpiralCapsuleEvent.TranslatingYou("uk", AGENT, OWNER, isConfirmation = false)
        assertThat(call.isStale(event)).isFalse()
        call.look(facts().copy(language = "pl"), 2)
        assertThat(call.isStale(event)).isTrue()
        assertThat(call.isStale(SpiralCapsuleEvent.Stopped("uk", AGENT, null, SpiralCapsuleEvent.Stopped.Reason.Ended))).isFalse()
    }

    @Test
    fun `a pick is made from the last look's options, at the clock of the looks`() {
        call.choose("uk", 1)
        options = listOf(option("uk"), option("pl"))
        call.look(facts(), 2)
        options = emptyList()
        call.choose("pl", 3)
        call.choose(null, -1)
        assertThat(picks).containsExactly(
            Triple("uk", emptyList<String>(), 1uL),
            Triple("pl", listOf("uk", "pl"), 3uL),
            Triple(null, listOf("uk", "pl"), 0uL),
        ).inOrder()
    }

    @Test
    fun `REC and the cover are the fold's, asked at every look with what is known of mine`() {
        val memory = SpiralRecordingCoverMemory(5u, cover = null, isConfirmed = false, settledRefusalAtMs = null, recorders = listOf(AGENT))
        recorded = { SpiralRecordingCoverFold(memory, null, isRecording = true, nextLookAtMs = null) }
        val early = call.look(facts().copy(ownAgents = SpiralOwnAgents.NotRead), 5)
        // By the documents alone nobody records
        assertThat(early.assistants.agents.none { it.shown.isRecording }).isTrue()
        assertThat(early.assistants.isRecording).isTrue()
        assertThat(early.assistants.recordingCover).isNull()
        assertThat(covers.single().inputs.ownAgents).isNull()
        assertThat(covers.single().memory.recorders).isEmpty()
        assertThat(covers.single().roster).isSameInstanceAs(early.roster.toRust())

        val cover = SpiralRecordingCover(AGENT, OWNER, SpiralRecordingCoverPhase.RECORDING)
        recorded = { SpiralRecordingCoverFold(it, cover, isRecording = false, nextLookAtMs = 20_100u) }
        val own = SpiralOwnAssistants(recordingRefusal = AgentRecordingRefusal(AGENT, OWNER, atMs = 100))
        val look = call.look(facts().copy(ownAgents = SpiralOwnAgents.Read(emptyList()), ownAssistants = own), 100)
        assertThat(covers.last()).isEqualTo(
            CoverAsk(
                memory,
                look.roster.toRust(),
                SpiralRecordingCoverInputs(ownAgents = emptyList(), people = look.state.speakers, refusal = SpiralRecordingRefusal(AGENT, OWNER, 100u)),
                100u,
            )
        )
        assertThat(look.assistants.recordingCover).isEqualTo(RecordingCover(AGENT, OWNER, RecordingCover.Phase.Recording))
        assertThat(look.assistants.isRecording).isFalse()
        // The refusal's end is a look's to come
        assertThat(look.nextLookAtMs).isEqualTo(20_100)
    }

    @Test
    fun `a list of mine that was only kept makes mine of whoever is in it, and nobody else's of whoever isn't`() {
        val look = call.look(facts().copy(ownAgents = SpiralOwnAgents.Kept(listOf(AGENT))), 5)
        assertThat(look.assistants.agents.single().isOwn).isTrue()
        assertThat(parties.last().inputs.ownAgents).isEqualTo(RustOwnAgents.Kept(listOf(AGENT)))
        call.look(facts().copy(ownAgents = SpiralOwnAgents.Kept(emptyList())), 6)
        assertThat(parties.last().inputs.ownAgents).isEqualTo(RustOwnAgents.Kept(emptyList()))
        // The recorder may be one I added on another device since: it isn't somebody else's yet
        assertThat(covers.map { it.inputs.ownAgents }).containsExactly(null, null)
    }

    @Test
    fun `an agent of the roster is shown by its document, whether it speaks, and my own writes for it`() {
        val override = AgentOverrides(languages = listOf("pl"), isRecording = null, isSummary = null, isConversation = null, isLeaving = false)
        val own = SpiralOwnAssistants(overrides = mapOf(AGENT to override), failedDeliveries = setOf(AGENT), translationLanguage = "de")
        heard = listening().copy(falteredAgents = listOf(AGENT))
        val speaking = facts().participants.map { it.copy(isSpeaking = it.isAgent) }
        val look = call.look(facts().copy(participants = speaking, ownAgents = SpiralOwnAgents.Read(listOf(AGENT)), ownAssistants = own), 5)
        val (shown) = look.assistants.agents
        assertThat(shown.userId).isEqualTo(AGENT)
        assertThat(shown.isOwn).isTrue()
        assertThat(shown.owner).isEqualTo(OWNER)
        assertThat(shown.shown.languages).containsExactly("pl")
        assertThat(look.assistants.pillAgent).isEqualTo(AGENT)
        assertThat(look.assistants.hasNothingToTranslate).isTrue()
        val ask = shownAsks.last()
        assertThat(ask.roster).isSameInstanceAs(look.roster.toRust())
        assertThat(ask.overrides.languages).containsExactly("pl")
        assertThat(listOf(ask.isSpeaking, ask.isFaltered, ask.hasDeliveryFailure)).containsExactly(true, true, true).inOrder()

        assertThat(call.look(facts(), 6).assistants.agents.single().isOwn).isFalse()
    }

    @Test
    fun `a roster has the same assistants while they and their documents are the same`() {
        val here = RustSpiralCallRoster(roster())
        assertThat(here.hasSameAgents(RustSpiralCallRoster(roster(RustCallLink.RECONNECTING).copy(speakers = listOf(ME), languages = emptyMap())))).isTrue()
        val recording = SpiralCallAgentDocument(AGENT, document().copy(isRecording = true))
        assertThat(here.hasSameAgents(RustSpiralCallRoster(roster().copy(documents = listOf(recording))))).isFalse()
        assertThat(here.hasSameAgents(RustSpiralCallRoster(roster().copy(agents = emptyList())))).isFalse()
    }

    @Test
    fun `while the link is down the assistants are the roster's, though LiveKit has nobody, and go when it says so`() {
        val dropped = facts().copy(link = SpiralCallLink.Reconnecting, participants = emptyList())
        assertThat(call.look(dropped, 5).assistants.agents.map { it.userId }).containsExactly(AGENT)
        present = { memory, inputs ->
            val nobody = roster(link = inputs.link).copy(agents = emptyList(), documents = emptyList())
            SpiralCallRosterFold(memory, nobody, null, isKeepingTheMissing = false, keepsTheMissingUntilMs = null)
        }
        assertThat(call.look(dropped, 6).assistants.agents).isEmpty()
    }

    @Test
    fun `whether mine translates, what stops it and whether they are read go into the translation`() {
        call.look(facts(), 1)
        assertThat(stateInputs.last().isOwnTranslating).isFalse()
        assertThat(stateInputs.last().isAssistantsListRead).isFalse()
        val own = SpiralOwnAssistants(isTranslationOn = true, block = AgentTranslationBlock.Talking, isListRead = true)
        call.look(facts().copy(ownAssistants = own), 2)
        assertThat(stateInputs.last().isOwnTranslating).isTrue()
        assertThat(stateInputs.last().block).isEqualTo(SpiralTranslationBlock.TALKING)
        assertThat(stateInputs.last().isAssistantsListRead).isTrue()

        // On by its document, whatever the platform said last
        call.look(facts().copy(ownAgents = SpiralOwnAgents.Read(listOf(AGENT))), 3)
        assertThat(stateInputs.last().isOwnTranslating).isTrue()
    }

    @Test
    fun `a language to hear once it is made is in the memory the follow reads`() {
        call.listenWhenOffered("uk")
        call.look(facts(), 1)
        assertThat(follows.single().memory.pendingListen).isEqualTo("uk")
    }

    private data class ShownAsk(
        val roster: RustCallRoster,
        val isSpeaking: Boolean,
        val overrides: SpiralAgentOverrides,
        val isFaltered: Boolean,
        val hasDeliveryFailure: Boolean,
    )

    private val shownAsks = mutableListOf<ShownAsk>()

    private fun live(state: SpiralAgentState?, isSpeaking: Boolean) = SpiralAgentLive(
        isSpeaking = isSpeaking,
        languages = state?.translation?.languages.orEmpty(),
        lanes = emptyList(),
        isStandby = false,
        stoppedReason = null,
        owner = state?.translation?.owner,
        isFromTool = false,
        style = null,
        coversMe = null,
        isPaused = false,
        isRecording = false,
        isSummaryArmed = false,
        isConversationActive = false,
        isLeaving = false,
        isWaitingForPeople = false,
    )

    private fun shown(languages: List<String>) = SpiralAgentShown(
        presence = SpiralAgentPresence.PRESENT,
        event = SpiralAgentEvent.Idle(role = null, languages = languages),
        languages = languages,
        style = null,
        isRecording = false,
        isSummaryArmed = false,
        isConversationActive = false,
        isPaused = false,
        isStandby = false,
        isAiring = false,
        isTranslating = languages.isNotEmpty(),
    )

    private fun option(language: String) = SpiralTranslationOption(
        language = language,
        covered = 1u,
        needed = 1u,
        producers = listOf(AGENT),
        producerOwners = listOf(OWNER),
        isYours = false,
        isNew = false,
        isPartial = false,
    )

    private fun facts() = SpiralCallFacts(
        link = SpiralCallLink.Up,
        memberships = listOf(
            SpiralRtcMembership(UserId(ME), DeviceId("PHONE"), "$ME:PHONE", "en"),
            SpiralRtcMembership(UserId(BOB), DeviceId("B"), "$BOB:B", "de"),
            SpiralRtcMembership(UserId(AGENT), DeviceId("A"), "$AGENT:A", null),
        ),
        participants = listOf(
            SpiralCallMediaParticipant("$BOB:B", isAgent = false, agentState = null, isSpeaking = true),
            SpiralCallMediaParticipant("$AGENT:A", isAgent = true, agentState = "document", isSpeaking = false),
        ),
        audioTracks = listOf(track("$BOB:B", "TR_M", "microphone"), track("$AGENT:A", "TR_L", "lt:uk:$BOB", isEncrypted = false)),
        language = "uk",
        isLanguageChosen = false,
        appLanguage = "en-GB",
        ownAgents = SpiralOwnAgents.Read(emptyList()),
    )

    private fun track(identity: String, sid: String, name: String, isEncrypted: Boolean = true) =
        SpiralCallAudioTrack(identity, sid, name, isScreenShareAudio = false, isSubscribed = true, isMuted = false, isEncrypted = isEncrypted)

    private fun roster(link: RustCallLink = RustCallLink.UP) = RustCallRoster(
        link = link,
        agents = listOf(AGENT),
        documents = listOf(SpiralCallAgentDocument(AGENT, document())),
        speakers = listOf(AGENT, BOB, ME),
        languages = mapOf(BOB to "de"),
    )

    private fun document() = SpiralAgentState(
        lifecycle = SpiralAgentLifecycle.LIVE,
        leavingReason = null,
        modeEpoch = null,
        callGate = null,
        isRecording = false,
        holdsRecording = false,
        isSummaryArmed = false,
        isConversationActive = false,
        translation = SpiralAgentTranslation(
            isActive = true,
            style = null,
            source = null,
            forLanguage = null,
            pocket = null,
            owner = OWNER,
            lanes = listOf(SpiralTranslationLane(BOB, "uk")),
            stoppedReason = null,
            languages = listOf("uk"),
            producedLanguages = listOf("uk"),
            isStandby = false,
            isStoppedByLimit = false,
        ),
    )

    private fun listening(channel: String? = null, gains: Map<String, Float> = emptyMap(), now: ULong = 0u, next: ULong? = null) = SpiralCallListening(
        memory = SpiralCallListeningMemory(now, emptyList(), emptyList()),
        channel = channel,
        producedLanguages = emptyList(),
        covered = emptyMap(),
        falteredSpeakers = emptyList(),
        falteredAgents = emptyList(),
        unairedSpeakers = emptyList(),
        duckedSpeakers = emptyList(),
        duckedIdentities = emptyList(),
        trackGains = gains.map { (sid, gain) -> SpiralCallTrackGain(sid, gain) },
        nextLookAtMs = next,
    )

    /** Only what the wrapper itself reads: the choice it was derived with. */
    private fun state(roster: RustCallRoster, inputs: SpiralTranslationInputs) = SpiralTranslationState(
        myLanguage = inputs.myLanguage,
        choice = inputs.choice,
        heldLanguage = inputs.heldLanguage,
        lanes = emptyList(),
        options = options,
        production = null,
        uncoveredSpeakers = emptyList(),
        ownLanguage = null,
        ownSpeakers = emptyList(),
        speakers = roster.speakers,
        speakerLanguages = emptyMap(),
        badges = emptyMap(),
        yourTranslator = null,
        listeningLanguage = inputs.choice,
        hasNewLanguage = options.any { it.language !in inputs.seenLanguages },
        isButtonVisible = false,
        isAlone = false,
        isNothingToTranslate = false,
        stoppedTracks = inputs.stoppedLanguages,
        canContinueStoppedTracks = false,
        menu = inputs.stoppedLanguages.map { RustMenuItem.Stopped(it, canContinue = false) },
        block = null,
        isLanguageChosen = inputs.isLanguageChosen,
        isOwnTranslating = false,
    )

    private fun freshParty() = SpiralCallPartyMemory(
        agents = emptyList(),
        areOwn = false,
        isSettled = false,
        seenAgents = emptyList(),
        hasSeenAPerson = false,
        people = emptyList(),
        isAnswered = false,
    )

    private fun partyFold(
        memory: SpiralCallPartyMemory,
        agents: List<String> = emptyList(),
        areOwn: Boolean = false,
        isAnswered: Boolean = false,
        overAtMs: ULong? = null,
    ) = SpiralCallPartyFold(memory, agents, areOwn, isHere = false, mayBeHere = false, isAnswered = isAnswered, isOver = false, overAtMs = overAtMs)

    private companion object {
        val CHAT = SpiralAssistantChat(joined = null, hinted = listOf("@assistant-b:h"))
        const val ME = "@me:h.test"
        const val BOB = "@bob:h.test"
        const val AGENT = "@assistant-b:h.test"
        const val OWNER = "@owner:h.test"
    }
}
