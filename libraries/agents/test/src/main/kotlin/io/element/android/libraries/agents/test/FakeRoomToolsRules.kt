/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.test

import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.CallTranslationBlock
import io.element.android.libraries.agents.api.tools.CallTranslationGesture
import io.element.android.libraries.agents.api.tools.CallTranslationStep
import io.element.android.libraries.agents.api.tools.CallTranslationTool
import io.element.android.libraries.agents.api.tools.CallTranslationWrite
import io.element.android.libraries.agents.api.tools.RoomTool
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.RoomToolsRules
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
import io.element.android.libraries.agents.api.tools.ToolsSeedAgent
import io.element.android.libraries.agents.api.tools.ToolsTimelineEvent
import io.element.android.libraries.matrix.api.spiral.SpiralRoom

/**
 * A stand-in for the SDK's rules in JVM tests, which can't load the SDK. Its defaults are the plainest answers a screen can be tested
 * with, not the rules: those are proven by the SDK's vectors and, through the app's own wrapper, on a device
 * (`libraries/matrix/impl/src/androidTest`, `RoomToolsVectorsTest`). A test that depends on an answer says it with a lambda.
 */
class FakeRoomToolsRules(
    private val parseRoomToolsResult: (String) -> RoomToolsRead? = { null },
    private val parseCatalogResult: (String) -> ToolCatalog? = { null },
    private val offerResult: (List<String>) -> ToolOffer = { available -> plainOffer(available) },
    private val armBodyResult: (ToolParams, ToolTrigger, String?) -> String = { params, trigger, replaces ->
        """{"params":{"kind":"${params.wire()}"},"trigger":{"kind":"${trigger.wire()}"}${replaces?.let { ""","replaces_tool_id":"$it"""" }.orEmpty()}}"""
    },
    private val writeErrorResult: (Int, String?, RoomToolKind?) -> ToolWriteError = { _, _, _ -> ToolWriteError.Unknown },
    private val formForEditResult: (ToolParams, ToolTrigger) -> ToolForm? = { params, trigger -> plainForm(params, trigger) },
    private val formCanSubmitResult: (ToolForm, Boolean) -> Boolean = { _, isSubmitting -> !isSubmitting },
    private val formScopeNeedsMembersResult: (ToolFormScope) -> Boolean = { it == ToolFormScope.SpecificSenders || it == ToolFormScope.EveryoneExcept },
    private val ownToolRowResult: (RoomTool, List<String>?) -> ToolRow = { tool, _ -> plainRow(tool) },
    private val othersToolRowResult: (RoomTool) -> ToolRow = { tool -> plainRow(tool) },
    private val toolTapResult: (RoomTool, Boolean, List<String>?) -> ToolRowTap = { tool, isMine, _ ->
        if (isMine && tool.id != null && tool.toolKind != null) ToolRowTap.EditForm(tool.toolKind!!) else ToolRowTap.Detail
    },
    private val seedResult: (RoomToolsRead) -> List<ToolsSeedAgent> = { emptyList() },
    private val bannerResult: (List<ToolsTimelineEvent>, List<ToolsSeedAgent>, Long) -> List<ToolsBannerItem> = { _, _, _ -> emptyList() },
    private val seedRejoinsResult: (List<ToolsTimelineEvent>, String, Long?) -> List<String> = { _, _, _ -> emptyList() },
    private val newestServerTimeResult: (List<ToolsTimelineEvent>) -> Long? = { events -> events.mapNotNull { it.originServerTs }.maxOrNull() },
    private val stateRowResult: (String?, String, String, String) -> ToolsRow? = { _, _, _, _ -> null },
    private val fallbackRowResult: (String?, String, String) -> ToolsRow? = { _, _, _ -> null },
    private val redactedMembershipResult: ((String, String, Long) -> Result<ToolsTimelineEvent>)? = null,
    /** By default no tool: the phone's language, for the agent asked for. */
    private val callTranslationResult: (RoomToolsRead, AgentId?, String?) -> CallTranslationTool = { _, agentId, language ->
        CallTranslationTool(language != null, language.orEmpty(), translatesIfNobodyDoes = false, toolId = null, agentId = agentId, isEditable = true)
    },
    private val callTranslationWriteResult: (CallTranslationTool, CallTranslationGesture) -> CallTranslationWrite = { _, _ ->
        FakeCallTranslationWrite(emptyList())
    },
    /** By default what the store said. */
    private val callTranslationReasonResult: (
        CallTranslationStep.End,
        CallTranslationBlock?,
        CallTranslationGesture,
        CallTranslationTool?,
    ) -> CallTranslationBlock? = { step, _, _, _ ->
        (step as? CallTranslationStep.Store)?.blocked ?: (step as? CallTranslationStep.Refused)?.block
    },
) : RoomToolsRules {
    /** Every event this made, to check that each was closed. */
    val timelineEvents = mutableListOf<FakeToolsTimelineEvent>()

    override fun parseRoomTools(body: String) = parseRoomToolsResult(body)

    override fun parseCatalog(body: String) = parseCatalogResult(body)

    override fun offer(availableToolKinds: List<String>): ToolOffer = offerResult(availableToolKinds)

    override fun armBody(params: ToolParams, trigger: ToolTrigger, replacesToolId: String?) = armBodyResult(params, trigger, replacesToolId)

    override fun writeError(status: Int, problemType: String?, kind: RoomToolKind?) = writeErrorResult(status, problemType, kind)

    override fun kinds(): List<RoomToolKind> = RoomToolKind.entries

    override fun kindWire(kind: RoomToolKind): String = wireOf(kind)

    override fun kindFromWire(wire: String): RoomToolKind? = RoomToolKind.entries.firstOrNull { wireOf(it) == wire }

    override fun kindMoment(kind: RoomToolKind): ToolMoment = momentOf(kind)

    override fun kindNeedsLanguage(kind: RoomToolKind) = kind == RoomToolKind.Translate || kind == RoomToolKind.LiveTranslate

    override fun kindNeedsInstruction(kind: RoomToolKind) = kind == RoomToolKind.Rephrase || kind == RoomToolKind.Custom

    override fun momentWire(moment: ToolMoment): String = if (moment == ToolMoment.Messages) "on_message" else "on_voice_call"

    override fun momentOf(triggerKind: String): ToolMoment? = when (triggerKind) {
        "on_message" -> ToolMoment.Messages
        "on_voice_call" -> ToolMoment.Calls
        else -> null
    }

    override fun publicLabel(kind: String, targetLanguage: String?) = ToolLabel(kindFromWire(kind), language = targetLanguage)

    override fun scopeOf(tag: String, members: List<String>): AudienceScope = when (tag) {
        "anyone" -> AudienceScope.Anyone
        "owner_only" -> AudienceScope.OwnerOnly
        "non_self_non_owner" -> AudienceScope.NonSelfNonOwner
        "specific_senders" -> AudienceScope.SpecificSenders(members)
        "everyone_except" -> AudienceScope.EveryoneExcept(members)
        else -> AudienceScope.Unknown(tag, members)
    }

    override fun formNew(kind: RoomToolKind) = ToolForm(kind, language = "", instruction = "", scope = ToolFormScope.Anyone, members = emptyList())

    override fun formForEdit(params: ToolParams, trigger: ToolTrigger) = formForEditResult(params, trigger)

    override fun formCanSubmit(form: ToolForm, isSubmitting: Boolean) = formCanSubmitResult(form, isSubmitting)

    override fun formParams(form: ToolForm): ToolParams = when (form.kind) {
        RoomToolKind.Translate -> ToolParams.Translate(form.language)
        RoomToolKind.Simplify -> ToolParams.Simplify
        RoomToolKind.Correct -> ToolParams.Correct
        RoomToolKind.Rephrase -> ToolParams.Rephrase(form.instruction)
        RoomToolKind.Summarize -> ToolParams.Summarize
        RoomToolKind.Custom -> ToolParams.Custom(form.instruction)
        RoomToolKind.LiveTranslate -> ToolParams.LiveTranslate(form.language)
        RoomToolKind.CallSummary -> ToolParams.CallSummary
        RoomToolKind.CallRecording -> ToolParams.CallRecording
    }

    override fun formTrigger(form: ToolForm): ToolTrigger = when (momentOf(form.kind)) {
        ToolMoment.Calls -> ToolTrigger.OnVoiceCall(AudienceScope.Anyone)
        ToolMoment.Messages -> ToolTrigger.OnMessage(
            when (form.scope) {
                ToolFormScope.Anyone -> AudienceScope.Anyone
                ToolFormScope.NonSelfNonOwner -> AudienceScope.NonSelfNonOwner
                ToolFormScope.OwnerOnly -> AudienceScope.OwnerOnly
                ToolFormScope.SpecificSenders -> AudienceScope.SpecificSenders(form.members)
                ToolFormScope.EveryoneExcept -> AudienceScope.EveryoneExcept(form.members)
            }
        )
    }

    override fun formScopeNeedsMembers(scope: ToolFormScope) = formScopeNeedsMembersResult(scope)

    override fun formOfferedScopes(current: ToolFormScope) =
        ToolFormScope.entries.filter { it != ToolFormScope.EveryoneExcept || current == ToolFormScope.EveryoneExcept }

    override fun ownToolRow(tool: RoomTool, availableToolKinds: List<String>?) = ownToolRowResult(tool, availableToolKinds)

    override fun othersToolRow(tool: RoomTool) = othersToolRowResult(tool)

    override fun toolTap(tool: RoomTool, isMine: Boolean, availableToolKinds: List<String>?) = toolTapResult(tool, isMine, availableToolKinds)

    override fun callTranslation(room: RoomToolsRead, agentId: AgentId?, listenLanguage: String?) = callTranslationResult(room, agentId, listenLanguage)

    override fun callTranslationWrite(wanted: CallTranslationTool, gesture: CallTranslationGesture) = callTranslationWriteResult(wanted, gesture)

    override fun callTranslationReason(
        step: CallTranslationStep.End,
        shown: CallTranslationBlock?,
        gesture: CallTranslationGesture,
        chat: CallTranslationTool?,
    ) = callTranslationReasonResult(step, shown, gesture, chat)

    override fun timelineEvent(rawJson: String, ownUserId: String): ToolsTimelineEvent =
        FakeToolsTimelineEvent(rawJson, TIME.find(rawJson)?.groupValues?.get(1)?.toLong()).also { timelineEvents += it }

    /** Every redacted membership asked for: the event id, the member and the time. */
    val redactedMemberships = mutableListOf<Triple<String, String, Long>>()

    override suspend fun redactedMembership(room: SpiralRoom, eventId: String, userId: String, originServerTsMs: Long): Result<ToolsTimelineEvent> {
        redactedMemberships += Triple(eventId, userId, originServerTsMs)
        redactedMembershipResult?.let { return it(eventId, userId, originServerTsMs) }
        return Result.success(FakeToolsTimelineEvent("""{"redacted_membership":"$eventId","user":"$userId"}""", originServerTsMs).also { timelineEvents += it })
    }

    override fun unsettledMembership(eventId: String, userId: String, originServerTsMs: Long, ownUserId: String): ToolsTimelineEvent =
        FakeToolsTimelineEvent("""{"unsettled_membership":"$eventId","user":"$userId"}""", originServerTsMs).also { timelineEvents += it }

    override fun seed(read: RoomToolsRead) = seedResult(read)

    override fun banner(events: List<ToolsTimelineEvent>, seed: List<ToolsSeedAgent>, seedAtMs: Long): List<ToolsBannerItem> {
        check(events.none { (it as FakeToolsTimelineEvent).isClosed }) { "an event was used after it was closed" }
        return bannerResult(events, seed, seedAtMs)
    }

    override fun seedRejoins(events: List<ToolsTimelineEvent>, ownUserId: String, notBeforeMs: Long?) = seedRejoinsResult(events, ownUserId, notBeforeMs)

    override fun newestServerTime(events: List<ToolsTimelineEvent>) = newestServerTimeResult(events)

    override fun stateRow(rawJson: String?, sender: String, stateKey: String, ownUserId: String) = stateRowResult(rawJson, sender, stateKey, ownUserId)

    override fun fallbackRow(rawJson: String?, sender: String, ownUserId: String) = fallbackRowResult(rawJson, sender, ownUserId)

    companion object {
        private val TIME = Regex(""""origin_server_ts"\s*:\s*(\d+)""")

        /** `live_translate` for [RoomToolKind.LiveTranslate]. */
        fun wireOf(kind: RoomToolKind): String = kind.name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

        fun momentOf(kind: RoomToolKind): ToolMoment = when (kind) {
            RoomToolKind.LiveTranslate, RoomToolKind.CallSummary, RoomToolKind.CallRecording -> ToolMoment.Calls
            else -> ToolMoment.Messages
        }

        private fun ToolParams.wire() = when (this) {
            is ToolParams.Unknown -> wireKind
            else -> wireOf(RoomToolKind.valueOf(this::class.simpleName!!))
        }

        private fun ToolTrigger.wire() = when (this) {
            is ToolTrigger.OnMessage -> "on_message"
            is ToolTrigger.OnVoiceCall -> "on_voice_call"
            is ToolTrigger.Unknown -> wireKind
        }

        private fun plainForm(params: ToolParams, trigger: ToolTrigger): ToolForm? {
            val kind = RoomToolKind.entries.firstOrNull { it.name == params::class.simpleName } ?: return null
            val scope = (trigger as? ToolTrigger.OnMessage)?.senderScope ?: AudienceScope.Anyone
            return ToolForm(
                kind = kind,
                language = (params as? ToolParams.Translate)?.targetLanguage ?: (params as? ToolParams.LiveTranslate)?.language.orEmpty(),
                instruction = (params as? ToolParams.Rephrase)?.instruction ?: (params as? ToolParams.Custom)?.instruction.orEmpty(),
                scope = when (scope) {
                    AudienceScope.Anyone -> ToolFormScope.Anyone
                    AudienceScope.OwnerOnly -> ToolFormScope.OwnerOnly
                    AudienceScope.NonSelfNonOwner -> ToolFormScope.NonSelfNonOwner
                    is AudienceScope.SpecificSenders -> ToolFormScope.SpecificSenders
                    is AudienceScope.EveryoneExcept -> ToolFormScope.EveryoneExcept
                    is AudienceScope.Unknown -> return null
                },
                members = (scope as? AudienceScope.SpecificSenders)?.members ?: (scope as? AudienceScope.EveryoneExcept)?.members.orEmpty(),
            )
        }

        private fun plainOffer(available: List<String>): ToolOffer {
            val kinds = RoomToolKind.entries.filter { wireOf(it) in available }
            return ToolOffer(
                kinds = kinds,
                text = kinds.filter { momentOf(it) == ToolMoment.Messages },
                calls = kinds.filter { momentOf(it) == ToolMoment.Calls },
                quick = kinds.take(2),
                hasMoreThanQuick = kinds.size > 2,
            )
        }

        private fun plainRow(tool: RoomTool) = ToolRow(
            title = ToolLabel(tool.toolKind, language = tool.targetLanguage),
            subtitle = ToolRowSubtitle.Runs(tool.moment, (tool.trigger as? ToolTrigger.OnMessage)?.senderScope),
        )
    }
}

/** One event as the stand-in read it: its raw JSON, kept to be looked at. */
class FakeToolsTimelineEvent(val rawJson: String, override val originServerTs: Long?) : ToolsTimelineEvent {
    var isClosed = false
        private set

    override fun close() {
        isClosed = true
    }
}
