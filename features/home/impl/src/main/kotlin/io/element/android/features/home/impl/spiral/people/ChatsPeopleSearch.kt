/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Inject
import io.element.android.features.startchat.api.StartDMAction
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.usersearch.api.PeopleDirectory
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * «People in Spiral» under the chats of Chats' search (1.0.5, operator Q15 2026-12-20, concept A; iOS merge `8c835a4ad9`). The
 * directory is asked only while the Chats segment is shown, and the room lists are read only then; whether a person has a chat
 * follows them as they change. A person with a chat opens it; anyone else gets Start chat's confirmation, then a new direct chat
 * (Start chat's [StartDMAction]).
 */
@Inject
class ChatsPeopleSearch(
    private val directory: PeopleDirectory,
    private val roomListService: RoomListService,
    private val startDMAction: StartDMAction,
) {
    /**
     * @param query what the search field holds.
     * @param isChats whether the Chats segment of an open search is shown; the people are cleared otherwise.
     * @param hasChatResults whether the search shows chats above the people.
     */
    @Composable
    fun present(query: String, isChats: Boolean, hasChatResults: Boolean): ChatsPeopleState {
        val coroutineScope = rememberCoroutineScope()
        val finder = remember { ChatsPeopleFinder(coroutineScope, directory = { directory.findPeople(it) }) }
        LaunchedEffect(query, isChats) {
            finder.search(if (isChats) query else "")
        }
        val people by finder.people.collectAsState()
        val directChats by produceState(DirectChats(), isChats) {
            if (!isChats) {
                value = DirectChats()
                return@produceState
            }
            // Every chat that matches, as the results will once they have paged in (30 at a time)
            val matching = roomListService.createRoomList(pageSize = Int.MAX_VALUE, source = RoomList.Source.All, coroutineScope = this)
            // By the text the people shown answer, not the one in the field: else a person shows with «you have a chat» while their
            // chat, which matched the older text, is still above. With its spaces, as the chat results: «olena » leaves out «Olena»
            launch { finder.people.map { it.resultsText.orEmpty() }.distinctUntilChanged().collectLatest { matching.updateFilter(chatResultsFilter(it)) } }
            combine(roomListService.allRooms.summaries.map(::directChats), matching.summaries.map(::matchingChats)) { byUser, (roomIds, userIds) ->
                DirectChats(byUser = byUser, matchingRoomIds = roomIds, matchingUserIds = userIds)
            }
                .distinctUntilChanged()
                .collect { value = it }
        }
        val openChat: MutableState<AsyncAction<RoomId>> = remember { mutableStateOf(AsyncAction.Uninitialized) }

        fun startDM(event: ChatsPeopleEvent) {
            // One at a time: a second tap while a chat is being found or started does nothing
            val (user, create) = when (event) {
                is ChatsPeopleEvent.SelectPerson -> if (openChat.value == AsyncAction.Uninitialized) event.person.user to false else return
                is ChatsPeopleEvent.StartChat -> if (openChat.value is AsyncAction.Confirming) event.user to true else return
                ChatsPeopleEvent.ResetOpenChat -> return
            }
            openChat.value = AsyncAction.Loading
            coroutineScope.launch { startDMAction.execute(user, createIfDmDoesNotExist = create, actionState = openChat) }
        }

        fun handleEvent(event: ChatsPeopleEvent) {
            when (event) {
                is ChatsPeopleEvent.SelectPerson -> {
                    val roomId = event.person.existingRoomId
                    if (roomId == null) {
                        startDM(event)
                    } else if (openChat.value == AsyncAction.Uninitialized) {
                        openChat.value = AsyncAction.Success(roomId)
                    }
                }
                is ChatsPeopleEvent.StartChat -> startDM(event)
                ChatsPeopleEvent.ResetOpenChat -> openChat.value = AsyncAction.Uninitialized
            }
        }

        return ChatsPeopleState(
            section = if (isChats) peopleSection(people, hasChatResults, directChats) else PeopleSection.Hidden,
            showsChatsHeader = isChats && hasChatResults && directoryQuery(query) != null,
            openChat = openChat.value,
            eventSink = ::handleEvent,
        )
    }
}
