/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.spiral.timeline

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CallLengthTest {
    @Test
    fun `how long it was`() {
        assertThat(140.seconds.inWords()).isEqualTo("2m 20s")
        assertThat(1.minutes.inWords()).isEqualTo("1m")
        assertThat((1.hours + 5.seconds).inWords()).isEqualTo("1h 5s")
        assertThat((25.hours + 1.minutes + 1.seconds).inWords()).isEqualTo("25h 1m 1s")
        assertThat(2.hours.inWords()).isEqualTo("2h")
        assertThat(29_999.milliseconds.inWords()).isEqualTo("29s")
        assertThat(999.milliseconds.inWords()).isEqualTo("0s")
        assertThat(Duration.ZERO.inWords()).isEqualTo("0s")
    }

    private fun Duration.inWords(): String {
        val length = CallLength.of(this)
        return listOfNotNull(length.hours?.let { "${it}h" }, length.minutes?.let { "${it}m" }, length.seconds?.let { "${it}s" }).joinToString(" ")
    }
}
