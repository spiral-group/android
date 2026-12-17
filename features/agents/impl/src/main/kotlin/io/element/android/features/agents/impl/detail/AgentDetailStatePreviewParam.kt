/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import io.element.android.features.agents.impl.common.AgentStatus
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.agents.api.tools.AudienceScope
import io.element.android.libraries.agents.api.tools.RoomToolKind
import io.element.android.libraries.agents.api.tools.ToolMoment
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.persistentListOf

internal class AgentDetailStatePreviewParam : PreviewParameterProvider<AgentDetailState> {
    override val values = sequenceOf(
        // Loading: from the tab's card, and without one
        anAgentDetailState(
            chats = AgentChatsState.Loading(3),
            pause = PauseSwitch(isOn = false, isEnabled = false),
            waiting = CountSlot.Loading,
            blocked = CountSlot.Loading,
        ),
        anAgentDetailState(
            hero = null,
            chats = AgentChatsState.Loading(1),
            pause = PauseSwitch(isOn = false, isEnabled = false),
            waiting = CountSlot.Loading,
            blocked = CountSlot.Loading,
        ),
        anAgentDetailState(),
        anAgentDetailState(hero = aHero(isPersonalAssistant = false), showsCalls = false),
        anAgentDetailState(verifications = VerificationBanner(count = 1, first = VerificationId.of("v1"))),
        anAgentDetailState(verifications = VerificationBanner(count = 3, first = VerificationId.of("v1"))),
        anAgentDetailState(chats = AgentChatsState.Empty),
        anAgentDetailState(chats = AgentChatsState.Failed, waiting = CountSlot.Unknown, blocked = CountSlot.Unknown),
        anAgentDetailState(hero = aHero(status = AgentStatus.Paused), pause = PauseSwitch(isOn = true, isEnabled = true)),
        anAgentDetailState(waiting = CountSlot.Count(4), blocked = CountSlot.Count(50, isMore = true), line = SyncLine.NoConnection),
        anAgentDetailState(hero = aHero(name = "An assistant whose name is long enough to need a second line in the hero")),
        anAgentDetailState(addToChat = AddToChatState.InProgress),
        anAgentDetailState(addToChat = AddToChatState.NothingToPick),
        anAgentDetailState(addToChat = AddToChatState.AlreadyInChat),
        anAgentDetailState(addToChat = AddToChatState.Failed),
        // The person left their chat with it (iOS 1.0.4)
        anAgentDetailState(isOwnerDmUnreachable = true),
    )
}

internal fun aHero(
    name: String = "Olena · assistant",
    isPersonalAssistant: Boolean = true,
    status: AgentStatus? = AgentStatus.Online,
) = AgentHero(
    userId = UserId("@assistant-olena:spiral.md"),
    name = name,
    avatarUrl = null,
    isPersonalAssistant = isPersonalAssistant,
    status = status,
)

internal fun anAgentDetailState(
    hero: AgentHero? = aHero(),
    isOwnerDmUnreachable: Boolean = false,
    verifications: VerificationBanner? = null,
    chats: AgentChatsState = AgentChatsState.Rows(
        persistentListOf(
            AgentChatRow(RoomId("!dm:spiral.md"), AgentRoomTitle.OwnerDm, isDm = true, tools = persistentListOf()),
            AgentChatRow(
                roomId = RoomId("!olia:spiral.md"),
                title = AgentRoomTitle.Name("Olia"),
                isDm = true,
                tools = persistentListOf(AgentRoomTool("t1", RoomToolKind.Translate, ToolMoment.Messages, AudienceScope.Anyone, persistentListOf("uk"))),
            ),
            AgentChatRow(
                roomId = RoomId("!coffee:spiral.md"),
                title = AgentRoomTitle.Name("Coffee break"),
                isDm = false,
                tools = persistentListOf(AgentRoomTool("t2", RoomToolKind.CallSummary, ToolMoment.Calls, AudienceScope.Anyone, persistentListOf())),
            ),
        )
    ),
    showsCalls: Boolean = true,
    pause: PauseSwitch = PauseSwitch(isOn = false, isEnabled = true),
    waiting: CountSlot = CountSlot.Count(0),
    blocked: CountSlot = CountSlot.Count(2),
    addToChat: AddToChatState = AddToChatState.Idle,
    isOpeningChat: Boolean = false,
    isGone: Boolean = false,
    line: SyncLine? = null,
    eventSink: (AgentDetailEvent) -> Unit = {},
) = AgentDetailState(
    hero = hero,
    isOwnerDmUnreachable = isOwnerDmUnreachable,
    verifications = verifications,
    chats = chats,
    showsCalls = showsCalls,
    pause = pause,
    waiting = waiting,
    blocked = blocked,
    addToChat = addToChat,
    isOpeningChat = isOpeningChat,
    isGone = isGone,
    line = line,
    snackbarMessage = null,
    eventSink = eventSink,
)
