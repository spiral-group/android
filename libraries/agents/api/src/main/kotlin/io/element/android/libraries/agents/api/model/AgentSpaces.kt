/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.model

import androidx.compose.runtime.Immutable
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralrules.people.AgentOwnershipState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet

@Immutable
data class AgentSpace(
    val id: String,
    val isPersonal: Boolean,
    val name: String,
    /** `null`: its agents were never read. */
    val agents: ImmutableList<AgentCard>?,
)

/** The spaces as last read. A space whose read failed keeps what was read of it before. Companies are not in it. */
@Immutable
data class AgentSpaces(
    val spaces: ImmutableList<AgentSpace>,
    /** The personal assistant is being set up. */
    val isProvisioning: Boolean,
    /** The spaces whose last read failed; what is held of one is older than the rest. */
    val failedSpaceIds: ImmutableSet<String>,
) {
    /** Every space answered and no assistant is being set up, so an agent that isn't here is not the person's. */
    val isComplete: Boolean get() = failedSpaceIds.isEmpty() && !isProvisioning

    val cards: List<AgentCard> get() = spaces.flatMap { it.agents.orEmpty() }

    fun card(id: AgentId): AgentCard? = cards.firstOrNull { it.id == id }

    fun card(userId: UserId): AgentCard? = cards.firstOrNull { it.userId == userId }
}

/** Whose an agent is. */
@Immutable
sealed interface AgentOwnership {
    data class Own(val card: AgentCard) : AgentOwnership

    /** Only a complete read says so: a space that failed may hold it. */
    data object SomeoneElses : AgentOwnership

    /**
     * @property isReading an answer is on its way, the first or a retry's. Otherwise what was read can't say: a read failed, which is
     * tried again, or an assistant is being set up.
     */
    data class Unknown(val isReading: Boolean) : AgentOwnership

    companion object {
        /**
         * A card stands for what a read said, also after a later failure; no card is an answer only when nothing failed.
         *
         * [spaces] is what was read last, `null` before any answer. [isReading]: a read of them is on its way. [hasFailed]: the last failed.
         */
        fun of(userId: UserId, spaces: AgentSpaces?, isReading: Boolean, hasFailed: Boolean): AgentOwnership {
            if (spaces == null) return Unknown(isReading = isReading || !hasFailed)
            val card = spaces.card(userId)
            return when {
                card != null -> Own(card)
                spaces.isComplete && !hasFailed -> SomeoneElses
                else -> Unknown(isReading)
            }
        }
    }
}

/** What the profile's rows make of it (W10 § 7.4): the card, not the id, says it is the person's personal assistant. */
fun AgentOwnership.toState(): AgentOwnershipState = when (this) {
    is AgentOwnership.Own -> if (card.kind == AgentKind.PersonalAssistant) AgentOwnershipState.OwnAssistant else AgentOwnershipState.OwnOther
    AgentOwnership.SomeoneElses -> AgentOwnershipState.SomeoneElses
    is AgentOwnership.Unknown -> if (isReading) AgentOwnershipState.Reading else AgentOwnershipState.ReadFailed
}
