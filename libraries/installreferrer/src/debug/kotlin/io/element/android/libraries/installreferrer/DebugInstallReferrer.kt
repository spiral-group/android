/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.installreferrer

import android.content.Context
import io.element.android.features.links.api.ReferrerResult
import java.io.File

/**
 * Debug builds only (the release source set returns null): Play gives no referrer to an app it didn't install, so a walk writes one
 * where Play's answer would come in, and everything after Play is the real thing. Read once and deleted:
 *
 * ```
 * adb shell run-as <package> sh -c 'mkdir -p files && echo -n "spiral_invite=<token>" > files/spiral-debug-install-referrer'
 * ```
 */
internal fun debugInstallReferrer(context: Context): ReferrerResult? {
    val file = File(context.filesDir, "spiral-debug-install-referrer")
    if (!file.exists()) return null
    val referrer = file.readText().trim()
    file.delete()
    return ReferrerResult.Play(referrer = referrer, clickSeconds = 0)
}
