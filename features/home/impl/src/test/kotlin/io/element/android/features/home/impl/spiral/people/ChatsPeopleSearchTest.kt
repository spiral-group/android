/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl.spiral.people

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import com.google.common.truth.Truth.assertThat
import io.element.android.features.startchat.api.ConfirmingStartDmWithMatrixUser
import io.element.android.features.startchat.test.FakeStartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.usersearch.test.FakePeopleDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class ChatsPeopleSearchTest {
    private val koval = MatrixUser(UserId("@olena.k:spiral.md"), "Olena Koval")
    private val melnyk = MatrixUser(UserId("@olena.m:spiral.md"), "Olena Melnyk")
    private val kovalChat = aRoomSummary(roomId = RoomId("!koval"), isDirect = true, heroes = listOf(koval))

    private val directory = FakePeopleDirectory { _, _ -> listOf(koval, melnyk) }
    private val allRooms = FakeDynamicRoomList()
    private val matching = FakeDynamicRoomList()
    private var createdLists = 0

    private var query by mutableStateOf("")
    private var isChats by mutableStateOf(true)
    private var hasChatResults by mutableStateOf(false)

    @Test
    fun `people come under the chats after the debounce, with the chats' header from the query`() = runTest {
        val state = launch()
        hasChatResults = true
        query = "olena"
        settle()
        assertThat(state.value.showsChatsHeader).isTrue()
        assertThat(state.value.section).isEqualTo(PeopleSection.Hidden)
        advanceTimeBy(300.milliseconds)
        settle()
        assertThat(state.value.section.people().map { it.user }).containsExactly(koval, melnyk).inOrder()
        assertThat(directory.queries).containsExactly("olena")
    }

    @Test
    fun `the messages segment searches nobody and reads no room list, and back on chats the query is searched`() = runTest {
        isChats = false
        val state = launch()
        hasChatResults = true
        query = "olena"
        settleAfterDebounce()
        assertThat(state.value.section).isEqualTo(PeopleSection.Hidden)
        assertThat(state.value.showsChatsHeader).isFalse()
        assertThat(directory.queries).isEmpty()
        assertThat(allRooms.summaries.subscriptionCount.value).isEqualTo(0)
        assertThat(createdLists).isEqualTo(0)
        isChats = true
        settleAfterDebounce()
        assertThat(state.value.section.people()).hasSize(2)
        assertThat(directory.queries).containsExactly("olena")
        assertThat(allRooms.summaries.subscriptionCount.value).isEqualTo(1)
        isChats = false
        settle()
        assertThat(allRooms.summaries.subscriptionCount.value).isEqualTo(0)
        assertThat(matching.summaries.subscriptionCount.value).isEqualTo(0)
    }

    @Test
    fun `a person whose direct chat matches is left out, from every matching chat and not the page loaded`() = runTest {
        val state = launch()
        hasChatResults = true
        query = "olena"
        // The chat results' first page has other chats; Koval's matches further down
        matching.summaries.value = listOf(aRoomSummary(roomId = RoomId("!trip"), name = "Olena, Ihor and 3 others"), kovalChat)
        settleAfterDebounce()
        assertThat(matching.currentFilter.value)
            .isEqualTo(RoomListFilter.all(RoomListFilter.Joined, RoomListFilter.NormalizedMatchRoomName("olena")))
        assertThat(state.value.section.people().map { it.user }).containsExactly(melnyk)
    }

    @Test
    fun `who is shown above follows the query the people shown answer, not the one typed`() = runTest {
        launch()
        query = "olena"
        settleAfterDebounce()
        assertThat(matching.currentFilter.value).isEqualTo(chatResultsFilter("olena"))
        // Typed on: Olena's people stay until their answer, and so does the chat that leaves her out
        query = "olena k"
        settle()
        advanceTimeBy(200.milliseconds)
        settle()
        assertThat(matching.currentFilter.value).isEqualTo(chatResultsFilter("olena"))
        advanceTimeBy(101.milliseconds)
        settle()
        assertThat(matching.currentFilter.value).isEqualTo(chatResultsFilter("olena k"))
    }

    @Test
    fun `the chats match the text as typed, its spaces included, and the directory is not asked again for a space`() = runTest {
        // Koval's chat is called just «Olena»: it matches «olena» and not «olena »
        allRooms.summaries.value = listOf(kovalChat)
        matching.summaries.value = listOf(kovalChat)
        val state = launch()
        query = "olena"
        settleAfterDebounce()
        assertThat(state.value.section.people().map { it.user }).containsExactly(melnyk)
        query = "olena "
        settle()
        // With the chat results, which wait 200 ms
        advanceTimeBy(201.milliseconds)
        settle()
        assertThat(matching.currentFilter.value).isEqualTo(chatResultsFilter("olena "))
        matching.summaries.value = emptyList()
        settle()
        assertThat(state.value.section.people().map { it.existingRoomId }).containsExactly(RoomId("!koval"), null).inOrder()
        query = "olena"
        settleAfterDebounce()
        assertThat(matching.currentFilter.value).isEqualTo(chatResultsFilter("olena"))
        assertThat(directory.queries).containsExactly("olena")
    }

    @Test
    fun `whether a person has a chat follows the room list`() = runTest {
        allRooms.summaries.value = listOf(kovalChat)
        val state = launch()
        query = "@olena"
        settleAfterDebounce()
        assertThat(state.value.section.people().map { it.existingRoomId }).containsExactly(RoomId("!koval"), null).inOrder()
        // A chat made while the results are open shows at once, without a new search
        allRooms.summaries.value = listOf(kovalChat, aRoomSummary(roomId = RoomId("!melnyk"), isDirect = true, heroes = listOf(melnyk)))
        settle()
        assertThat(state.value.section.people().map { it.existingRoomId }).containsExactly(RoomId("!koval"), RoomId("!melnyk")).inOrder()
        assertThat(directory.queries).containsExactly("@olena")
    }

    @Test
    fun `tapping a person with a chat opens it`() = runTest {
        val state = launch(startDMAction = FakeStartDMAction())
        state.value.eventSink(ChatsPeopleEvent.SelectPerson(SearchPerson(koval, RoomId("!koval"))))
        settle()
        assertThat(state.value.openChat).isEqualTo(AsyncAction.Success(RoomId("!koval")))
        state.value.eventSink(ChatsPeopleEvent.ResetOpenChat)
        settle()
        assertThat(state.value.openChat).isEqualTo(AsyncAction.Uninitialized)
    }

    @Test
    fun `tapping a new person asks to confirm, then starts the chat as Start chat does`() = runTest {
        val calls = mutableListOf<Pair<MatrixUser, Boolean>>()
        val startDMAction = FakeStartDMAction { user, create, actionState ->
            calls += user to create
            actionState.value = if (create) AsyncAction.Success(RoomId("!new")) else ConfirmingStartDmWithMatrixUser(user, isUserIdentityUnknown = false)
        }
        val state = launch(startDMAction = startDMAction)
        state.value.eventSink(ChatsPeopleEvent.SelectPerson(SearchPerson(melnyk, null)))
        settle()
        assertThat(state.value.openChat).isEqualTo(ConfirmingStartDmWithMatrixUser(melnyk, isUserIdentityUnknown = false))
        state.value.eventSink(ChatsPeopleEvent.StartChat(melnyk))
        settle()
        assertThat(state.value.openChat).isEqualTo(AsyncAction.Success(RoomId("!new")))
        assertThat(calls).containsExactly(melnyk to false, melnyk to true).inOrder()
    }

    @Test
    fun `a second tap while a chat is being found or started does nothing`() = runTest {
        val calls = mutableListOf<Pair<MatrixUser, Boolean>>()
        // The server hasn't answered yet
        val startDMAction = FakeStartDMAction { user, create, actionState ->
            calls += user to create
            actionState.value = if (create) AsyncAction.Loading else ConfirmingStartDmWithMatrixUser(user, isUserIdentityUnknown = false)
        }
        val state = launch(startDMAction = startDMAction)
        val sink = state.value.eventSink
        sink(ChatsPeopleEvent.SelectPerson(SearchPerson(melnyk, null)))
        sink(ChatsPeopleEvent.SelectPerson(SearchPerson(koval, null)))
        sink(ChatsPeopleEvent.SelectPerson(SearchPerson(koval, RoomId("!koval"))))
        settle()
        assertThat(state.value.openChat).isEqualTo(ConfirmingStartDmWithMatrixUser(melnyk, isUserIdentityUnknown = false))
        state.value.eventSink(ChatsPeopleEvent.StartChat(melnyk))
        state.value.eventSink(ChatsPeopleEvent.StartChat(melnyk))
        settle()
        assertThat(state.value.openChat).isEqualTo(AsyncAction.Loading)
        state.value.eventSink(ChatsPeopleEvent.StartChat(melnyk))
        settle()
        assertThat(calls).containsExactly(melnyk to false, melnyk to true).inOrder()
    }

    private fun TestScope.launch(startDMAction: FakeStartDMAction = FakeStartDMAction()): StateFlow<ChatsPeopleState> {
        val search = aChatsPeopleSearch(
            directory = directory,
            roomListService = FakeRoomListService(
                createRoomListLambda = {
                    createdLists++
                    matching
                },
                allRooms = allRooms,
            ),
            startDMAction = startDMAction,
        )
        val state = backgroundScope.launchMolecule(RecompositionMode.Immediate) { search.present(query, isChats, hasChatResults) }
        settle()
        return state
    }

    /** Without a Compose view nobody else tells the composition what was written. */
    private fun TestScope.settle() = repeat(3) {
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun TestScope.settleAfterDebounce() {
        settle()
        advanceTimeBy(301.milliseconds)
        settle()
    }

    private fun PeopleSection.people() = (this as? PeopleSection.People)?.people.orEmpty()
}
