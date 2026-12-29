/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.zacsweers.metro.Inject
import io.element.android.features.rageshake.api.reporter.BugReporter
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.core.meta.BuildMeta
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/** «Report a problem» without a rageshake server: the app's logs zipped for a mail to support (1.0.5, operator 2026-12-18). */
data class SpiralLogReportState(
    /** The archive on its way to the mail: being made, made, or failed. */
    val archive: AsyncAction<File>,
    /** The app, its version and build, for the mail's last line. */
    val appLine: String,
    val eventSink: (SpiralLogReportEvent) -> Unit,
)

sealed interface SpiralLogReportEvent {
    /** Zip the logs. A tap while they are zipped does nothing. */
    data object Report : SpiralLogReportEvent

    /** The mail was opened, or the failure told: the report is done. */
    data object Handled : SpiralLogReportEvent
}

/**
 * Makes the archive in the session's report folder ([SpiralLogReportFolder]). It stays there after the mail opens, as a mail app may read
 * it later than its screen closes (a mail sent from the outbox once online): until the next report, the session's end, or a day.
 */
@Inject
class SpiralLogReportPresenter(
    private val bugReporter: BugReporter,
    private val reportFolder: SpiralLogReportFolder,
    private val dispatchers: CoroutineDispatchers,
    private val buildMeta: BuildMeta,
) : Presenter<SpiralLogReportState> {
    @Composable
    override fun present(): SpiralLogReportState {
        val coroutineScope = rememberCoroutineScope()
        var archive by remember { mutableStateOf<AsyncAction<File>>(AsyncAction.Uninitialized) }
        val appLine = remember { SpiralLogReportMail.appLine(buildMeta) }

        fun handle(event: SpiralLogReportEvent) {
            when (event) {
                SpiralLogReportEvent.Report -> {
                    if (archive.isLoading()) return
                    archive = AsyncAction.Loading
                    coroutineScope.launch {
                        archive = runCatchingExceptions {
                            withContext(dispatchers.io) {
                                SpiralLogArchive.make(SpiralLogArchive.logFiles(bugReporter.logDirectory()), reportFolder.directory)
                            }
                        }.fold(
                            onSuccess = { AsyncAction.Success(it) },
                            onFailure = {
                                Timber.w("The logs couldn't be zipped for a report: ${it.javaClass.simpleName}")
                                AsyncAction.Failure(it)
                            },
                        )
                    }
                }
                SpiralLogReportEvent.Handled -> archive = AsyncAction.Uninitialized
            }
        }

        return SpiralLogReportState(archive = archive, appLine = appLine, eventSink = ::handle)
    }
}
