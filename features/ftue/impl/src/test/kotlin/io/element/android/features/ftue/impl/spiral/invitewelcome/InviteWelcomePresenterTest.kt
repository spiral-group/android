/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral.invitewelcome

import com.google.common.truth.Truth.assertThat
import io.element.android.features.ftue.api.invitewelcome.Inviter
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

/** A12-4 commit 2: Message opens a pending invite from the inviter, else their chat, else a new one; a failure keeps the cover. */
class InviteWelcomePresenterTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    private val emma = UserId("@emma:spiral.md")
    private val pending = RoomId("!pending:spiral.md")
    private val existing = RoomId("!existing:spiral.md")
    private val created = RoomId("!created:spiral.md")

    @Test
    fun `the name is the display name, else the localpart`() = runTest {
        InviteWelcomePresenter(Inviter(emma, null, null), FakeMatrixClient()).test {
            assertThat(awaitItem().inviterName).isEqualTo("emma")
        }
    }

    @Test
    fun `a pending invite from the inviter is opened, nothing is made`() = runTest {
        val client = client(rooms = listOf(anInvite(from = emma)), findDm = Result.failure(IllegalStateException("not asked")))
        assertThat(message(client)).isEqualTo(AsyncAction.Success(pending))
    }

    @Test
    fun `their chat is opened when there is one, else one is made`() = runTest {
        assertThat(message(client(findDm = Result.success(existing)))).isEqualTo(AsyncAction.Success(existing))
        assertThat(message(client(createDm = Result.success(created)))).isEqualTo(AsyncAction.Success(created))
    }

    @Test
    fun `a failure is said and keeps the cover, and can be dismissed`() = runTest {
        val client = client(createDm = Result.failure(IllegalStateException("offline")))
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isInstanceOf(AsyncAction.Failure::class.java)
            state.eventSink(InviteWelcomeEvent.DismissError)
            assertThat(awaitItem().opening).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    // Review finding 4
    @Test
    fun `Message while the inviter's invite hasn't synced yet waits for it, and makes no second chat`() = runTest {
        val list = FakeDynamicRoomList(summaries = MutableStateFlow(emptyList()), loadingState = MutableStateFlow(RoomList.LoadingState.NotLoaded))
        // A chat made now would be a second one
        val client = client(list = list, createDm = Result.failure(IllegalStateException("a second chat")))
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            assertThat(awaitItem().opening.isLoading()).isTrue()
            // The sync brings the invite
            list.summaries.value = listOf(anInvite(from = emma))
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isEqualTo(AsyncAction.Success(pending))
        }
    }

    // Check of the fixes: the first sync can end after the list has said Loaded
    @Test
    fun `a sync that ends after the list was loaded lets Message go on at once`() = runTest {
        var isSynced = false
        val list = FakeDynamicRoomList(summaries = MutableStateFlow(emptyList()), loadingState = MutableStateFlow(RoomList.LoadingState.Loaded(0)))
        val service = FakeRoomListService(allRooms = list, isInitialSyncLambda = { isSynced })
        val client = FakeMatrixClient(roomListService = service).apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(created))
        }
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            assertThat(awaitItem().opening.isLoading()).isTrue()
            val start = currentTime
            advanceTimeBy(1_000)
            isSynced = true
            service.postState(RoomListService.State.Running)
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isEqualTo(AsyncAction.Success(created))
            assertThat(currentTime - start).isLessThan(2_000)
        }
    }

    // The scoped review: the sync's state and the chats are separate flows
    @Test
    fun `an invite that lands just after the sync says Running is opened, no second chat is made`() = runTest {
        var isSynced = false
        val list = FakeDynamicRoomList(summaries = MutableStateFlow(emptyList()), loadingState = MutableStateFlow(RoomList.LoadingState.Loaded(0)))
        val service = FakeRoomListService(allRooms = list, isInitialSyncLambda = { isSynced })
        val client = FakeMatrixClient(roomListService = service).apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.failure(IllegalStateException("a second chat")))
        }
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            assertThat(awaitItem().opening.isLoading()).isTrue()
            // The sync's state first, the list a moment later with the invite the same response brought
            isSynced = true
            service.postState(RoomListService.State.Running)
            advanceTimeBy(100)
            list.summaries.value = listOf(anInvite(from = emma))
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isEqualTo(AsyncAction.Success(pending))
        }
    }

    // The scoped review: the settle runs after the sync's wait, never cut by it
    @Test
    fun `a sync that answers at the end of the wait still gets its settle and starts the chat`() = runTest {
        val (sync, list) = syncLater()
        val client = FakeMatrixClient(roomListService = sync.service).apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(created))
        }
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            assertThat(awaitItem().opening.isLoading()).isTrue()
            advanceTimeBy(9_800)
            sync.isSynced = true
            sync.service.postState(RoomListService.State.Running)
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isEqualTo(AsyncAction.Success(created))
            assertThat(list.summaries.value).isEmpty()
        }
    }

    // The known limit the operator accepted on 2026-11-28 («Прийняти як відоме обмеження»): an invite later than the settle is missed
    @Test
    fun `known limit - an invite that lands after the settle is missed and a chat is started`() = runTest {
        val (sync, list) = syncLater()
        val client = FakeMatrixClient(roomListService = sync.service).apply {
            givenFindDmResult(Result.success(null))
            givenCreateDmResult(Result.success(created))
        }
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            assertThat(awaitItem().opening.isLoading()).isTrue()
            sync.isSynced = true
            sync.service.postState(RoomListService.State.Running)
            advanceTimeBy(600)
            list.summaries.value = listOf(anInvite(from = emma))
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat(state.opening).isEqualTo(AsyncAction.Success(created))
        }
    }

    private class SyncLater(val list: FakeDynamicRoomList) {
        var isSynced = false
        val service = FakeRoomListService(allRooms = list, isInitialSyncLambda = { isSynced })
    }

    private fun syncLater(): Pair<SyncLater, FakeDynamicRoomList> {
        val list = FakeDynamicRoomList(summaries = MutableStateFlow(emptyList()), loadingState = MutableStateFlow(RoomList.LoadingState.Loaded(0)))
        return SyncLater(list) to list
    }

    @Test
    fun `when no sync answers, nothing is made and the cover says so`() = runTest {
        val list = FakeDynamicRoomList(summaries = MutableStateFlow(emptyList()), loadingState = MutableStateFlow(RoomList.LoadingState.NotLoaded))
        val client = client(list = list, createDm = Result.failure(IllegalStateException("made without a sync")))
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            assertThat((state.opening as AsyncAction.Failure).error.message).isEqualTo("The chats aren't read yet")
        }
    }

    private suspend fun message(client: FakeMatrixClient): AsyncAction<RoomId> {
        var result: AsyncAction<RoomId> = AsyncAction.Uninitialized
        InviteWelcomePresenter(Inviter(emma, "Emma", null), client).test {
            awaitItem().eventSink(InviteWelcomeEvent.Message)
            var state = awaitItem()
            while (state.opening.isLoading()) state = awaitItem()
            result = state.opening
            // The own profile may come after a quick answer (a pending invite is found at once): only the opening matters here
            cancelAndIgnoreRemainingEvents()
        }
        return result
    }

    private fun anInvite(from: UserId): RoomSummary = aRoomSummary(
        info = aRoomInfo(
            id = pending,
            isDirect = true,
            currentUserMembership = CurrentUserMembership.INVITED,
            inviter = aRoomMember(userId = from),
        ).copy(isDm = true),
    )

    private fun client(
        rooms: List<RoomSummary> = emptyList(),
        findDm: Result<RoomId?> = Result.success(null),
        createDm: Result<RoomId> = Result.failure(IllegalStateException("not asked")),
        list: FakeDynamicRoomList = FakeDynamicRoomList(
            summaries = MutableStateFlow(rooms),
            loadingState = MutableStateFlow(RoomList.LoadingState.Loaded(rooms.size)),
        ),
    ) = FakeMatrixClient(roomListService = FakeRoomListService(allRooms = list)).apply {
        givenFindDmResult(findDm)
        givenCreateDmResult(createDm)
    }
}
