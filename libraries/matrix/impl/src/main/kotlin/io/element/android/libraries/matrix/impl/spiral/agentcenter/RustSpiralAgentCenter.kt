/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.agentcenter

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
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
import io.element.android.libraries.matrix.impl.spiral.calls.toRust
import org.matrix.rustcomponents.sdk.SpiralAgentCenterConfig
import org.matrix.rustcomponents.sdk.SpiralAgentCenterInterface
import org.matrix.rustcomponents.sdk.spiralAgentCenterStartFailure
import org.matrix.rustcomponents.sdk.SpiralAgentCenter as RustCenter
import org.matrix.rustcomponents.sdk.SpiralOwedEnds as RustOwedEnds

@ContributesBinding(AppScope::class)
class RustSpiralAgentCenters : SpiralAgentCenters {
    override fun create(roomId: RoomId, isConfigured: Boolean): SpiralAgentCenter {
        val center = RustCenter(SpiralAgentCenterConfig(roomId = roomId.value, isConfigured = isConfigured))
        return RustSpiralAgentCenter(center, closeCenter = center::close)
    }

    override fun owedEnds(stored: String?, clock: OwedEndsClock): SpiralOwedEnds {
        val ends = RustOwedEnds(stored, clock.toRust())
        return RustSpiralOwedEnds(ends, closeEnds = ends::close)
    }

    override fun startFailure(candidate: AgentCenterCandidate, failure: AgentJoinFailure?, check: AgentJoinCheck?): AgentJoinFailure? =
        spiralAgentCenterStartFailure(candidate.toRust(), failure?.toRust(), check?.toRust())?.map()
}

/** Rust's `SpiralAgentCenter` (SDK spiral.9) with the app's types, case for case, and nothing else. */
internal class RustSpiralAgentCenter(
    private val center: SpiralAgentCenterInterface,
    private val closeCenter: () -> Unit,
) : SpiralAgentCenter {
    override fun reload(nowMs: Long): AgentCenterStep = center.reload(nowMs.toRustTime()).map()

    override fun refreshJoinChecks(nowMs: Long): AgentCenterStep = center.refreshJoinChecks(nowMs.toRustTime()).map()

    override fun attach(agentId: String, params: AgentCenterAttach, job: AssistantJob?, nowMs: Long): AgentCenterStep =
        center.attach(agentId, params.toRust(), job?.toRust(), nowMs.toRustTime()).map()

    override fun remove(sessionId: String, nowMs: Long): AgentCenterStep = center.remove(sessionId, nowMs.toRustTime()).map()

    override fun resume(agentId: String, nowMs: Long): AgentCenterStep = center.resume(agentId, nowMs.toRustTime()).map()

    override fun removeFromChat(agentUserId: String, nowMs: Long): AgentCenterStep = center.removeFromChat(agentUserId, nowMs.toRustTime()).map()

    override fun setSwitch(sessionId: String, control: VoiceSwitch, isEnabled: Boolean, nowMs: Long): AgentCenterStep =
        center.setSwitch(sessionId, control.toRust(), isEnabled, nowMs.toRustTime()).map()

    override fun setTranslation(sessionId: String, params: VoiceTranslationParams, nowMs: Long): AgentCenterStep =
        center.setTranslation(sessionId, params.toRust(), nowMs.toRustTime()).map()

    override fun disableTranslation(sessionId: String, errorRow: AgentCenterRow, nowMs: Long): AgentCenterStep =
        center.disableTranslation(sessionId, errorRow.toRust(), nowMs.toRustTime()).map()

    override fun undoChatTranslation(agentUserId: String, nowMs: Long): AgentCenterStep =
        center.undoChatTranslation(agentUserId, nowMs.toRustTime()).map()

    override fun switchToInterpreter(sessionId: String, pair: List<String>, nowMs: Long): AgentCenterStep =
        center.switchToInterpreter(sessionId, pair, nowMs.toRustTime()).map()

    override fun switchToTalk(sessionId: String, nowMs: Long): AgentCenterStep = center.switchToTalk(sessionId, nowMs.toRustTime()).map()

    override fun pocketPairChanged(sessionId: String, pair: List<String>?) = center.pocketPairChanged(sessionId, pair)

    override fun myLanguageChanged(language: String) = center.myLanguageChanged(language)

    override fun tryAgain(job: AssistantJob, facts: TryAgainFacts, nowMs: Long): AgentCenterStep =
        center.tryAgain(job.toRust(), facts.toRust(), nowMs.toRustTime()).map()

    override fun settle(roster: SpiralCallRoster, nowMs: Long): AgentCenterStep = center.settle(roster.toRust(), nowMs.toRustTime()).map()

    override fun clearError(): AgentCenterStep = center.clearError().map()

    override fun look(nowMs: Long): AgentCenterStep = center.look(nowMs.toRustTime()).map()

    override fun stop(): AgentCenterStep = center.stop().map()

    override fun answer(ticket: Long, answer: AgentCenterAnswer, nowMs: Long): AgentCenterStep =
        center.answer(ticket.toULong(), answer.toRust(), nowMs.toRustTime()).map()

    override fun snapshot(): AgentCenterSnapshot = center.snapshot().map()

    override fun overrides(agentUserId: String, nowMs: Long): AgentOverrides = center.overrides(agentUserId, nowMs.toRustTime()).map()

    override fun switchWriteOut(sessionId: String, control: VoiceSwitch): Boolean? = center.switchWriteOut(sessionId, control.toRust())

    override fun stage(roster: SpiralCallRoster, ownAgents: List<String>, pickedAgentId: String?): OwnAssistantStage =
        center.stage(roster.toRust(), ownAgents, pickedAgentId).map()

    override fun translationBlock(
        roster: SpiralCallRoster,
        ownAgents: List<String>,
        ownShown: AgentShown?,
        pickedAgentId: String?,
    ): AgentTranslationBlock? = center.translationBlock(roster.toRust(), ownAgents, ownShown?.toRust(), pickedAgentId)?.map()

    override fun close() = closeCenter()
}

/** A monotonic clock starts at 0 and only grows. */
private fun Long.toRustTime(): ULong = coerceAtLeast(0).toULong()
