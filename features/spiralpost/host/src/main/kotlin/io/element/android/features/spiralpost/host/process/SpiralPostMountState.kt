/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.process

import io.element.android.features.spiralpost.host.ipc.SpiralPostWire

/**
 * One slot's mounts in `:posts` (main thread only): which generation the post's requests belong to, and which of them wait for the main
 * process's answer.
 *
 * A mount is **accepted** when it arrives (only if newer than every one before), which unbinds whatever ran: from then on the page's
 * requests are answered `gone`. It is **bound** only once the shell has dropped the old frame, so nothing the old post sends can ever go
 * out under the new post's generation (review H1). A request is forwarded under the bound generation, at most
 * [SpiralPostWire.MAX_IN_FLIGHT] at once; an id the shell has given up on (30 s) is forgotten.
 */
class SpiralPostMountState(private val nowMillis: () -> Long) {
    sealed interface Decision {
        data class Forward(val generation: Long) : Decision

        data object Gone : Decision

        data object Busy : Decision
    }

    /** The generation the page's requests go out under; [NONE] while no mount owns them. */
    var bound = NONE
        private set

    /** The newest mount the main process sent here. */
    var newest = NONE
        private set

    private val inFlight = LinkedHashMap<String, Long>()

    /** A mount arrives: whether to start it. Unbinds what ran; the ids to answer `gone` are returned by [unbind]. */
    fun accept(generation: Long): Boolean {
        if (generation <= newest) return false
        newest = generation
        return true
    }

    /** The shell has dropped the old frame: [generation]'s requests may go out now, if it is still the newest. */
    fun bind(generation: Long): Boolean {
        if (generation != newest || bound != NONE) return false
        bound = generation
        return true
    }

    /** Nothing is bound any more. The ids still waiting, for the caller to answer `gone`. */
    fun unbind(): List<String> {
        bound = NONE
        return inFlight.keys.toList().also { inFlight.clear() }
    }

    fun request(id: String): Decision {
        if (bound == NONE) return Decision.Gone
        val now = nowMillis()
        inFlight.entries.removeAll { now - it.value > FORGET_AFTER_MILLIS }
        if (inFlight.size >= SpiralPostWire.MAX_IN_FLIGHT || inFlight.containsKey(id)) return Decision.Busy
        inFlight[id] = now
        return Decision.Forward(bound)
    }

    /** Whether the main process's answer for [id] of [generation] goes to the page: only for the bound mount, once. */
    fun reply(generation: Long, id: String): Boolean = generation == bound && bound != NONE && inFlight.remove(id) != null

    companion object {
        const val NONE = 0L
        const val FORGET_AFTER_MILLIS = 30_000L
    }
}
