/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.roomtools.api

import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.tools.ToolParams
import io.element.android.libraries.agents.api.tools.ToolTrigger
import io.element.android.libraries.agents.api.tools.ToolWriteError
import io.element.android.libraries.matrix.api.core.RoomId

/** How a write of a tool ended. */
sealed interface ToolWriteResult {
    /** Applied, or waiting for the owner's consent: both are the server's yes. */
    data object Done : ToolWriteResult

    data class Refused(val error: ToolWriteError) : ToolWriteResult
}

/** An answer as it came, for a rule of the SDK's that reads it: its HTTP [status], 0 when none did, and its [body]. */
data class ToolAnswer(val status: Int, val body: String)

/**
 * The only writes of room tools (ADR-0088): an arm and a turn off through `/tools`, typed by [ToolParams] and [ToolTrigger], each one
 * request. The SDK's rules write the arm's body and read a refusal (A3, A4); the requests and their retry are the app's. The room's tools
 * are read again after each success.
 */
interface RoomToolsWriter {
    /** A new tool, or an edit: then [replacesToolId] names the tool it takes the place of, in the same request. */
    suspend fun arm(agentId: AgentId, roomId: RoomId, params: ToolParams, trigger: ToolTrigger, replacesToolId: String?): ToolWriteResult

    /** Turning off what is off already is the server's yes too. */
    suspend fun turnOff(agentId: AgentId, roomId: RoomId, toolId: String): ToolWriteResult

    /** A turn-off whose answer the SDK reads (the chat's call translation): the request of [turnOff], with what came back as it is. */
    suspend fun turnOffAnswer(agentId: AgentId, roomId: RoomId, toolId: String): ToolAnswer

    /** The agent leaves the room itself; its tools there turn off. False when it couldn't, which is safe to try again. */
    suspend fun removeAgent(agentId: AgentId, roomId: RoomId): Boolean
}
