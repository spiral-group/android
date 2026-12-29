/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.agentcenter

import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentArtifact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAction
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAnswer
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterAttach
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterCandidate
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterEffect
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterError
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterErrorScope
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRequest
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterRow
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSession
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterSnapshot
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterStep
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentCenterUndoEnd
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentConversation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentDelivery
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentFact
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinCheck
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentJoinFailure
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentLimitStop
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOverrides
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentOwnerWrite
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentPause
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentRecordingRefusal
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentSessionTranslation
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentShown
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentStopReason
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationBlock
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationSource
import io.element.android.libraries.matrix.api.spiral.agentcenter.AgentTranslationStyle
import io.element.android.libraries.matrix.api.spiral.agentcenter.AssistantJob
import io.element.android.libraries.matrix.api.spiral.agentcenter.OwnAssistantStage
import io.element.android.libraries.matrix.api.spiral.agentcenter.TranslationRefusalReason
import io.element.android.libraries.matrix.api.spiral.agentcenter.TryAgainFacts
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceSwitch
import io.element.android.libraries.matrix.api.spiral.agentcenter.VoiceTranslationParams
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import org.matrix.rustcomponents.sdk.SpiralAgentAiring
import org.matrix.rustcomponents.sdk.SpiralAgentCenterAction
import org.matrix.rustcomponents.sdk.SpiralAgentCenterAnswer
import org.matrix.rustcomponents.sdk.SpiralAgentCenterArtifact
import org.matrix.rustcomponents.sdk.SpiralAgentCenterCandidate
import org.matrix.rustcomponents.sdk.SpiralAgentCenterDelivery
import org.matrix.rustcomponents.sdk.SpiralAgentCenterEffect
import org.matrix.rustcomponents.sdk.SpiralAgentCenterError
import org.matrix.rustcomponents.sdk.SpiralAgentCenterErrorScope
import org.matrix.rustcomponents.sdk.SpiralAgentCenterFact
import org.matrix.rustcomponents.sdk.SpiralAgentCenterJoinFailure
import org.matrix.rustcomponents.sdk.SpiralAgentCenterLimitStop
import org.matrix.rustcomponents.sdk.SpiralAgentCenterMembership
import org.matrix.rustcomponents.sdk.SpiralAgentCenterOwnAgent
import org.matrix.rustcomponents.sdk.SpiralAgentCenterRequest
import org.matrix.rustcomponents.sdk.SpiralAgentCenterRoom
import org.matrix.rustcomponents.sdk.SpiralAgentCenterRow
import org.matrix.rustcomponents.sdk.SpiralAgentCenterSession
import org.matrix.rustcomponents.sdk.SpiralAgentCenterSnapshot
import org.matrix.rustcomponents.sdk.SpiralAgentCenterStep
import org.matrix.rustcomponents.sdk.SpiralAgentCenterTranslation
import org.matrix.rustcomponents.sdk.SpiralAgentCenterUndoEnd
import org.matrix.rustcomponents.sdk.SpiralAgentEvent
import org.matrix.rustcomponents.sdk.SpiralAgentOverrides
import org.matrix.rustcomponents.sdk.SpiralAgentPause
import org.matrix.rustcomponents.sdk.SpiralAgentPresence
import org.matrix.rustcomponents.sdk.SpiralAgentRole
import org.matrix.rustcomponents.sdk.SpiralAgentShown
import org.matrix.rustcomponents.sdk.SpiralAgentStopReason
import org.matrix.rustcomponents.sdk.SpiralAssistantJob
import org.matrix.rustcomponents.sdk.SpiralAttachParams
import org.matrix.rustcomponents.sdk.SpiralCatalogLanguage
import org.matrix.rustcomponents.sdk.SpiralOwnAssistantStage
import org.matrix.rustcomponents.sdk.SpiralTranslationBlock
import org.matrix.rustcomponents.sdk.SpiralTranslationRefusalReason
import org.matrix.rustcomponents.sdk.SpiralTranslationSource
import org.matrix.rustcomponents.sdk.SpiralTranslationStyle
import org.matrix.rustcomponents.sdk.SpiralTryAgainFacts
import org.matrix.rustcomponents.sdk.SpiralVoiceJoinCheck
import org.matrix.rustcomponents.sdk.SpiralVoiceSwitch
import org.matrix.rustcomponents.sdk.SpiralVoiceTranslationParams

internal fun VoiceSwitch.toRust(): SpiralVoiceSwitch = when (this) {
    VoiceSwitch.Recording -> SpiralVoiceSwitch.RECORDING
    VoiceSwitch.Summary -> SpiralVoiceSwitch.SUMMARY
    VoiceSwitch.Conversation -> SpiralVoiceSwitch.CONVERSATION
}

internal fun SpiralVoiceSwitch.map(): VoiceSwitch = when (this) {
    SpiralVoiceSwitch.RECORDING -> VoiceSwitch.Recording
    SpiralVoiceSwitch.SUMMARY -> VoiceSwitch.Summary
    SpiralVoiceSwitch.CONVERSATION -> VoiceSwitch.Conversation
}

internal fun AssistantJob.toRust(): SpiralAssistantJob = when (this) {
    AssistantJob.Translation -> SpiralAssistantJob.TRANSLATION
    AssistantJob.Summary -> SpiralAssistantJob.SUMMARY
    AssistantJob.Recording -> SpiralAssistantJob.RECORDING
    AssistantJob.Conversation -> SpiralAssistantJob.CONVERSATION
}

internal fun SpiralAssistantJob.map(): AssistantJob = when (this) {
    SpiralAssistantJob.TRANSLATION -> AssistantJob.Translation
    SpiralAssistantJob.SUMMARY -> AssistantJob.Summary
    SpiralAssistantJob.RECORDING -> AssistantJob.Recording
    SpiralAssistantJob.CONVERSATION -> AssistantJob.Conversation
}

internal fun AgentCenterRow.toRust(): SpiralAgentCenterRow = when (this) {
    AgentCenterRow.MainJob -> SpiralAgentCenterRow.MAIN_JOB
    AgentCenterRow.Translation -> SpiralAgentCenterRow.TRANSLATION
    AgentCenterRow.Recording -> SpiralAgentCenterRow.RECORDING
    AgentCenterRow.Summary -> SpiralAgentCenterRow.SUMMARY
    AgentCenterRow.Remove -> SpiralAgentCenterRow.REMOVE
}

internal fun SpiralAgentCenterRow.map(): AgentCenterRow = when (this) {
    SpiralAgentCenterRow.MAIN_JOB -> AgentCenterRow.MainJob
    SpiralAgentCenterRow.TRANSLATION -> AgentCenterRow.Translation
    SpiralAgentCenterRow.RECORDING -> AgentCenterRow.Recording
    SpiralAgentCenterRow.SUMMARY -> AgentCenterRow.Summary
    SpiralAgentCenterRow.REMOVE -> AgentCenterRow.Remove
}

internal fun AgentTranslationStyle.toRust(): SpiralTranslationStyle = when (this) {
    AgentTranslationStyle.Consecutive -> SpiralTranslationStyle.CONSECUTIVE
    AgentTranslationStyle.Simultaneous -> SpiralTranslationStyle.SIMULTANEOUS
}

internal fun SpiralTranslationStyle.map(): AgentTranslationStyle = when (this) {
    SpiralTranslationStyle.CONSECUTIVE -> AgentTranslationStyle.Consecutive
    SpiralTranslationStyle.SIMULTANEOUS -> AgentTranslationStyle.Simultaneous
}

internal fun SpiralTranslationSource.map(): AgentTranslationSource = when (this) {
    SpiralTranslationSource.OVERRIDE -> AgentTranslationSource.Override
    SpiralTranslationSource.ROOM_TOOL -> AgentTranslationSource.RoomTool
}

internal fun SpiralAgentStopReason.map(): AgentStopReason = when (this) {
    SpiralAgentStopReason.OWNER_STOPPED -> AgentStopReason.OwnerStopped
    SpiralAgentStopReason.OWNER_LEFT -> AgentStopReason.OwnerLeft
    SpiralAgentStopReason.AI_LIMIT -> AgentStopReason.AiLimit
    SpiralAgentStopReason.TRANSLATION_PAUSED -> AgentStopReason.TranslationPaused
    SpiralAgentStopReason.CALL_CAP -> AgentStopReason.CallCap
    SpiralAgentStopReason.ENDED -> AgentStopReason.Ended
}

internal fun SpiralTranslationRefusalReason.map(): TranslationRefusalReason = when (this) {
    SpiralTranslationRefusalReason.AI_LIMIT -> TranslationRefusalReason.AiLimit
    SpiralTranslationRefusalReason.TRANSLATION_PAUSED -> TranslationRefusalReason.TranslationPaused
    SpiralTranslationRefusalReason.CALL_CAP -> TranslationRefusalReason.CallCap
}

internal fun SpiralTranslationBlock.map(): AgentTranslationBlock = when (this) {
    SpiralTranslationBlock.NO_ASSISTANT -> AgentTranslationBlock.NoAssistant
    SpiralTranslationBlock.AI_CONSENT_OWNER -> AgentTranslationBlock.AiConsentOwner
    SpiralTranslationBlock.AI_CONSENT_ROOM -> AgentTranslationBlock.AiConsentRoom
    SpiralTranslationBlock.PAUSED -> AgentTranslationBlock.Paused
    SpiralTranslationBlock.LIMIT -> AgentTranslationBlock.Limit
    SpiralTranslationBlock.TRANSLATION_PAUSED -> AgentTranslationBlock.TranslationPaused
    SpiralTranslationBlock.TALKING -> AgentTranslationBlock.Talking
}

internal fun AgentShown.Presence.toRust(): SpiralAgentPresence = when (this) {
    AgentShown.Presence.Present -> SpiralAgentPresence.PRESENT
    AgentShown.Presence.Waiting -> SpiralAgentPresence.WAITING
    AgentShown.Presence.Leaving -> SpiralAgentPresence.LEAVING
}

internal fun AgentShown.Role.toRust(): SpiralAgentRole = when (this) {
    AgentShown.Role.Conversation -> SpiralAgentRole.CONVERSATION
    AgentShown.Role.Recording -> SpiralAgentRole.RECORDING
    AgentShown.Role.Summary -> SpiralAgentRole.SUMMARY
    AgentShown.Role.Waiting -> SpiralAgentRole.WAITING
    AgentShown.Role.WaitingForPeople -> SpiralAgentRole.WAITING_FOR_PEOPLE
}

internal fun VoiceTranslationParams.toRust(): SpiralVoiceTranslationParams = when (this) {
    is VoiceTranslationParams.ForLanguage -> SpiralVoiceTranslationParams.ForLanguage(language)
    is VoiceTranslationParams.Pocket -> SpiralVoiceTranslationParams.Pocket(pair)
}

internal fun AgentCenterAttach.toRust() = SpiralAttachParams(
    translation = translation?.toRust(),
    recording = isRecording,
    summary = isSummary,
    conversation = isConversation,
)

internal fun TryAgainFacts.toRust() = SpiralTryAgainFacts(
    isTranslationOn = isTranslationOn,
    isSummaryOn = isSummaryOn,
    isRecordingOn = isRecordingOn,
    isTalking = isTalking,
    ownLanguage = ownLanguage,
    myLanguage = myLanguage,
)

internal fun AgentCenterAnswer.toRust(): SpiralAgentCenterAnswer = when (this) {
    is AgentCenterAnswer.Http -> SpiralAgentCenterAnswer.Http(status.toUShort(), body, retryAfterS?.toUInt())
    is AgentCenterAnswer.OwnAgents -> SpiralAgentCenterAnswer.OwnAgents(
        agents?.map { SpiralAgentCenterOwnAgent(it.id, it.userId, it.displayName, it.avatarUrl, it.lifecycleState) }
    )
    is AgentCenterAnswer.Catalog -> SpiralAgentCenterAnswer.Catalog(languages?.map { SpiralCatalogLanguage(it.code, it.displayName) })
    is AgentCenterAnswer.Room -> SpiralAgentCenterAnswer.Room(read?.let { SpiralAgentCenterRoom(it.members, it.canKick) })
    is AgentCenterAnswer.Done -> SpiralAgentCenterAnswer.Done(isOk)
    is AgentCenterAnswer.Kick -> SpiralAgentCenterAnswer.Kick(isOk, membership?.toRust())
    is AgentCenterAnswer.Resumed -> SpiralAgentCenterAnswer.Resumed(isOk)
    AgentCenterAnswer.Cancelled -> SpiralAgentCenterAnswer.Cancelled
}

private fun RoomMembershipState.toRust(): SpiralAgentCenterMembership = when (this) {
    RoomMembershipState.JOIN -> SpiralAgentCenterMembership.JOIN
    RoomMembershipState.INVITE -> SpiralAgentCenterMembership.INVITE
    RoomMembershipState.KNOCK -> SpiralAgentCenterMembership.KNOCK
    RoomMembershipState.LEAVE -> SpiralAgentCenterMembership.LEAVE
    RoomMembershipState.BAN -> SpiralAgentCenterMembership.BAN
}

internal fun AgentCenterCandidate.toRust() = SpiralAgentCenterCandidate(
    id = id,
    mxid = userId,
    displayName = displayName,
    avatarMxc = avatarUrl,
    isRoomMember = isRoomMember,
    isPaused = isPaused,
)

internal fun AgentPause.toRust(): SpiralAgentPause = when (this) {
    is AgentPause.Until -> SpiralAgentPause.Until(atEpochMs)
    AgentPause.UntilChanged -> SpiralAgentPause.UntilChanged
}

internal fun AgentJoinCheck.toRust(): SpiralVoiceJoinCheck = when (this) {
    AgentJoinCheck.Ok -> SpiralVoiceJoinCheck.Ok
    AgentJoinCheck.Paused -> SpiralVoiceJoinCheck.Paused
    AgentJoinCheck.AiConsentOwner -> SpiralVoiceJoinCheck.AiConsentOwner
    AgentJoinCheck.AskToJoin -> SpiralVoiceJoinCheck.AskToJoin
    AgentJoinCheck.AiConsentRoom -> SpiralVoiceJoinCheck.AiConsentRoom
    AgentJoinCheck.BudgetReached -> SpiralVoiceJoinCheck.BudgetReached
    is AgentJoinCheck.CategoryPaused -> SpiralVoiceJoinCheck.CategoryPaused(pause?.toRust())
    AgentJoinCheck.Unknown -> SpiralVoiceJoinCheck.Unknown
}

internal fun AgentJoinFailure.toRust(): SpiralAgentCenterJoinFailure = when (this) {
    AgentJoinFailure.Paused -> SpiralAgentCenterJoinFailure.Paused
    AgentJoinFailure.AiConsentOwner -> SpiralAgentCenterJoinFailure.AiConsentOwner
    AgentJoinFailure.AiConsentRoom -> SpiralAgentCenterJoinFailure.AiConsentRoom
    AgentJoinFailure.AskToJoin -> SpiralAgentCenterJoinFailure.AskToJoin
    AgentJoinFailure.BudgetReached -> SpiralAgentCenterJoinFailure.BudgetReached
    is AgentJoinFailure.CategoryPaused -> SpiralAgentCenterJoinFailure.CategoryPaused(category, pause?.toRust())
    AgentJoinFailure.CannotJoinCalls -> SpiralAgentCenterJoinFailure.CannotJoinCalls
    AgentJoinFailure.Failed -> SpiralAgentCenterJoinFailure.Failed
    AgentJoinFailure.NeedsUpdate -> SpiralAgentCenterJoinFailure.NeedsUpdate
}

internal fun AgentShown.toRust() = SpiralAgentShown(
    presence = presence.toRust(),
    event = event.toRust(),
    languages = languages,
    style = style?.toRust(),
    isRecording = isRecording,
    isSummaryArmed = isSummaryArmed,
    isConversationActive = isConversationActive,
    isPaused = isPaused,
    isStandby = isStandby,
    isAiring = isAiring,
    isTranslating = isTranslating,
)

internal fun AgentShown.Event.toRust(): SpiralAgentEvent = when (this) {
    AgentShown.Event.Failure -> SpiralAgentEvent.Failure
    is AgentShown.Event.AiringTranslation -> SpiralAgentEvent.Airing(SpiralAgentAiring.Translation(languages))
    AgentShown.Event.AiringConversation -> SpiralAgentEvent.Airing(SpiralAgentAiring.Conversation)
    AgentShown.Event.Paused -> SpiralAgentEvent.Paused
    AgentShown.Event.Original -> SpiralAgentEvent.Original
    is AgentShown.Event.Idle -> SpiralAgentEvent.Idle(role?.toRust(), languages)
}

private fun SpiralAgentCenterUndoEnd.map() = when (this) {
    SpiralAgentCenterUndoEnd.DONE -> AgentCenterUndoEnd.Done
    SpiralAgentCenterUndoEnd.FAILED -> AgentCenterUndoEnd.Failed
    SpiralAgentCenterUndoEnd.REPLACED -> AgentCenterUndoEnd.Replaced
}

internal fun SpiralAgentCenterStep.map() = AgentCenterStep(
    snapshot = snapshot?.map(),
    usedSessions = usedSessions,
    effects = effects.map { it.map() },
    undoEnds = undoEnds.map { it.end.map() },
    nextLookAtMs = nextLookAtMs?.toLong(),
)

internal fun SpiralAgentCenterEffect.map(): AgentCenterEffect = when (this) {
    is SpiralAgentCenterEffect.Request -> AgentCenterEffect.Request(ticket.toLong(), request.map())
    is SpiralAgentCenterEffect.Cancel -> AgentCenterEffect.Cancel(ticket.toLong())
    is SpiralAgentCenterEffect.Invite -> AgentCenterEffect.Invite(ticket.toLong(), agentMxid)
    is SpiralAgentCenterEffect.Kick -> AgentCenterEffect.Kick(ticket.toLong(), agentMxid)
    is SpiralAgentCenterEffect.ReadRoom -> AgentCenterEffect.ReadRoom(ticket.toLong())
    is SpiralAgentCenterEffect.RefreshTranslationFacts -> AgentCenterEffect.RefreshTranslationFacts(ticket.toLong())
    is SpiralAgentCenterEffect.MoveTranslationToMyLanguage -> AgentCenterEffect.MoveTranslationToMyLanguage(sessionId, language)
    is SpiralAgentCenterEffect.ToggleJob -> AgentCenterEffect.ToggleJob(job.map())
    is SpiralAgentCenterEffect.Ended -> AgentCenterEffect.Ended(action.map(), isDone)
}

private fun SpiralAgentCenterRequest.map(): AgentCenterRequest = when (this) {
    SpiralAgentCenterRequest.ListSessions -> AgentCenterRequest.ListSessions
    is SpiralAgentCenterRequest.ReadControls -> AgentCenterRequest.ReadControls(sessionId)
    is SpiralAgentCenterRequest.PutControl -> AgentCenterRequest.PutControl(sessionId, control, body)
    is SpiralAgentCenterRequest.ReadProgress -> AgentCenterRequest.ReadProgress(sessionId)
    is SpiralAgentCenterRequest.JoinCheck -> AgentCenterRequest.JoinCheck(agentId)
    is SpiralAgentCenterRequest.Attach -> AgentCenterRequest.Attach(agentId, body)
    is SpiralAgentCenterRequest.End -> AgentCenterRequest.End(sessionId)
    is SpiralAgentCenterRequest.ReadUsage -> AgentCenterRequest.ReadUsage(agentId)
    SpiralAgentCenterRequest.ListOwnAgents -> AgentCenterRequest.ListOwnAgents
    SpiralAgentCenterRequest.ReadCatalog -> AgentCenterRequest.ReadCatalog
    is SpiralAgentCenterRequest.Resume -> AgentCenterRequest.Resume(agentId)
}

private fun SpiralAgentCenterAction.map(): AgentCenterAction = when (this) {
    SpiralAgentCenterAction.Reload -> AgentCenterAction.Reload
    SpiralAgentCenterAction.JoinChecks -> AgentCenterAction.JoinChecks
    is SpiralAgentCenterAction.Attach -> AgentCenterAction.Attach(agentId)
    is SpiralAgentCenterAction.Remove -> AgentCenterAction.Remove(sessionId)
    is SpiralAgentCenterAction.Resume -> AgentCenterAction.Resume(agentId)
    is SpiralAgentCenterAction.RemoveFromChat -> AgentCenterAction.RemoveFromChat(agentMxid)
    is SpiralAgentCenterAction.Switch -> AgentCenterAction.Switch(sessionId, control.map())
    is SpiralAgentCenterAction.Translation -> AgentCenterAction.Translation(sessionId)
    is SpiralAgentCenterAction.PocketSwitch -> AgentCenterAction.PocketSwitch(sessionId)
    is SpiralAgentCenterAction.UndoChatTranslation -> AgentCenterAction.UndoChatTranslation(agentMxid)
}

internal fun SpiralAgentCenterSnapshot.map() = AgentCenterSnapshot(
    isConfigured = isConfigured,
    isAvailable = isAvailable,
    isLoading = isLoading,
    hasFinishedRead = hasFinishedRead,
    sessions = sessions.map { it.map() },
    candidates = candidates.map { it.map() },
    availableLanguages = availableLanguages.map { VoiceLanguage(it.code, it.displayName) },
    lastError = lastError?.map(),
    lastErrorScope = lastErrorScope.map(),
    ownAgentUserIds = ownAgentMxids,
    isOwnAgentsRead = isOwnAgentsRead,
    joinChecks = joinChecks.associate { it.agentId to it.check.map() },
    joinChecksAsked = joinChecksAsked,
    isCheckingJoins = isCheckingJoins,
    joinFailures = joinFailures.associate { it.agentId to it.failure.map() },
    joinStartedAtMs = joinStartedAtMs.associate { it.sessionId to it.atMs.toLong() },
    acceptedAttaches = acceptedAttaches,
    canRemoveOthersFromChat = canRemoveOthersFromChat,
    limitStop = limitStop?.map(),
    ownerWrites = ownerWrites.map { AgentOwnerWrite(it.agentMxid, it.fact.map(), it.expiresAtMs?.toLong()) },
    recordingRefusal = recordingRefusal?.let { AgentRecordingRefusal(it.agent, it.owner, it.atMs.toLong()) },
    actionsInFlight = actionsInFlight.map { it.map() },
    switchingJob = switchingJob?.map(),
)

private fun SpiralAgentCenterSession.map() = AgentCenterSession(
    sessionId = sessionId,
    agentUserId = agentMxid,
    isEnding = isEnding,
    isControlsRead = isControlsRead,
    recording = recording.map(),
    summary = summary.map(),
    translation = translation.map(),
    conversation = AgentConversation(conversation.isAvailable, conversation.revision),
)

private fun SpiralAgentCenterArtifact.map() = AgentArtifact(isEnabled = isEnabled, isStopped = isStopped, revision = revision, delivery = delivery.map())

private fun SpiralAgentCenterDelivery.map(): AgentDelivery = when (this) {
    SpiralAgentCenterDelivery.NotArmed -> AgentDelivery.NotArmed
    SpiralAgentCenterDelivery.Pending -> AgentDelivery.Pending
    is SpiralAgentCenterDelivery.Delivered -> AgentDelivery.Delivered(target)
    SpiralAgentCenterDelivery.Failed -> AgentDelivery.Failed
}

private fun SpiralAgentCenterTranslation.map() = AgentSessionTranslation(
    revision = revision,
    source = source?.map(),
    style = style?.map(),
    forLanguage = forLanguage,
    pocket = pocket,
    lanes = lanes.map { AgentSessionTranslation.Lane(it.speaker, it.input, it.language) },
    isOn = isOn,
    isStandby = isStandby,
    isSyncing = isSyncing,
    stoppedReason = stoppedReason?.map(),
    pause = pause?.map(),
    languages = languages,
)

private fun SpiralAgentPause.map(): AgentPause = when (this) {
    is SpiralAgentPause.Until -> AgentPause.Until(atEpochMs)
    SpiralAgentPause.UntilChanged -> AgentPause.UntilChanged
}

private fun SpiralAgentCenterCandidate.map() = AgentCenterCandidate(
    id = id,
    userId = mxid,
    displayName = displayName,
    avatarUrl = avatarMxc,
    isRoomMember = isRoomMember,
    isPaused = isPaused,
)

private fun SpiralAgentCenterFact.map(): AgentFact = when (this) {
    is SpiralAgentCenterFact.Recording -> AgentFact.Recording(on)
    is SpiralAgentCenterFact.Summary -> AgentFact.Summary(on)
    is SpiralAgentCenterFact.Conversation -> AgentFact.Conversation(on)
    is SpiralAgentCenterFact.Translation -> AgentFact.Translation(languages)
    SpiralAgentCenterFact.Leaving -> AgentFact.Leaving
}

internal fun SpiralAgentOverrides.map() = AgentOverrides(
    languages = languages,
    isRecording = recording,
    isSummary = summary,
    isConversation = conversation,
    isLeaving = isLeaving,
)

private fun SpiralAgentCenterError.map(): AgentCenterError = when (this) {
    SpiralAgentCenterError.Conflict -> AgentCenterError.Conflict
    SpiralAgentCenterError.Gone -> AgentCenterError.Gone
    SpiralAgentCenterError.AgentLeft -> AgentCenterError.AgentLeft
    is SpiralAgentCenterError.Rejected -> AgentCenterError.Rejected(detail)
    is SpiralAgentCenterError.ConversationRefused -> AgentCenterError.ConversationRefused(detail)
    SpiralAgentCenterError.AgentPaused -> AgentCenterError.AgentPaused
    is SpiralAgentCenterError.TranslationPaused -> AgentCenterError.TranslationPaused(refusal.reason.map(), refusal.pauseUntilEpochMs)
    SpiralAgentCenterError.Unavailable -> AgentCenterError.Unavailable
}

private fun SpiralAgentCenterErrorScope.map(): AgentCenterErrorScope = when (this) {
    is SpiralAgentCenterErrorScope.Session -> AgentCenterErrorScope.Session(sessionId, row.map())
    is SpiralAgentCenterErrorScope.Agent -> AgentCenterErrorScope.Agent(agentId)
    is SpiralAgentCenterErrorScope.Foreign -> AgentCenterErrorScope.Foreign(agentMxid)
    SpiralAgentCenterErrorScope.Global -> AgentCenterErrorScope.Global
}

private fun SpiralVoiceJoinCheck.map(): AgentJoinCheck = when (this) {
    SpiralVoiceJoinCheck.Ok -> AgentJoinCheck.Ok
    SpiralVoiceJoinCheck.Paused -> AgentJoinCheck.Paused
    SpiralVoiceJoinCheck.AiConsentOwner -> AgentJoinCheck.AiConsentOwner
    SpiralVoiceJoinCheck.AskToJoin -> AgentJoinCheck.AskToJoin
    SpiralVoiceJoinCheck.AiConsentRoom -> AgentJoinCheck.AiConsentRoom
    SpiralVoiceJoinCheck.BudgetReached -> AgentJoinCheck.BudgetReached
    is SpiralVoiceJoinCheck.CategoryPaused -> AgentJoinCheck.CategoryPaused(pause?.map())
    SpiralVoiceJoinCheck.Unknown -> AgentJoinCheck.Unknown
}

internal fun SpiralAgentCenterJoinFailure.map(): AgentJoinFailure = when (this) {
    SpiralAgentCenterJoinFailure.Paused -> AgentJoinFailure.Paused
    SpiralAgentCenterJoinFailure.AiConsentOwner -> AgentJoinFailure.AiConsentOwner
    SpiralAgentCenterJoinFailure.AiConsentRoom -> AgentJoinFailure.AiConsentRoom
    SpiralAgentCenterJoinFailure.AskToJoin -> AgentJoinFailure.AskToJoin
    SpiralAgentCenterJoinFailure.BudgetReached -> AgentJoinFailure.BudgetReached
    is SpiralAgentCenterJoinFailure.CategoryPaused -> AgentJoinFailure.CategoryPaused(category, pause?.map())
    SpiralAgentCenterJoinFailure.CannotJoinCalls -> AgentJoinFailure.CannotJoinCalls
    SpiralAgentCenterJoinFailure.Failed -> AgentJoinFailure.Failed
    SpiralAgentCenterJoinFailure.NeedsUpdate -> AgentJoinFailure.NeedsUpdate
}

private fun SpiralAgentCenterLimitStop.map(): AgentLimitStop = when (this) {
    is SpiralAgentCenterLimitStop.LimitReached -> AgentLimitStop.LimitReached(isWeekly)
    is SpiralAgentCenterLimitStop.CategoryPaused -> AgentLimitStop.CategoryPaused(category, untilEpochMs)
}

internal fun SpiralOwnAssistantStage.map(): OwnAssistantStage = when (this) {
    SpiralOwnAssistantStage.Loading -> OwnAssistantStage.Loading
    SpiralOwnAssistantStage.Unavailable -> OwnAssistantStage.Unavailable
    is SpiralOwnAssistantStage.InCall -> OwnAssistantStage.InCall(agentMxid)
    is SpiralOwnAssistantStage.Joining -> OwnAssistantStage.Joining(agentMxid, sessionId)
    is SpiralOwnAssistantStage.NotInCall -> OwnAssistantStage.NotInCall(agentId)
    SpiralOwnAssistantStage.NoAssistant -> OwnAssistantStage.NoAssistant
}
