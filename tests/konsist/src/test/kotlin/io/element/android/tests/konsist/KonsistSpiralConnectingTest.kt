/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/**
 * «Connecting…» in the room header, the chats' title and the calls' comes from one source, SyncConnection, so they can never disagree
 * (operator, 2026-12-12, as iOS's `isConnectingPublisher`); Element's offline banner and syncing indicator are gone in its favour.
 */
class KonsistSpiralConnectingTest {
    private val files = Konsist.scopeFromProduction().files

    @Test
    fun `the screens that say connecting take it from the one source`() {
        val users = files.filter { it.text.contains("syncConnection.isConnecting()") }.map { it.name }
        assertThat(users).containsExactly("MessagesPresenter", "ChatsPresenter", "CallsTabPresenter")
        // Remembered: a stream started on every recomposition would begin at the raw state, skipping the 1 s grace, and a blip
        // would flash «Connecting…»
        val unremembered = files.filter {
            it.text.contains("syncConnection.isConnecting()") && !it.text.contains("remember { syncConnection.isConnecting() }")
        }.map { it.name }
        assertThat(unremembered).isEmpty()
    }

    @Test
    fun `nothing else turns the SDK's sync indicator into something shown`() {
        val readers = files
            .filter { !it.path.contains("/libraries/matrix/") }
            .filter { it.text.contains("roomListService.syncIndicator") || it.text.contains(".syncIndicator.") }
            .map { it.name }
        // LoggedInPresenter is upstream's, kept as it is: it still feeds SyncStateView, which nothing draws (the next test)
        assertThat(readers).containsExactly("SyncConnection", "LoggedInPresenter")
    }

    @Test
    fun `no offline banner or syncing indicator is drawn anywhere`() {
        val calls = Regex("""(?<!fun )\b(ConnectivityIndicatorContainer|SyncStateView)\(""")
        val callers = files
            .filter { calls.containsMatchIn(it.text) }
            // Their own files: the declarations and their previews, as upstream has them
            .filter { it.name != "ConnectivityIndicatorContainer" && it.name != "SyncStateView" }
            .map { it.name }
        assertThat(callers).isEmpty()
    }
}
