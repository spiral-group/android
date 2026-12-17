/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.likers

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.impl.aRealFeedStore
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.core.FeedPostLikes
import io.element.android.libraries.feed.api.model.FeedLiker
import io.element.android.libraries.feed.api.model.FeedLikersPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.A_FEED_TIME
import io.element.android.libraries.feed.test.A_POST_ID
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedAuthor
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

class FeedLikersPresenterTest {
    @Test
    fun `each person once, blocked people left out, a row of the next page opens nothing new twice`() = runTest {
        val service = FakeFeedService(likersResult = { _, cursor, _ ->
            FeedResult.Success(
                if (cursor == null) {
                    FeedLikersPage(likers("@a", "@b", "@blocked"), "next")
                } else {
                    FeedLikersPage(likers("@b", "@c"), null)
                }
            )
        })
        val client = FakeMatrixClient(ignoredUsersFlow = MutableStateFlow(persistentListOf(UserId("@blocked:spiral.md"))))
        test(service, client) {
            val first = settled()
            assertThat(first.likers.map { it.author.userId }).containsExactly("@a:spiral.md", "@b:spiral.md").inOrder()
            first.eventSink(FeedLikersEvent.LoadMore(asked = true))
            assertThat(settled().likers.map { it.author.userId }).containsExactly("@a:spiral.md", "@b:spiral.md", "@c:spiral.md").inOrder()
        }
    }

    @Test
    fun `pages of nobody to show are read past, ten at most, then a tap reads on`() = runTest {
        var reads = 0
        val service = FakeFeedService(likersResult = { _, _, _ ->
            reads++
            FeedResult.Success(FeedLikersPage(likers("@blocked"), "c$reads"))
        })
        val client = FakeMatrixClient(ignoredUsersFlow = MutableStateFlow(persistentListOf(UserId("@blocked:spiral.md"))))
        test(service, client) {
            val paused = settled()
            assertThat(paused.more).isEqualTo(FeedMoreRow.Paused)
            assertThat(reads).isEqualTo(10)
            assertThat(paused.content).isEqualTo(FeedLikersContent.Shown(isEmpty = false))
        }
    }

    @Test
    fun `a failed read is its error with Retry, never nobody, and the feed's 404 is not available`() = runTest {
        var result: FeedResult<FeedLikersPage> = FeedResult.Failure(FeedError.Server(500))
        test(FakeFeedService(likersResult = { _, _, _ -> result })) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedLikersContent.Failed)
            result = FeedResult.Success(FeedLikersPage(persistentListOf(), null))
            failed.eventSink(FeedLikersEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedLikersContent.Shown(isEmpty = true))
        }
        test(FakeFeedService(likersResult = { _, _, _ -> FeedResult.Failure(FeedError.NotFound) })) {
            assertThat(settled().content).isEqualTo(FeedLikersContent.NotAvailable)
        }
    }

    @Test
    fun `the likers are read again when the post's likes move`() = runTest {
        var reads = 0
        val service = FakeFeedService(likersResult = { _, _, _ ->
            reads++
            FeedResult.Success(FeedLikersPage(likers("@a"), null))
        })
        val store = aRealFeedStore(backgroundScope, service)
        store.upsertPosts(listOf(aFeedPost(likes = 1)))
        test(service, store = store) {
            settled()
            assertThat(reads).isEqualTo(1)
            store.setLikes(A_POST_ID, FeedPostLikes(likes = 2, isLiked = true))
            settled()
            assertThat(reads).isEqualTo(2)
        }
    }

    // Rule 6: a re-read never shrinks what the person scrolled

    @Test
    fun `when the likes move, page 1 is read again in place and the rows below and the cursor stay`() = runTest {
        val cursors = mutableListOf<String?>()
        var firstPage = likersAt("@b" to 2, "@a" to 1)
        val service = FakeFeedService(likersResult = { _, cursor, _ ->
            cursors += cursor
            FeedResult.Success(
                when (cursor) {
                    null -> FeedLikersPage(firstPage, "c1")
                    "c1" -> FeedLikersPage(likersAt("@y" to -1, "@z" to -2), "c2")
                    else -> FeedLikersPage(persistentListOf(), null)
                }
            )
        })
        val store = aRealFeedStore(backgroundScope, service)
        store.upsertPosts(listOf(aFeedPost(likes = 4)))
        test(service, store = store) {
            settled().eventSink(FeedLikersEvent.LoadMore(asked = true))
            assertThat(settled().likers.map { it.author.userId.substringBefore(':') }).containsExactly("@b", "@a", "@y", "@z").inOrder()
            firstPage = likersAt("@new" to 3, "@b" to 2, "@a" to 1)
            store.setLikes(A_POST_ID, FeedPostLikes(likes = 5, isLiked = false))
            val reread = settled()
            assertThat(reread.likers.map { it.author.userId.substringBefore(':') }).containsExactly("@new", "@b", "@a", "@y", "@z").inOrder()
            reread.eventSink(FeedLikersEvent.LoadMore(asked = true))
            settled()
            assertThat(cursors.last()).isEqualTo("c2")
        }
    }

    // Rule 2: the bottom row follows the pager

    @Test
    fun `no bottom row shows before a first page`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedLikersPage>>()
        test(FakeFeedService(likersResult = { _, _, _ -> answer.await() })) {
            val reading = settled()
            assertThat(reading.content).isEqualTo(FeedLikersContent.Loading)
            assertThat(reading.more).isEqualTo(FeedMoreRow.Exhausted)
        }
    }

    private fun likersAt(vararg people: Pair<String, Int>): ImmutableList<FeedLiker> =
        people.map { (localpart, minutes) -> FeedLiker(aFeedAuthor(userId = "$localpart:spiral.md", name = localpart.drop(1)), A_FEED_TIME + minutes.minutes) }
            .toImmutableList()

    private fun likers(vararg localparts: String): ImmutableList<FeedLiker> =
        localparts.map { FeedLiker(aFeedAuthor(userId = "$it:spiral.md", name = it.drop(1)), A_FEED_TIME) }.toImmutableList()

    private suspend fun TestScope.test(
        service: FakeFeedService,
        matrixClient: FakeMatrixClient = FakeMatrixClient(),
        store: DefaultFeedStore = aRealFeedStore(backgroundScope, service),
        block: suspend Settling<FeedLikersState>.() -> Unit,
    ) {
        val model = FeedLikersModel(A_POST_ID, backgroundScope, service) { id -> matrixClient.ignoredUsersFlow.value.any { it.value == id } }
        FeedLikersPresenter(model, store, matrixClient, SnackbarDispatcher())
            .testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { Settling(this, this@test).block() }
    }
}
