/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.matrix.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.SpiralMemberHint
import io.element.android.libraries.matrix.impl.fixtures.factories.aRustRoomInfo
import io.element.android.libraries.matrix.impl.fixtures.fakes.FakeFfiRoom
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test

class RustSpiralRoomTest {
    @Test
    fun `the member hint is the SDK's room info, the ids as written, and its count`() = runTest {
        val info = aRustRoomInfo(serviceMembers = listOf("@assistant-me:server.org", "@bob:server.org"), activeServiceMembersCount = 2)
        val sut = RustSpiralRoom(FakeFfiRoom(roomInfo = info), testCoroutineDispatchers().io)
        assertThat(sut.memberHint().getOrThrow())
            .isEqualTo(SpiralMemberHint(serviceMembers = listOf("@assistant-me:server.org", "@bob:server.org"), activeServiceMembersCount = 2))
    }

    @Test
    fun `a room info that can't be read is a failure, never an empty hint`() = runTest {
        val sut = RustSpiralRoom(FakeFfiRoom(roomInfoLambda = { error("store closed") }), testCoroutineDispatchers().io)
        assertThat(sut.memberHint().isFailure).isTrue()
    }
}
