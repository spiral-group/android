/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.tools

import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.matrix.api.spiral.SpiralRoom

/**
 * The rules of room tools, which are the SDK's (`spiral-platform::tools`, DECISIONS 2026-12-06 «The room tools rules the Rust module
 * carries»; 219 golden vectors there). Every call is pure, synchronous and quick; none fails. What stays the app's: the words, the screens,
 * the HTTP and its retries, the AI consent sheet, the banner's rotation and the language names.
 */
interface RoomToolsRules {
    // The wire

    /** The body of `GET /rooms/{room}/tools`; null when it isn't the read. */
    fun parseRoomTools(body: String): RoomToolsRead?

    /** The body of `GET …/tools/catalog`; null when it isn't one. */
    fun parseCatalog(body: String): ToolCatalog?

    /** What a catalogue's `available_tool_kinds` offers. */
    fun offer(availableToolKinds: List<String>): ToolOffer

    /** The body of `POST …/tools`; [replacesToolId] makes it an edit. */
    fun armBody(params: ToolParams, trigger: ToolTrigger, replacesToolId: String?): String

    /**
     * Why a write failed, from its HTTP [status] (0 when no answer came) and the problem's [problemType], never its prose. [kind] is the
     * tool the write was about; null for a turn-off.
     */
    fun writeError(status: Int, problemType: String?, kind: RoomToolKind?): ToolWriteError

    // The kinds

    /** Every kind this build knows, in the catalogue's order. */
    fun kinds(): List<RoomToolKind>

    /** The kind's wire tag. */
    fun kindWire(kind: RoomToolKind): String

    /** The kind of a wire tag; null for one newer than this build. */
    fun kindFromWire(wire: String): RoomToolKind?

    fun kindMoment(kind: RoomToolKind): ToolMoment

    fun kindNeedsLanguage(kind: RoomToolKind): Boolean

    fun kindNeedsInstruction(kind: RoomToolKind): Boolean

    /** A moment's wire tag (`on_message`, `on_voice_call`). */
    fun momentWire(moment: ToolMoment): String

    /** The moment of a trigger's wire tag; null for one newer than this build. */
    fun momentOf(triggerKind: String): ToolMoment?

    /** The name everyone sees: the banner, the gray rows, others' agents. */
    fun publicLabel(kind: String, targetLanguage: String?): ToolLabel

    /** A scope as the wire says it in a bare tag and its members (the agent page's tools), by the SDK's rule. */
    fun scopeOf(tag: String, members: List<String>): AudienceScope

    // The arm form

    fun formNew(kind: RoomToolKind): ToolForm

    /** The form of an armed tool; null when it isn't editable here: such a tool is only turned off. */
    fun formForEdit(params: ToolParams, trigger: ToolTrigger): ToolForm?

    /** Whether «Turn on» or «Save» is enabled. */
    fun formCanSubmit(form: ToolForm, isSubmitting: Boolean): Boolean

    /** What the form sends as `params`, trimmed. */
    fun formParams(form: ToolForm): ToolParams

    /** What the form sends as `trigger`. */
    fun formTrigger(form: ToolForm): ToolTrigger

    /** Whether a choice of «Who» takes people: the form shows its people row. */
    fun formScopeNeedsMembers(scope: ToolFormScope): Boolean

    /** The choices of «Who» while [current] is chosen. */
    fun formOfferedScopes(current: ToolFormScope): List<ToolFormScope>

    // The chat's tools list

    /** The row of a tool of one of the person's own agents; [availableToolKinds] is that agent's catalogue's, null while unread. */
    fun ownToolRow(tool: RoomTool, availableToolKinds: List<String>?): ToolRow

    /** The row of somebody else's tool. */
    fun othersToolRow(tool: RoomTool): ToolRow

    /** What a tap on [tool]'s row opens; [isMine] is the read's word, never the owner's MXID. */
    fun toolTap(tool: RoomTool, isMine: Boolean, availableToolKinds: List<String>?): ToolRowTap

    // The chat's call translation

    /**
     * What [room] and this phone's [listenLanguage] say of it. The agent is [agentId] when it is one of the person's in the room, else the
     * first of theirs there; an armed tool of any of them comes first.
     */
    fun callTranslation(room: RoomToolsRead, agentId: AgentId?, listenLanguage: String?): CallTranslationTool

    /**
     * A store of [wanted] for what the person did; of [wanted] neither [CallTranslationTool.toolId], [CallTranslationTool.isEditable] nor
     * [CallTranslationTool.blocked] is read. Close it when it ends.
     */
    fun callTranslationWrite(wanted: CallTranslationTool, gesture: CallTranslationGesture): CallTranslationWrite

    /**
     * The reason to show beside «my assistant translates» after a store that ended with [step] for a [gesture]. [shown]: the one shown before it.
     * [chat]: the call translation as it was read after it; null when it wasn't. A page that opens shows its read's own
     * [CallTranslationTool.blocked].
     */
    fun callTranslationReason(
        step: CallTranslationStep.End,
        shown: CallTranslationBlock?,
        gesture: CallTranslationGesture,
        chat: CallTranslationTool?,
    ): CallTranslationBlock?

    // The timeline

    /** Read one timeline event's original JSON for [ownUserId]; never fails. Close it when its item leaves the window. */
    fun timelineEvent(rawJson: String, ownUserId: String): ToolsTimelineEvent

    /**
     * A membership item of [room]'s loaded window with no original JSON, because the timeline redacted the event live: read with the
     * room's member state of [userId] from the local store (`Room.spiralToolsRedactedMembership`). A leave or kick redacted live still
     * takes the agent's tools out of the banner. Make it again when the item changes; close it as any other. Fails when the store
     * couldn't be read twice in a row (SDK spiral.23, `StoreUnavailable`): never «no membership»; ask again on the timeline's next diff,
     * with [unsettledMembership] standing in meanwhile.
     */
    suspend fun redactedMembership(room: SpiralRoom, eventId: String, userId: String, originServerTsMs: Long): Result<ToolsTimelineEvent>

    /**
     * The same membership not settled (`spiralToolsRedactedMembershipEvent` with no member state): the banner reads it by the member's
     * next membership in the window. What stands in for a [redactedMembership] that failed; close it as any other.
     */
    fun unsettledMembership(eventId: String, userId: String, originServerTsMs: Long, ownUserId: String): ToolsTimelineEvent

    /** The banner's seed of a room's read. */
    fun seed(read: RoomToolsRead): List<ToolsSeedAgent>

    /**
     * The banner's items. [events] are every event of the loaded window, in timeline order; [seedAtMs] is when the seed's read started, by
     * the phone's clock. An empty seed until one landed.
     */
    fun banner(events: List<ToolsTimelineEvent>, seed: List<ToolsSeedAgent>, seedAtMs: Long): List<ToolsBannerItem>

    /** The local agents' re-joins in the window the seed must be read again for, by event id, in timeline order (A9b). */
    fun seedRejoins(events: List<ToolsTimelineEvent>, ownUserId: String, notBeforeMs: Long?): List<String>

    /** The server's time of the newest event in the window; null for a window without one. */
    fun newestServerTime(events: List<ToolsTimelineEvent>): Long?

    /** The row of a `com.spiral.tools` state event; null for no row. [rawJson] null when it isn't at hand. */
    fun stateRow(rawJson: String?, sender: String, stateKey: String, ownUserId: String): ToolsRow?

    /** The row of the `com.spiral.tools.changed` message that stands in for the state; null for no row. */
    fun fallbackRow(rawJson: String?, sender: String, ownUserId: String): ToolsRow?

    companion object {
        /** The state event of an agent's tools. */
        const val STATE_TYPE = "com.spiral.tools"
    }
}
