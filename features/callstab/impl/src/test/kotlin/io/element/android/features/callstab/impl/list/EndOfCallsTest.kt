/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EndOfCallsTest {
    private val end = EndOfCalls()
    private var asked = 0

    private fun at(row: Int, isScrolling: Boolean, offset: Int = 0, hasMoreAtEnd: Boolean = row >= END, isPushed: Boolean = false) {
        if (end.asksAt(ListMoment(isScrolling, row, offset, hasMoreAtEnd, isPushed))) asked++
    }

    private fun scroll(vararg rows: Int) {
        rows.forEach { at(it, isScrolling = true) }
        at(rows.last(), isScrolling = false)
    }

    @Test
    fun `a scroll that comes to the end asks once, however far it goes on, and the next one again`() {
        at(0, isScrolling = false)
        scroll(0, 10, END, END + 1, END + 2)
        assertThat(asked).isEqualTo(1)
        scroll(END + 2, END + 3)
        assertThat(asked).isEqualTo(2)
    }

    @Test
    fun `it asks where it comes to rest, also with its last step`() {
        at(0, isScrolling = false)
        at(0, isScrolling = true)
        at(END, isScrolling = false)
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `back up from the end, by hand or to the top, asks for nothing`() {
        at(END + 5, isScrolling = false)
        scroll(END + 5, END + 4, END + 1)
        scroll(END + 1, END, 10, 0)
        assertThat(asked).isEqualTo(0)
        // Of one row too
        at(END, isScrolling = false, offset = 60)
        at(END, isScrolling = true, offset = 60)
        at(END, isScrolling = true, offset = 20)
        at(END, isScrolling = false, offset = 20)
        assertThat(asked).isEqualTo(0)
        // The same scroll turned towards the end
        at(END, isScrolling = true, offset = 20)
        at(END, isScrolling = true, offset = 0)
        at(END, isScrolling = true, offset = 30)
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `at the very end a drag that moves nothing asks when it is let go`() {
        at(END, isScrolling = false)
        at(END, isScrolling = true)
        at(END, isScrolling = true, isPushed = true)
        assertThat(asked).isEqualTo(0)
        at(END, isScrolling = false, isPushed = true)
        assertThat(asked).isEqualTo(1)
        // Not the same one once more, whatever comes after it
        at(END, isScrolling = false)
        assertThat(asked).isEqualTo(1)
    }

    @Test
    fun `near the end a pull down that only brings the chips back asks for nothing`() {
        at(END, isScrolling = false)
        at(END, isScrolling = true)
        at(END, isScrolling = false)
        assertThat(asked).isEqualTo(0)
    }

    /** Rows that came, or went, while nobody touches the list: its end comes into sight, or its place in the list changes. */
    @Test
    fun `a list that opens at its end, and one at rest whatever comes, ask for nothing`() {
        at(END, isScrolling = false)
        at(END, isScrolling = false, hasMoreAtEnd = false)
        at(END, isScrolling = false)
        at(END + 1, isScrolling = false)
        assertThat(asked).isEqualTo(0)
        // A scroll that ended before the end is over: what comes into sight afterwards isn't its doing
        scroll(END + 1, 3, 4)
        at(4, isScrolling = false, hasMoreAtEnd = true)
        at(5, isScrolling = false, hasMoreAtEnd = true)
        assertThat(asked).isEqualTo(0)
    }

    private companion object {
        const val END = 50
    }
}
