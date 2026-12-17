/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/**
 * I7 row 11, § 2.5: the kept titles as a row reads them (the room list, a quote, the timeline, a push), without suspending: the same
 * P4 lookup over the same kept text, asked once per question until the next catalogue read.
 */
class SpiralCatalogTitlesForRowsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { PreferencesFile(folder.root) }

    @After
    fun tearDown() = runBlocking { file.close() }

    @Test
    fun `a row reads the titles kept before the app restarted, in the app's languages`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, appId, _ -> "Колесо «Хто?»".takeIf { appId == "tpl-who-wheel" } })
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") }).keep(KEPT)

        val afterRestart = DataStoreSpiralCatalogTitles(file.restart(), catalogs, languages = { listOf("uk") })
        afterRestart.warm()
        val forRows = afterRestart.forRows

        assertThat(forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
        assertThat(forRows.title("tpl-gone")).isNull()
        assertThat(catalogs.titleLookups).containsExactly(Triple(KEPT, "tpl-who-wheel", listOf("uk")), Triple(KEPT, "tpl-gone", listOf("uk")))
    }

    @Test
    fun `before the kept titles are read, a row never reads the file and the post keeps its own title`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") }).keep(KEPT)
        var reads = 0
        val counted = CountingDataStore(file.restart()) { reads++ }
        val titles = DataStoreSpiralCatalogTitles(counted, catalogs, languages = { listOf("uk") })

        assertThat(titles.forRows.title("tpl-who-wheel")).isNull()
        assertThat(reads).isEqualTo(0)
        assertThat(catalogs.titleLookups).isEmpty()

        titles.warm()

        assertThat(reads).isEqualTo(1)
        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
    }

    @Test
    fun `made in the app's scope, it reads the kept titles at once, with no session started`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") }).keep(KEPT)
        val appScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        val titles = DataStoreSpiralCatalogTitles(file.restart(), catalogs, languages = { listOf("uk") }, warmIn = appScope)
        appScope.coroutineContext.job.children.toList().joinAll()

        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
        appScope.cancel()
    }

    @Test
    fun `a push waits for the kept titles, a row doesn't`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })
        DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("uk") }).keep(KEPT)
        val forRows = DataStoreSpiralCatalogTitles(file.restart(), catalogs, languages = { listOf("uk") }).forRows

        assertThat(forRows.title("tpl-who-wheel")).isNull()
        forRows.ready()
        assertThat(forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
    }

    @Test
    fun `a file that can't be read leaves every post its own title and crashes nothing`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> error("nothing was read") })
        val titles = DataStoreSpiralCatalogTitles(UnreadableDataStore(), catalogs, languages = { listOf("en") })

        titles.warm()

        assertThat(titles.forRows.title("tpl-who-wheel")).isNull()
        assertThat(titles.title("tpl-who-wheel")).isNull()
        assertThat(catalogs.titleLookups).isEmpty()
    }

    @Test
    fun `nothing kept asks P4 nothing and leaves every post its own title`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> error("nothing was kept") })

        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") })
        titles.warm()

        assertThat(titles.forRows.title("tpl-who-wheel")).isNull()
        assertThat(catalogs.titleLookups).isEmpty()
    }

    @Test
    fun `each answer is asked once, until a later read replaces the titles`() = runTest {
        var title = "Who's-it wheel"
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> title })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") })
        titles.keep(KEPT)

        repeat(3) { assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Who's-it wheel") }
        assertThat(catalogs.titleLookups).hasSize(1)

        title = "Wheel of who"
        titles.keep(LATER)

        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Wheel of who")
        assertThat(catalogs.titleLookups.last()).isEqualTo(Triple(LATER, "tpl-who-wheel", listOf("en")))
    }

    @Test
    fun `a language switch asks again in the new language`() = runTest {
        var language = "en"
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, languages -> if (languages == listOf("uk")) "Колесо" else "Wheel" })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf(language) })
        titles.keep(KEPT)

        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Wheel")
        language = "uk"
        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Колесо")
    }

    @Test
    fun `a failure of the lookup leaves the post its own title`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> throw IllegalStateException("panicked") })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages = { listOf("en") })
        titles.keep(KEPT)

        assertThat(titles.forRows.title("tpl-who-wheel")).isNull()
    }

    private companion object {
        const val KEPT = """{"who-wheel":{"en":"Who's-it wheel","uk":"Колесо «Хто?»"}}"""
        const val LATER = """{"who-wheel":{"en":"Wheel of who"}}"""
    }
}

/** The store, counting each read of its data. */
private class CountingDataStore(private val store: DataStore<Preferences>, private val onRead: () -> Unit) : DataStore<Preferences> by store {
    override val data: Flow<Preferences> = flow {
        onRead()
        emitAll(store.data)
    }
}

/** A preferences file that can't be read: DataStore's `data` fails with an IOException. */
private class UnreadableDataStore : DataStore<Preferences> {
    override val data: Flow<Preferences> = flow { throw IOException("unreadable") }

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("unreadable")
}
