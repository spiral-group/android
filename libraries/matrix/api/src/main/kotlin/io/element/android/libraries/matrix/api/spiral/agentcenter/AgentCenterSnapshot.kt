/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.agentcenter

import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage

/** What the sheet, the pill and the dock read of the Agent Center. Its ids, names and languages are not for the log. */
data class AgentCenterSnapshot(
    val isConfigured: Boolean,
    val isAvailable: Boolean,
    val isLoading: Boolean,
    val hasFinishedRead: Boolean,
    val sessions: List<AgentCenterSession>,
    val candidates: List<AgentCenterCandidate>,
    val availableLanguages: List<VoiceLanguage>,
    val lastError: AgentCenterError?,
    val lastErrorScope: AgentCenterErrorScope,
    /** The Matrix user IDs of my own agents, paused ones included, sorted. */
    val ownAgentUserIds: List<String>,
    /** They were read: only then does an empty list say that I have none. It stays, with the list last known, when a later read fails. */
    val isOwnAgentsRead: Boolean,
    /** By the agent's id, as the ones below. */
    val joinChecks: Map<String, AgentJoinCheck>,
    val joinChecksAsked: List<String>,
    val isCheckingJoins: Boolean,
    val joinFailures: Map<String, AgentJoinFailure>,
    /** When each join of mine began, by the session's id, on the clock the steps are given. */
    val joinStartedAtMs: Map<String, Long>,
    val acceptedAttaches: List<String>,
    val canRemoveOthersFromChat: Boolean,
    val limitStop: AgentLimitStop?,
    val ownerWrites: List<AgentOwnerWrite>,
    val recordingRefusal: AgentRecordingRefusal?,
    /** What still runs: every spinner is one of these, whatever [AgentCenterEffect.Ended] said. */
    val actionsInFlight: List<AgentCenterAction>,
    /** A switch between the interpreter and the talk holds both buttons; this is the one it goes to. */
    val switchingJob: AssistantJob?,
)

/** One of my assistants' sessions in this call. */
data class AgentCenterSession(
    val sessionId: String,
    val agentUserId: String,
    val isEnding: Boolean,
    /** False: the controls couldn't be read, and nothing is claimed of them. */
    val isControlsRead: Boolean,
    val recording: AgentArtifact,
    val summary: AgentArtifact,
    val translation: AgentSessionTranslation,
    val conversation: AgentConversation,
)

/** A recording's or a summary's control. */
data class AgentArtifact(
    val isEnabled: Boolean,
    val isStopped: Boolean,
    val revision: Int,
    val delivery: AgentDelivery,
)

sealed interface AgentDelivery {
    data object NotArmed : AgentDelivery

    data object Pending : AgentDelivery

    data class Delivered(val target: String?) : AgentDelivery

    data object Failed : AgentDelivery
}

/** A session's translation control. */
data class AgentSessionTranslation(
    val revision: Int,
    val source: AgentTranslationSource?,
    val style: AgentTranslationStyle?,
    val forLanguage: String?,
    val pocket: List<String>?,
    val lanes: List<Lane>,
    val isOn: Boolean,
    val isStandby: Boolean,
    val isSyncing: Boolean,
    val stoppedReason: AgentStopReason?,
    val pause: AgentPause?,
    /** [forLanguage], else the [pocket], else none. */
    val languages: List<String>,
) {
    data class Lane(val speaker: String, val input: String, val language: String)
}

data class AgentConversation(val isAvailable: Boolean, val revision: Int)

/** Who turned a translation on. */
enum class AgentTranslationSource { Override, RoomTool }

enum class AgentTranslationStyle {
    /** The private call's interpreter. */
    Consecutive,
    Simultaneous,
}

/** Why an assistant's part, or its translation, ended. */
enum class AgentStopReason {
    OwnerStopped,
    OwnerLeft,
    AiLimit,
    TranslationPaused,
    CallCap,

    /** Anything else, a newer reason included. */
    Ended,
}

/** How long a pause lasts. */
sealed interface AgentPause {
    /** Wall time, UTC. */
    data class Until(val atEpochMs: Long) : AgentPause

    data object UntilChanged : AgentPause
}

/** One of my assistants that could come. */
data class AgentCenterCandidate(
    val id: String,
    val userId: String,
    /** Blank: the app's own fallback name. */
    val displayName: String,
    val avatarUrl: String?,
    val isRoomMember: Boolean,
    val isPaused: Boolean,
)

/** One of my own writes, standing in for what the agent says of itself. */
data class AgentOwnerWrite(
    val agentUserId: String,
    val fact: AgentFact,
    /** Null while the write is on its way. */
    val expiresAtMs: Long?,
)

sealed interface AgentFact {
    data class Recording(val isOn: Boolean) : AgentFact

    data class Summary(val isOn: Boolean) : AgentFact

    data class Conversation(val isOn: Boolean) : AgentFact

    data class Translation(val languages: List<String>) : AgentFact

    data object Leaving : AgentFact
}

/** My own live writes for one agent; null where there is none. */
data class AgentOverrides(
    val languages: List<String>?,
    val isRecording: Boolean?,
    val isSummary: Boolean?,
    val isConversation: Boolean?,
    val isLeaving: Boolean,
)

sealed interface AgentCenterError {
    data object Conflict : AgentCenterError

    data object Gone : AgentCenterError

    data object AgentLeft : AgentCenterError

    /** [detail] is the server's English: the screen says its own general words. */
    data class Rejected(val detail: String) : AgentCenterError

    /** [detail] as [Rejected]'s. */
    data class ConversationRefused(val detail: String) : AgentCenterError

    data object AgentPaused : AgentCenterError

    data class TranslationPaused(val reason: TranslationRefusalReason, val pauseUntilEpochMs: Long?) : AgentCenterError

    data object Unavailable : AgentCenterError
}

enum class TranslationRefusalReason {
    AiLimit,

    /** Also any reason newer than this build. */
    TranslationPaused,
    CallCap,
}

/** What an error belongs to. */
sealed interface AgentCenterErrorScope {
    data class Session(val sessionId: String, val row: AgentCenterRow) : AgentCenterErrorScope

    data class Agent(val agentId: String) : AgentCenterErrorScope

    /** Someone else's assistant. */
    data class Foreign(val agentUserId: String) : AgentCenterErrorScope

    data object Global : AgentCenterErrorScope
}

/** Whether one of my assistants could come. */
sealed interface AgentJoinCheck {
    data object Ok : AgentJoinCheck

    data object Paused : AgentJoinCheck

    data object AiConsentOwner : AgentJoinCheck

    data object AskToJoin : AgentJoinCheck

    data object AiConsentRoom : AgentJoinCheck

    data object BudgetReached : AgentJoinCheck

    data class CategoryPaused(val pause: AgentPause?) : AgentJoinCheck

    data object Unknown : AgentJoinCheck
}

/** Why one of my assistants didn't come. */
sealed interface AgentJoinFailure {
    data object Paused : AgentJoinFailure

    data object AiConsentOwner : AgentJoinFailure

    data object AiConsentRoom : AgentJoinFailure

    data object AskToJoin : AgentJoinFailure

    data object BudgetReached : AgentJoinFailure

    /** [category]: `calls`, `call_translation`, or one newer than this build. */
    data class CategoryPaused(val category: String, val pause: AgentPause?) : AgentJoinFailure

    data object CannotJoinCalls : AgentJoinFailure

    data object Failed : AgentJoinFailure

    data object NeedsUpdate : AgentJoinFailure
}

/** The limit that ended my assistant's part. */
sealed interface AgentLimitStop {
    data class LimitReached(val isWeekly: Boolean) : AgentLimitStop

    /** [category] as [AgentJoinFailure.CategoryPaused]'s. */
    data class CategoryPaused(val category: String, val untilEpochMs: Long?) : AgentLimitStop
}

/** A recording that was refused, since someone else's assistant records the call already. */
data class AgentRecordingRefusal(
    val agentUserId: String?,
    val ownerUserId: String?,
    /** On the clock the steps are given. */
    val atMs: Long,
)

/** Where my own assistant stands. */
sealed interface OwnAssistantStage {
    data object Loading : OwnAssistantStage

    data object Unavailable : OwnAssistantStage

    data class InCall(val agentUserId: String) : OwnAssistantStage

    data class Joining(val agentUserId: String, val sessionId: String?) : OwnAssistantStage

    data class NotInCall(val agentId: String) : OwnAssistantStage

    data object NoAssistant : OwnAssistantStage
}

/** Why my own assistant can't translate now. */
enum class AgentTranslationBlock {
    NoAssistant,
    AiConsentOwner,
    AiConsentRoom,
    Paused,
    Limit,
    TranslationPaused,

    /** It talks: talking and translating exclude each other. */
    Talking,
}

/** What is shown of an agent in a call (`SpiralAgentShown`). Given back to Rust, every field is read. */
data class AgentShown(
    val presence: Presence,
    val event: Event,
    val languages: List<String>,
    val style: AgentTranslationStyle?,
    val isRecording: Boolean,
    val isSummaryArmed: Boolean,
    val isConversationActive: Boolean,
    val isPaused: Boolean,
    val isStandby: Boolean,
    /** The wave. */
    val isAiring: Boolean,
    val isTranslating: Boolean,
) {
    enum class Presence {
        Present,

        /** The call is still being placed. */
        Waiting,
        Leaving,
    }

    /** What a resting agent is named by. */
    enum class Role { Conversation, Recording, Summary, Waiting, WaitingForPeople }

    sealed interface Event {
        data object Failure : Event

        data class AiringTranslation(val languages: List<String>) : Event

        data object AiringConversation : Event

        data object Paused : Event

        /** Its translation broke off here: the original voice plays. */
        data object Original : Event

        /** Named by its [role], or by the [languages] it translates. */
        data class Idle(val role: Role?, val languages: List<String>) : Event
    }
}
