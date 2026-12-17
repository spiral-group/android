/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * Room tools are typed, app-only and go through the gate (ADR-0088); a room's power levels are the person's own (ADR-0017, ADR-0082).
 * Spiral's code is its own files whole, and the marked lines of Element's.
 */
class KonsistSpiralRoomToolsTest {
    private val spiralLines: List<Pair<String, String>> = Konsist
        .scopeFromProduction()
        .files
        // The generated client, which declares the calls. The person's own leave of a room is another call, by the room's id
        .filterNot { it.path.contains("/libraries/agentplatform/") }
        .flatMap { file ->
            when {
                file.text.contains("Copyright 2026 the Spiral authors.") -> file.text.lines()
                file.text.contains("AGENT-PLATFORM") -> file.text.lines().filter { "AGENT-PLATFORM" in it }
                else -> emptyList()
            }.map { file.name to it }
        }

    /** The lines that call it; its own declaration isn't a call. */
    private fun callers(call: Regex) = spiralLines.filter { (_, line) ->
        call.findAll(line).any { match -> !declaration.containsMatchIn(line.substring(0, match.range.first)) }
    }

    private val declaration = Regex("""\bfun\s+([\w<>]+\.)?$""")

    @Test
    fun `a room tool is armed or turned off by RoomToolsWriter only`() {
        assertThat(callers(Regex("""\b(postTool|deleteTool)\s*\(""")).map { it.first }.distinct()).containsExactly("DefaultRoomToolsWriter")
    }

    @Test
    fun `an agent is taken out of a room by the person's own Remove only, through the repository`() {
        assertThat(callers(Regex("""\bagentLeaveRoom\s*\(""")).map { it.first }.distinct()).containsExactly("DefaultAgentsRepository")
        // The two Removes a person has, each asked first: the chat's tools (W6 § 4.1) and the agent-in-chat page (W5, A19-5). Neither
        // feature's impl may depend on the other's, so each calls the repository; a third caller needs its own reason here.
        assertThat(callers(Regex("""\.leaveRoom\(\s*\w*[aA]gent\w*\s*,""")).map { it.first }.distinct())
            .containsExactly("DefaultRoomToolsWriter", "AgentInRoomPresenter")
    }

    @Test
    fun `the agent's grant is made in one place, the person's own invite, and no other power level is touched`() {
        assertThat(callers(Regex("""\bgrantSpiralAgentState\s*\(""")).map { it.first }).containsExactly("JoinedRustRoom")
        val powerLevels = Regex("""\b(allowStateTypesAtDefaultLevel|updatePowerLevels\w*|applyPowerLevelChanges|resetPowerLevels|updateUserRole)\s*\(""")
        assertThat(callers(powerLevels).map { it.first }.distinct()).containsExactly("SpiralAgentGrant")
    }
}
