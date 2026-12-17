/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralrules.people

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PeopleCountTest {
    /** A joined member: its id, and whether the room's member hint names it. */
    private data class Joined(val userId: String, val hinted: Boolean = false)

    private fun count(joined: List<Joined>?, joinedMembersCount: Long) = PeopleCount.of(joined, joinedMembersCount) { it.hinted }

    @Test
    fun `members the room's hint names are not people, everyone else is`() {
        val joined = listOf(
            Joined("@alice:spiral.md"),
            Joined("@bob:spiral.md"),
            Joined("@assistant-alice:spiral.md", hinted = true),
            Joined("@agent-acme-1:spiral.md", hinted = true),
            Joined("@bridge-bot:spiral.md", hinted = true),
        )
        assertThat(count(joined, joinedMembersCount = 5)).isEqualTo(2)
    }

    @Test
    fun `an agent the hint doesn't name is counted, as the room's name counts it`() {
        // An owner's chat with their agent is never hinted, nor an old room whose hint the agent couldn't write
        val joined = listOf(Joined("@alice:spiral.md"), Joined("@assistant-alice:spiral.md"))
        assertThat(count(joined, joinedMembersCount = 2)).isEqualTo(2)
    }

    @Test
    fun `members not read yet have no count, never the server's`() {
        assertThat(count(null, joinedMembersCount = 3)).isNull()
    }

    @Test
    fun `a list with less than half the joined members is not the room's yet`() {
        assertThat(count(listOf(Joined("@alice:spiral.md")), joinedMembersCount = 4)).isNull()
        assertThat(count(listOf(Joined("@alice:spiral.md"), Joined("@bob:spiral.md")), joinedMembersCount = 4)).isEqualTo(2)
    }

    @Test
    fun `a room of hinted members only counts no people`() {
        assertThat(count(listOf(Joined("@assistant-a:spiral.md", hinted = true)), joinedMembersCount = 1)).isEqualTo(0)
    }
}
