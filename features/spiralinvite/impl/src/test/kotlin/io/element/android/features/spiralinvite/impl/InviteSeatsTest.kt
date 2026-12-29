/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralinvite.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.agentplatform.api.model.InviteResponse
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.spirallinks.SpiralLinks
import org.junit.Test

/** A16-6 commit 1: W5 § 14's seats, and the link this build shares. */
class InviteSeatsTest {
    private val alice = MatrixUser(UserId("@alice:spiral.md"), "Alice")
    private val bohdan = MatrixUser(UserId("@bohdan:spiral.md"), "Bohdan")

    @Test
    fun `ten placeholder seats while the link is read, none after a failed read`() {
        assertThat(
            InviteSeats.seats(null, emptyList(), isLoading = true, isJoinedLoading = true)
        ).containsExactlyElementsIn(List(10) { InviteSeat.Loading(it) })
        assertThat(InviteSeats.seats(null, emptyList(), isLoading = false, isJoinedLoading = false)).isEmpty()
    }

    @Test
    fun `who came, then the taken seats the list doesn't name, the invite seat, then free ones`() {
        val seats = InviteSeats.seats(InviteLink("u", used = 3, maxUses = 10), listOf(alice, bohdan), isLoading = false, isJoinedLoading = false)
        assertThat(seats.take(4)).containsExactly(InviteSeat.Joined(alice), InviteSeat.Joined(bohdan), InviteSeat.Taken(0), InviteSeat.Invite).inOrder()
        assertThat(seats).hasSize(10)
        assertThat(seats.drop(4)).containsExactlyElementsIn((1..6).map { InviteSeat.Free(it) })
    }

    @Test
    fun `used more than joined while the list is read, those seats load`() {
        val seats = InviteSeats.seats(InviteLink("u", used = 2, maxUses = 10), emptyList(), isLoading = false, isJoinedLoading = true)
        assertThat(seats.take(3)).containsExactly(InviteSeat.Loading(0), InviteSeat.Loading(1), InviteSeat.Invite).inOrder()
    }

    @Test
    fun `an exhausted link has no invite seat, and never more seats than it has`() {
        val many = List(12) { MatrixUser(UserId("@p$it:spiral.md")) }
        val seats = InviteSeats.seats(InviteLink("u", used = 10, maxUses = 10), many, isLoading = false, isJoinedLoading = false)
        assertThat(seats).hasSize(10)
        assertThat(seats).doesNotContain(InviteSeat.Invite)
        assertThat(InviteLink("u", 10, 10).isExhausted).isTrue()
    }

    @Test
    fun `a limit put back after many came draws who the list names, and nobody nameless past ten places`() {
        val link = InviteLink("u", used = 128, maxUses = 128)
        val page = List(50) { MatrixUser(UserId("@p$it:spiral.md")) }
        fun seats(joined: List<MatrixUser>, isJoinedLoading: Boolean = false) = InviteSeats.seats(link, joined, isLoading = false, isJoinedLoading)
        assertThat(seats(page)).containsExactlyElementsIn(page.map { InviteSeat.Joined(it) }).inOrder()
        assertThat(seats(emptyList(), isJoinedLoading = true)).containsExactlyElementsIn(List(10) { InviteSeat.Loading(it) }).inOrder()
        assertThat(seats(emptyList())).containsExactlyElementsIn(List(10) { InviteSeat.Taken(it) }).inOrder()
        // Of 23 who came all but 8 are gone since
        val eight = InviteSeats.seats(InviteLink("u", used = 23, maxUses = 23), page.take(8), isLoading = false, isJoinedLoading = false)
        assertThat(eight).containsExactlyElementsIn(page.take(8).map { InviteSeat.Joined(it) } + listOf(InviteSeat.Taken(0), InviteSeat.Taken(1))).inOrder()
    }

    @Test
    fun `the shared link is the one this build makes, and must match the server's`() {
        val links = SpiralLinks("spiral.md")
        assertThat(InviteResponse(maxUses = 10, token = "Qz8Hf72Kd91", url = "https://spiral.md/join/Qz8Hf72Kd91", used = 1).toLink(links))
            .isEqualTo(InviteLink("https://spiral.md/join/Qz8Hf72Kd91", used = 1, maxUses = 10))
        // Another host or path than this build's: a failed read, never shared
        assertThat(InviteResponse(maxUses = 10, token = "Qz8Hf72Kd91", url = "https://evil.example/join/Qz8Hf72Kd91", used = 1).toLink(links)).isNull()
        // A token outside the grammar
        assertThat(InviteResponse(maxUses = 10, token = "../x?y", url = "https://spiral.md/join/../x?y", used = 1).toLink(links)).isNull()
    }

    @Test
    fun `a build whose server has the App Clip makes its link from the same token`() {
        val links = SpiralLinks("spiral.md", appClipBundleId = "com.veruslogistics.messenger.Clip")
        assertThat(InviteResponse(maxUses = 10, token = "Qz8Hf72Kd91", url = "https://spiral.md/join/Qz8Hf72Kd91", used = 1).toLink(links)?.appClipUrl)
            .isEqualTo("https://appclip.apple.com/id?p=com.veruslogistics.messenger.Clip&invite=Qz8Hf72Kd91")
    }
}
