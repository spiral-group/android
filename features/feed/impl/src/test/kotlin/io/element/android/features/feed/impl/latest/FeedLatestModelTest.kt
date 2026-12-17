/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.composer.FeedPostSender
import io.element.android.features.feed.test.FakeFeedEntryPoint
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedEngagement
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.feed.test.aFeedPage
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.permalink.FakePermalinkParser
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FeedLatestModelTest {
    private val store = FakeFeedStore()

    @Test
    fun `a Home that is gone reads nothing more`() = runTest {
        var reads = 0
        val service = FakeFeedService(latestResult = { _, _ ->
            reads++
            FeedResult.Success(aFeedPage(aFeedPost(id = "a"), nextCursor = "c1"))
        })
        val homeScope = CoroutineScope(coroutineContext + Job())
        val model = FeedLatestModel(homeScope, service, store, testCoroutineDispatchers()).apply { start() }
        testScheduler.advanceUntilIdle()
        assertThat(reads).isEqualTo(1)
        homeScope.cancel()
        model.pager.loadFirst(asked = true)
        model.pager.loadMore(asked = true)
        testScheduler.advanceUntilIdle()
        assertThat(reads).isEqualTo(1)
    }

    @Test
    fun `each Home gets its own model, and the one before stops with its Home`() = runTest {
        var reads = 0
        val service = FakeFeedService(latestResult = { _, _ ->
            reads++
            FeedResult.Success(aFeedPage(aFeedPost(id = "a")))
        })
        val dispatchers = testCoroutineDispatchers()
        val snackbars = SnackbarDispatcher()
        val tab = FeedHomeTab(
            service = service,
            store = store,
            engagement = FakeFeedEngagement(),
            matrixClient = FakeMatrixClient(),
            snackbarDispatcher = snackbars,
            dispatchers = dispatchers,
            sender = FeedPostSender(store, FakeFeedDraftStore(), backgroundScope, dispatchers, snackbars, FakeHomeRoutes(), FeedOnScreen()),
            entryPoint = FakeFeedEntryPoint(canOpenResult = { false }),
            feedOnScreen = FeedOnScreen(),
            permalinkParser = FakePermalinkParser(),
        )
        val firstHome = CoroutineScope(coroutineContext + Job())
        tab.onHomeBuilt(firstHome)
        val first = tab.currentModel
        testScheduler.advanceUntilIdle()
        firstHome.cancel()
        val secondHome = CoroutineScope(coroutineContext + Job())
        tab.onHomeBuilt(secondHome)
        val second = tab.currentModel
        testScheduler.advanceUntilIdle()
        assertThat(second).isNotSameInstanceAs(first)
        assertThat(reads).isEqualTo(2)
        first!!.pager.loadFirst(asked = true)
        testScheduler.advanceUntilIdle()
        assertThat(reads).isEqualTo(2)
        secondHome.cancel()
    }
}
