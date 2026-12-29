/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.contactstab.impl.people

import app.cash.turbine.TurbineTestContext
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agents.api.AgentsRead
import io.element.android.libraries.agents.api.AgentsResource
import io.element.android.libraries.agents.api.model.AgentId
import io.element.android.libraries.agents.api.model.AgentKind
import io.element.android.libraries.agents.api.model.AgentLifecycle
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.agents.test.anAgentCard
import io.element.android.libraries.agents.test.anAgentSpace
import io.element.android.libraries.agents.test.someAgentSpaces
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.spiralcontacts.api.ContactMatch
import io.element.android.libraries.spiralcontacts.api.E164
import io.element.android.libraries.spiralcontacts.api.PhoneBookNames
import io.element.android.libraries.spiralcontacts.test.FakeContactMatchStore
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ContactsPeopleTest {
    private val olena = UserId("@olena:spiral.md")
    private val taras = UserId("@taras:spiral.md")
    private val iryna = UserId("@iryna:spiral.md")
    private val nova = UserId("@assistant-nova:spiral.md")
    private val rooms = FakeDynamicRoomList()
    private val agents = FakeAgentsStore()
    private var bookNames = mapOf<String, String>()
    private var profile: (UserId) -> Result<MatrixUser> = { Result.failure(IllegalStateException()) }

    private fun TestScope.people(store: FakeContactMatchStore = FakeContactMatchStore()) = ContactsPeople(
        client = object : MatrixClient by FakeMatrixClient(
            sessionId = A_SESSION_ID,
            roomListService = FakeRoomListService(allRooms = rooms),
            spiral = FakeSpiralClient(accountKindResult = { if ("assistant-" in it) SpiralAccountKind.ASSISTANT else SpiralAccountKind.PERSON }),
        ) {
            override suspend fun getProfile(userId: UserId): Result<MatrixUser> = profile(userId)
        },
        store = store,
        phoneBookNames = PhoneBookNames { keys -> Result.success(bookNames.filterKeys { it in keys }) },
        agentsStore = agents,
        dispatchers = testCoroutineDispatchers(),
        sessionCoroutineScope = backgroundScope,
    )

    private fun aStore(vararg matches: Pair<String, UserId>) = FakeContactMatchStore(
        mapOf(A_SESSION_ID to matches.mapIndexed { index, (key, userId) -> ContactMatch("id$index", key, E164("+38050123456$index"), userId) })
    )

    private fun aDirectChat(
        userId: UserId,
        name: String?,
        membership: CurrentUserMembership = CurrentUserMembership.JOINED,
        isDirect: Boolean = true,
        members: Long = 2,
    ) = aRoomSummary(
        aRoomInfo(
            id = RoomId("!${userId.value.hashCode()}:spiral.md"),
            isDm = isDirect,
            activeMembersCount = members,
            currentUserMembership = membership,
            heroes = listOf(MatrixUser(userId, name, "mxc://${userId.value.drop(1).substringBefore(':')}")),
        )
    )

    private suspend fun TurbineTestContext<ContactLists?>.await(isIt: (ContactLists) -> Boolean): ContactLists {
        while (true) awaitItem()?.let { if (isIt(it)) return it }
    }

    private fun List<ContactPerson>.shown() = map { it.name to it.handle }

    @Test
    fun `somebody in the phone book and in a chat shows once, among the found, with the book's name and their picture`() = runTest {
        bookNames = mapOf("k1" to "Olenka from work", "k2" to "Olena, home")
        rooms.summaries.value = listOf(aDirectChat(olena, "Olena K."), aDirectChat(taras, "Taras"))
        people(aStore("k1" to olena, "k2" to olena)).lists.test {
            val lists = await { it.chats.isNotEmpty() && it.found != null }
            assertThat(lists.found!!.shown()).containsExactly("Olena, home" to "@olena")
            assertThat(lists.found.single().avatar.url).isEqualTo("mxc://olena")
            assertThat(lists.found.single().searchedNames).containsExactly("Olena, home", "Olena K.", "@olena")
            assertThat(lists.chats.shown()).containsExactly("Taras" to "@taras")
        }
    }

    @Test
    fun `the chats are the direct ones one is in, with people, each person once, by name`() = runTest {
        rooms.summaries.value = listOf(
            aDirectChat(taras, "Taras"),
            aDirectChat(taras, "Taras"),
            aDirectChat(iryna, null),
            aDirectChat(olena, "olena"),
            aDirectChat(nova, "Nova"),
            aDirectChat(UserId("@left:spiral.md"), "Left", membership = CurrentUserMembership.LEFT),
            aDirectChat(UserId("@invited:spiral.md"), "Invited", membership = CurrentUserMembership.INVITED),
            aDirectChat(UserId("@group:spiral.md"), "Group", isDirect = false),
        )
        people().lists.test {
            val lists = await { it.chats.isNotEmpty() }
            assertThat(lists.chats.shown()).containsExactly(null to "@iryna", "olena" to "@olena", "Taras" to "@taras").inOrder()
            assertThat(lists.areChatsKnown).isFalse()
            rooms.loadingState.value = RoomList.LoadingState.Loaded(8)
            assertThat(await { it.areChatsKnown }.chats).isEqualTo(lists.chats)
        }
    }

    @Test
    fun `who left the chat or deleted their account isn't somebody one chats with`() = runTest {
        rooms.summaries.value = listOf(aDirectChat(taras, "Taras"), aDirectChat(olena, null, members = 1), aDirectChat(iryna, "Iryna", members = 0))
        people().lists.test {
            // Without a count nothing is known of who left
            assertThat(await { it.chats.isNotEmpty() }.chats.shown()).containsExactly("Iryna" to "@iryna", "Taras" to "@taras")
        }
    }

    @Test
    fun `one's own assistants come from the platform, archived ones don't, and a failed read shows none`() = runTest {
        val cards = listOf(
            anAgentCard(userId = nova, displayName = "Nova"),
            anAgentCard(
                id = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b02"),
                userId = UserId("@agent-shop:spiral.md"),
                displayName = "Shop",
                kind = AgentKind.Other
            ),
            anAgentCard(
                id = AgentId.of("01933f2a-7c2e-7b44-9a51-3f1e2d4c5b03"),
                userId = UserId("@agent-old:spiral.md"),
                displayName = "Old",
                lifecycle = AgentLifecycle.Archived
            ),
        )
        people().lists.test {
            assertThat(await { true }.assistants).isEmpty()
            agents.givenRead(AgentsResource.Spaces, AgentsRead.Loaded(someAgentSpaces(listOf(anAgentSpace(agents = cards))), isStale = false))
            val assistants = await { it.assistants.isNotEmpty() }.assistants
            assertThat(
                assistants.map { it.name to it.kind }
            ).containsExactly("Nova" to ContactPerson.Kind.Assistant, "Shop" to ContactPerson.Kind.Agent).inOrder()
        }
    }

    @Test
    fun `somebody found without a chat gets their picture once their row is seen, asked once, and again after a failure`() = runTest {
        var asked = 0
        val people = people(aStore("k1" to olena))
        people.lists.test {
            val before = await { it.found != null }.found!!.single()
            assertThat(before.name).isNull()
            assertThat(before.avatar.url).isNull()
            profile = {
                asked++
                Result.failure(IllegalStateException())
            }
            people.onSeen(olena)
            testScheduler.runCurrent()
            profile = {
                asked++
                Result.success(MatrixUser(it, "Olena", "mxc://new"))
            }
            repeat(3) { people.onSeen(olena) }
            val after = await { it.found!!.single().avatar.url != null }.found!!.single()
            assertThat(after.name).isEqualTo("Olena")
            assertThat(asked).isEqualTo(2)
        }
    }

    @Test
    fun `a contact renamed meanwhile has the new name on the next visit`() = runTest {
        bookNames = mapOf("k1" to "Olena")
        val people = people(aStore("k1" to olena))
        people.lists.test {
            assertThat(await { it.found != null }.found!!.single().name).isEqualTo("Olena")
            bookNames = mapOf("k1" to "Olena Koval")
            people.readNamesAgain()
            assertThat(await { it.found!!.single().name != "Olena" }.found!!.single().name).isEqualTo("Olena Koval")
        }
    }

    @Test
    fun `a store that can't be read is not an empty one`() = runTest {
        people(aStore("k1" to olena).apply { failReads = true }).lists.test {
            assertThat(await { true }.found).isNull()
        }
    }

    @Test
    fun `nothing of a person is printed`() {
        val person = ContactPerson(olena, "Olena", "Olena", AvatarData(olena.value, "Olena", size = AvatarSize.RoomListItem))
        val lists = ContactLists(persistentListOf(person), persistentListOf(person), persistentListOf(person), areChatsKnown = true)
        assertThat("$person $lists").doesNotContain("lena")
    }
}
