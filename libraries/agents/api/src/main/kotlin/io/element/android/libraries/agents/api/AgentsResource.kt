/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

import androidx.compose.runtime.Immutable
import io.element.android.libraries.agents.api.core.AgentsResourceKey
import io.element.android.libraries.agents.api.model.ActivityFilter
import io.element.android.libraries.agents.api.model.ActivityRow
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentPage
import io.element.android.libraries.agents.api.model.AgentSpaces
import io.element.android.libraries.agents.api.model.AgentUsage
import io.element.android.libraries.agents.api.model.BlockedContact
import io.element.android.libraries.agents.api.model.NeedsAction
import io.element.android.libraries.agents.api.model.Paged
import io.element.android.libraries.agents.api.model.RoomToolsRead
import io.element.android.libraries.agents.api.tools.ToolCatalog
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.agents.api.model.EditSchema as EditSchemaValue

/** What the Agents tab reads, with what it reads. */
@Immutable
sealed interface AgentsResource<T : Any> {
    val key: AgentsResourceKey

    /** The spaces and every agent's card. */
    data object Spaces : AgentsResource<AgentSpaces> {
        override val key = AgentsResourceKey.Spaces
    }

    data class Agent(val id: AgentId) : AgentsResource<AgentPage> {
        override val key = AgentsResourceKey.Agent(id.value)
    }

    data class Activity(val id: AgentId, val filter: ActivityFilter) : AgentsResource<Paged<ActivityRow>> {
        override val key = AgentsResourceKey.Activity(id.value, filter.name)
    }

    data class Usage(val id: AgentId) : AgentsResource<AgentUsage> {
        override val key = AgentsResourceKey.Usage(id.value)
    }

    data class Blocks(val id: AgentId) : AgentsResource<Paged<BlockedContact>> {
        override val key = AgentsResourceKey.Blocks(id.value)
    }

    /** What waits for the owner, and the visitors' entries. */
    data object NeedsAction : AgentsResource<io.element.android.libraries.agents.api.model.NeedsAction> {
        override val key = AgentsResourceKey.NeedsAction
    }

    /** Every agent's activity. */
    data object HubActivity : AgentsResource<Paged<ActivityRow>> {
        override val key = AgentsResourceKey.HubActivity
    }

    data class EditSchema(val id: AgentId) : AgentsResource<EditSchemaValue> {
        override val key = AgentsResourceKey.EditSchema(id.value)
    }

    /** The agents in a room and their tools, as the person may see them (W6 § 2.1). Others' agents never come on the stream. */
    data class RoomTools(val roomId: RoomId) : AgentsResource<RoomToolsRead> {
        override val key = AgentsResourceKey.RoomTools(roomId.value)
    }

    /** What one of the person's agents can be given in a room. Read while it shows: nothing else says it changed. */
    data class ToolsCatalog(val agentId: AgentId, val roomId: RoomId) : AgentsResource<ToolCatalog> {
        override val key = AgentsResourceKey.ToolsCatalog(agentId.value, roomId.value)
    }
}

/** Where a resource stands for a screen. */
@Immutable
sealed interface AgentsRead<out T> {
    /** Nothing to show yet; a read is on its way or about to start. */
    data object Loading : AgentsRead<Nothing>

    /** There is a value, also after a later failure. */
    data class Loaded<out T>(val value: T, val isStale: Boolean) : AgentsRead<T>

    /** Nothing to show: the last read failed. Never "nothing there". */
    data class Failed(val error: AgentsError) : AgentsRead<Nothing>

    fun valueOrNull(): T? = (this as? Loaded)?.value
}
