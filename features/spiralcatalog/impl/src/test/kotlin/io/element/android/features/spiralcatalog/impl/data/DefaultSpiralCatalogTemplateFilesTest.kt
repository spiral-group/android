/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.impl.dots
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogTemplate
import io.element.android.features.spiralcatalog.impl.post.SpiralCatalogTemplateFetch
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * A template's files for its page (I7 § 2.2, § 2.3, decision 2 of lane I7b): the module only when the posts crate says it is the index's,
 * the manifest and the source as fetched, as iOS takes them; a file that didn't come is none.
 */
class DefaultSpiralCatalogTemplateFilesTest {
    private val server = MockWebServer()
    private val item = dots.copy(module = "dots/app.js", moduleSha256 = "sha-module", manifest = "dots/manifest.json", source = "dots/app.jsx")

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun files(answers: Map<String, MockResponse>, catalogs: FakeSpiralCatalogs) = DefaultSpiralCatalogTemplateFiles(
        DefaultSpiralCatalogStore(
            okHttpClient = { OkHttpClient() },
            dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
            baseUrl = server.url("/catalog/"),
            catalogs = catalogs,
            languages = { listOf("en") },
            titles = RecordingSpiralCatalogTitles(),
        ),
    ).also {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answers[request.path?.removePrefix("/catalog/")] ?: MockResponse().setResponseCode(404)
        }
    }

    private val all = mapOf(
        "dots/app.js" to MockResponse().setBody(MODULE),
        "dots/manifest.json" to MockResponse().setBody(MANIFEST),
        "dots/app.jsx" to MockResponse().setBody(SOURCE),
    )

    @Test
    fun `the manifest goes with the module the index describes, as fetched`() = runTest {
        val catalogs = FakeSpiralCatalogs(
            maxFileBytesResult = { BOUND },
            digestMatchesResult = { bytes, expected -> bytes.decodeToString() == MODULE && expected == "sha-module" },
        )

        assertThat(files(all, catalogs).files(item))
            .isEqualTo(SpiralCatalogTemplateFetch.Fetched(SpiralCatalogTemplate(manifestJson = MANIFEST, module = MODULE)))
    }

    @Test
    fun `a module that isn't the index's, or a manifest that didn't come, gives no files`() = runTest {
        val wrongModule = FakeSpiralCatalogs(maxFileBytesResult = { BOUND }, digestMatchesResult = { _, _ -> false })
        assertThat(files(all, wrongModule).files(item)).isEqualTo(SpiralCatalogTemplateFetch.Unusable)

        val matching = FakeSpiralCatalogs(maxFileBytesResult = { BOUND }, digestMatchesResult = { _, _ -> true })
        assertThat(files(all - "dots/manifest.json", matching).files(item)).isEqualTo(SpiralCatalogTemplateFetch.Unavailable)
    }

    // Another try can't change these: the page says nothing about a connection, and offers no Retry
    @Test
    fun `a module the index gives no digest can't be used, whatever is fetched`() = runTest {
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { BOUND }, digestMatchesResult = { _, _ -> true })

        assertThat(files(all, catalogs).files(item.copy(moduleSha256 = null))).isEqualTo(SpiralCatalogTemplateFetch.Unusable)
    }

    @Test
    fun `a module or a manifest past a post's bound is too large`() = runTest {
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { MODULE.length - 1L }, digestMatchesResult = { _, _ -> true })
        assertThat(files(all, catalogs).files(item)).isEqualTo(SpiralCatalogTemplateFetch.TooLarge)

        val longManifest = all + ("dots/manifest.json" to MockResponse().setBody(MANIFEST.padEnd(MODULE.length + 10)))
        val atModule = FakeSpiralCatalogs(maxFileBytesResult = { MODULE.length.toLong() }, digestMatchesResult = { _, _ -> true })
        assertThat(files(longManifest, atModule).files(item)).isEqualTo(SpiralCatalogTemplateFetch.TooLarge)
    }

    @Test
    fun `the source is the agent's to start from, and none when it didn't come`() = runTest {
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { BOUND })

        assertThat(files(all, catalogs).source(item)).isEqualTo(SOURCE)
        assertThat(files(all - "dots/app.jsx", catalogs).source(item)).isNull()
    }

    private companion object {
        const val BOUND = 1024L * 1024
        const val MODULE = "export default function App(){}"
        const val MANIFEST = "{\"app_id\":\"tpl-dots\",\"entry\":\"app.js\"}"
        const val SOURCE = "export default function App() { return <div/> }"
    }
}
