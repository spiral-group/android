/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import io.element.android.appconfig.SpiralEnvironment
import io.element.android.libraries.androidutils.R
import io.element.android.libraries.androidutils.system.toast

/** An empty mail to us in the person's mail app, as from About: what it is about is theirs to say. */
internal fun Context.writeToSupport() {
    try {
        startActivity(Intent(Intent.ACTION_SENDTO, "mailto:${SpiralEnvironment.SUPPORT_EMAIL}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        toast(R.string.error_no_compatible_app_found)
    }
}
