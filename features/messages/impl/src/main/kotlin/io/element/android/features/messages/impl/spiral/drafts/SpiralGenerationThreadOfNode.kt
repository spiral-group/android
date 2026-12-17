/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.drafts

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bumble.appyx.core.node.Node
import io.element.android.features.spiralpost.api.SpiralOpenedThreads
import io.element.android.libraries.matrix.api.core.ThreadId
import io.element.android.libraries.matrix.api.core.asEventId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/**
 * A thread's screen as a generation thread (I6 § 2.6.8): opened over a room, it closes once its draft was sent, onto the post when one
 * went into that room; gone, it is forgotten, for the node's whole life rather than while it is drawn (a screen pushed over it keeps it).
 */
internal fun Node.spiralGenerationThread(hosts: SpiralPostHosts, threadId: ThreadId) {
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onCreate(owner: LifecycleOwner) {
            hosts.closeRequests(threadId).onEach { hosts.closeThread(threadId, ::navigateUp) }.launchIn(lifecycleScope)
        }

        override fun onDestroy(owner: LifecycleOwner) = hosts.threadClosed(threadId)
    })
}

/** [threadId]'s requests to close, and no other thread's. */
internal fun SpiralOpenedThreads.closeRequestsFor(threadId: ThreadId): Flow<Unit> = closeRequests.filter { it == threadId.asEventId() }.map {}

/** Whether the composer of [threadId]'s screen offers its «+»: not when the thread was opened over a room (I6 § 2.2 step 7). */
internal fun SpiralOpenedThreads.attaches(threadId: ThreadId): Boolean = overRoom(threadId.asEventId()) == null
