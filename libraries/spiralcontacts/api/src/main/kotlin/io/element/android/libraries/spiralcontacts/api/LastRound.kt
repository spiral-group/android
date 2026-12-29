/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralcontacts.api

import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupFailure
import io.element.android.libraries.matrix.api.spiral.contacts.PhoneLookupResult
import kotlin.time.Instant

/** What a round has to say to the person. */
enum class RoundSaid {
    /** Everybody in the phone book had their turn: whoever isn't found isn't on Spiral. */
    CheckedAll,

    /** The day's lookups ended before the phone book did: the rest is checked tomorrow. */
    LeftOver,
    Failed,

    /** It asked nothing, or there is nothing to look up with: what the round before it said stays. */
    Nothing,
}

val MatchRefresh.said: RoundSaid
    get() = when (this) {
        is MatchRefresh.Ended -> result.said
        MatchRefresh.NotStored -> RoundSaid.Failed
    }

val PhoneLookupResult.said: RoundSaid
    get() = when (this) {
        is PhoneLookupResult.Matched -> if (notAsked == 0) RoundSaid.CheckedAll else RoundSaid.LeftOver
        is PhoneLookupResult.Failed -> if (failure is PhoneLookupFailure.QuotaReached) RoundSaid.LeftOver else RoundSaid.Failed
        PhoneLookupResult.BookUnreadable -> RoundSaid.Failed
        PhoneLookupResult.NothingToAsk,
        PhoneLookupResult.NoContactsPermission,
        PhoneLookupResult.NumberRequired,
        PhoneLookupResult.Unavailable,
        PhoneLookupResult.NotForThisAccount -> RoundSaid.Nothing
    }

/** What is kept of this round's word; null when it has none. */
val PhoneLookupResult.lastRound: LastRound?
    get() = when (said) {
        RoundSaid.Nothing -> null
        RoundSaid.LeftOver -> LastRound(RoundSaid.LeftOver, until = resetsAt)
        RoundSaid.CheckedAll,
        RoundSaid.Failed -> LastRound(said)
    }

private val PhoneLookupResult.resetsAt: Instant?
    get() = when (this) {
        is PhoneLookupResult.Matched -> resetsAt
        is PhoneLookupResult.Failed -> (failure as? PhoneLookupFailure.QuotaReached)?.resetsAt
        else -> null
    }

/**
 * What the last round that said anything said, kept for the next start of the app. It tells nothing of the phone book: no number, no name
 * and no mark of one.
 *
 * @property said [RoundSaid.Nothing] is never stored.
 * @property until «the rest tomorrow» stands until the day's quota starts again, which Rust says; null for any other word.
 */
data class LastRound(val said: RoundSaid, val until: Instant? = null) {
    fun stands(nowMs: Long): Boolean = said != RoundSaid.LeftOver || until != null && nowMs < until.toEpochMilliseconds()

    /** Whether [later] leaves this word where it is: a failure is told until the next round, and takes nothing of what was found out before it. */
    fun outlasts(later: LastRound, nowMs: Long): Boolean = later.said == RoundSaid.Failed && said != RoundSaid.Failed && stands(nowMs)
}
