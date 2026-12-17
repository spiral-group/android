/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.api

import androidx.compose.runtime.Immutable
import io.element.android.libraries.feed.api.core.FeedFailureCode
import kotlin.time.Duration

/**
 * Why a call of the feed failed (W12 § 2.1): the problem type first, the status only when the type says nothing the feed knows.
 * No text of the server's is in it. A failure is never an empty answer.
 */
@Immutable
sealed interface FeedError {
    /** The post or author is not there for the person. Final. */
    data object NotFound : FeedError

    /** The feed is off, or this server has no feed routes. */
    data object Unavailable : FeedError

    /** Nothing was posted. */
    data object ReadOnly : FeedError

    /** Try again after [retryAfter], the server's `Retry-After` (`null` when it sent none). */
    data class TemporarilyUnavailable(val retryAfter: Duration?) : FeedError

    /** A cursor the server no longer reads: start again from the first page. */
    data object InvalidCursor : FeedError

    /** Accept the rules first; [currentVersion] is the server's. */
    data class RulesNotAccepted(val currentVersion: String?) : FeedError

    data object Duplicate : FeedError

    data object LinkRefused : FeedError

    data object MediaRefused : FeedError

    /** An earlier text was made with the key. */
    data object IdempotencyKeyReused : FeedError

    /** No posts, comments or reports; reads go on. */
    data object Suspended : FeedError

    /** Over a window or a cap; nothing was written. */
    data class RateLimited(val retryAfter: Duration?) : FeedError

    data object MediaCheckUnavailable : FeedError

    /** Spiral chats only; nothing was recorded. */
    data object ShareBridgedRoom : FeedError

    /** On a comment: its `reply_to` is not one the person may see. */
    data object Unprocessable : FeedError

    data object Unauthorized : FeedError

    data object Forbidden : FeedError

    /** Any other answer, kept with its status so it is never read as "nothing there". */
    data class Server(val status: Int) : FeedError

    /** No answer at all, or one this build can't read: the only failure that blames the connection. */
    data object Transport : FeedError
}

/** The app's own name of the failure, safe to log, and what the merge core keeps of it. */
val FeedError.code: FeedFailureCode
    get() = FeedFailureCode(
        when (this) {
            FeedError.NotFound -> "not_found"
            FeedError.Unavailable -> "unavailable"
            FeedError.ReadOnly -> "read_only"
            is FeedError.TemporarilyUnavailable -> "temporarily_unavailable"
            FeedError.InvalidCursor -> "invalid_cursor"
            is FeedError.RulesNotAccepted -> "rules_not_accepted"
            FeedError.Duplicate -> "duplicate"
            FeedError.LinkRefused -> "link_refused"
            FeedError.MediaRefused -> "media_refused"
            FeedError.IdempotencyKeyReused -> FeedFailureCode.IdempotencyKeyReused.name
            FeedError.Suspended -> "suspended"
            is FeedError.RateLimited -> "rate_limited"
            FeedError.MediaCheckUnavailable -> "media_check_unavailable"
            FeedError.ShareBridgedRoom -> "share_bridged_room"
            FeedError.Unprocessable -> "unprocessable"
            FeedError.Unauthorized -> "unauthorized"
            FeedError.Forbidden -> "forbidden"
            is FeedError.Server -> "server_$status"
            FeedError.Transport -> "transport"
        }
    )

sealed interface FeedResult<out T> {
    data class Success<out T>(val value: T) : FeedResult<T>

    data class Failure(val error: FeedError) : FeedResult<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value

    fun errorOrNull(): FeedError? = (this as? Failure)?.error
}

inline fun <T, R> FeedResult<T>.map(transform: (T) -> R): FeedResult<R> = when (this) {
    is FeedResult.Success -> FeedResult.Success(transform(value))
    is FeedResult.Failure -> this
}
