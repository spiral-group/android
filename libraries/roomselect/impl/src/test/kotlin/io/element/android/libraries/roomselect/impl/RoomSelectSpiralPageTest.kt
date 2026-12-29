/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.roomselect.impl

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_USER_ID
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.libraries.roomselect.api.RoomSelectFilter
import io.element.android.libraries.roomselect.api.RoomSelectMode
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A Spiral filter reads the whole list: a page it filters to nothing would never ask for the next one. */
class RoomSelectSpiralPageTest {
    private fun pageSizeFor(mode: RoomSelectMode): Int? {
        var pageSize: Int? = null
        val client = FakeMatrixClient(
            roomListService = FakeRoomListService(createRoomListLambda = { size -> FakeDynamicRoomList(pageSize = size).also { pageSize = size } }),
        )
        runTest { RoomSelectSearchDataSource(backgroundScope, client, mode, testCoroutineDispatchers()) }
        return pageSize
    }

    @Test
    fun `a Spiral picker with a filter reads every room, the others a page at a time`() {
        val addAgent = RoomSelectFilter.AddAgent(A_USER_ID, excludedRoomIds = emptySet())
        assertThat(pageSizeFor(RoomSelectMode.Spiral(titleRes = 0, confirmRes = 0, filter = addAgent))).isEqualTo(Int.MAX_VALUE)
        assertThat(pageSizeFor(RoomSelectMode.Spiral(titleRes = 0, confirmRes = 0, filter = null))).isEqualTo(30)
        assertThat(pageSizeFor(RoomSelectMode.Share)).isEqualTo(30)
    }
}
