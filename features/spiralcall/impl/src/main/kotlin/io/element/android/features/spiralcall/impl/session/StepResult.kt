/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import io.element.android.libraries.core.extensions.runCatchingExceptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/** Why a bounded step gave nothing. */
sealed interface StepResult<out T> {
    data class Done<T>(val value: T) : StepResult<T>
    data class Failed(val cause: Throwable) : StepResult<Nothing>
    data object TimedOut : StepResult<Nothing>
}

/**
 * Waits for [work] at most [timeout] (K1–K3 § 4.3). The wait ends, the work doesn't: a cancelled join would free the Rust
 * future half way and may leave a membership on the server (W7 § 3). So [scope] must outlive the call's screen and the
 * session, and a result nobody waits for any more is undone: [undoLate] gets every value that isn't returned as
 * [StepResult.Done], once, whether the work landed after the deadline (a late connect disconnects itself, iOS
 * `LateConnectRace`) or in the same instant, or the caller was cancelled.
 *
 * A [CancellationException] of the work (LiveKit throws one from `connect` when the room goes), or of [scope] going, is a
 * failure of the work; one of the caller is rethrown. An [Error] isn't caught. An [undoLate] that fails is logged, never thrown.
 */
suspend fun <T> bounded(
    scope: CoroutineScope,
    timeout: Duration,
    undoLate: (suspend (T) -> Unit)? = null,
    work: suspend () -> T,
): StepResult<T> {
    // OPEN until one side settles it: the work with its result, or the caller with LEFT. The loser undoes.
    val settled = AtomicReference<Any>(OPEN)
    val step = scope.async(start = CoroutineStart.UNDISPATCHED) {
        @Suppress("TooGenericExceptionCaught")
        val result = try {
            StepResult.Done(work())
        } catch (e: Exception) {
            StepResult.Failed(e)
        }
        // The caller left first: nobody will read this result
        if (!settled.compareAndSet(OPEN, result) && result is StepResult.Done) undo(undoLate, result.value)
        result
    }
    val result = try {
        withTimeoutOrNull(timeout) { step.await() }
    } catch (e: CancellationException) {
        leave(settled, scope, undoLate)
        // The caller's own is rethrown; else the step was cancelled with its scope
        currentCoroutineContext().ensureActive()
        return StepResult.Failed(e)
    }
    if (result != null) return result
    leave(settled, scope, undoLate)
    return StepResult.TimedOut
}

/** The caller stops waiting. A result that landed in the same instant is nobody's either: undone too. */
private fun <T> leave(settled: AtomicReference<Any>, scope: CoroutineScope, undoLate: (suspend (T) -> Unit)?) {
    if (settled.compareAndSet(OPEN, LEFT)) return
    @Suppress("UNCHECKED_CAST")
    val landed = settled.get() as StepResult<T>
    if (landed is StepResult.Done && undoLate != null) scope.launch { undo(undoLate, landed.value) }
}

private suspend fun <T> undo(undoLate: (suspend (T) -> Unit)?, value: T) {
    runCatchingExceptions { undoLate?.invoke(value) }
        .onFailure { Timber.w("A late step's undo failed: %s", it.javaClass.simpleName) }
}

private val OPEN = Any()
private val LEFT = Any()
