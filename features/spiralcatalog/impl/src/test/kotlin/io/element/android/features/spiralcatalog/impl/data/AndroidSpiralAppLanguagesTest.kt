/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** I7 § 2.4: the app's languages, as its resources resolve them, are what P4's read and its title lookup are given, as they come. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk-rUA")
class AndroidSpiralAppLanguagesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val file by lazy { PreferencesFile(folder.root) }
    private val languages by lazy { AndroidSpiralAppLanguages(InstrumentationRegistry.getInstrumentation().targetContext) }

    @After
    fun tearDown() {
        server.shutdown()
        runBlocking { file.close() }
    }

    @Test
    fun `the app's language goes to P4 as a tag, region and all`() {
        assertThat(languages.current()).containsExactly("uk-UA")
    }

    @Test
    fun `the catalogue is read in them`() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Unreadable })
        val store = DefaultSpiralCatalogStore(
            okHttpClient = { OkHttpClient() },
            dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
            baseUrl = server.url("/catalog/"),
            catalogs = catalogs,
            languages = languages,
            titles = RecordingSpiralCatalogTitles(),
        )

        store.load()

        assertThat(catalogs.parsed.single().second).containsExactly("uk-UA")
    }

    @Test
    fun `a post's title is looked up in them`() = runTest {
        val catalogs = FakeSpiralCatalogs(templateTitleResult = { _, _, _ -> "Колесо «Хто?»" })
        val titles = DataStoreSpiralCatalogTitles(file.dataStore, catalogs, languages)
        titles.keep("""{"who-wheel":{"uk":"Колесо «Хто?»"}}""")

        assertThat(titles.forRows.title("tpl-who-wheel")).isEqualTo("Колесо «Хто?»")
        assertThat(catalogs.titleLookups.single().third).containsExactly("uk-UA")
    }
}
