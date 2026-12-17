/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SpiralAgentIdTest {
    private val ownUserId = "@alice:spiral.md"

    @Test
    fun `the id says which agent it is`() {
        assertThat(SpiralAgentId.kind("@assistant-alice:spiral.md")).isEqualTo(SpiralAgentId.Kind.Assistant)
        assertThat(SpiralAgentId.kind("@agent-acme-1:other.org")).isEqualTo(SpiralAgentId.Kind.Agent)
        assertThat(SpiralAgentId.kind("@assistant:spiral.md")).isNull()
        assertThat(SpiralAgentId.kind("@agents-1:spiral.md")).isNull()
        assertThat(SpiralAgentId.kind(ownUserId)).isNull()
    }

    @Test
    fun `the namespaces are the platform's two`() {
        assertThat(SpiralAgentId.Kind.entries.map { it.localpartPrefix }).containsExactly("assistant-", "agent-")
    }

    @Test
    fun `an agent is local only on the own server`() {
        assertThat(SpiralAgentId.isLocalAgent("@assistant-alice:spiral.md", ownUserId)).isTrue()
        assertThat(SpiralAgentId.isLocalAgent("@agent-acme-1:spiral.md", ownUserId)).isTrue()
        assertThat(SpiralAgentId.isLocalAgent("@assistant-alice:other.org", ownUserId)).isFalse()
        assertThat(SpiralAgentId.isLocalAgent("@assistant-alice:spiral.md:8448", ownUserId)).isFalse()
        assertThat(SpiralAgentId.isLocalAgent("@bob:spiral.md", ownUserId)).isFalse()
    }

    @Test
    fun `an agent of a server is one of its two namespaces, compared exactly`() {
        val server = "spiral.md"
        assertThat(SpiralAgentId.isAgentOf("@assistant-alice:spiral.md", server)).isTrue()
        assertThat(SpiralAgentId.isAgentOf("@agent-acme-1:spiral.md", server)).isTrue()
        // Another server's agent is a person here
        assertThat(SpiralAgentId.isAgentOf("@agent-acme-1:other.org", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@assistant-alice:spiral.md:8448", server)).isFalse()
        // The prefix ends with its dash
        assertThat(SpiralAgentId.isAgentOf("@agentx:spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@assistantx:spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@agent:spiral.md", server)).isFalse()
        // Case-sensitive, the localpart and the server both
        assertThat(SpiralAgentId.isAgentOf("@Agent-x:spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@ASSISTANT-x:spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@agent-x:Spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("@bob:spiral.md", server)).isFalse()
        assertThat(SpiralAgentId.isAgentOf("not an id", server)).isFalse()
    }
}
