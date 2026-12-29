/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class SpiralLogReportMailTest : RobolectricTest() {
    private val archive = "content://md.spiral.messenger.fileprovider/cache/spiral-log-report-1/Spiral-logs-2026-12-19.zip".toUri()

    @Test
    fun `the mail goes to support with the archive, the subject and the body`() {
        val mail = SpiralLogReportMail.intent(archive, recipient = "support@spiral.md", subject = "Subject", body = "Body")

        assertThat(mail.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(mail.type).isEqualTo("application/zip")
        assertThat(mail.getStringArrayExtra(Intent.EXTRA_EMAIL)).asList().containsExactly("support@spiral.md")
        assertThat(mail.getStringExtra(Intent.EXTRA_SUBJECT)).isEqualTo("Subject")
        assertThat(mail.getStringExtra(Intent.EXTRA_TEXT)).isEqualTo("Body")
        assertThat(IntentCompat.getParcelableExtra(mail, Intent.EXTRA_STREAM, android.net.Uri::class.java)).isEqualTo(archive)
        assertThat(mail.clipData!!.itemCount).isEqualTo(1)
        assertThat(mail.clipData!!.getItemAt(0).uri).isEqualTo(archive)
        // The app may read the archive, and nothing more: no write, persistable or prefix grant
        assertThat(mail.flags).isEqualTo(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // No selector: from API 37 an intent with one reaches only an app whose filter takes both, and no mail app's does
        assertThat(mail.selector).isNull()
        assertThat(mail.component).isNull()
    }

    @Test
    fun `no mail app, nothing to start`() {
        assertThat(SpiralLogReportMail.hasMailApp(packageManager, OURS)).isFalse()
        // An app that takes a zip but sends no mail is no mail app
        sends(DRIVE)
        assertThat(SpiralLogReportMail.hasMailApp(packageManager, OURS)).isFalse()
        assertThat(SpiralLogReportMail.launchIntent(packageManager, OURS, mail())).isNull()
        // Nor one that answers mailto: and takes no attachment
        mails(NOTES)
        assertThat(SpiralLogReportMail.hasMailApp(packageManager, OURS)).isFalse()
    }

    @Test
    fun `one mail app gets the mail itself, with the read grant only`() {
        sends(DRIVE)
        mails(GMAIL)
        sends(GMAIL)
        assertThat(SpiralLogReportMail.hasMailApp(packageManager, OURS)).isTrue()

        val start = SpiralLogReportMail.launchIntent(packageManager, OURS, mail())!!

        assertThat(start.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(start.component).isEqualTo(GMAIL)
        assertThat(start.selector).isNull()
        assertThat(start.flags).isEqualTo(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertThat(start.clipData!!.getItemAt(0).uri).isEqualTo(archive)
    }

    @Test
    fun `several mail apps share a chooser that leaves out every other app, Spiral too`() {
        listOf(DRIVE, OUR_SHARE).forEach(::sends)
        listOf(GMAIL, OUTLOOK).forEach {
            mails(it)
            sends(it)
        }

        val chooser = SpiralLogReportMail.launchIntent(packageManager, OURS, mail())!!

        assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
        val target = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertThat(target.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(target.component).isNull()
        assertThat(target.selector).isNull()
        val left = chooser.getParcelableArrayExtra(Intent.EXTRA_EXCLUDE_COMPONENTS)!!.toList()
        assertThat(left).containsExactly(DRIVE, OUR_SHARE)
        // The chooser hands the grant on to the app the person picks, and to no other
        assertThat(chooser.flags and GRANTS).isEqualTo(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertThat(chooser.clipData!!.getItemAt(0).uri).isEqualTo(archive)
    }

    @Test
    fun `the body leaves room for the person's words, then the app and the system`() {
        assertThat(SpiralLogReportMail.body(intro = "Please describe.", app = "Spiral 1.0.5 (105)", androidRelease = "16", sdk = 36))
            .isEqualTo("Please describe.\n\n\n—\nSpiral 1.0.5 (105), Android 16 (API 36)")
    }

    @Test
    fun `the app line is the name, the version and the build`() {
        val buildMeta = BuildMeta(
            buildType = BuildType.RELEASE,
            isDebuggable = false,
            applicationName = "Spiral",
            productionApplicationName = "Spiral",
            desktopApplicationName = "Spiral",
            applicationId = "md.spiral.messenger",
            isEnterpriseBuild = false,
            lowPrivacyLoggingEnabled = false,
            versionName = "1.0.5",
            versionCode = 105,
            gitRevision = "",
            gitBranchName = "",
            flavorDescription = "",
            flavorShortDescription = "",
        )
        assertThat(SpiralLogReportMail.appLine(buildMeta)).isEqualTo("Spiral 1.0.5 (105)")
    }

    private val packageManager get() = ApplicationProvider.getApplicationContext<android.content.Context>().packageManager

    private fun mail() = SpiralLogReportMail.intent(archive, "support@spiral.md", "Subject", "Body")

    /** [app] answers `mailto:`. */
    private fun mails(app: ComponentName) =
        shadowOf(packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_SENDTO, "mailto:".toUri()), app.resolveInfo())

    /** [app] takes a zip sent to it. */
    private fun sends(app: ComponentName) =
        shadowOf(packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_SEND).setType("application/zip"), app.resolveInfo())

    private fun ComponentName.resolveInfo() = ResolveInfo().apply {
        activityInfo = ActivityInfo().apply {
            packageName = this@resolveInfo.packageName
            name = className
        }
    }

    private companion object {
        const val OURS = "md.spiral.messenger"
        val OUR_SHARE = ComponentName(OURS, "io.element.android.features.share.impl.ShareActivity")
        val GMAIL = ComponentName("com.google.android.gm", "com.google.android.gm.ComposeActivityGmailExternal")
        val OUTLOOK = ComponentName("com.microsoft.office.outlook", "com.microsoft.office.outlook.compose.ComposeLauncherActivity")
        val DRIVE = ComponentName("com.google.android.apps.docs", "com.google.android.apps.docs.common.shareitem.UploadMenuActivity")
        val NOTES = ComponentName("com.example.notes", "com.example.notes.MailtoActivity")
        const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }
}
