/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.appnav.spiral

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** W2 § 5.2: the «Loading…» of a link that asks the server first. */
class SpiralLinkLookupTest {
    @Test
    fun `it runs while the server is asked, and ends with the answer, whatever follows waits for`() = runTest {
        val lookup = SpiralLinkLookup()
        val answer = CompletableDeferred<String>()
        var followed: String? = null
        lookup.launch(backgroundScope, ask = { answer.await() }, then = {
            followed = it
            awaitCancellation()
        })
        runCurrent()
        assertThat(lookup.isRunning.value).isTrue()
        answer.complete("profile")
        runCurrent()
        assertThat(lookup.isRunning.value).isFalse()
        assertThat(followed).isEqualTo("profile")
    }

    @Test
    fun `cancelled from the dialog, nothing follows`() = runTest {
        val lookup = SpiralLinkLookup()
        val answer = CompletableDeferred<String>()
        var followed = false
        lookup.launch(backgroundScope, ask = { answer.await() }, then = { followed = true })
        runCurrent()
        lookup.cancel()
        answer.complete("profile")
        runCurrent()
        assertThat(lookup.isRunning.value).isFalse()
        assertThat(followed).isFalse()
    }

    @Test
    fun `a newer link replaces the former, and the former's end doesn't hide the newer's loading`() = runTest {
        val lookup = SpiralLinkLookup()
        val first = CompletableDeferred<String>()
        val second = CompletableDeferred<String>()
        val followed = mutableListOf<String>()
        lookup.launch(backgroundScope, ask = { first.await() }, then = { followed += it })
        runCurrent()
        lookup.launch(backgroundScope, ask = { second.await() }, then = { followed += it })
        runCurrent()
        first.complete("first")
        runCurrent()
        assertThat(lookup.isRunning.value).isTrue()
        second.complete("second")
        runCurrent()
        assertThat(lookup.isRunning.value).isFalse()
        assertThat(followed).containsExactly("second")
    }
}
