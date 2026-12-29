/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.preferences.impl.spiral.report

import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import io.element.android.libraries.androidutils.compat.queryIntentActivitiesCompat
import io.element.android.libraries.core.meta.BuildMeta

/**
 * The mail that takes the log archive to support (1.0.5, operator 2026-12-18; iOS `SpiralLogReport`): the person reads it in their
 * own mail app and sends it themself.
 */
internal object SpiralLogReportMail {
    private val MAILTO = "mailto:".toUri()
    private const val ZIP = "application/zip"

    /**
     * A mail to [recipient] with [archive] attached. The app the person picks may read the archive and nothing else: a read grant, no
     * write, no persistable or prefix grant. No `mailto:` selector: from API 37 an intent with one reaches only an app whose filter
     * takes both it and the selector, and no mail app's does (Gmail's on the emulator, 2026-12-19); [launchIntent] keeps it to mail
     * apps instead.
     */
    fun intent(archive: Uri, recipient: String, subject: String, body: String): Intent = Intent(Intent.ACTION_SEND)
        .setType(ZIP)
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(recipient))
        .putExtra(Intent.EXTRA_SUBJECT, subject)
        .putExtra(Intent.EXTRA_TEXT, body)
        .putExtra(Intent.EXTRA_STREAM, archive)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply {
            // The grant goes with the clip: the chooser hands it on to the app picked
            clipData = ClipData.newRawUri(null, archive)
        }

    /** Whether an app here sends mail with an attachment (the module's manifest asks to see such apps). */
    fun hasMailApp(packageManager: PackageManager, ownPackage: String): Boolean = mailApps(packageManager, ownPackage).isNotEmpty()

    /**
     * What to start for [mail]: nothing with no mail app; the one mail app itself; with several, the share sheet with every other app
     * that takes a zip left out, Spiral too. A mail app answers `mailto:` and takes a zip sent to it.
     */
    fun launchIntent(packageManager: PackageManager, ownPackage: String, mail: Intent): Intent? {
        val mailApps = mailApps(packageManager, ownPackage)
        return when (mailApps.size) {
            0 -> null
            1 -> Intent(mail).setComponent(mailApps.single())
            else -> Intent.createChooser(mail, null)
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, (zipTakers(packageManager) - mailApps.toSet()).toTypedArray())
        }
    }

    private fun mailApps(packageManager: PackageManager, ownPackage: String): List<ComponentName> {
        val mailPackages = packageManager.queryIntentActivitiesCompat(Intent(Intent.ACTION_SENDTO, MAILTO), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .toSet()
        return zipTakers(packageManager).filter { it.packageName in mailPackages && it.packageName != ownPackage }
    }

    private fun zipTakers(packageManager: PackageManager): List<ComponentName> =
        packageManager.queryIntentActivitiesCompat(Intent(Intent.ACTION_SEND).setType(ZIP), PackageManager.MATCH_DEFAULT_ONLY)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }

    /** Room for the person's words, then the build and the system, for support. No account or device ID: the logs carry those. */
    fun body(intro: String, app: String, androidRelease: String, sdk: Int): String = "$intro\n\n\n—\n$app, Android $androidRelease (API $sdk)"

    fun appLine(buildMeta: BuildMeta): String = "${buildMeta.applicationName} ${buildMeta.versionName} (${buildMeta.versionCode})"
}
