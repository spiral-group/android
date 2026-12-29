/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.impl.sheet

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolLabel
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.agents.api.tools.ToolRow
import io.element.android.libraries.agents.api.tools.ToolRowSubtitle
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.persistentListOf

class ToolsSheetStatePreviewParam : PreviewParameterProvider<ToolsSheetState> {
    override val values = sequenceOf(
        aToolsSheetState(SheetContent.Loaded(persistentListOf(anOwnGroup()), persistentListOf())),
        aToolsSheetState(SheetContent.Loaded(persistentListOf(anOwnGroup(tools = false)), persistentListOf())),
        aToolsSheetState(SheetContent.Loaded(persistentListOf(), persistentListOf(anOtherGroup()))),
        aToolsSheetState(
            SheetContent.Loaded(
                persistentListOf(anOwnGroup(), anOwnGroup(id = "b", name = "Atlas", tools = false, add = AddRows.CatalogFailed)),
                persistentListOf(anOtherGroup())
            )
        ),
        aToolsSheetState(SheetContent.Loading),
        aToolsSheetState(SheetContent.Failed),
        aToolsSheetState(
            SheetContent.Loaded(persistentListOf(anOwnGroup(tools = false, add = AddRows.CatalogLoading)), persistentListOf()),
            removing = AgentId.of("a")
        ),
        aToolsSheetState(
            SheetContent.Loaded(persistentListOf(anOwnGroup()), persistentListOf()),
            dialog = SheetDialog.TurnOffFailed(AgentId.of("a"), ToolWriteError.Forbidden),
        ),
        // 8 As a room admin sees it (operator, 2026-12-04): «Remove from chat» on others' agents, one without tools listed for it, and
        // the invited, own and someone else's, «Pending»
        aToolsSheetState(
            SheetContent.Loaded(
                yours = persistentListOf(anOwnGroup()),
                others = persistentListOf(anOtherGroup(canRemove = true), anOtherGroup("d", "Orbit", tools = false, canRemove = true)),
                yoursPending = persistentListOf(aPendingAgent("e", "Atlas")),
                othersPending = persistentListOf(aPendingAgent("f", "Lumen")),
            )
        ),
        // 9 Its question for a joined agent
        aToolsSheetState(
            SheetContent.Loaded(persistentListOf(), persistentListOf(anOtherGroup(canRemove = true))),
            dialog = SheetDialog.ConfirmRemoveFromChat(UserId("@assistant-c:spiral.test"), "Juno", isPending = false),
        ),
        // 10 And for an invite, which it cancels
        aToolsSheetState(
            SheetContent.Loaded(persistentListOf(), persistentListOf(), othersPending = persistentListOf(aPendingAgent("f", "Lumen"))),
            dialog = SheetDialog.ConfirmRemoveFromChat(UserId("@assistant-f:spiral.test"), "Lumen", isPending = true),
        ),
        // 11 A just-added agent joining the chat (1.0.4): its quick kinds' place says so
        aToolsSheetState(SheetContent.Loaded(persistentListOf(anOwnGroup(tools = false, add = AddRows.CatalogJoining)), persistentListOf())),
        // 12 No agents, for someone the room doesn't let invite: they can't add one, and whom to ask
        aToolsSheetState(SheetContent.Loaded(persistentListOf(), persistentListOf()), canAddAgent = false),
    )
}

/**
 * A tool the form can't say, as the SDK's rules row it (`RunsNotEditable`) and what a tap on it asks. Not among the approved looks
 * (tests/spiral-ui/recorded.txt): the words wait for iOS's.
 */
class NotEditableToolsSheetStatePreviewParam : PreviewParameterProvider<ToolsSheetState> {
    private val group = anOwnGroup().copy(
        tools = persistentListOf(
            ToolRowItem(
                "t4",
                RoomToolKind.LiveTranslate,
                ToolRow(
                    ToolLabel(RoomToolKind.LiveTranslate, language = "uk"),
                    ToolRowSubtitle.RunsNotEditable(ToolMoment.Calls, AudienceScope.SpecificSenders(listOf("@b:spiral.test"))),
                ),
            ),
            ToolRowItem(
                "t5",
                RoomToolKind.Translate,
                ToolRow(ToolLabel(RoomToolKind.Translate, language = "en"), ToolRowSubtitle.RunsNotEditable(ToolMoment.Calls, AudienceScope.Anyone)),
            ),
        )
    )

    override val values = sequenceOf(
        aToolsSheetState(SheetContent.Loaded(persistentListOf(group), persistentListOf())),
        aToolsSheetState(SheetContent.Loaded(persistentListOf(group), persistentListOf()), dialog = SheetDialog.NotEditableHere(AgentId.of("a"), "t4")),
    )
}

internal fun aToolsSheetState(
    content: SheetContent,
    removing: AgentId? = null,
    dialog: SheetDialog? = null,
    canAddAgent: Boolean = true,
) = ToolsSheetState(
    roomName = "Weekend trip",
    content = content,
    canAddAgent = canAddAgent,
    removingAgentId = removing,
    removingUserId = null,
    dialog = dialog,
    eventSink = {},
)

private fun anAgent(id: String, name: String) = AgentHeader(AgentId.of(id), "@assistant-$id:spiral.test", name, null)

private fun anOwnGroup(
    id: String = "a",
    name: String = "Nova",
    tools: Boolean = true,
    add: AddRows = if (tools) AddRows.AddTool else AddRows.Quick(persistentListOf(RoomToolKind.Translate, RoomToolKind.CallSummary), hasMore = true),
) = OwnAgentGroup(
    agent = anAgent(id, name),
    canRemove = true,
    tools = if (tools) {
        persistentListOf(
            ToolRowItem(
                "t1",
                RoomToolKind.Translate,
                ToolRow(ToolLabel(RoomToolKind.Translate, language = "uk"), ToolRowSubtitle.Runs(ToolMoment.Messages, AudienceScope.Anyone))
            ),
            ToolRowItem("t2", RoomToolKind.Rephrase, ToolRow(ToolLabel(RoomToolKind.Rephrase, instruction = "Make it polite"), ToolRowSubtitle.NeedsUpdate)),
            ToolRowItem("t3", RoomToolKind.CallSummary, ToolRow(ToolLabel(RoomToolKind.CallSummary), ToolRowSubtitle.Unavailable)),
        )
    } else {
        persistentListOf()
    },
    add = add,
)

private fun anOtherGroup(id: String = "c", name: String = "Juno", tools: Boolean = true, canRemove: Boolean = false) = OtherAgentGroup(
    agent = anAgent(id, name),
    ownerName = "Alice",
    tools = if (tools) {
        persistentListOf(
            ToolRowItem(
                "simplify.on_message.1.0",
                RoomToolKind.Simplify,
                ToolRow(ToolLabel(RoomToolKind.Simplify), ToolRowSubtitle.Runs(ToolMoment.Messages, null))
            ),
        )
    } else {
        persistentListOf()
    },
    canRemove = canRemove,
)

private fun aPendingAgent(id: String, name: String) = PendingAgent(UserId("@assistant-$id:spiral.test"), name, null, canRemove = true)
