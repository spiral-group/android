/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callstab.impl.aCallRowState
import io.element.android.libraries.matrix.api.core.EventId
import kotlinx.collections.immutable.toImmutableList
import org.junit.Test

class CallTapGuardTest {
    private var now = 10_000L
    private val guard = CallTapGuard { now }

    /** Each a row's calls, newest first: its ID is the last one's. */
    private fun rows(vararg rows: String) = guard.onRows(
        rows.map { calls ->
            val ids = calls.split(" ").map { EventId("$$it") }
            aCallRowState().copy(id = ids.last(), callIds = ids.toImmutableList())
        }
    )

    @Test
    fun `a tap calls, a second one right after it doesn't, a later one does`() {
        rows("a", "b")
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
        now += 200
        assertThat(guard.allowsCall(isScrolling = false)).isFalse()
        assertThat(guard.allowsNamedCall()).isFalse()
        now += SECOND_TAP_MILLIS
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
    }

    @Test
    fun `a tap on a list that scrolls doesn't call, and holds back no other`() {
        rows("a")
        assertThat(guard.allowsCall(isScrolling = true)).isFalse()
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
    }

    @Test
    fun `a tap right after a row came on top or went doesn't call`() {
        rows("a", "b")
        now += 5_000
        rows("new", "a", "b")
        now += 100
        assertThat(guard.allowsCall(isScrolling = false)).isFalse()
        now += MOVED_ROWS_MILLIS
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
        now += 5_000
        rows("new", "b")
        assertThat(guard.allowsCall(isScrolling = false)).isFalse()
    }

    @Test
    fun `the first rows, the same rows and older ones under them move nothing`() {
        rows("a", "b")
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
        now += 5_000
        rows("a", "b")
        rows("a", "b", "older")
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
    }

    @Test
    fun `a row that a new call or an older one joins stands where it stood`() {
        rows("a", "b")
        rows("new a", "b")
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
        now += 5_000
        // Read from the server under the finger: the row has another ID, and the same calls on top
        rows("new a", "b older")
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
    }

    @Test
    fun `another filter's rows are other rows`() {
        rows("a", "b")
        rows("b")
        assertThat(guard.allowsCall(isScrolling = false)).isFalse()
    }

    @Test
    fun `whoever comes over the calls of a search moves them, and the same people don't`() {
        val calls = listOf(aCallRowState(1))
        guard.onRows(calls, above = listOf("@olena"))
        guard.onRows(calls.toList(), above = listOf("@olena"))
        assertThat(guard.allowsCall(isScrolling = false)).isTrue()
        now += 5_000
        guard.onRows(calls, above = listOf("@olena", "@taras"))
        assertThat(guard.allowsCall(isScrolling = false)).isFalse()
    }

    @Test
    fun `a call chosen by its name isn't held back by rows that moved`() {
        rows("a")
        rows("new", "a")
        assertThat(guard.allowsNamedCall()).isTrue()
    }
}
