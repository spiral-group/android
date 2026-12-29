/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.spiral.strings.SpiralStrings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import io.element.android.libraries.androidutils.R as AndroidUtilsR

/** How long zipping may take before «Loading…» shows: a quick one doesn't flash a dialog. */
private val LOADING_DELAY = 250.milliseconds

/**
 * What the report shows over the settings: «Loading…» while the logs are zipped, then the mail app the person picks with the archive
 * attached; «Failed» when nothing could be zipped (iOS shows the same).
 */
@Composable
fun SpiralLogReportView(state: SpiralLogReportState) {
    val context = LocalContext.current
    when (val archive = state.archive) {
        AsyncAction.Loading -> {
            // A preview has no time to wait: it shows the dialog at once
            val inPreview = LocalInspectionMode.current
            var isShown by remember { mutableStateOf(inPreview) }
            LaunchedEffect(Unit) {
                delay(LOADING_DELAY)
                isShown = true
            }
            if (isShown) ProgressDialog(text = stringResource(CommonStrings.common_loading))
        }
        is AsyncAction.Success -> {
            val subject = stringResource(SpiralStrings.screen_report_problem_mail_subject)
            val body = SpiralLogReportMail.body(
                intro = stringResource(SpiralStrings.screen_report_problem_mail_body),
                app = state.appLine,
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                sdk = Build.VERSION.SDK_INT,
            )
            LaunchedEffect(archive) {
                openMail(context, archive.data, subject, body)
                state.eventSink(SpiralLogReportEvent.Handled)
            }
        }
        is AsyncAction.Failure -> LaunchedEffect(archive) {
            Toast.makeText(context, CommonStrings.common_failed, Toast.LENGTH_SHORT).show()
            state.eventSink(SpiralLogReportEvent.Handled)
        }
        else -> Unit
    }
}

/** A tap on «Report a problem»: the logs are zipped only when a mail app can take them; without one, the person is told so. */
fun reportProblem(context: Context, state: SpiralLogReportState) {
    if (SpiralLogReportMail.hasMailApp(context.packageManager, context.packageName)) {
        state.eventSink(SpiralLogReportEvent.Report)
    } else {
        Toast.makeText(context, AndroidUtilsR.string.error_no_compatible_app_found, Toast.LENGTH_LONG).show()
    }
}

internal fun openMail(
    context: Context,
    archive: File,
    subject: String,
    body: String,
    uriFor: (File) -> Uri = { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", it) },
) {
    try {
        val uri = uriFor(archive)
        val mail = SpiralLogReportMail.intent(uri, SpiralEnvironment.SUPPORT_EMAIL, subject, body)
        val start = SpiralLogReportMail.launchIntent(context.packageManager, context.packageName, mail)
            ?: throw ActivityNotFoundException("no mail app")
        context.startActivity(start)
    } catch (e: IllegalArgumentException) {
        // The archive isn't where the file provider reaches
        Timber.w("The log report couldn't be shared: ${e.javaClass.simpleName}")
        Toast.makeText(context, CommonStrings.common_failed, Toast.LENGTH_SHORT).show()
    } catch (e: SecurityException) {
        // The one mail app, started by name, refused it (an activity no longer exported, a profile's policy)
        Timber.w("The mail app refused the log report: ${e.javaClass.simpleName}")
        Toast.makeText(context, CommonStrings.common_failed, Toast.LENGTH_SHORT).show()
    } catch (_: ActivityNotFoundException) {
        Timber.w("No mail app took the log report")
        Toast.makeText(context, AndroidUtilsR.string.error_no_compatible_app_found, Toast.LENGTH_LONG).show()
    }
}

@PreviewsDayNight
@Composable
internal fun SpiralLogReportViewPreview() = ElementPreview {
    // What shows while the logs are zipped, past the first 250 ms
    SpiralLogReportView(SpiralLogReportState(archive = AsyncAction.Loading, appLine = "Spiral 1.0.5 (105)", eventSink = {}))
}
