/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.androidutils.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.element.android.libraries.androidutils.compat.queryIntentActivitiesCompat
import io.element.android.libraries.core.extensions.runCatchingExceptions
import timber.log.Timber

/**
 * The system share sheet for [target], a file of ours shared through our file provider, without Spiral in it. Spiral refuses an
 * incoming share of its own files (security baseline F4), so offering itself would only end in an error. Our activities that take
 * [target] are read from the PackageManager, so the release id and a later share activity need no name here.
 */
fun createChooserWithoutSpiral(context: Context, target: Intent): Intent {
    val ours = runCatchingExceptions {
        context.packageManager
            .queryIntentActivitiesCompat(Intent(target).setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
    }.getOrElse {
        Timber.w("Could not find our own share activities")
        emptyList()
    }
    return Intent.createChooser(target, null).apply {
        if (ours.isNotEmpty()) putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ours.toTypedArray())
    }
}
