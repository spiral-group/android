/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.InviteResponse
import io.element.android.libraries.agentplatform.api.model.JoinedResponse
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spirallinks.SpiralLinks
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.time.Instant

/** The rules of an invitation without a limit (1.0.1): its circles, its one number, and its list in pages. */
class JoinedPeopleTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val people = List(12) { MatrixUser(UserId("@p$it:spiral.md"), "Person $it") }

    @Test
    fun `the way to invite comes first, then at most the nine newest, never a free or a taken seat`() {
        assertThat(InviteSeats.unlimited(used = 0, newest = emptyList())).containsExactly(InviteSeat.Invite)
        assertThat(InviteSeats.unlimited(used = 7, newest = people.take(2)))
            .containsExactly(InviteSeat.Invite, InviteSeat.Joined(people[0]), InviteSeat.Joined(people[1]))
            .inOrder()
        assertThat(InviteSeats.unlimited(used = 128, newest = people))
            .containsExactlyElementsIn(listOf(InviteSeat.Invite) + people.take(9).map { InviteSeat.Joined(it) })
            .inOrder()
    }

    @Test
    fun `while who came is read, as many circles as there will be hold their place, ten at most`() {
        assertThat(InviteSeats.unlimited(used = 3, newest = null))
            .containsExactly(InviteSeat.Invite, InviteSeat.Loading(0), InviteSeat.Loading(1), InviteSeat.Loading(2))
            .inOrder()
        assertThat(InviteSeats.unlimited(used = 128, newest = null)).hasSize(InviteSeats.WHILE_LOADING)
        // A person whose profile is out keeps their place among the others
        assertThat(InviteSeats.unlimited(used = 3, newest = listOf(people[0], null, people[2])))
            .containsExactly(InviteSeat.Invite, InviteSeat.Joined(people[0]), InviteSeat.Loading(1), InviteSeat.Joined(people[2]))
            .inOrder()
    }

    @Test
    fun `an unlimited link is never exhausted, whatever its seats say`() {
        assertThat(InviteLink("u", used = 128, maxUses = 10, isUnlimited = true).isExhausted).isFalse()
        assertThat(InviteLink("u", used = 128, maxUses = 128, isUnlimited = true).isExhausted).isFalse()
        assertThat(InviteLink("u", used = 128, maxUses = 10).isExhausted).isTrue()
    }

    @Test
    fun `a server that says nothing of limits has ordinary links, and its list is read`() {
        val links = SpiralLinks("spiral.md")
        val invite = """{"token":"Qz8Hf72Kd91","url":"https://spiral.md/join/Qz8Hf72Kd91","max_uses":10,"used":2"""
        assertThat(json.decodeFromString<InviteResponse>("$invite}").toLink(links)!!.isUnlimited).isFalse()
        assertThat(json.decodeFromString<InviteResponse>("""$invite,"unlimited":false}""").toLink(links)!!.isUnlimited).isFalse()
        assertThat(json.decodeFromString<InviteResponse>("""$invite,"unlimited":true}""").toLink(links)!!.isUnlimited).isTrue()
        val joined = json.decodeFromString<JoinedResponse>("""{"joined":[{"user_id":"@p0:spiral.md","joined_at":"2026-12-24T10:00:00Z"}]}""").toJoinedPeople()
        assertThat(joined.people.map { it.userId.value }).containsExactly("@p0:spiral.md")
        assertThat(joined.total).isNull()
    }

    @Test
    fun `a page goes under the list, each person once, in the place they had, and the newest count wins`() {
        // Somebody new came between the two reads: p1 has moved on to the second page
        val list = page("p0", "p1", total = 4, next = "a").followedBy(page("p1", "p2", "p3", "p3", total = 5, next = null))
        assertThat(list.people.map { it.userId.value }).containsExactly("@p0:spiral.md", "@p1:spiral.md", "@p2:spiral.md", "@p3:spiral.md").inOrder()
        assertThat(list.total).isEqualTo(5)
        assertThat(list.nextCursor).isNull()
    }

    @Test
    fun `the number is the server's until the last page, then the list's own length`() {
        assertThat(page("p0", "p1", total = 4, next = "a").shownTotal).isEqualTo(4)
        assertThat(page("p0", "p1", total = 1, next = "a").shownTotal).isEqualTo(2)
        // Somebody came while the person scrolled: they aren't in the list yet
        assertThat(page("p0", "p1", total = 4, next = "a").followedBy(page("p2", "p3", total = 5, next = null)).shownTotal).isEqualTo(4)
    }

    @Test
    fun `a page that points at itself is the last one`() {
        assertThat(page("p0", total = 2, next = "a").followedBy(page("p1", total = 2, next = "a")).nextCursor).isNull()
        assertThat(page("p0", total = 2, next = "a").followedBy(page("p1", total = 2, next = "b")).nextCursor).isEqualTo("b")
    }

    private fun page(vararg names: String, total: Int, next: String?) = JoinedPeople(
        people = names.map { JoinedPerson(UserId("@$it:spiral.md"), Instant.fromEpochSeconds(0)) }.toImmutableList(),
        total = total,
        nextCursor = next,
    )
}
