/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** I7 § 2.5: a session's start reads the kept titles into memory, then the catalogue once a launch. */
class CatalogTitlesAtSessionStartTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { PreferencesFile(folder.root) }
    private val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })

    @After
    fun tearDown() = runBlocking { file.close() }

    @Test
    fun `the kept titles reach the chat's rows at the start, before the catalogue answers`() = runTest {
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") }).keep(KEPT)
        val titles = DataStoreSpiralCatalogTitles(file.restart(), catalogs, languages = { listOf("uk") })
        val store = ScriptedStore(SpiralCatalogLoad.Failed)

        CatalogTitlesAtSessionStart(store, titles, CatalogTitlesRead()).run()

        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
    }

    @Test
    fun `the catalogue is read once a launch, and a read that failed is tried at the next start`() = runTest {
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") })
        val store = ScriptedStore(SpiralCatalogLoad.Failed, SpiralCatalogLoad.Loaded(FakeSpiralCatalog()))
        val read = CatalogTitlesRead()

        CatalogTitlesAtSessionStart(store, titles, read).run()
        assertThat(read.isDone.get()).isFalse()

        CatalogTitlesAtSessionStart(store, titles, read).run()
        assertThat(read.isDone.get()).isTrue()

        // A recreated activity starts the session's screens again: no third fetch
        CatalogTitlesAtSessionStart(store, titles, read).run()
        assertThat(store.loads).isEqualTo(2)
    }

    private class ScriptedStore(vararg answers: SpiralCatalogLoad) : SpiralCatalogStore {
        private val answers = ArrayDeque(answers.toList())
        var loads = 0

        override suspend fun load(): SpiralCatalogLoad {
            loads++
            return answers.removeFirst()
        }

        override suspend fun still(item: SpiralCatalogItem): ByteArray? = null

        override suspend fun module(item: SpiralCatalogItem): ByteArray? = null
    }

    private companion object {
        const val KEPT = """{"who-wheel":{"en":"Who's-it wheel","uk":"Колесо «Хто?»"}}"""
    }
}
