/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl.list

import com.google.common.truth.Truth.assertThat
import io.element.android.features.callstab.impl.CallsContent
import io.element.android.features.callstab.impl.CallsDeletion
import io.element.android.features.callstab.impl.CallsTabEvent
import io.element.android.features.callstab.impl.PreviewAnswer
import io.element.android.features.callstab.impl.aCallsTabState
import io.element.android.features.callstab.impl.aSearchedState
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallCoverage
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallFilter
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallQuery
import io.element.android.libraries.matrix.api.spiral.calls.SpiralCallRecord
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.libraries.matrix.test.A_USER_ID_2
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallHistoryState
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRecord
import io.element.android.libraries.matrix.test.spiral.calls.aSpiralCallRow
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CallRowMapperTest {
    private val client = FakeMatrixClient()
    private val names = CallNames(client)

    private fun look(vararg heroes: MatrixUser, emptyTitle: String? = null, avatarUrl: String? = null) =
        ChatLook(emptyTitle = emptyTitle, avatarUrl = avatarUrl, heroes = heroes.toList().toImmutableList(), isTombstoned = false)

    private fun SpiralCallRecord.row(look: ChatLook?, name: String? = null) =
        aSpiralCallRow(this, name = name).toState(if (look == null) emptyMap() else mapOf(roomId to look), names, FakeDateFormatter())

    @Test
    fun `a direct chat is its other side by Rust's name, with the chat's own picture first`() {
        val hero = MatrixUser(A_USER_ID_2, "The room list's", "mxc://server/olena")
        val row = aSpiralCallRecord().row(look(hero), name = "Olena")
        assertThat(row.name).isEqualTo("Olena")
        assertThat(row.avatar.name).isEqualTo("Olena")
        assertThat(row.avatarType).isEqualTo(AvatarType.User)
        assertThat(row.avatar.url).isEqualTo("mxc://server/olena")
        assertThat(aSpiralCallRecord().row(look(hero, avatarUrl = "mxc://server/chat")).avatar.url).isEqualTo("mxc://server/chat")
    }

    @Test
    fun `the row's day is short, and a screen reader's is the chat list's`() {
        val row = aSpiralCallRecord().row(look())
        assertThat(row.time).endsWith("TimeOrShortDay true")
        assertThat(row.spokenTime).endsWith("TimeOrDate true")
    }

    @Test
    fun `a group is the room`() {
        val row = aSpiralCallRecord(isDm = false).row(look(MatrixUser(A_USER_ID_2, "Olena", null)), name = "Trip to Lviv")
        assertThat(row.name).isEqualTo("Trip to Lviv")
        assertThat(row.avatar.id).isEqualTo(A_ROOM_ID.value)
        assertThat(row.avatarType).isInstanceOf(AvatarType.Room::class.java)
    }

    @Test
    fun `a chat nobody else is in has the title it has in Chats, and somebody who left a direct chat their own name`() {
        val empty = look(emptyTitle = "Olena (not in chat)")
        assertThat(aSpiralCallRecord(isDm = false).row(empty, name = "Olena").name).isEqualTo("Olena (not in chat)")
        // One nobody was ever in: Rust knows no name of it
        assertThat(aSpiralCallRecord(isDm = false).row(look(emptyTitle = "Empty chat")).name).isEqualTo("Empty chat")
        assertThat(aSpiralCallRecord().row(empty, name = "Olena").name).isEqualTo("Olena")
    }

    @Test
    fun `without a name the ID shows, a person's alone`() {
        assertThat(aSpiralCallRecord().row(look()).name).isEqualTo(A_USER_ID_2.value)
        assertThat(aSpiralCallRecord().row(null).name).isEqualTo(A_USER_ID_2.value)
        assertThat(aSpiralCallRecord(isDm = false).row(null).name).isNull()
    }

    @Test
    fun `the picture of someone who left is read from their membership, once`() = runTest {
        val record = aSpiralCallRecord()
        client.givenGetRoomResult(A_ROOM_ID, FakeBaseRoom(roomId = A_ROOM_ID, userAvatarUrlResult = { Result.success("mxc://server/olena") }))
        val chats = mapOf(A_ROOM_ID to look())
        assertThat(names.areKnown(listOf(record), chats)).isFalse()
        names.read(listOf(record), chats)
        assertThat(names.areKnown(listOf(record), chats)).isTrue()
        assertThat(record.row(look()).avatar.url).isEqualTo("mxc://server/olena")
    }

    @Test
    fun `a chat that can't be read isn't asked again and again`() = runTest {
        val record = aSpiralCallRecord(roomId = RoomId("!gone:server"))
        names.read(listOf(record), emptyMap())
        assertThat(names.areKnown(listOf(record), emptyMap())).isTrue()
    }

    @Test
    fun `nothing that holds a call says who, which room or which call in its toString`() {
        val record = aSpiralCallRecord(callId = "\$secret")
        val look = look(MatrixUser(A_USER_ID_2, "Olena", null), emptyTitle = "Olena")
        val row = record.row(look, name = "Olena")
        val list = CallsList(SpiralCallFilter.All, persistentListOf(row), hasMore = false, SpiralCallCoverage.Filling, unreadCalls = 0)
        listOf(
            record,
            aSpiralCallRow(record, name = "Olena"),
            aSpiralCallHistoryState(aSpiralCallRow(record, name = "Olena"), query = "Olena"),
            SpiralCallQuery(record.callId, 1),
            look,
            row,
            list,
            CallsContent.Rows(list.rows, hasMore = false, isReading = false),
            CallsDeletion(row.callIds),
            aCallsTabState(content = CallsContent.Rows(list.rows, hasMore = false, isReading = false), selected = listOf(row)),
            CallsTabEvent.AskToDelete(row),
            CallsTabEvent.ToggleSelection(row),
            CallsFound("Olena", list),
            aSearchedState("Olena", listOf(row), PreviewAnswer("Olena", "Olena" to A_USER_ID_2.value)),
        ).map { it.toString() }.forEach { text ->
            listOf("secret", "Olena", A_USER_ID_2.value, A_ROOM_ID.value).forEach { assertThat(text).doesNotContain(it) }
        }
    }
}
