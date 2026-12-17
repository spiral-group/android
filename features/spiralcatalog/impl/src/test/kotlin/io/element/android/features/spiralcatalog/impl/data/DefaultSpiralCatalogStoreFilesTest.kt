/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import com.google.common.truth.Truth.assertThat
import io.element.android.features.spiralcatalog.impl.dots
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogStill
import io.element.android.libraries.matrix.test.spiral.posts.FakeSpiralCatalogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The review's I7a nits on a template's files: each is held to the posts crate's bound on a post's artifact before its digest is
 * checked, and a fetch no one waits for any more is cancelled, not left to download.
 */
class DefaultSpiralCatalogStoreFilesTest {
    private val server = MockWebServer()
    private val client = OkHttpClient()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.shutdown()

    private fun store(catalogs: FakeSpiralCatalogs) = DefaultSpiralCatalogStore(
        okHttpClient = { client },
        dispatchers = CoroutineDispatchers(io = Dispatchers.IO, computation = Dispatchers.IO, main = Dispatchers.IO),
        baseUrl = server.url("/catalog/"),
        catalogs = catalogs,
        languages = { listOf("en") },
        titles = RecordingSpiralCatalogTitles(),
    )

    @Test
    fun `a module or a still past the artifact bound is missing, and no digest is checked`() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(BOUND + 1))))
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(BOUND + 1))))
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { BOUND.toLong() })

        assertThat(store(catalogs).module(dots.copy(module = "dots/app.js", moduleSha256 = DIGEST))).isNull()
        assertThat(store(catalogs).still(dots.copy(still = SpiralCatalogStill(path = "dots/still.en.jpg", sha256 = DIGEST, language = "en"))))
            .isNull()
        assertThat(catalogs.digestChecks).isEmpty()
    }

    @Test
    fun `a module at the bound is checked and used`() = runTest {
        val bytes = ByteArray(BOUND) { 1 }
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { BOUND.toLong() }, digestMatchesResult = { _, _ -> true })

        assertThat(store(catalogs).module(dots.copy(module = "dots/app.js", moduleSha256 = DIGEST))).isEqualTo(bytes)
    }

    @Test
    fun `a fetch no one waits for is cancelled on the wire`() = runTest {
        // An answer that would take a minute
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(BOUND))).throttleBody(1, 1, TimeUnit.SECONDS))
        val catalogs = FakeSpiralCatalogs(maxFileBytesResult = { BOUND.toLong() * 4 })

        val fetch = async(Dispatchers.IO) { store(catalogs).module(dots.copy(module = "dots/app.js", moduleSha256 = DIGEST)) }
        awaitWallClock { client.dispatcher.runningCallsCount() == 1 }
        fetch.cancel()

        // The answer is still a minute from done: only a cancelled call ends now
        awaitWallClock { client.dispatcher.runningCallsCount() == 0 }
        assertThat(client.dispatcher.runningCallsCount()).isEqualTo(0)
        assertThat(catalogs.digestChecks).isEmpty()
    }

    /** Waits on the wall clock, which the test's virtual time doesn't move, for at most five seconds. */
    private fun awaitWallClock(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
    }

    private companion object {
        const val BOUND = 1024
        const val DIGEST = "a349ead7ba30e56da9cd919960ff3655a6db23af0d45acd2983b04e2f69f6c30"
    }
}
