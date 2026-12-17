/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.platformsync.test

import kotlinx.coroutines.CoroutineDispatcher
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * How a fake core of the platform sync (R1's feed and Agents tab cores) hands what it asked for to its store: after the step, never on
 * the caller's stack, in order, as the SDK's core does from a thread of its own. [executor] says where: [onOwnThread] as the SDK, or a
 * test dispatcher's executor, so that a test on virtual time gets the batches when it runs its dispatcher.
 */
class CoreDelivery(private val executor: Executor) {
    private val handed = AtomicLong()
    private val delivered = AtomicLong()
    private val monitor = Object()

    /** Batches handed over so far. */
    val handedOver: Long get() = handed.get()

    /** Hands [batch] to [deliver] later, after the batches handed before it. */
    fun <T> handOver(batch: T, deliver: (T) -> Unit) {
        handed.incrementAndGet()
        executor.execute {
            try {
                deliver(batch)
            } finally {
                synchronized(monitor) {
                    delivered.incrementAndGet()
                    monitor.notifyAll()
                }
            }
        }
    }

    /** Waits until every batch handed over so far was delivered; fails after [timeoutMillis]. */
    fun awaitDelivered(timeoutMillis: Long = 5_000) {
        val target = handed.get()
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        synchronized(monitor) {
            while (delivered.get() < target) {
                val left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
                check(left > 0) { "${target - delivered.get()} batches of effects were not delivered in $timeoutMillis ms" }
                monitor.wait(left)
            }
        }
    }

    /**
     * Delivers through [dispatcher] once a test set it (a `StandardTestDispatcher` of its scheduler): the batches come when the test runs
     * its dispatcher, after the step that asked, in virtual time. A batch handed over before that fails.
     */
    class OnDispatcher : Executor {
        @Volatile var dispatcher: CoroutineDispatcher? = null

        override fun execute(command: Runnable) {
            val dispatcher = checkNotNull(dispatcher) { "no dispatcher to deliver the effects on yet" }
            dispatcher.dispatch(kotlin.coroutines.EmptyCoroutineContext, command)
        }
    }

    companion object {
        /** A thread of its own, as the SDK's core delivers. */
        fun onOwnThread(): CoreDelivery = CoreDelivery(
            Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "fake-core-effects").apply { isDaemon = true } }
        )
    }
}
