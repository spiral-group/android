/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.agentplatform.api

import io.element.android.libraries.agentplatform.api.model.ProblemDetails
import kotlin.time.Duration

/**
 * Why a call to the platform failed.
 *
 * Safe to log, stack trace and all: a message carries a status, a problem type or the class of what went wrong, and there is no cause.
 * A decoder's own message quotes the body it could not read, and a problem's `detail` can quote what a person wrote.
 */
sealed class AgentPlatformError(message: String) : Exception(message) {
    /**
     * The server answered, and not with a success.
     *
     * @property status the HTTP status.
     * @property problem the RFC 7807 body; `null` when the answer carried none, as a proxy's own error page.
     * @property retryAfter the `Retry-After` header when it is whole seconds, otherwise `null`.
     * @property body the body as the server sent it, cut at 64 KB, for a rule in Rust that reads it; empty without one. Not for the log:
     * it can quote what a person wrote.
     */
    class Http(
        val status: Int,
        val problem: ProblemDetails? = null,
        val retryAfter: Duration? = null,
        val body: String = "",
    ) : AgentPlatformError("HTTP $status ${problem?.type.orEmpty()}".trim()) {
        /** The class of the problem, to branch on before the status; `null` without a problem body. */
        val problemType: AgentPlatformProblemType? get() = problem?.problemType
    }

    /**
     * No answer at all: offline, DNS, TLS, a timeout, or a connection lost half way.
     *
     * Not [mayHaveBeenSent]: nothing left the device, so a write certainly did not happen.
     * Otherwise the request, or a part of it, may have reached the server, and nobody knows.
     */
    class Network(
        val causeName: String,
        val mayHaveBeenSent: Boolean,
    ) : AgentPlatformError("Network: $causeName, ${if (mayHaveBeenSent) "unclear" else "not sent"}")

    /** The request could not be made from what the caller gave: a bug in the app. Nothing was sent. */
    class InvalidRequest(val causeName: String) : AgentPlatformError("Invalid request: $causeName, not sent")

    /** The server answered with a success this build cannot read; a write has landed. */
    class Decoding(val causeName: String) : AgentPlatformError("Decoding: $causeName")

    /** The account belongs to a server this build knows no platform for; nothing was sent. */
    class NoPlatform : AgentPlatformError("No platform for this account's server")
}

/** `401`: the token was refused, also after a refresh. */
val AgentPlatformError.isUnauthorized: Boolean
    get() = this is AgentPlatformError.Http && status == 401

/** `429`: over a window or a cap. */
val AgentPlatformError.isRateLimited: Boolean
    get() = this is AgentPlatformError.Http && status == 429
