/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiralpush.impl.feed

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.agentplatform.api.AgentPlatformClient
import io.element.android.libraries.agentplatform.api.AgentPlatformClientFactory
import io.element.android.libraries.agentplatform.api.model.FeedActivityEntry
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.sessionstorage.api.observer.SessionListener
import io.element.android.libraries.sessionstorage.api.observer.SessionObserver
import io.element.android.libraries.spiralrules.push.FeedPushActor
import io.element.android.libraries.spiralrules.push.FeedPushEntry
import io.element.android.libraries.spiralrules.push.FeedPushWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Names a feed push from the person's activity (W1 § 2.1, A13 § 4.3 step 6): one read of `GET /feed/activity`, the entry the push
 * is about, its words. Anything else, a failure or [BUDGET] passing, is `null`: the push's generic words.
 */
@SingleIn(AppScope::class)
@Inject
class FeedPushNamer(
    private val matrixClientProvider: MatrixClientProvider,
    private val agentPlatformClientFactory: AgentPlatformClientFactory,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    sessionObserver: SessionObserver,
) : SessionListener {
    /** One platform client per session, so that two pushes at once share its token provider and so one refresh. */
    private val clients = HashMap<SessionId, Pair<MatrixClient, AgentPlatformClient>>()

    /** How many times each session ended: a read that began before an end puts nothing back. Under the lock with [clients]. */
    private val ends = HashMap<SessionId, Long>()
    private val lock = Any()

    /** One making of a session's client at a time. */
    private val making = ConcurrentHashMap<SessionId, Mutex>()

    init {
        sessionObserver.addListener(this)
    }

    suspend fun words(sessionId: SessionId, entryId: String): FeedPushWords? {
        // The read runs in the app's scope: restoring a client isn't cancellable, and a token refresh it starts is never cut short
        // (W1 § 2.1 step 3); past the budget its answer is only dropped
        val read = appCoroutineScope.async { read(sessionId, entryId) }
        return withTimeoutOrNull(BUDGET) { read.await() }.also { if (it == null) Timber.i("A feed push keeps its generic words") }
    }

    private suspend fun read(sessionId: SessionId, entryId: String): FeedPushWords? = runCatchingExceptions {
        val page = client(sessionId).feed.getActivity(limit = PAGE).getOrNull() ?: return@runCatchingExceptions null
        page.items.firstOrNull { it.id == entryId }?.let { FeedPushWords.of(it.toPushEntry()) }
    }.onFailure { Timber.w("A feed push could not be named: ${it.javaClass.simpleName}") }.getOrNull()

    private suspend fun client(sessionId: SessionId): AgentPlatformClient {
        val end = synchronized(lock) { ends.getOrDefault(sessionId, 0L) }
        return making.getOrPut(sessionId) { Mutex() }.withLock {
            val matrixClient = matrixClientProvider.getOrRestore(sessionId).getOrThrow()
            synchronized(lock) { clients[sessionId]?.takeIf { it.first === matrixClient }?.second }
                ?: agentPlatformClientFactory.create(matrixClient).also { created ->
                    // A session that ended while this was made keeps no client: this read uses it once
                    synchronized(lock) { if (ends.getOrDefault(sessionId, 0L) == end) clients[sessionId] = matrixClient to created }
                }
        }
    }

    override suspend fun onSessionDeleted(userId: String, wasLastSession: Boolean) {
        val sessionId = SessionId(userId)
        synchronized(lock) {
            ends[sessionId] = ends.getOrDefault(sessionId, 0L) + 1
            clients.remove(sessionId)
        }
    }

    companion object {
        /** Both reads together, the refresh outside it (W1 § 2.1 step 2). */
        val BUDGET: Duration = 6.seconds
        private const val PAGE = 50
    }
}

private fun FeedActivityEntry.toPushEntry() = FeedPushEntry(
    kind = kind,
    actors = actors.map { FeedPushActor(mxid = it.mxid, name = it.name, nameWithheld = it.nameWithheld == true) },
    total = total,
    preview = preview,
    sensitive = sensitive,
)
