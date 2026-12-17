/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.feed.impl.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.androidutils.json.JsonProvider
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.feed.api.FeedAnswerStore
import io.element.android.libraries.feed.api.FeedDraftStore
import io.element.android.libraries.feed.api.FeedService
import io.element.android.libraries.feed.api.FeedStore
import io.element.android.libraries.feed.api.core.FeedCoreFactory
import io.element.android.libraries.feed.impl.cache.DataStoreFeedAnswerStore
import io.element.android.libraries.feed.impl.cache.DefaultFeedDraftStore
import io.element.android.libraries.feed.impl.cache.FeedPageCache
import io.element.android.libraries.feed.impl.store.DefaultFeedStore
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientObject
import io.element.android.libraries.platformsync.api.SessionStartHook
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.preferences.api.store.SpiralSessionFile
import kotlinx.coroutines.CoroutineScope

@BindingContainer
@ContributesTo(SessionScope::class)
object FeedBindingContainer {
    /** In the session's cache directory, which sign-out deletes. */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesFeedPageCache(matrixClient: MatrixClient, jsonProvider: JsonProvider): FeedPageCache =
        FeedPageCache({ matrixClient.sessionPaths.cacheDirectory }, jsonProvider())

    /** The client's: one lock over the draft's file for the composer and the store ([FeedDraftStores]). */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesFeedDraftStore(drafts: FeedDraftStores, matrixClient: MatrixClient, jsonProvider: JsonProvider): FeedDraftStore =
        drafts.of(matrixClient) { DefaultFeedDraftStore({ matrixClient.sessionPaths.cacheDirectory }, jsonProvider()) }

    /**
     * `session_<hash>_spiral-feed`, the process's one store over it, deleted with the session. The client's ([FeedAnswerStores]): a session
     * graph made anew doesn't read the file again.
     */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesDataStoreFeedAnswerStore(
        answers: FeedAnswerStores,
        dataStores: SpiralSessionDataStores,
        matrixClient: MatrixClient,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        pageCache: FeedPageCache,
    ): DataStoreFeedAnswerStore = answers.of(matrixClient) {
        DataStoreFeedAnswerStore(
            store = dataStores.get(matrixClient.sessionId, SpiralSessionFile.FeedAnswer, sessionCoroutineScope),
            scope = sessionCoroutineScope,
            io = dispatchers.io,
            hasFirstPage = pageCache::exists,
        )
    }

    @Provides
    fun providesFeedAnswerStore(store: DataStoreFeedAnswerStore): FeedAnswerStore = store

    /** So that the session's start makes the store, which reads its file before the settings need it. */
    @Provides
    @IntoSet
    fun providesFeedAnswerStoreStartHook(store: DataStoreFeedAnswerStore): SessionStartHook = store

    /** The client's feed ([FeedStores]). */
    @Provides
    @SingleIn(SessionScope::class)
    fun providesDefaultFeedStore(
        stores: FeedStores,
        matrixClient: MatrixClient,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        service: FeedService,
        drafts: FeedDraftStore,
        coreFactory: FeedCoreFactory,
    ): DefaultFeedStore = stores.of(matrixClient) { DefaultFeedStore(sessionCoroutineScope, dispatchers, service, drafts, coreFactory) }

    @Provides
    fun providesFeedStore(store: DefaultFeedStore): FeedStore = store

    @Provides
    @IntoSet
    fun providesFeedStoreStartHook(store: DefaultFeedStore): SessionStartHook = store
}

/** Each client's [DefaultFeedStore]: a session graph made anew over the client, with a recreated activity, reads nothing again. */
@SingleIn(AppScope::class)
@Inject
class FeedStores : PerClientObject<DefaultFeedStore>()

/** Each client's [DataStoreFeedAnswerStore]: the answer given in one graph is the next one's. */
@SingleIn(AppScope::class)
@Inject
class FeedAnswerStores : PerClientObject<DataStoreFeedAnswerStore>()

/** Each client's draft store: its lock covers the composer of whichever graph and the client's store. */
@SingleIn(AppScope::class)
@Inject
class FeedDraftStores : PerClientObject<FeedDraftStore>()
