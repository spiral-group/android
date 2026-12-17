/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.preferences.impl.store.spiral

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** One DataStore per account file for the process; each session sees it while it lasts; removal empties and deletes it, in order. */
class DefaultSpiralSessionDataStoresTest {
    @get:Rule
    val directory = TemporaryFolder()

    private val alice = SessionId("@alice:spiral.md")
    private val bob = SessionId("@bob:spiral.md")
    private val key = booleanPreferencesKey("k")
    private val app = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = app.cancel()

    private fun dataStores(signedIn: suspend () -> List<String> = { listOf(alice.value, bob.value) }) =
        DefaultSpiralSessionDataStores({ directory.root }, app, Dispatchers.IO, signedIn)

    /** A session: its coroutine scope, which sign-out cancels. */
    private fun aSession() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Test
    fun `two session graphs of one account work on one store, so DataStore sees one over the file`() = runBlocking {
        val holder = dataStores()
        val session = aSession()
        holder.get(alice, SpiralSessionFile.FeedAnswer, session).edit { it[key] = true }
        // A second graph over the same session, while the first one's store is alive
        assertThat(holder.get(alice, SpiralSessionFile.FeedAnswer, session).data.first()[key]).isTrue()
        assertThat(holder.get(bob, SpiralSessionFile.FeedAnswer, session).data.first()[key]).isNull()
    }

    @Test
    fun `a removed session's view reads nothing and writes nothing, its files go, and a new session starts afresh`() = runBlocking {
        val holder = dataStores()
        val old = aSession()
        val kept = holder.get(alice, SpiralSessionFile.SignInMethods, old)
        kept.edit { it[key] = true }
        holder.get(bob, SpiralSessionFile.FeedAnswer, aSession()).edit { it[key] = true }
        // Sign-out: the session's scope ends, then its row is removed
        old.cancel()
        holder.onSessionRemoved(alice.value)
        assertThat(names()).containsExactly(fileOf(bob, SpiralSessionFile.FeedAnswer))
        kept.edit { it[key] = false }
        assertThat(kept.data.first()[key]).isNull()
        assertThat(names()).containsExactly(fileOf(bob, SpiralSessionFile.FeedAnswer))
        // A graph of the old session that asks only now gets nothing live
        holder.get(alice, SpiralSessionFile.SignInMethods, old).edit { it[key] = true }
        assertThat(names()).containsExactly(fileOf(bob, SpiralSessionFile.FeedAnswer))
        // Signed in again in the same process: a fresh file
        val again = holder.get(alice, SpiralSessionFile.SignInMethods, aSession())
        assertThat(again.data.first()[key]).isNull()
        again.edit { it[key] = false }
        assertThat(again.data.first()[key]).isFalse()
        assertThat(names()).contains(fileOf(alice, SpiralSessionFile.SignInMethods))
    }

    @Test
    fun `a removal waits for a write on its way, then empties and deletes the file`() = runBlocking {
        val holder = dataStores()
        val session = aSession()
        val store = holder.get(alice, SpiralSessionFile.FeedAnswer, session)
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val write = async(Dispatchers.IO) {
            store.edit {
                inside.complete(Unit)
                release.await()
                it[key] = true
            }
        }
        inside.await()
        session.cancel()
        val decided = CompletableDeferred<Unit>()
        holder.onClearDecided = { if (it == fileOf(alice, SpiralSessionFile.FeedAnswer)) decided.complete(Unit) }
        val removal = async(Dispatchers.IO) { holder.onSessionRemoved(alice.value) }
        withTimeout(5_000) { decided.await() }
        // The removal waits for the write's lock: the file isn't deleted under it
        assertThat(removal.isCompleted).isFalse()
        release.complete(Unit)
        write.await()
        removal.await()
        assertThat(names()).isEmpty()
        assertThat(holder.get(alice, SpiralSessionFile.FeedAnswer, aSession()).data.first()[key]).isNull()
    }

    @Test
    fun `an older removal never empties a file a newer session of the account already uses`() = runBlocking {
        val holder = dataStores()
        val old = aSession()
        holder.get(alice, SpiralSessionFile.FeedAnswer, old).edit { it[key] = true }
        old.cancel()
        // Signed in again before the old session's removal came
        val fresh = holder.get(alice, SpiralSessionFile.FeedAnswer, aSession())
        fresh.edit { it[key] = false }
        holder.onSessionRemoved(alice.value)
        assertThat(fresh.data.first()[key]).isFalse()
        assertThat(names()).contains(fileOf(alice, SpiralSessionFile.FeedAnswer))
    }

    @Test
    fun `a newer session that asks while a removal empties the file never sees the old data, and writes after it`() = runBlocking {
        val holder = dataStores()
        val old = aSession()
        val oldStore = holder.get(alice, SpiralSessionFile.FeedAnswer, old)
        oldStore.edit { it[key] = true }
        // The old session's last write is on its way and holds the file's lock
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val lastWrite = async(Dispatchers.IO) {
            oldStore.edit {
                inside.complete(Unit)
                release.await()
                it[key] = true
            }
        }
        inside.await()
        old.cancel()
        // The removal decides, then waits for the lock
        val decided = CompletableDeferred<Unit>()
        holder.onClearDecided = { if (it == fileOf(alice, SpiralSessionFile.FeedAnswer)) decided.complete(Unit) }
        val removal = async(Dispatchers.IO) { holder.onSessionRemoved(alice.value) }
        withTimeout(5_000) { decided.await() }
        assertThat(removal.isCompleted).isFalse()
        // The account signed in again meanwhile
        val fresh = holder.get(alice, SpiralSessionFile.FeedAnswer, aSession())
        val read = async(Dispatchers.IO) { fresh.data.first()[key] }
        val write = async(Dispatchers.IO) { fresh.edit { it[key] = false } }
        release.complete(Unit)
        lastWrite.await()
        removal.await()
        write.await()
        assertThat(read.await()).isNull()
        assertThat(fresh.data.first()[key]).isFalse()
        assertThat(names()).contains(fileOf(alice, SpiralSessionFile.FeedAnswer))
    }

    @Test
    fun `an account's interactive posts' private corners go with it`() = runBlocking<Unit> {
        val holder = dataStores()
        val session = aSession()
        holder.get(alice, SpiralSessionFile.PostPrivate, session).edit { it[key] = true }
        holder.get(bob, SpiralSessionFile.PostPrivate, aSession()).edit { it[key] = true }
        session.cancel()
        holder.onSessionRemoved(alice.value)
        assertThat(names()).containsExactly(fileOf(bob, SpiralSessionFile.PostPrivate))
    }

    @Test
    fun `a removal before any graph asked deletes the files on the disk`() = runBlocking {
        dataStores().get(alice, SpiralSessionFile.InviteWelcome, aSession()).edit { it[key] = true }
        app.cancel()
        val next = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            // A process that never made a graph: the session store's cleanup alone
            DefaultSpiralSessionDataStores({ directory.root }, next, Dispatchers.IO, { listOf(alice.value) }).onSessionRemoved(alice.value)
            assertThat(names()).isEmpty()
        } finally {
            next.cancel()
        }
    }

    @Test
    fun `only its own names are touched, and upstream's files of the same account stay`() = runBlocking {
        val upstream = File(directory.root, "session_${alice.value.hash().take(16)}_preferences.preferences_pb").apply { writeText("upstream's") }
        val holder = dataStores()
        val session = aSession()
        holder.get(alice, SpiralSessionFile.SignInMethods, session).edit { it[key] = true }
        session.cancel()
        holder.onSessionRemoved(alice.value)
        assertThat(upstream.exists()).isTrue()
        assertThat(names()).containsExactly(upstream.name)
        Unit
    }

    @Test
    fun `the sweep of removed accounts' files leaves a file held and written meanwhile`() = runBlocking {
        // Written by a run that signed both in; Bob was removed in a process that never made the holder
        dataStores().apply {
            get(alice, SpiralSessionFile.FeedAnswer, aSession()).edit { it[key] = true }
            get(bob, SpiralSessionFile.FeedAnswer, aSession()).edit { it[key] = true }
            get(bob, SpiralSessionFile.InviteWelcome, aSession()).edit { it[key] = true }
        }
        app.cancel()
        val next = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sessionsRead = CompletableDeferred<List<String>>()
        try {
            val holder = DefaultSpiralSessionDataStores({ directory.root }, next, Dispatchers.IO) { sessionsRead.await() }
            // Bob signs in again before the sweep looks: his file is held and written
            holder.get(bob, SpiralSessionFile.FeedAnswer, aSession()).edit { it[key] = false }
            sessionsRead.complete(listOf(alice.value))
            withTimeout(5_000) { while (fileOf(bob, SpiralSessionFile.InviteWelcome) in names()) delay(10) }
            assertThat(names()).containsExactly(fileOf(alice, SpiralSessionFile.FeedAnswer), fileOf(bob, SpiralSessionFile.FeedAnswer))
        } finally {
            next.cancel()
        }
        Unit
    }

    private fun names() = directory.root.listFiles()!!.map { it.name }.filter { it.endsWith(".preferences_pb") }

    private fun fileOf(sessionId: SessionId, file: SpiralSessionFile) =
        "session_${sessionId.value.hash().take(16)}_${file.fileName}.preferences_pb"
}
