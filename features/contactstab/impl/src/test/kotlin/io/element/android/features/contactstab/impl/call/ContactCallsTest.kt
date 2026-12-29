/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.call

import androidx.compose.runtime.MutableState
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomMember
import io.element.android.libraries.matrix.api.room.RoomMembershipState
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_ROOM_ID_2
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.A_USER_ID_3
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomMember
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactCallsTest {
    /** Answers each person's chat when the test says so. */
    private class Chats : StartDMAction {
        val asked = mutableListOf<Pair<UserId, Boolean>>()
        val answers = HashMap<UserId, CompletableDeferred<AsyncAction<RoomId>>>()

        fun answer(userId: UserId, action: AsyncAction<RoomId>) = answers.getOrPut(userId, ::CompletableDeferred).complete(action)

        override suspend fun execute(matrixUser: MatrixUser, createIfDmDoesNotExist: Boolean, actionState: MutableState<AsyncAction<RoomId>>) {
            asked += matrixUser.userId to createIfDmDoesNotExist
            actionState.value = AsyncAction.Loading
            actionState.value = answers.getOrPut(matrixUser.userId, ::CompletableDeferred).await()
        }
    }

    private val chats = Chats()

    /** Whose chats everybody has joined. */
    private fun aClient() = FakeMatrixClient().apply {
        for (roomId in listOf(A_ROOM_ID, A_ROOM_ID_2)) {
            val room = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(id = roomId, currentUserMembership = CurrentUserMembership.JOINED),
                getUpdatedMemberResult = { Result.success(aRoomMember(it, membership = RoomMembershipState.JOIN)) },
            )
            givenGetRoomResult(roomId, room)
        }
    }

    private fun TestScope.calls(client: FakeMatrixClient = aClient()) = ContactCalls(client, chats, backgroundScope)

    private val olena = MatrixUser(A_USER_ID_2, "Olena")
    private val taras = MatrixUser(A_USER_ID_3, "Taras")

    private fun aCall(roomId: RoomId = A_ROOM_ID, isAudio: Boolean = true) = AsyncAction.Success(ContactCallEnd.Call(roomId, isAudio))

    private fun anOpenedChat(roomId: RoomId = A_ROOM_ID) = AsyncAction.Success(ContactCallEnd.OpenChat(roomId))

    @Test
    fun `a chat that is there starts the call without a progress`() = runTest {
        val calls = calls()
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        calls.start(olena, isAudio = false)
        runCurrent()
        assertThat(calls.state.value).isEqualTo(aCall(isAudio = false))
        advanceTimeBy(1_000)
        assertThat(calls.state.value).isEqualTo(aCall(isAudio = false))
    }

    @Test
    fun `a chat that takes its time is waited for, and taps meanwhile ask for nothing more`() = runTest {
        val calls = calls()
        calls.start(olena, isAudio = true)
        calls.start(olena, isAudio = true)
        calls.start(taras, isAudio = true)
        advanceTimeBy(301)
        assertThat(calls.state.value).isEqualTo(AsyncAction.Loading)
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        runCurrent()
        assertThat(calls.state.value).isEqualTo(aCall())
        assertThat(chats.asked).containsExactly(A_USER_ID_2 to false)
    }

    @Test
    fun `a failure is said, and the next tap tries again`() = runTest {
        val calls = calls()
        val error = IllegalStateException("no network")
        chats.answer(A_USER_ID_2, AsyncAction.Failure(error))
        calls.start(olena, isAudio = true)
        runCurrent()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Failure(error))
        calls.reset()
        calls.start(olena, isAudio = true)
        runCurrent()
        assertThat(chats.asked).hasSize(2)
    }

    @Test
    fun `a chat that is ready after the person left Contacts calls nobody`() = runTest {
        val calls = calls()
        calls.start(olena, isAudio = true)
        advanceTimeBy(301)
        calls.leave()
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        runCurrent()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Uninitialized)
    }

    @Test
    fun `another person can be called while a chat nobody waits for is on its way, and back there the chat on its way isn't made twice`() = runTest {
        val calls = calls()
        calls.start(olena, isAudio = true)
        runCurrent()
        calls.leave()
        chats.answer(A_USER_ID_3, AsyncAction.Success(A_ROOM_ID_2))
        calls.start(taras, isAudio = true)
        runCurrent()
        assertThat(calls.state.value).isEqualTo(aCall(A_ROOM_ID_2))
        calls.reset()
        calls.start(olena, isAudio = false)
        runCurrent()
        assertThat(chats.asked).containsExactly(A_USER_ID_2 to false, A_USER_ID_3 to false).inOrder()
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        runCurrent()
        assertThat(calls.state.value).isEqualTo(aCall(isAudio = false))
        calls.leave()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Uninitialized)
    }

    @Test
    fun `without a chat nobody is called - the person is asked, and a yes makes the chat once and opens it`() = runTest {
        val calls = calls()
        val question = ConfirmingStartDmWithMatrixUser(olena, isUserIdentityUnknown = false)
        chats.answer(A_USER_ID_2, question)
        calls.start(olena, isAudio = true)
        runCurrent()
        assertThat(calls.state.value).isEqualTo(question)
        // A question does nothing by itself: it stays while the person looks away
        calls.stop()
        assertThat(calls.state.value).isEqualTo(question)
        chats.answers.clear()
        calls.makeChat()
        calls.makeChat()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Loading)
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        runCurrent()
        assertThat(calls.state.value).isEqualTo(anOpenedChat())
        assertThat(chats.asked).containsExactly(A_USER_ID_2 to false, A_USER_ID_2 to true).inOrder()
    }

    @Test
    fun `a no to the question makes nothing`() = runTest {
        val calls = calls()
        chats.answer(A_USER_ID_2, ConfirmingStartDmWithMatrixUser(olena, isUserIdentityUnknown = false))
        calls.start(olena, isAudio = true)
        runCurrent()
        calls.reset()
        calls.makeChat()
        runCurrent()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Uninitialized)
        assertThat(chats.asked).containsExactly(A_USER_ID_2 to false)
    }

    @Test
    fun `a chat that gets ready while the app is away, or just before, calls nobody when the person comes back`() = runTest {
        for (isReadyBefore in listOf(false, true)) {
            val calls = calls()
            chats.answers.clear()
            calls.start(olena, isAudio = true)
            advanceTimeBy(301)
            if (isReadyBefore) {
                chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
                runCurrent()
            }
            calls.stop()
            chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
            runCurrent()
            assertThat(calls.state.value).isEqualTo(AsyncAction.Uninitialized)
        }
    }

    @Test
    fun `an error stays while the person looks away`() = runTest {
        val calls = calls()
        val error = IllegalStateException("no network")
        chats.answer(A_USER_ID_2, AsyncAction.Failure(error))
        calls.start(olena, isAudio = true)
        runCurrent()
        calls.stop()
        assertThat(calls.state.value).isEqualTo(AsyncAction.Failure(error))
    }

    @Test
    fun `only a chat both are in is called, by the person themself and not by the numbers`() = runTest {
        val assistant = MatrixUser(UserId("@assistant-nova:server.org"), "Nova")
        data class Case(
            val what: String,
            val user: MatrixUser,
            val member: Result<RoomMember>,
            val expected: AsyncAction<ContactCallEnd>,
            val ownMembership: CurrentUserMembership = CurrentUserMembership.JOINED,
            val joined: Long = 2,
        )
        fun a(user: MatrixUser, membership: RoomMembershipState) = Result.success(aRoomMember(user.userId, membership = membership))
        val cases = listOf(
            Case("both are in", olena, a(olena, RoomMembershipState.JOIN), aCall()),
            Case("one's own assistant", assistant, a(assistant, RoomMembershipState.JOIN), aCall()),
            Case("they haven't accepted", olena, a(olena, RoomMembershipState.INVITE), anOpenedChat(), joined = 1),
            Case("they left", olena, a(olena, RoomMembershipState.LEAVE), anOpenedChat(), joined = 1),
            Case("they left, and an assistant stayed", olena, a(olena, RoomMembershipState.LEAVE), anOpenedChat(), joined = 2),
            Case("not read yet", olena, Result.failure(IllegalStateException("no network")), anOpenedChat()),
            Case("one's own invite", olena, a(olena, RoomMembershipState.JOIN), anOpenedChat(), ownMembership = CurrentUserMembership.INVITED),
        )
        cases.forEach { case ->
            chats.answer(case.user.userId, AsyncAction.Success(A_ROOM_ID))
            val asked = mutableListOf<UserId>()
            val room = FakeBaseRoom(
                initialRoomInfo = aRoomInfo(currentUserMembership = case.ownMembership, joinedMembersCount = case.joined, invitedMembersCount = 0),
                getUpdatedMemberResult = {
                    asked += it
                    case.member
                },
            )
            val calls = calls(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, room) })
            calls.start(case.user, isAudio = true)
            runCurrent()
            assertWithMessage(case.what).that(calls.state.value).isEqualTo(case.expected)
            assertWithMessage(case.what).that(asked.all { it == case.user.userId }).isTrue()
        }
    }

    @Test
    fun `a chat this device doesn't have yet is opened`() = runTest {
        val calls = calls(FakeMatrixClient().apply { givenGetRoomResult(A_ROOM_ID, null) })
        chats.answer(A_USER_ID_2, AsyncAction.Success(A_ROOM_ID))
        calls.start(olena, isAudio = true)
        runCurrent()
        assertThat(calls.state.value).isEqualTo(anOpenedChat())
    }
}
