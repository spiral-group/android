/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.api.SpiralCatalogTitles
import io.element.android.features.spiralcatalog.impl.dots
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogStill
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalog
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * I7 § 2.2: what the catalogue's store fetches and how it hands each answer to P4 (rows 3, 5, 7, 11). The fake's answers are P4's
 * vectors'; the store decides none of them.
 */
class DefaultSpiralCatalogStoreTest {
    private val server = MockWebServer()
    private val titles = RecordingSpiralCatalogTitles()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun store(catalogs: FakeSpiralCatalogs, languages: List<String> = listOf("en")) = DefaultSpiralCatalogStore(
        okHttpClient = { OkHttpClient() },
        dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
        baseUrl = server.url("/catalog/"),
        catalogs = catalogs,
        languages = { languages },
        titles = titles,
    )

    @Test
    fun `the index is fetched without a session and read through P4 in the app's languages, as the app gives them`() = runTest {
        server.enqueue(MockResponse().setBody(INDEX))
        val catalog = FakeSpiralCatalog(titlesJsonResult = { TITLES })
        val catalogs = FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Read(catalog) })

        val load = store(catalogs, languages = listOf("uk-UA", "en")).load()

        assertThat(load).isEqualTo(SpiralCatalogLoad.Loaded(catalog))
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/catalog/index.json")
        assertThat(request.getHeader("Authorization")).isNull()
        // uk-UA goes as it is: reading it as uk is Rust's
        assertThat(catalogs.parsed).containsExactly(INDEX to listOf("uk-UA", "en"))
    }

    @Test
    fun `each read keeps the catalogue's titles for the chat's cards`() = runTest {
        server.enqueue(MockResponse().setBody(INDEX))
        val catalog = FakeSpiralCatalog(titlesJsonResult = { TITLES })

        store(FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Read(catalog) })).load()

        assertThat(titles.kept).containsExactly(TITLES)
    }

    @Test
    fun `a status that isn't 2xx is a failed load, and nothing is read`() = runTest {
        val catalogs = FakeSpiralCatalogs()
        for (status in listOf(404, 500, 503)) {
            server.enqueue(MockResponse().setResponseCode(status).setBody(INDEX))
            assertThat(store(catalogs).load()).isEqualTo(SpiralCatalogLoad.Failed)
        }
        assertThat(catalogs.parsed).isEmpty()
        assertThat(titles.kept).isEmpty()
    }

    @Test
    fun `no answer is a failed load`() = runTest {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertThat(store(FakeSpiralCatalogs()).load()).isEqualTo(SpiralCatalogLoad.Failed)
    }

    @Test
    fun `a newer format asks for an update, an unreadable index is a failed load`() = runTest {
        // P4 vectors «a newer format» and «not JSON»
        server.enqueue(MockResponse().setBody("""{"runtime":"2","sections":[],"items":[]}"""))
        assertThat(store(FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.NewerFormat })).load())
            .isEqualTo(SpiralCatalogLoad.NeedsUpdate)
        server.enqueue(MockResponse().setBody("""{"runtime":"1","""))
        assertThat(store(FakeSpiralCatalogs(parseResult = { _, _ -> SpiralCatalogParse.Unreadable })).load())
            .isEqualTo(SpiralCatalogLoad.Failed)
    }

    @Test
    fun `a still that is the one described is used`() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(STILL)))
        val catalogs = digestAnswers(expected = STILL_DIGEST, matches = true, bytes = STILL)
        val item = dots.copy(still = SpiralCatalogStill(path = "dots/still.en.jpg", sha256 = STILL_DIGEST, language = "en"))

        val still = store(catalogs).still(item)

        assertThat(still).isEqualTo(STILL)
        assertThat(server.takeRequest().path).isEqualTo("/catalog/dots/still.en.jpg")
        assertThat(catalogs.digestChecks.map { it.first.toList() to it.second }).containsExactly(STILL.toList() to STILL_DIGEST)
    }

    @Test
    fun `a still with a wrong digest is never used`() = runTest {
        // P4 vector «a still with a wrong digest»: a grey placeholder
        server.enqueue(MockResponse().setBody(Buffer().write(STILL)))
        val catalogs = digestAnswers(expected = MODULE_DIGEST, matches = false, bytes = STILL)
        val item = dots.copy(still = SpiralCatalogStill(path = "dots/still.en.jpg", sha256 = MODULE_DIGEST, language = "en"))

        assertThat(store(catalogs).still(item)).isNull()
        assertThat(catalogs.digestChecks).hasSize(1)
    }

    @Test
    fun `a module that is the one described is used`() = runTest {
        server.enqueue(MockResponse().setBody(MODULE))
        val catalogs = digestAnswers(expected = MODULE_DIGEST, matches = true, bytes = MODULE.encodeToByteArray())
        val item = dots.copy(module = "dots/app.js", moduleSha256 = MODULE_DIGEST)

        assertThat(store(catalogs).module(item)).isEqualTo(MODULE.encodeToByteArray())
        assertThat(server.takeRequest().path).isEqualTo("/catalog/dots/app.js")
    }

    @Test
    fun `a module with a wrong digest is never used`() = runTest {
        // P4 vector «a module with a wrong digest»: treated as missing, Send off
        server.enqueue(MockResponse().setBody(MODULE))
        val catalogs = digestAnswers(expected = STILL_DIGEST, matches = false, bytes = MODULE.encodeToByteArray())
        val item = dots.copy(module = "dots/app.js", moduleSha256 = STILL_DIGEST)

        assertThat(store(catalogs).module(item)).isNull()
        assertThat(catalogs.digestChecks).hasSize(1)
    }

    @Test
    fun `a still or a module that can't be fetched is missing`() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        val catalogs = FakeSpiralCatalogs()

        assertThat(store(catalogs).still(dots)).isNull()
        assertThat(store(catalogs).module(dots)).isNull()
        assertThat(catalogs.digestChecks).isEmpty()
    }

    /** P4's answer for these [bytes] against [expected], as the vector has it; any other question fails the test. */
    private fun digestAnswers(expected: String, matches: Boolean, bytes: ByteArray) = FakeSpiralCatalogs(
        digestMatchesResult = { got, wanted ->
            check(got.contentEquals(bytes) && wanted == expected) { "not the vector's question" }
            matches
        },
    )

    private companion object {
        const val INDEX = """{"version":1,"runtime":"1","sections":[],"items":[]}"""
        const val TITLES = """{"dots":{"en":"Dots and boxes","uk":"Крапки"}}"""

        // catalog_digest vectors: the module and the still, and their digests
        const val MODULE = """import{jsx as e}from"react/jsx-runtime";export default function App(){return e("div",{})}"""
        const val MODULE_DIGEST = "a349ead7ba30e56da9cd919960ff3655a6db23af0d45acd2983b04e2f69f6c30"
        const val STILL_DIGEST = "d1d65eaf3dc52e43aa30d8a0d0c7364f6c743a5b6da781e3d17c50c6ca8fae5b"
        val STILL: ByteArray = "ffd8ffe000104a4649460001".chunked(2).map { it.toInt(16).toByte() }.toByteArray() +
            ByteArray(100) + byteArrayOf(0xff.toByte(), 0xd9.toByte())
    }
}

/** Records what is kept; no title is asked of it here. */
class RecordingSpiralCatalogTitles : SpiralCatalogTitles {
    val kept = mutableListOf<String>()

    override suspend fun keep(titlesJson: String) {
        kept += titlesJson
    }

    override suspend fun title(appId: String): String? = error("not asked here")
}
