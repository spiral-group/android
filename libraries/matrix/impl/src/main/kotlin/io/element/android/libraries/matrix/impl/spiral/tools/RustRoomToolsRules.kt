/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.tools

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsAgent
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.CallTranslationArm
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.CallTranslationWrite
import io.element.android.libraries.agents.api.tools.CatalogLanguage
import io.element.android.libraries.agents.api.tools.PublicTool
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
import io.element.android.libraries.agents.api.tools.ToolAppliesToViewer
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.agents.api.tools.ToolForm
import io.element.android.libraries.agents.api.tools.ToolFormScope
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolOffer
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolRowTap
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.agents.api.tools.ToolsBannerItem
import io.element.android.libraries.agents.api.tools.ToolsRow
import io.element.android.libraries.agents.api.tools.ToolsRowLine
import io.element.android.libraries.agents.api.tools.ToolsSeedAgent
import io.element.android.libraries.agents.api.tools.ToolsTimelineEvent
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.SpiralRoom
import io.element.android.libraries.matrix.impl.spiral.RustSpiralRoom
import kotlinx.collections.immutable.toImmutableList
import org.matrix.rustcomponents.sdk.SpiralAudienceScope
import org.matrix.rustcomponents.sdk.SpiralCallTranslationArm
import org.matrix.rustcomponents.sdk.SpiralCallTranslationBlock
import org.matrix.rustcomponents.sdk.SpiralCallTranslationGesture
import org.matrix.rustcomponents.sdk.SpiralCallTranslationStep
import org.matrix.rustcomponents.sdk.SpiralCallTranslationTool
import org.matrix.rustcomponents.sdk.SpiralCallTranslationWrite
import org.matrix.rustcomponents.sdk.SpiralCatalogLanguage
import org.matrix.rustcomponents.sdk.SpiralPublicTool
import org.matrix.rustcomponents.sdk.SpiralRoomTool
import org.matrix.rustcomponents.sdk.SpiralRoomTools
import org.matrix.rustcomponents.sdk.SpiralRoomToolsAgent
import org.matrix.rustcomponents.sdk.SpiralToolAppliesToViewer
import org.matrix.rustcomponents.sdk.SpiralToolForm
import org.matrix.rustcomponents.sdk.SpiralToolFormScope
import org.matrix.rustcomponents.sdk.SpiralToolKind
import org.matrix.rustcomponents.sdk.SpiralToolLabel
import org.matrix.rustcomponents.sdk.SpiralToolMoment
import org.matrix.rustcomponents.sdk.SpiralToolParams
import org.matrix.rustcomponents.sdk.SpiralToolRow
import org.matrix.rustcomponents.sdk.SpiralToolRowSubtitle
import org.matrix.rustcomponents.sdk.SpiralToolTap
import org.matrix.rustcomponents.sdk.SpiralToolWriteError
import org.matrix.rustcomponents.sdk.SpiralToolsRow
import org.matrix.rustcomponents.sdk.SpiralToolsRowLine
import org.matrix.rustcomponents.sdk.SpiralToolsSeedAgent
import org.matrix.rustcomponents.sdk.SpiralToolsTimelineEvent
import org.matrix.rustcomponents.sdk.SpiralTriggerKind
import org.matrix.rustcomponents.sdk.spiralCallTranslationRead
import org.matrix.rustcomponents.sdk.spiralCallTranslationReason
import org.matrix.rustcomponents.sdk.spiralOthersToolRow
import org.matrix.rustcomponents.sdk.spiralOwnToolRow
import org.matrix.rustcomponents.sdk.spiralRoomToolsParse
import org.matrix.rustcomponents.sdk.spiralToolArmBody
import org.matrix.rustcomponents.sdk.spiralToolFormCanSubmit
import org.matrix.rustcomponents.sdk.spiralToolFormForEdit
import org.matrix.rustcomponents.sdk.spiralToolFormNew
import org.matrix.rustcomponents.sdk.spiralToolFormOfferedScopes
import org.matrix.rustcomponents.sdk.spiralToolFormParams
import org.matrix.rustcomponents.sdk.spiralToolFormScopeNeedsMembers
import org.matrix.rustcomponents.sdk.spiralToolFormTrigger
import org.matrix.rustcomponents.sdk.spiralToolKindFromWire
import org.matrix.rustcomponents.sdk.spiralToolKindMoment
import org.matrix.rustcomponents.sdk.spiralToolKindNeedsInstruction
import org.matrix.rustcomponents.sdk.spiralToolKindNeedsLanguage
import org.matrix.rustcomponents.sdk.spiralToolKindWire
import org.matrix.rustcomponents.sdk.spiralToolKinds
import org.matrix.rustcomponents.sdk.spiralToolMomentWire
import org.matrix.rustcomponents.sdk.spiralToolOffer
import org.matrix.rustcomponents.sdk.spiralToolPublicLabel
import org.matrix.rustcomponents.sdk.spiralToolScope
import org.matrix.rustcomponents.sdk.spiralToolTap
import org.matrix.rustcomponents.sdk.spiralToolWriteError
import org.matrix.rustcomponents.sdk.spiralToolsBanner
import org.matrix.rustcomponents.sdk.spiralToolsCatalogParse
import org.matrix.rustcomponents.sdk.spiralToolsFallbackRow
import org.matrix.rustcomponents.sdk.spiralToolsNewestServerTime
import org.matrix.rustcomponents.sdk.spiralToolsRedactedMembershipEvent
import org.matrix.rustcomponents.sdk.spiralToolsSeed
import org.matrix.rustcomponents.sdk.spiralToolsSeedRejoins
import org.matrix.rustcomponents.sdk.spiralToolsStateRow
import org.matrix.rustcomponents.sdk.spiralToolsTimelineEvent

/**
 * The SDK's room tools rules (`spiral_platform/tools.rs`), and nothing else: each call maps the app's values to the SDK's and back. The
 * mapping is case for case, so a case the SDK adds fails this build, never a person.
 */
@ContributesBinding(AppScope::class)
class RustRoomToolsRules : RoomToolsRules {
    override fun parseRoomTools(body: String): RoomToolsRead? = spiralRoomToolsParse(body)?.toRead()

    override fun parseCatalog(body: String): ToolCatalog? = spiralToolsCatalogParse(body)?.let { catalog ->
        ToolCatalog(
            availableToolKinds = catalog.availableToolKinds,
            textLanguages = catalog.textLanguages.map { it.toLanguage() },
            voiceLanguages = catalog.voiceLanguages.map { it.toLanguage() },
            aiConsentKinds = catalog.aiConsentKinds.mapNotNullTo(mutableSetOf()) { spiralToolKindFromWire(it)?.toKind() },
        )
    }

    override fun offer(availableToolKinds: List<String>): ToolOffer = spiralToolOffer(availableToolKinds).let { offer ->
        ToolOffer(
            kinds = offer.kinds.map { it.toKind() },
            text = offer.text.map { it.toKind() },
            calls = offer.calls.map { it.toKind() },
            quick = offer.quick.map { it.toKind() },
            hasMoreThanQuick = offer.hasMoreThanQuick,
        )
    }

    override fun armBody(params: ToolParams, trigger: ToolTrigger, replacesToolId: String?): String =
        spiralToolArmBody(params.toSpiral(), trigger.toSpiral(), replacesToolId)

    override fun writeError(status: Int, problemType: String?, kind: RoomToolKind?): ToolWriteError =
        spiralToolWriteError(status.toStatus(), problemType, kind?.toSpiral()).toError()

    override fun kinds(): List<RoomToolKind> = spiralToolKinds().map { it.toKind() }

    override fun kindWire(kind: RoomToolKind): String = spiralToolKindWire(kind.toSpiral())

    override fun kindFromWire(wire: String): RoomToolKind? = spiralToolKindFromWire(wire)?.toKind()

    override fun kindMoment(kind: RoomToolKind): ToolMoment = spiralToolKindMoment(kind.toSpiral()).toMoment()

    override fun kindNeedsLanguage(kind: RoomToolKind): Boolean = spiralToolKindNeedsLanguage(kind.toSpiral())

    override fun kindNeedsInstruction(kind: RoomToolKind): Boolean = spiralToolKindNeedsInstruction(kind.toSpiral())

    override fun momentWire(moment: ToolMoment): String = spiralToolMomentWire(moment.toSpiral())

    override fun momentOf(triggerKind: String): ToolMoment? = momentOfWire(triggerKind)

    override fun publicLabel(kind: String, targetLanguage: String?): ToolLabel = spiralToolPublicLabel(kind, targetLanguage).toLabel()

    override fun scopeOf(tag: String, members: List<String>): AudienceScope = spiralToolScope(tag, members).toScope()

    override fun formNew(kind: RoomToolKind): ToolForm = spiralToolFormNew(kind.toSpiral()).toForm()

    override fun formForEdit(params: ToolParams, trigger: ToolTrigger): ToolForm? = spiralToolFormForEdit(params.toSpiral(), trigger.toSpiral())?.toForm()

    override fun formCanSubmit(form: ToolForm, isSubmitting: Boolean): Boolean = spiralToolFormCanSubmit(form.toSpiral(), isSubmitting)

    override fun formParams(form: ToolForm): ToolParams = spiralToolFormParams(form.toSpiral()).toParams()

    override fun formTrigger(form: ToolForm): ToolTrigger = spiralToolFormTrigger(form.toSpiral()).toTrigger()

    override fun formScopeNeedsMembers(scope: ToolFormScope): Boolean = spiralToolFormScopeNeedsMembers(scope.toSpiral())

    override fun formOfferedScopes(current: ToolFormScope): List<ToolFormScope> = spiralToolFormOfferedScopes(current.toSpiral()).map { it.toScope() }

    override fun ownToolRow(tool: RoomTool, availableToolKinds: List<String>?): ToolRow = spiralOwnToolRow(tool.toSpiral(), availableToolKinds).toRow()

    override fun othersToolRow(tool: RoomTool): ToolRow = spiralOthersToolRow(tool.toSpiral()).toRow()

    override fun toolTap(tool: RoomTool, isMine: Boolean, availableToolKinds: List<String>?): ToolRowTap =
        when (val tap = spiralToolTap(tool.toSpiral(), isMine, availableToolKinds)) {
            is SpiralToolTap.EditForm -> ToolRowTap.EditForm(tap.kind.toKind())
            SpiralToolTap.CallTranslation -> ToolRowTap.CallTranslation
            SpiralToolTap.UnavailableDialog -> ToolRowTap.UnavailableDialog
            SpiralToolTap.NeedsUpdateDialog -> ToolRowTap.NeedsUpdateDialog
            SpiralToolTap.NotEditableHereDialog -> ToolRowTap.NotEditableHereDialog
            SpiralToolTap.Detail -> ToolRowTap.Detail
        }

    override fun callTranslation(room: RoomToolsRead, agentId: AgentId?, listenLanguage: String?): CallTranslationTool =
        spiralCallTranslationRead(room.toSpiral(), agentId?.value, listenLanguage).toTool()

    override fun callTranslationWrite(wanted: CallTranslationTool, gesture: CallTranslationGesture): CallTranslationWrite =
        RustCallTranslationWrite(SpiralCallTranslationWrite(wanted.toSpiral(), gesture.toSpiral()))

    override fun callTranslationReason(
        step: CallTranslationStep.End,
        shown: CallTranslationBlock?,
        gesture: CallTranslationGesture,
        chat: CallTranslationTool?,
    ): CallTranslationBlock? = spiralCallTranslationReason(step.toSpiral(), shown?.toSpiral(), gesture.toSpiral(), chat?.toSpiral())?.toBlock()

    override fun timelineEvent(rawJson: String, ownUserId: String): ToolsTimelineEvent = RustToolsTimelineEvent(spiralToolsTimelineEvent(rawJson, ownUserId))

    override suspend fun redactedMembership(room: SpiralRoom, eventId: String, userId: String, originServerTsMs: Long): Result<ToolsTimelineEvent> =
        // The room the app holds is always the SDK's: its member state is read from the local store; a store that couldn't be read is the
        // SDK's `StoreUnavailable`, never an event
        runCatchingExceptions {
            RustToolsTimelineEvent((room as RustSpiralRoom).room.spiralToolsRedactedMembership(eventId, userId, originServerTsMs))
        }

    override fun unsettledMembership(eventId: String, userId: String, originServerTsMs: Long, ownUserId: String): ToolsTimelineEvent =
        RustToolsTimelineEvent(spiralToolsRedactedMembershipEvent(eventId, userId, originServerTsMs, memberStateJson = null, ownUserId = ownUserId))

    override fun seed(read: RoomToolsRead): List<ToolsSeedAgent> = spiralToolsSeed(read.toSpiral()).map { it.toSeedAgent() }

    override fun banner(events: List<ToolsTimelineEvent>, seed: List<ToolsSeedAgent>, seedAtMs: Long): List<ToolsBannerItem> =
        spiralToolsBanner(events.toSpiral(), seed.map { it.toSpiral() }, seedAtMs).map { item ->
            ToolsBannerItem(id = item.id, agentUserId = item.agentUserId, ownerUserId = item.ownerUserId, tool = item.tool.toPublicTool())
        }

    override fun seedRejoins(events: List<ToolsTimelineEvent>, ownUserId: String, notBeforeMs: Long?): List<String> =
        spiralToolsSeedRejoins(events.toSpiral(), ownUserId, notBeforeMs)

    override fun newestServerTime(events: List<ToolsTimelineEvent>): Long? = spiralToolsNewestServerTime(events.toSpiral())

    override fun stateRow(rawJson: String?, sender: String, stateKey: String, ownUserId: String): ToolsRow? =
        spiralToolsStateRow(rawJson, sender, stateKey, ownUserId)?.toRow()

    override fun fallbackRow(rawJson: String?, sender: String, ownUserId: String): ToolsRow? = spiralToolsFallbackRow(rawJson, sender, ownUserId)?.toRow()
}

/** One event as the SDK read it; closing it frees the SDK's copy. */
internal class RustToolsTimelineEvent(val inner: SpiralToolsTimelineEvent) : ToolsTimelineEvent {
    override val originServerTs: Long? = inner.originServerTs()

    override fun close() = inner.close()
}

/** One store of a chat's call translation, planned by the SDK. */
private class RustCallTranslationWrite(private val inner: SpiralCallTranslationWrite) : CallTranslationWrite {
    override fun start(): CallTranslationStep = inner.start().toStep()

    override fun roomRead(room: RoomToolsRead?, listenLanguage: String?): CallTranslationStep = inner.roomRead(room?.toSpiral(), listenLanguage).toStep()

    override fun armed(arm: CallTranslationArm): CallTranslationStep = inner.armed(
        when (arm) {
            CallTranslationArm.Armed -> SpiralCallTranslationArm.Armed
            CallTranslationArm.NotNow -> SpiralCallTranslationArm.NotNow
            CallTranslationArm.NotAsked -> SpiralCallTranslationArm.NotAsked
            is CallTranslationArm.Failed -> SpiralCallTranslationArm.Failed(arm.error.toSpiral())
        }
    ).toStep()

    override fun disabled(status: Int, body: String): CallTranslationStep = inner.disabled(status.toStatus(), body).toStep()

    override fun close() = inner.close()
}

private fun Int.toStatus(): UShort = coerceIn(0, UShort.MAX_VALUE.toInt()).toUShort()

private fun SpiralCallTranslationStep.toStep(): CallTranslationStep = when (this) {
    SpiralCallTranslationStep.ReadRoom -> CallTranslationStep.ReadRoom
    is SpiralCallTranslationStep.Arm -> CallTranslationStep.Arm(AgentId.of(agentId), language, replacesToolId, asksForAi)
    is SpiralCallTranslationStep.Disable -> CallTranslationStep.Disable(AgentId.of(agentId), toolId)
    is SpiralCallTranslationStep.Store -> CallTranslationStep.Store(listenLanguage, blocked?.toBlock(), remembersNotNow)
    is SpiralCallTranslationStep.Refused -> CallTranslationStep.Refused(block.toBlock(), remembersNotNow)
    is SpiralCallTranslationStep.Failed -> CallTranslationStep.Failed(remembersNotNow)
}

private fun SpiralCallTranslationBlock.toBlock() = when (this) {
    SpiralCallTranslationBlock.AI_NOT_ALLOWED -> CallTranslationBlock.AiNotAllowed
    SpiralCallTranslationBlock.NO_ASSISTANT -> CallTranslationBlock.NoAssistant
    SpiralCallTranslationBlock.CAP_REACHED -> CallTranslationBlock.CapReached
    SpiralCallTranslationBlock.NOT_HERE -> CallTranslationBlock.NotHere
}

private fun CallTranslationBlock.toSpiral() = when (this) {
    CallTranslationBlock.AiNotAllowed -> SpiralCallTranslationBlock.AI_NOT_ALLOWED
    CallTranslationBlock.NoAssistant -> SpiralCallTranslationBlock.NO_ASSISTANT
    CallTranslationBlock.CapReached -> SpiralCallTranslationBlock.CAP_REACHED
    CallTranslationBlock.NotHere -> SpiralCallTranslationBlock.NOT_HERE
}

private fun CallTranslationStep.End.toSpiral(): SpiralCallTranslationStep = when (this) {
    is CallTranslationStep.Store -> SpiralCallTranslationStep.Store(listenLanguage, blocked?.toSpiral(), remembersNotNow)
    is CallTranslationStep.Refused -> SpiralCallTranslationStep.Refused(block.toSpiral(), remembersNotNow)
    is CallTranslationStep.Failed -> SpiralCallTranslationStep.Failed(remembersNotNow)
}

private fun CallTranslationGesture.toSpiral(): SpiralCallTranslationGesture = when (this) {
    is CallTranslationGesture.TurnedOn -> SpiralCallTranslationGesture.TurnedOn(neverAnswered)
    CallTranslationGesture.AssistantRow -> SpiralCallTranslationGesture.AssistantRow
    is CallTranslationGesture.Language -> SpiralCallTranslationGesture.Language(neverAnswered)
    is CallTranslationGesture.InCall -> SpiralCallTranslationGesture.InCall(isLanguage)
    is CallTranslationGesture.AfterNotNow -> SpiralCallTranslationGesture.AfterNotNow(wasRow)
}

private fun SpiralCallTranslationTool.toTool() = CallTranslationTool(
    isEnabled = isEnabled,
    language = language,
    translatesIfNobodyDoes = translatesIfNobodyDoes,
    toolId = toolId,
    agentId = agentId?.let(AgentId::of),
    isEditable = isEditable,
    blocked = blocked?.toBlock(),
)

private fun CallTranslationTool.toSpiral() = SpiralCallTranslationTool(
    isEnabled = isEnabled,
    language = language,
    translatesIfNobodyDoes = translatesIfNobodyDoes,
    toolId = toolId,
    agentId = agentId?.value,
    isEditable = isEditable,
    // A store doesn't read it, the reason after one does
    blocked = blocked?.toSpiral(),
)

private fun List<ToolsTimelineEvent>.toSpiral(): List<SpiralToolsTimelineEvent> = map { (it as RustToolsTimelineEvent).inner }

/** The moment whose wire tag [triggerKind] is, by the SDK's table; null for a newer one. */
private fun momentOfWire(triggerKind: String): ToolMoment? = ToolMoment.entries.firstOrNull { spiralToolMomentWire(it.toSpiral()) == triggerKind }

/** The SDK's read as the app's values: every agent it keeps, its ids as they came. */
internal fun SpiralRoomTools.toRead() = RoomToolsRead(
    roomId = RoomId(roomId),
    agents = agents.map { agent ->
        RoomToolsAgent(
            agentId = AgentId.of(agent.agentId),
            matrixUserId = agent.matrixUserId,
            displayName = agent.displayName,
            ownerMatrixUserId = agent.ownerUserId,
            isMine = agent.isMine,
            tools = agent.tools.map { it.toTool() }.toImmutableList(),
        )
    }.toImmutableList(),
)

private fun SpiralRoomTool.toTool() = RoomTool(
    rowKey = id,
    id = toolId,
    kind = toolKind,
    triggerKind = triggerKind,
    targetLanguage = targetLanguage,
    params = params?.toParams(),
    trigger = trigger?.toTrigger(),
    appliesToViewer = when (appliesToViewer) {
        SpiralToolAppliesToViewer.YES -> ToolAppliesToViewer.Yes
        SpiralToolAppliesToViewer.NO -> ToolAppliesToViewer.No
        SpiralToolAppliesToViewer.NOT_APPLICABLE -> ToolAppliesToViewer.NotApplicable
        SpiralToolAppliesToViewer.UNKNOWN -> ToolAppliesToViewer.Unknown
    },
    toolKind = spiralToolKindFromWire(toolKind)?.toKind(),
    moment = momentOfWire(triggerKind),
)

private fun RoomToolsRead.toSpiral() = SpiralRoomTools(
    roomId = roomId.value,
    agents = agents.map { agent ->
        SpiralRoomToolsAgent(
            agentId = agent.agentId.value,
            matrixUserId = agent.matrixUserId,
            displayName = agent.displayName,
            ownerUserId = agent.ownerMatrixUserId,
            isMine = agent.isMine,
            tools = agent.tools.map { it.toSpiral() },
        )
    },
)

private fun RoomTool.toSpiral() = SpiralRoomTool(
    id = rowKey,
    toolId = id,
    toolKind = kind,
    triggerKind = triggerKind,
    targetLanguage = targetLanguage,
    params = params?.toSpiral(),
    trigger = trigger?.toSpiral(),
    appliesToViewer = when (appliesToViewer) {
        ToolAppliesToViewer.Yes -> SpiralToolAppliesToViewer.YES
        ToolAppliesToViewer.No -> SpiralToolAppliesToViewer.NO
        ToolAppliesToViewer.NotApplicable -> SpiralToolAppliesToViewer.NOT_APPLICABLE
        ToolAppliesToViewer.Unknown -> SpiralToolAppliesToViewer.UNKNOWN
    },
)

private fun SpiralCatalogLanguage.toLanguage() = CatalogLanguage(code = code, displayName = displayName)

private fun SpiralToolKind.toKind() = when (this) {
    SpiralToolKind.TRANSLATE -> RoomToolKind.Translate
    SpiralToolKind.SIMPLIFY -> RoomToolKind.Simplify
    SpiralToolKind.CORRECT -> RoomToolKind.Correct
    SpiralToolKind.REPHRASE -> RoomToolKind.Rephrase
    SpiralToolKind.SUMMARIZE -> RoomToolKind.Summarize
    SpiralToolKind.CUSTOM -> RoomToolKind.Custom
    SpiralToolKind.LIVE_TRANSLATE -> RoomToolKind.LiveTranslate
    SpiralToolKind.CALL_SUMMARY -> RoomToolKind.CallSummary
    SpiralToolKind.CALL_RECORDING -> RoomToolKind.CallRecording
}

private fun RoomToolKind.toSpiral() = when (this) {
    RoomToolKind.Translate -> SpiralToolKind.TRANSLATE
    RoomToolKind.Simplify -> SpiralToolKind.SIMPLIFY
    RoomToolKind.Correct -> SpiralToolKind.CORRECT
    RoomToolKind.Rephrase -> SpiralToolKind.REPHRASE
    RoomToolKind.Summarize -> SpiralToolKind.SUMMARIZE
    RoomToolKind.Custom -> SpiralToolKind.CUSTOM
    RoomToolKind.LiveTranslate -> SpiralToolKind.LIVE_TRANSLATE
    RoomToolKind.CallSummary -> SpiralToolKind.CALL_SUMMARY
    RoomToolKind.CallRecording -> SpiralToolKind.CALL_RECORDING
}

private fun SpiralToolMoment.toMoment() = when (this) {
    SpiralToolMoment.MESSAGES -> ToolMoment.Messages
    SpiralToolMoment.CALLS -> ToolMoment.Calls
}

private fun ToolMoment.toSpiral() = when (this) {
    ToolMoment.Messages -> SpiralToolMoment.MESSAGES
    ToolMoment.Calls -> SpiralToolMoment.CALLS
}

private fun SpiralToolParams.toParams(): ToolParams = when (this) {
    is SpiralToolParams.Translate -> ToolParams.Translate(targetLanguage)
    SpiralToolParams.Simplify -> ToolParams.Simplify
    SpiralToolParams.Correct -> ToolParams.Correct
    is SpiralToolParams.Rephrase -> ToolParams.Rephrase(instruction)
    SpiralToolParams.Summarize -> ToolParams.Summarize
    is SpiralToolParams.Custom -> ToolParams.Custom(instruction)
    is SpiralToolParams.LiveTranslate -> ToolParams.LiveTranslate(language)
    SpiralToolParams.CallSummary -> ToolParams.CallSummary
    SpiralToolParams.CallRecording -> ToolParams.CallRecording
    is SpiralToolParams.Unknown -> ToolParams.Unknown(kind)
}

private fun ToolParams.toSpiral(): SpiralToolParams = when (this) {
    is ToolParams.Translate -> SpiralToolParams.Translate(targetLanguage)
    ToolParams.Simplify -> SpiralToolParams.Simplify
    ToolParams.Correct -> SpiralToolParams.Correct
    is ToolParams.Rephrase -> SpiralToolParams.Rephrase(instruction)
    ToolParams.Summarize -> SpiralToolParams.Summarize
    is ToolParams.Custom -> SpiralToolParams.Custom(instruction)
    is ToolParams.LiveTranslate -> SpiralToolParams.LiveTranslate(language)
    ToolParams.CallSummary -> SpiralToolParams.CallSummary
    ToolParams.CallRecording -> SpiralToolParams.CallRecording
    is ToolParams.Unknown -> SpiralToolParams.Unknown(wireKind)
}

private fun SpiralAudienceScope.toScope(): AudienceScope = when (this) {
    SpiralAudienceScope.Anyone -> AudienceScope.Anyone
    SpiralAudienceScope.OwnerOnly -> AudienceScope.OwnerOnly
    SpiralAudienceScope.NonSelfNonOwner -> AudienceScope.NonSelfNonOwner
    is SpiralAudienceScope.SpecificSenders -> AudienceScope.SpecificSenders(members)
    is SpiralAudienceScope.EveryoneExcept -> AudienceScope.EveryoneExcept(members)
    is SpiralAudienceScope.Unknown -> AudienceScope.Unknown(tag, members)
}

private fun AudienceScope.toSpiral(): SpiralAudienceScope = when (this) {
    AudienceScope.Anyone -> SpiralAudienceScope.Anyone
    AudienceScope.OwnerOnly -> SpiralAudienceScope.OwnerOnly
    AudienceScope.NonSelfNonOwner -> SpiralAudienceScope.NonSelfNonOwner
    is AudienceScope.SpecificSenders -> SpiralAudienceScope.SpecificSenders(members)
    is AudienceScope.EveryoneExcept -> SpiralAudienceScope.EveryoneExcept(members)
    is AudienceScope.Unknown -> SpiralAudienceScope.Unknown(tag, members)
}

private fun SpiralTriggerKind.toTrigger(): ToolTrigger = when (this) {
    is SpiralTriggerKind.OnMessage -> ToolTrigger.OnMessage(senderScope.toScope())
    is SpiralTriggerKind.OnVoiceCall -> ToolTrigger.OnVoiceCall(speakerScope.toScope())
    is SpiralTriggerKind.Unknown -> ToolTrigger.Unknown(kind)
}

private fun ToolTrigger.toSpiral(): SpiralTriggerKind = when (this) {
    is ToolTrigger.OnMessage -> SpiralTriggerKind.OnMessage(senderScope.toSpiral())
    is ToolTrigger.OnVoiceCall -> SpiralTriggerKind.OnVoiceCall(speakerScope.toSpiral())
    is ToolTrigger.Unknown -> SpiralTriggerKind.Unknown(wireKind)
}

private fun SpiralToolFormScope.toScope() = when (this) {
    SpiralToolFormScope.ANYONE -> ToolFormScope.Anyone
    SpiralToolFormScope.NON_SELF_NON_OWNER -> ToolFormScope.NonSelfNonOwner
    SpiralToolFormScope.OWNER_ONLY -> ToolFormScope.OwnerOnly
    SpiralToolFormScope.SPECIFIC_SENDERS -> ToolFormScope.SpecificSenders
    SpiralToolFormScope.EVERYONE_EXCEPT -> ToolFormScope.EveryoneExcept
}

private fun ToolFormScope.toSpiral() = when (this) {
    ToolFormScope.Anyone -> SpiralToolFormScope.ANYONE
    ToolFormScope.NonSelfNonOwner -> SpiralToolFormScope.NON_SELF_NON_OWNER
    ToolFormScope.OwnerOnly -> SpiralToolFormScope.OWNER_ONLY
    ToolFormScope.SpecificSenders -> SpiralToolFormScope.SPECIFIC_SENDERS
    ToolFormScope.EveryoneExcept -> SpiralToolFormScope.EVERYONE_EXCEPT
}

private fun SpiralToolForm.toForm() = ToolForm(kind = kind.toKind(), language = language, instruction = instruction, scope = scope.toScope(), members = members)

private fun ToolForm.toSpiral() = SpiralToolForm(
    kind = kind.toSpiral(),
    language = language,
    instruction = instruction,
    scope = scope.toSpiral(),
    members = members
)

private fun SpiralToolLabel.toLabel() = ToolLabel(kind = toolKind?.toKind(), language = language, instruction = instruction)

private fun SpiralToolWriteError.toError() = when (this) {
    SpiralToolWriteError.CAP_REACHED -> ToolWriteError.CapReached
    SpiralToolWriteError.DUPLICATE -> ToolWriteError.Duplicate
    SpiralToolWriteError.REPLACED_GONE -> ToolWriteError.ReplacedGone
    SpiralToolWriteError.AI_CONSENT_REQUIRED -> ToolWriteError.AiConsentRequired
    SpiralToolWriteError.DOES_NOT_FIRE_HERE -> ToolWriteError.DoesNotFireHere
    SpiralToolWriteError.AGENT_DOES_NOT_JOIN_CALLS -> ToolWriteError.AgentDoesNotJoinCalls
    SpiralToolWriteError.FORBIDDEN -> ToolWriteError.Forbidden
    SpiralToolWriteError.SERVER -> ToolWriteError.Server
    SpiralToolWriteError.UNKNOWN -> ToolWriteError.Unknown
}

private fun ToolWriteError.toSpiral() = when (this) {
    ToolWriteError.CapReached -> SpiralToolWriteError.CAP_REACHED
    ToolWriteError.Duplicate -> SpiralToolWriteError.DUPLICATE
    ToolWriteError.ReplacedGone -> SpiralToolWriteError.REPLACED_GONE
    ToolWriteError.AiConsentRequired -> SpiralToolWriteError.AI_CONSENT_REQUIRED
    ToolWriteError.DoesNotFireHere -> SpiralToolWriteError.DOES_NOT_FIRE_HERE
    ToolWriteError.AgentDoesNotJoinCalls -> SpiralToolWriteError.AGENT_DOES_NOT_JOIN_CALLS
    ToolWriteError.Forbidden -> SpiralToolWriteError.FORBIDDEN
    ToolWriteError.Server -> SpiralToolWriteError.SERVER
    ToolWriteError.Unknown -> SpiralToolWriteError.UNKNOWN
}

private fun SpiralToolRow.toRow() = ToolRow(
    title = title.toLabel(),
    subtitle = when (val subtitle = subtitle) {
        null -> null
        is SpiralToolRowSubtitle.Runs -> ToolRowSubtitle.Runs(subtitle.moment?.toMoment(), subtitle.audience?.toScope())
        is SpiralToolRowSubtitle.RunsNotEditable -> ToolRowSubtitle.RunsNotEditable(subtitle.moment?.toMoment(), subtitle.audience.toScope())
        SpiralToolRowSubtitle.NeedsUpdate -> ToolRowSubtitle.NeedsUpdate
        SpiralToolRowSubtitle.Unavailable -> ToolRowSubtitle.Unavailable
    },
)

private fun SpiralPublicTool.toPublicTool() = PublicTool(
    id = toolId,
    kind = kind,
    trigger = trigger,
    targetLanguage = targetLanguage,
    label = spiralToolPublicLabel(kind, targetLanguage).toLabel(),
)

private fun PublicTool.toSpiral() = SpiralPublicTool(toolId = id, kind = kind, trigger = trigger, targetLanguage = targetLanguage)

private fun SpiralToolsSeedAgent.toSeedAgent() = ToolsSeedAgent(agentUserId, ownerUserId, tools.map { it.toPublicTool() })

private fun ToolsSeedAgent.toSpiral() = SpiralToolsSeedAgent(agentUserId = agentUserId, ownerUserId = ownerUserId, tools = tools.map { it.toSpiral() })

internal fun SpiralToolsRow.toRow() = ToolsRow(
    lines = lines.map { line ->
        when (line) {
            is SpiralToolsRowLine.TurnedOn -> ToolsRowLine.TurnedOn(line.byYou, line.tool.toLabel())
            is SpiralToolsRowLine.TurnedOff -> ToolsRowLine.TurnedOff(line.byYou, line.tool.toLabel())
            is SpiralToolsRowLine.TurnedOffBySystem -> ToolsRowLine.TurnedOffBySystem(line.tool.toLabel())
            is SpiralToolsRowLine.LanguageChanged -> ToolsRowLine.LanguageChanged(line.byYou, line.from, line.to)
            is SpiralToolsRowLine.Changed -> ToolsRowLine.Changed(line.byYou, line.tool.toLabel())
            is SpiralToolsRowLine.Snapshot -> ToolsRowLine.Snapshot(line.tools.map { it.toLabel() })
            SpiralToolsRowLine.Updated -> ToolsRowLine.Updated
        }
    },
    isByYou = isByYou,
)
