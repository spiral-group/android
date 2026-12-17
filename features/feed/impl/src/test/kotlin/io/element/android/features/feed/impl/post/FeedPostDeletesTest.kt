/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.test.A_POST_ID
import org.junit.Test

/** What the session keeps of a post's delete once a page took its answer. */
class FeedPostDeletesTest {
    private val deletes = FeedPostDeletes()

    @Test
    fun `a refused answer that a page took is kept as refused, never as deleted`() {
        val answer = deletes.begin(A_POST_ID).apply { complete(FeedError.Forbidden) }
        deletes.taken(A_POST_ID, answer)
        assertThat(deletes.answer(A_POST_ID)).isNull()
        assertThat(deletes.settled(A_POST_ID)).isEqualTo(FeedPostDeletes.Settled.Refused(FeedError.Forbidden))
    }

    @Test
    fun `a new delete of the post clears what the last one left`() {
        val answer = deletes.begin(A_POST_ID).apply { complete(null) }
        deletes.taken(A_POST_ID, answer)
        assertThat(deletes.settled(A_POST_ID)).isEqualTo(FeedPostDeletes.Settled.Deleted)
        deletes.begin(A_POST_ID)
        assertThat(deletes.settled(A_POST_ID)).isNull()
    }
}
