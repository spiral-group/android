/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.calls

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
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
import io.element.android.libraries.matrix.impl.spiral.agentcenter.map
import io.element.android.libraries.matrix.impl.spiral.agentcenter.toRust
import org.matrix.rustcomponents.sdk.SpiralAgentAiring
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStage
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStatusFacts
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStatusLine
import org.matrix.rustcomponents.sdk.SpiralAgentEvent
import org.matrix.rustcomponents.sdk.SpiralAgentLive
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralAgentPillFacts
import org.matrix.rustcomponents.sdk.SpiralAgentPresence
import org.matrix.rustcomponents.sdk.SpiralAgentRole
import org.matrix.rustcomponents.sdk.SpiralAgentShown
import org.matrix.rustcomponents.sdk.SpiralCoversMe
import org.matrix.rustcomponents.sdk.SpiralDockFacts
import org.matrix.rustcomponents.sdk.SpiralFailedDelivery
import org.matrix.rustcomponents.sdk.SpiralPillChip
import org.matrix.rustcomponents.sdk.SpiralPillLine
import org.matrix.rustcomponents.sdk.SpiralPillSlot
import org.matrix.rustcomponents.sdk.SpiralRecordingCover
import org.matrix.rustcomponents.sdk.SpiralRecordingCoverPhase
import org.matrix.rustcomponents.sdk.SpiralTranslationAction
import org.matrix.rustcomponents.sdk.SpiralTranslationActionFacts
import org.matrix.rustcomponents.sdk.SpiralTranslationActionStage
import org.matrix.rustcomponents.sdk.SpiralTranslationBlock
import org.matrix.rustcomponents.sdk.spiralAgentCenterAssistantsRead
import org.matrix.rustcomponents.sdk.spiralAgentCenterStatus
import org.matrix.rustcomponents.sdk.spiralAgentCenterTranslationAction
import org.matrix.rustcomponents.sdk.spiralCallAgentPill
import org.matrix.rustcomponents.sdk.spiralCallAssistantDock
import org.matrix.rustcomponents.sdk.spiralCallAssistantOwner

/** The SDK's functions one to one; what they decide is checked on the vectors, on a device (`SpiralCallPresentationVectorsTest`). */
@ContributesBinding(AppScope::class)
class RustSpiralCallAgents : SpiralCallAgents {
    override fun pill(facts: AgentPillFacts): AgentPill {
        val pill = spiralCallAgentPill(
            SpiralAgentPillFacts(
                event = facts.event.toRust(),
                isLeaving = facts.isLeaving,
                isTakingNotes = facts.isTakingNotes,
                failedDelivery = when (facts.failedDelivery) {
                    AgentPillFacts.FailedDelivery.Summary -> SpiralFailedDelivery.SUMMARY
                    AgentPillFacts.FailedDelivery.Recording -> SpiralFailedDelivery.RECORDING
                    null -> null
                },
                joinsWhenAnswered = facts.joinsWhenAnswered,
            )
        )
        return AgentPill(pill.slot.map(), pill.line.map(), pill.isCritical, pill.chip?.map(), pill.spokenLanguages)
    }

    override fun status(facts: AssistantStatusFacts): AssistantStatus {
        val status = spiralAgentCenterStatus(
            SpiralAgentCenterStatusFacts(facts.stage.toRust(), facts.isRinging, isAssistantPage = facts.isPrivateCall, facts.nowMs.toRustMs())
        )
        return AssistantStatus(status.line?.map(), status.isCritical, status.nextLookAtMs?.toLong())
    }

    override fun translationAction(facts: TranslationActionFacts): TranslationActionAnswer {
        val answer = spiralAgentCenterTranslationAction(
            SpiralTranslationActionFacts(
                stage = when (facts.stage) {
                    TranslationActionFacts.Stage.InCall -> SpiralTranslationActionStage.IN_CALL
                    TranslationActionFacts.Stage.NotInCall -> SpiralTranslationActionStage.NOT_IN_CALL
                    TranslationActionFacts.Stage.Other -> SpiralTranslationActionStage.OTHER
                },
                isAssistantPage = facts.isPrivateCall,
                isTranslationOn = facts.isTranslationOn,
                hasControl = facts.hasControl,
                isPresent = facts.isPresent,
                pickedLanguage = facts.pickedLanguage,
                translationLanguage = facts.translationLanguage,
                isAlone = facts.isAlone,
                isStarting = facts.isStarting,
                questionJob = facts.questionJob?.toRust(),
                isStartOffered = facts.isStartOffered,
            )
        )
        val action = when (val action = answer.action) {
            is SpiralTranslationAction.Start -> TranslationAction.Start(isAlone = action.disabled != null)
            SpiralTranslationAction.Stop -> TranslationAction.Stop
            is SpiralTranslationAction.TranslateInto -> TranslationAction.TranslateInto(action.language)
            null -> null
        }
        return TranslationActionAnswer(action, answer.pendingJob?.map())
    }

    override fun dock(facts: AssistantDockFacts): List<AssistantDockButton> = spiralCallAssistantDock(
        SpiralDockFacts(
            isTranslating = facts.isTranslating,
            isTakingNotes = facts.isTakingNotes,
            isRecording = facts.isRecording,
            isTalking = facts.isTalking,
            isRecordingStopped = facts.isRecordingStopped,
            busy = facts.busy.map { it.toRust() },
            busyTakesTaps = facts.doesBusyTakeTaps,
            refused = facts.refused?.toRust(),
            pending = facts.pending?.toRust(),
            block = facts.block?.toRust(),
            isTranslationSyncing = facts.isTranslationSyncing,
            isTalkUnavailable = facts.isTalkUnavailable,
            isReadOnly = facts.isReadOnly,
            switchesTalkAndTranslation = facts.switchesTalkAndTranslation,
            recordingCover = facts.recordingCover?.toRust(),
        )
    ).map {
        AssistantDockButton(it.job.map(), it.isOn, it.isEnabled, it.isBusy, it.takesTapsWhileBusy, it.isRefused, it.isPending, it.cover?.map())
    }

    override fun isListRead(isAvailable: Boolean, isConfigured: Boolean, hasFinishedRead: Boolean): Boolean =
        spiralAgentCenterAssistantsRead(isAvailable, isConfigured, hasFinishedRead)

    override fun owner(agentUserId: String, people: List<String>): String? = spiralCallAssistantOwner(agentUserId, people)
}

/** [live] with what is shown of the agent. */
internal fun spiralCallAgent(userId: String, isOwn: Boolean, live: SpiralAgentLive, shown: SpiralAgentShown) = SpiralCallAgent(
    userId = userId,
    isOwn = isOwn,
    shown = shown.map(),
    owner = live.owner,
    stoppedReason = live.stoppedReason?.map(),
    translatesMeInto = when (val covers = live.coversMe) {
        is SpiralCoversMe.Live -> covers.languages
        is SpiralCoversMe.Interpreter -> covers.languages
        null -> emptyList()
    },
    isTranslationFromTool = live.isFromTool,
)

internal fun AgentOverrides?.toRustOverrides() = SpiralAgentOverrides(
    languages = this?.languages,
    recording = this?.isRecording,
    summary = this?.isSummary,
    conversation = this?.isConversation,
    isLeaving = this?.isLeaving == true,
)

internal fun AgentTranslationBlock.toRust(): SpiralTranslationBlock = when (this) {
    AgentTranslationBlock.NoAssistant -> SpiralTranslationBlock.NO_ASSISTANT
    AgentTranslationBlock.AiConsentOwner -> SpiralTranslationBlock.AI_CONSENT_OWNER
    AgentTranslationBlock.AiConsentRoom -> SpiralTranslationBlock.AI_CONSENT_ROOM
    AgentTranslationBlock.Paused -> SpiralTranslationBlock.PAUSED
    AgentTranslationBlock.Limit -> SpiralTranslationBlock.LIMIT
    AgentTranslationBlock.TranslationPaused -> SpiralTranslationBlock.TRANSLATION_PAUSED
    AgentTranslationBlock.Talking -> SpiralTranslationBlock.TALKING
}

private fun SpiralAgentShown.map() = AgentShown(
    presence = when (presence) {
        SpiralAgentPresence.PRESENT -> AgentShown.Presence.Present
        SpiralAgentPresence.WAITING -> AgentShown.Presence.Waiting
        SpiralAgentPresence.LEAVING -> AgentShown.Presence.Leaving
    },
    event = when (val event = event) {
        SpiralAgentEvent.Failure -> AgentShown.Event.Failure
        is SpiralAgentEvent.Airing -> when (val airing = event.airing) {
            is SpiralAgentAiring.Translation -> AgentShown.Event.AiringTranslation(airing.languages)
            SpiralAgentAiring.Conversation -> AgentShown.Event.AiringConversation
        }
        SpiralAgentEvent.Paused -> AgentShown.Event.Paused
        SpiralAgentEvent.Original -> AgentShown.Event.Original
        is SpiralAgentEvent.Idle -> AgentShown.Event.Idle(event.role?.map(), event.languages)
    },
    languages = languages,
    style = style?.map(),
    isRecording = isRecording,
    isSummaryArmed = isSummaryArmed,
    isConversationActive = isConversationActive,
    isPaused = isPaused,
    isStandby = isStandby,
    isAiring = isAiring,
    isTranslating = isTranslating,
)

private fun SpiralAgentRole.map(): AgentShown.Role = when (this) {
    SpiralAgentRole.CONVERSATION -> AgentShown.Role.Conversation
    SpiralAgentRole.RECORDING -> AgentShown.Role.Recording
    SpiralAgentRole.SUMMARY -> AgentShown.Role.Summary
    SpiralAgentRole.WAITING -> AgentShown.Role.Waiting
    SpiralAgentRole.WAITING_FOR_PEOPLE -> AgentShown.Role.WaitingForPeople
}

private fun SpiralPillSlot.map(): AgentPill.Slot = when (this) {
    is SpiralPillSlot.Avatar -> if (isDimmed) AgentPill.Slot.DimmedAvatar else AgentPill.Slot.Avatar
    SpiralPillSlot.Failure -> AgentPill.Slot.Failure
    SpiralPillSlot.Paused -> AgentPill.Slot.Paused
}

private fun SpiralPillLine.map(): AgentPill.Line = when (this) {
    SpiralPillLine.JOINS_WHEN_ANSWERED -> AgentPill.Line.JoinsWhenAnswered
    SpiralPillLine.LEAVING -> AgentPill.Line.Leaving
    SpiralPillLine.SUMMARY_NOT_SENT -> AgentPill.Line.SummaryNotSent
    SpiralPillLine.RECORDING_NOT_SAVED -> AgentPill.Line.RecordingNotSaved
    SpiralPillLine.TRANSLATING -> AgentPill.Line.Translating
    SpiralPillLine.TRANSLATION_PAUSED -> AgentPill.Line.TranslationPaused
    SpiralPillLine.ORIGINAL_VOICE -> AgentPill.Line.OriginalVoice
    SpiralPillLine.LISTENING -> AgentPill.Line.Listening
    SpiralPillLine.TAKING_NOTES -> AgentPill.Line.TakingNotes
    SpiralPillLine.IDENTITY -> AgentPill.Line.Identity
}

private fun SpiralPillChip.map(): AgentPill.Chip = when (this) {
    SpiralPillChip.Listening -> AgentPill.Chip.Listening
    is SpiralPillChip.Translation -> AgentPill.Chip.Translation(codes, more.toInt())
    SpiralPillChip.OriginalVoice -> AgentPill.Chip.OriginalVoice
    SpiralPillChip.Notes -> AgentPill.Chip.Notes
}

private fun AssistantStatusFacts.Stage.toRust(): SpiralAgentCenterStage = when (this) {
    AssistantStatusFacts.Stage.Loading -> SpiralAgentCenterStage.Loading
    AssistantStatusFacts.Stage.Unavailable -> SpiralAgentCenterStage.Unavailable
    AssistantStatusFacts.Stage.NoAssistant -> SpiralAgentCenterStage.NoAssistant
    is AssistantStatusFacts.Stage.NotInCall -> SpiralAgentCenterStage.NotInCall(isPaused)
    is AssistantStatusFacts.Stage.Joining -> SpiralAgentCenterStage.Joining(isEndRequested, startedAtMs?.toRustMs())
    is AssistantStatusFacts.Stage.InCall ->
        SpiralAgentCenterStage.InCall(shown.toRust(), hasLimitPause, isSyncing, isNothingToTranslate = hasNothingToTranslate, isOwnerLeft = isOwnerLeft)
}

private fun SpiralAgentCenterStatusLine.map(): AssistantStatus.Line = when (this) {
    SpiralAgentCenterStatusLine.Unavailable -> AssistantStatus.Line.Unavailable
    SpiralAgentCenterStatusLine.NoneOfYourOwn -> AssistantStatus.Line.NoneOfYourOwn
    SpiralAgentCenterStatusLine.Paused -> AssistantStatus.Line.Paused
    SpiralAgentCenterStatusLine.NotInCall -> AssistantStatus.Line.NotInCall
    SpiralAgentCenterStatusLine.Leaving -> AssistantStatus.Line.Leaving
    SpiralAgentCenterStatusLine.JoinsWhenAnswered -> AssistantStatus.Line.JoinsWhenAnswered
    SpiralAgentCenterStatusLine.Joining -> AssistantStatus.Line.Joining
    SpiralAgentCenterStatusLine.StillJoining -> AssistantStatus.Line.StillJoining
    SpiralAgentCenterStatusLine.Limit -> AssistantStatus.Line.Limit
    SpiralAgentCenterStatusLine.Starting -> AssistantStatus.Line.Starting
    SpiralAgentCenterStatusLine.NothingToTranslate -> AssistantStatus.Line.NothingToTranslate
    SpiralAgentCenterStatusLine.Standby -> AssistantStatus.Line.Standby
    SpiralAgentCenterStatusLine.BothWays -> AssistantStatus.Line.BothWays
    SpiralAgentCenterStatusLine.OwnerLeft -> AssistantStatus.Line.OwnerLeft
    is SpiralAgentCenterStatusLine.Translating -> AssistantStatus.Line.Translating(languages)
    SpiralAgentCenterStatusLine.Talks -> AssistantStatus.Line.Talks
    SpiralAgentCenterStatusLine.TakingNotes -> AssistantStatus.Line.TakingNotes
    SpiralAgentCenterStatusLine.Listening -> AssistantStatus.Line.Listening
}

internal fun SpiralRecordingCover.map() = RecordingCover(agent, owner, phase.map())

private fun SpiralRecordingCoverPhase.map(): RecordingCover.Phase = when (this) {
    SpiralRecordingCoverPhase.RECORDING -> RecordingCover.Phase.Recording
    SpiralRecordingCoverPhase.STOPPED -> RecordingCover.Phase.Stopped
}

private fun RecordingCover.Phase.toRust(): SpiralRecordingCoverPhase = when (this) {
    RecordingCover.Phase.Recording -> SpiralRecordingCoverPhase.RECORDING
    RecordingCover.Phase.Stopped -> SpiralRecordingCoverPhase.STOPPED
}

/** A moment of a monotonic clock, or of an event whose time may be malformed. */
internal fun Long.toRustMs(): ULong = coerceAtLeast(0).toULong()
