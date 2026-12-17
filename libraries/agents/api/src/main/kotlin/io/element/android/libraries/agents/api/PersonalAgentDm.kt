/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.RoomId
import timber.log.Timber

/** One of the person's own agents, and the DM with them its read model names. */
data class PersonalAgentDm(
    val agent: AgentCard,
    val dmRoomId: RoomId,
)

/**
 * The person's own agents, as the personal space has them, read again first (I6 § 2.1): a read that failed, or one unsure of its answer
 * (stale, incomplete, or a personal space whose agents weren't read) that has none, is a failure, never «no agents» (B11). The one rule
 * both an interactive post's start and the catalogue's «Yours» read the agents by.
 */
suspend fun AgentsStore.personalAgents(): Result<List<AgentCard>> {
    runCatchingExceptions { reread(AgentsResource.Spaces) }
    val read = read(AgentsResource.Spaces).value as? AgentsRead.Loaded
        ?: return Result.failure(IllegalStateException("The agents weren't read"))
    val personal = read.value.spaces.filter { it.isPersonal }
    val agents = personal.flatMap { it.agents.orEmpty() }
    val isUnsure = read.isStale || !read.value.isComplete || personal.any { it.agents == null }
    return if (agents.isEmpty() && isUnsure) {
        Timber.w("The person's agents couldn't be read")
        Result.failure(IllegalStateException("The agents weren't read"))
    } else {
        Result.success(agents)
    }
}

/**
 * Each of the person's own agents with the DM its read model names (SDK spiral.28, `GET /api/v1/agents/{id}/read-model`), for each agent
 * that has one. A model not held is read now; one that can't be read fails the whole, never «no DM». A held model with no DM is read again
 * once, as the DM may have been made since: if that read fails, the held one stands.
 */
suspend fun AgentsStore.personalAgentDms(): Result<List<PersonalAgentDm>> {
    val agents = personalAgents().getOrElse { return Result.failure(it) }
    val dms = agents.map { card ->
        val held = heldDetail(card.userId)
        val detail = held?.takeIf { it.ownerDmRoomId != null } ?: run {
            runCatchingExceptions { reread(AgentsResource.Agent(card.id)) }
            heldDetail(card.userId) ?: held
        } ?: run {
            Timber.w("An agent's read model couldn't be read")
            return Result.failure(IllegalStateException("An agent's read model wasn't read"))
        }
        detail.ownerDmRoomId?.let { PersonalAgentDm(agent = card, dmRoomId = it) }
    }
    return Result.success(dms.filterNotNull())
}
