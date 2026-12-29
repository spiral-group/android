/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.test

import io.element.android.features.roomtools.api.RoomToolsWriter
import io.element.android.features.roomtools.api.ToolAnswer
import io.element.android.features.roomtools.api.ToolWriteResult
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.matrix.api.core.RoomId

/** Records the writes; answers what it is given. */
class FakeRoomToolsWriter(
    var armResult: ToolWriteResult = ToolWriteResult.Done,
    /** Answered first, one per arm, before [armResult]. */
    val armResults: ArrayDeque<ToolWriteResult> = ArrayDeque(),
    var turnOffResult: ToolWriteResult = ToolWriteResult.Done,
    /** What a turn-off waits for before it answers. */
    var turnOffWait: suspend () -> Unit = {},
    /** What [turnOffAnswer] answers; its tools are in [turnOffs] too. */
    var turnOffAnswer: ToolAnswer = ToolAnswer(200, """{"status":"applied","action_log_id":"l"}"""),
    var removeResult: Boolean = true,
    /** What an arm waits for before it answers. */
    var armWait: suspend () -> Unit = {},
) : RoomToolsWriter {
    data class Arm(val agentId: AgentId, val roomId: RoomId, val params: ToolParams, val trigger: ToolTrigger, val replacesToolId: String?)

    val arms = mutableListOf<Arm>()
    val turnOffs = mutableListOf<String>()
    val removals = mutableListOf<AgentId>()

    override suspend fun arm(agentId: AgentId, roomId: RoomId, params: ToolParams, trigger: ToolTrigger, replacesToolId: String?): ToolWriteResult {
        arms += Arm(agentId, roomId, params, trigger, replacesToolId)
        armWait()
        return armResults.removeFirstOrNull() ?: armResult
    }

    override suspend fun turnOff(agentId: AgentId, roomId: RoomId, toolId: String): ToolWriteResult {
        turnOffs += toolId
        turnOffWait()
        return turnOffResult
    }

    override suspend fun turnOffAnswer(agentId: AgentId, roomId: RoomId, toolId: String): ToolAnswer {
        turnOffs += toolId
        turnOffWait()
        return turnOffAnswer
    }

    override suspend fun removeAgent(agentId: AgentId, roomId: RoomId): Boolean {
        removals += agentId
        return removeResult
    }
}
