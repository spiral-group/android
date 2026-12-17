/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import androidx.compose.material3.SnackbarDuration
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.api.HomeRoutes
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.spiral.strings.SpiralStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sends the person's posts in the session (W12 § 4), so that closing the composer or leaving the tab stops none: the store sends each
 * key once and shows it on Latest as on its way, then as made or refused. A refusal stays on its row with Retry; nothing is sent again
 * by itself.
 *
 * The draft file is read and written here, off the main thread and one at a time, so a draft written before a send is on disk before the
 * store sends it, and the store deletes it only after the server answered.
 *
 * A post the server held for review, marked sensitive, or answered in any state but plainly visible opens on its own page, whose banner
 * says why (W12 § 4), when the feed is what the person sees; elsewhere a snackbar says so, with Open. A held or removed one is out of
 * Latest and in «My posts» (decision of 2026-11-28); one marked sensitive is visible, so it stays in Latest behind «Show». A plainly
 * visible one says "posted".
 */
@OptIn(ExperimentalCoroutinesApi::class)
@SingleIn(SessionScope::class)
@Inject
class FeedPostSender(
    private val store: FeedStore,
    private val drafts: FeedDraftStore,
    @SessionCoroutineScope
    private val sessionCoroutineScope: CoroutineScope,
    dispatchers: CoroutineDispatchers,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val homeRoutes: HomeRoutes,
    private val feedOnScreen: FeedOnScreen,
) {
    private val files = dispatchers.io.limitedParallelism(1)

    suspend fun readDraft(): FeedDraft? = withContext(files) { drafts.read() }

    /** A blank text deletes the draft with [key]. */
    fun keepDraft(text: String, key: String) {
        sessionCoroutineScope.launch(files) {
            if (text.isBlank()) drafts.delete(key) else drafts.write(FeedDraft(text, key))
        }
    }

    fun deleteDraft(key: String) {
        sessionCoroutineScope.launch(files) { drafts.delete(key) }
    }

    /** The draft is kept first: if the app closes before the answer, the restored draft sends this key, not a new post. */
    fun send(text: String, key: String) {
        sessionCoroutineScope.launch(files) {
            drafts.write(FeedDraft(text, key))
            sessionCoroutineScope.launch { onAnswer(store.publish(text, key)) }
        }
    }

    fun retry(key: String) {
        sessionCoroutineScope.launch { store.retryPost(key)?.let { onAnswer(it) } }
    }

    private fun onAnswer(result: FeedResult<FeedPost>) {
        val post = (result as? FeedResult.Success)?.value ?: return
        if (post.state == FeedPostState.Visible && !post.content.isSensitive) {
            snackbarDispatcher.post(SnackbarMessage(SpiralStrings.screen_feed_composer_posted))
        } else {
            val route = HomeRoute.Feed(FeedTarget.Post(post.id))
            if (feedOnScreen.isShown) {
                // The person is on the feed: they land on why, as iOS pushes it on the Feed's stack
                homeRoutes.open(route)
            } else {
                // Elsewhere (a chat, the settings): said, with the way to it (operator, 2026-11-28)
                snackbarDispatcher.post(
                    SnackbarMessage(
                        messageResId = SpiralStrings.screen_feed_post_held_snackbar,
                        duration = SnackbarDuration.Long,
                        actionResId = SpiralStrings.screen_feed_post_held_snackbar_open,
                        action = { homeRoutes.open(route) },
                    )
                )
            }
        }
    }
}
