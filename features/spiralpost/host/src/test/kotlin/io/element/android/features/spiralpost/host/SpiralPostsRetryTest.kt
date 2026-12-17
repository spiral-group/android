/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsRelay
import io.element.android.features.spiralpost.host.client.SpiralPostsRetry
import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostDocument
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.seconds

/** `:posts` bound again after a failure a moment may cure: backed off, at once on the reader's Retry, never for a refusal for good. */
class SpiralPostsRetryTest {
    private val transient =
        SpiralPostsReady(isLive = false, why = "the posts service couldn't be bound", webViewVersion = "", isWebViewRefused = false, isTransient = true)
    private val forGood = SpiralPostsReady(isLive = false, why = "probe: an inet socket opened", webViewVersion = "", isWebViewRefused = false)
    private val live = SpiralPostsReady(isLive = true, why = "", webViewVersion = "157", isWebViewRefused = false)

    private fun TestScope.retry(rebinds: MutableList<Long>) = SpiralPostsRetry(backgroundScope, emptyFlow()) { rebinds += testScheduler.currentTime }

    @Test
    fun `a bind that never answered times out in the relay and is bound again, backed off`() = runTest {
        val rebinds = mutableListOf<Long>()
        val relay = SpiralPostsRelay(backgroundScope, { null }, { _, _, _ -> SpiralPostDocument("", "") }, EmptyCoroutineContext, { "" })
        SpiralPostsRetry(backgroundScope, relay.connectTimeouts(30.seconds)) { rebinds += testScheduler.currentTime }
        relay.setConnecting()
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()
        assertThat(relay.state.value).isInstanceOf(SpiralPostsRelay.State.NotLive::class.java)
        // The first failure's wait, 2 s, after the bound
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(rebinds).containsExactly(32_000L)
    }

    @Test
    fun `a transient failure binds again after 2 s, then 4 s, and a minute live starts the count again`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        sut.onVerdict(transient)
        advanceTimeBy(1_999)
        runCurrent()
        assertThat(rebinds).isEmpty()
        advanceTimeBy(1)
        runCurrent()
        assertThat(rebinds).containsExactly(2_000L)
        // The bind failed again: twice as long
        sut.onVerdict(transient)
        advanceTimeBy(4_000)
        runCurrent()
        assertThat(rebinds).containsExactly(2_000L, 6_000L).inOrder()
        sut.onVerdict(live)
        advanceTimeBy(60_000)
        runCurrent()
        sut.onVerdict(transient)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(rebinds).containsExactly(2_000L, 6_000L, 68_000L).inOrder()
    }

    @Test
    fun `a process that flaps between live and a failure keeps backing off`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        // Live for a moment after each bind, then failed again: the waits still double, up to a minute
        repeat(8) {
            sut.onVerdict(transient)
            advanceTimeBy(60_000)
            runCurrent()
            sut.onVerdict(live)
            advanceTimeBy(1_000)
        }
        assertThat(rebinds).hasSize(8)
        // Each bind waited longer than the last until the cap: never one every 2 s
        val waits = rebinds.mapIndexed { index, at -> at - index * 61_000L }
        assertThat(waits).containsExactly(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L, 60_000L).inOrder()
    }

    @Test
    fun `a process that alternates a refusal and a failure keeps backing off`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        // A refusal for good ends the wait but forgets nothing: the count goes on with the next failure
        repeat(6) {
            sut.onVerdict(transient)
            advanceTimeBy(60_000)
            runCurrent()
            sut.onVerdict(forGood)
            advanceTimeBy(1_000)
        }
        val waits = rebinds.mapIndexed { index, at -> at - index * 61_000L }
        assertThat(waits).containsExactly(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L).inOrder()
    }

    @Test
    fun `live for less than a minute forgets nothing`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        sut.onVerdict(transient)
        advanceTimeBy(2_000)
        runCurrent()
        sut.onVerdict(transient)
        advanceTimeBy(4_000)
        runCurrent()
        assertThat(rebinds).containsExactly(2_000L, 6_000L).inOrder()
        sut.onVerdict(live)
        advanceTimeBy(59_000)
        runCurrent()
        sut.onVerdict(transient)
        advanceTimeBy(8_000)
        runCurrent()
        // The third failure in a row: 8 s, not 2
        assertThat(rebinds).containsExactly(2_000L, 6_000L, 73_000L).inOrder()
    }

    @Test
    fun `a refusal for good is never retried, and live cancels a retry on its way`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        sut.onVerdict(forGood)
        advanceTimeBy(120_000)
        assertThat(rebinds).isEmpty()
        sut.onVerdict(transient)
        sut.onVerdict(live)
        advanceTimeBy(120_000)
        assertThat(rebinds).isEmpty()
    }

    @Test
    fun `the reader's Retry binds again at once, only while a retry waits`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        assertThat(sut.now()).isFalse()
        sut.onVerdict(transient)
        advanceTimeBy(500)
        assertThat(sut.now()).isTrue()
        assertThat(rebinds).containsExactly(500L)
        // The waiting retry was the one Retry used: nothing more comes of it
        advanceTimeBy(120_000)
        assertThat(rebinds).containsExactly(500L)
        assertThat(sut.now()).isFalse()
    }

    @Test
    fun `nobody using posts any more ends the retry and its count`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        sut.onVerdict(transient)
        sut.reset()
        advanceTimeBy(120_000)
        assertThat(rebinds).isEmpty()
        sut.onVerdict(transient)
        advanceTimeBy(2_001)
        assertThat(rebinds).containsExactly(122_000L)
    }

    @Test
    fun `in the background no bind is tried, and back in the foreground one is tried at once`() = runTest {
        val rebinds = mutableListOf<Long>()
        val sut = retry(rebinds)
        sut.onVerdict(transient)
        sut.setForeground(false)
        advanceTimeBy(120_000)
        runCurrent()
        assertThat(rebinds).isEmpty()
        sut.setForeground(true)
        runCurrent()
        assertThat(rebinds).containsExactly(120_000L)
        // A failure heard in the background waits for the foreground too
        sut.setForeground(false)
        sut.onVerdict(transient)
        advanceTimeBy(120_000)
        runCurrent()
        assertThat(rebinds).containsExactly(120_000L)
        sut.setForeground(true)
        runCurrent()
        assertThat(rebinds).containsExactly(120_000L, 240_000L).inOrder()
        // Nothing was waiting: coming back binds nothing
        sut.onVerdict(live)
        sut.setForeground(false)
        sut.setForeground(true)
        runCurrent()
        assertThat(rebinds).hasSize(2)
    }
}
