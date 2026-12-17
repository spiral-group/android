/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.chats

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.detail.AgentChatRow
import io.element.android.features.agents.impl.detail.AgentChatsState
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.persistentListOf

internal class AgentChatListStatePreviewParam : PreviewParameterProvider<AgentChatListState> {
    override val values = sequenceOf(
        anAgentChatListState(
            AgentChatsState.Rows(
                persistentListOf(
                    AgentChatRow(RoomId("!dm:spiral.md"), AgentRoomTitle.OwnerDm, isDm = true, tools = persistentListOf()),
                    AgentChatRow(
                        RoomId("!family:spiral.md"),
                        AgentRoomTitle.Name("Family"),
                        isDm = false,
                        tools = persistentListOf(
                            AgentRoomTool("t1", RoomToolKind.Translate, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf("en"))
                        ),
                    ),
                )
            )
        ),
        anAgentChatListState(AgentChatsState.Loading(count = 3)),
        anAgentChatListState(AgentChatsState.Empty),
        anAgentChatListState(AgentChatsState.Failed, line = SyncLine.NoConnection),
    )
}

internal fun anAgentChatListState(
    chats: AgentChatsState,
    line: SyncLine? = null,
) = AgentChatListState(
    chats = chats,
    isGone = false,
    line = line,
    eventSink = {},
)
