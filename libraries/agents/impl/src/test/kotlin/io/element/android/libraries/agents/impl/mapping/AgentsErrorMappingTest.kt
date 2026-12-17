/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.impl.httpFailure
import org.junit.Test

class AgentsErrorMappingTest {
    private data class Case(
        val status: Int,
        val type: String?,
        val expected: AgentsError,
        val withName: AgentsError = expected,
        val detail: String? = null,
    )

    @Test
    fun `an answer is told by its status and the problem's type`() {
        val cases = listOf(
            Case(400, "/errors/validation-failed", AgentsError.Validation),
            Case(
                400,
                "/errors/validation-failed",
                AgentsError.Validation,
                withName = AgentsError.DisplayNameInvalidCharacters,
                detail = "display_name has control or text-direction characters",
            ),
            Case(401, "/errors/unauthorized", AgentsError.Unauthorized),
            Case(403, "/errors/forbidden", AgentsError.Forbidden),
            Case(404, "/errors/not-found", AgentsError.NotFound),
            Case(404, null, AgentsError.NotFound),
            Case(404, "/errors/approval-not-found", AgentsError.ApprovalNotFound),
            Case(409, "/errors/target-blocked", AgentsError.TargetBlocked),
            Case(409, "/errors/agent-paused", AgentsError.AgentPaused),
            Case(409, "/errors/conflict", AgentsError.Conflict),
            Case(409, "/errors/made-up", AgentsError.Conflict),
            Case(409, null, AgentsError.Conflict),
            Case(415, "/errors/unsupported-media-type", AgentsError.Validation),
            Case(422, "/errors/display-name-reserved", AgentsError.DisplayNameReserved),
            Case(422, "/errors/unprocessable-entity", AgentsError.Validation),
            Case(429, "/errors/too-many-requests", AgentsError.Server(429)),
            Case(500, "/errors/internal", AgentsError.Server(500)),
            Case(503, "/errors/service-unavailable", AgentsError.Server(503), withName = AgentsError.DisplayNameUnchecked),
            Case(504, "/errors/gateway-timeout", AgentsError.Server(504)),
        )
        for (case in cases) {
            val error = httpFailure(case.status, case.type, case.detail).error
            assertWithMessage("$case").that(error.toAgentsError()).isEqualTo(case.expected)
            assertWithMessage("$case, with a name").that(error.toAgentsError(hadDisplayName = true)).isEqualTo(case.withName)
        }
    }

    @Test
    fun `without an answer it is the transport`() {
        val errors = listOf(
            AgentPlatformError.Network("SocketTimeoutException", mayHaveBeenSent = true),
            AgentPlatformError.InvalidRequest("IllegalArgumentException"),
            AgentPlatformError.Decoding("SerializationException"),
            AgentPlatformError.NoPlatform(),
        )
        for (error in errors) {
            assertWithMessage("$error").that(error.toAgentsError()).isEqualTo(AgentsError.Transport)
        }
    }
}
