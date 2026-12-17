/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.cache

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.preferences.impl.store.spiral.DefaultSpiralSessionDataStores
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The feed's last answer is the account's: kept across launches and session graphs, read before the settings need it, gone with the session. */
class DataStoreFeedAnswerStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val sessionId = SessionId("@alice:spiral.md")
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The session: its coroutine scope, which sign-out cancels. */
    private val session = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The app's one holder of the per-account files, as the process has it. */
    private val dataStores by lazy {
        DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO, signedInUserIds = { listOf(sessionId.value) })
    }

    @After
    fun tearDown() {
        session.cancel()
        app.cancel()
    }

    /** A session graph's store: each graph makes one, over the holder's one DataStore. */
    private fun storeOfAGraph(hasFirstPage: () -> Boolean = { false }) = DataStoreFeedAnswerStore(
        store = dataStores.get(sessionId, SpiralSessionFile.FeedAnswer, session),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        io = Dispatchers.IO,
        hasFirstPage = hasFirstPage,
    )

    @Test
    fun `nothing kept is on only when the feed had given a first page, looked at off the main thread with the file's read`() = runBlocking {
        val threads = mutableListOf<String>()
        val withPage = storeOfAGraph {
            threads += Thread.currentThread().name
            true
        }
        assertThat(withPage.loaded()).isTrue()
        // isOn() itself never looks at the disk
        withPage.isOn()
        assertThat(threads).hasSize(1)
        assertThat(threads.single()).doesNotContain("main")
        assertThat(storeOfAGraph { false }.loaded()).isFalse()
    }

    @Test
    fun `an answer kept is the next graph's, whatever the first page says, while the first graph's store is alive`() = runBlocking {
        val first = storeOfAGraph()
        first.loaded()
        first.keep(isOn = false)
        first.awaitWrites()
        // An activity made anew, the app reopened from the launcher: a second graph while the first one's scope is still alive
        val second = storeOfAGraph { true }
        assertThat(second.loaded()).isFalse()
        second.keep(isOn = true)
        second.awaitWrites()
        assertThat(storeOfAGraph().loaded()).isTrue()
    }

    @Test
    fun `an answer after sign-out is not written back, and the file goes with the session`() = runBlocking {
        val store = storeOfAGraph()
        store.loaded()
        store.keep(isOn = true)
        store.awaitWrites()
        val file = directory.root.listFiles()!!.single { it.name.endsWith("_spiral-feed.preferences_pb") }
        // Sign-out: the session's scope ends, then its row is removed
        session.cancel()
        dataStores.onSessionRemoved(sessionId.value)
        assertThat(file.exists()).isFalse()
        // The read of a settings page that was open, answering late
        store.keep(isOn = false)
        store.awaitWrites()
        assertThat(file.exists()).isFalse()
    }

    private suspend fun DataStoreFeedAnswerStore.loaded(): Boolean {
        withTimeout(5_000) { while (!isLoaded.value) delay(10) }
        return isOn()!!
    }
}
