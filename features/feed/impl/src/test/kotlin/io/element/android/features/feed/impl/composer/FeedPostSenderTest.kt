/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.composer

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FeedPostSenderTest {
    private val drafts = FakeFeedDraftStore()

    @Test
    fun `the draft is on disk before the post is sent`() = runTest {
        var onDisk: FeedDraft? = null
        val store = FakeFeedStore(publishResult = { _, _ ->
            onDisk = drafts.draft
            FeedResult.Success(aFeedPost())
        })
        createSender(store).send("Hello", "k1")
        testScheduler.advanceUntilIdle()
        assertThat(onDisk).isEqualTo(FeedDraft("Hello", "k1"))
    }

    @Test
    fun `on the feed, a post held, removed or marked sensitive opens on its own page, a visible one says it was posted`() = runTest {
        val routes = FakeHomeRoutes()
        val snackbars = SnackbarDispatcher()
        val posts = listOf(
            aFeedPost(id = "held", isAuthor = true, state = FeedPostState.Held),
            aFeedPost(id = "removed", isAuthor = true, state = FeedPostState.Removed),
            aFeedPost(id = "sensitive", isAuthor = true, isSensitive = true),
            aFeedPost(id = "visible", isAuthor = true),
        )
        val store = FakeFeedStore(publishResult = { _, key -> FeedResult.Success(posts.single { it.id == key }) })
        val onScreen = FeedOnScreen().apply { show() }
        val sender = FeedPostSender(store, drafts, this, testCoroutineDispatchers(), snackbars, routes, onScreen)
        posts.forEach { sender.send("Hello", it.id) }
        testScheduler.advanceUntilIdle()
        assertThat(routes.opened).containsExactly(
            HomeRoute.Feed(FeedTarget.Post("held")),
            HomeRoute.Feed(FeedTarget.Post("removed")),
            HomeRoute.Feed(FeedTarget.Post("sensitive")),
        ).inOrder()
        assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_composer_posted)
    }

    @Test
    fun `away from the feed, a held post is said with Open, which opens its page`() = runTest {
        val routes = FakeHomeRoutes()
        val snackbars = SnackbarDispatcher()
        val onScreen = FeedOnScreen()
        // The feed showed when the person sent it, and they went to a chat meanwhile
        val feed = onScreen.show()
        val store = FakeFeedStore(publishResult = { _, _ -> FeedResult.Success(aFeedPost(id = "held", isAuthor = true, state = FeedPostState.Held)) })
        val sender = FeedPostSender(store, drafts, this, testCoroutineDispatchers(), snackbars, routes, onScreen)
        feed.close()
        sender.send("Hello", "k1")
        testScheduler.advanceUntilIdle()
        assertThat(routes.opened).isEmpty()
        val message = snackbars.snackbarMessage.first()!!
        assertThat(message.messageResId).isEqualTo(SpiralStrings.screen_feed_post_held_snackbar)
        assertThat(message.actionResId).isEqualTo(SpiralStrings.screen_feed_post_held_snackbar_open)
        message.action()
        assertThat(routes.opened).containsExactly(HomeRoute.Feed(FeedTarget.Post("held")))
    }

    @Test
    fun `a refused post opens nothing`() = runTest {
        val routes = FakeHomeRoutes()
        val store = FakeFeedStore(publishResult = { _, _ -> FeedResult.Failure(FeedError.Transport) })
        FeedPostSender(store, drafts, this, testCoroutineDispatchers(), SnackbarDispatcher(), routes, FeedOnScreen()).send("Hello", "k1")
        testScheduler.advanceUntilIdle()
        assertThat(routes.opened).isEmpty()
    }

    private fun TestScope.createSender(store: FakeFeedStore) =
        FeedPostSender(store, drafts, this, testCoroutineDispatchers(), SnackbarDispatcher(), FakeHomeRoutes(), FeedOnScreen())
}
