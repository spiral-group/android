/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.time.Instant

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
    fun `phone lookup's problems are their own types, with their extension members`() {
        // API.md «Phone number and contact lookup» § Problem types (backend 25330225)
        listOf(
            "/errors/phone-number-required" to AgentPlatformProblemType.PhoneNumberRequired,
            "/errors/phone-not-for-this-account" to AgentPlatformProblemType.PhoneNotForThisAccount,
            "/errors/phone-link-other-account" to AgentPlatformProblemType.PhoneLinkOtherAccount,
            "/errors/phone-link-expired" to AgentPlatformProblemType.PhoneLinkExpired,
            "/errors/phone-not-found" to AgentPlatformProblemType.PhoneNotFound,
            "/errors/lookup-batch-too-large" to AgentPlatformProblemType.LookupBatchTooLarge,
            "/errors/lookup-quota-reached" to AgentPlatformProblemType.LookupQuotaReached,
            "/errors/phone-link-unavailable" to AgentPlatformProblemType.PhoneLinkUnavailable,
        ).forEach { (uri, type) -> assertThat(AgentPlatformProblemType.from(uri)).isEqualTo(type) }
        val json = Json { ignoreUnknownKeys = true }
        val quota = json.decodeFromString<ProblemDetails>(
            """{"type":"/errors/lookup-quota-reached","title":"t","status":429,"detail":"d","remaining":120,"resets_at":"2026-12-22T00:00:00Z"}""",
        )
        assertThat(quota.problemType).isEqualTo(AgentPlatformProblemType.LookupQuotaReached)
        assertThat(quota.remaining).isEqualTo(120)
        assertThat(quota.resetsAt).isEqualTo(Instant.parse("2026-12-22T00:00:00Z"))
        val batch = json.decodeFromString<ProblemDetails>("""{"type":"/errors/lookup-batch-too-large","status":422,"max_batch":1000}""")
        assertThat(batch.maxBatch).isEqualTo(1000)
    }

    @Test
    fun `an unknown type is kept`() {
        assertThat(AgentPlatformProblemType.from("/errors/moon-phase")).isEqualTo(AgentPlatformProblemType.Unknown("/errors/moon-phase"))
        assertThat(AgentPlatformProblemType.from("about:blank").uri).isEqualTo("about:blank")
    }
}
