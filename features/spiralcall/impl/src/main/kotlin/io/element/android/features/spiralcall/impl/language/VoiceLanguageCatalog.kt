/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralVoiceLanguages
import io.element.android.libraries.matrix.api.spiral.calls.VoiceLanguage
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import kotlin.time.Duration.Companion.hours

/** How long a catalog read is kept before the next read (W8 § 3.1: the server's `max-age=86400`). */
val VOICE_CATALOG_LIFETIME_MS = 24.hours.inWholeMilliseconds

/** What [VoiceLanguageCatalog.load] gave: the catalog to use ([languages], null when none was ever read), and whether its read failed. */
data class CatalogLoad(
    val languages: List<VoiceLanguage>?,
    /** The read failed (or answered no catalog): [languages] is the kept one, and a read is owed later. */
    val isReadFailed: Boolean,
)

/**
 * The voice catalog as the device keeps it (W8 § 3.1, iOS `NativeCallLanguageCatalogCache`): one for the app, like iOS's, since every
 * account reads the same platform. A failed read is not an empty catalog: the kept one stays, however old.
 */
interface VoiceLanguageCatalog {
    /** The catalog kept on the device, however old; null when none was ever read. */
    suspend fun kept(): List<VoiceLanguage>?

    /** The kept catalog while it is younger than [VOICE_CATALOG_LIFETIME_MS]; else [sessionId]'s read of it, kept when it has languages. */
    suspend fun load(sessionId: SessionId): CatalogLoad
}

/** Reads the catalog's body for an account (`GET /api/v1/voice/languages`); a failure is no body. */
fun interface VoiceCatalogReader {
    suspend fun read(sessionId: SessionId): Result<String>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreVoiceLanguageCatalog(
    preferenceDataStoreFactory: PreferenceDataStoreFactory,
    private val reader: VoiceCatalogReader,
    private val rules: SpiralVoiceLanguages,
    private val systemClock: SystemClock,
) : VoiceLanguageCatalog {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_voice_languages")

    /** One read at a time: a second call opened meanwhile finds the first's catalog fresh. */
    private val loading = Mutex()

    override suspend fun kept(): List<VoiceLanguage>? = keptEntry()?.languages?.map { VoiceLanguage(it.code, it.displayName) }

    override suspend fun load(sessionId: SessionId): CatalogLoad = loading.withLock {
        val kept = keptEntry()
        val keptLanguages = kept?.languages?.map { VoiceLanguage(it.code, it.displayName) }
        // A clock set back since the read makes no day-old catalog fresh: the wall clock, since it outlives the process
        val age = kept?.let { systemClock.epochMillis() - it.fetchedAtMs }
        if (age != null && age in 0 until VOICE_CATALOG_LIFETIME_MS) return@withLock CatalogLoad(keptLanguages, isReadFailed = false)

        val read = reader.read(sessionId).getOrNull()?.let(rules::parseCatalog)
        when {
            read == null -> {
                Timber.w("The voice catalog couldn't be read; keeping the last one")
                CatalogLoad(keptLanguages, isReadFailed = true)
            }
            // An empty catalog keeps the one there is (W8 § 3.1)
            read.isEmpty() -> CatalogLoad(keptLanguages, isReadFailed = false)
            else -> {
                store(read)
                CatalogLoad(read, isReadFailed = false)
            }
        }
    }

    private suspend fun keptEntry(): Kept? {
        val raw = runCatchingExceptions { store.data.first()[KEY] }
            .onFailure { Timber.w("The kept voice catalog couldn't be read: %s", it.javaClass.simpleName) }
            .getOrNull()
            ?: return null
        return runCatchingExceptions { json.decodeFromString<Kept>(raw) }.getOrNull()
    }

    private suspend fun store(languages: List<VoiceLanguage>) {
        val kept = Kept(languages.map { Kept.Entry(it.code, it.displayName) }, systemClock.epochMillis())
        runCatchingExceptions { store.edit { it[KEY] = json.encodeToString(kept) } }
            .onFailure { Timber.w("The voice catalog couldn't be kept: %s", it.javaClass.simpleName) }
    }

    @Serializable
    private data class Kept(val languages: List<Entry>, val fetchedAtMs: Long) {
        @Serializable
        data class Entry(val code: String, val displayName: String)
    }

    private companion object {
        val KEY = stringPreferencesKey("catalog")
        val json = Json { ignoreUnknownKeys = true }
    }
}
