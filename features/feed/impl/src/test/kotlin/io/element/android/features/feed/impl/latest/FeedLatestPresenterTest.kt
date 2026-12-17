/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.latest

import androidx.lifecycle.Lifecycle
import app.cash.turbine.TurbineTestContext
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedTarget
import io.element.android.features.feed.impl.aFeedCoreFactory
import io.element.android.features.feed.impl.components.FeedCardAction
import io.element.android.features.feed.impl.components.FeedOnScreen
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.composer.FeedPostSender
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedEngagement
import io.element.android.libraries.feed.api.FeedEngagementMessage
import io.element.android.libraries.feed.api.FeedEngagementResult
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.PendingPost
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedFailureCode
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.impl.engagement.DefaultFeedEngagement
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.feed.test.A_FEED_TIME
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedEngagement
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.FakeFeedStore
import io.element.android.libraries.feed.test.aFeedAuthor
import io.element.android.libraries.feed.test.aFeedPage
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.spiralrules.feed.FeedCounts
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testCoroutineDispatchers
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.hours

class FeedLatestPresenterTest {
    private val store = FakeFeedStore()
    private val snackbars = SnackbarDispatcher()

    @Test
    fun `the first page shows, the pinned post once on top and out of the list`() = runTest {
        val pinned = aFeedPost(id = "pinned", author = aFeedAuthor(userId = "@spiral:spiral.md", isOfficial = true))
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(pinned, aFeedPost(id = "a"), nextCursor = "c1", pinned = pinned)) })
        test(service) {
            val state = settled()
            assertThat(state.content).isEqualTo(FeedLatestContent.Posts(isOffline = false))
            assertThat(state.pinned?.id).isEqualTo("pinned")
            assertThat(state.items.map { it.key }).containsExactly("a")
            assertThat(state.isEmpty).isFalse()
            assertThat(store.calls).contains("show ${FeedListId.Latest}")
        }
    }

    @Test
    fun `a failed first page is the failure with nothing kept, never the empty feed`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Failure(FeedError.Transport) })
        test(service) {
            val state = settled()
            assertThat(state.content).isEqualTo(FeedLatestContent.Failed)
            assertThat(state.isEmpty).isFalse()
        }
    }

    @Test
    fun `a failed first page over a kept page is offline, says so, and doesn't page`() = runTest {
        val kept = aFeedPage(aFeedPost(id = "kept"), nextCursor = "c1")
        val service = FakeFeedService(
            cachedFirstPageResult = { kept },
            latestResult = { _, _ -> FeedResult.Failure(FeedError.Transport) },
        )
        test(service) {
            val state = settled()
            assertThat(state.content).isEqualTo(FeedLatestContent.Posts(isOffline = true))
            assertThat(state.items.map { it.key }).containsExactly("kept")
            assertThat(state.isEmpty).isFalse()
            assertThat(state.more).isEqualTo(FeedMoreRow.Idle)
        }
    }

    @Test
    fun `the end of the list with nothing in it is empty`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage()) })
        test(service) {
            assertThat(settled().isEmpty).isTrue()
        }
    }

    // The Feed tab opened over a first page Home read before (staging, 2026-12-13): it flashed «Be the first today», then the posts.

    @Test
    fun `a first page read before the tab opened is the placeholders until the store's list is here, never the empty feed`() = runTest {
        val pinned = aFeedPost(id = "pinned", author = aFeedAuthor(userId = "@spiral:spiral.md", isOfficial = true))
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(pinned, aFeedPost(id = "a"), pinned = pinned)) })
        test(service, firstPageReadBefore = true) {
            val states = listOf(consumeFirst()) + consumeAll()
            assertThat(states.map { it.isEmpty }).doesNotContain(true)
            assertThat(states.first().content).isEqualTo(FeedLatestContent.Loading(showsPinned = true))
            val shown = states.last()
            assertThat(shown.content).isEqualTo(FeedLatestContent.Posts(isOffline = false))
            assertThat(shown.pinned?.id).isEqualTo("pinned")
            assertThat(shown.items.map { it.key }).containsExactly("a")
        }
    }

    @Test
    fun `a first page read before the tab opened shows from the first state, pinned post on top, through the session's store`() = runTest {
        val pinned = aFeedPost(id = "pinned", author = aFeedAuthor(userId = "@spiral:spiral.md", isOfficial = true))
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(pinned, aFeedPost(id = "a"), pinned = pinned)) })
        test(service, store = aRealFeedStore(backgroundScope, service), firstPageReadBefore = true) {
            val first = consumeFirst()
            assertThat(first.isEmpty).isFalse()
            assertThat(first.content).isEqualTo(FeedLatestContent.Posts(isOffline = false))
            assertThat(first.pinned?.id).isEqualTo("pinned")
            assertThat(first.items.map { it.key }).containsExactly("a")
        }
    }

    @Test
    fun `an empty first page read before the tab opened is empty once the store's list is here`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage()) })
        test(service, firstPageReadBefore = true) {
            assertThat(consumeFirst().content).isEqualTo(FeedLatestContent.Loading(showsPinned = false))
            assertThat(settled().isEmpty).isTrue()
        }
    }

    @Test
    fun `the unavailable feed is unavailable, with Retry reading again as asked`() = runTest {
        val asked = mutableListOf<Boolean>()
        val service = FakeFeedService(latestResult = { _, isAsked ->
            asked += isAsked
            FeedResult.Failure(FeedError.Unavailable)
        })
        test(service) {
            val state = settled()
            assertThat(state.content).isEqualTo(FeedLatestContent.Unavailable)
            state.eventSink(FeedLatestEvent.Retry)
            settled()
            assertThat(asked).containsExactly(false, true).inOrder()
        }
    }

    @Test
    fun `the pill counts new posts, and a tap clears it, scrolls to the top and reads the first page as asked`() = runTest {
        val asked = mutableListOf<Boolean>()
        val service = FakeFeedService(latestResult = { _, isAsked ->
            asked += isAsked
            FeedResult.Success(aFeedPage(aFeedPost(id = "a")))
        })
        test(service) {
            settled()
            store.newPostCount.value = 3
            val state = settled()
            assertThat(state.pill).isEqualTo(FeedCounts.NewPosts.Count(3))
            state.eventSink(FeedLatestEvent.TapPill)
            val after = settled()
            assertThat(after.pill).isNull()
            assertThat(after.scrollToTopRequest).isEqualTo(1)
            assertThat(asked).containsExactly(false, true).inOrder()
        }
    }

    @Test
    fun `no pill over a list that isn't shown`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Failure(FeedError.Transport) })
        store.newPostCount.value = 5
        test(service) {
            assertThat(settled().pill).isNull()
        }
    }

    @Test
    fun `a blocked person's posts leave at once, the pinned one included`() = runTest {
        val blocked = aFeedAuthor(userId = "@troll:spiral.md")
        val pinned = aFeedPost(id = "pinned", author = blocked)
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"), aFeedPost(id = "b", author = blocked), pinned = pinned)) },
        )
        val ignored = MutableStateFlow(persistentListOf<UserId>())
        test(service, FakeMatrixClient(ignoredUsersFlow = ignored)) {
            assertThat(settled().items.map { it.key }).containsExactly("a", "b")
            ignored.value = persistentListOf(UserId("@troll:spiral.md"))
            val state = settled()
            assertThat(state.items.map { it.key }).containsExactly("a")
            assertThat(state.pinned).isNull()
        }
    }

    @Test
    fun `a failed pull over a shown list keeps it and says so`() = runTest {
        var answer: FeedResult<FeedPage> = FeedResult.Success(aFeedPage(aFeedPost(id = "a")))
        val service = FakeFeedService(latestResult = { _, _ -> answer })
        test(service) {
            settled()
            answer = FeedResult.Failure(FeedError.Transport)
            settled().eventSink(FeedLatestEvent.PullToRefresh)
            val state = settled()
            assertThat(state.content).isEqualTo(FeedLatestContent.Posts(isOffline = false))
            assertThat(state.items.map { it.key }).containsExactly("a")
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_refresh_failed)
        }
    }

    @Test
    fun `the store's stale list is read again through the pager, and nothing is shown once the tab stops`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) })
        val lifecycle = FakeLifecycleOwner(Lifecycle.State.RESUMED)
        test(service, lifecycle = lifecycle) {
            settled()
            assertThat(store.rereads.keys).containsExactly(FeedListId.Latest)
            lifecycle.givenState(Lifecycle.State.CREATED)
            assertThat(store.rereads).isEmpty()
            assertThat(store.calls).contains("stopShowing ${FeedListId.Latest}")
        }
    }

    @Test
    fun `a like goes to the engagement once per tap, and its refusal says so`() = runTest {
        val likes = mutableListOf<String>()
        val engagement = FakeFeedEngagement(toggleLikeResult = {
            likes += it
            FeedEngagementResult.Refused(FeedError.Transport, FeedEngagementMessage.LikeFailed)
        })
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) })
        test(service, engagement = engagement) {
            settled().eventSink(FeedLatestEvent.Card("a", FeedCardAction.Like))
            settled()
            assertThat(likes).containsExactly("a")
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_like_failed)
        }
    }

    @Test
    fun `a like the server refused shows what showed before, through the session's store`() = runTest {
        val sessionScope = backgroundScope
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a", likes = 4))) },
            setLikedResult = { _, _ -> FeedResult.Failure(FeedError.Transport) },
        )
        val realStore = aRealFeedStore(sessionScope, service)
        val engagement = DefaultFeedEngagement(realStore, service, sessionScope)
        test(service, store = realStore, engagement = engagement) {
            val before = settled().posts().single()
            assertThat(before.isLiked).isFalse()
            settled().eventSink(FeedLatestEvent.Card("a", FeedCardAction.Like))
            val after = settled().posts().single()
            assertThat(after.isLiked).isFalse()
            assertThat(after.counts.likes).isEqualTo(4)
        }
    }

    @Test
    fun `a hide waits for the server, then the post leaves and says so`() = runTest {
        val answer = CompletableDeferred<FeedResult<Unit>>()
        val sessionScope = backgroundScope
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"), aFeedPost(id = "b"))) },
            setHiddenResult = { _, _ -> answer.await() },
        )
        val realStore = aRealFeedStore(sessionScope, service)
        test(service, store = realStore, engagement = DefaultFeedEngagement(realStore, service, sessionScope)) {
            settled().eventSink(FeedLatestEvent.Card("a", FeedCardAction.Hide))
            // While the server is asked: progress, and the post still there.
            val hiding = settled()
            assertThat(hiding.isHiding).isTrue()
            assertThat(hiding.items.map { it.key }).containsExactly("a", "b")
            answer.complete(FeedResult.Success(Unit))
            val done = settled()
            assertThat(done.isHiding).isFalse()
            assertThat(done.items.map { it.key }).containsExactly("b")
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_hidden)
        }
    }

    @Test
    fun `a refused hide keeps the post and says so`() = runTest {
        val engagement = FakeFeedEngagement(setHiddenResult = { _, _ -> FeedEngagementResult.Refused(FeedError.Transport, FeedEngagementMessage.HideFailed) })
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) })
        test(service, engagement = engagement) {
            settled().eventSink(FeedLatestEvent.Card("a", FeedCardAction.Hide))
            val state = settled()
            assertThat(state.items.map { it.key }).containsExactly("a")
            assertThat(state.isHiding).isFalse()
            assertThat(snackbars.snackbarMessage.first()?.messageResId).isEqualTo(SpiralStrings.screen_feed_hide_failed)
        }
    }

    @Test
    fun `a sent post shows on top at once, then becomes the post in the same row, sent once`() = runTest {
        val sessionScope = backgroundScope
        val answer = CompletableDeferred<FeedResult<FeedPost>>()
        val creates = mutableListOf<Pair<String, String>>()
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"), aFeedPost(id = "b"))) },
            createPostResult = { text, key ->
                creates += text to key
                answer.await()
            },
        )
        val drafts = FakeFeedDraftStore()
        val realStore = aRealFeedStore(sessionScope, service, drafts)
        val sender = FeedPostSender(realStore, drafts, sessionScope, testCoroutineDispatchers(), snackbars, FakeHomeRoutes(), feedOnScreen)
        test(service, store = realStore, sender = sender) {
            val before = settled()
            drafts.write(FeedDraft("Hello", "k1"))
            sender.send("Hello", "k1")
            sender.send("Hello", "k1")
            val sending = settled()
            assertThat(sending.items.map { it.key }).containsExactly("k1", "a", "b").inOrder()
            assertThat((sending.items.first() as FeedLatestItem.Pending).post.delivery).isEqualTo(FeedDelivery.Sending)
            assertThat(before.scrollToTopRequest).isNull()
            assertThat(sending.scrollToTopRequest).isEqualTo(1)
            answer.complete(FeedResult.Success(aFeedPost(id = "mine", text = "Hello", isAuthor = true, createdAt = A_FEED_TIME + 1.hours)))
            val made = settled()
            // The same row, now the post: first, with the row's key.
            assertThat(made.items.map { it.key }).containsExactly("k1", "a", "b").inOrder()
            assertThat((made.items.first() as FeedLatestItem.Post).post.id).isEqualTo("mine")
            assertThat(creates).containsExactly("Hello" to "k1")
            assertThat(drafts.draft).isNull()
        }
    }

    @Test
    fun `a refused post stays with the server's reason and its draft, Retry sends it again with its key, Discard drops both`() = runTest {
        val sessionScope = backgroundScope
        val creates = mutableListOf<Pair<String, String>>()
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) },
            createPostResult = { text, key ->
                creates += text to key
                FeedResult.Failure(FeedError.LinkRefused)
            },
        )
        val drafts = FakeFeedDraftStore()
        val realStore = aRealFeedStore(sessionScope, service, drafts)
        val sender = FeedPostSender(realStore, drafts, sessionScope, testCoroutineDispatchers(), snackbars, FakeHomeRoutes(), feedOnScreen)
        test(service, store = realStore, sender = sender) {
            settled()
            drafts.write(FeedDraft("See evil.example", "k1"))
            sender.send("See evil.example", "k1")
            val refused = settled()
            val row = (refused.items.first() as FeedLatestItem.Pending).post
            assertThat(row.delivery).isInstanceOf(FeedDelivery.Failed::class.java)
            assertThat(row.error).isEqualTo(FeedError.LinkRefused)
            assertThat(drafts.draft).isEqualTo(FeedDraft("See evil.example", "k1"))
            refused.eventSink(FeedLatestEvent.RetryPost("k1"))
            settled()
            assertThat(creates).containsExactly("See evil.example" to "k1", "See evil.example" to "k1")
            settled().eventSink(FeedLatestEvent.DiscardPost("k1"))
            val discarded = settled()
            assertThat(discarded.items.map { it.key }).containsExactly("a")
            assertThat(drafts.draft).isNull()
        }
    }

    @Test
    fun `a new Home asks to show the top for the next post, whatever the Home before had asked`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) })
        test(service) {
            settled()
            store.pendingPosts.value = persistentListOf(PendingPost("k1", "One", FeedDelivery.Sending, null))
            val asked = settled()
            assertThat(asked.scrollToTopRequest).isEqualTo(1)
            asked.eventSink(FeedLatestEvent.ScrolledToTop(1))
            assertThat(settled().scrollToTopRequest).isNull()
        }
        // Home built anew (the activity recreated): its own model, which counts from the start
        test(service) {
            settled()
            store.pendingPosts.value = persistentListOf(PendingPost("k2", "Two", FeedDelivery.Sending, null))
            assertThat(settled().scrollToTopRequest).isEqualTo(1)
        }
    }

    @Test
    fun `a row moved to a new key for a reused one is no new post to scroll to`() = runTest {
        val service = FakeFeedService(latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) })
        store.pendingPosts.value = persistentListOf(PendingPost("k1", "One", FeedDelivery.Failed(FeedFailureCode("transport")), FeedError.Transport))
        test(service) {
            settled()
            store.pendingPosts.value = persistentListOf(
                PendingPost("k2", "One", FeedDelivery.Failed(FeedFailureCode.IdempotencyKeyReused), FeedError.IdempotencyKeyReused)
            )
            assertThat(settled().scrollToTopRequest).isNull()
        }
    }

    @Test
    fun `a post held for review isn't on Latest, its row goes and its own page opens`() = runTest {
        val sessionScope = backgroundScope
        val held = aFeedPost(id = "mine", text = "Hello", isAuthor = true, state = FeedPostState.Held)
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) },
            createPostResult = { _, _ -> FeedResult.Success(held) },
            // No push tells the author: the store reads the notices' count
            noticesResult = { _, _, _ -> FeedResult.Success(FeedNoticePage(persistentListOf(), nextCursor = null, unread = 1)) },
        )
        val drafts = FakeFeedDraftStore()
        val realStore = aRealFeedStore(sessionScope, service, drafts)
        val routes = FakeHomeRoutes()
        val sender = FeedPostSender(realStore, drafts, sessionScope, testCoroutineDispatchers(), snackbars, routes, feedOnScreen)
        test(service, store = realStore, sender = sender) {
            settled()
            sender.send("Hello", "k1")
            val state = settled()
            assertThat(state.items.map { it.key }).containsExactly("a")
            assertThat(routes.opened).containsExactly(HomeRoute.Feed(FeedTarget.Post("mine")))
        }
    }

    @Test
    fun `a post marked sensitive is on Latest under its row's key, and its own page opens to say why`() = runTest {
        val sessionScope = backgroundScope
        val sensitive = aFeedPost(id = "mine", text = "Hello", isAuthor = true, isSensitive = true, createdAt = A_FEED_TIME + 1.hours)
        val service = FakeFeedService(
            latestResult = { _, _ -> FeedResult.Success(aFeedPage(aFeedPost(id = "a"))) },
            createPostResult = { _, _ -> FeedResult.Success(sensitive) },
            noticesResult = { _, _, _ -> FeedResult.Success(FeedNoticePage(persistentListOf(), nextCursor = null, unread = 1)) },
        )
        val drafts = FakeFeedDraftStore()
        val realStore = aRealFeedStore(sessionScope, service, drafts)
        val routes = FakeHomeRoutes()
        val sender = FeedPostSender(realStore, drafts, sessionScope, testCoroutineDispatchers(), snackbars, routes, feedOnScreen)
        test(service, store = realStore, sender = sender) {
            settled()
            sender.send("Hello", "k1")
            assertThat(settled().items.map { it.key }).containsExactly("k1", "a").inOrder()
            assertThat(routes.opened).containsExactly(HomeRoute.Feed(FeedTarget.Post("mine")))
        }
    }

    /** Latest counts itself while it shows: a held post then opens its page. */
    private val feedOnScreen = FeedOnScreen()

    private suspend fun TestScope.test(
        service: FeedService,
        matrixClient: FakeMatrixClient = FakeMatrixClient(),
        lifecycle: FakeLifecycleOwner = FakeLifecycleOwner(Lifecycle.State.RESUMED),
        store: FeedStore = this@FeedLatestPresenterTest.store,
        engagement: FeedEngagement = FakeFeedEngagement(),
        sender: FeedPostSender =
        FeedPostSender(store, FakeFeedDraftStore(), backgroundScope, testCoroutineDispatchers(), snackbars, FakeHomeRoutes(), feedOnScreen),
        pages: FeedPages = FeedPages.NONE,
        // Home read the first page before the tab's first frame, as it does when it is built.
        firstPageReadBefore: Boolean = false,
        block: suspend Settling<FeedLatestState>.() -> Unit,
    ) {
        val model = FeedLatestModel(backgroundScope, service, store, testCoroutineDispatchers()).apply { start() }
        if (firstPageReadBefore) {
            repeat(3) {
                testScheduler.advanceUntilIdle()
                testScheduler.runCurrent()
            }
            assertThat(model.pager.state.value.first).isEqualTo(FeedFirstPage.Shown)
        }
        FeedLatestPresenter(
            model = model,
            store = store,
            engagement = engagement,
            sender = sender,
            matrixClient = matrixClient,
            snackbarDispatcher = snackbars,
            pages = pages,
            feedOnScreen = feedOnScreen,
        )
            .testWithLifecycleOwner(lifecycle) { Settling(this, this@test).block() }
    }

    private fun TestScope.aRealFeedStore(
        sessionScope: CoroutineScope,
        service: FeedService,
        drafts: FakeFeedDraftStore = FakeFeedDraftStore(),
    ) = DefaultFeedStore(
        sessionCoroutineScope = sessionScope,
        dispatchers = testCoroutineDispatchers(),
        service = service,
        drafts = drafts,
        coreFactory = aFeedCoreFactory(),
    )
}

internal fun FeedLatestState.posts() = items.mapNotNull { (it as? FeedLatestItem.Post)?.post }

/**
 * A presenter's states, read once everything due has run.
 *
 * Due work runs here, on the test's scheduler, and the states are then taken without waiting. `advanceUntilIdle` stops once only
 * `backgroundScope`'s work is left, which is where the session's store, sender and models run in these tests; the test runner would
 * run that work only while the test waits on the wall clock, so under load a state was read before the store had answered.
 */
internal class Settling<T : Any>(private val turbine: TurbineTestContext<T>, private val scope: TestScope) {
    private var last: T? = null

    /** Every state until things settle, in order. */
    fun consumeAll(): List<T> = buildList {
        repeat(SETTLE_ROUNDS) {
            runDue()
            addAll(received())
        }
    }.also { states -> states.lastOrNull()?.let { last = it } }

    /** The first state, before anything due has run. */
    suspend fun consumeFirst(): T = turbine.awaitItem().also { last = it }

    fun settled(): T {
        repeat(SETTLE_ROUNDS) {
            runDue()
            received().lastOrNull()?.let { last = it }
        }
        return checkNotNull(last) { "no state" }
    }

    private fun runDue() {
        scope.testScheduler.advanceUntilIdle()
        // What advanceUntilIdle leaves: backgroundScope's work due now, and what it starts now.
        scope.testScheduler.runCurrent()
    }

    /** The states emitted so far; a failed presenter throws here. */
    private fun received(): List<T> = buildList {
        val channel = turbine.asChannel()
        while (true) {
            val next = channel.tryReceive()
            next.exceptionOrNull()?.let { throw it }
            add(next.getOrNull() ?: break)
        }
    }

    private companion object {
        const val SETTLE_ROUNDS = 3
    }
}
