/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral.tools

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.matrix.api.core.UserId
import org.junit.Test
import org.matrix.rustcomponents.sdk.SpiralRoomTools
import org.matrix.rustcomponents.sdk.SpiralRoomToolsAgent

/**
 * The room's tools read as the SDK answers it (`spiral_platform::tools`), through the wrapper: the wrapper maps, it never filters. The
 * SDK keeps an agent whose Matrix id doesn't parse, so the app keeps it too (AGENTS.md, «decided once, in Rust»).
 */
class RustRoomToolsReadTest {
    @Test
    fun `an agent whose Matrix id doesn't parse stays in the read, with its raw ids`() {
        val read = SpiralRoomTools(
            roomId = "!r:h",
            agents = listOf(
                agent(agentId = "a1", matrixUserId = "@assistant-ann:h", ownerUserId = "@ann:h"),
                agent(agentId = "a2", matrixUserId = "not an mxid", ownerUserId = "ann without a server"),
            ),
        ).toRead()

        assertThat(read.agents.map { it.agentId }).containsExactly(AgentId.of("a1"), AgentId.of("a2")).inOrder()
        val valid = read.agents[0]
        assertThat(valid.matrixUserId).isEqualTo("@assistant-ann:h")
        assertThat(valid.userId).isEqualTo(UserId("@assistant-ann:h"))
        assertThat(valid.ownerMatrixUserId).isEqualTo("@ann:h")
        val malformed = read.agents[1]
        assertThat(malformed.matrixUserId).isEqualTo("not an mxid")
        assertThat(malformed.userId).isNull()
        assertThat(malformed.ownerMatrixUserId).isEqualTo("ann without a server")
        assertThat(malformed.displayName).isEqualTo("Agent a2")
    }

    private fun agent(agentId: String, matrixUserId: String, ownerUserId: String?) = SpiralRoomToolsAgent(
        agentId = agentId,
        matrixUserId = matrixUserId,
        displayName = "Agent $agentId",
        ownerUserId = ownerUserId,
        isMine = true,
        // Without tools: mapping a tool reads the SDK's tables, which need the native library; the device vectors cover tools
        tools = emptyList(),
    )
}
