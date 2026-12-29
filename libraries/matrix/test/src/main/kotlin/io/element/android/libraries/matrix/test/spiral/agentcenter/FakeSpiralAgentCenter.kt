/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.agentcenter

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterUndoEnd
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinCheck
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwedEndsClock
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenter
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralAgentCenters
import io.element.android.libraries.matrix.api.spiral.agentcenter.SpiralOwedEnds
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRoster

class FakeSpiralAgentCenters(
    private val center: (RoomId, Boolean) -> SpiralAgentCenter = { _, _ -> FakeSpiralAgentCenter() },
    private val startFailureLambda: (AgentCenterCandidate, AgentJoinFailure?, AgentJoinCheck?) -> AgentJoinFailure? = { _, failure, _ -> failure },
    private val owedEnds: (stored: String?, OwedEndsClock) -> SpiralOwedEnds = { _, _ -> error("nothing is owed here") },
) : SpiralAgentCenters {
    override fun create(roomId: RoomId, isConfigured: Boolean): SpiralAgentCenter = center(roomId, isConfigured)

    override fun owedEnds(stored: String?, clock: OwedEndsClock): SpiralOwedEnds = owedEnds.invoke(stored, clock)

    override fun startFailure(candidate: AgentCenterCandidate, failure: AgentJoinFailure?, check: AgentJoinCheck?): AgentJoinFailure? =
        startFailureLambda(candidate, failure, check)
}

/**
 * Rust's Agent Center as a script: [onCall] says what each call gives back, [calls] what was called. As the real one it throws once it is
 * closed, and it throws on a call from inside another, which Rust forbids.
 */
class FakeSpiralAgentCenter(
    private val onCall: (Call) -> AgentCenterStep = { aStep() },
) : SpiralAgentCenter {
    /** A call by its method's name, with its arguments but the time. */
    data class Call(val name: String, val arguments: List<Any?>, val nowMs: Long?)

    val calls = mutableListOf<Call>()
    val answers: List<Pair<Any?, Any?>> get() = calls.filter { it.name == "answer" }.map { it.arguments[0] to it.arguments[1] }
    var isClosed = false
        private set
    private var isInCall = false

    private fun <T> called(name: String, vararg arguments: Any?, nowMs: Long? = null, result: (Call) -> T): T {
        check(!isClosed) { "$name on a closed Agent Center" }
        check(!isInCall) { "$name from inside another call" }
        isInCall = true
        return try {
            result(Call(name, arguments.toList(), nowMs).also { calls += it })
        } finally {
            isInCall = false
        }
    }

    private fun step(name: String, vararg arguments: Any?, nowMs: Long? = null) = called(name, *arguments, nowMs = nowMs, result = onCall)

    override fun reload(nowMs: Long) = step("reload", nowMs = nowMs)
    override fun refreshJoinChecks(nowMs: Long) = step("refreshJoinChecks", nowMs = nowMs)
    override fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, nowMs: Long) = step("attach", agentId, params, job, nowMs = nowMs)
    override fun remove(sessionId: String, nowMs: Long) = step("remove", sessionId, nowMs = nowMs)
    override fun resume(agentId: String, nowMs: Long) = step("resume", agentId, nowMs = nowMs)
    override fun removeFromChat(agentUserId: String, nowMs: Long) = step("removeFromChat", agentUserId, nowMs = nowMs)
    override fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, nowMs: Long) =
        step("setSwitch", sessionId, control, isEnabled, nowMs = nowMs)

    override fun setTranslation(sessionId: String, params: VoiceTranslationParams, nowMs: Long) =
        step("setTranslation", sessionId, params, nowMs = nowMs)

    override fun disableTranslation(sessionId: String, errorRow: AgentCenterRow, nowMs: Long) =
        step("disableTranslation", sessionId, errorRow, nowMs = nowMs)

    override fun undoChatTranslation(agentUserId: String, nowMs: Long) = step("undoChatTranslation", agentUserId, nowMs = nowMs)

    override fun switchToInterpreter(sessionId: String, pair: List<String>, nowMs: Long) =
        step("switchToInterpreter", sessionId, pair, nowMs = nowMs)

    override fun switchToTalk(sessionId: String, nowMs: Long) = step("switchToTalk", sessionId, nowMs = nowMs)
    override fun pocketPairChanged(sessionId: String, pair: List<String>?) = called("pocketPairChanged", sessionId, pair) {}
    override fun myLanguageChanged(language: String) = called("myLanguageChanged", language) {}
    override fun tryAgain(job: AssistantJob, facts: TryAgainFacts, nowMs: Long) = step("tryAgain", job, facts, nowMs = nowMs)
    override fun settle(roster: SpiralCallRoster, nowMs: Long) = step("settle", roster, nowMs = nowMs)
    override fun clearError() = step("clearError")
    override fun look(nowMs: Long) = step("look", nowMs = nowMs)
    override fun stop() = step("stop")
    override fun answer(ticket: Long, answer: AgentCenterAnswer, nowMs: Long) = step("answer", ticket, answer, nowMs = nowMs)
    override fun snapshot() = called("snapshot") { anAgentCenterSnapshot() }

    override fun overrides(agentUserId: String, nowMs: Long) = called("overrides", agentUserId, nowMs = nowMs) {
        AgentOverrides(languages = null, isRecording = true, isSummary = null, isConversation = null, isLeaving = false)
    }

    override fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean? = called("switchWriteOut", sessionId, control) { true }

    override fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?): OwnAssistantStage =
        called("stage", roster, ownAgents, pickedAgentId) { OwnAssistantStage.NoAssistant }

    override fun translationBlock(
        roster: SpiralCallRoster,
        ownAgents: List<String>,
        ownShown: AgentShown?,
        pickedAgentId: String?,
    ): AgentTranslationBlock? = called("translationBlock", roster, ownAgents, ownShown, pickedAgentId) { AgentTranslationBlock.NoAssistant }

    override fun close() {
        isClosed = true
    }
}

fun aStep(
    vararg effects: AgentCenterEffect,
    snapshot: AgentCenterSnapshot? = null,
    nextLookAtMs: Long? = null,
    usedSessions: List<String> = emptyList(),
    undoEnds: List<AgentCenterUndoEnd> = emptyList(),
) = AgentCenterStep(snapshot, usedSessions, effects.toList(), undoEnds, nextLookAtMs)

fun anAgentCenterSnapshot(
    isConfigured: Boolean = true,
    isLoading: Boolean = false,
) = AgentCenterSnapshot(
    isConfigured = isConfigured,
    isAvailable = false,
    isLoading = isLoading,
    hasFinishedRead = false,
    sessions = emptyList(),
    candidates = emptyList(),
    availableLanguages = emptyList(),
    lastError = null,
    lastErrorScope = AgentCenterErrorScope.Global,
    ownAgentUserIds = emptyList(),
    isOwnAgentsRead = false,
    joinChecks = emptyMap(),
    joinChecksAsked = emptyList(),
    isCheckingJoins = false,
    joinFailures = emptyMap(),
    joinStartedAtMs = emptyMap(),
    acceptedAttaches = emptyList(),
    canRemoveOthersFromChat = false,
    limitStop = null,
    ownerWrites = emptyList(),
    recordingRefusal = null,
    actionsInFlight = emptyList(),
    switchingJob = null,
)
