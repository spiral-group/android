/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.detail

import androidx.compose.runtime.Immutable
import io.element.android.features.agents.impl.common.AgentStatus
import io.element.android.libraries.agents.api.model.AgentRoomTool
import io.element.android.libraries.agents.api.model.VerificationId
import io.element.android.libraries.agents.api.rules.AgentRoomTitle
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.platformsync.api.SyncLine
import kotlinx.collections.immutable.ImmutableList

/** One agent (W5 § 4). The page's shape comes from the tab's card, so nothing moves when the read lands. */
@Immutable
data class AgentDetailState(
    /** `null` until a card is known: a page opened without one draws the assistant's placeholders. */
    val hero: AgentHero?,
    /** The person left or declined their chat with the agent, which can't reach them: a banner with Message (iOS 1.0.4). */
    val isOwnerDmUnreachable: Boolean,
    /** The verification requests that wait for this agent; the banner opens the first. `null` hides it. */
    val verifications: VerificationBanner?,
    val chats: AgentChatsState,
    val showsCalls: Boolean,
    val pause: PauseSwitch,
    /** This agent's cards that wait for the owner. */
    val waiting: CountSlot,
    val blocked: CountSlot,
    val addToChat: AddToChatState,
    /** Its chat is being looked for: a second tap is ignored. */
    val isOpeningChat: Boolean,
    /** The agent is gone: the page closes once. */
    val isGone: Boolean,
    val line: SyncLine?,
    val snackbarMessage: SnackbarMessage?,
    val eventSink: (AgentDetailEvent) -> Unit,
)

@Immutable
data class AgentHero(
    val userId: UserId,
    val name: String,
    val avatarUrl: String?,
    val isPersonalAssistant: Boolean,
    val status: AgentStatus?,
)

@Immutable
data class VerificationBanner(val count: Int, val first: VerificationId)

@Immutable
sealed interface AgentChatsState {
    /** @property count as many placeholder rows as the card says chats. */
    data class Loading(val count: Int) : AgentChatsState

    data object Failed : AgentChatsState

    data object Empty : AgentChatsState

    data class Rows(val rows: ImmutableList<AgentChatRow>) : AgentChatsState
}

@Immutable
data class AgentChatRow(
    val roomId: RoomId,
    val title: AgentRoomTitle,
    val isDm: Boolean,
    val tools: ImmutableList<AgentRoomTool>,
)

/**
 * @property isOn what the switch shows: the person's choice while it is written, else what was read.
 * @property isEnabled only over a read model, and one write at a time.
 */
@Immutable
data class PauseSwitch(val isOn: Boolean, val isEnabled: Boolean)

/** A count on a row: never a made-up 0. */
@Immutable
sealed interface CountSlot {
    /** The first read is out: a placeholder. */
    data object Loading : CountSlot

    /** It failed: nothing. */
    data object Unknown : CountSlot

    /**
     * @property value how many were read.
     * @property isMore there are more than [value]: «50+».
     */
    data class Count(val value: Int, val isMore: Boolean = false) : CountSlot
}

/** Adding the agent to one of the person's chats (W5 § 4, ADR-0017): the person invites it, the platform has it accept. */
@Immutable
sealed interface AddToChatState {
    data object Idle : AddToChatState

    /** Under a blocking progress. */
    data object InProgress : AddToChatState

    /** No chat it can be added to: the picker would be empty. */
    data object NothingToPick : AddToChatState

    data object AlreadyInChat : AddToChatState

    data object Failed : AddToChatState
}

sealed interface AgentDetailEvent {
    /** Open the person's chat with the agent. */
    data object Message : AgentDetailEvent

    data object AddToChat : AgentDetailEvent

    data object ClearAddToChat : AgentDetailEvent

    data class SetPaused(val isPaused: Boolean) : AgentDetailEvent

    /** The chats' Retry. */
    data object Retry : AgentDetailEvent
}
