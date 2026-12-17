/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What a link asks the server before it opens anything, such as an invitation opened by someone signed in (W2, § 5.2). One at a time: a
 * newer link cancels the former. The person can cancel it too, from the dialog that shows when it takes long.
 */
class SpiralLinkLookup {
    private val mutableIsRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = mutableIsRunning.asStateFlow()
    private var job: Job? = null

    /** [ask]s the server, then goes on with its answer. The «Loading…» ends with the answer: what follows may wait, for Home say. */
    fun <T> launch(scope: CoroutineScope, ask: suspend () -> T, then: suspend (T) -> Unit) {
        job?.cancel()
        val newJob = scope.launch(start = CoroutineStart.LAZY) {
            val answer = try {
                ask()
            } finally {
                if (job == coroutineContext[Job]) mutableIsRunning.value = false
            }
            then(answer)
        }
        job = newJob
        mutableIsRunning.value = true
        newJob.start()
    }

    fun cancel() {
        job?.cancel()
        job = null
        mutableIsRunning.value = false
    }
}
