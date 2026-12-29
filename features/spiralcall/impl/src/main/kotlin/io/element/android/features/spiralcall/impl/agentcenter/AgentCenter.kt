/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.agentcenter

import io.element.android.features.spiralcall.impl.registry.CallClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterUndoEnd
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenter
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The Agent Center of one call: it lives as long as the call, not its screens. What the person asks for is queued in the order asked and
 * shows in [snapshot]; what takes an [AgentCenterAsk] ends with one [AgentCenterCall.onEnded] of it. The call tells it what changed
 * ([settle] with every new roster of the call, [reload] when its assistants or their documents changed or the link is back, [look] on coming
 * back to the foreground) and that it is over ([stop]). Any thread; nothing here blocks.
 */
interface AgentCenter {
    val snapshot: StateFlow<AgentCenterSnapshot>

    fun reload(asked: AgentCenterAsk = AgentCenterAsk())

    fun refreshJoinChecks(asked: AgentCenterAsk = AgentCenterAsk())

    fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, asked: AgentCenterAsk = AgentCenterAsk())

    fun remove(sessionId: String, asked: AgentCenterAsk = AgentCenterAsk())

    fun resume(agentId: String, asked: AgentCenterAsk = AgentCenterAsk())

    fun removeFromChat(agentUserId: String, asked: AgentCenterAsk = AgentCenterAsk())

    fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, asked: AgentCenterAsk = AgentCenterAsk())

    fun setTranslation(sessionId: String, params: VoiceTranslationParams, asked: AgentCenterAsk = AgentCenterAsk())

    fun disableTranslation(sessionId: String, errorRow: AgentCenterRow = AgentCenterRow.Translation, asked: AgentCenterAsk = AgentCenterAsk())

    /** «Undo» of the chat's «Call translation» in [agentUserId], my assistant; what it waits for, and for how long, is Rust's. */
    fun undoChatTranslation(agentUserId: String, asked: AgentCenterAsk = AgentCenterAsk())

    fun switchToInterpreter(sessionId: String, pair: List<String>, asked: AgentCenterAsk = AgentCenterAsk())

    fun switchToTalk(sessionId: String, asked: AgentCenterAsk = AgentCenterAsk())

    /** Null when the sheet leaves the assistant's page. */
    fun pocketPairChanged(sessionId: String, pair: List<String>?)

    /** With every change of my language, before a translation of mine is moved to it. */
    fun myLanguageChanged(language: String)

    fun tryAgain(job: AssistantJob, facts: TryAgainFacts)

    /** Who is in the call now, of the call's last look. */
    fun settle(roster: SpiralCallRoster)

    fun clearError()

    fun look()

    /** The questions below answer null once the call is over. */
    suspend fun overrides(agentUserId: String): AgentOverrides?

    suspend fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean?

    suspend fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?): OwnAssistantStage?

    suspend fun translationBlock(
        roster: SpiralCallRoster,
        ownAgents: List<String>,
        ownShown: AgentShown?,
        pickedAgentId: String?,
    ): AgentTranslationBlock?

    /**
     * The call is over. The reads and the writes of the switches and the translation are cancelled; a removal, a kick, a resume, an invite
     * and an add already sent still reach the server. Everything after it is dropped, but the session a late add was answered with: a removal
     * still owed for it would take the assistant away again.
     */
    fun stop()
}

/**
 * Drives Rust's [SpiralAgentCenter]: gives it what happened, starts what it asks for, hands back the answers and shows its snapshot. Every
 * decision is Rust's.
 *
 * Its steps run one after another on [serial], so it needs no lock and no step runs inside another.
 *
 * What a ticket starts runs in the session's scope, not the call's: Rust says at [stop] what is cancelled, and the rest (the removal of an
 * assistant that records, above all) goes on without the call, until the sign-out.
 */
internal class DefaultAgentCenter(
    /** Closed here, when the call or the session ends. */
    private val core: SpiralAgentCenter,
    private val requests: AgentCenterRequests,
    private val owedEnds: OwedEnds,
    private val room: AgentCenterRoom,
    private val call: AgentCenterCall,
    private val sessionScope: CoroutineScope,
    /** Runs one thing at a time, in order, and not on the main thread. */
    private val serial: CoroutineDispatcher,
    private val clock: CallClock,
) : AgentCenter {
    /** The steps' own scope, not the session's: at a sign-out too the core hears [stop] and is closed. */
    private val steps = CoroutineScope(SupervisorJob() + serial)

    // From here on, on [serial] only
    private val running = HashMap<Long, Job>()
    private var timer: Job? = null

    /** What was asked and hasn't ended, in the order asked. */
    private val waiting = ArrayDeque<Pair<AgentCenterAsk, AgentCenterAction>>()

    /** The adds on their way: Rust hears their answers after the call too. */
    private val adds = HashSet<Long>()
    private var isStopped = false

    /** Who is in the call: an assistant in it is in the room too. */
    private val agentsInCall = MutableStateFlow(emptySet<String>())

    private val _snapshot = MutableStateFlow(core.snapshot())
    override val snapshot: StateFlow<AgentCenterSnapshot> = _snapshot.asStateFlow()

    init {
        // Undispatched, so that a session that is over already ends this too
        val signOut = sessionScope.launch(serial, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                stop()
            }
        }
        steps.coroutineContext.job.invokeOnCompletion { signOut.cancel() }
        // An assistant whose removal got through at last is seen to be gone
        steps.launch { owedEnds.answers.collect { reload() } }
    }

    override fun reload(asked: AgentCenterAsk) = ask(asked, AgentCenterAction.Reload) { core.reload(it) }

    override fun refreshJoinChecks(asked: AgentCenterAsk) = ask(asked, AgentCenterAction.JoinChecks) { core.refreshJoinChecks(it) }

    override fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Attach(agentId)) { core.attach(agentId, params, job, it) }

    override fun remove(sessionId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Remove(sessionId)) { core.remove(sessionId, it) }

    override fun resume(agentId: String, asked: AgentCenterAsk) = ask(asked, AgentCenterAction.Resume(agentId)) { core.resume(agentId, it) }

    override fun removeFromChat(agentUserId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.RemoveFromChat(agentUserId)) { core.removeFromChat(agentUserId, it) }

    override fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Switch(sessionId, control)) { core.setSwitch(sessionId, control, isEnabled, it) }

    override fun setTranslation(sessionId: String, params: VoiceTranslationParams, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Translation(sessionId)) { core.setTranslation(sessionId, params, it) }

    override fun disableTranslation(sessionId: String, errorRow: AgentCenterRow, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.Translation(sessionId)) { core.disableTranslation(sessionId, errorRow, it) }

    override fun undoChatTranslation(agentUserId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.UndoChatTranslation(agentUserId)) { core.undoChatTranslation(agentUserId, it) }

    override fun switchToInterpreter(sessionId: String, pair: List<String>, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.PocketSwitch(sessionId)) { core.switchToInterpreter(sessionId, pair, it) }

    override fun switchToTalk(sessionId: String, asked: AgentCenterAsk) =
        ask(asked, AgentCenterAction.PocketSwitch(sessionId)) { core.switchToTalk(sessionId, it) }

    override fun pocketPairChanged(sessionId: String, pair: List<String>?) = queue { core.pocketPairChanged(sessionId, pair) }

    override fun myLanguageChanged(language: String) = queue { core.myLanguageChanged(language) }

    override fun tryAgain(job: AssistantJob, facts: TryAgainFacts) = step { core.tryAgain(job, facts, it) }

    override fun settle(roster: SpiralCallRoster) = step {
        agentsInCall.value = roster.agents.toSet()
        core.settle(roster, it)
    }

    override fun clearError() = step { core.clearError() }

    override fun look() = step { core.look(it) }

    override suspend fun overrides(agentUserId: String): AgentOverrides? = question { core.overrides(agentUserId, clock.now()) }

    override suspend fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean? = question { core.switchWriteOut(sessionId, control) }

    override suspend fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?): OwnAssistantStage? =
        question { core.stage(roster, ownAgents, pickedAgentId) }

    override suspend fun translationBlock(
        roster: SpiralCallRoster,
        ownAgents: List<String>,
        ownShown: AgentShown?,
        pickedAgentId: String?,
    ): AgentTranslationBlock? = question { core.translationBlock(roster, ownAgents, ownShown, pickedAgentId) }

    override fun stop() = queue {
        take(core.stop())
        isStopped = true
        timer?.cancel()
        closeWithoutAdds()
    }

    /** What else still runs goes on in the session's scope; its answer finds nothing here. */
    private fun closeWithoutAdds() {
        if (!isStopped || adds.isNotEmpty()) return
        core.close()
        steps.cancel()
    }

    /**
     * Runs [block] after everything asked before it, until the call is over. What is queued when the core is closed never starts: a closed
     * core throws.
     */
    private fun queue(block: () -> Unit) {
        steps.launch { if (!isStopped) block() }
    }

    private fun step(block: (nowMs: Long) -> AgentCenterStep) = queue { take(block(clock.now())) }

    /** Asks for [action] with [block]; it ends as [asked]. */
    private fun ask(asked: AgentCenterAsk, action: AgentCenterAction, block: (nowMs: Long) -> AgentCenterStep) = queue {
        waiting += asked to action
        take(block(clock.now()), asked)
    }

    private suspend fun <T> question(block: () -> T): T? = withContext(serial) { if (isStopped) null else block() }

    /** In this order: a cancel comes before the request that replaces what it cancels, and a session used again before what is done in it. */
    private fun take(step: AgentCenterStep, asked: AgentCenterAsk? = null) {
        step.snapshot?.let { _snapshot.value = it }
        step.usedSessions.forEach(owedEnds::usedAgain)
        step.effects.forEach { perform(it, asked) }
        // Not by the error in the snapshot, which may be older
        repeat(step.undoEnds.count { it == AgentCenterUndoEnd.Failed }) { call.onUndoFailed() }
        lookAt(step.nextLookAtMs)
    }

    /** [asked]: what the step this is of was asked by, if anything. */
    private fun perform(effect: AgentCenterEffect, asked: AgentCenterAsk?) = when (effect) {
        is AgentCenterEffect.Request -> {
            if (effect.request is AgentCenterRequest.Attach) adds += effect.ticket
            start(effect.ticket, failed = effect.request.failed()) {
                requests.answer(effect.request, AssistantJoinWait(agentsInCall, assistantOf(effect.request)))
            }
        }
        is AgentCenterEffect.Cancel -> running[effect.ticket]?.cancel() ?: Unit
        is AgentCenterEffect.Invite -> start(effect.ticket, failed = NOT_DONE) { AgentCenterAnswer.Done(room.invite(effect.agentUserId)) }
        is AgentCenterEffect.Kick -> start(effect.ticket, failed = AgentCenterAnswer.Kick(isOk = false)) { room.kick(effect.agentUserId) }
        is AgentCenterEffect.ReadRoom -> start(effect.ticket, failed = AgentCenterAnswer.Room(null)) { AgentCenterAnswer.Room(room.read()) }
        is AgentCenterEffect.RefreshTranslationFacts -> start(effect.ticket, failed = NOT_DONE) { AgentCenterAnswer.Done(call.refreshTranslationFacts()) }
        is AgentCenterEffect.MoveTranslationToMyLanguage -> call.moveTranslationToMyLanguage(effect.sessionId, effect.language)
        is AgentCenterEffect.ToggleJob -> call.toggleJob(effect.job)
        is AgentCenterEffect.Ended -> end(effect, asked)
    }

    /** The assistant whose control a write is for, by the session as last read. */
    private fun assistantOf(request: AgentCenterRequest): String? = (request as? AgentCenterRequest.PutControl)?.let { write ->
        _snapshot.value.sessions.firstOrNull { it.sessionId == write.sessionId }?.agentUserId
    }

    /**
     * An end in the step an ask returned is that ask's, though an earlier one of the same action may still wait: Rust drops a second tap at
     * once. Any other is the oldest's: Rust runs what it kept of one action one after another.
     */
    private fun end(effect: AgentCenterEffect.Ended, asked: AgentCenterAsk?) {
        val ended = waiting.firstOrNull { it.first == asked && it.second == effect.action }
            ?: waiting.firstOrNull { it.second == effect.action }
            ?: return
        waiting.remove(ended)
        call.onEnded(ended.first, effect.action, effect.isDone)
    }

    /** Undispatched: started in the step's order, and one cancelled right away is answered too. [failed] answers for [work] that throws. */
    private fun start(ticket: Long, failed: AgentCenterAnswer, work: suspend () -> AgentCenterAnswer) {
        val job = sessionScope.launch(serial, CoroutineStart.UNDISPATCHED) {
            val answer = try {
                work()
            } catch (_: CancellationException) {
                AgentCenterAnswer.Cancelled
            } catch (e: Exception) {
                // The class only: a message can name people and rooms
                Timber.w("Agent Center: what was asked for broke: %s", e.javaClass.simpleName)
                failed
            }
            // Queued apart from this coroutine, which may be cancelled: the ticket is answered whatever came of it
            steps.launch {
                running.remove(ticket)
                val isAdd = adds.remove(ticket)
                if (!isStopped || isAdd) take(core.answer(ticket, answer, clock.now()))
                closeWithoutAdds()
            }
        }
        running[ticket] = job
    }

    /** The one timer, in place of the last step's. A time already past is looked at now, after what is queued. */
    private fun lookAt(atMs: Long?) {
        timer?.cancel()
        timer = atMs?.let {
            steps.launch {
                delay(it - clock.now())
                look()
            }
        }
    }
}

private val NOT_DONE = AgentCenterAnswer.Done(isOk = false)
