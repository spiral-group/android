/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.spiral.strings.SpiralPlurals
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts

/** A text that may need a number. */
@Immutable
sealed interface FeedWords {
    data class Plain(@StringRes val id: Int) : FeedWords

    data class Plural(@PluralsRes val id: Int, val count: Int) : FeedWords
}

@Composable
fun FeedWords.text(): String = when (this) {
    is FeedWords.Plain -> stringResource(id)
    is FeedWords.Plural -> pluralStringResource(id, count, count)
}

/** Why a post was refused, in the server's terms (W12 § 6.4): a title for the dialog, and the message the pending row shows too. */
@Immutable
data class FeedPostRefusal(@StringRes val title: Int, val message: FeedWords) {
    @Composable
    fun message(): String = message.text()
}

/**
 * W12 § 6.4's table. The connection is blamed only when nothing answered ([FeedError.Transport]); any other answer gets the server's
 * words. The daily cap is the standing's, when it is known.
 */
fun feedPostRefusal(error: FeedError, dailyCap: Int?): FeedPostRefusal = when (error) {
    FeedError.LinkRefused -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_link_refused_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_link_refused_message),
    )
    FeedError.Duplicate -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_duplicate_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_duplicate_message),
    )
    FeedError.Suspended -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_suspended_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_suspended_message),
    )
    is FeedError.RateLimited -> FeedPostRefusal(SpiralStrings.screen_feed_composer_error_rate_limited_title, rateLimited(error, dailyCap))
    FeedError.ReadOnly -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_read_only_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_read_only_message),
    )
    FeedError.Unavailable -> FeedPostRefusal(
        SpiralStrings.screen_feed_unavailable_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_unavailable_message),
    )
    FeedError.IdempotencyKeyReused -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_key_reused_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_key_reused_message),
    )
    is FeedError.TemporarilyUnavailable -> generic(SpiralStrings.screen_feed_composer_error_try_shortly_message)
    // The homeserver doesn't show the account (locked or suspended there).
    FeedError.Forbidden -> FeedPostRefusal(
        SpiralStrings.screen_feed_composer_error_suspended_title,
        FeedWords.Plain(SpiralStrings.screen_feed_composer_error_account_restricted_message),
    )
    FeedError.Server(status = 400) -> generic(SpiralStrings.screen_feed_composer_error_not_accepted_message)
    FeedError.Unprocessable -> generic(SpiralStrings.screen_feed_composer_error_unsupported_message)
    FeedError.Transport -> generic(SpiralStrings.screen_feed_composer_error_generic_message)
    else -> generic(SpiralStrings.screen_feed_composer_error_server_message)
}

private fun generic(@StringRes message: Int) = FeedPostRefusal(SpiralStrings.screen_feed_composer_error_generic_title, FeedWords.Plain(message))

/** Over an hour is the day's cap; else the minutes to wait, at least one; no time given is "later". */
private fun rateLimited(error: FeedError.RateLimited, dailyCap: Int?): FeedWords {
    val seconds = error.retryAfter?.inWholeSeconds?.toInt()
    return when {
        seconds != null && FeedCounts.isDailyCap(seconds) ->
            dailyCap?.let { FeedWords.Plural(SpiralPlurals.screen_feed_composer_daily_cap_notice, it) }
                ?: FeedWords.Plain(SpiralStrings.screen_feed_composer_error_rate_limited_later)
        seconds != null -> FeedWords.Plural(SpiralPlurals.screen_feed_composer_error_rate_limited_minutes, FeedCounts.waitMinutes(seconds))
        else -> FeedWords.Plain(SpiralStrings.screen_feed_composer_error_rate_limited_later)
    }
}
