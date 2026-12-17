/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.leaveroom.impl

import app.cash.turbine.Event
import app.cash.turbine.ReceiveTurbine
import com.google.common.truth.Truth.assertThat
import io.element.android.features.leaveroom.api.LeaveRoomEvent
import io.element.android.features.leaveroom.api.LeaveRoomState
import io.element.android.libraries.agents.test.FakeAssistantChatGuard
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.push.test.notifications.conversations.FakeNotificationConversationService
import io.element.android.tests.testutils.WarmUpRule
import io.element.android.tests.testutils.test
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SpiralLeaveRoomDialogTest {
    @get:Rule
    val warmUpRule = WarmUpRule()

    @Test
    fun `present - a dismissed question is gone`() = runTest {
        createPresenter(FakeBaseRoom().apply { givenRoomInfo(aRoomInfo(isPublic = false)) }).test {
            awaitItem().eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = true))
            val asking = awaitItem()
            assertThat(asking.action()).isEqualTo(Confirmation.PrivateRoom(A_ROOM_ID))
            asking.eventSink(LeaveRoomEvent.DismissDialog)
            assertThat(awaitItem().action()).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    @Test
    fun `present - a question that is on its way when it is dismissed does not come`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val inner = FakeBaseRoom().apply { givenRoomInfo(aRoomInfo(isPublic = false)) }
        val room = object : BaseRoom by inner {
            override val roomInfoFlow = SlowStateFlow(inner.roomInfoFlow, gate)
        }
        createPresenter(FakeMatrixClient(), getRoom = { room }).test {
            val state = awaitItem()
            state.eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = true))
            // The room is being read
            runCurrent()
            state.eventSink(LeaveRoomEvent.DismissDialog)
            gate.complete(Unit)
            advanceUntilIdle()
            assertThat(remainingActions()).doesNotContain(Confirmation.PrivateRoom(A_ROOM_ID))
        }
    }

    @Test
    fun `present - a question that is dismissed as it is put together does not come`() = runTest {
        var whilePutTogether: () -> Unit = {}
        val inner = FakeBaseRoom().apply { givenRoomInfo(aRoomInfo(isPublic = false)) }
        val room = object : BaseRoom by inner {
            // Read after the last suspension, where nothing else asks whether the question is still wanted
            override val roomInfoFlow = ObservedStateFlow(inner.roomInfoFlow) { whilePutTogether() }
        }
        createPresenter(FakeMatrixClient(), getRoom = { room }).test {
            val state = awaitItem()
            whilePutTogether = { state.eventSink(LeaveRoomEvent.DismissDialog) }
            state.eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = true))
            advanceUntilIdle()
            assertThat(remainingActions()).doesNotContain(Confirmation.PrivateRoom(A_ROOM_ID))
        }
    }

    @Test
    fun `present - a room that isn't found after its question was dismissed is no error`() = runTest {
        val gate = CompletableDeferred<Unit>()
        createPresenter(
            FakeMatrixClient(),
            getRoom = {
                withContext(NonCancellable) { gate.await() }
                null
            },
        ).test {
            val state = awaitItem()
            state.eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = true))
            runCurrent()
            state.eventSink(LeaveRoomEvent.DismissDialog)
            gate.complete(Unit)
            advanceUntilIdle()
            expectNoEvents()
        }
    }

    @Test
    fun `present - a room that is being left is left`() = runTest {
        var whileLeaving: () -> Unit = {}
        val room = FakeBaseRoom(
            leaveRoomLambda = {
                whileLeaving()
                Result.success(Unit)
            },
        )
        createPresenter(room).test {
            val state = awaitItem()
            whileLeaving = { state.eventSink(LeaveRoomEvent.DismissDialog) }
            state.eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = false))
            assertThat(awaitItem().action()).isEqualTo(AsyncAction.Loading)
            assertThat(awaitItem().action()).isEqualTo(AsyncAction.Success(Unit))
        }
    }

    @Test
    fun `present - a dismissed error is gone`() = runTest {
        createPresenter(FakeBaseRoom(leaveRoomLambda = { Result.failure(Exception("no")) })).test {
            awaitItem().eventSink(LeaveRoomEvent.LeaveRoom(A_ROOM_ID, needsConfirmation = false))
            awaitItem()
            val failed = awaitItem()
            assertThat(failed.action()).isInstanceOf(AsyncAction.Failure::class.java)
            failed.eventSink(LeaveRoomEvent.DismissDialog)
            assertThat(awaitItem().action()).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    private fun LeaveRoomState.action() = (this as InternalLeaveRoomState).leaveAction

    private suspend fun ReceiveTurbine<LeaveRoomState>.remainingActions() =
        cancelAndConsumeRemainingEvents().mapNotNull { (it as? Event.Item)?.value?.action() }

    private fun TestScope.createPresenter(room: FakeBaseRoom) = createPresenter(
        client = FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) },
    )

    private fun TestScope.createPresenter(
        client: MatrixClient,
        getRoom: suspend () -> BaseRoom? = { client.getRoom(A_ROOM_ID) },
    ) = LeaveRoomPresenter(
        client = object : MatrixClient by client {
            override suspend fun getRoom(roomId: RoomId): BaseRoom? = getRoom()
        },
        dispatchers = testCoroutineDispatchers(false),
        notificationConversationService = FakeNotificationConversationService(),
        assistantChatGuard = FakeAssistantChatGuard(),
    )

    /** Its first value comes when [gate] opens, also to a coroutine that was cancelled meanwhile, as an answer of the SDK does. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class SlowStateFlow<T>(
        private val inner: StateFlow<T>,
        private val gate: CompletableDeferred<Unit>,
    ) : StateFlow<T> by inner {
        override suspend fun collect(collector: FlowCollector<T>): Nothing {
            withContext(NonCancellable) { gate.await() }
            inner.collect(collector)
        }
    }

    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    private class ObservedStateFlow<T>(
        private val inner: StateFlow<T>,
        private val onRead: () -> Unit,
    ) : StateFlow<T> by inner {
        override val value: T
            get() = inner.value.also { onRead() }
    }
}
