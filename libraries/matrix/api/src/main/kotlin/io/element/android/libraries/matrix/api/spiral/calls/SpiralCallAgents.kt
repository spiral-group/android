/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.calls

import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentStopReason
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob

/**
 * Rust's rules of how a call shows its assistants (SDK spiral.8, W8 § 8, 10 and 11), the same for iOS and Android; the app adds none and
 * puts them into words. Pure: any thread.
 */
interface SpiralCallAgents {
    /** What the pill says of its assistant. */
    fun pill(facts: AgentPillFacts): AgentPill

    /** The line under my assistant's name in the sheet, and when it changes by itself. */
    fun status(facts: AssistantStatusFacts): AssistantStatus

    /** The one action of the translation in the sheet, and the job ringed as asked for. */
    fun translationAction(facts: TranslationActionFacts): TranslationActionAnswer

    /** The four buttons: Translation, Notes, Recording, Talk. */
    fun dock(facts: AssistantDockFacts): List<AssistantDockButton>

    /** My assistants are read, or there is no platform to read them from: «Continue» and Start can act. */
    fun isListRead(isAvailable: Boolean, isConfigured: Boolean, hasFinishedRead: Boolean): Boolean

    /** Whose assistant [agentUserId] is by its name, among [people]; null when it says none of them. */
    fun owner(agentUserId: String, people: List<String>): String?
}

/** What my own assistants' controls and my own writes say, for the next look at the call; nothing before the Agent Center answered. */
data class SpiralOwnAssistants(
    /** My own live writes, by the agent's Matrix user ID: each stands in for what the agent says of itself. */
    val overrides: Map<String, AgentOverrides> = emptyMap(),
    /** The agents whose summary or recording couldn't be delivered to me. */
    val failedDeliveries: Set<String> = emptySet(),
    /** The platform has my assistant's translation on, though its document may not say so yet. */
    val isTranslationOn: Boolean = false,
    /** The language the platform has it translate into. */
    val translationLanguage: String? = null,
    /** Why my assistant can't translate now; null when it can. */
    val block: AgentTranslationBlock? = null,
    val isListRead: Boolean = false,
    /** The start of my recording the platform refused because somebody records already. */
    val recordingRefusal: AgentRecordingRefusal? = null,
)

/** An agent in the call: what is shown of it, and what its document says that the app puts into words. */
data class SpiralCallAgent(
    val userId: String,
    /** One of my own, by my list of agents. */
    val isOwn: Boolean,
    val shown: AgentShown,
    /** Its owner, as its document names them. */
    val owner: String?,
    /** Why its translation stopped while it stays. */
    val stoppedReason: AgentStopReason?,
    /** The languages it translates my own voice into. */
    val translatesMeInto: List<String>,
    /** Its translation was turned on by its owner's «Call translation» of the chat, not in the call. */
    val isTranslationFromTool: Boolean,
)

/** The assistants a look at the call found. */
data class SpiralCallAssistants(
    /** In the roster's order. */
    val agents: List<SpiralCallAgent>,
    /** The one the pill names; null when no agent is in the call. */
    val pillAgent: String?,
    /**
     * Somebody records the call now, mine or anyone's: REC, wherever it shows. Rust's fact (`spiral_call_recording_cover`), of the recorders'
     * documents and never of a tap: «off» keeps it until the recorder says it stopped, and a lost link doesn't take it off.
     */
    val isRecording: Boolean,
    /** Somebody else's assistant records the call, or did, so mine can't start; null until it is known which are mine. */
    val recordingCover: RecordingCover? = null,
    /** Everybody else already speaks the language my assistant's translation is on in. */
    val hasNothingToTranslate: Boolean,
)

data class AgentPillFacts(
    val event: AgentShown.Event,
    val isLeaving: Boolean,
    val isTakingNotes: Boolean,
    val failedDelivery: FailedDelivery?,
    /** My assistant was called while the call still rings. */
    val joinsWhenAnswered: Boolean,
) {
    enum class FailedDelivery { Summary, Recording }
}

/** What the pill says; its words are the app's. */
data class AgentPill(
    val slot: Slot,
    val line: Line,
    val isCritical: Boolean,
    val chip: Chip?,
    /** Translating: the languages a screen reader names in full. */
    val spokenLanguages: List<String>?,
) {
    enum class Slot { Avatar, DimmedAvatar, Failure, Paused }

    enum class Line {
        JoinsWhenAnswered,
        Leaving,
        SummaryNotSent,
        RecordingNotSaved,
        Translating,
        TranslationPaused,
        OriginalVoice,
        Listening,
        TakingNotes,

        /** Whose assistant it is. */
        Identity,
    }

    /** The one glyph beside the line. */
    sealed interface Chip {
        data object Listening : Chip

        /** At most two codes, as they are written («UA»), and how many more there are. */
        data class Translation(val codes: List<String>, val more: Int) : Chip

        data object OriginalVoice : Chip

        data object Notes : Chip
    }
}

data class AssistantStatusFacts(
    val stage: Stage,
    /** The call still rings. */
    val isRinging: Boolean,
    /** The private call with my assistant. */
    val isPrivateCall: Boolean,
    /** On the clock of the steps of the Agent Center. */
    val nowMs: Long,
) {
    sealed interface Stage {
        data object Loading : Stage

        data object Unavailable : Stage

        data object NoAssistant : Stage

        data class NotInCall(val isPaused: Boolean) : Stage

        data class Joining(val isEndRequested: Boolean, val startedAtMs: Long?) : Stage

        data class InCall(
            val shown: AgentShown,
            val hasLimitPause: Boolean,
            val isSyncing: Boolean,
            val hasNothingToTranslate: Boolean,
            val isOwnerLeft: Boolean,
        ) : Stage
    }
}

data class AssistantStatus(
    /** Null while my assistants are read. */
    val line: Line?,
    val isCritical: Boolean,
    val nextLookAtMs: Long?,
) {
    sealed interface Line {
        data object Unavailable : Line

        data object NoneOfYourOwn : Line

        data object Paused : Line

        data object NotInCall : Line

        data object Leaving : Line

        data object JoinsWhenAnswered : Line

        data object Joining : Line

        data object StillJoining : Line

        data object Limit : Line

        data object Starting : Line

        data object NothingToTranslate : Line

        data object Standby : Line

        data object BothWays : Line

        data object OwnerLeft : Line

        data class Translating(val languages: List<String>) : Line

        data object Talks : Line

        data object TakingNotes : Line

        data object Listening : Line
    }
}

data class TranslationActionFacts(
    val stage: Stage,
    val isPrivateCall: Boolean,
    val isTranslationOn: Boolean,
    /** Its session is known, so it can be asked for something. */
    val hasControl: Boolean,
    /** It is in the call, neither waiting nor leaving. */
    val isPresent: Boolean,
    /** The language picked while it translates. */
    val pickedLanguage: String?,
    val translationLanguage: String?,
    /** Nobody else is in the call. */
    val isAlone: Boolean,
    /** A start is on its way. */
    val isStarting: Boolean,
    /** The job whose question the sheet asks. */
    val questionJob: AssistantJob?,
    val isStartOffered: Boolean,
) {
    enum class Stage { InCall, NotInCall, Other }
}

data class TranslationActionAnswer(val action: TranslationAction?, val pendingJob: AssistantJob?)

/** The translation's one action. */
sealed interface TranslationAction {
    /** [isAlone]: it waits, disabled, for somebody to translate. */
    data class Start(val isAlone: Boolean) : TranslationAction

    data object Stop : TranslationAction

    data class TranslateInto(val language: String) : TranslationAction
}

data class AssistantDockFacts(
    val isTranslating: Boolean = false,
    val isTakingNotes: Boolean = false,
    val isRecording: Boolean = false,
    val isTalking: Boolean = false,
    /** Its recording stopped in this call: a new one can't start. */
    val isRecordingStopped: Boolean = false,
    /** The jobs whose write is on its way. */
    val busy: List<AssistantJob> = emptyList(),
    /** Those are switches that a newer tap replaces. */
    val doesBusyTakeTaps: Boolean = false,
    val refused: AssistantJob? = null,
    val pending: AssistantJob? = null,
    val block: AgentTranslationBlock? = null,
    val isTranslationSyncing: Boolean = false,
    val isTalkUnavailable: Boolean = false,
    /** Somebody else's assistant: everything shows, nothing is tapped. */
    val isReadOnly: Boolean = false,
    /** The private call: Translation and Talk switch into each other. */
    val switchesTalkAndTranslation: Boolean = false,
    val recordingCover: RecordingCover.Phase? = null,
)

data class AssistantDockButton(
    val job: AssistantJob,
    val isOn: Boolean,
    val isEnabled: Boolean,
    val isBusy: Boolean,
    val takesTapsWhileBusy: Boolean,
    val isRefused: Boolean,
    /** Ringed: asked for, not on yet. */
    val isPending: Boolean,
    val cover: RecordingCover.Phase?,
)

/** Somebody else's assistant records the call, or did: there is one recording per call. */
data class RecordingCover(
    /** Null when only a refusal said so, naming nobody. */
    val agentUserId: String?,
    val ownerUserId: String?,
    val phase: Phase,
) {
    enum class Phase {
        /** Theirs records: mine can't, and a tap says whose it is. */
        Recording,

        /** Theirs stopped: mine can «Continue». */
        Stopped,
    }
}
