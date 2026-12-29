/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import java.io.File
import io.element.android.libraries.androidutils.R as AndroidUtilsR

@OptIn(ExperimentalTestApi::class)
class SpiralLogReportViewTest : RobolectricTest() {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val archive = File("Spiral-logs-2026-12-19.zip")
    private val uri = "content://md.spiral.messenger.fileprovider/cache/spiral-log-report-1/Spiral-logs-2026-12-19.zip".toUri()

    @Test
    fun `without a mail app the person is told so, and nothing is zipped`() {
        val events = EventsRecorder<SpiralLogReportEvent>(expectEvents = false)

        reportProblem(context, aState(eventSink = events))

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(AndroidUtilsR.string.error_no_compatible_app_found))
    }

    @Test
    fun `with a mail app the logs are zipped`() {
        mailApp(GMAIL)
        val events = EventsRecorder<SpiralLogReportEvent>()

        reportProblem(context, aState(eventSink = events))

        events.assertSingle(SpiralLogReportEvent.Report)
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
    }

    @Test
    fun `a failed archive says so, and the report is done`() = runAndroidComposeUiTest<ComponentActivity> {
        val events = EventsRecorder<SpiralLogReportEvent>()
        setSafeContent { SpiralLogReportView(aState(archive = AsyncAction.Failure(SpiralLogArchive.NoLogFilesException()), eventSink = events)) }
        waitForIdle()

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(CommonStrings.common_failed))
        events.assertSingle(SpiralLogReportEvent.Handled)
    }

    @Test
    fun `the one mail app gets the mail with the archive`() {
        mailApp(GMAIL)
        val started = Starts(context)

        openMail(started, archive, "Subject", "Body") { uri }

        val mail = started.intents.single()
        assertThat(mail.component).isEqualTo(GMAIL)
        assertThat(mail.clipData!!.getItemAt(0).uri).isEqualTo(uri)
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)
    }

    @Test
    fun `an archive the file provider can't reach says Failed, and nothing starts`() {
        mailApp(GMAIL)
        val started = Starts(context)

        openMail(started, archive, "Subject", "Body") { throw IllegalArgumentException("outside the provider's paths") }

        assertThat(started.intents).isEmpty()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(CommonStrings.common_failed))
    }

    @Test
    fun `a mail app gone since the tap is told as no mail app`() {
        val started = Starts(context)

        openMail(started, archive, "Subject", "Body") { uri }

        assertThat(started.intents).isEmpty()
        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(AndroidUtilsR.string.error_no_compatible_app_found))
    }

    @Test
    fun `a mail app that refuses the start says Failed instead of a crash`() {
        mailApp(GMAIL)
        val refusing = Starts(context, failure = SecurityException("Permission Denial: not exported"))

        openMail(refusing, archive, "Subject", "Body") { uri }

        assertThat(ShadowToast.getTextOfLatestToast()).isEqualTo(context.getString(CommonStrings.common_failed))
    }

    private fun aState(archive: AsyncAction<File> = AsyncAction.Uninitialized, eventSink: (SpiralLogReportEvent) -> Unit = {}) =
        SpiralLogReportState(archive = archive, appLine = "Spiral 1.0.5 (105)", eventSink = eventSink)

    private fun mailApp(app: ComponentName) {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = app.packageName
                name = app.className
            }
        }
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_SENDTO, "mailto:".toUri()), info)
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_SEND).setType("application/zip"), info)
    }

    /** What was started from it, or [failure] thrown at the start. */
    private class Starts(base: Context, private val failure: RuntimeException? = null) : ContextWrapper(base) {
        val intents = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            failure?.let { throw it }
            intents += intent
        }
    }

    private companion object {
        val GMAIL = ComponentName("com.google.android.gm", "com.google.android.gm.ComposeActivityGmailExternal")
    }
}
