/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.people

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.AgentsStore
import io.element.android.libraries.agents.api.model.AgentCard
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spiralcontacts.api.ContactMatchStore
import io.element.android.libraries.spiralcontacts.api.PhoneBookNames
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import timber.log.Timber
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap

/** The profiles read at once while the list scrolls. */
private const val PROFILES_AT_ONCE = 4

/** Turning the phone asks for nothing again. */
private const val KEPT_MILLIS = 5_000L

/**
 * Who Contacts shows: the matches of the store under the phone book's names, the people of the direct chats this device holds, and the
 * person's own assistants. What is shown stays for the next time while the session lives; it is read only while Contacts is on the screen.
 */
@SingleIn(SessionScope::class)
@Inject
class ContactsPeople(
    private val client: MatrixClient,
    private val store: ContactMatchStore,
    private val phoneBookNames: PhoneBookNames,
    private val agentsStore: AgentsStore,
    private val dispatchers: CoroutineDispatchers,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
) {
    private class Chats(val people: Map<UserId, MatrixUser>, val areKnown: Boolean)

    /** A person found by their number, with the names of the book's entries that have it. */
    private data class Found(val userId: UserId, val bookName: String?)

    private val bookReads = MutableStateFlow(0)
    private val profiles = MutableStateFlow<Map<UserId, MatrixUser>>(emptyMap())
    private val askedProfiles = ConcurrentHashMap.newKeySet<UserId>()
    private val profileReads = Semaphore(PROFILES_AT_ONCE)

    /** Null until the first answer. */
    val lists: StateFlow<ContactLists?> = combine(chats(), found(), assistants(), profiles) { chats, found, assistants, profiles ->
        toLists(chats, found, assistants, profiles)
    }
        .distinctUntilChanged()
        .flowOn(dispatchers.computation)
        .stateIn(sessionCoroutineScope, SharingStarted.WhileSubscribed(KEPT_MILLIS), null)

    /** An entry may have been renamed in the Contacts app meanwhile. */
    fun readNamesAgain() = bookReads.update { it + 1 }

    /** The row of [userId] is in sight: the picture of somebody without a chat is read, once. */
    fun onSeen(userId: UserId) {
        if (!askedProfiles.add(userId)) return
        sessionCoroutineScope.launch(dispatchers.io) {
            profileReads.withPermit { client.getProfile(userId) }
                .onSuccess { profile -> profiles.update { it + (userId to profile) } }
                // Asked again the next time the row shows
                .onFailure { askedProfiles.remove(userId) }
        }
    }

    private fun chats(): Flow<Chats> {
        val rooms = client.roomListService.allRooms
        return combine(rooms.summaries.onStart { emit(emptyList()) }, rooms.loadingState) { summaries, loading ->
            Chats(
                people = summaries.asSequence()
                    .mapNotNull { it.directPerson() }
                    .distinctBy { it.userId }
                    .associateBy { it.userId },
                areKnown = loading is RoomList.LoadingState.Loaded,
            )
        }
    }

    /**
     * The other side of a direct chat one is in; an assistant or a service isn't a person one chats with. Nor is who left the chat or deleted
     * their account: the chat stays in Chats, and there is nobody in it to write to or call.
     */
    private fun RoomSummary.directPerson(): MatrixUser? {
        if (!info.isDm || info.currentUserMembership != CurrentUserMembership.JOINED || info.successorRoom != null) return null
        if (info.activeMembersCount == 1L) return null
        return info.heroes.firstOrNull { !client.isMe(it.userId) && client.spiral.accountKind(it.userId.value) == SpiralAccountKind.PERSON }
    }

    private fun found(): Flow<List<Found>?> = combine(store.observe(client.sessionId), bookReads) { matches, _ -> matches }
        .map { read ->
            val matches = read.getOrNull() ?: return@map null
            val names = phoneBookNames.of(matches.mapTo(HashSet()) { it.lookupKey })
                .onFailure { Timber.w("The phone book's names could not be read: ${it.javaClass.simpleName}") }
                .getOrDefault(emptyMap())
            matches.groupBy { it.userId }.map { (userId, ofPerson) -> Found(userId, ofPerson.mapNotNull { names[it.lookupKey] }.minOrNull()) }
        }

    private fun assistants(): Flow<List<AgentCard>> = agentsStore.read(AgentsResource.Spaces).map { read ->
        read.valueOrNull()?.cards.orEmpty().filter { it.lifecycle != AgentLifecycle.Archived }.distinctBy { it.userId }
    }

    private fun toLists(chats: Chats, found: List<Found>?, assistants: List<AgentCard>, profiles: Map<UserId, MatrixUser>): ContactLists {
        val foundPeople = found?.map { (userId, bookName) ->
            val user = chats.people[userId] ?: profiles[userId]
            val ownName = user?.displayName?.takeIf { it.isNotBlank() }
            aPerson(userId, name = bookName ?: ownName, ownName = ownName, avatarUrl = user?.avatarUrl)
        }
        val shown = foundPeople.orEmpty().mapTo(HashSet()) { it.userId }
        return ContactLists(
            found = foundPeople?.byName(),
            chats = chats.people.values.filter { it.userId !in shown }.map { user ->
                val name = user.displayName?.takeIf { it.isNotBlank() }
                aPerson(user.userId, name = name, ownName = name, avatarUrl = user.avatarUrl)
            }.byName(),
            assistants = assistants.map { card ->
                aPerson(card.userId, name = card.displayName, ownName = card.displayName, avatarUrl = card.avatarUrl)
                    .copy(kind = if (card.kind == AgentKind.PersonalAssistant) ContactPerson.Kind.Assistant else ContactPerson.Kind.Agent)
            }.toImmutableList(),
            areChatsKnown = chats.areKnown,
        )
    }

    private fun aPerson(userId: UserId, name: String?, ownName: String?, avatarUrl: String?) = ContactPerson(
        userId = userId,
        name = name?.takeIf { it.isNotBlank() },
        ownName = ownName,
        avatar = AvatarData(id = userId.value, name = name, url = avatarUrl, size = AvatarSize.RoomListItem),
    )

    /** As the person's language sorts names; the ID settles two of one name, so that rows keep their places. */
    private fun List<ContactPerson>.byName(): ImmutableList<ContactPerson> {
        val collator = Collator.getInstance()
        return map { it to collator.getCollationKey(it.name ?: it.handle.removePrefix("@")) }
            .sortedWith(compareBy({ it.second }, { it.first.userId.value }))
            .map { it.first }
            .toImmutableList()
    }
}
