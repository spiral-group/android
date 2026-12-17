/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralcatalog.impl.data

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import java.util.concurrent.atomic.AtomicBoolean

/**
 * When a session's screens start: reads the kept titles into memory (the chat's rows never read the file), then the catalogue once a
 * launch (I7 § 2.5; iOS fetches it at session start), so the chat's `tpl-` cards have the titles before anyone opens the catalogue: each
 * read keeps them ([SpiralCatalogStore.load]). A read that didn't land is tried again with the session's next start; a recreated activity
 * doesn't fetch it twice ([CatalogTitlesRead]).
 */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class CatalogTitlesAtSessionStart(
    private val store: SpiralCatalogStore,
    private val titles: DataStoreSpiralCatalogTitles,
    private val read: CatalogTitlesRead,
) : SpiralSessionTask {
    override suspend fun run() {
        // The kept titles first, from the file, so the chat's rows have them before the network answers
        titles.warm()
        if (read.isDone.get()) return
        if (store.load() is SpiralCatalogLoad.Loaded) read.isDone.set(true)
    }
}

/** Whether this launch has read the catalogue already. */
@SingleIn(AppScope::class)
@Inject
class CatalogTitlesRead {
    val isDone = AtomicBoolean(false)
}
