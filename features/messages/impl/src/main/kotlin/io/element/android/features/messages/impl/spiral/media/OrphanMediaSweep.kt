/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.media

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.spiral.PerClientObject
import io.element.android.libraries.mediaupload.api.MediaPreProcessor
import io.element.android.libraries.platformsync.api.SessionStartHook
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import kotlin.time.Duration.Companion.hours

/**
 * Every send deletes only the files it made, by path (PreviewFiles, the media sender, avatars), and nobody empties a shared folder.
 * What a process death mid-send or an unfinished edit leaves behind is removed here, at the start of a session, once it is more than a
 * day old, as nothing still uses a file that old: the pre-processor's own (its uploads folder, its temporary files) and the edited
 * pictures.
 *
 * One per Matrix client ([OrphanMediaSweeps]): a session graph made anew with a recreated activity sweeps nothing again.
 */
class OrphanMediaSweep(
    @ApplicationContext private val context: Context,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val systemClock: SystemClock,
    private val mediaPreProcessor: MediaPreProcessor,
) : SessionStartHook {
    override fun onSessionStarted() {
        sessionCoroutineScope.launch(dispatchers.io) {
            val now = systemClock.epochMillis()
            val removed = mediaPreProcessor.removeOrphans(now, MAX_AGE.inWholeMilliseconds) +
                sweep(folders = listOf(File(context.cacheDir, EDITED_MEDIA)), now = now)
            if (removed > 0) Timber.d("Removed $removed orphan media file(s)")
        }
    }

    override fun onSessionEnded() = Unit

    companion object {
        /** `DefaultAttachmentImageEditor`'s folder. */
        private const val EDITED_MEDIA = "edited-media"
        private val MAX_AGE = 24.hours

        /** Deletes the files in [folders] last changed more than a day before [now]; how many it deleted. */
        internal fun sweep(folders: List<File>, now: Long): Int = folders
            .flatMap { it.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && now - it.lastModified() > MAX_AGE.inWholeMilliseconds }
            .count { it.delete() }
    }
}

/** Each client's [OrphanMediaSweep], made by the first session graph over it. */
@SingleIn(AppScope::class)
@Inject
class OrphanMediaSweeps : PerClientObject<OrphanMediaSweep>()

@BindingContainer
@ContributesTo(SessionScope::class)
object OrphanMediaSweepBindingContainer {
    @Provides
    @IntoSet
    fun providesOrphanMediaSweep(
        sweeps: OrphanMediaSweeps,
        matrixClient: MatrixClient,
        @ApplicationContext context: Context,
        @SessionCoroutineScope sessionCoroutineScope: CoroutineScope,
        dispatchers: CoroutineDispatchers,
        systemClock: SystemClock,
        mediaPreProcessor: MediaPreProcessor,
    ): SessionStartHook = sweeps.of(matrixClient) { OrphanMediaSweep(context, sessionCoroutineScope, dispatchers, systemClock, mediaPreProcessor) }
}
