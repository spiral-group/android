/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.calls

import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAssistants
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAudioTrack
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLink
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallLook
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallParty
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslation
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallTranslationState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCapsuleEvent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralTranslateMenuItem

/**
 * Rust's answers as the test gives them; [looks] and [choices] hold what was asked, in order. By default a call nobody listens to a
 * translation in: every track plays but the translation lanes, nobody is quiet, nothing is waited for.
 */
class FakeSpiralCallTranslation(
    var answer: (facts: SpiralCallFacts, nowMs: Long) -> SpiralCallLook = { facts, _ -> aCallLook(playing = facts) },
) : SpiralCallTranslation {
    /** Before the first look a call with people, whom nobody has answered. */
    override var party: SpiralCallParty = SpiralCallParty()

    data class Look(val facts: SpiralCallFacts, val nowMs: Long)

    val looks = mutableListOf<Look>()
    val choices = mutableListOf<String?>()

    override fun look(facts: SpiralCallFacts, nowMs: Long): SpiralCallLook {
        looks += Look(facts, nowMs)
        return answer(facts, nowMs).also { party = it.party }
    }

    override fun choose(language: String?, nowMs: Long) {
        choices += language
    }

    /** The languages to be heard once an assistant makes them, in the order asked; null for none any more. */
    val waitedFor = mutableListOf<String?>()

    override fun listenWhenOffered(language: String?) {
        waitedFor += language
    }

    /** The stopped languages «Continue» took out of the menu. */
    val dropped = mutableListOf<String>()

    override fun dropStopped(language: String) {
        dropped += language
    }

    /** How often the menu's languages were marked as seen. */
    var seenCount = 0
        private set

    override fun markSeen() {
        seenCount++
    }

    /** Rust's answer to what was announced last; nothing by default. */
    var spokenLanguage: (announced: String?) -> SpiralCapsuleEvent.TranslatingYou? = { null }

    override fun spokenLanguageEvent(announced: String?): SpiralCapsuleEvent.TranslatingYou? = spokenLanguage(announced)

    var staleness: (SpiralCapsuleEvent) -> Boolean = { false }

    override fun isStale(event: SpiralCapsuleEvent): Boolean = staleness(event)
}

/** Who a test says is in the call; Rust's own roster can't be made without its library. */
data class FakeSpiralCallRoster(
    override val agents: List<String> = emptyList(),
    override val link: SpiralCallLink = SpiralCallLink.Up,
    /** What the agents' documents say, all in one. */
    val documents: String = "",
    /** The people and their languages, which are nothing to the assistants. */
    val people: Map<String, String?> = emptyMap(),
) : SpiralCallRoster {
    override fun hasSameAgents(other: SpiralCallRoster): Boolean =
        other is FakeSpiralCallRoster && other.agents == agents && other.documents == documents
}

/** A look that plays [playing]'s microphones and shared screens in full, or as [quiet] says by their SIDs, and no lane. */
fun aCallLook(
    playing: SpiralCallFacts,
    quiet: Map<String, Float> = emptyMap(),
    nextLookAtMs: Long? = null,
    state: SpiralCallTranslationState = aCallTranslationState(),
    events: List<SpiralCapsuleEvent> = emptyList(),
    assistants: SpiralCallAssistants = aCallAssistants(),
    roster: SpiralCallRoster = FakeSpiralCallRoster(playing.agents(assistants), playing.link),
    party: SpiralCallParty = aCallParty(playing),
) = SpiralCallLook(
    playedTracks = playing.audioTracks.filter { !it.isLane }.toSet(),
    trackGains = playing.audioTracks.associate { it.sid to if (it.isLane) 0f else quiet[it.sid] ?: 1f },
    nextLookAtMs = nextLookAtMs,
    roster = roster,
    party = party,
    state = state,
    events = events,
    assistants = assistants,
)

/**
 * As plain as it gets: whoever LiveKit doesn't call an agent and is let in has answered, and it is
 * never over: a test that ends one says so itself. What Rust really says is run on a device.
 */
fun aCallParty(facts: SpiralCallFacts): SpiralCallParty {
    val people = facts.connections.filter { !it.isAgent }
    return SpiralCallParty(mayBeHere = people.isNotEmpty(), isAnswered = facts.isJoined || people.any { it.isAuthorized })
}

/** [assistants], and those LiveKit has now and calls agents; who is kept through a drop is Rust's, and so the test's to say. */
private fun SpiralCallFacts.agents(assistants: SpiralCallAssistants): List<String> {
    val users = memberships.associate { it.identity to it.userId.value }
    val live = participants.filter { it.isAgent }.map { users[it.identity] ?: it.identity.substringBeforeLast(':') }
    return (assistants.agents.map { it.userId } + live).distinct().sorted()
}

private val SpiralCallAudioTrack.isLane get() = name.startsWith("lt:") || name.startsWith("ltd:")

fun aCallAssistants(
    agents: List<SpiralCallAgent> = emptyList(),
    pillAgent: String? = agents.firstOrNull()?.userId,
    isRecording: Boolean = agents.any { it.shown.isRecording },
    hasNothingToTranslate: Boolean = false,
    recordingCover: RecordingCover? = null,
) = SpiralCallAssistants(agents, pillAgent, isRecording, recordingCover, hasNothingToTranslate)

fun aCallTranslationState(
    choice: String? = null,
    playingLanguage: String? = null,
    myLanguage: String = "uk",
    options: List<SpiralCallTranslationState.Option> = emptyList(),
    heardIn: Map<String, String> = emptyMap(),
    isButtonVisible: Boolean = false,
    hasNewLanguage: Boolean = false,
    menu: List<SpiralTranslateMenuItem> = emptyList(),
    isVoiceTranslated: Boolean = false,
    isLanguageChosen: Boolean = false,
    speakers: List<String> = emptyList(),
    isAlone: Boolean = false,
    production: SpiralCallTranslationState.Production? = null,
    isNothingToTranslate: Boolean = false,
    ownLanguage: String? = null,
) = SpiralCallTranslationState(
    myLanguage = myLanguage,
    choice = choice,
    listeningLanguage = playingLanguage,
    heldLanguage = null,
    pendingLanguage = null,
    playingLanguage = playingLanguage,
    options = options,
    heardIn = heardIn,
    duckedPeople = emptySet(),
    falteredAgents = emptySet(),
    isButtonVisible = isButtonVisible,
    hasNewLanguage = hasNewLanguage,
    menu = menu,
    yourTranslator = if (isVoiceTranslated) SpiralCallTranslationState.Translator("@assistant-b:h.test", null) else null,
    isLanguageChosen = isLanguageChosen,
    speakers = speakers,
    isAlone = isAlone,
    production = production,
    isNothingToTranslate = isNothingToTranslate,
    ownLanguage = ownLanguage,
)

fun aTranslationOption(
    language: String,
    covered: Int = 1,
    needed: Int = 1,
    producers: List<String> = emptyList(),
    owners: List<String> = emptyList(),
    isYours: Boolean = false,
) = SpiralCallTranslationState.Option(language, covered, needed, producers, owners, isYours, isPartial = covered < needed)
