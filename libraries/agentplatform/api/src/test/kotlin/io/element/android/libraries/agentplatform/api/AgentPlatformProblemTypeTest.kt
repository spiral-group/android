/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AgentPlatformProblemTypeTest {
    @Test
    fun `a known type`() {
        assertThat(AgentPlatformProblemType.from("/errors/feed-duplicate")).isEqualTo(AgentPlatformProblemType.FeedDuplicate)
        assertThat(AgentPlatformProblemType.from("/errors/internal")).isEqualTo(AgentPlatformProblemType.Internal)
    }

    @Test
    fun `a session control's agent that left is its own final type, not the stale revision's conflict`() {
        // API.md «An ended call, an agent that left»: 409 /errors/agent-not-in-room, final; 409 /errors/conflict is re-read and retried
        assertThat(AgentPlatformProblemType.from("/errors/agent-not-in-room")).isEqualTo(AgentPlatformProblemType.AgentNotInRoom)
        assertThat(AgentPlatformProblemType.from("/errors/agent-not-in-room")).isNotEqualTo(AgentPlatformProblemType.Conflict)
        assertThat(AgentPlatformProblemType.from("/errors/gone")).isEqualTo(AgentPlatformProblemType.Gone)
    }

    @Test
    fun `an append whose taker's secret is wrong is its own type`() {
        // Backend 8cf369be: 409 /errors/push-append-taker-mismatch
        assertThat(AgentPlatformProblemType.from("/errors/push-append-taker-mismatch"))
            .isEqualTo(AgentPlatformProblemType.PushAppendTakerMismatch)
    }

    @Test
    fun `an unknown type is kept`() {
        assertThat(AgentPlatformProblemType.from("/errors/moon-phase")).isEqualTo(AgentPlatformProblemType.Unknown("/errors/moon-phase"))
        assertThat(AgentPlatformProblemType.from("about:blank").uri).isEqualTo("about:blank")
    }
}
