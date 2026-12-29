/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.home.impl.spiral.people

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomMember
import io.element.android.libraries.matrix.test.room.aRoomSummary
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class ChatsPeopleSectionTest {
    private val koval = MatrixUser(UserId("@olena.k:spiral.md"), "Olena Koval")
    private val melnyk = MatrixUser(UserId("@olena.m:spiral.md"), "Olena Melnyk")
    private val answered = ChatsPeople(query = "olena", results = persistentListOf(koval, melnyk), hasAnswered = true)

    @Test
    fun `people appear under the chats, none of them with a chat`() {
        val section = peopleSection(answered, hasChatResults = true, directChats = DirectChats())
        assertThat(section).isEqualTo(PeopleSection.People(persistentListOf(SearchPerson(koval, null), SearchPerson(melnyk, null))))
    }

    @Test
    fun `a person whose direct chat matches is left out`() {
        val chats = DirectChats(byUser = mapOf(koval.userId to RoomId("!koval")), matchingRoomIds = setOf(RoomId("!koval")))
        assertThat(peopleSection(answered, hasChatResults = true, directChats = chats).people()).containsExactly(SearchPerson(melnyk, null))
    }

    @Test
    fun `a person with a second direct chat that matches is left out too`() {
        val chats =
            DirectChats(byUser = mapOf(koval.userId to RoomId("!koval")), matchingRoomIds = setOf(RoomId("!koval2")), matchingUserIds = setOf(koval.userId))
        assertThat(peopleSection(answered, hasChatResults = true, directChats = chats).people().map { it.user }).containsExactly(melnyk)
    }

    @Test
    fun `a person whose chat doesn't match says there is one`() {
        // A handle matches the person, but the room filter doesn't match handles, so their chat isn't among the results
        val chats = DirectChats(byUser = mapOf(koval.userId to RoomId("!koval")))
        val section = peopleSection(answered.copy(query = "@olena"), hasChatResults = false, directChats = chats)
        assertThat(section.people().map { it.existingRoomId }).containsExactly(RoomId("!koval"), null).inOrder()
    }

    @Test
    fun `nobody found shows no section`() {
        val nobody = ChatsPeople(query = "olenx", hasAnswered = true)
        assertThat(peopleSection(nobody, hasChatResults = true, directChats = DirectChats())).isEqualTo(PeopleSection.Hidden)
        assertThat(peopleSection(nobody, hasChatResults = false, directChats = DirectChats())).isEqualTo(PeopleSection.Hidden)
    }

    @Test
    fun `everyone found already shown in the chats shows no section`() {
        val people = ChatsPeople(query = "olena", results = persistentListOf(koval), hasAnswered = true)
        val chats = DirectChats(matchingRoomIds = setOf(RoomId("!koval")), matchingUserIds = setOf(koval.userId))
        assertThat(peopleSection(people, hasChatResults = true, directChats = chats)).isEqualTo(PeopleSection.Hidden)
    }

    @Test
    fun `the placeholder shows under chats once due, never without chats`() {
        val waiting = ChatsPeople(query = "olena", isLoading = true, isPlaceholderDue = true)
        assertThat(peopleSection(waiting, hasChatResults = true, directChats = DirectChats())).isEqualTo(PeopleSection.Loading)
        // With no chats Element's «No results» stays until people arrive
        assertThat(peopleSection(waiting, hasChatResults = false, directChats = DirectChats())).isEqualTo(PeopleSection.Hidden)
        assertThat(peopleSection(waiting.copy(isPlaceholderDue = false), hasChatResults = true, directChats = DirectChats())).isEqualTo(PeopleSection.Hidden)
    }

    @Test
    fun `a query too short shows nothing, whatever was found before`() {
        assertThat(peopleSection(answered.copy(query = null), hasChatResults = true, directChats = DirectChats())).isEqualTo(PeopleSection.Hidden)
    }

    @Test
    fun `the matching chats are known by room and by their direct chat's person`() {
        val rooms = listOf(
            aRoomSummary(roomId = RoomId("!koval"), isDirect = true, heroes = listOf(koval)),
            aRoomSummary(roomId = RoomId("!group"), isDirect = true, heroes = listOf(koval, melnyk)),
            aRoomSummary(roomId = RoomId("!room"), isDirect = false, heroes = listOf(melnyk)),
        )
        val (roomIds, userIds) = matchingChats(rooms)
        assertThat(roomIds).containsExactly(RoomId("!koval"), RoomId("!group"), RoomId("!room"))
        assertThat(userIds).containsExactly(koval.userId)
    }

    @Test
    fun `the matching chats are the chat results' own filter`() {
        assertThat(chatResultsFilter("olena")).isEqualTo(RoomListFilter.all(RoomListFilter.Joined, RoomListFilter.NormalizedMatchRoomName("olena")))
        assertThat(chatResultsFilter(" ")).isEqualTo(RoomListFilter.None)
    }

    @Test
    fun `the room list's direct chats are known by their person`() {
        val rooms = listOf(
            aRoomSummary(roomId = RoomId("!koval"), isDirect = true, heroes = listOf(koval)),
            aRoomSummary(
                roomId = RoomId("!invite"),
                isDirect = true,
                currentUserMembership = CurrentUserMembership.INVITED,
                inviter = aRoomMember(userId = melnyk.userId),
            ),
            // Not a chat with one person
            aRoomSummary(roomId = RoomId("!group"), isDirect = true, heroes = listOf(koval, melnyk)),
            aRoomSummary(roomId = RoomId("!room"), isDirect = false, heroes = listOf(koval)),
            // The first one wins
            aRoomSummary(roomId = RoomId("!koval2"), isDirect = true, heroes = listOf(koval)),
        )
        assertThat(directChats(rooms)).containsExactly(koval.userId, RoomId("!koval"), melnyk.userId, RoomId("!invite"))
    }

    @Test
    fun `a person reads by their handle without the server`() {
        assertThat(SearchPerson(koval, null).handle).isEqualTo("@olena.k")
        assertThat(SearchPerson(MatrixUser(UserId("@nameless:spiral.md")), null).title).isEqualTo("@nameless")
        assertThat(SearchPerson(koval, null).title).isEqualTo("Olena Koval")
    }

    private fun PeopleSection.people() = (this as? PeopleSection.People)?.people.orEmpty()
}
