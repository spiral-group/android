/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.calls.SpiralAssistantChat
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslation
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslations
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralOwnAgents
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslatedCall
import org.matrix.rustcomponents.sdk.MatrixRtcMembership
import org.matrix.rustcomponents.sdk.SpiralAgentLive
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralAgentShown
import org.matrix.rustcomponents.sdk.SpiralCallAudioPublication
import org.matrix.rustcomponents.sdk.SpiralCallAudioVerdict
import org.matrix.rustcomponents.sdk.SpiralCallListening
import org.matrix.rustcomponents.sdk.SpiralCallListeningInputs
import org.matrix.rustcomponents.sdk.SpiralCallListeningMemory
import org.matrix.rustcomponents.sdk.SpiralCallParticipant
import org.matrix.rustcomponents.sdk.SpiralCallPartyFold
import org.matrix.rustcomponents.sdk.SpiralCallPartyInputs
import org.matrix.rustcomponents.sdk.SpiralCallPartyMemory
import org.matrix.rustcomponents.sdk.SpiralCallRosterFold
import org.matrix.rustcomponents.sdk.SpiralCallRosterInputs
import org.matrix.rustcomponents.sdk.SpiralCallRosterMemory
import org.matrix.rustcomponents.sdk.SpiralListeningFollow
import org.matrix.rustcomponents.sdk.SpiralListeningFollowMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverFold
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverInputs
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverMemory
import org.matrix.rustcomponents.sdk.SpiralRecordingRefusal
import org.matrix.rustcomponents.sdk.SpiralTranslationInputs
import org.matrix.rustcomponents.sdk.SpiralTranslationOption
import org.matrix.rustcomponents.sdk.SpiralTranslationState
import org.matrix.rustcomponents.sdk.SpiralTranslationStop
import org.matrix.rustcomponents.sdk.SpiralTranslationStopKind
import org.matrix.rustcomponents.sdk.SpiralTranslationStopMemory
import org.matrix.rustcomponents.sdk.SpiralTranslationStops
import org.matrix.rustcomponents.sdk.spiralCallAgentLive
import org.matrix.rustcomponents.sdk.spiralCallAgentShown
import org.matrix.rustcomponents.sdk.spiralCallAudioTrack
import org.matrix.rustcomponents.sdk.spiralCallCapsuleEventIsStale
import org.matrix.rustcomponents.sdk.spiralCallCapsuleEvents
import org.matrix.rustcomponents.sdk.spiralCallListening
import org.matrix.rustcomponents.sdk.spiralCallListeningFollow
import org.matrix.rustcomponents.sdk.spiralCallListeningPick
import org.matrix.rustcomponents.sdk.spiralCallNothingToTranslate
import org.matrix.rustcomponents.sdk.spiralCallParty
import org.matrix.rustcomponents.sdk.spiralCallPillAgent
import org.matrix.rustcomponents.sdk.spiralCallRecordingCover
import org.matrix.rustcomponents.sdk.spiralCallRoster
import org.matrix.rustcomponents.sdk.spiralCallSpokenLanguageEvent
import org.matrix.rustcomponents.sdk.spiralCallTranslationState
import org.matrix.rustcomponents.sdk.spiralCallTranslationStops
import org.matrix.rustcomponents.sdk.spiralCallUserOfIdentity
import org.matrix.rustcomponents.sdk.SpiralAssistantChat as RustAssistantChat
import org.matrix.rustcomponents.sdk.SpiralCallConnection as RustCallConnection
import org.matrix.rustcomponents.sdk.SpiralCallLink as RustCallLink
import org.matrix.rustcomponents.sdk.SpiralCallRoster as RustCallRoster
import org.matrix.rustcomponents.sdk.SpiralCapsuleEvent as RustCapsuleEvent
import org.matrix.rustcomponents.sdk.SpiralOwnAgents as RustOwnAgents
import org.matrix.rustcomponents.sdk.SpiralTranslateMenuItem as RustMenuItem

@ContributesBinding(AppScope::class)
class RustSpiralCallTranslations : SpiralCallTranslations {
    override fun start(call: SpiralTranslatedCall): SpiralCallTranslation = RustSpiralCallTranslation(call)
}

/** The SDK's functions, one to one: pure, so a test on the JVM can answer for them. */
internal class CallTranslationCores(
    val roster: (SpiralCallRosterMemory, SpiralCallRosterInputs, nowMs: ULong) -> SpiralCallRosterFold = ::spiralCallRoster,
    val party: (SpiralCallPartyMemory, SpiralCallPartyInputs, RustCallRoster, nowMs: ULong) -> SpiralCallPartyFold = ::spiralCallParty,
    val state: (RustCallRoster, SpiralTranslationInputs) -> SpiralTranslationState = ::spiralCallTranslationState,
    val follow: (
        SpiralListeningFollowMemory,
        previous: SpiralTranslationState?,
        next: SpiralTranslationState,
        ownIntendedLanguages: List<String>,
        nowMs: ULong,
    ) -> SpiralListeningFollow = ::spiralCallListeningFollow,
    val pick: (SpiralListeningFollowMemory, choice: String?, List<SpiralTranslationOption>, nowMs: ULong) -> SpiralListeningFollow =
        ::spiralCallListeningPick,
    val listening: (SpiralCallListeningInputs, RustCallRoster, SpiralCallListeningMemory, nowMs: ULong) -> SpiralCallListening = ::spiralCallListening,
    val audioTrack: (
        name: String,
        isScreenShareAudio: Boolean,
        publisher: SpiralCallParticipant?,
        channel: String?,
        ownUserId: String,
        isCallEncrypted: Boolean,
        isTrackEncrypted: Boolean,
    ) -> SpiralCallAudioVerdict = ::spiralCallAudioTrack,
    val stops: (SpiralTranslationStopMemory, RustCallRoster) -> SpiralTranslationStops = ::spiralCallTranslationStops,
    val capsuleEvents: (
        previous: SpiralTranslationState,
        next: SpiralTranslationState,
        newStops: List<SpiralTranslationStop>,
        heardLanguage: String?,
        ownAgents: List<String>,
    ) -> List<RustCapsuleEvent> = ::spiralCallCapsuleEvents,
    val spokenLanguageEvent: (SpiralTranslationState, announced: String?, isLanguageChosen: Boolean) -> RustCapsuleEvent? =
        ::spiralCallSpokenLanguageEvent,
    val isStale: (RustCapsuleEvent, SpiralTranslationState) -> Boolean = ::spiralCallCapsuleEventIsStale,
    val agentLive: (RustCallRoster, agentUserId: String, isSpeaking: Boolean, ownUserId: String?) -> SpiralAgentLive = ::spiralCallAgentLive,
    val agentShown: (
        RustCallRoster,
        SpiralAgentLive,
        SpiralAgentOverrides,
        isAnswered: Boolean,
        isFaltered: Boolean,
        hasDeliveryFailure: Boolean,
    ) -> SpiralAgentShown = ::spiralCallAgentShown,
    val pillAgent: (RustCallRoster, ownAgents: List<String>, SpiralTranslationState) -> String? = ::spiralCallPillAgent,
    val hasNothingToTranslate: (language: String, RustCallRoster, ownUserId: String) -> Boolean = ::spiralCallNothingToTranslate,
    val userOfIdentity: (identity: String) -> String = ::spiralCallUserOfIdentity,
    val recordingCover: (SpiralRecordingCoverMemory, RustCallRoster, SpiralRecordingCoverInputs, nowMs: ULong) -> SpiralRecordingCoverFold =
        ::spiralCallRecordingCover,
)

/** Rust's own record of who is in the call, given back to it as it came; the same people doing the same are the same roster. */
internal data class RustSpiralCallRoster(val roster: RustCallRoster) : SpiralCallRoster {
    override val link: SpiralCallLink
        get() = when (roster.link) {
            RustCallLink.CONNECTING -> SpiralCallLink.Connecting
            RustCallLink.UP -> SpiralCallLink.Up
            RustCallLink.RECONNECTING -> SpiralCallLink.Reconnecting
        }
    override val agents: List<String> get() = roster.agents

    override fun hasSameAgents(other: SpiralCallRoster): Boolean =
        other.toRust().let { it.agents == roster.agents && it.documents == roster.documents }
}

/** Of a [SpiralCallLook.roster], which only Rust makes. */
internal fun SpiralCallRoster.toRust(): RustCallRoster = (this as RustSpiralCallRoster).roster

/**
 * Rust's folds in the order it asks for them, and nothing else: who is effectively in the call, whom it is with, the translation derived of them with the
 * choice as it stands, the choice followed through it (the hold, its end, a language waited for), what the capsule tells of the change, then
 * who is heard and how loud each track plays in that choice, then each track's verdict. The last two read the participants as they are.
 */
internal class RustSpiralCallTranslation(
    private val call: SpiralTranslatedCall,
    private val cores: CallTranslationCores = CallTranslationCores(),
) : SpiralCallTranslation {
    private var follow = SpiralListeningFollowMemory(
        nowMs = 0u,
        choice = null,
        takeoverLanguage = null,
        takeoverUntilMs = null,
        pendingListen = null,
        droppedLanguage = null,
    )
    private var members = SpiralCallRosterMemory(nowMs = 0u, agents = emptyList(), link = RustCallLink.CONNECTING, keptUntilMs = null)
    private var met = SpiralCallPartyMemory(
        agents = emptyList(),
        areOwn = false,
        isSettled = false,
        seenAgents = emptyList(),
        hasSeenAPerson = false,
        people = emptyList(),
        isAnswered = false,
    )

    // Nothing of it is kept: the first look starts afresh
    override var party: SpiralCallParty = cores.party(met, partyInputs(chat = call.chat, ownAgents = call.ownAgents), NOBODY, 0u).map()
        private set
    private var listening = SpiralCallListeningMemory(nowMs = 0u, lanesSeen = emptyList(), coverage = emptyList())
    private var recording =
        SpiralRecordingCoverMemory(nowMs = 0u, cover = null, isConfirmed = false, settledRefusalAtMs = null, recorders = emptyList())

    /** The last look's, derived with the choice its follow left. */
    private var translation: SpiralTranslationState? = null

    private var stops = SpiralTranslationStopMemory(serial = 0u, producing = emptyList())

    /**
     * The languages the person heard until their translation stopped, in order, until somebody makes them again.
     *
     * «Continue» on one drops it at the tap ([dropStopped]).
     */
    private var stoppedLanguages: List<String> = emptyList()
    private var seenLanguages: Set<String> = emptySet()

    override fun choose(language: String?, nowMs: Long) {
        // What the person picked from. When to look again is said by the look that comes right after, too
        follow = cores.pick(follow, language, translation?.options.orEmpty(), nowMs.toRustMs()).memory
    }

    override fun listenWhenOffered(language: String?) {
        // The app's to write, by Rust's rule for the memory
        follow = follow.copy(pendingListen = language)
    }

    override fun dropStopped(language: String) {
        stoppedLanguages -= language
    }

    override fun markSeen() {
        seenLanguages += translation?.options.orEmpty().map { it.language }
    }

    override fun spokenLanguageEvent(announced: String?): SpiralCapsuleEvent.TranslatingYou? =
        translation?.let { cores.spokenLanguageEvent(it, announced, it.isLanguageChosen) }?.event() as? SpiralCapsuleEvent.TranslatingYou

    override fun isStale(event: SpiralCapsuleEvent): Boolean = translation?.let { cores.isStale(event.toRust(), it) } == true

    override fun look(facts: SpiralCallFacts, nowMs: Long): SpiralCallLook {
        val now = nowMs.toRustMs()
        val memberships = facts.memberships.map { MatrixRtcMembership(it.userId.value, it.deviceId.value, it.identity, it.language) }
        val participants = facts.participants.map { SpiralCallParticipant(it.identity, it.isAgent, it.agentState, it.isSpeaking) }
        val present = cores.roster(members, SpiralCallRosterInputs(call.ownUserId.value, facts.link.toRust(), memberships, participants), now)
        members = present.memory
        val roster = present.roster
        val users = memberships.associate { it.identity to it.userId }
        val fold = cores.party(
            met,
            partyInputs(
                chat = facts.chat,
                isJoined = facts.isJoined,
                ownAgents = facts.ownAgents,
                connections = facts.connections.map {
                    val userId = users[it.identity] ?: cores.userOfIdentity(it.identity)
                    RustCallConnection(userId, isLivekitAgent = it.isAgent, hasLiveMedia = it.hasLiveMedia, isAuthorized = it.isAuthorized)
                },
                isKeepingTheMissing = present.isKeepingTheMissing,
            ),
            roster,
            now,
        )
        met = fold.memory
        party = fold.map()

        val inputs = translationInputs(facts, roster)
        val next = derive(roster, inputs)
        val before = follow
        val followed = cores.follow(before, translation, next, ownIntendedLanguages(roster, inputs), now)
        follow = followed.memory
        // The next follow compares with the translation of the choice this one left: derived again only when it moved that choice
        val isMoved = follow.choice != before.choice || follow.takeoverLanguage != before.takeoverLanguage
        val settled = if (isMoved) derive(roster, inputs) else next
        val events = capsuleEvents(roster, inputs, translation, settled)
        // A stopped language is the menu's from this look on
        val translation = if (settleStopped(events, settled)) derive(roster, inputs) else settled
        this.translation = translation

        val heard = cores.listening(
            SpiralCallListeningInputs(
                ownUserId = call.ownUserId.value,
                choice = follow.choice,
                isCallEncrypted = call.isEncrypted,
                memberships = memberships,
                participants = participants,
                tracks = facts.audioTracks.map {
                    SpiralCallAudioPublication(it.identity, it.sid, it.name, it.isScreenShareAudio, it.isSubscribed, it.isMuted, it.isEncrypted)
                },
            ),
            roster,
            listening,
            now,
        )
        listening = heard.memory
        val recorded = cores.recordingCover(recording, roster, coverInputs(facts, translation), now)
        recording = recorded.memory
        val publishers = participants.associateBy { it.identity }
        return SpiralCallLook(
            playedTracks = facts.audioTracks.filter { plays(it, publishers[it.identity], heard.channel) }.toSet(),
            trackGains = heard.trackGains.associate { it.sid to it.gain },
            nextLookAtMs = listOfNotNull(
                present.nextLookAtMs,
                present.keepsTheMissingUntilMs,
                fold.overAtMs,
                followed.nextLookAtMs,
                heard.nextLookAtMs,
                recorded.nextLookAtMs,
            ).minOrNull()?.toLong(),
            roster = RustSpiralCallRoster(roster),
            party = party,
            state = state(translation, heard),
            events = events,
            assistants = assistants(facts, roster, translation, heard, recorded),
        )
    }

    /** Whom a recorder that isn't mine may belong to is asked of the call's people, whatever its document says of its owner. */
    private fun coverInputs(facts: SpiralCallFacts, translation: SpiralTranslationState) = SpiralRecordingCoverInputs(
        // A recorder missing from a list that was only kept may be mine all the same
        ownAgents = (facts.ownAgents as? SpiralOwnAgents.Read)?.userIds,
        people = translation.speakers,
        refusal = facts.ownAssistants.recordingRefusal?.let { SpiralRecordingRefusal(it.agentUserId, it.ownerUserId, it.atMs.toRustMs()) },
    )

    /** The call's assistants as the Agent Center's facts now show them. */
    private fun assistants(
        facts: SpiralCallFacts,
        roster: RustCallRoster,
        translation: SpiralTranslationState,
        heard: SpiralCallListening,
        recorded: SpiralRecordingCoverFold,
    ): SpiralCallAssistants {
        val users = facts.memberships.associate { it.identity to it.userId.value }
        val speaking = facts.participants.filter { it.isSpeaking }.map { users[it.identity] ?: cores.userOfIdentity(it.identity) }.toSet()
        val ownAgents = facts.ownAgents.userIds
        val agents = roster.agents.associateWith { live(roster, it, isSpeaking = it in speaking) }
        return SpiralCallAssistants(
            agents = agents.map { (userId, live) ->
                spiralCallAgent(userId, isOwn = userId in ownAgents, live, shown(facts, roster, userId, live, isFaltered = userId in heard.falteredAgents))
            },
            isRecording = recorded.isRecording,
            recordingCover = recorded.cover?.map(),
            pillAgent = cores.pillAgent(roster, ownAgents, translation),
            hasNothingToTranslate = facts.ownAssistants.translationLanguage?.let {
                cores.hasNothingToTranslate(it, roster, call.ownUserId.value)
            } == true,
        )
    }

    private fun partyInputs(
        chat: SpiralAssistantChat?,
        isJoined: Boolean = false,
        ownAgents: SpiralOwnAgents = SpiralOwnAgents.NotRead,
        connections: List<RustCallConnection> = emptyList(),
        isKeepingTheMissing: Boolean = false,
    ) = SpiralCallPartyInputs(
        ownUserId = call.ownUserId.value,
        isJoined = isJoined,
        chat = chat?.let { RustAssistantChat(joined = it.joined, hinted = it.hinted) },
        ownAgents = ownAgents.toRust(),
        connections = connections,
        isKeepingTheMissing = isKeepingTheMissing,
    )

    private fun live(roster: RustCallRoster, userId: String, isSpeaking: Boolean) = cores.agentLive(roster, userId, isSpeaking, call.ownUserId.value)

    private fun shown(facts: SpiralCallFacts, roster: RustCallRoster, userId: String, live: SpiralAgentLive, isFaltered: Boolean) = cores.agentShown(
        roster,
        live,
        facts.ownAssistants.overrides[userId].toRustOverrides(),
        party.isAnswered,
        isFaltered,
        userId in facts.ownAssistants.failedDeliveries,
    )

    /** With the choice and the held language as [follow] has them now, and what the menu showed and lost. */
    private fun derive(roster: RustCallRoster, inputs: SpiralTranslationInputs) = cores.state(
        roster,
        inputs.copy(
            choice = follow.choice,
            heldLanguage = follow.takeoverLanguage,
            stoppedLanguages = stoppedLanguages,
            seenLanguages = seenLanguages.toList(),
        )
    )

    /** What the capsule tells of the change from [previous] to [next]; nothing at the first look, which compares with nothing. */
    private fun capsuleEvents(
        roster: RustCallRoster,
        inputs: SpiralTranslationInputs,
        previous: SpiralTranslationState?,
        next: SpiralTranslationState,
    ): List<SpiralCapsuleEvent> {
        val looked = cores.stops(stops, roster)
        stops = looked.memory
        if (previous == null) return emptyList()
        val heard = previous.listeningLanguage ?: follow.droppedLanguage
        // Rust's rule for the memory: cleared once its stops went to the capsule
        if (looked.newStops.isNotEmpty()) follow = follow.copy(droppedLanguage = null)
        return cores.capsuleEvents(previous, next, looked.newStops, heard, inputs.ownAgents).map { it.event() }
    }

    /** Keeps the languages [events] say stopped, and drops those carried again; whether that changed anything. */
    private fun settleStopped(events: List<SpiralCapsuleEvent>, translation: SpiralTranslationState): Boolean {
        val before = stoppedLanguages
        val carried = translation.options.map { it.language }
        stoppedLanguages = (before.filter { it !in carried } + events.filterIsInstance<SpiralCapsuleEvent.Stopped>().map { it.language }).distinct()
        return stoppedLanguages != before
    }

    private fun plays(track: SpiralCallAudioTrack, publisher: SpiralCallParticipant?, channel: String?): Boolean = cores.audioTrack(
        track.name,
        track.isScreenShareAudio,
        publisher,
        channel,
        call.ownUserId.value,
        call.isEncrypted,
        track.isEncrypted,
    ) == SpiralCallAudioVerdict.PLAY

    private fun translationInputs(facts: SpiralCallFacts, roster: RustCallRoster): SpiralTranslationInputs {
        val mine = roster.agents.firstOrNull { agent -> agent in facts.ownAgents.userIds }
        return SpiralTranslationInputs(
            ownUserId = call.ownUserId.value,
            myLanguage = facts.language ?: facts.appLanguage,
            ownAgents = facts.ownAgents.userIds,
            isPrivateCall = party.areOwn,
            canProduceMyLanguage = facts.language != null,
            isLanguageChosen = facts.isLanguageChosen,
            block = facts.ownAssistants.block?.toRust(),
            // As it is shown, my own writes in it, or as the platform has it while its document lags
            isOwnTranslating = facts.ownAssistants.isTranslationOn ||
                mine != null && shown(facts, roster, mine, live(roster, mine, isSpeaking = false), isFaltered = false).isTranslating,
            isAssistantsListRead = facts.ownAssistants.isListRead,
            // [derive]'s
            choice = null,
            heldLanguage = null,
            stoppedLanguages = emptyList(),
            seenLanguages = emptyList(),
        )
    }

    /** What my own assistants' documents say they are asked for; which are mine is the facts' to say. */
    private fun ownIntendedLanguages(roster: RustCallRoster, inputs: SpiralTranslationInputs): List<String> =
        roster.documents.filter { it.userId in inputs.ownAgents }.flatMap { it.state.translation.languages }.distinct()

    private fun state(translation: SpiralTranslationState, heard: SpiralCallListening) = SpiralCallTranslationState(
        myLanguage = translation.myLanguage,
        choice = follow.choice,
        listeningLanguage = translation.listeningLanguage,
        heldLanguage = follow.takeoverLanguage,
        pendingLanguage = follow.pendingListen,
        playingLanguage = heard.channel,
        options = translation.options.map {
            SpiralCallTranslationState.Option(
                language = it.language,
                covered = it.covered.toInt(),
                needed = it.needed.toInt(),
                producers = it.producers,
                owners = it.producerOwners,
                isYours = it.isYours,
                isPartial = it.isPartial,
            )
        },
        heardIn = translation.badges,
        duckedPeople = heard.duckedSpeakers.toSet(),
        falteredAgents = heard.falteredAgents.toSet(),
        isButtonVisible = translation.isButtonVisible,
        hasNewLanguage = translation.hasNewLanguage,
        menu = translation.menu.map { it.item() },
        yourTranslator = translation.yourTranslator?.let { SpiralCallTranslationState.Translator(it.agent, it.owner) },
        isLanguageChosen = translation.isLanguageChosen,
        speakers = translation.speakers,
        isAlone = translation.isAlone,
        production = translation.production?.let { SpiralCallTranslationState.Production(it.language, it.speakers) },
        isNothingToTranslate = translation.isNothingToTranslate,
        ownLanguage = translation.ownLanguage,
    )
}

private fun RustMenuItem.item(): SpiralTranslateMenuItem = when (this) {
    is RustMenuItem.Original -> SpiralTranslateMenuItem.Original(isSelected)
    is RustMenuItem.Track -> SpiralTranslateMenuItem.Track(language, isSelected)
    is RustMenuItem.Stopped -> SpiralTranslateMenuItem.Stopped(language, canContinue)
    is RustMenuItem.Own -> SpiralTranslateMenuItem.Own(isRunning)
    is RustMenuItem.SpokenLanguage -> SpiralTranslateMenuItem.SpokenLanguage(language)
}

private fun RustCapsuleEvent.event(): SpiralCapsuleEvent = when (this) {
    is RustCapsuleEvent.Available -> SpiralCapsuleEvent.Available(language, producer, owner)
    is RustCapsuleEvent.Stopped -> SpiralCapsuleEvent.Stopped(
        language,
        producer,
        owner,
        when (reason) {
            SpiralTranslationStopKind.OWNER -> SpiralCapsuleEvent.Stopped.Reason.Owner
            SpiralTranslationStopKind.OWNER_LEFT -> SpiralCapsuleEvent.Stopped.Reason.OwnerLeft
            SpiralTranslationStopKind.LIMIT -> SpiralCapsuleEvent.Stopped.Reason.Limit
            SpiralTranslationStopKind.ENDED -> SpiralCapsuleEvent.Stopped.Reason.Ended
        },
    )
    is RustCapsuleEvent.ToolSwitchedOn -> SpiralCapsuleEvent.ToolSwitchedOn(language)
    is RustCapsuleEvent.OwnTranslating -> SpiralCapsuleEvent.OwnTranslating(language, speakers)
    is RustCapsuleEvent.TranslatingYou -> SpiralCapsuleEvent.TranslatingYou(language, producer, owner, isConfirmation)
}

private fun SpiralCapsuleEvent.toRust(): RustCapsuleEvent = when (this) {
    is SpiralCapsuleEvent.Available -> RustCapsuleEvent.Available(language, producer, owner)
    is SpiralCapsuleEvent.Stopped -> RustCapsuleEvent.Stopped(
        language,
        producer,
        owner,
        when (reason) {
            SpiralCapsuleEvent.Stopped.Reason.Owner -> SpiralTranslationStopKind.OWNER
            SpiralCapsuleEvent.Stopped.Reason.OwnerLeft -> SpiralTranslationStopKind.OWNER_LEFT
            SpiralCapsuleEvent.Stopped.Reason.Limit -> SpiralTranslationStopKind.LIMIT
            SpiralCapsuleEvent.Stopped.Reason.Ended -> SpiralTranslationStopKind.ENDED
        },
    )
    is SpiralCapsuleEvent.ToolSwitchedOn -> RustCapsuleEvent.ToolSwitchedOn(language)
    is SpiralCapsuleEvent.OwnTranslating -> RustCapsuleEvent.OwnTranslating(language, speakers)
    is SpiralCapsuleEvent.TranslatingYou -> RustCapsuleEvent.TranslatingYou(language, producer, owner, isConfirmation)
}

private fun SpiralCallLink.toRust(): RustCallLink = when (this) {
    SpiralCallLink.Connecting -> RustCallLink.CONNECTING
    SpiralCallLink.Up -> RustCallLink.UP
    SpiralCallLink.Reconnecting -> RustCallLink.RECONNECTING
}

private fun SpiralCallPartyFold.map() =
    SpiralCallParty(agents = agents, areOwn = areOwn, mayBeHere = mayBeHere, isAnswered = isAnswered, isOver = isOver)

/** A call nobody is in yet. */
private val NOBODY =
    RustCallRoster(link = RustCallLink.CONNECTING, agents = emptyList(), documents = emptyList(), speakers = emptyList(), languages = emptyMap())

private fun SpiralOwnAgents.toRust(): RustOwnAgents = when (this) {
    SpiralOwnAgents.NotRead -> RustOwnAgents.NotRead
    is SpiralOwnAgents.Kept -> RustOwnAgents.Kept(userIds)
    is SpiralOwnAgents.Read -> RustOwnAgents.Read(userIds)
}
