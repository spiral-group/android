/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.impl.fixtures.factories.aRoomInfoMapper
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustNotificationRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiClient
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.tests.testutils.lambda.lambdaError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Where an empty chat's name is worded. Which chat is empty is Rust's to tell, and its vectors run on a device (`SpiralEmptyChatVectorsTest`). */
class SpiralRoomNamesTest {
    private val asked = mutableListOf<List<String?>>()

    /** What Rust answers for the SDK's own name, in the words of [language]. */
    private inner class Names(var language: String = "uk", override val changes: Flow<Unit> = MutableSharedFlow()) : SpiralRoomNames {
        override fun emptyChat(displayName: String, rawName: String?, canonicalAlias: String?): String? {
            asked += listOf(displayName, rawName, canonicalAlias)
            return "Olena ($language)".takeIf { displayName == EMPTY && rawName == null && canonicalAlias == null }
        }
    }

    @Test
    fun `a chat nobody else is in has its name in the reader's language, and is told as empty`() {
        val mapped = aRoomInfoMapper(Names()).map(aRustRoomInfo(displayName = EMPTY, rawName = null, canonicalAlias = null))
        assertThat(mapped.name).isEqualTo("Olena (uk)")
        assertThat(mapped.rawName).isNull()
        assertThat(mapped.isEmptyChat).isTrue()
    }

    @Test
    fun `Rust is asked with the chat's own name and address, and any other name stays as it is`() {
        val mapped = aRoomInfoMapper(Names()).map(aRustRoomInfo(displayName = EMPTY, rawName = EMPTY, canonicalAlias = "#empty:server"))
        assertThat(asked).containsExactly(listOf(EMPTY, EMPTY, "#empty:server"))
        assertThat(mapped.name).isEqualTo(EMPTY)
        assertThat(mapped.isEmptyChat).isFalse()
    }

    @Test
    fun `a space isn't a chat`() {
        val mapped = aRoomInfoMapper(Names()).map(aRustRoomInfo(displayName = EMPTY, rawName = null, canonicalAlias = null, isSpace = true))
        assertThat(mapped.name).isEqualTo(EMPTY)
        assertThat(mapped.isEmptyChat).isFalse()
        assertThat(asked).isEmpty()
    }

    @Test
    fun `an open chat is worded again when the reader switches language`() = runTest(UnconfinedTestDispatcher()) {
        val changes = MutableSharedFlow<Unit>()
        val names = Names(changes = changes)
        val shown = mutableListOf<String?>()
        val updates = MutableStateFlow(aRustRoomInfo(displayName = EMPTY, rawName = null, canonicalAlias = null))
        backgroundScope.launch { updates.mapped(aRoomInfoMapper(names)).collect { shown += it.name } }
        names.language = "pl"
        changes.emit(Unit)
        assertThat(shown).containsExactly("Olena (uk)", "Olena (pl)").inOrder()
    }

    @Test
    fun `a notification's chat is asked for its own name, and without an answer keeps the name it came with`() {
        val info = aRustNotificationRoomInfo(displayName = EMPTY)
        fun nameWith(room: FakeFfiRoom?) = Names().ofNotification(FakeFfiClient(getRoomResult = { room }), A_ROOM_ID, info)
        assertThat(nameWith(FakeFfiRoom(rawNameLambda = { null }))).isEqualTo("Olena (uk)")
        assertThat(nameWith(FakeFfiRoom(rawNameLambda = { EMPTY }))).isEqualTo(EMPTY)
        asked.clear()
        // Not known is not «has none»: a group really called so would be told as empty
        assertThat(nameWith(null)).isEqualTo(EMPTY)
        assertThat(nameWith(FakeFfiRoom(rawNameLambda = { error("closed") }))).isEqualTo(EMPTY)
        assertThat(asked).isEmpty()
    }

    @Test
    fun `a notification of a space asks nothing`() {
        val info = aRustNotificationRoomInfo(displayName = EMPTY, isSpace = true)
        assertThat(Names().ofNotification(FakeFfiClient(getRoomResult = { lambdaError() }), A_ROOM_ID, info)).isEqualTo(EMPTY)
    }

    private companion object {
        const val EMPTY = "Empty Room (was Olena)"
    }
}
