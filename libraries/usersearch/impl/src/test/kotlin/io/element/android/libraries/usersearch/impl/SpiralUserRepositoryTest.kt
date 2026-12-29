/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.impl

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.usersearch.api.UserListDataSource
import io.element.android.libraries.usersearch.api.UserSearchResult
import io.element.android.libraries.usersearch.api.UserSearchResultState
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralUserRepositoryTest {
    private val alice = MatrixUser(UserId("@alice:spiral.md"), "Alice")
    private val alicia = MatrixUser(UserId("@alicia:spiral.md"), "Alicia")
    private val agent = MatrixUser(UserId("@agent-alice:spiral.md"), "Alice's agent")
    private val foreign = MatrixUser(UserId("@telegrambot:other.org"), "A person elsewhere")

    /** What Rust answers for these ids; anyone else is a person. */
    private val kinds = accountKinds(
        agent.userId.value to SpiralAccountKind.AGENT,
        "@Assistant-Olena:SPIRAL.MD" to SpiralAccountKind.ASSISTANT,
        "@telegram_123:spiral.md" to SpiralAccountKind.BRIDGE,
        "@spiral:spiral.md" to SpiralAccountKind.SERVICE,
        "@_lk_jwt_service:spiral.md" to SpiralAccountKind.SERVICE,
    )

    @Test
    fun `who is a person is Rust's answer, whatever the id looks like`() = runTest {
        val puppet = MatrixUser(UserId("@olena:spiral.md"), "Olena on Telegram")
        val person = MatrixUser(UserId("@telegram_fan:spiral.md"), "A person")
        val rust = accountKinds(puppet.userId.value to SpiralAccountKind.BRIDGE)
        assertThat(last(RecordingDataSource(found = listOf(puppet, person)), "olena", rust)).isEqualTo(state(person))
        val typed = RecordingDataSource(known = listOf(puppet))
        assertThat(last(typed, puppet.userId.value, rust)).isEqualTo(state())
        assertThat(typed.searches + typed.profiles).isEmpty()
        assertThat(last(RecordingDataSource(known = listOf(person)), person.userId.value, rust)).isEqualTo(state(person))
    }

    @Test
    fun `a name finds people only`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(agent, alice, MatrixUser(UserId("@spiral:spiral.md")), foreign, me()))
        assertThat(last(dataSource, "alice")).isEqualTo(state(alice, foreign))
        assertThat(dataSource.searches).containsExactly("alice")
        assertThat(dataSource.profiles).isEmpty()
    }

    @Test
    fun `a service account's full id is not looked up and has no row`() = runTest {
        listOf("@agent-alice:spiral.md", "@Assistant-Olena:SPIRAL.MD", " @telegram_123:spiral.md ", "@spiral:spiral.md").forEach { id ->
            val dataSource = RecordingDataSource(found = listOf(agent), known = listOf(agent))
            createRepository(dataSource).search(id).test {
                assertThat(awaitItem()).isEqualTo(state())
                awaitComplete()
            }
            assertThat(dataSource.searches + dataSource.profiles).isEmpty()
        }
    }

    @Test
    fun `a person's full id has its row, also without a profile`() = runTest {
        assertThat(last(RecordingDataSource(known = listOf(alice)), "@alice:spiral.md")).isEqualTo(state(alice))
        assertThat(last(RecordingDataSource(), "@nobody:spiral.md"))
            .isEqualTo(UserSearchResultState(listOf(UserSearchResult(MatrixUser(UserId("@nobody:spiral.md")), isUnresolved = true)), isSearching = false))
        // Not our server's, so not our service account
        assertThat(last(RecordingDataSource(known = listOf(foreign)), "@telegrambot:other.org")).isEqualTo(state(foreign))
    }

    @Test
    fun `a handle is our server's, in lower case, before what the directory has`() = runTest {
        listOf("@alice", "@Alice", "  @ALICE ").forEach { handle ->
            val dataSource = RecordingDataSource(found = listOf(alicia, alice, agent, me()), known = listOf(alice))
            createRepository(dataSource).search(handle).test {
                assertThat(awaitItem()).isEqualTo(UserSearchResultState(emptyList(), isSearching = true))
                assertThat(awaitItem()).isEqualTo(state(alice, alicia))
                awaitComplete()
            }
            assertThat(dataSource.profiles).containsExactly(UserId("@alice:spiral.md"))
            assertThat(dataSource.searches).containsExactly(handle.trim())
        }
    }

    @Test
    fun `a handle that nobody has shows nobody`() = runTest {
        assertThat(last(RecordingDataSource(), "@nobody")).isEqualTo(state())
    }

    @Test
    fun `a short handle asks only for its profile`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(alicia), known = listOf(MatrixUser(UserId("@a:spiral.md"))))
        assertThat(last(dataSource, "@a")).isEqualTo(state(MatrixUser(UserId("@a:spiral.md"))))
        assertThat(dataSource.searches).isEmpty()
    }

    @Test
    fun `one's own handle and a service account's are not looked up`() = runTest {
        listOf("@me", "@agent-alice", "@_lk_jwt_service").forEach { handle ->
            val dataSource = RecordingDataSource(known = listOf(agent, me()))
            assertThat(last(dataSource, handle)).isEqualTo(state())
            assertThat(dataSource.profiles).isEmpty()
        }
    }

    @Test
    fun `what is no handle is a name`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(alice))
        assertThat(last(dataSource, "@al ice")).isEqualTo(state(alice))
        assertThat(dataSource.searches).containsExactly("@al ice")
        assertThat(dataSource.profiles).isEmpty()
    }

    private fun me() = MatrixUser(sessionId)

    private fun state(vararg users: MatrixUser) = UserSearchResultState(users.map { UserSearchResult(it) }, isSearching = false)

    private suspend fun last(
        dataSource: RecordingDataSource,
        query: String,
        accountKind: (String) -> SpiralAccountKind = kinds,
    ): UserSearchResultState {
        var last: UserSearchResultState? = null
        createRepository(dataSource, accountKind).search(query).collect { last = it }
        return last!!
    }

    private fun createRepository(dataSource: UserListDataSource, accountKind: (String) -> SpiralAccountKind = kinds): SpiralUserRepository {
        val client = FakeMatrixClient(sessionId, spiral = FakeSpiralClient(accountKindResult = accountKind))
        return SpiralUserRepository(client, MatrixUserRepository(client, dataSource), SpiralPeopleDirectory(client, dataSource))
    }

    private val sessionId = SessionId("@me:spiral.md")

    private class RecordingDataSource(
        private val found: List<MatrixUser> = emptyList(),
        private val known: List<MatrixUser> = emptyList(),
    ) : UserListDataSource {
        val searches = mutableListOf<String>()
        val profiles = mutableListOf<UserId>()

        override suspend fun search(query: String, count: Long): List<MatrixUser> {
            searches += query
            return found
        }

        override suspend fun getProfile(userId: UserId): MatrixUser? {
            profiles += userId
            return known.find { it.userId == userId }
        }
    }
}
