/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.api

import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppPostSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * The room's actions of interactive posts and one reader per post (I2 handoff § 2, iOS `SpiralAppActionFeed`): one subscription per room,
 * shared by the posts' cards and their live sessions. One per room.
 */
interface SpiralPostFeed {
    /**
     * The reader of [postEventId] for a card now shown, made the first time. Counted at once; each call that returns is paired with a
     * [release], and one cancelled before it returns counts nothing. While any is held the post is shown, and its reads are the SDK's
     * schedule's (W9 § 6.9): the first, again after a failure, and the holes.
     */
    suspend fun acquire(postEventId: EventId, language: String): SpiralPostReader

    /** The card of [postEventId] isn't shown any more. */
    suspend fun release(postEventId: EventId)

    /** The person asked for [postEventId] (Retry): its reader, if one is held, reads now as the SDK's schedule says (W9 § 6.9). */
    fun personAsked(postEventId: EventId)
}

/** One post's reader, as a card sees it (W9 § 6.9). */
interface SpiralPostReader {
    val verdict: StateFlow<SpiralPostVerdict>
}

/** What a post's reader can say (W9 § 6.9). */
sealed interface SpiralPostVerdict {
    /** No relations read has succeeded yet: «not read yet», which must not look like «nothing there». */
    data object NotRead : SpiralPostVerdict

    /** The read failed and nothing is known. */
    data object Failed : SpiralPostVerdict

    /**
     * Vouched: ready, or partial ([SpiralAppPostSnapshot.isReady] false).
     *
     * @property snapshot the fold as read.
     * @property catchUp it came from a relations read that recovered history (an action this reader didn't hold, or a hole partly
     *   explained), not from a live action (W9 § 3.3b, shell README § Pushes).
     */
    data class Read(val snapshot: SpiralAppPostSnapshot, val catchUp: Boolean = false) : SpiralPostVerdict
}
