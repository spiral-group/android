/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.cache

import androidx.annotation.VisibleForTesting
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.feed.api.FeedAnswerStore
import io.element.android.libraries.platformsync.api.SessionStartHook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

private val feedIsOnKey = booleanPreferencesKey("feed_is_on")

/**
 * [FeedAnswerStore] in the account's `session_<hash>_spiral-feed` ([store], the process's one DataStore over it, which goes with the
 * session: `SpiralSessionDataStores`). The file is read as soon as this is made, which the session's start does (a [SessionStartHook]).
 * [hasFirstPage] says whether the feed once gave a first page of Latest here; it is asked off the main thread, with the file's read. A
 * first page read during the session keeps its own answer (`DefaultFeedService.latest`), so a later look isn't needed.
 */
class DataStoreFeedAnswerStore(
    private val store: DataStore<Preferences>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val hasFirstPage: () -> Boolean,
) : FeedAnswerStore, SessionStartHook {
    private val loaded = MutableStateFlow(false)
    override val isLoaded: StateFlow<Boolean> = loaded.asStateFlow()

    /** The answer kept or given since, `null` for none. */
    @Volatile private var answer: Boolean? = null

    /** Whether a first page of Latest was kept, as it was when the file was read. */
    @Volatile private var hadFirstPage = false

    /** The answer the file holds, to write only a different one. */
    @Volatile private var written: Boolean? = null

    @Volatile private var lastWrite: Job? = null

    init {
        scope.launch(io) {
            val kept = runCatchingExceptions { store.data.first()[feedIsOnKey] }
                .onFailure { Timber.tag("Feed").w("The feed's last answer could not be read: ${it.javaClass.simpleName}") }
                .getOrNull()
            val firstPage = kept != null || runCatchingExceptions { hasFirstPage() }.getOrDefault(false)
            synchronized(this@DataStoreFeedAnswerStore) {
                hadFirstPage = firstPage
                written = kept
                // An answer that came meanwhile is newer than the file
                if (answer == null) answer = kept
            }
            loaded.value = true
        }
    }

    override fun isOn(): Boolean? = if (loaded.value) answer ?: hadFirstPage else null

    override fun keep(isOn: Boolean) {
        synchronized(this) { answer = isOn }
        if (written == isOn) return
        lastWrite = scope.launch(io) {
            // After sign-out the session's view of the store writes nothing
            runCatchingExceptions { store.edit { it[feedIsOnKey] = isOn } }
                .onSuccess { written = isOn }
                .onFailure { Timber.tag("Feed").w("The feed's answer could not be kept: ${it.javaClass.simpleName}") }
        }
    }

    /** For tests: returns when the last answer given has been written, or wasn't. */
    @VisibleForTesting
    internal suspend fun awaitWrites() {
        lastWrite?.join()
    }

    // Made by the session's start, which reads the file early; the answer isn't the person's, so the end of the screens keeps it
    override fun onSessionStarted() = Unit

    override fun onSessionEnded() = Unit
}
