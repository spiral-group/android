/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.annotation.StringRes
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts

/**
 * Why a comment was refused, in the server's terms (W12 § 6.5). The connection is blamed only when nothing answered; those failures
 * have no dialog (the row's Retry is enough), so they aren't here.
 */
fun feedCommentRefusal(error: FeedError, dailyCap: Int?): FeedPostRefusal = when (error) {
    FeedError.LinkRefused -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_link_refused_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_link_refused_message),
    )
    FeedError.Suspended -> FeedPostRefusal(
        SpiralStrings.screen_feed_comment_error_suspended_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_suspended_message),
    )
    is FeedError.RateLimited -> FeedPostRefusal(SpiralStrings.screen_feed_comment_error_rate_limited_title, commentRateLimited(error, dailyCap))
    FeedError.ReadOnly -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_read_only_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_read_only_message),
    )
    FeedError.Unavailable -> FeedPostRefusal(
        SpiralStrings.screen_feed_unavailable_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_unavailable_message),
    )
    FeedError.IdempotencyKeyReused -> FeedPostRefusal(
        SpiralStrings.screen_feed_comment_error_key_reused_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_key_reused_message),
    )
    FeedError.NotFound -> FeedPostRefusal(
        SpiralStrings.screen_feed_comments_not_available,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_not_found_message),
    )
    // Its reply_to is gone, or one the person may not see.
    FeedError.Unprocessable -> FeedPostRefusal(
        SpiralStrings.screen_feed_comment_error_reply_gone_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_reply_gone_message),
    )
    FeedError.Forbidden -> FeedPostRefusal(
        SpiralStrings.screen_feed_comment_error_suspended_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_account_restricted_message),
    )
    else -> FeedPostRefusal(
        SpiralStrings.screen_feed_comment_error_generic_title,
        FeedWords.Plain(SpiralStrings.screen_feed_comment_error_server_message),
    )
}

/** A refused comment that needs no dialog: nothing answered, or the server will take it shortly; the row's Retry is enough. */
fun FeedError.isRetryOnly(): Boolean = this == FeedError.Transport ||
    this is FeedError.TemporarilyUnavailable ||
    this is FeedError.Server && status >= 500

/** Over an hour is the day's cap; else the minutes to wait, at least one; no time given is "later". */
private fun commentRateLimited(error: FeedError.RateLimited, dailyCap: Int?): FeedWords {
    val seconds = error.retryAfter?.inWholeSeconds?.toInt()
    return when {
        seconds != null && FeedCounts.isDailyCap(seconds) ->
            dailyCap?.let { FeedWords.Plural(SpiralPlurals.screen_feed_comment_daily_cap_notice, it) }
                ?: FeedWords.Plain(SpiralStrings.screen_feed_comment_error_rate_limited_later)
        seconds != null -> FeedWords.Plural(SpiralPlurals.screen_feed_comment_error_rate_limited_minutes, FeedCounts.waitMinutes(seconds))
        else -> FeedWords.Plain(SpiralStrings.screen_feed_comment_error_rate_limited_later)
    }
}

/** Whether a refusal says the day's cap is reached: the standing is read again then. */
fun FeedError.isDailyCap(): Boolean = this is FeedError.RateLimited && retryAfter?.inWholeSeconds?.toInt()?.let(FeedCounts::isDailyCap) == true

/** The families of W12 § 6.3's and § 6.5's failure dialogs: one title each, and a message by what the server answered. */
enum class FeedActionFailure(
    @StringRes val title: Int,
    @StringRes private val transport: Int,
    @StringRes private val unavailable: Int,
    @StringRes private val tryShortly: Int,
    @StringRes private val accountRestricted: Int,
    @StringRes private val server: Int,
    @StringRes private val notFound: Int?,
) {
    DeletePost(
        title = SpiralStrings.screen_feed_post_delete_failed,
        transport = SpiralStrings.screen_feed_post_delete_failed_message,
        unavailable = SpiralStrings.screen_feed_post_delete_failed_unavailable_message,
        tryShortly = SpiralStrings.screen_feed_post_delete_failed_try_shortly_message,
        accountRestricted = SpiralStrings.screen_feed_post_delete_failed_account_restricted_message,
        server = SpiralStrings.screen_feed_post_delete_failed_server_message,
        notFound = null,
    ),
    DeleteComment(
        title = SpiralStrings.screen_feed_comment_delete_failed,
        transport = SpiralStrings.screen_feed_comment_delete_failed_message,
        unavailable = SpiralStrings.screen_feed_comment_delete_failed_unavailable_message,
        tryShortly = SpiralStrings.screen_feed_comment_delete_failed_try_shortly_message,
        accountRestricted = SpiralStrings.screen_feed_comment_delete_failed_account_restricted_message,
        server = SpiralStrings.screen_feed_comment_delete_failed_server_message,
        notFound = null,
    ),
    ToggleComments(
        title = SpiralStrings.screen_feed_comments_toggle_failed,
        transport = SpiralStrings.screen_feed_action_failed_message,
        unavailable = SpiralStrings.screen_feed_action_failed_unavailable_message,
        tryShortly = SpiralStrings.screen_feed_action_failed_try_shortly_message,
        accountRestricted = SpiralStrings.screen_feed_action_failed_account_restricted_message,
        server = SpiralStrings.screen_feed_action_failed_server_message,
        notFound = SpiralStrings.screen_feed_post_not_available_message,
    ),
    Report(
        title = SpiralStrings.screen_feed_report_failed_title,
        transport = SpiralStrings.screen_feed_action_failed_message,
        unavailable = SpiralStrings.screen_feed_unavailable_message,
        tryShortly = SpiralStrings.screen_feed_action_failed_try_shortly_message,
        accountRestricted = SpiralStrings.screen_feed_action_failed_account_restricted_message,
        server = SpiralStrings.screen_feed_action_failed_server_message,
        notFound = SpiralStrings.screen_feed_report_not_available_message,
    ),
    Unhide(
        title = SpiralStrings.screen_feed_unhide_failed,
        transport = SpiralStrings.screen_feed_action_failed_message,
        unavailable = SpiralStrings.screen_feed_action_failed_unavailable_message,
        tryShortly = SpiralStrings.screen_feed_action_failed_try_shortly_message,
        accountRestricted = SpiralStrings.screen_feed_action_failed_account_restricted_message,
        server = SpiralStrings.screen_feed_action_failed_server_message,
        notFound = SpiralStrings.screen_feed_post_not_available_message,
    );

    /** Only [FeedError.Transport] blames the connection; any other answer gets the server's words. */
    @StringRes
    fun message(error: FeedError): Int = when (error) {
        FeedError.Transport -> transport
        FeedError.Unavailable -> unavailable
        is FeedError.RateLimited, is FeedError.TemporarilyUnavailable -> tryShortly
        FeedError.Forbidden -> accountRestricted
        FeedError.NotFound -> notFound ?: server
        else -> server
    }
}
