/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.ftue.impl.spiral

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.A_SESSION_ID
import io.element.android.libraries.sessionstorage.test.InMemorySessionStore
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SpiralSignInMomentTest {
    // The process started 60 s after boot; it is now 100 s after boot, 1_000_000 ms on the wall clock: it started at 960_000
    private fun signedInAt(millis: Long) = isSinceProcessStart(
        signedInAtMillis = millis,
        nowMillis = 1_000_000,
        elapsedRealtime = 100_000,
        processStartElapsedRealtime = 60_000,
    )

    @Test
    fun `a sign-in from the process's start on is in this process`() {
        assertThat(signedInAt(960_000)).isTrue()
        assertThat(signedInAt(990_000)).isTrue()
    }

    @Test
    fun `a sign-in before the process started is not`() {
        assertThat(signedInAt(959_999)).isFalse()
        assertThat(signedInAt(0)).isFalse()
    }

    @Test
    fun `a session the store doesn't have is not signed in in this process`() = runTest {
        assertThat(DefaultSpiralSignInMoment(InMemorySessionStore()).isInThisProcess(A_SESSION_ID)).isFalse()
    }
}
