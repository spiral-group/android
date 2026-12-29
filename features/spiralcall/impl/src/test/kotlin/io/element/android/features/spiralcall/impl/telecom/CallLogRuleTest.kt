/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.spiralcontacts.api.E164
import org.junit.Test

/** T3 (§ 3, Q2 (b), the T0 record's rows 2 and 9, the T3 review): the call log's row for each kind of call, named by the book or Spiral. */
class CallLogRuleTest {
    private val me = SessionId("@me:spiral.md")
    private val room = RoomId("!dm:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val book = BookEntry(E164("+380501234567"), "content://com.android.contacts/contacts/lookup/0r1-2E4C3A", "Olena K.")
    private val spiral = "Spiral audio call"

    private fun subject(kind: CallLogKind, peer: UserId? = olena) = CallSubject(me, room, peer, kind)

    @Test
    fun `a DM with a person who matched is logged under the book's number, entry and name`() {
        val entry = CallLogRule.entry(subject(CallLogKind.DIRECT), book, spiral)!!
        assertThat(entry.address).isEqualTo("tel:+380501234567")
        assertThat(entry.contactUri).isEqualTo(book.lookupUri)
        assertThat(entry.displayName).isEqualTo("Olena K.")
        assertThat(entry.isGroupCall).isFalse()
    }

    @Test
    fun `a matched person the book can't name now is logged under their number and Spiral's name, never the server's`() {
        // READ_CONTACTS revoked, a blank name: the name the room has for them never goes into the log (the T3 review)
        listOf(null, " ").forEach { name ->
            val entry = CallLogRule.entry(subject(CallLogKind.DIRECT), book.copy(name = name), spiral)!!
            assertThat(entry.address).isEqualTo("tel:+380501234567")
            assertThat(entry.displayName).isEqualTo(spiral)
        }
    }

    @Test
    fun `an unmatched person, an assistant, a group and an unknown room are logged without a number, under Spiral's name`() {
        val unmatched = CallLogRule.entry(subject(CallLogKind.DIRECT), null, spiral)!!
        // A book entry for an assistant or a group never puts a number or a name in the log
        val assistant = CallLogRule.entry(subject(CallLogKind.ASSISTANT, UserId("@agent-olena:spiral.md")), book, spiral)!!
        val group = CallLogRule.entry(subject(CallLogKind.GROUP, peer = null), book, spiral)!!
        val unknown = CallLogRule.entry(subject(CallLogKind.UNKNOWN, peer = null), book, spiral)!!
        val rows = listOf(unmatched, assistant, group, unknown)
        rows.forEach { entry ->
            assertThat(entry.address).isEqualTo(CallLogRule.NO_NUMBER)
            assertThat(entry.contactUri).isNull()
            assertThat(entry.displayName).isEqualTo(spiral)
        }
        assertThat(rows.map { it.isGroupCall }).containsExactly(false, false, true, false).inOrder()
    }

    @Test
    fun `the address of a call without a number holds no digit and no Matrix id`() {
        // T0 row 9: every digit after the scheme becomes the row's number
        assertThat(CallLogRule.NO_NUMBER.substringAfter(':').any { it.isDigit() }).isFalse()
        assertThat(CallLogRule.NO_NUMBER).doesNotContain("@")
        assertThat(CallLogRule.NO_NUMBER.substringAfter(':')).isNotEmpty()
    }

    @Test
    fun `no subject, no row`() {
        assertThat(CallLogRule.entry(null, book, spiral)).isNull()
    }

    @Test
    fun `the log takes our calls from Android 16_1 on`() {
        assertThat(CallLogRule.isLogSupported(3_600_000)).isFalse()
        assertThat(CallLogRule.isLogSupported(3_500_000)).isFalse()
        assertThat(CallLogRule.isLogSupported(3_600_001)).isTrue()
        assertThat(CallLogRule.isLogSupported(3_700_000)).isTrue()
    }

    @Test
    fun `nothing of the row or the subject is in their text`() {
        val entry = CallLogRule.entry(subject(CallLogKind.DIRECT), book, spiral)!!
        listOf(entry.toString(), subject(CallLogKind.DIRECT).toString(), book.toString()).forEach { text ->
            listOf("380501234567", "olena", "Olena", "spiral.md", "0r1").forEach { assertThat(text).doesNotContain(it) }
        }
    }
}
