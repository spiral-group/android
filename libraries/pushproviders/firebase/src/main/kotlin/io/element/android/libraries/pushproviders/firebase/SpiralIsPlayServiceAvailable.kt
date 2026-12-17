/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.pushproviders.firebase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.services.toolbox.api.strings.StringProvider
import timber.log.Timber

/**
 * A build without the values of a Firebase project has no Firebase: there is no `FirebaseApp` then, and asking for one
 * throws. The same as a phone without the Google Play services.
 */
@ContributesBinding(AppScope::class, replaces = [DefaultIsPlayServiceAvailable::class])
class SpiralIsPlayServiceAvailable(
    private val stringProvider: StringProvider,
    private val defaultIsPlayServiceAvailable: DefaultIsPlayServiceAvailable,
) : IsPlayServiceAvailable {
    override fun isAvailable(): Boolean {
        if (stringProvider.getString(R.string.google_app_id).isBlank()) {
            Timber.w("This build has no Firebase project")
            return false
        }
        return defaultIsPlayServiceAvailable.isAvailable()
    }
}
