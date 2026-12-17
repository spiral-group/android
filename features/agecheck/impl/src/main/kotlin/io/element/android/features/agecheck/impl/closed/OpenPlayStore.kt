/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.agecheck.impl.closed

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import io.element.android.libraries.androidutils.system.openGooglePlay

/** Play itself: Google names no page in it for the age, and no link to one. The app's own page where Play can't be opened so. */
internal fun Context.openPlayStore() {
    try {
        startActivity(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(PLAY_STORE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        openGooglePlay(packageName)
    }
}

private const val PLAY_STORE = "com.android.vending"
