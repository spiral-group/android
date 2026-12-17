/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.post

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.feed.api.FeedError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.util.concurrent.ConcurrentHashMap

/**
 * The answers of the session's post deletes, by post id, for a page rebuilt while its delete ran (the activity was recreated): the
 * page that asked went with its node, so the rebuilt one takes the answer and closes, or says why not (W12 § 6.3).
 */
@SingleIn(SessionScope::class)
@Inject
class FeedPostDeletes {
    private val answers = ConcurrentHashMap<String, CompletableDeferred<FeedError?>>()

    /** The last settled delete of each post whose answer a page took: it said so already, deleted or why not. */
    private val outcomes = ConcurrentHashMap<String, Settled>()

    /** A delete a page settled: the post went, or the server said why not. */
    sealed interface Settled {
        data object Deleted : Settled

        data class Refused(val error: FeedError) : Settled
    }

    /** A delete of [postId] starts: its answer is `null` once the post is gone, else why it isn't. */
    fun begin(postId: String): CompletableDeferred<FeedError?> = CompletableDeferred<FeedError?>().also {
        outcomes.remove(postId)
        answers[postId] = it
    }

    /** The last delete of [postId] that no page has taken, on its way or answered. */
    fun answer(postId: String): Deferred<FeedError?>? = answers[postId]

    /**
     * How the last delete of [postId] that a page took ended: a page rebuilt from a state saved before that, as after a configuration
     * change in the background, closes without saying it again, or shows the refusal the old page showed.
     */
    fun settled(postId: String): Settled? = outcomes[postId]

    /** A page settled [answer], which is complete: no later page of the post takes it again. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun taken(postId: String, answer: Deferred<FeedError?>) {
        if (answers.remove(postId, answer)) outcomes[postId] = answer.getCompleted()?.let(Settled::Refused) ?: Settled.Deleted
    }
}
