/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.feed.impl.components

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.di.SessionScope
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether the feed is what the person sees: Latest while its tab is on screen, or one of the Feed's pages. A held post opens its page
 * only then, and is said in a snackbar anywhere else (operator, 2026-11-28: «Лише на стрічці, інакше сповіщення»).
 */
@SingleIn(SessionScope::class)
@Inject
class FeedOnScreen {
    private val shown = AtomicInteger()

    val isShown: Boolean get() = shown.get() > 0

    /** While a feed screen is started; close it when it stops. Closing twice counts once. */
    fun show(): AutoCloseable {
        shown.incrementAndGet()
        val isClosed = AtomicBoolean()
        return AutoCloseable { if (!isClosed.getAndSet(true)) shown.decrementAndGet() }
    }

    /** Counts a page while its lifecycle is started. */
    fun observer(): DefaultLifecycleObserver = object : DefaultLifecycleObserver {
        private var current: AutoCloseable? = null

        override fun onStart(owner: LifecycleOwner) {
            current?.close()
            current = show()
        }

        override fun onStop(owner: LifecycleOwner) {
            current?.close()
            current = null
        }
    }
}
