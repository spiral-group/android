/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.post

import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentSpaces
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * The person's own agent, as the catalogue's assistant paths see it (iOS `InteractivePostCatalogAssistant`, RFC `readAgentsForCatalogue`):
 * the agents of the personal space, one on its way, none, or not known. A read on its way or failed is never «no agent» (decision 129).
 */
sealed interface CatalogAssistant {
    /** [agents]: one runs a path at once; several are a choice once a path is chosen (RFC `chooseAgent`). */
    data class Available(val agents: ImmutableList<AgentCard>) : CatalogAssistant

    data object None : CatalogAssistant

    data object SettingUp : CatalogAssistant

    /** The agents aren't known: being read ([isReading]), or the read failed or left the personal space out. */
    data class Unknown(val isReading: Boolean) : CatalogAssistant

    companion object {
        fun of(read: AgentsRead<AgentSpaces>): CatalogAssistant = when (read) {
            AgentsRead.Loading -> Unknown(isReading = true)
            is AgentsRead.Failed -> Unknown(isReading = false)
            is AgentsRead.Loaded -> of(read.value)
        }

        private fun of(spaces: AgentSpaces): CatalogAssistant {
            val personal = spaces.spaces.filter { it.isPersonal }
            val agents = personal.flatMap { it.agents.orEmpty() }
            return when {
                agents.isNotEmpty() -> Available(agents.toImmutableList())
                spaces.isProvisioning -> SettingUp
                // A personal space not read, or one whose read failed, may hold an agent: not known
                personal.any { it.agents == null } || spaces.failedSpaceIds.isNotEmpty() -> Unknown(isReading = false)
                else -> None
            }
        }
    }
}
