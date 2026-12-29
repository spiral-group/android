/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.ui.assistants

import io.element.android.features.spiralcall.impl.agentcenter.CallAssistantsState
import io.element.android.features.spiralcall.impl.ui.CallNames
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentStopReason
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatusFacts
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.spiral.strings.SpiralStrings

/** Rust's line on my assistant at one moment of the call: under its name in the sheet, and on its own page. */
internal class AssistantLine(
    private val state: CallAssistantsState,
    private val isRinging: Boolean,
    private val isAssistantPage: Boolean,
    private val nowMs: Long,
    private val rules: SpiralCallAgents,
    private val words: AssistantsWords,
) {
    /** It changes by itself then. */
    var nextLookAtMs: Long? = null
        private set

    /** Of [agent] when it is given, wherever mine stands. */
    fun status(agent: SpiralCallAgent? = null): AssistantStatus {
        val stage = if (agent != null) inCallFacts(agent) else stageFacts()
        return rules.status(AssistantStatusFacts(stage, isRinging, isPrivateCall = isAssistantPage, nowMs = nowMs))
            .also { nextLookAtMs = listOfNotNull(nextLookAtMs, it.nextLookAtMs).minOrNull() }
    }

    private fun stageFacts(): AssistantStatusFacts.Stage =
        when (val stage = state.stage) {
            OwnAssistantStage.Loading -> AssistantStatusFacts.Stage.Loading
            OwnAssistantStage.Unavailable -> AssistantStatusFacts.Stage.Unavailable
            OwnAssistantStage.NoAssistant -> AssistantStatusFacts.Stage.NoAssistant
            is OwnAssistantStage.NotInCall -> AssistantStatusFacts.Stage.NotInCall(
                isPaused = state.center.candidates.any { it.id == stage.agentId && it.isPaused },
            )
            is OwnAssistantStage.Joining -> {
                val joining = state.center.sessions.firstOrNull { it.sessionId == stage.sessionId }
                AssistantStatusFacts.Stage.Joining(
                    isEndRequested = joining?.isEnding == true,
                    startedAtMs = joining?.let { state.center.joinStartedAtMs[it.sessionId] },
                )
            }
            is OwnAssistantStage.InCall -> state.ownAgent?.let(::inCallFacts) ?: AssistantStatusFacts.Stage.Loading
        }

    private fun inCallFacts(agent: SpiralCallAgent): AssistantStatusFacts.Stage.InCall {
        val translation = state.sessionOf(agent.userId)?.translation
        return AssistantStatusFacts.Stage.InCall(
            shown = agent.shown,
            hasLimitPause = translation?.pause != null,
            isSyncing = translation?.isSyncing == true,
            hasNothingToTranslate = state.hasNothingToTranslate,
            isOwnerLeft = agent.stoppedReason == AgentStopReason.OwnerLeft,
        )
    }

    /**
     * The assistant's page (iOS question 383): its line as the sheet says it, and what the ring and the line can't. It is read of the
     * assistant in the call, by its own document, before the platform said that it is mine.
     */
    fun stage(myLanguage: String, names: CallNames): AssistantStageState {
        val agent = state.ownAgent ?: state.agents.firstOrNull()
        val controls = agent?.let { state.sessionOf(it.userId) } ?: state.ownSession
        val limit = state.center.limitStop?.let(words::limit)
        val isInterpreting = agent?.shown?.let { it.isTranslating && !it.isStandby } == true
        return AssistantStageState(
            // A limit in place of what it does, as on iOS: it says why it does nothing
            status = limit ?: status(agent).line?.takeUnless { it.isTheRings }?.let(words::status) ?: recording(agent),
            isLimit = limit != null,
            isNotDelivered = limit == null && agent?.shown?.event == AgentShown.Event.Failure,
            // The other's only: mine beside it would read as a choice
            interpretsInto = agent?.shown?.languages?.takeIf { isInterpreting }?.let { pair -> pair.firstOrNull { it != myLanguage } ?: pair.lastOrNull() }
                ?.let(names::label),
            isInterpreterPending = controls?.translation?.isSyncing == true,
            hasButton = state.center.isConfigured,
            // After a read that failed it opens the sheet, which says so and reads again
            isButtonEnabled = state.pocket != null || state.center.hasFinishedRead,
            isInCall = agent != null,
        )
    }

    /** Said when it is all that it does; beside a translation the head's REC says it. */
    private fun recording(agent: SpiralCallAgent?): SheetText? =
        SheetText.of(SpiralStrings.screen_native_call_agent_block_recording)
            .takeIf { (agent?.shown?.event as? AgentShown.Event.Idle)?.role == AgentShown.Role.Recording }

    /**
     * That it speaks, listens, waits or is on its way is its ring's to show, not a line's (operator, 2026-11-08, iOS `assistantPageLine`): the
     * line stays for a translation and for what went wrong.
     */
    private val AssistantStatus.Line.isTheRings: Boolean
        get() = when (this) {
            AssistantStatus.Line.Limit,
            AssistantStatus.Line.Paused,
            AssistantStatus.Line.Unavailable,
            AssistantStatus.Line.Starting,
            AssistantStatus.Line.NothingToTranslate,
            AssistantStatus.Line.Standby,
            AssistantStatus.Line.BothWays,
            is AssistantStatus.Line.Translating -> false
            AssistantStatus.Line.Talks,
            AssistantStatus.Line.Listening,
            AssistantStatus.Line.TakingNotes,
            AssistantStatus.Line.JoinsWhenAnswered,
            AssistantStatus.Line.Joining,
            AssistantStatus.Line.StillJoining,
            AssistantStatus.Line.NotInCall,
            AssistantStatus.Line.NoneOfYourOwn,
            AssistantStatus.Line.OwnerLeft,
            AssistantStatus.Line.Leaving -> true
        }
}
