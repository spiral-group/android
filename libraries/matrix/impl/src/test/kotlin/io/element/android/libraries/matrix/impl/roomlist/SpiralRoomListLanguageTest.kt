/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.roomlist

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.impl.fixtures.factories.aRoomInfoMapper
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomList
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomListEntriesWithDynamicAdaptersResult
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoomListService
import io.element.android.libraries.matrix.impl.spiral.SpiralStringsLanguage
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.services.analytics.test.FakeAnalyticsService
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.matrix.rustcomponents.sdk.LatestEventValue
import org.matrix.rustcomponents.sdk.RoomListEntriesListener
import org.matrix.rustcomponents.sdk.RoomListEntriesUpdate
import kotlin.coroutines.EmptyCoroutineContext

/** A post's move is worded for its reader when a room's summary is made, so a new language makes the summaries again. */
class SpiralRoomListLanguageTest {
    @Test
    fun `a new reading language makes every room's summary again`() = runTest {
        val asked = mutableListOf<String>()
        var listener: RoomListEntriesListener? = null
        val switched = MutableSharedFlow<String>()
        val sut = RoomListFactory(
            innerRoomListService = FakeFfiRoomListService(
                roomResult = { id ->
                    asked += id
                    FakeFfiRoom(roomId = RoomId(id), latestEventLambda = { LatestEventValue.None })
                },
            ),
            analyticsService = FakeAnalyticsService(),
            language = object : SpiralStringsLanguage {
                override fun current() = "en"
                override val changes = switched
            },
            roomInfoMapper = aRoomInfoMapper(),
        )
        sut.createRoomList(
            pageSize = 10,
            coroutineContext = EmptyCoroutineContext,
            coroutineScope = backgroundScope,
        ) {
            FakeFfiRoomList(
                entriesWithDynamicAdaptersResult = {
                    listener = it
                    FakeFfiRoomListEntriesWithDynamicAdaptersResult()
                },
            )
        }
        runCurrent()
        listener!!.onUpdate(listOf(RoomListEntriesUpdate.Append(listOf(FakeFfiRoom(roomId = A_ROOM_ID, latestEventLambda = { LatestEventValue.None })))))
        runCurrent()
        assertThat(asked).isEmpty()
        switched.emit("uk")
        runCurrent()
        assertThat(asked).containsExactly(A_ROOM_ID.value)
    }
}
