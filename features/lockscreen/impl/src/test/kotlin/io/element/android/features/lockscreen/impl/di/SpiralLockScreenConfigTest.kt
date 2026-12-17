/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.lockscreen.impl.di

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Duration

/** Spiral's app lock (plan-changes-2026-11-25 § 3.4, security baseline F16/N9): locked the moment the app leaves the foreground, as on iPhone. */
class SpiralLockScreenConfigTest {
    @Test
    fun `the app lock has no grace period`() {
        assertThat(LockScreenConfigBindingContainer.providesLockScreenConfig().gracePeriod).isEqualTo(Duration.ZERO)
    }
}
