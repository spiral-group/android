/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcall.impl.language

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.spiral.calls.SpiralVoiceLanguages
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import timber.log.Timber

/** The language of the person beside, whom the interpreter of the call with one's own assistant translates (W8 § 11.4): one account's. */
interface NeighbourLanguage {
    /** The last one picked, a catalog code; null when none ever was, or it couldn't be read. */
    suspend fun read(): String?

    /** For the next call; one that can't be kept is still this call's. */
    suspend fun keep(language: String)
}

/** The other languages of every account, kept on the device and gone with their account: the next one's calls start with none. */
interface NeighbourLanguages {
    fun of(sessionId: SessionId): NeighbourLanguage

    /**
     * What the page for it offers: the catalog without the person's own language, as nobody has their own translated for them, and
     * [selected] ticked. Null while no catalog was ever read.
     */
    fun offer(selected: String?): Flow<LanguageOffer?>
}

/** The words themselves, apart from [DefaultNeighbourLanguages]: the session store makes its clean-ups, and the languages' catalog needs it. */
@SingleIn(AppScope::class)
@ContributesIntoSet(AppScope::class, binding = binding<SessionRemovalCleanup>())
class DataStoreNeighbourLanguages(preferenceDataStoreFactory: PreferenceDataStoreFactory) : SessionRemovalCleanup {
    private val store: DataStore<Preferences> = preferenceDataStoreFactory.create("spiral_neighbour_languages")

    fun of(sessionId: SessionId): NeighbourLanguage = object : NeighbourLanguage {
        private val key = stringPreferencesKey(sessionId.value)

        override suspend fun read(): String? = runCatchingExceptions { store.data.first()[key] }
            .onFailure { Timber.w("The other person's language couldn't be read: %s", it.javaClass.simpleName) }
            .getOrNull()

        override suspend fun keep(language: String) = edit("kept") { it[key] = language }
    }

    override suspend fun onSessionRemoved(userId: String) = edit("forgotten") { it.remove(stringPreferencesKey(userId)) }

    private suspend fun edit(what: String, block: (MutablePreferences) -> Unit) {
        runCatchingExceptions { store.edit { block(it) } }
            .onFailure { Timber.w("The other person's language couldn't be %s: %s", what, it.javaClass.simpleName) }
    }
}

@ContributesBinding(AppScope::class)
class DefaultNeighbourLanguages(
    private val words: DataStoreNeighbourLanguages,
    private val languages: CallLanguages,
    private val device: DeviceLanguages,
    private val rules: SpiralVoiceLanguages,
    private val dispatchers: CoroutineDispatchers,
) : NeighbourLanguages {
    override fun of(sessionId: SessionId): NeighbourLanguage = words.of(sessionId)

    override fun offer(selected: String?): Flow<LanguageOffer?> = combine(languages.offer, device.current) { mine, person ->
        if (mine == null) return@combine null
        val others = mine.languages.filter { it.code != mine.selected }
        val picked = selected.takeIf { it != mine.selected }
        LanguageOffer(
            languages = others,
            suggested = rules.suggested(picked, person.device, device.keyboards(), others.map { it.code }, SUGGESTED_LANGUAGES),
            selected = picked,
            // «The phone's language» is said of one's own
            phone = null,
        )
    }
        // The keyboards are asked of another process
        .flowOn(dispatchers.io)
}
