/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.ui.spiral.SpiralSessionTask
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where log reports are made: the session's own cache folder, under the app's cache, which the file provider covers. Every end of the
 * session (a sign-out, a deletion, a session taken away) deletes it (`RustMatrixClient.deleteSessionDirectory`), and the archives with it;
 * a report a day old goes at the next session's start ([SpiralLogReportSessionTask]), and each new report removes the ones before it.
 */
@SingleIn(SessionScope::class)
@Inject
class SpiralLogReportFolder(matrixClient: MatrixClient) {
    val directory: File = File(matrixClient.sessionPaths.cacheDirectory, FOLDER)

    companion object {
        const val FOLDER = "spiral-log-reports"
    }
}

/** With the session: log reports older than a day go ([SpiralLogArchive.LEFTOVER_AGE]). */
@ContributesIntoSet(SessionScope::class, binding = binding<SpiralSessionTask>())
class SpiralLogReportSessionTask(
    private val folder: SpiralLogReportFolder,
    private val dispatchers: CoroutineDispatchers,
) : SpiralSessionTask {
    override suspend fun run() = withContext(dispatchers.io) { SpiralLogArchive.removeOld(folder.directory) }
}
