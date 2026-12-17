/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.service

import io.element.android.libraries.agentplatform.api.AgentPlatformError
import io.element.android.libraries.agentplatform.api.AgentPlatformProblemType
import io.element.android.libraries.agentplatform.api.AgentPlatformResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult

/** What a `400` means on a route (W12 § 2.1). Nothing else differs between routes. */
internal enum class FeedRoute {
    /** Latest, own posts, comments, activity, notices: without a cursor the request was ours, so `Server(400)`. */
    Page,

    /** An author's posts, the likers: without a cursor the id isn't one, so nothing is there. */
    Lookup,

    /** One post: an id that doesn't parse names nothing. */
    Post,

    /** A write with a body (post, comment, report): read by its problem. */
    Body,

    /** Every other write: `Server(400)`. */
    Other,
}

/** W12 § 2.1's table, the problem type first. The only place a platform error becomes the feed's; a problem's `detail` is never read. */
internal fun AgentPlatformError.toFeedError(route: FeedRoute, cursor: String? = null): FeedError = when (this) {
    is AgentPlatformError.Http -> if (status == 400) badRequest(route, cursor) else toFeedError()
    is AgentPlatformError.Network,
    is AgentPlatformError.InvalidRequest,
    is AgentPlatformError.Decoding,
    is AgentPlatformError.NoPlatform -> FeedError.Transport
}

private fun AgentPlatformError.Http.badRequest(route: FeedRoute, cursor: String?): FeedError = when {
    // An old or malformed cursor, unless the problem says otherwise.
    cursor != null && route.takesCursor -> when (problemType) {
        null, AgentPlatformProblemType.ValidationFailed -> FeedError.InvalidCursor
        else -> toFeedError()
    }
    route == FeedRoute.Post || route == FeedRoute.Lookup -> FeedError.NotFound
    route == FeedRoute.Body -> toFeedError()
    else -> FeedError.Server(400)
}

private val FeedRoute.takesCursor: Boolean get() = this == FeedRoute.Page || this == FeedRoute.Lookup

/** By the feed's own types first; a `404` of any other type (a proxy) is `Server(404)`, never [FeedError.NotFound]. */
internal fun AgentPlatformError.Http.toFeedError(): FeedError = when (val type = problemType) {
    AgentPlatformProblemType.FeedNotFound -> FeedError.NotFound
    AgentPlatformProblemType.FeedUnavailable -> FeedError.Unavailable
    // The router's fallback: a backend without the feed's routes.
    AgentPlatformProblemType.NotFound -> if (status == 404) FeedError.Unavailable else byStatus()
    AgentPlatformProblemType.FeedReadOnly -> FeedError.ReadOnly
    AgentPlatformProblemType.FeedTemporarilyUnavailable -> FeedError.TemporarilyUnavailable(retryAfter)
    AgentPlatformProblemType.FeedRulesNotAccepted -> FeedError.RulesNotAccepted(problem?.rulesVersion)
    AgentPlatformProblemType.FeedDuplicate -> FeedError.Duplicate
    AgentPlatformProblemType.FeedLinkRefused -> FeedError.LinkRefused
    AgentPlatformProblemType.IdempotencyKeyReused -> FeedError.IdempotencyKeyReused
    AgentPlatformProblemType.FeedSuspended -> FeedError.Suspended
    AgentPlatformProblemType.TooManyRequests -> FeedError.RateLimited(retryAfter)
    AgentPlatformProblemType.FeedShareBridgedRoom -> FeedError.ShareBridgedRoom
    AgentPlatformProblemType.UnprocessableEntity -> FeedError.Unprocessable
    // Not in the generated client's list: matched by their URI.
    is AgentPlatformProblemType.Unknown -> when (type.uri) {
        MEDIA_REFUSED -> FeedError.MediaRefused
        MEDIA_CHECK_UNAVAILABLE -> FeedError.MediaCheckUnavailable
        else -> byStatus()
    }
    else -> byStatus()
}

private fun AgentPlatformError.Http.byStatus(): FeedError = when (status) {
    401 -> FeedError.Unauthorized
    403 -> FeedError.Forbidden
    429 -> FeedError.RateLimited(retryAfter)
    else -> FeedError.Server(status)
}

internal inline fun <T, R> AgentPlatformResult<T>.toFeedResult(
    route: FeedRoute,
    cursor: String? = null,
    transform: (AgentPlatformResult.Success<T>) -> R,
): FeedResult<R> = when (this) {
    is AgentPlatformResult.Success -> FeedResult.Success(transform(this))
    is AgentPlatformResult.Failure -> FeedResult.Failure(error.toFeedError(route, cursor))
}

internal const val MEDIA_REFUSED = "/errors/feed-media-refused"
internal const val MEDIA_CHECK_UNAVAILABLE = "/errors/feed-media-check-unavailable"
