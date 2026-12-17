/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api.rules

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentOwnership
import io.element.android.libraries.spiralrules.people.SpiralAgentId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What a pending invite is to the person, as far as their assistant goes (W5 § 12). The server creates the assistant's chat once,
 * so a declined one is lost for good; accepting stays the person's own tap (ADR-0017).
 */
@Immutable
sealed interface AssistantInvite {
    /** Not an assistant's invite, or someone else's assistant's. */
    data object None : AssistantInvite

    /** An assistant's, and whose it is isn't known yet. */
    data class Unconfirmed(val isReading: Boolean) : AssistantInvite

    data object Own : AssistantInvite

    /** Whose it is couldn't be told for a while: declined only behind a warning. */
    data object Undetermined : AssistantInvite

    val allowsDecline: Boolean get() = this is None || this is Undetermined

    val declineNeedsWarning: Boolean get() = this is Undetermined

    companion object {
        /** How long an unknown owner hides Decline. */
        val unconfirmedLimit: Duration = 30.seconds

        /** Whether the invite may be the person's assistant's, before its owner is known. On any server: a foreign one isn't theirs. */
        fun isCandidate(inviterId: String?, isDirect: Boolean): Boolean =
            isDirect && inviterId != null && SpiralAgentId.kind(inviterId) == SpiralAgentId.Kind.Assistant

        /**
         * [isRechecked]: the one reread of "someone else's" was answered; a new account's first read comes before its assistant.
         * [unconfirmedFor] counts from the first unknown answer, `null` when there was none.
         */
        fun of(
            inviterId: String?,
            isDirect: Boolean,
            ownership: AgentOwnership,
            isRechecked: Boolean,
            unconfirmedFor: Duration?,
        ): AssistantInvite {
            if (!isCandidate(inviterId, isDirect)) return None
            val answer = if (ownership is AgentOwnership.SomeoneElses && !isRechecked) AgentOwnership.Unknown(isReading = true) else ownership
            return when (answer) {
                is AgentOwnership.Own -> if (answer.card.kind == AgentKind.PersonalAssistant) Own else None
                AgentOwnership.SomeoneElses -> None
                is AgentOwnership.Unknown -> when {
                    unconfirmedFor != null && unconfirmedFor >= unconfirmedLimit -> Undetermined
                    else -> Unconfirmed(answer.isReading)
                }
            }
        }
    }
}
