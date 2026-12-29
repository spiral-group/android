/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.api.spiral

import androidx.compose.runtime.Immutable
import io.element.android.features.userprofile.api.UserProfileState
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.presence.Presence
import kotlinx.collections.immutable.ImmutableList

/** Spiral's part of a profile page, over Element's [profile] (A16-3, W10 § 7.3). */
@Immutable
data class SpiralProfileState(
    val profile: UserProfileState,
    /** Our own read of the profile has not answered yet: the name, the avatar and the actions are placeholders. */
    val isLoading: Boolean,
    /** `null` for a person. */
    val agent: SpiralAgentProfile?,
    val memory: EraseMemoryState,
    /** The person's own agents that block this one by their own choice, not the owner's block. */
    val agentBlocks: ImmutableList<AgentBlockRow>,
    /** What the rows under the actions depend on is still read: they are drawn as placeholders, then all at once. */
    val areRowsLoading: Boolean,
    /** The agent's block the person asked to end, waiting for their word. */
    val unblockAsked: AgentBlockRow?,
    /** What the server says of the person's or the agent's presence, an owner's paused agent marked so (W10 § 7.5); `null` while not known. */
    val presence: Presence?,
    /** The page has a line for the presence: not one's own, and not whom Rust calls a bridge's bot or puppet. */
    val hasPresenceLine: Boolean,
    val eventSink: (SpiralProfileEvent) -> Unit,
) {
    /** What the page shows under the name. */
    val displayName: String get() = profile.userName ?: profile.userId.value

    /** Verify is offered to a person, never to an agent: nobody is at its other end to compare the emoji. */
    val offersVerify: Boolean get() = agent == null
}

/** An agent as its page shows it; see `AgentProfileRules`. */
@Immutable
data class SpiralAgentProfile(
    val isAssistant: Boolean,
    /** Whose it is isn't known yet: nothing is offered that may go. */
    val isReadingOwnership: Boolean,
    val isOwn: Boolean,
)

@Immutable
sealed interface EraseMemoryState {
    /** The person's own profile, or one of their own agents, or an agent whose owner isn't known. */
    data object Hidden : EraseMemoryState

    data object Offered : EraseMemoryState

    /** The alert asks first: it can't be undone. */
    data object Confirming : EraseMemoryState

    data object Running : EraseMemoryState
}

@Immutable
data class AgentBlockRow(
    val agentId: String,
    val agentName: String,
    val isUnblocking: Boolean,
)

sealed interface SpiralProfileEvent {
    /** The page came into view: the agents' blocks are read again. */
    data object Shown : SpiralProfileEvent

    data object EraseMemory : SpiralProfileEvent

    data object ConfirmEraseMemory : SpiralProfileEvent

    data object DismissEraseMemory : SpiralProfileEvent

    data class UnblockForAgent(val agentId: String) : SpiralProfileEvent

    data object ConfirmUnblockForAgent : SpiralProfileEvent

    data object DismissUnblockForAgent : SpiralProfileEvent
}

/** Adds Spiral's part to the [profile] presenter of [userId]; used by the session's profile page and by a room member's. */
fun interface SpiralProfilePresenterFactory {
    fun create(userId: UserId, profile: Presenter<UserProfileState>): Presenter<SpiralProfileState>
}
