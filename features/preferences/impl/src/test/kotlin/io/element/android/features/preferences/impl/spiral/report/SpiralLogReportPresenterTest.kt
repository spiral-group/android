/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.rageshake.api.reporter.BugReporter
import io.element.android.features.rageshake.api.reporter.BugReporterListener
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.matrix.api.paths.SessionPaths
import io.element.android.libraries.matrix.test.FakeMatrixClient
import io.element.android.libraries.matrix.test.core.aBuildMeta
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class SpiralLogReportPresenterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `nothing happens until the person asks, and the state says the app`() = runTest {
        val presenter = aPresenter(logs = temporaryFolder.newFolder("logs"))
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            val state = awaitItem()
            assertThat(state.archive).isEqualTo(AsyncAction.Uninitialized)
            assertThat(state.appLine).isEqualTo("Spiral 1.0.5 (105)")
        }
    }

    @Test
    fun `a report zips the log files into the session's cache, which every end of the session deletes`() = runTest {
        val logs = temporaryFolder.newFolder("logs")
        File(logs, "logs.2026-12-19-07.log").writeText("INFO a line")
        val sessionCache = temporaryFolder.newFolder("cache", "session")
        val presenter = aPresenter(logs = logs, sessionCache = sessionCache)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(SpiralLogReportEvent.Report)
            assertThat(awaitItem().archive).isEqualTo(AsyncAction.Loading)
            val archive = (awaitItem().archive as AsyncAction.Success).data
            assertThat(archive.parentFile!!.parentFile!!.parentFile).isEqualTo(sessionCache)
            assertThat(ZipFile(archive).use { zip -> zip.entries().toList().map { it.name } }).containsExactly("logs.2026-12-19-07.log")
        }
    }

    @Test
    fun `a second tap while zipping does nothing, and the report is closed once handled`() = runTest {
        val logs = temporaryFolder.newFolder("logs")
        File(logs, "logs.1.log").writeText("INFO a line")
        val presenter = aPresenter(logs = logs)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            val first = awaitItem()
            first.eventSink(SpiralLogReportEvent.Report)
            val loading = awaitItem()
            assertThat(loading.archive).isEqualTo(AsyncAction.Loading)
            loading.eventSink(SpiralLogReportEvent.Report)
            val done = awaitItem()
            assertThat(done.archive).isInstanceOf(AsyncAction.Success::class.java)
            done.eventSink(SpiralLogReportEvent.Handled)
            assertThat(awaitItem().archive).isEqualTo(AsyncAction.Uninitialized)
            expectNoEvents()
        }
    }

    @Test
    fun `no log file fails, and no empty archive is made`() = runTest {
        val sessionCache = temporaryFolder.newFolder("cache")
        val presenter = aPresenter(logs = temporaryFolder.newFolder("logs"), sessionCache = sessionCache)
        moleculeFlow(RecompositionMode.Immediate) { presenter.present() }.test {
            awaitItem().eventSink(SpiralLogReportEvent.Report)
            assertThat(awaitItem().archive).isEqualTo(AsyncAction.Loading)
            val failure = awaitItem().archive as AsyncAction.Failure
            assertThat(failure.error).isInstanceOf(SpiralLogArchive.NoLogFilesException::class.java)
            assertThat(File(sessionCache, SpiralLogReportFolder.FOLDER).listFiles().orEmpty()).isEmpty()
        }
    }

    @Test
    fun `at the session's start, reports older than a day go`() = runTest {
        val sessionCache = temporaryFolder.newFolder("cache")
        val folder = aFolder(sessionCache)
        val old = File(folder.directory, "${SpiralLogArchive.WORK_DIRECTORY_PREFIX}old").apply { mkdirs() }
        old.setLastModified(System.currentTimeMillis() - 2L * 24 * 60 * 60 * 1000)
        val fresh = File(folder.directory, "${SpiralLogArchive.WORK_DIRECTORY_PREFIX}fresh").apply { mkdirs() }

        SpiralLogReportSessionTask(folder, testCoroutineDispatchers()).run()

        assertThat(old.exists()).isFalse()
        assertThat(fresh.exists()).isTrue()
    }

    private fun aFolder(sessionCache: File) = SpiralLogReportFolder(
        FakeMatrixClient(sessionPaths = SessionPaths(fileDirectory = temporaryFolder.newFolder(), cacheDirectory = sessionCache)),
    )

    private fun TestScope.aPresenter(logs: File, sessionCache: File = temporaryFolder.newFolder()) = SpiralLogReportPresenter(
        bugReporter = LogDirectoryBugReporter(logs),
        reportFolder = aFolder(sessionCache),
        dispatchers = testCoroutineDispatchers(),
        buildMeta = aBuildMeta(applicationName = "Spiral", versionName = "1.0.5", versionCode = 105),
    )
}

/** Only the log directory: Element's report upload isn't Spiral's way. */
private class LogDirectoryBugReporter(private val directory: File) : BugReporter {
    override suspend fun sendBugReport(
        withDevicesLogs: Boolean,
        withCrashLogs: Boolean,
        withScreenshot: Boolean,
        problemDescription: String,
        canContact: Boolean,
        sendPushRules: Boolean,
        ghIssueNumber: Int?,
        listener: BugReporterListener,
    ) = error("Not used")

    override fun logDirectory(): File = directory

    override fun logRootDirectory(): File = directory

    override fun setCurrentTracingLogLevel(logLevel: String) = Unit

    override fun saveLogCat(): File? = null
}
