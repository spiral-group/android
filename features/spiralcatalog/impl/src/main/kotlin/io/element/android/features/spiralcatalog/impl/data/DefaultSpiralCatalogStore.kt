/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.features.spiralcatalog.api.SpiralCatalogTitles
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.CacheDirectory
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogItem
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogParse
import io.element.android.libraries.matrix.api.spiral.posts.SpiralCatalogs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import timber.log.Timber
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * The catalogue's files (I7 § 2.2), fetched without a session under [baseUrl] (`SpiralEnvironment.CATALOG_URL`): `index.json`, read through
 * P4 in the app's languages; each template's still and module, used only when P4 says its digest is the index's. The fetch, the status and
 * OkHttp's HTTP cache are the app's; nothing about the files is.
 *
 * A file the index gives no digest for is treated as one with a wrong digest: never fetched, never used (a grey still, Send off).
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DefaultSpiralCatalogStore(
    private val okHttpClient: () -> OkHttpClient,
    private val dispatchers: CoroutineDispatchers,
    private val baseUrl: HttpUrl,
    private val catalogs: SpiralCatalogs,
    private val languages: SpiralAppLanguages,
    private val titles: SpiralCatalogTitles,
) : SpiralCatalogStore {
    @Inject
    constructor(
        okHttpClient: () -> OkHttpClient,
        dispatchers: CoroutineDispatchers,
        catalogs: SpiralCatalogs,
        languages: SpiralAppLanguages,
        titles: SpiralCatalogTitles,
        @CacheDirectory cacheDirectory: File,
    ) : this(
        okHttpClient = { okHttpClient().newBuilder().cache(Cache(File(cacheDirectory, CACHE_FOLDER), CACHE_BYTES)).build() },
        dispatchers = dispatchers,
        baseUrl = SpiralEnvironment.CATALOG_URL.toHttpUrl(),
        catalogs = catalogs,
        languages = languages,
        titles = titles,
    )

    private val client by lazy { okHttpClient() }

    override suspend fun load(): SpiralCatalogLoad {
        val index = fetch(INDEX, maxBytes = catalogs.maxBytes()) ?: return SpiralCatalogLoad.Failed
        val bytes = index.getOrElse {
            Timber.w("The catalogue's index is larger than it may be")
            return SpiralCatalogLoad.Failed
        }
        val parsed = withContext(dispatchers.computation) {
            runCatchingExceptions { catalogs.parse(bytes.decodeToString(), languages.current()) }.getOrElse {
                Timber.w(it, "The catalogue couldn't be read")
                SpiralCatalogParse.Unreadable
            }
        }
        return when (parsed) {
            is SpiralCatalogParse.Read -> {
                // The chat's cards keep the titles of the last read; one that can't be kept leaves the earlier ones
                runCatchingExceptions { titles.keep(parsed.catalog.titlesJson()) }.onFailure { Timber.w(it, "The catalogue's titles weren't kept") }
                SpiralCatalogLoad.Loaded(parsed.catalog)
            }
            SpiralCatalogParse.NewerFormat -> SpiralCatalogLoad.NeedsUpdate
            SpiralCatalogParse.Unreadable -> SpiralCatalogLoad.Failed
        }
    }

    override suspend fun still(item: SpiralCatalogItem): ByteArray? {
        val still = item.still ?: return null
        return verified(still.path, still.sha256)
    }

    override suspend fun module(item: SpiralCatalogItem): ByteArray? = (moduleFile(item) as? CatalogFile.Fetched)?.bytes

    /** [item]'s module, checked against the index's digest; one with no digest is never used. */
    suspend fun moduleFile(item: SpiralCatalogItem): CatalogFile {
        val sha256 = item.moduleSha256 ?: return CatalogFile.Unusable.also { Timber.w("A catalogue module has no digest") }
        return when (val fetched = fetchedFile(item.module)) {
            is CatalogFile.Fetched -> {
                val matches = withContext(dispatchers.computation) { catalogs.digestMatches(fetched.bytes, sha256) }
                if (matches) fetched else CatalogFile.Unusable.also { Timber.w("A catalogue file isn't the one its index describes") }
            }
            CatalogFile.TooLarge, CatalogFile.Unavailable, CatalogFile.Unusable -> fetched
        }
    }

    /**
     * The file at [path] under the catalogue's base, unchecked: a template's manifest and source, for which the index gives no digest and
     * which iOS doesn't check either (`SpiralAppCatalog.files(of:)`, `.source(of:)`). What is packed from them is still the posts crate's
     * to refuse, and the module beside them is checked. None when it wasn't fetched or is past a post's bound.
     */
    suspend fun file(path: String): ByteArray? = (fetchedFile(path) as? CatalogFile.Fetched)?.bytes

    /** The file at [path], unchecked, as [file], or why it isn't here. */
    suspend fun fetchedFile(path: String): CatalogFile {
        val fetched = fetch(path, maxBytes = catalogs.maxFileBytes()) ?: return CatalogFile.Unavailable
        return fetched.fold(
            onSuccess = { CatalogFile.Fetched(it) },
            onFailure = { CatalogFile.TooLarge.also { Timber.w("A catalogue file is larger than it may be") } },
        )
    }

    private suspend fun verified(path: String, sha256: String?): ByteArray? {
        sha256 ?: return null
        // The posts crate's bound on a post's artifact: a module is one, and a still is held to it too
        val bytes = fetch(path, maxBytes = catalogs.maxFileBytes())?.getOrElse {
            Timber.w("A catalogue file is larger than it may be")
            null
        } ?: return null
        val matches = withContext(dispatchers.computation) { catalogs.digestMatches(bytes, sha256) }
        if (!matches) Timber.w("A catalogue file isn't the one its index describes")
        return bytes.takeIf { matches }
    }

    /**
     * [path] under the catalogue's base: none when there was no answer or its status isn't 2xx; a failure when it is longer than [maxBytes],
     * whose download stops there. The catalogue closing, or a still scrolled away, cancels the call itself, not only its answer.
     */
    private suspend fun fetch(path: String, maxBytes: Long): Result<ByteArray>? {
        val url = baseUrl.resolve(path) ?: return null
        val call = client.newCall(Request.Builder().url(url).get().build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!call.isCanceled()) Timber.w(e, "A catalogue file couldn't be fetched")
                        continuation.resume(null)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        // Whatever goes wrong reading the answer, the waiting coroutine is answered: none, as a file not fetched
                        val read = runCatchingExceptions { response.use { read(it, maxBytes) } }.getOrElse { e ->
                            if (!call.isCanceled()) Timber.w(e, "A catalogue file couldn't be fetched")
                            null
                        }
                        continuation.resume(read)
                    }
                }
            )
        }
    }

    private fun read(response: Response, maxBytes: Long): Result<ByteArray>? {
        if (!response.isSuccessful) {
            Timber.w("A catalogue file answered ${response.code}")
            return null
        }
        val source = response.body.source()
        val buffer = Buffer()
        var isDone = false
        while (!isDone && buffer.size <= maxBytes) {
            isDone = source.read(buffer, READ_BYTES) == -1L
        }
        return if (buffer.size > maxBytes) Result.failure(IOException("too large")) else Result.success(buffer.readByteArray())
    }

    private companion object {
        const val INDEX = "index.json"
        const val CACHE_FOLDER = "spiral_catalog"
        const val CACHE_BYTES = 32L * 1024 * 1024
        const val READ_BYTES = 64L * 1024
    }
}

/** A file of the catalogue, or why it isn't here. */
sealed interface CatalogFile {
    class Fetched(val bytes: ByteArray) : CatalogFile

    /** No answer, or a status that isn't 2xx. */
    data object Unavailable : CatalogFile

    /** Past a post's bound: its download stopped there. */
    data object TooLarge : CatalogFile

    /** No digest to check it against, or not the one the index describes. */
    data object Unusable : CatalogFile
}
