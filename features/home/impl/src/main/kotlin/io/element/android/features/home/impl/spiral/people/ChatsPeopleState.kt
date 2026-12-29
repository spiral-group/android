/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import androidx.compose.runtime.Immutable
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/** «People in Spiral» under the chats of Chats' search (1.0.5, operator Q15 2026-12-20, concept A). */
data class ChatsPeopleState(
    val section: PeopleSection,
    /** The chats get a header as soon as people may follow them, so it doesn't appear when they do. */
    val showsChatsHeader: Boolean,
    /** Opening a person's chat: found, confirming a new one, starting it, or failed. */
    val openChat: AsyncAction<RoomId>,
    val eventSink: (ChatsPeopleEvent) -> Unit,
) {
    companion object {
        val None = ChatsPeopleState(section = PeopleSection.Hidden, showsChatsHeader = false, openChat = AsyncAction.Uninitialized, eventSink = {})
    }
}

sealed interface ChatsPeopleEvent {
    /** Opens the person's chat, or asks to confirm a new one, as Start chat does. */
    data class SelectPerson(val person: SearchPerson) : ChatsPeopleEvent

    /** The new chat is confirmed. */
    data class StartChat(val user: MatrixUser) : ChatsPeopleEvent

    /** The chat was opened, or the confirmation or the error dismissed. */
    data object ResetOpenChat : ChatsPeopleEvent
}

/** What the section shows under the chats. */
@Immutable
sealed interface PeopleSection {
    /** No section: nothing to search for yet, nobody new found, or the directory couldn't be read. */
    data object Hidden : PeopleSection

    /** The header and one quiet placeholder row, under chats, while the search's first answer is late. */
    data object Loading : PeopleSection

    data class People(val people: ImmutableList<SearchPerson>) : PeopleSection
}

/** A person found in the directory. */
@Immutable
data class SearchPerson(
    val user: MatrixUser,
    /** The person's direct chat when the room list has one, read live from it. */
    val existingRoomId: RoomId?,
) {
    /** The handle as people know it: `@alice` for `@alice:spiral.md`, as there is one server. */
    val handle: String = "@" + user.userId.value.removePrefix("@").substringBefore(':')

    val title: String = user.displayName?.takeIf { it.isNotBlank() } ?: handle
}

/**
 * The person each direct chat is with, read from the room lists while Chats' search is open: [byUser] from every room (its «you have a
 * chat»), [matchingRoomIds] and [matchingUserIds] from every chat that matches the query, loaded or not.
 */
@Immutable
internal data class DirectChats(
    val byUser: Map<UserId, RoomId> = emptyMap(),
    val matchingRoomIds: Set<RoomId> = emptySet(),
    val matchingUserIds: Set<UserId> = emptySet(),
)

/**
 * The people not already shown by a chat result: a person whose direct chat matches the query is shown once, in the chats. That is
 * decided from every chat that matches, not from the page of results loaded, so a person isn't shown and then dropped as the chats
 * page in. With no chats Element's «No results» stays until people arrive; under chats a placeholder shows only once the first answer
 * is late, so a quick answer with nobody in it shows nothing at all.
 */
internal fun peopleSection(
    people: ChatsPeople,
    hasChatResults: Boolean,
    directChats: DirectChats,
): PeopleSection {
    if (people.query == null) return PeopleSection.Hidden
    val found = people.results.mapNotNull { user ->
        val chat = directChats.byUser[user.userId]
        val isShown = user.userId in directChats.matchingUserIds || chat != null && chat in directChats.matchingRoomIds
        if (isShown) null else SearchPerson(user, chat)
    }
    return when {
        found.isNotEmpty() -> PeopleSection.People(found.toImmutableList())
        hasChatResults && people.isLoading && people.isPlaceholderDue -> PeopleSection.Loading
        else -> PeopleSection.Hidden
    }
}

/**
 * The room of each direct chat of the room list, by the other person: a direct chat with one hero, or a direct invite by its inviter
 * (an invite has no heroes yet), as iOS's `SearchScreenViewModel.directChats(in:)`. The first one wins. A person whose only direct chat
 * is an invite has «you have a chat», and a tap opens the invite: Android's chat results are joined chats only.
 */
internal fun directChats(rooms: List<RoomSummary>): Map<UserId, RoomId> = buildMap {
    for (room in rooms) {
        val info = room.info
        if (!info.isDirect) continue
        val userId = if (info.currentUserMembership == CurrentUserMembership.INVITED) {
            info.inviter?.userId
        } else {
            info.heroes.singleOrNull()?.userId
        }
        if (userId != null && userId !in this) put(userId, room.roomId)
    }
}

/** The chats that match the query, as the chat results will once loaded: joined ones only, so a direct chat's person is its one hero. */
internal fun matchingChats(rooms: List<RoomSummary>): Pair<Set<RoomId>, Set<UserId>> =
    rooms.mapTo(HashSet()) { it.roomId } to rooms.mapNotNullTo(HashSet()) { room ->
        room.info.heroes.singleOrNull()?.userId?.takeIf { room.info.isDirect }
    }

/** The filter of Chats' results (Element's `GlobalSearchPresenter`): joined chats whose name matches [query]. */
internal fun chatResultsFilter(query: String): RoomListFilter = if (query.isBlank()) {
    RoomListFilter.None
} else {
    RoomListFilter.all(RoomListFilter.Joined, RoomListFilter.NormalizedMatchRoomName(query))
}
