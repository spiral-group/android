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
 * Nothing joins a room for the person: accepting an invite is their own tap (ADR-0017). Spiral's code reaches a join only through an
 * accept event sent from a button, in the files named here; a new one is a decision to read, not a line to add.
 */
class KonsistSpiralJoinTest {
    private val spiralFiles = Konsist
        .scopeFromProduction()
        .files
        .filter { it.text.contains("Copyright 2026 the Spiral authors.") }

    @Test
    fun `Spiral's code calls no join itself`() {
        val join = Regex("""\b(joinRoom|joinRoomByIdOrAlias|acceptInvite)\s*\(|\bAcceptInvite\s*\)|:\s*(JoinRoom|AcceptInvite)\b""")
        assertThat(
            spiralFiles
                // The platform's route that adds the person's agent to a chat: the agent joins, as itself (ADR-0082). AddAgentToChat is
                // its one caller, after the person's own invite (W5 § 4)
                .filterNot {
                    it.path.contains("/libraries/agentplatform/") ||
                        it.name.matches(Regex("(Default|Fake)?Agents(Api|Repository)|AddAgentToChat"))
                }
                .filter { join.containsMatchIn(it.text) }
                .map { it.name }
        ).isEmpty()
    }

    @Test
    fun `Spiral's code sends an accept only from a button`() {
        val accept = Regex("""Event\.AcceptInvite\(""")
        // The accept is the button's own click handler, on the same line
        val fromAClick = Regex("""\bon[A-Z]\w*Click\s*=\s*\{[^}]*Event\.AcceptInvite\(""")
        val accepting = spiralFiles.filter { accept.containsMatchIn(it.text) }
        assertThat(accepting.map { it.name }).containsExactly("ChatsContent", "AssistantJoinView")
        val outsideAClick = accepting.flatMap { file ->
            file.text.lines().withIndex().filter { (_, line) -> accept.containsMatchIn(line) && !fromAClick.containsMatchIn(line) }
                .map { (index, _) -> "${file.name}:${index + 1}" }
        }
        assertThat(outsideAClick).isEmpty()
    }
}
