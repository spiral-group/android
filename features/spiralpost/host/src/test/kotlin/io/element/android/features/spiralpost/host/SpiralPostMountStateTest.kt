/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.ipc.SpiralPostWire
import io.element.android.features.spiralpost.host.process.SpiralPostMountState
import io.element.android.features.spiralpost.host.process.SpiralPostMountState.Decision
import org.junit.Test

/** A slot's generations in `:posts`: what the page sends goes out only under the mount that owns the frame. */
class SpiralPostMountStateTest {
    private var now = 0L
    private val sut = SpiralPostMountState { now }

    @Test
    fun `a request between a new mount's arrival and the shell's switch is gone, never the new mount's`() {
        sut.accept(1)
        sut.bind(1)
        assertThat(sut.request("host-1")).isEqualTo(Decision.Forward(1))
        // Mount 2 arrives: the old frame still runs until the shell drops it
        assertThat(sut.accept(2)).isTrue()
        assertThat(sut.unbind()).containsExactly("host-1")
        assertThat(sut.request("host-2")).isEqualTo(Decision.Gone)
        // The old post's late answer reaches nobody
        assertThat(sut.reply(1, "host-1")).isFalse()
        // The shell dropped the old frame
        assertThat(sut.bind(2)).isTrue()
        assertThat(sut.request("host-3")).isEqualTo(Decision.Forward(2))
        assertThat(sut.reply(2, "host-3")).isTrue()
        assertThat(sut.reply(2, "host-3")).isFalse()
    }

    @Test
    fun `an older or repeated mount is never started, nor bound`() {
        assertThat(sut.accept(5)).isTrue()
        assertThat(sut.accept(5)).isFalse()
        assertThat(sut.accept(4)).isFalse()
        assertThat(sut.bind(4)).isFalse()
        // Mount 6 arrived while 5 waited for the shell: 5 may not bind any more
        sut.accept(6)
        assertThat(sut.bind(5)).isFalse()
        assertThat(sut.bind(6)).isTrue()
        assertThat(sut.bind(6)).isFalse()
    }

    @Test
    fun `with nothing bound every request is gone`() {
        assertThat(sut.request("host-1")).isEqualTo(Decision.Gone)
        sut.accept(1)
        assertThat(sut.request("host-1")).isEqualTo(Decision.Gone)
    }

    @Test
    fun `at most 32 requests wait, an id twice is refused, and one the shell gave up on is forgotten`() {
        sut.accept(1)
        sut.bind(1)
        repeat(SpiralPostWire.MAX_IN_FLIGHT) { assertThat(sut.request("host-$it")).isEqualTo(Decision.Forward(1)) }
        assertThat(sut.request("host-x")).isEqualTo(Decision.Busy)
        sut.reply(1, "host-0")
        assertThat(sut.request("host-1")).isEqualTo(Decision.Busy)
        assertThat(sut.request("host-0")).isEqualTo(Decision.Forward(1))
        now += SpiralPostMountState.FORGET_AFTER_MILLIS + 1
        assertThat(sut.request("host-late")).isEqualTo(Decision.Forward(1))
        assertThat(sut.reply(1, "host-5")).isFalse()
    }
}
