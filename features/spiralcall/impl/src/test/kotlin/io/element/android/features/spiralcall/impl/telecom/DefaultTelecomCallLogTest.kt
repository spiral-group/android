/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.telecom

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcall.core.CallMedia
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.spiralcontacts.api.E164
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test

/** T3: which calls get a row (Android 16.1+, Q1 (a)), whose book entry a row names, and which redials are kept. */
class DefaultTelecomCallLogTest {
    private val me = SessionId("@me:spiral.md")
    private val room = RoomId("!dm:spiral.md")
    private val olena = UserId("@olena:spiral.md")
    private val book = BookEntry(E164("+380501234567"), "content://com.android.contacts/contacts/lookup/0r1-2E4C3A", "Olena K.")
    private val table = FakeCallBackTable()
    private val asked = mutableListOf<Pair<SessionId, UserId>>()
    private var contacts = CallLogContacts { sessionId, userId ->
        asked += sessionId to userId
        book.takeIf { userId == olena }
    }

    private fun device(sdkIntFull: Int) = object : CallLogDevice {
        override val sdkIntFull = sdkIntFull

        override fun fallbackName(isVideo: Boolean) = if (isVideo) "Spiral video call" else "Spiral audio call"
    }

    private fun log(sdkIntFull: Int = ANDROID_17) = DefaultTelecomCallLog(device(sdkIntFull), { s, u -> contacts.bookEntry(s, u) }, table)

    private fun call(kind: CallLogKind, peer: UserId? = olena, title: String = "Olena", isVideo: Boolean = false) =
        TelecomCallAttributes(title, isIncoming = true, isVideo = isVideo, subject = CallSubject(me, room, peer, kind))

    @Test
    fun `below Android 16_1 no call has a row, as before T3`() = runTest {
        val log = log(sdkIntFull = ANDROID_16)
        CallLogKind.entries.forEach { assertThat(log.entryOf(call(it))).isNull() }
        assertThat(asked).isEmpty()
    }

    @Test
    fun `from Android 16_1 every call has a row, a matched person's under the book's number`() = runTest {
        val log = log(sdkIntFull = ANDROID_16_1)
        assertThat(log.entryOf(call(CallLogKind.DIRECT))!!.address).isEqualTo("tel:+380501234567")
        assertThat(log.entryOf(call(CallLogKind.DIRECT, peer = UserId("@taras:spiral.md")))!!.address).isEqualTo(CallLogRule.NO_NUMBER)
        assertThat(log.entryOf(call(CallLogKind.ASSISTANT))!!.address).isEqualTo(CallLogRule.NO_NUMBER)
        assertThat(log.entryOf(call(CallLogKind.GROUP, peer = null))!!.isGroupCall).isTrue()
        assertThat(log.entryOf(call(CallLogKind.UNKNOWN, peer = null))).isNotNull()
    }

    @Test
    fun `only a DM with a person asks the book`() = runTest {
        val log = log()
        log.entryOf(call(CallLogKind.ASSISTANT))
        log.entryOf(call(CallLogKind.GROUP, peer = null))
        assertThat(asked).isEmpty()
        log.entryOf(call(CallLogKind.DIRECT))
        assertThat(asked).containsExactly(me to olena)
    }

    @Test
    fun `a book that doesn't answer in time leaves the row without a number, under Spiral's name`() = runTest {
        contacts = CallLogContacts { _, _ -> awaitCancellation() }
        val entry = log().entryOf(call(CallLogKind.DIRECT))!!
        assertThat(entry.address).isEqualTo(CallLogRule.NO_NUMBER)
        assertThat(entry.displayName).isEqualTo("Spiral audio call")
    }

    @Test
    fun `a book query that won't stop doesn't hold the ring past the bound`() = runTest {
        // A content provider's query that ignores cancellation (the T3 review): the row is made at 1 s all the same
        val query = CompletableDeferred<BookEntry?>()
        contacts = CallLogContacts { _, _ -> withContext(NonCancellable) { query.await() } }
        val entry = async { log().entryOf(call(CallLogKind.DIRECT)) }
        advanceTimeBy(1_001)
        assertThat(entry.isCompleted).isTrue()
        assertThat(entry.getCompleted()!!.address).isEqualTo(CallLogRule.NO_NUMBER)
        query.complete(book)
    }

    @Test
    fun `no name the server sent is ever in the log, only the book's or Spiral's`() = runTest {
        // Q2 (b): an unmatched person, an assistant and a group are under Spiral's name, whatever the room or the caller is called
        val unmatched = log().entryOf(call(CallLogKind.DIRECT, peer = UserId("@taras:spiral.md"), title = "Taras"))!!
        val assistant = log().entryOf(call(CallLogKind.ASSISTANT, title = "Nova"))!!
        val group = log().entryOf(call(CallLogKind.GROUP, peer = null, title = "Family", isVideo = true))!!
        val names = listOf(unmatched, assistant, group).map { it.displayName }
        assertThat(names).containsExactly("Spiral audio call", "Spiral audio call", "Spiral video call").inOrder()
        // A matched person whose book can't be read now (READ_CONTACTS revoked): their number, Spiral's name
        contacts = CallLogContacts { _, _ -> book.copy(name = null) }
        val unnamed = log().entryOf(call(CallLogKind.DIRECT, title = "Olena"))!!
        assertThat(unnamed.address).isEqualTo("tel:+380501234567")
        assertThat(unnamed.displayName).isEqualTo("Spiral audio call")
    }

    @Test
    fun `a call with no subject has no row`() = runTest {
        assertThat(log().entryOf(TelecomCallAttributes("Olena", isIncoming = false, isVideo = false))).isNull()
    }

    @Test
    fun `a logged call's redial is kept under Telecom's UUID, a call out of the log keeps none`() = runTest {
        val log = log()
        val logged = call(CallLogKind.DIRECT, isVideo = true).let { it.copy(log = log.entryOf(it)) }
        log.logged("uuid-1", logged)
        log.logged("uuid-2", call(CallLogKind.DIRECT))
        assertThat(table.calls).containsExactly("uuid-1", CallBackTarget(me, room, CallMedia.VIDEO))
        assertThat(table.rings).isEmpty()
        val ring = SpiralCallQuery(EventId("\$ring"), rangMillis = 5)
        log.logged("uuid-3", logged.copy(ring = ring))
        log.rang("uuid-1", ring.copy(rangMillis = null))
        assertThat(table.rings).containsExactly("uuid-3", ring, "uuid-1", ring.copy(rangMillis = null))
    }

    private companion object {
        const val ANDROID_16 = 3_600_000
        const val ANDROID_16_1 = 3_600_001
        const val ANDROID_17 = 3_700_000
    }
}
