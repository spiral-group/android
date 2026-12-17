/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.client

/**
 * Who uses `:posts` (W9 § 8): bound for the first user, unbound after the last. A binding that died is made again for the same users,
 * so a room and the thread opened over it keep their two counts: the thread's close must not unbind `:posts` under the room
 * (I3d review, 2026-12-05). Not thread-safe: its owner holds the lock.
 *
 * @param bind binds `:posts`.
 * @param unbind lets the binding go, a dead one too.
 */
internal class SpiralPostsBindings(private val bind: () -> Unit, private val unbind: () -> Unit) {
    var users = 0
        private set

    val isBound: Boolean get() = users > 0

    fun connect() {
        if (users++ == 0) bind()
    }

    fun disconnect() {
        if (users == 0) return
        if (--users == 0) unbind()
    }

    /** The binding died (its process' package was updated, say): it goes, and comes back for whoever still uses it. */
    fun bindingDied() {
        unbind()
        if (users > 0) bind()
    }

    /** Bound again, for the same users: `:posts` is made anew and judges the phone again. */
    fun rebind() {
        if (users == 0) return
        unbind()
        bind()
    }
}
