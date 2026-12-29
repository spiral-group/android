/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.artifact

import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.features.spiralpost.api.SpiralAppArtifactStore
import io.element.android.features.spiralpost.api.SpiralArtifactOutcome
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.media.MediaSource
import io.element.android.libraries.matrix.api.spiral.media.SpiralArtifactFetchException
import io.element.android.libraries.matrix.api.spiral.posts.SpiralAppArtifact
import io.element.android.libraries.matrix.api.spiral.posts.SpiralArtifactOpening
import io.element.android.libraries.matrix.api.spiral.posts.SpiralPostArtifacts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * [SpiralAppArtifactStore] (W9 § 2, iOS `SpiralAppArtifactStore`): keyed by digest, so two posts of one app are one artifact and an entry
 * never goes stale; in memory only, [MAX_CACHED] entries, the oldest insertion out; one fetch per digest and source however many ask, run
 * in [scope] so a caller that goes away doesn't fail the others. Per source too: a post that copies another's digest over junk bytes
 * gets its own refusal and never decides what the real post gets. Only a verified artifact is kept: [SpiralArtifactOutcome.Unavailable] is asked
 * again, [SpiralArtifactOutcome.Refused] is never retried as something else.
 *
 * A final answer ([SpiralArtifactOutcome.Refused], [SpiralArtifactOutcome.TooLarge]) is remembered for its digest and source, the last
 * [MAX_CACHED]: a media file never changes under its source, so the same bytes give the same answer, and they aren't downloaded again
 * until the reader's Retry or the app's return asks once more ([forgetFinal]).
 */
@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class DefaultSpiralAppArtifactStore(
    private val client: MatrixClient,
    private val dispatchers: CoroutineDispatchers,
    @SessionCoroutineScope private val scope: CoroutineScope,
    private val artifacts: SpiralPostArtifacts,
) : SpiralAppArtifactStore {
    private val cache = LinkedHashMap<String, SpiralAppArtifact>()
    private val inFlight = HashMap<Pair<String, MediaSource>, Deferred<SpiralArtifactOutcome>>()

    // Under the monitor of `cache`
    private val finals = LinkedHashMap<Pair<String, MediaSource>, SpiralArtifactOutcome>()

    override suspend fun artifact(sha256: String, source: MediaSource): SpiralArtifactOutcome {
        val digest = sha256.lowercase()
        val fetch = synchronized(cache) {
            cache[digest]?.let { return SpiralArtifactOutcome.Fetched(it) }
            val key = digest to source
            finals[key]?.let { return it }
            inFlight.getOrPut(key) {
                scope.async {
                    try {
                        fetchAndVerify(digest, source).also { outcome ->
                            when (outcome) {
                                is SpiralArtifactOutcome.Fetched -> synchronized(cache) { keep(outcome.artifact) }
                                SpiralArtifactOutcome.Refused, SpiralArtifactOutcome.NotFound, is SpiralArtifactOutcome.TooLarge -> {
                                    synchronized(cache) { keepFinal(key, outcome) }
                                }
                                SpiralArtifactOutcome.Unavailable -> Unit
                            }
                        }
                    } finally {
                        synchronized(cache) { inFlight.remove(key) }
                    }
                }
            }
        }
        return fetch.await()
    }

    override fun isReady(sha256: String): Boolean = synchronized(cache) { sha256.lowercase() in cache }

    override fun forgetFinal(sha256: String) {
        val digest = sha256.lowercase()
        synchronized(cache) { finals.keys.removeAll { it.first == digest } }
    }

    // Under the monitor
    private fun keep(artifact: SpiralAppArtifact) {
        cache[artifact.digest] = artifact
        while (cache.size > MAX_CACHED) cache.remove(cache.keys.first())
    }

    // Under the monitor
    private fun keepFinal(key: Pair<String, MediaSource>, outcome: SpiralArtifactOutcome) {
        finals[key] = outcome
        while (finals.size > MAX_CACHED) finals.remove(finals.keys.first())
    }

    private suspend fun fetchAndVerify(digest: String, source: MediaSource): SpiralArtifactOutcome {
        // The SDK's read, bounded in size and time: no size check of the store's own on top
        val packed = client.spiral.fetchPostArtifact(source).getOrElse { failure ->
            Timber.w("An interactive post's artifact couldn't be fetched: ${failure.javaClass.simpleName}")
            return when (failure) {
                // Past what any reader opens; a lower bound, the read stopped there
                is SpiralArtifactFetchException.TooLarge -> SpiralArtifactOutcome.TooLarge(failure.atLeast.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                // A post's media is uploaded before its event: missing is gone, not late, and said apart (D10). Asked again at Retry or the
                // app's return
                is SpiralArtifactFetchException.NotFound -> SpiralArtifactOutcome.NotFound
                // Its key or hash doesn't match the post: broken or hostile
                is SpiralArtifactFetchException.Undecryptable -> SpiralArtifactOutcome.Refused
                else -> SpiralArtifactOutcome.Unavailable
            }
        }
        // The SDK's open: the size, then the digest, only then the container. Unverified bytes never reach a reader
        val opening = withContext(dispatchers.computation) {
            runCatchingExceptions { artifacts.open(packed, digest) }
        }.getOrElse {
            Timber.w("The SDK failed to open an interactive post's artifact: ${it.javaClass.simpleName}")
            return SpiralArtifactOutcome.Unavailable
        }
        return when (opening) {
            is SpiralArtifactOpening.Opened -> SpiralArtifactOutcome.Fetched(opening.artifact)
            is SpiralArtifactOpening.TooLarge -> SpiralArtifactOutcome.TooLarge(packed.size)
            is SpiralArtifactOpening.Refused -> {
                Timber.w("An interactive post's artifact was refused: ${opening.reason}")
                SpiralArtifactOutcome.Refused
            }
        }
    }

    companion object {
        const val MAX_CACHED = 16
    }
}
