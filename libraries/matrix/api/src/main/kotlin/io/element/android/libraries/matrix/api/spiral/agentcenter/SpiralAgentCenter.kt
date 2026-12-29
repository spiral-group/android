/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.api.spiral.agentcenter

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage

/** Rust's Agent Center, the same for iOS and Android. */
interface SpiralAgentCenters {
    /**
     * The Agent Center of one call.
     *
     * @param roomId the call's room.
     * @param isConfigured the account has a platform, so the assistant's button is there from the first frame.
     */
    fun create(roomId: RoomId, isConfigured: Boolean): SpiralAgentCenter

    /** What the account owes, from its [stored] text, null when there is none; text that can't be read is nothing owed. Look at once. */
    fun owedEnds(stored: String?, clock: OwedEndsClock): SpiralOwedEnds

    /** Why [candidate] can't start: its last [failure], else its pause, else its [check]. */
    fun startFailure(candidate: AgentCenterCandidate, failure: AgentJoinFailure?, check: AgentJoinCheck?): AgentJoinFailure?
}

/**
 * The Agent Center of one call: my assistants in it, what they do, and what I ask of them. Every rule is Rust's
 * (`spiral-platform::call::agent_center`, docs/DESIGNS/r-c-agent-center-core.md); the app adds none.
 *
 * Each call that returns an [AgentCenterStep] is one synchronous step: start its effects in their order, answer each ticket with [answer],
 * and [look] at its [AgentCenterStep.nextLookAtMs]. Calls come one after another, from one place, never from inside an effect. `nowMs` is
 * a monotonic clock, one for the whole call. After [close] nothing may be called.
 *
 * Every action asked for hears exactly one [AgentCenterEffect.Ended]. One in the step an action returned is that action's own: never match
 * them first in, first out.
 */
interface SpiralAgentCenter : AutoCloseable {
    /** Reads everything again. */
    fun reload(nowMs: Long): AgentCenterStep

    /** Asks for each of my agents that isn't in the call whether it could come. */
    fun refreshJoinChecks(nowMs: Long): AgentCenterStep

    /** Adds my agent to the call. [job]: the job button the add came from, which «Try again» repeats; null for an add from elsewhere. */
    fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, nowMs: Long): AgentCenterStep

    /** Removes a session, or cancels its join. */
    fun remove(sessionId: String, nowMs: Long): AgentCenterStep

    /** Takes my agent's pause off. */
    fun resume(agentId: String, nowMs: Long): AgentCenterStep

    /** Removes someone else's assistant from the chat. */
    fun removeFromChat(agentUserId: String, nowMs: Long): AgentCenterStep

    /** Turns a switch on or off; the latest tap wins. */
    fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, nowMs: Long): AgentCenterStep

    /** Turns the translation on, or moves it. */
    fun setTranslation(sessionId: String, params: VoiceTranslationParams, nowMs: Long): AgentCenterStep

    /** Turns the translation off; a refusal shows on [errorRow]. */
    fun disableTranslation(sessionId: String, errorRow: AgentCenterRow, nowMs: Long): AgentCenterStep

    /**
     * «Undo» of the chat's «Call translation»: turns off the translation that the room tool turned on in [agentUserId], an assistant of mine
     * whose document says so. Its session needn't be known yet: the wish is Rust's to keep. A refusal shows on [AgentCenterRow.Translation].
     */
    fun undoChatTranslation(agentUserId: String, nowMs: Long): AgentCenterStep

    /** The private call: the talk off, then the interpreter of [pair] on. */
    fun switchToInterpreter(sessionId: String, pair: List<String>, nowMs: Long): AgentCenterStep

    /** The private call: the interpreter off, then the talk on. */
    fun switchToTalk(sessionId: String, nowMs: Long): AgentCenterStep

    /** The newest pocket pair the sheet shows for [sessionId]; null when the sheet leaves the assistant's page. */
    fun pocketPairChanged(sessionId: String, pair: List<String>?)

    /**
     * My language is [language] now, told with every change of it: an assistant being added to translate into the one before gets this one. It
     * starts nothing by itself, and a translation that runs is the app's to move, with [setTranslation].
     */
    fun myLanguageChanged(language: String)

    /** «Try again» on a job's refusal. */
    fun tryAgain(job: AssistantJob, facts: TryAgainFacts, nowMs: Long): AgentCenterStep

    /** Who is in the call now, and what each agent says of itself: my writes it states are settled. */
    fun settle(roster: SpiralCallRoster, nowMs: Long): AgentCenterStep

    fun clearError(): AgentCenterStep

    /** Whatever came due by [nowMs] runs; earlier or later than asked for is fine. */
    fun look(nowMs: Long): AgentCenterStep

    /**
     * The call is over. The reads and the switches' and translation's writes are cancelled; what else was sent goes on, and an add's answer
     * is still handed to [answer]: it may name a session the person uses again ([AgentCenterStep.usedSessions]).
     */
    fun stop(): AgentCenterStep

    /** What came of [ticket]; a second answer, or one of an unknown ticket, changes nothing. */
    fun answer(ticket: Long, answer: AgentCenterAnswer, nowMs: Long): AgentCenterStep

    fun snapshot(): AgentCenterSnapshot

    /** My own writes that stand in for what the agent says of itself, until it says so. */
    fun overrides(agentUserId: String, nowMs: Long): AgentOverrides

    /** What the newest write of a switch still on its way asks for; null when none is. */
    fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean?

    /** Where my own assistant stands. [ownAgents]: my own agents' Matrix user IDs, in the call or not. */
    fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?): OwnAssistantStage

    /** Why my own assistant can't translate now; null when it can. [ownShown]: what is shown of mine in the call, the one [stage] names. */
    fun translationBlock(roster: SpiralCallRoster, ownAgents: List<String>, ownShown: AgentShown?, pickedAgentId: String?): AgentTranslationBlock?
}

/**
 * What one call of [SpiralAgentCenter] gives back.
 *
 * @property snapshot what the sheet reads, when it changed.
 * @property usedSessions the sessions the person uses again: [SpiralOwedEnds.usedAgain] of each, before the effects start.
 * @property effects what to start, in this order.
 * @property undoEnds how each «Undo» that ended in this step ended: one for each [AgentCenterEffect.Ended] of it among [effects], in their order.
 * @property nextLookAtMs when to look again, by the clock of `nowMs`, in place of the last step's; one already past means now, and null that
 * nothing waits.
 */
data class AgentCenterStep(
    val snapshot: AgentCenterSnapshot?,
    val usedSessions: List<String>,
    val effects: List<AgentCenterEffect>,
    val undoEnds: List<AgentCenterUndoEnd>,
    val nextLookAtMs: Long?,
)

/** How an «Undo» of the chat's «Call translation» ended. */
enum class AgentCenterUndoEnd {
    /** The translation is off, or the assistant is gone. */
    Done,

    /** It couldn't be turned off, and may go on: that is said where it was tapped, and by this, as an error may be older. */
    Failed,

    /**
     * Nothing went wrong, and nothing is to be said: the person asked for something newer, their own word turned the translation on, the same
     * wish runs already, or the call is over.
     */
    Replaced,
}

/** A session's switch. */
enum class VoiceSwitch { Recording, Summary, Conversation }

/** What an assistant does in a call, one button each. */
enum class AssistantJob { Translation, Summary, Recording, Conversation }

/** A row of the sheet an error belongs to. */
enum class AgentCenterRow { MainJob, Translation, Recording, Summary, Remove }

/** A translation to turn on. */
sealed interface VoiceTranslationParams {
    data class ForLanguage(val language: String) : VoiceTranslationParams

    /** The private call's interpreter: exactly two languages, mine first. */
    data class Pocket(val pair: List<String>) : VoiceTranslationParams
}

/** What an add turns on. */
data class AgentCenterAttach(
    val translation: VoiceTranslationParams?,
    val isRecording: Boolean,
    val isSummary: Boolean,
    val isConversation: Boolean,
)

/** What «Try again» reads of now. */
data class TryAgainFacts(
    val isTranslationOn: Boolean,
    val isSummaryOn: Boolean,
    val isRecordingOn: Boolean,
    val isTalking: Boolean,
    /** The language my own assistant translates into now. */
    val ownLanguage: String?,
    val myLanguage: String,
)

/** Something a person asked for: for its spinner, and its end. */
sealed interface AgentCenterAction {
    data object Reload : AgentCenterAction

    data object JoinChecks : AgentCenterAction

    data class Attach(val agentId: String) : AgentCenterAction

    data class Remove(val sessionId: String) : AgentCenterAction

    data class Resume(val agentId: String) : AgentCenterAction

    data class RemoveFromChat(val agentUserId: String) : AgentCenterAction

    data class Switch(val sessionId: String, val control: VoiceSwitch) : AgentCenterAction

    data class Translation(val sessionId: String) : AgentCenterAction

    data class PocketSwitch(val sessionId: String) : AgentCenterAction

    /** «Undo» of the chat's «Call translation», from the tap to the end of its write. */
    data class UndoChatTranslation(val agentUserId: String) : AgentCenterAction
}

/** What the app starts for Rust. Those with a ticket are answered with [SpiralAgentCenter.answer], whatever came of them. */
sealed interface AgentCenterEffect {
    data class Request(val ticket: Long, val request: AgentCenterRequest) : AgentCenterEffect

    /** Stop it, and still answer it: with its answer if that came, else [AgentCenterAnswer.Cancelled]. */
    data class Cancel(val ticket: Long) : AgentCenterEffect

    /** This person's own client invites the agent (ADR-0017): [AgentCenterAnswer.Done]. */
    data class Invite(val ticket: Long, val agentUserId: String) : AgentCenterEffect

    /** This person's own client kicks the agent (ADR-0082): [AgentCenterAnswer.Kick]. */
    data class Kick(val ticket: Long, val agentUserId: String) : AgentCenterEffect

    /** [AgentCenterAnswer.Room]. */
    data class ReadRoom(val ticket: Long) : AgentCenterEffect

    /** The members' languages and the chat's translation tool, read again: [AgentCenterAnswer.Done]. */
    data class RefreshTranslationFacts(val ticket: Long) : AgentCenterEffect

    /** «Try again» on a failed move of the translation into my [language]: [SpiralAgentCenter.setTranslation] for it. */
    data class MoveTranslationToMyLanguage(val sessionId: String, val language: String) : AgentCenterEffect

    /** «Try again»: the job is toggled as a tap on its button does. */
    data class ToggleJob(val job: AssistantJob) : AgentCenterEffect

    /** The end of an [action]; not [isDone] means that nothing follows it, not that it failed. */
    data class Ended(val action: AgentCenterAction, val isDone: Boolean) : AgentCenterEffect
}

/** A request to the platform, under `/api/v1`. Answered with [AgentCenterAnswer.Http] unless said. The bodies are Rust's. */
sealed interface AgentCenterRequest {
    /** `GET /voice-sessions?limit=50`. */
    data object ListSessions : AgentCenterRequest

    /** `GET /voice-sessions/{id}/controls`. */
    data class ReadControls(val sessionId: String) : AgentCenterRequest

    /** `PUT /voice-sessions/{id}/controls/{control}`, through the app's waits on the platform's 503. */
    data class PutControl(val sessionId: String, val control: String, val body: String) : AgentCenterRequest

    /** `GET /voice-sessions/{id}`. */
    data class ReadProgress(val sessionId: String) : AgentCenterRequest

    /** `GET /agents/{id}/voice-sessions/join-check?room_id=`. */
    data class JoinCheck(val agentId: String) : AgentCenterRequest

    /** `POST /agents/{id}/voice-sessions`. */
    data class Attach(val agentId: String, val body: String) : AgentCenterRequest

    /** `DELETE /voice-sessions/{id}`. */
    data class End(val sessionId: String) : AgentCenterRequest

    /** `GET /agents/{id}/usage`. */
    data class ReadUsage(val agentId: String) : AgentCenterRequest

    /** [AgentCenterAnswer.OwnAgents]. */
    data object ListOwnAgents : AgentCenterRequest

    /** [AgentCenterAnswer.Catalog]; the kept catalog may answer. */
    data object ReadCatalog : AgentCenterRequest

    /** The app's own edit of the agent, `paused: false`: [AgentCenterAnswer.Resumed]. */
    data class Resume(val agentId: String) : AgentCenterRequest
}

/** What came of a ticket. */
sealed interface AgentCenterAnswer {
    /**
     * The answer as the server sent it, for Rust to read. [status] 0: none came. [retryAfterS]: the `Retry-After` header in seconds; null
     * without one, and for a date.
     */
    data class Http(val status: Int, val body: String, val retryAfterS: Int? = null) : AgentCenterAnswer

    /** My personal assistants, whatever their state; null when a step of the list failed. */
    data class OwnAgents(val agents: List<AgentCenterOwnAgent>?) : AgentCenterAnswer

    /** The voice catalog; null when there is none to give. */
    data class Catalog(val languages: List<VoiceLanguage>?) : AgentCenterAnswer

    /** The room as a read of it says; null when it couldn't be read, which isn't an empty one. */
    data class Room(val read: AgentCenterRoomRead?) : AgentCenterAnswer

    data class Done(val isOk: Boolean) : AgentCenterAnswer

    /**
     * A kick. Refused: the agent's [membership] read after the refusal, null when it couldn't be read or is none of Matrix's own. Whether
     * one already out counts as removed is Rust's.
     */
    data class Kick(val isOk: Boolean, val membership: RoomMembershipState? = null) : AgentCenterAnswer

    data class Resumed(val isOk: Boolean) : AgentCenterAnswer

    data object Cancelled : AgentCenterAnswer
}

/** The Matrix user IDs of who is in the room or invited, and whether I may remove others from it. */
data class AgentCenterRoomRead(val members: List<String>, val canKick: Boolean)

/** One of my agents as its card says. */
data class AgentCenterOwnAgent(
    val id: String,
    val userId: String,
    val displayName: String,
    val avatarUrl: String?,
    val lifecycleState: String,
)
