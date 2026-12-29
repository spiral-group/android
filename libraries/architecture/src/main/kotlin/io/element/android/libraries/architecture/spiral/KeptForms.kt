/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.architecture.spiral

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * AGENT-PLATFORM (1.0.5, iOS `75c427dfeb`, «a route waits only behind a form a chat keeps»): a route from outside (a notification tap, a
 * link, a share) waits while a chat holds a form the person is in the middle of: Report a message, or this session's verification on
 * its recovery key or its reset. The person finishes there, or cancels, then the route goes on. Every other form of a chat (Report the
 * room, Decline and block) holds nothing and goes with the chat the route replaces.
 *
 * Each form is held under its own key while it is up, and let go when it closes or goes with its chat.
 */
@SingleIn(AppScope::class)
@Inject
class KeptForms {
    private val held = MutableStateFlow<Set<Any>>(emptySet())
    private var waiting = 0

    /** Holds a form under [key], or lets it go. */
    fun hold(key: Any, isHeld: Boolean) = held.update { if (isHeld) it + key else it - key }

    /**
     * Waits while a form is held. Of the routes that waited, only the newest goes on: whether this one does. On the main thread, as the
     * routes are.
     */
    suspend fun awaitNone(): Boolean {
        // Counted even when it goes on at once: a route that waited and hasn't run again yet is older, and doesn't go
        val route = ++waiting
        if (held.value.isEmpty()) return true
        held.first { it.isEmpty() }
        return route == waiting
    }
}
