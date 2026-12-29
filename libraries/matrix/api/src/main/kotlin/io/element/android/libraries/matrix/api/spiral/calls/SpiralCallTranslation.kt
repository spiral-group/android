/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.rtc.SpiralRtcMembership

/** Rust's rules of a translated call (SDK spiral.9, W8 § 5–7), the same for iOS and Android; the app adds none. */
fun interface SpiralCallTranslations {
    /** The translation of one call, its memory fresh: the original voices, nothing chosen. Kept for the call and forgotten with it. */
    fun start(call: SpiralTranslatedCall): SpiralCallTranslation
}

/** What doesn't change while a call lasts. */
data class SpiralTranslatedCall(
    val ownUserId: UserId,
    /** This device's name on the media server. */
    val ownIdentity: String,
    /** The call encrypts its media; true until it is known. */
    val isEncrypted: Boolean,
    /** The chat as it was when the call was opened, for a call with nobody but assistants; null for one with people. */
    val chat: SpiralAssistantChat?,
    val ownAgents: SpiralOwnAgents = SpiralOwnAgents.NotRead,
)

/** What is known of which agents are the person's own. */
sealed interface SpiralOwnAgents {
    /** Those that are for sure, as the platform has them: what an ID is, is Rust's to say. */
    val userIds: List<String>

    /** No list of them was ever read on this phone. */
    data object NotRead : SpiralOwnAgents {
        override val userIds: List<String> = emptyList()
    }

    /**
     * The list this phone kept, not read again yet. Whoever is in it is the person's own at once; whoever isn't may be as well, added on another
     * device since, so it is never passed as [Read].
     */
    data class Kept(override val userIds: List<String>) : SpiralOwnAgents

    /** The platform's list, read since the call began. An empty one says that there are none. */
    data class Read(override val userIds: List<String>) : SpiralOwnAgents
}

/**
 * One call's translation: who is effectively in the call (`spiral_call_roster`), whom it is with (`spiral_call_party`), who is heard in which
 * language and how loud each track plays (`spiral_call_listening`), what can be heard (`spiral_call_translation_state`), what became of the
 * person's choice (`spiral_call_listening_follow`), and which audio plays (`spiral_call_audio_track`). It holds the memory Rust gives back
 * between looks, plain values: there is nothing to close.
 *
 * Not thread-safe: the call's session has one thread.
 */
interface SpiralCallTranslation {
    /** The last look's [SpiralCallLook.party]; before the first one, what the chat the call was opened in says. */
    val party: SpiralCallParty

    /**
     * One look at the call. Look on every change of [facts], and again at the [SpiralCallLook.nextLookAtMs] of the last look, which
     * replaces the one before.
     *
     * @param facts the call as it is now.
     * @param nowMs a monotonic clock, in milliseconds.
     */
    fun look(facts: SpiralCallFacts, nowMs: Long): SpiralCallLook

    /**
     * What the person wants to hear (`spiral_call_listening_pick`): a language of the last look's options, or null for the original voices. Look
     * again right after it, by the same clock: a language whose assistant stopped just before the tap is waited for a moment, and then the
     * original comes back.
     */
    fun choose(language: String?, nowMs: Long)

    /**
     * Hears [language] as soon as an assistant makes it: one's own that was just asked to, or moved to it. Null waits for none any more.
     * The next look applies it.
     */
    fun listenWhenOffered(language: String?)

    /** «Continue» was tapped on [language], which stopped: the menu has no use for it any more. The next look applies it. */
    fun dropStopped(language: String)

    /** The menu showed every language there is now: none of them is new any more. The next look applies it. */
    fun markSeen()

    /**
     * Somebody's assistant translates the person, who may want to know as which language they are heard (`spiral_call_spoken_language_event`),
     * by the last look. Null when there is nothing to say.
     *
     * @param announced the language the capsule last named for this; null until it did.
     */
    fun spokenLanguageEvent(announced: String?): SpiralCapsuleEvent.TranslatingYou?

    /** [event] no longer holds, by the last look (`spiral_call_capsule_event_is_stale`). */
    fun isStale(event: SpiralCapsuleEvent): Boolean
}

/** What a look reads of the call. */
data class SpiralCallFacts(
    /**
     * As it was when [participants] were read, or after: whoever goes while it still says [SpiralCallLink.Up] has left, and whoever goes with
     * it is Rust's to keep.
     */
    val link: SpiralCallLink,
    val memberships: List<SpiralRtcMembership>,
    /** Who is on the media server, without those whose membership ended. */
    val participants: List<SpiralCallMediaParticipant>,
    /** Their audio, without those whose membership ended. */
    val audioTracks: List<SpiralCallAudioTrack>,
    /** The person's language: a catalog code, or null when there is none. */
    val language: String?,
    /** The person picked their language themselves; false while it is «as on the phone». */
    val isLanguageChosen: Boolean,
    /** The app's language, which stands for theirs while there is no code. */
    val appLanguage: String,
    /**
     * The person's own assistants, from their list of agents: Rust's `own_agents`, and whose asks (`own_intended_languages`) may bring a
     * choice back after its hold. Only from that list: nothing here is told by the `owner` an agent's document names, which is the agent's
     * word. Until it was read Rust treats only those kept as the person's, and doesn't yet say whose recording covers theirs.
     */
    val ownAgents: SpiralOwnAgents,
    /** The call was there before the person: they answered its ring, or joined it. */
    val isJoined: Boolean = false,
    /** The chat as it is now, in a call with nobody but assistants; null in one with people. */
    val chat: SpiralAssistantChat? = null,
    /** Everybody on the media server but the person, those whose membership ended too. */
    val connections: List<SpiralCallConnection> = emptyList(),
    /** What the Agent Center knows of the person's own. */
    val ownAssistants: SpiralOwnAssistants = SpiralOwnAssistants(),
)

data class SpiralCallMediaParticipant(
    val identity: String,
    /** LiveKit says it is an agent. */
    val isAgent: Boolean,
    /** Its `spiral.agent.state` attribute exactly as published. */
    val agentState: String?,
    val isSpeaking: Boolean,
)

/** A remote audio publication. Its name may hold a Matrix user ID: not for the log. */
data class SpiralCallAudioTrack(
    val identity: String,
    val sid: String,
    val name: String,
    val isScreenShareAudio: Boolean,
    /** This device receives it. */
    val isSubscribed: Boolean,
    val isMuted: Boolean,
    /** Its publisher declared it encrypted. */
    val isEncrypted: Boolean,
)

/** What a look decides. */
data class SpiralCallLook(
    /** The audio this device plays, of the facts' tracks; every other one stays unsubscribed. */
    val playedTracks: Set<SpiralCallAudioTrack>,
    /**
     * How loud each of the facts' tracks plays, by its SID: 1 in full, less for a voice under its translation, 0 for one this device doesn't
     * play. Written as it is, and again to every new track object of that SID, which LiveKit may give the receiver of an earlier one.
     */
    val trackGains: Map<String, Float>,
    /** When to look again with nothing changed, by the same clock; null when nothing is waited for. */
    val nextLookAtMs: Long?,
    /** Who is effectively in the call. */
    val roster: SpiralCallRoster,
    /** Whom the call is with, by the same [roster]. */
    val party: SpiralCallParty,
    val state: SpiralCallTranslationState,
    /** What happened since the last look that the capsule tells, in order (`spiral_call_capsule_events`). */
    val events: List<SpiralCapsuleEvent>,
    /** Who of the call is an assistant, and what is shown of each. */
    val assistants: SpiralCallAssistants,
)

/**
 * What a screen can show of a call's translation. Languages are catalog codes, people and agents Matrix user IDs, as their documents
 * name them.
 */
data class SpiralCallTranslationState(
    /** The person's language: their code, or the app's language while they have none. */
    val myLanguage: String,
    /** The language the person chose; null is the original voices. */
    val choice: String?,
    /** The language they hear the call in, for the button: an assistant offers it, or it is [heldLanguage]. */
    val listeningLanguage: String?,
    /** The chosen language whose assistant went, kept a moment while another may take it over: chosen, and the original plays. */
    val heldLanguage: String?,
    /** A language to be heard as soon as an assistant offers it. */
    val pendingLanguage: String?,
    /** The language playing now; null while the original does. */
    val playingLanguage: String?,
    /** What can be heard: the person's language first. */
    val options: List<Option>,
    /** The people heard translated, with the language. */
    val heardIn: Map<String, String>,
    /** The people whose own voice plays quietly now. */
    val duckedPeople: Set<String>,
    /** The assistants whose translation broke off, so its speaker is heard in full: «Original voice». */
    val falteredAgents: Set<String>,
    /** There is something to choose, or somebody speaks another language. */
    val isButtonVisible: Boolean,
    /** A language of somebody else's assistant that the menu hasn't shown yet: the button's dot. */
    val hasNewLanguage: Boolean,
    /** The button's menu, in its order. */
    val menu: List<SpiralTranslateMenuItem>,
    /** Somebody else's assistant that translates the person's own voice. */
    val yourTranslator: Translator?,
    /** The person picked [myLanguage] themselves. */
    val isLanguageChosen: Boolean,
    /** The other people of the call. */
    val speakers: List<String>,
    /** Nobody else is in the call. */
    val isAlone: Boolean,
    /** What the person's own assistant would add; null when it would add nothing. */
    val production: Production?,
    /** Everybody else already speaks the person's language. */
    val isNothingToTranslate: Boolean,
    /** The language the person's own assistant makes now. */
    val ownLanguage: String?,
) {
    val isVoiceTranslated: Boolean get() = yourTranslator != null

    data class Translator(val agent: String, val owner: String?)

    /** Into [language], always the person's: everybody, or only [speakers], the others being translated already. */
    data class Production(val language: String, val speakers: List<String>?)

    data class Option(
        val language: String,
        /** People it covers, of the [needed] who don't speak it. */
        val covered: Int,
        val needed: Int,
        /** The other people's assistants that make it, and their owners where known. */
        val producers: List<String>,
        val owners: List<String>,
        /** The person's own assistant makes (part of) it. */
        val isYours: Boolean,
        /** It covers fewer than need it. */
        val isPartial: Boolean,
    )
}

/** An item of the button's menu. */
sealed interface SpiralTranslateMenuItem {
    /** The original voices. */
    data class Original(val isSelected: Boolean) : SpiralTranslateMenuItem

    /** One of [SpiralCallTranslationState.options]. */
    data class Track(val language: String, val isSelected: Boolean) : SpiralTranslateMenuItem

    /** A language the person heard until its translation stopped: «Continue» with their own assistant, once it can. */
    data class Stopped(val language: String, val canContinue: Boolean) : SpiralTranslateMenuItem

    /** The person's own assistant: its translation, or adding one. */
    data class Own(val isRunning: Boolean) : SpiralTranslateMenuItem

    /** «I speak». */
    data class SpokenLanguage(val language: String) : SpiralTranslateMenuItem
}

/** What the capsule tells for a moment, with its one action. Agents and people are Matrix user IDs. */
sealed interface SpiralCapsuleEvent {
    /** The person's language can be heard now: «Listen». */
    data class Available(val language: String, val producer: String, val owner: String?) : SpiralCapsuleEvent

    /** The translation they heard stopped: «Continue». */
    data class Stopped(val language: String, val producer: String, val owner: String?, val reason: Reason) : SpiralCapsuleEvent {
        /** Anything newer than the app reads as [Ended]. */
        enum class Reason { Owner, OwnerLeft, Limit, Ended }
    }

    /** The chat's tool turned the person's own assistant on: «Undo». The Agent Center tells it, not a look. */
    data class ToolSwitchedOn(val language: String) : SpiralCapsuleEvent

    /** The person's own assistant started translating [speakers]. */
    data class OwnTranslating(val language: String, val speakers: List<String>) : SpiralCapsuleEvent

    /** The person is translated as somebody who speaks [language]: «Change»; a confirmation of a change has no action. */
    data class TranslatingYou(val language: String, val producer: String, val owner: String?, val isConfirmation: Boolean) : SpiralCapsuleEvent
}
