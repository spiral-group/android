/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.spiralpost.impl.session

import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.spiralpost.api.SpiralElapsedClock

@ContributesBinding(AppScope::class)
class AndroidSpiralElapsedClock : SpiralElapsedClock {
    override fun millis(): Long = SystemClock.elapsedRealtime()
}
