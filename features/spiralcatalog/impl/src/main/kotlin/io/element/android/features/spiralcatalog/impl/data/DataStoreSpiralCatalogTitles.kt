/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralcatalog.api.SpiralCatalogTitles
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.eventformatter.api.SpiralTemplateTitles
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogs
import io.element.android.libraries.preferences.api.store.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException

/**
 * The titles of the last catalogue read (P4's `titles_json()`), kept in [dataStore] across restarts, and looked up through P4 in the app's
 * [languages] (I7 § 2.5). Nothing kept is "" to P4, which names no title then.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DataStoreSpiralCatalogTitles(
    private val dataStore: DataStore<Preferences>,
    private val catalogs: SpiralCatalogs,
    private val languages: SpiralAppLanguages,
    warmIn: CoroutineScope? = null,
) : SpiralCatalogTitles {
    @Inject
    constructor(
        factory: PreferenceDataStoreFactory,
        catalogs: SpiralCatalogs,
        languages: SpiralAppLanguages,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
    ) : this(factory.create(STORE), catalogs, languages, warmIn = appCoroutineScope)

    /** The kept text once read, and the answers given from it, for [forRows]; a new read replaces both. */
    private val memo = Any()
    private var memoJson: String? = null
    private val answers = HashMap<Pair<String, List<String>>, String?>()

    /**
     * The same titles, read where a post's line or row is made (the room list, a quote, the timeline, a push), so never suspending and
     * never touching the file: until [warm] has read it, every post keeps its own title. Rust parses the kept text on each question, so
     * each answer is remembered until the next catalogue read, as iOS's `SpiralAppTemplateTitles` remembers them.
     */
    val forRows = object : SpiralTemplateTitles {
        override fun title(appId: String): String? = rowTitle(appId)

        override suspend fun ready() = warm()
    }

    init {
        // Made where the first line is (the room list, a push, a session's start): read at once, so the rows rarely meet it unread
        warmIn?.launch { warm() }
    }

    override suspend fun keep(titlesJson: String) {
        dataStore.edit { it[TITLES] = titlesJson }
        synchronized(memo) {
            memoJson = titlesJson
            answers.clear()
        }
    }

    /** Reads the kept titles into memory, once, off the rows' thread (a session's start does). A file that can't be read leaves posts their own. */
    suspend fun warm() {
        if (synchronized(memo) { memoJson != null }) return
        val kept = try {
            dataStore.data.first()[TITLES].orEmpty()
        } catch (e: IOException) {
            Timber.w(e, "The catalogue's titles weren't read")
            return
        }
        synchronized(memo) { if (memoJson == null) memoJson = kept }
    }

    override suspend fun title(appId: String): String? {
        warm()
        return rowTitle(appId)
    }

    private fun rowTitle(appId: String): String? {
        val question = appId to languages.current()
        return synchronized(memo) {
            if (answers.containsKey(question)) return@synchronized answers[question]
            val kept = memoJson ?: return@synchronized null
            val title = kept.takeIf { it.isNotEmpty() }?.let {
                runCatchingExceptions { catalogs.templateTitle(it, appId, question.second) }
                    .onFailure { Timber.w(it, "A catalogue title wasn't read") }
                    .getOrNull()
            }
            // A post names its own app id: what is remembered is bounded here, not by the catalogue
            if (answers.size >= MAX_ANSWERS) answers.clear()
            answers[question] = title
            title
        }
    }

    private companion object {
        const val STORE = "spiral_catalog_titles"
        const val MAX_ANSWERS = 256
        val TITLES = stringPreferencesKey("titles_json")
    }
}
