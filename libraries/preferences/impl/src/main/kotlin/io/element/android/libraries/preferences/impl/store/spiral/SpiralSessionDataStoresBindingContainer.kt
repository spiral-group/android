/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.preferences.impl.store.spiral

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.preferences.api.store.SpiralSessionDataStores
import io.element.android.libraries.sessionstorage.api.SessionRemovalCleanup
import io.element.android.libraries.sessionstorage.api.SessionStore
import kotlinx.coroutines.CoroutineScope

@BindingContainer
@ContributesTo(AppScope::class)
object SpiralSessionDataStoresBindingContainer {
    @Provides
    @SingleIn(AppScope::class)
    fun providesDefaultSpiralSessionDataStores(
        @ApplicationContext context: Context,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        // The session store runs this one's cleanup: asked for lazily, so the two can be made
        sessionStore: () -> SessionStore,
    ): DefaultSpiralSessionDataStores = DefaultSpiralSessionDataStores(
        // Where preferencesDataStoreFile puts every DataStore of the app
        directory = { context.preferencesDataStoreFile("x").parentFile!! },
        appScope = appCoroutineScope,
        io = dispatchers.io,
        signedInUserIds = { sessionStore().getAllSessions().map { it.userId } },
    )

    @Provides
    fun providesSpiralSessionDataStores(dataStores: DefaultSpiralSessionDataStores): SpiralSessionDataStores = dataStores

    @Provides
    @IntoSet
    fun providesSpiralSessionFilesCleanup(dataStores: DefaultSpiralSessionDataStores): SessionRemovalCleanup = dataStores
}
