/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.session

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** K1–K3 § 4.5 K2b-3: the wait ends, the work doesn't, and what nobody waits for is undone once. */
@OptIn(ExperimentalCoroutinesApi::class)
class BoundedTest {
    @Test
    fun `work within the bound is done, and nothing is undone`() = runTest {
        val undone = mutableListOf<String>()
        val result = bounded(backgroundScope, 1.seconds, undoLate = { undone += it }) {
            delay(100)
            "connected"
        }
        settle()
        assertThat(result).isEqualTo(StepResult.Done("connected"))
        assertThat(undone).isEmpty()
    }

    @Test
    fun `a timeout ends the wait, not the work`() = runTest {
        var isFinished = false
        var wasCancelled = false
        val result = bounded(backgroundScope, 100.milliseconds) {
            try {
                delay(1_000)
                isFinished = true
            } catch (e: CancellationException) {
                wasCancelled = true
                throw e
            }
        }
        assertThat(result).isEqualTo(StepResult.TimedOut)
        assertThat(isFinished).isFalse()

        settle()
        assertThat(isFinished).isTrue()
        assertThat(wasCancelled).isFalse()
    }

    @Test
    fun `a connect that lands after its deadline is undone where it lands, once`() = runTest {
        val undone = mutableListOf<String>()
        val result = bounded(backgroundScope, 15.seconds, undoLate = { undone += it }) {
            delay(20_000)
            "late room"
        }
        assertThat(result).isEqualTo(StepResult.TimedOut)
        assertThat(undone).isEmpty()

        settle()
        assertThat(undone).containsExactly("late room")
    }

    @Test
    fun `work that lands in the same instant as the deadline is undone once, by the caller leaving`() = runTest {
        val undone = mutableListOf<String>()
        // Both wake at 100 ms, the work first: its result is in, but the timeout ends the caller's wait before it resumes
        val result = bounded(backgroundScope, 100.milliseconds, undoLate = { undone += it }) {
            delay(100)
            "room"
        }
        settle()
        assertThat(result).isEqualTo(StepResult.TimedOut)
        // Once: an undo by the work and another by the caller would be two
        assertThat(undone).containsExactly("room")
    }

    @Test
    fun `an undo that fails is logged, never thrown, late or in the same instant`() = runTest {
        val late = bounded(backgroundScope, 100.milliseconds, undoLate = { error("undo failed") }) {
            delay(1_000)
            "late room"
        }
        val sameInstant = bounded(backgroundScope, 100.milliseconds, undoLate = { error("undo failed") }) {
            delay(100)
            "room"
        }
        // A throw from either undo would fail the test as an uncaught exception of the background scope
        settle()
        assertThat(late).isEqualTo(StepResult.TimedOut)
        assertThat(sameInstant).isEqualTo(StepResult.TimedOut)
    }

    @Test
    fun `the work's scope going is the work's failure, not the caller's cancellation`() = runTest {
        val workScope = CoroutineScope(Job() + StandardTestDispatcher(testScheduler))
        var result: StepResult<String>? = null
        val caller = launch {
            result = bounded(workScope, 10.seconds) {
                delay(5_000)
                "room"
            }
        }
        runCurrent()
        workScope.cancel()
        caller.join()
        assertThat(caller.isCancelled).isFalse()
        assertThat((result as? StepResult.Failed)?.cause).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `an Error isn't a failure of the work, it is thrown`() = runTest {
        val workScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val error = StackOverflowError("deep")
        val thrown = try {
            bounded<String>(workScope, 1.seconds) { throw error }
            null
        } catch (e: StackOverflowError) {
            e
        }
        // A copy, with the stack recovered across the await
        assertThat(thrown).isInstanceOf(StackOverflowError::class.java)
        assertThat(thrown?.message).isEqualTo(error.message)
    }

    @Test
    fun `a caller that is cancelled rethrows, and the work's result is undone when it lands`() = runTest {
        val undone = mutableListOf<String>()
        var thrown: Throwable? = null
        val caller = launch {
            try {
                bounded(backgroundScope, 15.seconds, undoLate = { undone += it }) {
                    delay(1_000)
                    "room"
                }
            } catch (e: CancellationException) {
                thrown = e
                throw e
            }
        }
        runCurrent()
        caller.cancel()
        caller.join()
        assertThat(thrown).isInstanceOf(CancellationException::class.java)

        settle()
        assertThat(undone).containsExactly("room")
    }

    @Test
    fun `a cancellation thrown by the work is its failure`() = runTest {
        val cancellation = CancellationException("the room's scope went")
        val result = bounded<String>(backgroundScope, 1.seconds) { throw cancellation }
        assertThat(result).isEqualTo(StepResult.Failed(cancellation))
    }

    @Test
    fun `a failure is reported and nothing is undone, late or not`() = runTest {
        val undone = mutableListOf<String>()
        val failure = IllegalStateException("no")
        assertThat(bounded<String>(backgroundScope, 1.seconds, undoLate = { undone += it }) { throw failure })
            .isEqualTo(StepResult.Failed(failure))

        val late = bounded<String>(backgroundScope, 100.milliseconds, undoLate = { undone += it }) {
            delay(1_000)
            throw failure
        }
        settle()
        assertThat(late).isEqualTo(StepResult.TimedOut)
        assertThat(undone).isEmpty()
    }

    /** advanceUntilIdle leaves the background scope's work alone: time is moved past every step here instead. */
    private fun TestScope.settle() {
        advanceTimeBy(1.minutes)
        runCurrent()
    }

    @Test
    fun `the bounds are W7's table`() {
        val bounds = CallBounds()
        assertThat(bounds.join).isEqualTo(40.seconds)
        assertThat(bounds.read).isEqualTo(15.seconds)
        assertThat(bounds.credentials).isEqualTo(10.seconds)
        assertThat(bounds.connect).isEqualTo(15.seconds)
        assertThat(bounds.publish).isEqualTo(10.seconds)
        assertThat(bounds.ring).isEqualTo(30.seconds)
        assertThat(bounds.reconnecting).isEqualTo(30.seconds)
        assertThat(bounds.peerWait).isEqualTo(10.seconds)
        assertThat(bounds.silence).isEqualTo(1.seconds)
        assertThat(bounds.leave).isEqualTo(4.seconds)
        assertThat(bounds.disconnect).isEqualTo(2.seconds)
        assertThat(bounds.subscriptionRetryFirst).isEqualTo(1.seconds)
        assertThat(bounds.subscriptionRetryMax).isEqualTo(8.seconds)
    }
}
