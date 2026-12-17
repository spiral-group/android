/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.start

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

/** A thread opened from the catalogue publishes into the catalogue's room (I7 § 6, decision 1 of lane I7b; iOS `SpiralPublishRoom`). */
class DefaultSpiralOpenedThreadsTest {
    private val root = EventId("\$root")
    private val friends = RoomId("!friends:server.org")

    @Test
    fun `a thread opened from the catalogue keeps its publish room until its screen closes`() {
        val threads = DefaultSpiralOpenedThreads()

        threads.opened(root, overRoomId = friends, publishRoomId = friends)

        assertThat(threads.publishRoom(root)).isEqualTo(friends)
        threads.closed(root)
        assertThat(threads.publishRoom(root)).isNull()
        assertThat(threads.overRoom(root)).isNull()
    }

    @Test
    fun `a thread opened from a room's own «+» has no publish room of its own`() {
        val threads = DefaultSpiralOpenedThreads()
        threads.opened(root, overRoomId = friends, publishRoomId = friends)

        threads.opened(root, overRoomId = friends)

        assertThat(threads.overRoom(root)).isEqualTo(friends)
        assertThat(threads.publishRoom(root)).isNull()
    }
}
