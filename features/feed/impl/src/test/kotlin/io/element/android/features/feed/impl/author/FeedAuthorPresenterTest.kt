/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.author

import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import io.element.android.features.feed.api.FeedAuthorRef
import io.element.android.features.feed.impl.aRealFeedEngagement
import io.element.android.features.feed.impl.aRealFeedStore
import io.element.android.features.feed.impl.components.FeedPages
import io.element.android.features.feed.impl.latest.Settling
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.test.FakeStartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.feed.api.FeedError
import io.element.android.libraries.feed.api.FeedResult
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.core.FeedListId
import io.element.android.libraries.feed.api.core.FeedPostState
import io.element.android.libraries.feed.api.model.FeedPage
import io.element.android.libraries.feed.api.reconcile.FeedFirstPage
import io.element.android.libraries.feed.api.reconcile.FeedMoreRow
import io.element.android.libraries.feed.test.A_FEED_USER_ID
import io.element.android.libraries.feed.test.FakeFeedService
import io.element.android.libraries.feed.test.aFeedPage
import io.element.android.libraries.feed.test.aFeedPost
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.tests.testutils.FakeLifecycleOwner
import io.element.android.tests.testutils.testWithLifecycleOwner
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class FeedAuthorPresenterTest {
    private val snackbars = SnackbarDispatcher()
    private val opened = mutableListOf<RoomId>()
    private var closed = 0

    @Test
    fun `the person's own posts list every state, with no actions`() = runTest {
        val own = listOf(
            aFeedPost(id = "held", isAuthor = true, state = FeedPostState.Held),
            aFeedPost(id = "removed", isAuthor = true, state = FeedPostState.Removed),
            aFeedPost(id = "visible", isAuthor = true),
        )
        val service = FakeFeedService(ownPostsResult = { _, _ -> FeedResult.Success(aFeedPage(*own.toTypedArray())) })
        test(service, userId = null) {
            val state = settled()
            assertThat(state.posts.map { it.id }).containsExactly("held", "removed", "visible").inOrder()
            assertThat(state.isOwn).isTrue()
            assertThat(state.canMessage).isFalse()
            assertThat(state.canBlock).isFalse()
        }
    }

    @Test
    fun `an author's page opened on the person themselves is their own page, with no actions`() = runTest {
        var ownReads = 0
        val service = FakeFeedService(ownPostsResult = { _, _ ->
            ownReads++
            FeedResult.Success(aFeedPage(aFeedPost(isAuthor = true)))
        })
        val client = FakeMatrixClient()
        test(service, userId = client.sessionId.value, matrixClient = client) {
            val state = settled()
            assertThat(state.isOwn).isTrue()
            assertThat(state.canMessage).isFalse()
            assertThat(state.canBlock).isFalse()
            assertThat(ownReads).isEqualTo(1)
        }
    }

    @Test
    fun `the header is what the card showed, before any post is read`() = runTest {
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> kotlinx.coroutines.awaitCancellation() })
        val ref = FeedAuthorRef(name = "Ann", avatarUrl = null, bio = "Gardener", isOfficial = false, isNameWithheld = false)
        test(service, author = ref) {
            val state = settled()
            assertThat(state.header?.name).isEqualTo("Ann")
            assertThat(state.header?.bio).isEqualTo("Gardener")
            assertThat(state.content).isEqualTo(FeedAuthorContent.Loading)
        }
    }

    @Test
    fun `a failed first page is its error with Retry, never no posts, and the feed's 404 is not available`() = runTest {
        var result: FeedResult<FeedPage> = FeedResult.Failure(FeedError.Transport)
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> result })
        test(service) {
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedAuthorContent.Failed)
            result = FeedResult.Success(aFeedPage())
            failed.eventSink(FeedAuthorEvent.Retry)
            assertThat(settled().content).isEqualTo(FeedAuthorContent.Posts(isEmpty = true))
        }
        test(FakeFeedService(authorPostsResult = { _, _, _ -> FeedResult.Failure(FeedError.NotFound) })) {
            assertThat(settled().content).isEqualTo(FeedAuthorContent.NotAvailable)
        }
    }

    @Test
    fun `ten pages that show nothing in a row pause the list, and a tap reads on`() = runTest {
        val cursors = mutableListOf<String?>()
        val service = FakeFeedService(authorPostsResult = { _, cursor, _ ->
            cursors += cursor
            FeedResult.Success(aFeedPage(nextCursor = "c${cursors.size}"))
        })
        test(service) {
            val paused = settled()
            assertThat(paused.more).isEqualTo(FeedMoreRow.Paused)
            assertThat(cursors).hasSize(10)
            paused.eventSink(FeedAuthorEvent.LoadMore(asked = true))
            settled()
            assertThat(cursors).hasSize(20)
        }
    }

    @Test
    fun `Message opens the chat there is, or the invite waiting from them, or asks before making one`() = runTest {
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> FeedResult.Success(aFeedPage(aFeedPost())) })
        // A chat there is
        test(service, startDMAction = FakeStartDMAction { _, _, state -> state.value = AsyncAction.Success(RoomId("!dm:spiral.md")) }) {
            settled().eventSink(FeedAuthorEvent.Message)
            settled()
            assertThat(opened).containsExactly(RoomId("!dm:spiral.md"))
        }
        // An invite from them, which the SDK's look-up doesn't see
        opened.clear()
        val roomList = FakeDynamicRoomList()
        roomList.summaries.value = listOf(
            aRoomSummary(
                roomId = RoomId("!invite:spiral.md"),
                isDirect = true,
                currentUserMembership = CurrentUserMembership.INVITED,
                inviter = aRoomMember(userId = UserId(A_FEED_USER_ID)),
            )
        )
        val client = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = roomList))
        val notYet = FakeStartDMAction { user, _, state -> state.value = ConfirmingStartDmWithMatrixUser(user, isUserIdentityUnknown = false) }
        test(service, matrixClient = client, startDMAction = notYet) {
            settled().eventSink(FeedAuthorEvent.Message)
            settled()
            assertThat(opened).containsExactly(RoomId("!invite:spiral.md"))
        }
        // None: asked first, then made
        opened.clear()
        val creates = mutableListOf<Boolean>()
        val none = FakeStartDMAction { user, create, state ->
            creates += create
            state.value = if (create) AsyncAction.Success(RoomId("!new:spiral.md")) else ConfirmingStartDmWithMatrixUser(user, isUserIdentityUnknown = false)
        }
        test(service, startDMAction = none) {
            settled().eventSink(FeedAuthorEvent.Message)
            val asked = settled()
            assertThat(asked.dialog).isEqualTo(FeedAuthorDialog.ConfirmStartChat)
            assertThat(opened).isEmpty()
            asked.eventSink(FeedAuthorEvent.ConfirmStartChat)
            settled()
            assertThat(creates).containsExactly(false, true).inOrder()
            assertThat(opened).containsExactly(RoomId("!new:spiral.md"))
        }
    }

    @Test
    fun `no Message for a withheld name or Spiral's account, and no Block for Spiral's`() = runTest {
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> kotlinx.coroutines.awaitCancellation() })
        test(service, author = FeedAuthorRef(null, null, null, isOfficial = false, isNameWithheld = true)) {
            val state = settled()
            assertThat(state.canMessage).isFalse()
            assertThat(state.canBlock).isTrue()
        }
        test(service, author = FeedAuthorRef("Spiral", null, null, isOfficial = true, isNameWithheld = false)) {
            val state = settled()
            assertThat(state.canMessage).isFalse()
            assertThat(state.canBlock).isFalse()
        }
    }

    @Test
    fun `Block puts them on the ignore list and closes the page, and a failure says so and stays`() = runTest {
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> FeedResult.Success(aFeedPage(aFeedPost())) })
        val ignored = mutableListOf<UserId>()
        test(service, matrixClient = FakeMatrixClient(ignoreUserResult = {
            ignored += it
            Result.success(Unit)
        })) {
            settled().eventSink(FeedAuthorEvent.Block)
            settled().eventSink(FeedAuthorEvent.ConfirmBlock)
            settled()
            assertThat(ignored).containsExactly(UserId(A_FEED_USER_ID))
            assertThat(closed).isEqualTo(1)
        }
        closed = 0
        test(service, matrixClient = FakeMatrixClient(ignoreUserResult = { Result.failure(IllegalStateException()) })) {
            settled().eventSink(FeedAuthorEvent.ConfirmBlock)
            assertThat(settled().dialog).isEqualTo(FeedAuthorDialog.BlockFailed)
            assertThat(closed).isEqualTo(0)
        }
    }

    // Rule 2: the bottom row follows the pager

    @Test
    fun `a first page shown before the store's list is here is the placeholders, never no posts`() {
        assertThat(contentOf(FeedFirstPage.Shown, hasList = false, isEmpty = true)).isEqualTo(FeedAuthorContent.Loading)
        assertThat(contentOf(FeedFirstPage.Shown, hasList = true, isEmpty = true)).isEqualTo(FeedAuthorContent.Posts(isEmpty = true))
    }

    @Test
    fun `posts the store holds show while the first page is read, with no bottom row, and a failed first page is Retry`() = runTest {
        val answer = CompletableDeferred<FeedResult<FeedPage>>()
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> answer.await() })
        val store = aRealFeedStore(backgroundScope, service)
        store.setPage(FeedListId.Author(A_FEED_USER_ID), listOf(aFeedPost()), nextCursor = "next")
        test(service, store = store) {
            val reading = settled()
            assertThat(reading.content).isEqualTo(FeedAuthorContent.Posts(isEmpty = false))
            assertThat(reading.more).isEqualTo(FeedMoreRow.Exhausted)
            answer.complete(FeedResult.Failure(FeedError.Transport))
            val failed = settled()
            assertThat(failed.content).isEqualTo(FeedAuthorContent.Failed)
            assertThat(failed.more).isEqualTo(FeedMoreRow.Exhausted)
        }
    }

    // Rule 4: a handler re-checks what it offers

    @Test
    fun `nobody is blocked before the page knows who they are, and Spiral's account never`() = runTest {
        val ignored = mutableListOf<UserId>()
        val client = FakeMatrixClient(ignoreUserResult = {
            ignored += it
            Result.success(Unit)
        })
        val never = FakeFeedService(authorPostsResult = { _, _, _ -> kotlinx.coroutines.awaitCancellation() })
        test(never, matrixClient = client) {
            val unknown = settled()
            assertThat(unknown.header).isNull()
            assertThat(unknown.canBlock).isFalse()
            unknown.eventSink(FeedAuthorEvent.Block)
            unknown.eventSink(FeedAuthorEvent.ConfirmBlock)
            assertThat(settled().dialog).isNull()
        }
        test(never, author = FeedAuthorRef("Spiral", null, null, isOfficial = true, isNameWithheld = false), matrixClient = client) {
            settled().eventSink(FeedAuthorEvent.ConfirmBlock)
            settled()
        }
        assertThat(ignored).isEmpty()
    }

    @Test
    fun `no Message for an author the person blocks, also when it is asked for`() = runTest {
        var asked = 0
        val client = FakeMatrixClient(ignoredUsersFlow = MutableStateFlow(persistentListOf(UserId(A_FEED_USER_ID))))
        val service = FakeFeedService(authorPostsResult = { _, _, _ -> FeedResult.Success(aFeedPage(aFeedPost())) })
        val ref = FeedAuthorRef("Ann", null, null, isOfficial = false, isNameWithheld = false)
        test(service, author = ref, matrixClient = client, startDMAction = FakeStartDMAction { _, _, _ -> asked++ }) {
            val state = settled()
            assertThat(state.isBlocked).isTrue()
            assertThat(state.canMessage).isFalse()
            state.eventSink(FeedAuthorEvent.Message)
            state.eventSink(FeedAuthorEvent.ConfirmStartChat)
            settled()
            assertThat(asked).isEqualTo(0)
        }
    }

    private suspend fun TestScope.test(
        service: FeedService,
        userId: String? = A_FEED_USER_ID,
        author: FeedAuthorRef? = null,
        matrixClient: FakeMatrixClient = FakeMatrixClient(),
        startDMAction: FakeStartDMAction = FakeStartDMAction(),
        store: io.element.android.libraries.feed.impl.store.DefaultFeedStore = aRealFeedStore(backgroundScope, service),
        block: suspend Settling<FeedAuthorState>.() -> Unit,
    ) {
        val model = FeedAuthorModel(userId, matrixClient.sessionId.value, backgroundScope, service, store)
        FeedAuthorPresenter(
            model = model,
            author = author,
            store = store,
            engagement = aRealFeedEngagement(store, service, backgroundScope),
            matrixClient = matrixClient,
            startDMAction = startDMAction,
            snackbarDispatcher = snackbars,
            pages = FeedPages.BUILT,
            onOpenRoom = { opened += it },
            onClose = { closed++ },
        ).testWithLifecycleOwner(FakeLifecycleOwner(Lifecycle.State.RESUMED)) { Settling(this, this@test).block() }
    }
}
