/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.store

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedPostEntry
import io.element.android.libraries.feed.api.FeedReread
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.core.FeedCore
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.feed.api.core.FeedCoreView
import io.element.android.libraries.feed.api.core.FeedCreatePostAnswer
import io.element.android.libraries.feed.api.core.FeedDelivery
import io.element.android.libraries.feed.api.core.FeedEffect
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedListValues
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.core.FeedTicket
import io.element.android.libraries.feed.api.model.FeedActivityPage
import io.element.android.libraries.feed.api.model.FeedDraft
import io.element.android.libraries.feed.api.model.FeedNoticePage
import io.element.android.libraries.feed.api.model.FeedPost
import io.element.android.libraries.feed.api.reconcile.FeedPager
import io.element.android.libraries.feed.impl.cache.DefaultFeedDraftStore
import io.element.android.libraries.feed.impl.di.FeedBindingContainer
import io.element.android.libraries.feed.impl.di.FeedDraftStores
import io.element.android.libraries.feed.impl.di.FeedStores
import io.element.android.libraries.feed.test.FakeFeedCore
import io.element.android.libraries.feed.test.FakeFeedCoreFactory
import io.element.android.libraries.feed.test.FakeFeedDraftStore
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedComment
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.platformsync.api.SyncLine
import io.element.android.libraries.platformsync.test.CoreDelivery
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultFeedStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val drafts = FakeFeedDraftStore()

    /** The cores hand their effects over on the test's dispatcher, after the step, as the SDK's do from a thread of their own. */
    private val delivery = CoreDelivery.OnDispatcher()
    private val cores = FakeFeedCoreFactory(CoreDelivery(delivery))

    // Hardening 6b: each session graph, made anew with an activity the system recreates (a font size), had a feed of its own, which read
    // Latest again from nothing, and a draft store whose lock the composer of the new graph didn't share
    @Test
    fun `a session graph made anew over the same client has the same feed and draft store, and shows what is held at once`() = runTest {
        val stores = FeedStores()
        val draftStores = FeedDraftStores()
        val client = FakeMatrixClient(sessionCoroutineScope = backgroundScope)
        delivery.dispatcher = StandardTestDispatcher(testScheduler)
        fun ofAGraph(): DefaultFeedStore {
            val drafts = FeedBindingContainer.providesFeedDraftStore(draftStores, client) { Json { ignoreUnknownKeys = true } }
            return FeedBindingContainer.providesDefaultFeedStore(
                stores = stores,
                matrixClient = client,
                sessionCoroutineScope = backgroundScope,
                dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
                service = FakeFeedService(),
                drafts = drafts,
                coreFactory = cores,
            )
        }
        val first = ofAGraph()
        first.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)

        val again = ofAGraph()
        assertThat(again).isSameInstanceAs(first)
        assertThat(again.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p1")
        assertThat(FeedBindingContainer.providesFeedDraftStore(draftStores, client) { Json })
            .isSameInstanceAs(FeedBindingContainer.providesFeedDraftStore(draftStores, client) { Json })
    }

    @Test
    fun `a page shows its posts in order, and what may not be in it is left out`() = runTest {
        val store = createStore(FakeFeedService())
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p3"), aFeedPost("p2", isHidden = true), aFeedPost("p1")), nextCursor = "c")
        val list = store.list(FeedListId.Latest).first()!!
        assertThat(list.posts.map { it.id }).containsExactly("p3", "p1").inOrder()
        assertThat(list.nextCursor).isEqualTo("c")
        assertThat(list.isStale).isFalse()
        assertThat(store.appendPage(FeedListId.Latest, listOf(aFeedPost("p1"), aFeedPost("p0")), nextCursor = null)).isEqualTo(1)
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p3", "p1", "p0").inOrder()
    }

    @Test
    fun `what the stream changes of a post in a list shows with no call of the store's`() = runTest {
        val store = createStore(FakeFeedService())
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p2"), aFeedPost("p1")), nextCursor = null)
        val latest = store.list(FeedListId.Latest).stateIn(backgroundScope)
        runCurrent()
        assertThat(latest.value!!.posts.first { it.id == "p1" }.counts.likes).isEqualTo(0)

        // Someone liked it and the stream said so: only the post's values changed, not the list.
        cores.latest.upsert(listOf(aFeedPost("p1", likes = 5).values))
        runCurrent()

        assertThat(latest.value!!.posts.first { it.id == "p1" }.counts.likes).isEqualTo(5)
    }

    @Test
    fun `what the stream changes of a list shows with no call of the store's`() = runTest {
        val store = createStore(FakeFeedService())
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p2"), aFeedPost("p1")), nextCursor = null)
        val latest = store.list(FeedListId.Latest).stateIn(backgroundScope)
        runCurrent()

        // The stream took p2 out of Latest: only the list changed, no post's values.
        cores.latest.setList(FeedListId.Latest, FeedListValues(listOf("p1"), nextCursor = null))
        runCurrent()

        assertThat(latest.value!!.posts.map { it.id }).containsExactly("p1")
    }

    @Test
    fun `the line is the core's, and follows it`() = runTest {
        val store = createStore(FakeFeedService())
        store.setPage(FeedListId.Latest, emptyList(), nextCursor = null)
        cores.latest.status = SyncLine.NoConnection
        runCurrent()
        assertThat(store.syncLine.value).isEqualTo(SyncLine.NoConnection)
    }

    @Test
    fun `a list nobody collects is followed no more, and is fresh when collected again`() = runTest {
        val store = createStore(FakeFeedService())
        store.setPage(FeedListId.Author("@bob:spiral.md"), listOf(aFeedPost("p1")), nextCursor = null)
        val shown = backgroundScope.launch { store.list(FeedListId.Author("@bob:spiral.md")).collect {} }
        runCurrent()
        assertThat(cores.latest.watched).contains(FeedCoreView.List(FeedListId.Author("@bob:spiral.md")))
        assertThat(cores.latest.watched).contains(FeedCoreView.Post("p1"))

        shown.cancel()
        runCurrent()
        assertThat(cores.latest.watched).containsNoneOf(FeedCoreView.List(FeedListId.Author("@bob:spiral.md")), FeedCoreView.Post("p1"))

        // Changed while nobody looked.
        cores.latest.upsert(listOf(aFeedPost("p1", likes = 3).values))
        val again = store.list(FeedListId.Author("@bob:spiral.md")).stateIn(backgroundScope)
        runCurrent()
        assertThat(again.value!!.posts.single().counts.likes).isEqualTo(3)
    }

    @Test
    fun `a post is sent once per tap, however often it is asked for while on its way`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPost>>()
        val sent = mutableListOf<Pair<String, String>>()
        val store = createStore(FakeFeedService(createPostResult = { text, key ->
            sent += text to key
            answer.await()
        }))
        val first = async { store.publish("Hello", "k1") }
        val second = async { store.publish("Hello", "k1") }
        runCurrent()
        assertThat(store.pendingPosts.value.single().delivery).isEqualTo(FeedDelivery.Sending)
        answer.complete(FeedResult.Success(aFeedPost("p9", text = "Hello", isAuthor = true)))
        assertThat(first.await()).isEqualTo(second.await())
        assertThat(sent).containsExactly("Hello" to "k1")
    }

    @Test
    fun `a made post's key is known with it, before the lists show it`() = runTest {
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Success(aFeedPost("p9", text = "Hello", isAuthor = true)) }))
        val latest = store.list(FeedListId.Latest)
        val seen = mutableListOf<Pair<Boolean, Boolean>>()
        // Each time the list shows the post, its key must already be there
        val watch = backgroundScope.launch {
            latest.collect { list -> seen += (list?.posts?.any { it.id == "p9" } == true) to (store.sentPostKeys.value["p9"] == "k1") }
        }
        assertThat(store.sentPostKeys.value).isEmpty()
        store.publish("Hello", "k1")
        runCurrent()
        assertThat(store.sentPostKeys.value).containsExactly("p9", "k1")
        assertThat(seen.filter { it.first }.all { it.second }).isTrue()
        watch.cancel()
    }

    @Test
    fun `a refused post stays with the server's error until the person retries or discards it`() = runTest {
        var answers = ArrayDeque(listOf<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.Duplicate), FeedResult.Success(aFeedPost("p9"))))
        val sent = mutableListOf<Pair<String, String>>()
        drafts.draft = FeedDraft("Hello", "k1")
        val store = createStore(FakeFeedService(createPostResult = { text, key ->
            sent += text to key
            answers.removeFirst()
        }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)

        assertThat(store.publish("Hello", "k1")).isEqualTo(FeedResult.Failure(FeedError.Duplicate))
        runCurrent()
        val pending = store.pendingPosts.value.single()
        assertThat(pending.delivery).isInstanceOf(FeedDelivery.Failed::class.java)
        assertThat(pending.error).isEqualTo(FeedError.Duplicate)
        assertThat(pending.text).isEqualTo("Hello")
        // Nothing retries by itself.
        assertThat(sent).hasSize(1)

        assertThat(store.retryPost("k1")).isEqualTo(FeedResult.Success(aFeedPost("p9")))
        runCurrent()
        assertThat(sent).containsExactly("Hello" to "k1", "Hello" to "k1").inOrder()
        assertThat(store.pendingPosts.value).isEmpty()
        assertThat(store.list(FeedListId.Latest).first()!!.posts.map { it.id }).containsExactly("p9", "p1").inOrder()
        assertThat(drafts.draft).isNull()
        assertThat(store.retryPost("k1")).isNull()

        answers = ArrayDeque(listOf(FeedResult.Failure(FeedError.Transport)))
        store.publish("Again", "k2")
        store.discardPost("k2")
        runCurrent()
        assertThat(store.pendingPosts.value).isEmpty()
    }

    @Test
    fun `a retry the core turns down sends nothing and keeps the refusal`() = runTest {
        val sent = mutableListOf<String>()
        val store = createStore(FakeFeedService(createPostResult = { _, key ->
            sent += key
            FeedResult.Failure(FeedError.Duplicate)
        }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        store.publish("Hello", "k1")
        runCurrent()
        cores.latest.scriptedAnswer = { call, key -> false.takeIf { call == "retryPost" && key == "k1" } }

        assertThat(store.retryPost("k1")).isNull()
        runCurrent()
        assertThat(sent).containsExactly("k1")
        assertThat(store.pendingPosts.value.single().error).isEqualTo(FeedError.Duplicate)
        assertThat(cores.latest.calls).contains(FakeFeedCore.Call("retryPost", "k1"))
    }

    @Test
    fun `effects handed over from the core's own thread are performed`() = runTest {
        val ownThread = FakeFeedCoreFactory()
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Success(aFeedPost("p9")) }), coreFactory = ownThread)
        val sent = async { store.publish("Hello", "k1") }
        // The send is asked for off the step, on the core's thread; the store performs it on its own dispatcher
        repeat(3) {
            ownThread.delivery.awaitDelivered()
            runCurrent()
        }
        assertThat(sent.await()).isInstanceOf(FeedResult.Success::class.java)
    }

    @Test
    fun `a reused key moves the post and its draft to a new key`() = runTest {
        drafts.draft = FeedDraft("Edited", "k1")
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Failure(FeedError.IdempotencyKeyReused) }))
        assertThat(store.publish("Edited", "k1")).isEqualTo(FeedResult.Failure(FeedError.IdempotencyKeyReused))
        runCurrent()
        val pending = store.pendingPosts.value.single()
        assertThat(pending.key).isNotEqualTo("k1")
        assertThat(pending.text).isEqualTo("Edited")
        assertThat(pending.error).isEqualTo(FeedError.IdempotencyKeyReused)
        assertThat(drafts.draft).isEqualTo(FeedDraft("Edited", pending.key))
    }

    @Test
    fun `leaving the composer doesn't stop the send`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPost>>()
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> answer.await() }))
        store.setPage(FeedListId.OwnPosts, emptyList(), nextCursor = null)
        val composer = async { store.publish("Hello", "k1") }
        runCurrent()
        composer.cancel()
        answer.complete(FeedResult.Success(aFeedPost("p9", isAuthor = true)))
        runCurrent()
        assertThat(store.list(FeedListId.OwnPosts).first()!!.posts.map { it.id }).containsExactly("p9")
    }

    @Test
    fun `a failed re-read keeps what is shown and marks it stale`() = runTest {
        val store =
            createStore(
                FakeFeedService(
                    activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
                    noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) }
                )
            )
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        var rereads = 0
        val shown = store.show(FeedListId.Latest) {
            rereads++
            FeedReread.Failed
        }
        cores.latest.markEverythingStale()
        runCurrent()
        assertThat(rereads).isEqualTo(1)
        val list = store.list(FeedListId.Latest).first()!!
        assertThat(list.posts.map { it.id }).containsExactly("p1")
        assertThat(list.isStale).isTrue()
        // A failed badge read leaves the bell unknown, not zero.
        assertThat(store.badge.first()).isNull()
        shown.close()
    }

    @Test
    fun `a page of Activity read before a block and written after it reads the bell again`() = runTest {
        var bellReads = 0
        val store = createStore(
            FakeFeedService(
                activityResult = { _, limit, _ ->
                    bellReads++
                    FeedResult.Success(FeedActivityPage(persistentListOf(), null, unread = limit, newestAt = null))
                },
                noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
            )
        )
        // The person opens Activity, whose screen reads its first page itself, and leaves before the page answers
        store.show(FeedListId.Activity) { FeedReread.Read }.close()
        runCurrent()
        cores.latest.blocksChanged()
        runCurrent()
        val afterBlock = bellReads
        // A block moves the server's unread count: the bell is read for it
        assertThat(afterBlock).isAtLeast(1)
        store.setList(FeedListId.Activity, listOf("a1"), nextCursor = null)
        runCurrent()
        // The page may predate the block, and set its badge from before it: read once more
        assertThat(bellReads).isEqualTo(afterBlock + 1)
        assertThat(store.list(FeedListId.Activity).first()!!.isStale).isTrue()
    }

    @Test
    fun `a shown post is read again, and is gone only when the feed says so`() = runTest {
        val answers = ArrayDeque(listOf<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.Server(502)), FeedResult.Failure(FeedError.NotFound)))
        val store = createStore(
            FakeFeedService(
                postResult = { _, _ -> answers.removeFirst() },
                activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
                noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
            )
        )
        store.upsertPosts(listOf(aFeedPost("p1")))
        val shown = store.showPost("p1")
        cores.latest.markEverythingStale()
        runCurrent()
        assertThat(store.post("p1").first()).isInstanceOf(FeedPostEntry.Held::class.java)
        cores.latest.markEverythingStale()
        runCurrent()
        assertThat(store.post("p1").first()).isEqualTo(FeedPostEntry.Gone)
        shown.close()
    }

    @Test
    fun `a post the filter held reads the notices' count`() = runTest {
        val store = createStore(
            FakeFeedService(
                createPostResult = { _, _ -> FeedResult.Success(aFeedPost("p9", state = FeedPostState.Held, isAuthor = true)) },
                noticesResult = { _, limit, _ -> FeedResult.Success(FeedNoticePage(persistentListOf(), null, unread = limit + 2)) },
            )
        )
        store.publish("Hello", "k1")
        runCurrent()
        assertThat(store.noticesUnread.value).isEqualTo(3)
        assertThat(store.badge.first()).isEqualTo(3)
    }

    @Test
    fun `a comment is sent once and counts on its post`() = runTest {
        val answer = CompletableDeferred<FeedResult<io.element.android.libraries.feed.api.model.FeedComment>>()
        var sent = 0
        val store = createStore(FakeFeedService(createCommentResult = { _, _, _, _ ->
            sent++
            answer.await()
        }))
        store.upsertPosts(listOf(aFeedPost("p1", comments = 1)))
        store.setComments("p1", listOf(aFeedComment("c1", postId = "p1")), nextCursor = null)
        val first = async { store.sendComment("p1", "Me too", replyTo = null, key = "k") }
        val second = async { store.sendComment("p1", "Me too", replyTo = null, key = "k") }
        runCurrent()
        assertThat(store.pendingComments("p1").first().single().text).isEqualTo("Me too")
        answer.complete(FeedResult.Success(aFeedComment("c2", postId = "p1", text = "Me too")))
        assertThat(first.await()).isEqualTo(second.await())
        assertThat(sent).isEqualTo(1)
        assertThat(store.comments("p1").first()!!.comments.map { it.id }).containsExactly("c1", "c2").inOrder()
        assertThat((store.post("p1").first() as FeedPostEntry.Held).post.counts.comments).isEqualTo(2)
        assertThat(store.pendingComments("p1").first()).isEmpty()
    }

    @Test
    fun `the end of the session answers what waits, and keeps nothing`() = runTest {
        val sessionScope = backgroundScope + Job(backgroundScope.coroutineContext[Job])
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> CompletableDeferred<FeedResult<FeedPost>>().await() }), sessionScope)
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        val send = async { store.publish("Hello", "k1") }
        runCurrent()
        store.onSessionEnded()
        assertThat(send.await()).isEqualTo(FeedResult.Failure(FeedError.Transport))
        assertThat(store.list(FeedListId.Latest).first()).isNull()
        assertThat(store.pendingPosts.value).isEmpty()
    }

    @Test
    fun `a list whose screen's scope is gone is read by another screen, and again later`() = runTest {
        val store =
            createStore(
                FakeFeedService(
                    activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
                    noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) }
                )
            )
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        val gone = FeedPager<Int>(
            scope = CoroutineScope(Job().apply { cancel() } + StandardTestDispatcher(testScheduler)),
            load = { _, _ -> error("not read") },
            onFirst = { _, _ -> error("not set") },
            onMore = { error("not added") },
            hasKeptPage = { false },
        )
        var goneReads = 0
        cores.latest.markEverythingStale()
        store.show(FeedListId.Latest) {
            goneReads++
            gone.reread()
        }
        runCurrent()
        cores.latest.markEverythingStale()
        runCurrent()
        // Nothing waits for good: each stale mark is a read.
        assertThat(goneReads).isEqualTo(2)
        assertThat(store.list(FeedListId.Latest).first()!!.isStale).isTrue()

        var liveReads = 0
        store.show(FeedListId.Latest) {
            liveReads++
            FeedReread.Read
        }
        runCurrent()
        assertThat(liveReads).isEqualTo(1)
        assertThat(store.list(FeedListId.Latest).first()!!.isStale).isFalse()
    }

    @Test
    fun `a failed re-read of a list two screens show is read once, and a gone screen passes it on`() = runTest {
        val store =
            createStore(
                FakeFeedService(
                    activityResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) },
                    noticesResult = { _, _, _ -> FeedResult.Failure(FeedError.Transport) }
                )
            )
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        val reads = mutableListOf<String>()
        store.show(FeedListId.Latest) {
            reads += "older"
            FeedReread.Failed
        }
        store.show(FeedListId.Latest) {
            reads += "newer"
            FeedReread.Failed
        }
        cores.latest.markEverythingStale()
        runCurrent()
        assertThat(reads).containsExactly("newer")

        reads.clear()
        store.show(FeedListId.Latest) {
            reads += "gone"
            FeedReread.Gone
        }
        // Still stale from the failed read: the new screen's showing reads it.
        runCurrent()
        assertThat(reads).containsExactly("gone", "newer").inOrder()
    }

    @Test
    fun `a retry right after a refusal is sent`() = runTest {
        val answers = ArrayDeque(listOf<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.Transport), FeedResult.Success(aFeedPost("p9"))))
        var sent = 0
        lateinit var store: DefaultFeedStore
        var retry: Deferred<FeedResult<FeedPost>?>? = null
        val core = { effects: (List<FeedEffect>) -> Unit ->
            val inner = FakeFeedCore(effects, cores.delivery)
            object : FeedCore by inner {
                override fun finishCreatePost(ticket: FeedTicket, answer: FeedCreatePostAnswer) {
                    inner.finishCreatePost(ticket, answer)
                    // The person taps Retry the moment the failure shows.
                    if (answer is FeedCreatePostAnswer.Failed) retry = async(Dispatchers.Unconfined) { store.retryPost("k1") }
                }
            }
        }
        store = createStore(FakeFeedService(createPostResult = { _, _ ->
            sent++
            answers.removeFirst()
        }), coreFactory = { core(it) })
        assertThat(store.publish("Hello", "k1")).isEqualTo(FeedResult.Failure(FeedError.Transport))
        assertThat(retry!!.await()).isEqualTo(FeedResult.Success(aFeedPost("p9")))
        assertThat(sent).isEqualTo(2)
    }

    @Test
    fun `a retry after a reused key sends the text under the new key`() = runTest {
        val answers = ArrayDeque(listOf<FeedResult<FeedPost>>(FeedResult.Failure(FeedError.IdempotencyKeyReused), FeedResult.Success(aFeedPost("p9"))))
        val sent = mutableListOf<Pair<String, String>>()
        val store = createStore(FakeFeedService(createPostResult = { text, key ->
            sent += text to key
            answers.removeFirst()
        }))
        store.publish("Edited", "k1")
        runCurrent()
        val newKey = store.pendingPosts.value.single().key
        assertThat(store.retryPost(newKey)).isEqualTo(FeedResult.Success(aFeedPost("p9")))
        assertThat(sent).containsExactly("Edited" to "k1", "Edited" to newKey).inOrder()
    }

    @Test
    fun `the draft under its new key outlives the process`() = runTest {
        val files = DefaultFeedDraftStore({ directory.root }, Json { ignoreUnknownKeys = true })
        files.write(FeedDraft("Edited", "k1"))
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Failure(FeedError.IdempotencyKeyReused) }), drafts = files)
        store.publish("Edited", "k1")
        runCurrent()
        val newKey = store.pendingPosts.value.single().key
        // Another process, over the same file.
        assertThat(DefaultFeedDraftStore({ directory.root }, Json { ignoreUnknownKeys = true }).read()).isEqualTo(FeedDraft("Edited", newKey))
    }

    @Test
    fun `an edit of a sent and refused post moves it to a new key, which the lists' re-read and its Retry follow`() = runTest {
        val sent = mutableListOf<Pair<String, String>>()
        drafts.draft = FeedDraft("Hello", "k1")
        val store = createStore(FakeFeedService(createPostResult = { text, key ->
            sent += text to key
            FeedResult.Failure(FeedError.Transport)
        }))
        store.setPage(FeedListId.Latest, listOf(aFeedPost("p1")), nextCursor = null)
        store.setPage(FeedListId.OwnPosts, emptyList(), nextCursor = null)
        store.publish("Hello", "k1")
        runCurrent()
        assertThat(store.list(FeedListId.Latest).first()!!.isStale).isFalse()
        assertThat(store.list(FeedListId.OwnPosts).first()!!.isStale).isFalse()

        val revised = store.revisePendingPost("k1", "Hello, edited")
        runCurrent()
        assertThat(revised).isNotEqualTo("k1")
        // One row, under the new key, with the edited text and its refusal
        assertThat(store.pendingPosts.value.map { Triple(it.key, it.text, it.error) })
            .containsExactly(Triple(revised, "Hello, edited", FeedError.Transport))
        // The first send may have made the post: Latest and the own posts are read again
        assertThat(store.list(FeedListId.Latest).first()!!.isStale).isTrue()
        assertThat(store.list(FeedListId.OwnPosts).first()!!.isStale).isTrue()
        assertThat(drafts.draft).isEqualTo(FeedDraft("Hello", revised))
        // The same text again moves nothing
        assertThat(store.revisePendingPost(revised, "Hello, edited")).isEqualTo(revised)

        store.retryPost(revised)
        assertThat(sent).containsExactly("Hello" to "k1", "Hello, edited" to revised).inOrder()
    }

    @Test
    fun `an edit of a refused post never sent keeps its key`() = runTest {
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Failure(FeedError.IdempotencyKeyReused) }))
        store.publish("Hello", "k1")
        runCurrent()
        // The reused key's row is under a key nothing was sent with
        val unsent = store.pendingPosts.value.single().key
        assertThat(store.revisePendingPost(unsent, "Hello again")).isEqualTo(unsent)
        assertThat(store.pendingPosts.value.single().text).isEqualTo("Hello again")
    }

    @Test
    fun `publishing an edited refused post sends it under the revised key, never the old one`() = runTest {
        val sent = mutableListOf<Pair<String, String>>()
        val store = createStore(FakeFeedService(createPostResult = { text, key ->
            sent += text to key
            FeedResult.Failure(FeedError.Transport)
        }))
        store.publish("Hello", "k1")
        runCurrent()
        store.publish("Hello, edited", "k1")
        runCurrent()
        assertThat(sent).hasSize(2)
        assertThat(sent.last().first).isEqualTo("Hello, edited")
        assertThat(sent.last().second).isNotEqualTo("k1")
        assertThat(store.pendingPosts.value).hasSize(1)
    }

    @Test
    fun `a given-up edit puts the row back under its key with its text and refusal`() = runTest {
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> FeedResult.Failure(FeedError.Duplicate) }))
        store.publish("Hello", "k1")
        runCurrent()
        val revised = store.revisePendingPost("k1", "Hello, edited")

        assertThat(store.restorePendingPost("k1", "Hello", from = revised)).isTrue()
        assertThat(store.pendingPosts.value.map { Triple(it.key, it.text, it.error) }).containsExactly(Triple("k1", "Hello", FeedError.Duplicate))
        // Nothing to put back
        assertThat(store.restorePendingPost("k1", "Hello", from = "gone")).isFalse()
    }

    @Test
    fun `a row on its way is neither revised nor restored`() = runTest {
        val store = createStore(FakeFeedService(createPostResult = { _, _ -> CompletableDeferred<FeedResult<FeedPost>>().await() }))
        backgroundScope.launch { store.publish("Hello", "k1") }
        runCurrent()
        assertThat(store.revisePendingPost("k1", "Edited")).isEqualTo("k1")
        assertThat(store.restorePendingPost("k0", "Old", from = "k1")).isFalse()
        assertThat(store.pendingPosts.value.single().text).isEqualTo("Hello")
    }

    private fun TestScope.createStore(
        service: FakeFeedService,
        sessionScope: CoroutineScope = backgroundScope,
        drafts: FeedDraftStore = this@DefaultFeedStoreTest.drafts,
        coreFactory: FeedCoreFactory = cores,
    ) = DefaultFeedStore(
        // The delivery's dispatcher is the test's, set before the store's first step
        sessionCoroutineScope = sessionScope.also { delivery.dispatcher = StandardTestDispatcher(testScheduler) },
        dispatchers = testCoroutineDispatchers(useUnconfinedTestDispatcher = false),
        service = service,
        drafts = drafts,
        coreFactory = coreFactory,
    )
}
