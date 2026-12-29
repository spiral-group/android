/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.api.SpiralThreadStart
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** «Starting chat…» on a DM's screen while a start held for its accept runs there (D11): it never stays up after the start ended. */
class SpiralStartsAfterAcceptTest {
    private val dm = RoomId("!dm:server.org")
    private val afterAccept = SpiralStartsAfterAccept()

    @Test
    fun `a start that failed clears it`() = runTest {
        val start = afterAccept.startingIn(dm) {
            assertThat(afterAccept.isStartingIn(dm).first()).isTrue()
            SpiralThreadStart.Failed
        }

        assertThat(start).isEqualTo(SpiralThreadStart.Failed)
        assertThat(afterAccept.isStartingIn(dm).first()).isFalse()
    }

    @Test
    fun `a start that threw clears it`() = runTest {
        val thrown = try {
            afterAccept.startingIn(dm) { error("the start broke") }
        } catch (e: IllegalStateException) {
            e
        }

        assertThat(thrown).hasMessageThat().isEqualTo("the start broke")
        assertThat(afterAccept.isStartingIn(dm).first()).isFalse()
    }

    @Test
    fun `a start whose scope was cancelled clears it`() = runTest {
        val never = CompletableDeferred<Unit>()
        val job = backgroundScope.launch { afterAccept.startingIn(dm) { never.await() } }
        runCurrent()
        assertThat(afterAccept.isStartingIn(dm).first()).isTrue()

        job.cancel()
        runCurrent()

        assertThat(afterAccept.isStartingIn(dm).first()).isFalse()
    }

    @Test
    fun `two starts in one DM show it until both ended`() = runTest {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        backgroundScope.launch { afterAccept.startingIn(dm) { first.await() } }
        backgroundScope.launch { afterAccept.startingIn(dm) { second.await() } }
        runCurrent()

        first.complete(Unit)
        runCurrent()
        assertThat(afterAccept.isStartingIn(dm).first()).isTrue()

        second.complete(Unit)
        runCurrent()
        assertThat(afterAccept.isStartingIn(dm).first()).isFalse()
    }
}
