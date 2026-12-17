/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.impl.start.DefaultSpiralOpenedThreads
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.ThreadId
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralGenerationThreadTest {
    private val threads = DefaultSpiralOpenedThreads()
    private val root = ThreadId("\$root")

    @Test
    fun `a thread closes on its own root's request, never another's`() = runTest {
        var closes = 0
        backgroundScope.launch { threads.closeRequestsFor(root).collect { closes++ } }
        runCurrent()

        threads.close(EventId("\$other"))
        runCurrent()
        assertThat(closes).isEqualTo(0)
        threads.close(EventId("\$root"))
        runCurrent()
        assertThat(closes).isEqualTo(1)
    }

    @Test
    fun `a thread whose screen closed is forgotten, so opened again by hand it is the DM's`() {
        threads.opened(EventId("\$root"), RoomId("!group:server.org"))
        threads.opened(EventId("\$kept"), RoomId("!group:server.org"))

        threads.closed(EventId("\$root"))

        assertThat(threads.overRoom(EventId("\$root"))).isNull()
        assertThat(threads.overRoom(EventId("\$kept"))).isEqualTo(RoomId("!group:server.org"))
    }

    @Test
    fun `a thread opened over a room offers no «+», one opened by hand does`() {
        threads.opened(EventId("\$root"), RoomId("!group:server.org"))

        assertThat(threads.attaches(root)).isFalse()
        assertThat(threads.attaches(ThreadId("\$other"))).isTrue()
    }

    @Test
    fun `a room goes to the newest post published into it, once, and a newer one still waits`() {
        val group = RoomId("!group:server.org")
        threads.published(group, EventId("\$p1"))
        threads.published(group, EventId("\$p2"))
        assertThat(threads.publishedPosts.value).containsExactly(group, EventId("\$p2"))

        // A jump to the older post doesn't forget the newer one
        threads.jumped(group, EventId("\$p1"))
        assertThat(threads.publishedPosts.value).containsExactly(group, EventId("\$p2"))
        threads.jumped(group, EventId("\$p2"))
        assertThat(threads.publishedPosts.value).isEmpty()
    }
}
