/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.preferences.impl.store.spiral

import androidx.annotation.VisibleForTesting
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import io.element.android.libraries.androidutils.file.safeDelete
import io.element.android.libraries.androidutils.hash.hash
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * [SpiralSessionDataStores] in [directory] (the app's `datastore` folder).
 *
 * - **One DataStore per file for the life of the process**, never cancelled, so DataStore never sees two over one file: not for a second
 *   session graph, not for a graph asking while a removal runs, not for the account signed in again.
 * - **A session is its owner**: a graph gets a view tied to the job of its session's coroutine scope, which the Matrix client cancels at
 *   sign-out. A view whose session is gone reads nothing and writes nothing; a graph whose session is gone gets no live view at all.
 * - **Removal** ([SessionRemovalCleanup], run where the session's row is removed) empties the store and deletes the file, under the
 *   file's lock, after any write on its way; a file a newer session of the same account uses is left alone, and a view of a newer
 *   session that comes while it is emptied waits for it.
 * - **When this is made**, the files of accounts no longer signed in here ([signedInUserIds]) are cleared the same way.
 *   Only [SpiralSessionFile]'s names are touched, never upstream's files of the same account.
 */
class DefaultSpiralSessionDataStores(
    private val directory: () -> File,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val signedInUserIds: suspend () -> List<String>,
) : SpiralSessionDataStores, SessionRemovalCleanup {
    private class Held(val store: DataStore<Preferences>, val lock: Mutex, val owners: MutableSet<Job>) {
        /** Set, under the map's monitor, once a removal decided to empty the file; done when it is empty and gone. */
        @Volatile var clearing: CompletableDeferred<Unit>? = null
    }

    /**
     * A session's view of a file: through while [owner] is active, its writes under the file's lock; afterwards empty, and a write
     * changes nothing. While a removal empties the file, the view waits for it, so a newer session never sees the older one's data.
     */
    private class View(private val held: Held, private val owner: Job) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow {
            held.clearing?.await()
            if (owner.isActive) emitAll(held.store.data) else emit(emptyPreferences())
        }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            held.clearing?.await()
            return held.lock.withLock { if (owner.isActive) held.store.updateData(transform) else emptyPreferences() }
        }
    }

    /** What a session that is gone gets. */
    private object Gone : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { emit(emptyPreferences()) }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = emptyPreferences()
    }

    private val held = HashMap<String, Held>()

    /** Told a file's name once a removal decided to empty it, before it waits for the file's lock; for tests, which wait on it. */
    @VisibleForTesting
    internal var onClearDecided: (fileName: String) -> Unit = {}

    init {
        appScope.launch(io) {
            runCatchingExceptions {
                val kept = signedInUserIds().map(::hashOf).toSet()
                // A file asked for meanwhile is someone's again: clear() leaves it
                ownFiles().filter { (hash, _) -> hash !in kept }.forEach { (_, file) -> clear(file.name) }
            }.onFailure { Timber.w("The files of removed accounts could not be looked for: ${it.javaClass.simpleName}") }
        }
    }

    override fun get(sessionId: SessionId, file: SpiralSessionFile, sessionScope: CoroutineScope): DataStore<Preferences> {
        val owner = sessionScope.coroutineContext.job
        if (!owner.isActive) return Gone
        val held = synchronized(held) { heldOf(fileName(hashOf(sessionId.value), file)).also { it.owners.add(owner) } }
        return View(held, owner)
    }

    override suspend fun onSessionRemoved(userId: String) {
        val hash = hashOf(userId)
        SpiralSessionFile.entries.forEach { clear(fileName(hash, it)) }
    }

    /**
     * Empties and deletes the file, unless a session that is still there uses it (a newer session of the account: an older removal
     * leaves it alone). The decision is taken under the monitor that [get] registers an owner under, and the file is emptied and deleted
     * under its lock, after any write on its way; a view of a newer session that comes meanwhile waits until it is done.
     */
    private suspend fun clear(fileName: String) {
        val (target, clearing) = synchronized(held) {
            val target = heldOf(fileName)
            target.owners.removeAll { !it.isActive }
            if (target.owners.isNotEmpty()) return
            target to CompletableDeferred<Unit>().also { target.clearing = it }
        }
        try {
            onClearDecided(fileName)
            target.lock.withLock {
                runCatchingExceptions { target.store.updateData { emptyPreferences() } }
                    .onFailure { Timber.w("A removed account's file could not be emptied: ${it.javaClass.simpleName}") }
                withContext(io) { File(directory(), fileName).safeDelete() }
            }
        } finally {
            synchronized(held) { if (target.clearing === clearing) target.clearing = null }
            clearing.complete(Unit)
        }
    }

    /** The file's one store and lock, made at the first ask; call under the map's monitor. */
    private fun heldOf(fileName: String): Held = held.getOrPut(fileName) {
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(io + SupervisorJob(appScope.coroutineContext.job))) {
            File(directory(), fileName)
        }
        Held(store, Mutex(), mutableSetOf())
    }

    /** Files of [SpiralSessionFile]'s names, with the account hash each belongs to. */
    private fun ownFiles(): List<Pair<String, File>> = directory().listFiles().orEmpty().mapNotNull { file ->
        OWN_FILE.matchEntire(file.name)?.takeIf { match -> SpiralSessionFile.entries.any { it.fileName == match.groupValues[2] } }
            ?.let { it.groupValues[1] to file }
    }

    private companion object {
        val OWN_FILE = Regex("session_([0-9a-f]{16})_(.+)\\.preferences_pb")

        fun hashOf(userId: String) = userId.hash().take(16)

        fun fileName(hash: String, file: SpiralSessionFile) = "session_${hash}_${file.fileName}.preferences_pb"
    }
}
