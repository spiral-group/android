/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.impl.mapping

import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.agents.api.AgentsError
import io.element.android.libraries.agents.api.AgentsResult

/**
 * W5 § 1.1. Only here is a problem's `detail` read, and it never leaves.
 *
 * @param hadDisplayName the request carried a name, so that two answers are about it.
 */
internal fun AgentPlatformError.toAgentsError(hadDisplayName: Boolean = false): AgentsError = when (this) {
    is AgentPlatformError.Http -> toAgentsError(hadDisplayName)
    is AgentPlatformError.Network,
    is AgentPlatformError.InvalidRequest,
    is AgentPlatformError.Decoding,
    is AgentPlatformError.NoPlatform -> AgentsError.Transport
}

private fun AgentPlatformError.Http.toAgentsError(hadDisplayName: Boolean): AgentsError = when (status) {
    400 -> when {
        hadDisplayName && problem?.detail.orEmpty().contains(NAME_CHARACTERS_DETAIL) -> AgentsError.DisplayNameInvalidCharacters
        else -> AgentsError.Validation
    }
    401 -> AgentsError.Unauthorized
    403 -> AgentsError.Forbidden
    404 -> if (problemType == AgentPlatformProblemType.ApprovalNotFound) AgentsError.ApprovalNotFound else AgentsError.NotFound
    409 -> when (problemType) {
        AgentPlatformProblemType.TargetBlocked -> AgentsError.TargetBlocked
        AgentPlatformProblemType.AgentPaused -> AgentsError.AgentPaused
        else -> AgentsError.Conflict
    }
    415 -> AgentsError.Validation
    422 -> if (problemType == AgentPlatformProblemType.DisplayNameReserved) AgentsError.DisplayNameReserved else AgentsError.Validation
    502 -> if (problemType == AgentPlatformProblemType.HomeserverRefused) AgentsError.HomeserverRefused else AgentsError.Server(status)
    503 -> if (hadDisplayName) AgentsError.DisplayNameUnchecked else AgentsError.Server(status)
    else -> AgentsError.Server(status)
}

internal inline fun <T, R> AgentPlatformResult<T>.toAgentsResult(
    hadDisplayName: Boolean = false,
    transform: (T) -> R,
): AgentsResult<R> = when (this) {
    is AgentPlatformResult.Success -> AgentsResult.Success(transform(value))
    is AgentPlatformResult.Failure -> AgentsResult.Failure(error.toAgentsError(hadDisplayName))
}

private const val NAME_CHARACTERS_DETAIL = "control or text-direction characters"
