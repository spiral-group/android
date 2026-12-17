/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.host.client

import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady
import io.element.android.libraries.spiralrules.posts.SpiralPostBackoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * `:posts` bound again after a failure a moment may cure (I3d; the fallback card's review, 2026-12-04): a bind the system refused,
 * the dead proxy not applied. 2, 4, 8, 16, 32, then 60 s apart ([SpiralPostBackoff]) from the first such failure until `:posts` is live,
 * and at once when the reader asks (Retry). The count starts again only once `:posts` stayed live a minute ([STAYS_LIVE_MILLIS]): one
 * that says live and fails again at once, as a broken or hostile `:posts` could, keeps backing off instead of a bind every 2 s. A
 * refusal for good (the filter, the gate) is never retried: no bind changes it. In the background nothing is tried, since nobody sees a
 * post there; a retry due meanwhile is tried at once back in the foreground.
 *
 * @param scope where the wait runs.
 * @param timeouts the relay's own verdicts when `:posts` never answered a bind ([SpiralPostsRelay.connectTimeouts]): each is a
 *   transient failure like the others, so the card's «Connecting» that timed out is bound again, not left failed.
 * @param rebind binds `:posts` again for the same users; it takes its owner's lock, so it is never called under this one's.
 */
internal class SpiralPostsRetry(
    private val scope: CoroutineScope,
    timeouts: Flow<SpiralPostsReady>,
    private val rebind: () -> Unit,
) {
    private val lock = Any()
    private var failures = 0
    private var pending: Job? = null

    // Live since the last verdict: the count starts again when it stays so
    private var staysLive: Job? = null
    private var isForeground = true

    // A retry was due, or waiting, when the app left the foreground
    private var isDueOnReturn = false

    init {
        scope.launch { timeouts.collect(::onVerdict) }
    }

    /** What `:posts`, or a bind that failed, said: a transient failure waits and binds again; anything else ends the wait. */
    fun onVerdict(ready: SpiralPostsReady) {
        synchronized(lock) {
            cancelPending()
            staysLive?.cancel()
            staysLive = null
            isDueOnReturn = false
            if (ready.isLive) {
                staysLive = scope.launch {
                    delay(STAYS_LIVE_MILLIS.milliseconds)
                    synchronized(lock) {
                        if (staysLive === coroutineContext[Job]) failures = 0
                    }
                }
                return
            }
            // A refusal for good ends the wait and forgets nothing: one alternating it with failures would bind every 2 s. The honest
            // ways out start the count again: nobody using `:posts` any more ([reset]), or a new WebView judged anew
            if (!ready.isTransient) return
            failures++
            if (isForeground) schedule(SpiralPostBackoff.delayMillis(failures)) else isDueOnReturn = true
        }
    }

    /** The reader asked (Retry): bound again now, if a retry is waiting; whether it was. */
    fun now(): Boolean {
        val job = synchronized(lock) { pending } ?: return false
        if (!take(job)) return false
        job.cancel()
        rebind()
        return true
    }

    /** The app left the foreground, or came back: a waiting retry is held in the background and tried at once on return. */
    fun setForeground(foreground: Boolean) {
        val isDue = synchronized(lock) {
            if (foreground == isForeground) return
            isForeground = foreground
            if (!foreground) {
                isDueOnReturn = isDueOnReturn || pending != null
                cancelPending()
                return
            }
            isDueOnReturn.also { isDueOnReturn = false }
        }
        if (isDue) rebind()
    }

    /** Nobody uses `:posts` any more: no retry waits, and the next failure counts from one. */
    fun reset() {
        synchronized(lock) {
            cancelPending()
            staysLive?.cancel()
            staysLive = null
            isDueOnReturn = false
            failures = 0
        }
    }

    // Under `lock`
    private fun schedule(waitMillis: Long) {
        pending = scope.launch {
            delay(waitMillis.milliseconds)
            if (take(coroutineContext[Job])) rebind()
        }
    }

    // Under `lock`
    private fun cancelPending() {
        pending?.cancel()
        pending = null
    }

    // The waiting retry is used once: by its own wait or by the reader's Retry, never both
    private fun take(job: Job?): Boolean = synchronized(lock) {
        if (job == null || pending !== job) return false
        pending = null
        true
    }

    private companion object {
        /** How long `:posts` stays live before its failures are forgotten: the longest wait between binds ([SpiralPostBackoff]). */
        const val STAYS_LIVE_MILLIS = 60_000L
    }
}
