/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.usersearch.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.SpiralAccountKind
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.spiral.FakeSpiralClient
import io.element.android.libraries.matrix.test.spiral.accountKinds
import io.element.android.libraries.usersearch.api.UserListDataSource
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralPeopleDirectoryTest {
    private val me = MatrixUser(UserId("@me:spiral.md"), "Me")
    private val alice = MatrixUser(UserId("@alice:spiral.md"), "Alice")
    private val alicia = MatrixUser(UserId("@alicia:spiral.md"), "Alicia")
    private val agent = MatrixUser(UserId("@agent-alice:spiral.md"), "Alice's agent")
    private val assistant = MatrixUser(UserId("@assistant-alice:spiral.md"), "Alice's assistant")
    private val bridge = MatrixUser(UserId("@telegram_123:spiral.md"), "A puppet")
    private val official = MatrixUser(UserId("@spiral:spiral.md"), "Spiral")
    private val elsewhere = MatrixUser(UserId("@telegrambot:other.org"), "A person elsewhere")

    /** What Rust answers for these ids; anyone else is a person. */
    private val kinds = accountKinds(
        agent.userId.value to SpiralAccountKind.AGENT,
        assistant.userId.value to SpiralAccountKind.ASSISTANT,
        "@Assistant-Olena:SPIRAL.MD" to SpiralAccountKind.ASSISTANT,
        bridge.userId.value to SpiralAccountKind.BRIDGE,
        official.userId.value to SpiralAccountKind.SERVICE,
    )

    @Test
    fun `who is a person is Rust's answer, whatever the id looks like`() = runTest {
        val puppet = MatrixUser(UserId("@olena:spiral.md"), "Olena on Telegram")
        val person = MatrixUser(UserId("@telegram_fan:spiral.md"), "A person")
        val rust = accountKinds(puppet.userId.value to SpiralAccountKind.BRIDGE)
        val dataSource = RecordingDataSource(found = listOf(puppet, person), known = listOf(puppet, person))
        assertThat(directory(dataSource, rust).findPeople("olena")).containsExactly(person)
        assertThat(directory(dataSource, rust).findPeople(puppet.userId.value)).isEmpty()
        assertThat(directory(dataSource, rust).findPeople(person.userId.value)).containsExactly(person)
    }

    @Test
    fun `plain words find people only, never yourself`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(me, agent, alice, assistant, bridge, official, elsewhere))
        assertThat(directory(dataSource).findPeople(" al ")).containsExactly(alice, elsewhere).inOrder()
        assertThat(dataSource.searches).containsExactly("al")
        assertThat(dataSource.profiles).isEmpty()
    }

    @Test
    fun `a handle is our server's, in lower case, before what the directory has`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(alicia, alice, agent, me), known = listOf(alice))
        assertThat(directory(dataSource).findPeople("@Alice")).containsExactly(alice, alicia).inOrder()
        assertThat(dataSource.profiles).containsExactly(alice.userId)
    }

    @Test
    fun `a handle that nobody has shows nobody`() = runTest {
        assertThat(directory(RecordingDataSource()).findPeople("@nobody")).isEmpty()
    }

    @Test
    fun `an agent's handle is not looked up`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(agent), known = listOf(agent))
        assertThat(directory(dataSource).findPeople("@agent-alice")).isEmpty()
        assertThat(dataSource.profiles).isEmpty()
    }

    @Test
    fun `a service account's full id is not looked up at all`() = runTest {
        listOf("@agent-alice:spiral.md", "@Assistant-Olena:SPIRAL.MD", "@telegram_123:spiral.md", "@spiral:spiral.md").forEach { id ->
            val dataSource = RecordingDataSource(found = listOf(agent), known = listOf(agent))
            assertThat(directory(dataSource).findPeople(id)).isEmpty()
            assertThat(dataSource.searches + dataSource.profiles).isEmpty()
        }
    }

    @Test
    fun `a person's full id has its row, also without a profile`() = runTest {
        assertThat(directory(RecordingDataSource(known = listOf(alice))).findPeople("@alice:spiral.md")).containsExactly(alice)
        assertThat(directory(RecordingDataSource()).findPeople("@nobody:spiral.md")).containsExactly(MatrixUser(UserId("@nobody:spiral.md")))
    }

    @Test
    fun `below the minimum only the typed id is looked up, as Start chat's handles`() = runTest {
        val dataSource = RecordingDataSource(found = listOf(alicia), known = listOf(alice))
        assertThat(directory(dataSource).findPeople("@al", minimumSearchLength = 4)).isEmpty()
        assertThat(directory(dataSource).findPeople("@alice", minimumSearchLength = 4)).containsExactly(alice, alicia).inOrder()
        assertThat(dataSource.searches).containsExactly("@alice")
    }

    @Test
    fun `your own id finds nobody`() = runTest {
        assertThat(directory(RecordingDataSource(found = listOf(me), known = listOf(me))).findPeople("@me:spiral.md")).isEmpty()
        assertThat(directory(RecordingDataSource(found = listOf(me), known = listOf(me))).findPeople("@me")).isEmpty()
    }

    private fun directory(dataSource: UserListDataSource, accountKind: (String) -> SpiralAccountKind = kinds) = SpiralPeopleDirectory(
        FakeMatrixClient(sessionId = SessionId(me.userId.value), spiral = FakeSpiralClient(accountKindResult = accountKind)),
        dataSource,
    )

    private class RecordingDataSource(
        private val found: List<MatrixUser> = emptyList(),
        private val known: List<MatrixUser> = emptyList(),
    ) : UserListDataSource {
        val searches = mutableListOf<String>()
        val profiles = mutableListOf<UserId>()

        override suspend fun search(query: String, count: Long): List<MatrixUser> {
            searches += query
            return found.take(count.toInt())
        }

        override suspend fun getProfile(userId: UserId): MatrixUser? {
            profiles += userId
            return known.find { it.userId == userId }
        }
    }
}
