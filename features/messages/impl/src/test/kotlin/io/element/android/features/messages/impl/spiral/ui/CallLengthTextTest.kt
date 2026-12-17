/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.spiral.ui

import com.google.common.truth.Truth.assertThat
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import java.util.Locale
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** W3 § 9's lengths, with ICU's narrow units. */
class CallLengthTextTest : RobolectricTest() {
    @Test
    fun `zero units are dropped, fractions cut, hours never roll into days`() {
        val cases = mapOf(
            2.minutes + 20.seconds + 900.milliseconds to "2m 20s",
            1.minutes to "1m",
            29.seconds to "29s",
            1.hours + 5.seconds to "1h 5s",
            25.hours + 1.minutes + 1.seconds to "25h 1m 1s",
            0.seconds to "0s",
            400.milliseconds to "0s",
        )
        cases.forEach { (length, text) -> assertThat(formatCallLength(length, Locale.US)).isEqualTo(text) }
    }
}
