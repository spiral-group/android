/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.test.spiral.calls

import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentStopReason
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.calls.AgentPill
import io.element.android.libraries.matrix.api.spiral.calls.AgentPillFacts
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockButton
import io.element.android.libraries.matrix.api.spiral.calls.AssistantDockFacts
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatus
import io.element.android.libraries.matrix.api.spiral.calls.AssistantStatusFacts
import io.element.android.libraries.matrix.api.spiral.calls.RecordingCover
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgent
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallAgents
import io.element.android.libraries.matrix.api.spiral.calls.TranslationAction
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionAnswer
import io.element.android.libraries.matrix.api.spiral.calls.TranslationActionFacts

/**
 * Rust's answers as the test gives them; the docks asked for are kept. By default a pill that names its assistant, and buttons that are what
 * the facts say of each.
 */
class FakeSpiralCallAgents(
    var pill: (AgentPillFacts) -> AgentPill = {
        AgentPill(AgentPill.Slot.Avatar, AgentPill.Line.Identity, isCritical = false, chip = null, spokenLanguages = null)
    },
    var status: (AssistantStatusFacts) -> AssistantStatus = { AssistantStatus(AssistantStatus.Line.Listening, isCritical = false, nextLookAtMs = null) },
    var translationAction: (TranslationActionFacts) -> TranslationActionAnswer = { facts ->
        val action = when (facts.stage) {
            TranslationActionFacts.Stage.InCall -> if (facts.isTranslationOn) TranslationAction.Stop else TranslationAction.Start(facts.isAlone)
            TranslationActionFacts.Stage.NotInCall -> TranslationAction.Start(facts.isAlone)
            TranslationActionFacts.Stage.Other -> null
        }
        TranslationActionAnswer(action, pendingJob = facts.questionJob)
    },
    var owner: (agentUserId: String, people: List<String>) -> String? = { _, _ -> null },
) : SpiralCallAgents {
    val docks = mutableListOf<AssistantDockFacts>()

    override fun pill(facts: AgentPillFacts): AgentPill = pill.invoke(facts)

    override fun status(facts: AssistantStatusFacts): AssistantStatus = status.invoke(facts)

    override fun translationAction(facts: TranslationActionFacts): TranslationActionAnswer = translationAction.invoke(facts)

    override fun dock(facts: AssistantDockFacts): List<AssistantDockButton> {
        docks += facts
        return AssistantJob.entries.map { job ->
            aDockButton(
                job = job,
                isOn = when (job) {
                    AssistantJob.Translation -> facts.isTranslating
                    AssistantJob.Summary -> facts.isTakingNotes
                    AssistantJob.Recording -> facts.isRecording
                    AssistantJob.Conversation -> facts.isTalking
                },
                isBusy = job in facts.busy,
                isRefused = job == facts.refused,
                isPending = job == facts.pending,
            )
        }
    }

    override fun isListRead(isAvailable: Boolean, isConfigured: Boolean, hasFinishedRead: Boolean): Boolean = isAvailable || !isConfigured || hasFinishedRead

    override fun owner(agentUserId: String, people: List<String>): String? = owner.invoke(agentUserId, people)
}

fun aDockButton(
    job: AssistantJob,
    isOn: Boolean = false,
    isEnabled: Boolean = true,
    isBusy: Boolean = false,
    takesTapsWhileBusy: Boolean = false,
    isRefused: Boolean = false,
    isPending: Boolean = false,
    cover: RecordingCover.Phase? = null,
) = AssistantDockButton(job, isOn, isEnabled, isBusy, takesTapsWhileBusy, isRefused, isPending, cover)

fun anAgentShown(
    presence: AgentShown.Presence = AgentShown.Presence.Present,
    event: AgentShown.Event = AgentShown.Event.Idle(role = null, languages = emptyList()),
    languages: List<String> = emptyList(),
    isRecording: Boolean = false,
    isSummaryArmed: Boolean = false,
    isConversationActive: Boolean = false,
    isPaused: Boolean = false,
    isStandby: Boolean = false,
) = AgentShown(
    presence = presence,
    event = event,
    languages = languages,
    style = null,
    isRecording = isRecording,
    isSummaryArmed = isSummaryArmed,
    isConversationActive = isConversationActive,
    isPaused = isPaused,
    isStandby = isStandby,
    isAiring = false,
    isTranslating = languages.isNotEmpty(),
)

fun aCallAgent(
    userId: String,
    isOwn: Boolean = false,
    shown: AgentShown = anAgentShown(),
    owner: String? = null,
    stoppedReason: AgentStopReason? = null,
    translatesMeInto: List<String> = emptyList(),
    isTranslationFromTool: Boolean = false,
) = SpiralCallAgent(userId, isOwn, shown, owner, stoppedReason, translatesMeInto, isTranslationFromTool)
