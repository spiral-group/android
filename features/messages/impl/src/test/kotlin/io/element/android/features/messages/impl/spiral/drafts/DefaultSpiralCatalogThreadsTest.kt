/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.hometabs.api.HomeRoute
import io.element.android.features.hometabs.test.FakeHomeRoutes
import io.element.android.features.spiralpost.api.SpiralThreadOpeners
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.features.spiralpost.test.FakeSpiralElapsedClock
import io.element.android.features.spiralpost.test.FakeSpiralPostThreadStarter
import io.element.android.libraries.agents.test.FakeAgentsStore
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.room.FakeBaseRoom
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

// I7 § 1.5, row 22: «Yours»'s threads are the catalogue's, so what they publish goes into the room the catalogue is over (iOS `publishRoom: here`)
class DefaultSpiralCatalogThreadsTest {
    private val roomId = RoomId("!group:server.org")
    private val dmId = RoomId("!dm:server.org")
    private val root = EventId("\$root")
    private val agent = UserId("@assistant-ann:server.org")
    private val routes = FakeHomeRoutes()
    private val openedThreads = DefaultSpiralOpenedThreads()
    private val openers = mutableListOf<SpiralThreadOpeners>()

    private fun TestScope.threads(): DefaultSpiralCatalogThreads {
        val room = FakeBaseRoom(roomId = roomId, roomCoroutineScope = this)
        val starts = SpiralPostStarts(
            room = room,
            starter = FakeSpiralPostThreadStarter(
                startResult = { _, given ->
                    openers += given
                    SpiralThreadStart.Opened(dmId, root, notice = null)
                },
            ),
            agentsStore = FakeAgentsStore(),
            openedThreads = openedThreads,
            homeRoutes = routes,
            prompts = SpiralRefusalPrompts(FakeSpiralElapsedClock()),
            snackbarDispatcher = SnackbarDispatcher(),
            catalogueOpens = SpiralCatalogueOpens(),
            client = FakeMatrixClient(),
            afterAccept = SpiralStartsAfterAccept(),
        )
        return DefaultSpiralCatalogThreads(room = room, starts = starts, openedThreads = openedThreads, homeRoutes = routes)
    }

    @Test
    fun `a row of Yours opens its thread over the room, publishing into it`() = runTest {
        threads().open(dmId.value, root.value)

        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
        assertThat(openedThreads.overRoom(root)).isEqualTo(roomId)
        assertThat(openedThreads.publishRoom(root)).isEqualTo(roomId)
    }

    @Test
    fun `Describe a new one from Yours starts an unseeded thread over the room, publishing into it`() = runTest {
        threads().startNew(agent.value)
        advanceUntilIdle()

        assertThat(openers).containsExactly(SpiralThreadOpeners())
        assertThat(routes.opened).containsExactly(HomeRoute.Thread(dmId, ThreadId(root.value), overRoomId = roomId))
        assertThat(openedThreads.publishRoom(root)).isEqualTo(roomId)
    }
}
