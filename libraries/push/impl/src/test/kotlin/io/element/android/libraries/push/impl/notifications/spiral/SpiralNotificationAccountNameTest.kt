/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.push.impl.notifications.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.sessionstorage.test.aSessionData
import org.junit.Test

// The vectors are iOS's (`NotificationContentBuilderTests`, `e12be8b18e`).
class SpiralNotificationAccountNameTest {
    @Test
    fun `the account shows its display name on one line, trimmed`() {
        assertThat(shown(displayName = "Olena")).isEqualTo("Olena")
        assertThat(shown(displayName = "  Olena Koval ")).isEqualTo("Olena Koval")
        assertThat(shown(displayName = "Olena\nKoval\r\n")).isEqualTo("Olena Koval")
        assertThat(shown(displayName = "Olena\u2028Koval\u2029")).isEqualTo("Olena Koval")
    }

    @Test
    fun `a name longer than 32 characters keeps 31 and gets an ellipsis`() {
        assertThat(shown(displayName = "Ж".repeat(40))).isEqualTo("Ж".repeat(31) + "…")
        assertThat(shown(displayName = "a".repeat(32))).isEqualTo("a".repeat(32))
        assertThat(shown(displayName = "a".repeat(33))).isEqualTo("a".repeat(31) + "…")
        // The kept part is trimmed before the ellipsis, as iOS.
        assertThat(shown(displayName = "a".repeat(30) + "  bbbbb")).isEqualTo("a".repeat(30) + "…")
    }

    @Test
    fun `the cap counts what a person sees as one character`() {
        val family = "👨‍👩‍👧"
        assertThat(shown(displayName = family.repeat(32))).isEqualTo(family.repeat(32))
        assertThat(shown(displayName = family.repeat(33))).isEqualTo(family.repeat(31) + "…")
    }

    @Test
    fun `an account without a name, or with a blank one, shows its localpart, capped the same way`() {
        assertThat(shown(displayName = null)).isEqualTo("olena")
        assertThat(shown(displayName = "")).isEqualTo("olena")
        assertThat(shown(displayName = " \n ")).isEqualTo("olena")
        assertThat(SpiralNotificationAccountName.shownName("@" + "o".repeat(40) + ":spiral.md", null)).isEqualTo("o".repeat(31) + "…")
    }

    @Test
    fun `an ID without a localpart shows whole`() {
        assertThat(SpiralNotificationAccountName.shownName("@:spiral.md", null)).isEqualTo("@:spiral.md")
        assertThat(SpiralNotificationAccountName.shownName("olena", null)).isEqualTo("olena")
    }

    @Test
    fun `an account showing another account's name, whatever its case, shows its whole ID`() {
        assertThat(prefix("Olena", listOf("Olena"))).isEqualTo(BOB)
        assertThat(prefix("Olena", listOf("olena", "Bob"))).isEqualTo(BOB)
        assertThat(prefix("Олена", listOf("ОЛЕНА"))).isEqualTo(BOB)
        assertThat(prefix("Olena", listOf("Olena K", "Bob"))).isEqualTo("Olena")
        assertThat(prefix("Olena", emptyList())).isEqualTo("Olena")
        assertThat(prefix(null, listOf("bob"))).isEqualTo(BOB)
    }

    @Test
    fun `the prefix reads every signed-in account's saved name`() {
        val sessions = listOf(
            aSessionData(sessionId = BOB, userDisplayName = "Olena"),
            aSessionData(sessionId = OLENA, userDisplayName = "Olena Koval"),
        )
        assertThat(sessions.spiralNotificationAccountLabel(UserId(BOB))).isEqualTo("\u2068Olena\u2069")
        assertThat(sessions.spiralNotificationAccountLabel(UserId(OLENA))).isEqualTo("\u2068Olena Koval\u2069")
    }

    @Test
    fun `two accounts with the same name, whatever its case, are both told apart by their IDs`() {
        val sessions = listOf(
            aSessionData(sessionId = BOB, userDisplayName = "Olena"),
            aSessionData(sessionId = OLENA, userDisplayName = "OLENA "),
        )
        assertThat(sessions.spiralNotificationAccountLabel(UserId(BOB))).isEqualTo("\u2066$BOB\u2069")
        assertThat(sessions.spiralNotificationAccountLabel(UserId(OLENA))).isEqualTo("\u2066$OLENA\u2069")
    }

    @Test
    fun `an account without a saved name shows its localpart`() {
        val sessions = listOf(aSessionData(sessionId = BOB, userDisplayName = null), aSessionData(sessionId = OLENA, userDisplayName = "Olena"))
        assertThat(sessions.spiralNotificationAccountLabel(UserId(BOB))).isEqualTo("\u2068bob\u2069")
    }

    @Test
    fun `a name's own bidi isolates are dropped before the label isolates it`() {
        assertThat(shown(displayName = "\u2067Olena\u2069 \u2066K\u2068")).isEqualTo("Olena K")
        assertThat(shown(displayName = "\u2066\u2069")).isEqualTo("olena")
        val sessions = listOf(aSessionData(sessionId = BOB, userDisplayName = "\u2066Olena"), aSessionData(sessionId = OLENA, userDisplayName = "Bob"))
        assertThat(sessions.spiralNotificationAccountLabel(UserId(BOB))).isEqualTo("\u2068Olena\u2069")
    }

    private fun shown(displayName: String?) = SpiralNotificationAccountName.shownName(OLENA, displayName)

    private fun prefix(displayName: String?, others: List<String>) = SpiralNotificationAccountName.forPrefix(BOB, displayName, others)

    private companion object {
        const val OLENA = "@olena:spiral.md"
        const val BOB = "@bob:matrix.org"
    }
}
