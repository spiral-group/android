/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agents.api

/** Why a call to the platform about agents failed, as far as a screen cares. No text of the server's is in it. */
sealed interface AgentsError {
    /** Also with a newer token. */
    data object Unauthorized : AgentsError

    data object Forbidden : AgentsError

    /** Not there, or a route this server doesn't serve. */
    data object NotFound : AgentsError

    /** The card is gone: final, unlike [NotFound]. */
    data object ApprovalNotFound : AgentsError

    /** The owner blocked the person: the card was closed and nothing was sent. */
    data object TargetBlocked : AgentsError

    /** Nothing was decided, and the card stays. */
    data object AgentPaused : AgentsError

    data object Conflict : AgentsError

    data object DisplayNameReserved : AgentsError

    data object DisplayNameInvalidCharacters : AgentsError

    /** The name could not be checked, so nothing was written. */
    data object DisplayNameUnchecked : AgentsError

    data object Validation : AgentsError

    data class Server(val status: Int) : AgentsError

    /** The homeserver refused what was asked; a retry won't change it. */
    data object HomeserverRefused : AgentsError

    /** No answer, or one this build can't read. */
    data object Transport : AgentsError
}

sealed interface AgentsResult<out T> {
    data class Success<out T>(val value: T) : AgentsResult<T>

    data class Failure(val error: AgentsError) : AgentsResult<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value
}
