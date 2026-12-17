/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.typing.TypingNotificationState
import io.element.android.features.messages.impl.typing.TypingRoomMember
import io.element.android.features.messages.impl.typing.aTypingNotificationState
import io.element.android.features.messages.impl.typing.aTypingRoomMember
import io.element.android.libraries.spiralrules.presence.PresenceText
import org.junit.Test

/** W3 § 14: the header's second line. */
class HeaderLineTest {
    private val nobody = aTypingNotificationState()
    private val alice = aTypingRoomMember("Alice")
    private val bob = aTypingRoomMember("Bob")

    @Test
    fun `a group shows its members from one on, never 0`() {
        assertThat(HeaderLine.of(isDm = false, memberCount = 6, typing = nobody, isConnecting = false)).isEqualTo(HeaderLine.Members(6))
        assertThat(HeaderLine.of(isDm = false, memberCount = 1, typing = nobody, isConnecting = false)).isEqualTo(HeaderLine.Members(1))
        assertThat(HeaderLine.of(isDm = false, memberCount = 0, typing = nobody, isConnecting = false)).isEqualTo(HeaderLine.Empty)
    }

    @Test
    fun `a group whose members aren't read yet has an empty line`() {
        assertThat(HeaderLine.of(isDm = false, memberCount = null, typing = nobody, isConnecting = false)).isEqualTo(HeaderLine.Empty)
    }

    @Test
    fun `a DM has no line until its person's presence is known`() {
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = nobody, isConnecting = false)).isEqualTo(HeaderLine.Empty)
    }

    @Test
    fun `typing replaces the line - typing in a DM, names in a group`() {
        fun typing(isDm: Boolean, memberCount: Long, vararg who: TypingRoomMember) =
            HeaderLine.of(isDm = isDm, memberCount = memberCount, typing = aTypingNotificationState(who.toList()), isConnecting = false)
        assertThat(typing(isDm = true, memberCount = 2, alice)).isEqualTo(HeaderLine.TypingInDm)
        assertThat(typing(isDm = false, memberCount = 6, alice)).isEqualTo(HeaderLine.Typing(listOf("Alice")))
        assertThat(typing(isDm = true, memberCount = 3, alice, bob)).isEqualTo(HeaderLine.Typing(listOf("Alice", "Bob")))
    }

    @Test
    fun `a DM's line is its other person's presence`() {
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = nobody, presence = PresenceText.Online, isConnecting = false))
            .isEqualTo(HeaderLine.PresenceLine(PresenceText.Online))
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = nobody, presence = PresenceText.MinutesAgo(5), isConnecting = false))
            .isEqualTo(HeaderLine.PresenceLine(PresenceText.MinutesAgo(5)))
    }

    @Test
    fun `typing replaces the presence, and Share presence off brings it back`() {
        val typing = aTypingNotificationState(listOf(alice))
        fun line(typing: TypingNotificationState) =
            HeaderLine.of(isDm = true, memberCount = 2, typing = typing, presence = PresenceText.Online, isConnecting = false)
        assertThat(line(typing)).isEqualTo(HeaderLine.TypingInDm)
        assertThat(line(typing.copy(renderTypingNotifications = false))).isEqualTo(HeaderLine.PresenceLine(PresenceText.Online))
    }

    @Test
    fun `a group keeps its count whatever presence says`() {
        assertThat(HeaderLine.of(isDm = false, memberCount = 6, typing = nobody, presence = PresenceText.Online, isConnecting = false))
            .isEqualTo(HeaderLine.Members(6))
    }

    @Test
    fun `nobody is shown typing with Share presence off`() {
        val hidden = aTypingNotificationState(listOf(alice)).copy(renderTypingNotifications = false)
        assertThat(HeaderLine.of(isDm = false, memberCount = 6, typing = hidden, isConnecting = false)).isEqualTo(HeaderLine.Members(6))
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = hidden, isConnecting = false)).isEqualTo(HeaderLine.Empty)
    }

    @Test
    fun `connecting replaces every other line while sync isn't live`() {
        val typing = aTypingNotificationState(listOf(alice))
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = nobody, presence = PresenceText.Online, isConnecting = true))
            .isEqualTo(HeaderLine.Connecting)
        assertThat(HeaderLine.of(isDm = true, memberCount = 2, typing = typing, presence = PresenceText.Online, isConnecting = true))
            .isEqualTo(HeaderLine.Connecting)
        assertThat(HeaderLine.of(isDm = false, memberCount = 6, typing = typing, isConnecting = true)).isEqualTo(HeaderLine.Connecting)
        assertThat(HeaderLine.of(isDm = false, memberCount = 6, typing = nobody, isConnecting = true)).isEqualTo(HeaderLine.Connecting)
        assertThat(HeaderLine.of(isDm = false, memberCount = null, typing = nobody, isConnecting = true)).isEqualTo(HeaderLine.Connecting)
    }
}
