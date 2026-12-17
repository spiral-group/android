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
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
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

    private suspend fun last(dataSource: RecordingDataSource, query: String): UserSearchResultState {
        var last: UserSearchResultState? = null
        createRepository(dataSource).search(query).collect { last = it }
        return last!!
    }

    private fun createRepository(dataSource: UserListDataSource): SpiralUserRepository {
        val client = FakeMatrixClient(sessionId)
        return SpiralUserRepository(client, dataSource, MatrixUserRepository(client, dataSource))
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
