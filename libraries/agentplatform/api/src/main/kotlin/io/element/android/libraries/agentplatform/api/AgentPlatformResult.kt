/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

/** What a call to the platform came to. A failure is never an empty answer: read [Failure.error]. */
sealed interface AgentPlatformResult<out T> {
    /**
     * @param T the decoded body, or [Unit] for an operation that answers none.
     * @property value the decoded body.
     * @property status the HTTP status: an operation can have several successes (`201` for created, `200` for already there).
     */
    data class Success<out T>(
        val value: T,
        val status: Int = 200,
    ) : AgentPlatformResult<T>

    data class Failure(
        val error: AgentPlatformError,
    ) : AgentPlatformResult<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): AgentPlatformError? = (this as? Failure)?.error
}

/** For callers that work with Kotlin's [Result]; the failure is the [AgentPlatformError]. */
fun <T> AgentPlatformResult<T>.toResult(): Result<T> = when (this) {
    is AgentPlatformResult.Success -> Result.success(value)
    is AgentPlatformResult.Failure -> Result.failure(error)
}

inline fun <T, R> AgentPlatformResult<T>.map(transform: (T) -> R): AgentPlatformResult<R> = when (this) {
    is AgentPlatformResult.Success -> AgentPlatformResult.Success(transform(value), status)
    is AgentPlatformResult.Failure -> this
}
