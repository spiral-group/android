/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.element.android.features.home.impl.spiral.people

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ChatsPeopleFinderTest {
    private val olena = MatrixUser(UserId("@olena.m:spiral.md"), "Olena Melnyk")
    private val koval = MatrixUser(UserId("@olena.k:spiral.md"), "Olena Koval")

    @Test
    fun `two characters after the sigil search`() {
        assertThat(directoryQuery("ol")).isEqualTo("ol")
        assertThat(directoryQuery("@ol")).isEqualTo("@ol")
        assertThat(directoryQuery("  olena ")).isEqualTo("olena")
        assertThat(directoryQuery("@o")).isNull()
        assertThat(directoryQuery("о")).isNull()
        assertThat(directoryQuery("ол")).isEqualTo("ол")
        // Characters as a person sees them, as iOS counts: a flag, a skin tone, a family, a letter and its accent are one each
        listOf("🇺🇦", "@🇺🇦", "👍🏽", "👨‍👩‍👧", "e\u0301").forEach { assertThat(directoryQuery(it)).isNull() }
        assertThat(directoryQuery("🇺🇦🇺🇦")).isEqualTo("🇺🇦🇺🇦")
        assertThat(directoryQuery("e\u0301e\u0301")).isEqualTo("e\u0301e\u0301")
    }

    @Test
    fun `a query too short searches nobody`() = runTest {
        listOf("", "o", "@o", " o ", "@").forEach { query ->
            val directory = Directory()
            val finder = finder(directory)
            finder.search(query)
            drain()
            assertThat(directory.queries).isEmpty()
            assertThat(finder.people.value).isEqualTo(ChatsPeople())
        }
    }

    @Test
    fun `the directory is asked 300 ms after typing settles, once`() = runTest {
        val directory = Directory { listOf(olena) }
        val finder = finder(directory)
        finder.search("ol")
        advanceTimeBy(200.milliseconds)
        finder.search("olena")
        advanceTimeBy(299.milliseconds)
        runCurrent()
        assertThat(directory.queries).isEmpty()
        assertThat(finder.people.value.isLoading).isTrue()
        advanceTimeBy(2.milliseconds)
        assertThat(directory.queries).containsExactly("olena")
        assertThat(finder.people.value).isEqualTo(ChatsPeople(query = "olena", results = persistentListOf(olena), resultsText = "olena", hasAnswered = true))
    }

    @Test
    fun `an answer within 250 ms of the request shows no placeholder at any moment`() = runTest {
        val directory = Directory {
            delay(249.milliseconds)
            emptyList()
        }
        val finder = finder(directory)
        val seen = record(finder)
        finder.search("olena")
        drain()
        assertThat(seen.any { it.isPlaceholderDue }).isFalse()
        assertThat(finder.people.value.hasAnswered).isTrue()
    }

    @Test
    fun `a late answer gets its placeholder 250 ms after the debounce, not after the keystroke`() = runTest {
        val answer = CompletableDeferred<List<MatrixUser>>()
        val finder = finder(Directory { answer.await() })
        finder.search("olena")
        advanceTimeBy(300.milliseconds + 249.milliseconds)
        runCurrent()
        assertThat(finder.people.value.isPlaceholderDue).isFalse()
        advanceTimeBy(2.milliseconds)
        assertThat(finder.people.value.isPlaceholderDue).isTrue()
        answer.complete(listOf(olena))
        runCurrent()
        assertThat(finder.people.value.isPlaceholderDue).isFalse()
        assertThat(finder.people.value.results).containsExactly(olena)
    }

    @Test
    fun `typing faster than the debounce shows no placeholder, and once shown it stays until an answer`() = runTest {
        val answer = CompletableDeferred<List<MatrixUser>>()
        val finder = finder(Directory { answer.await() })
        val seen = record(finder)
        finder.search("ol")
        advanceTimeBy(280.milliseconds)
        finder.search("ole")
        advanceTimeBy(280.milliseconds)
        finder.search("olen")
        runCurrent()
        assertThat(seen.any { it.isPlaceholderDue }).isFalse()
        advanceTimeBy(300.milliseconds + 251.milliseconds)
        assertThat(finder.people.value.isPlaceholderDue).isTrue()
        // More typing keeps it: no frame without it until the answer
        seen.clear()
        finder.search("olena")
        advanceTimeBy(100.milliseconds)
        finder.search("olena, i")
        advanceTimeBy(1.seconds)
        assertThat(seen.all { it.isPlaceholderDue }).isTrue()
        answer.complete(emptyList())
        runCurrent()
        assertThat(finder.people.value.isPlaceholderDue).isFalse()
    }

    @Test
    fun `after an answer with nobody, typing on neither shows nor hides anything`() = runTest {
        val finder = finder(Directory {
            delay(2.seconds)
            emptyList()
        })
        finder.search("olenx")
        drain()
        assertThat(finder.people.value.hasAnswered).isTrue()
        val seen = record(finder)
        finder.search("olenxa")
        drain()
        assertThat(seen.none { it.isPlaceholderDue || it.results.isNotEmpty() }).isTrue()
    }

    @Test
    fun `the people shown stay until a newer answer replaces them`() = runTest {
        val finder = finder(Directory { query ->
            delay(1.seconds)
            if (query == "olena") listOf(olena, koval) else listOf(koval)
        })
        finder.search("olena")
        drain()
        finder.search("olena k")
        advanceTimeBy(1.seconds)
        assertThat(finder.people.value.results).containsExactly(olena, koval).inOrder()
        assertThat(finder.people.value.resultsText).isEqualTo("olena")
        drain()
        assertThat(finder.people.value.results).containsExactly(koval)
        assertThat(finder.people.value.resultsText).isEqualTo("olena k")
    }

    @Test
    fun `a space typed while the directory answers is in the text its people answer, and asks nothing`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val directory = Directory {
            answer.await()
            listOf(olena)
        }
        val finder = finder(directory)
        finder.search("olena")
        drain()
        finder.search("olena ")
        answer.complete(Unit)
        drain()
        assertThat(finder.people.value.results).containsExactly(olena)
        assertThat(finder.people.value.resultsText).isEqualTo("olena ")
        assertThat(directory.queries).containsExactly("olena")
    }

    @Test
    fun `an answer to an older query is dropped, also when the request didn't stop for it`() = runTest {
        val older = CompletableDeferred<Unit>()
        val finder = finder(
            Directory { query ->
                if (query == "olena") withContext(NonCancellable) { older.await() }
                if (query == "olena") listOf(koval) else listOf(olena)
            },
            debounce = Duration.ZERO,
        )
        finder.search("olena")
        runCurrent()
        finder.search("olena m")
        runCurrent()
        assertThat(finder.people.value.results).containsExactly(olena)
        older.complete(Unit)
        drain()
        assertThat(finder.people.value.query).isEqualTo("olena m")
        assertThat(finder.people.value.results).containsExactly(olena)
    }

    @Test
    fun `a failed search leaves nobody, and no placeholder after it`() = runTest {
        val finder = finder(Directory { error("offline") })
        finder.search("olena")
        drain()
        assertThat(finder.people.value).isEqualTo(ChatsPeople(query = "olena", resultsText = "olena", hasAnswered = true))
    }

    @Test
    fun `clearing the query clears the people at once`() = runTest {
        val finder = finder(Directory { listOf(olena) })
        finder.search("olena")
        drain()
        finder.search("o")
        assertThat(finder.people.value).isEqualTo(ChatsPeople())
    }

    /** The finder runs in the background scope, which advanceUntilIdle leaves alone. */
    private fun TestScope.drain() {
        advanceTimeBy(1.minutes)
        runCurrent()
    }

    private fun TestScope.finder(directory: Directory, debounce: Duration = PEOPLE_SEARCH_DEBOUNCE) =
        ChatsPeopleFinder(backgroundScope, directory::search, debounce = debounce)

    /** Every state the finder goes through. */
    private fun TestScope.record(finder: ChatsPeopleFinder): MutableList<ChatsPeople> {
        val seen = mutableListOf<ChatsPeople>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { finder.people.collect { seen += it } }
        runCurrent()
        return seen
    }

    private class Directory(private val answer: suspend (String) -> List<MatrixUser> = { emptyList() }) {
        val queries = mutableListOf<String>()

        suspend fun search(query: String): List<MatrixUser> {
            queries += query
            return answer(query)
        }
    }
}
