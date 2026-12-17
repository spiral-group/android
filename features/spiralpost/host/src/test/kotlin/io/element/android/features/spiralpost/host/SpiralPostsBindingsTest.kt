/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralpost.host.client.SpiralPostsBindings
import org.junit.Test

/** Who uses `:posts`: bound for the first user, unbound after the last, whatever the binding went through between. */
class SpiralPostsBindingsTest {
    private val calls = mutableListOf<String>()
    private val bindings = SpiralPostsBindings(bind = { calls += "bind" }, unbind = { calls += "unbind" })

    @Test
    fun `a binding that died comes back for a room and its thread, and the thread's close leaves the room's`() {
        bindings.connect()
        bindings.connect()
        bindings.bindingDied()
        assertThat(calls).containsExactly("bind", "unbind", "bind").inOrder()
        // The thread closes: the room still plays posts
        bindings.disconnect()
        assertThat(calls).containsExactly("bind", "unbind", "bind").inOrder()
        bindings.disconnect()
        assertThat(calls.last()).isEqualTo("unbind")
        assertThat(bindings.isBound).isFalse()
    }

    @Test
    fun `a dead binding nobody uses is let go and not made again, and a rebind keeps the users`() {
        bindings.bindingDied()
        assertThat(calls).containsExactly("unbind")
        calls.clear()
        bindings.rebind()
        assertThat(calls).isEmpty()
        bindings.connect()
        bindings.rebind()
        bindings.disconnect()
        assertThat(calls).containsExactly("bind", "unbind", "bind", "unbind").inOrder()
        bindings.disconnect()
        assertThat(calls).hasSize(4)
    }
}
