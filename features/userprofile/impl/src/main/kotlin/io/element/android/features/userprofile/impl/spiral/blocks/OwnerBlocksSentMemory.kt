/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.userprofile.impl.spiral.blocks

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.matrix.api.spiral.PerClientMemory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/**
 * The owner's blocks as the agents have them, for each Matrix client, as long as that client lives ([ClientBlocks]).
 *
 * The session graph, and the [SpiralOwnerBlocksSync] in it, is made anew with every session node, so with every activity the
 * system recreates while the process lives (a font or language change, for one). The Matrix client outlives those graphs, and so
 * does what the agents were told during its life: a new graph's sync finds here that the list it would read and send went
 * already, and asks neither the homeserver for `m.ignored_user_list` nor the platform to store it again. A new client, a new
 * sign-in or a new launch, starts with nothing here, so the list still goes once on every launch (`OwnerBlocksSync.swift`).
 * Keyed by the client instance, which is let go with it ([PerClientMemory]).
 */
@SingleIn(AppScope::class)
@Inject
class OwnerBlocksSentMemory : PerClientMemory<ClientBlocks>(::ClientBlocks)

/**
 * One client's: what was sent, and the resyncs asked. A resync is asked here, not of one graph's sync, so that it reaches whichever
 * graph runs now or next (the contact eraser keeps the graph's instance it was made with, and may outlive that graph).
 */
class ClientBlocks {
    private class Sent(val list: Set<String>, val resyncsBefore: Int)

    private val resyncCount = MutableStateFlow(0)

    /**
     * Held through each PUT of this client's list, whichever session graph sends it: an old graph's PUT still on its way when the
     * activity is recreated would otherwise race the new graph's, and the server, applying the older list last, would leave the agents
     * with it until the next change. One at a time, each new PUT starts after the last one's answer, so the newest list goes last.
     */
    val sending = Mutex()

    /** Grows by one with every resync asked; a sync running sends the list again on each. */
    val resyncs: StateFlow<Int> = resyncCount.asStateFlow()

    /**
     * `null`: nothing sent during this client's life, so nothing is known of what the agents have and the list is read and sent. An
     * empty list is an answer: the server said nobody is blocked, and the agents were told so.
     */
    private var sent: Sent? = null

    fun resync() {
        resyncCount.update { it + 1 }
    }

    /** [resyncsBefore]: [resyncs] as it was before the PUT went; a resync asked during it is not answered by it. */
    @Synchronized
    fun remember(list: Set<String>, resyncsBefore: Int) {
        sent = Sent(list, resyncsBefore)
    }

    /** A PUT that may or may not have landed: what the agents have is unknown again. */
    @Synchronized
    fun forget() {
        sent = null
    }

    /** What the agents have, as far as this client knows: a list sent, with no resync asked since it went. */
    @Synchronized
    fun current(): Set<String>? = sent?.takeIf { it.resyncsBefore == resyncCount.value }?.list
}
