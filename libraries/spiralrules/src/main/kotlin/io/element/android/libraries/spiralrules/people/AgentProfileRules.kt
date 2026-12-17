/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

/** Whose an agent is, as far as the profile's rows care (W10 § 7.4). */
enum class AgentOwnershipState {
    /** The person's own personal assistant: it stays with their account. */
    OwnAssistant,

    /** Another of the person's own agents. */
    OwnOther,

    /** A complete read says it is not the person's. */
    SomeoneElses,

    /** An answer is on its way: nothing is offered that may go. */
    Reading,

    /** The read failed: what protects the person from someone else's agent is offered. */
    ReadFailed,
}

/** Which line an agent's page shows under its name, by its id. A card that has no line of its own shows the same. */
enum class AgentRoleLine {
    Assistant,
    Agent,
}

/**
 * The rows of an agent's page and of its chat's details (W10 § 7.4, `SpiralAgentProfile.swift:11-78`). An agent is told by its id, on any
 * server: a foreign one is someone else's.
 */
object AgentProfileRules {
    fun roleLine(kind: SpiralAgentId.Kind): AgentRoleLine = when (kind) {
        SpiralAgentId.Kind.Assistant -> AgentRoleLine.Assistant
        SpiralAgentId.Kind.Agent -> AgentRoleLine.Agent
    }

    /** Not the person's own agent, nor one that may yet turn out to be. A failed read offers it: it protects the person. */
    fun offersVerify(ownership: AgentOwnershipState): Boolean =
        ownership == AgentOwnershipState.SomeoneElses || ownership == AgentOwnershipState.ReadFailed

    /**
     * Only someone else's agent, as far as a complete read says (operator, 2026-11-26: an agent whose owner can't be read is not blocked,
     * as AD62 keeps its Leave); one blocked before keeps its way back.
     */
    fun offersBlock(ownership: AgentOwnershipState, isBlocked: Boolean): Boolean = ownership == AgentOwnershipState.SomeoneElses || isBlocked

    /**
     * The person's own assistant stays with their account, so its chat has no Leave; nor has an assistant's whose owner isn't known
     * (AD62: also after a failed read). An agent of the other kind may be left while its owner is unknown.
     */
    fun offersLeave(kind: SpiralAgentId.Kind, ownership: AgentOwnershipState): Boolean = when (ownership) {
        AgentOwnershipState.OwnAssistant -> false
        AgentOwnershipState.OwnOther, AgentOwnershipState.SomeoneElses -> true
        AgentOwnershipState.Reading, AgentOwnershipState.ReadFailed -> kind == SpiralAgentId.Kind.Agent
    }

    /** Taking the agent out of a room, by a kick or a ban, is leaving it on the agent's behalf: the same rule as [offersLeave]. */
    fun offersRemove(kind: SpiralAgentId.Kind, ownership: AgentOwnershipState): Boolean = offersLeave(kind, ownership)

    /** Only someone else's agent holds memory about the person that the person may erase. */
    fun offersErase(ownership: AgentOwnershipState): Boolean = ownership == AgentOwnershipState.SomeoneElses
}
