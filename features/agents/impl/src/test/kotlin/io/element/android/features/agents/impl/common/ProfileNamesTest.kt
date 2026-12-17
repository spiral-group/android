/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agents.impl.common

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ProfileNamesTest {
    private val gate = CompletableDeferred<Unit>()
    private var running = 0
    private var mostAtOnce = 0
    private val reads = mutableListOf<String>()
    private val client = object : MatrixClient by FakeMatrixClient() {
        override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
            reads += userId.value
            running++
            mostAtOnce = maxOf(mostAtOnce, running)
            gate.await()
            running--
            return if (userId.value.startsWith("@nameless")) {
                Result.failure(IllegalStateException("no profile"))
            } else {
                Result.success(MatrixUser(userId, displayName = userId.value.removePrefix("@").substringBefore(':')))
            }
        }
    }

    @Test
    fun `at most four at once, each once, and a screen that asks for others meanwhile takes none back`() = runTest {
        val names = ProfileNames(client, sessionCoroutineScope = backgroundScope)
        val first = (1..6).map { "@p$it:spiral.md" }
        names.request(first)
        runCurrent()
        assertThat(mostAtOnce).isEqualTo(ProfileNames.MAX_READS)
        // The set changes mid-read: the first ones are still read
        names.request(listOf("@p1:spiral.md", "@other:spiral.md", "@nameless:spiral.md", "not an id"))
        runCurrent()
        assertThat(names.names.value["@p6:spiral.md"]).isEqualTo(ProfileName.Reading)
        assertThat(names.names.value["not an id"]).isEqualTo(ProfileName.None)
        gate.complete(Unit)
        runCurrent()
        assertThat(mostAtOnce).isEqualTo(ProfileNames.MAX_READS)
        assertThat(names.names.value["@p6:spiral.md"]).isEqualTo(ProfileName.Name("p6"))
        assertThat(names.names.value["@other:spiral.md"]).isEqualTo(ProfileName.Name("other"))
        // A failed read leaves the MXID
        assertThat(names.names.value["@nameless:spiral.md"]).isEqualTo(ProfileName.None)
        assertThat(names.names.value.values).doesNotContain(ProfileName.Reading)
        assertThat(reads).containsNoDuplicates()
        assertThat(reads).hasSize(8)
    }

    @Test
    fun `a failed read is tried again when a later opening asks, and only then`() = runTest {
        var isOffline = true
        var tries = 0
        val flaky = object : MatrixClient by FakeMatrixClient() {
            override suspend fun getProfile(userId: UserId): Result<MatrixUser> {
                tries++
                return if (isOffline) Result.failure(IllegalStateException("offline")) else Result.success(MatrixUser(userId, displayName = "Olena"))
            }
        }
        val names = ProfileNames(flaky, sessionCoroutineScope = backgroundScope)
        val olena = "@olena:spiral.md"
        names.request(listOf(olena), retry = listOf(olena))
        runCurrent()
        assertThat(names.names.value[olena]).isEqualTo(ProfileName.None)
        isOffline = false
        // The same opening asks again, for a list that changed: no retry, no loop
        names.request(listOf(olena))
        runCurrent()
        assertThat(tries).isEqualTo(1)
        // A later opening
        names.request(listOf(olena), retry = listOf(olena))
        runCurrent()
        assertThat(names.names.value[olena]).isEqualTo(ProfileName.Name("Olena"))
        assertThat(tries).isEqualTo(2)
        // Read: a later opening reads nothing more
        names.request(listOf(olena), retry = listOf(olena))
        runCurrent()
        assertThat(tries).isEqualTo(2)
    }
}
