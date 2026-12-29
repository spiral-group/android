/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.tests.konsist

import com.google.common.truth.Truth.assertThat
import com.lemonappdev.konsist.api.Konsist
import org.junit.Test

/** A day beside its month's name is made by MonthCase: `java.time` alone says «26 грудень» on a phone, and no test on the computer can see it. */
class KonsistSpiralMonthCaseTest {
    private val files = Konsist.scopeFromProduction().files.filter { it.name != "MonthCase" }

    @Test
    fun `the language's own date comes from MonthCase`() {
        assertThat(files.filter { "DateTimeFormatter.ofLocalizedDate" in it.text }.map { it.name }).isEmpty()
    }

    @Test
    fun `a pattern with a day and a month's name goes to MonthCase`() {
        val dayAndMonth = Regex(""""[^"\n]*(d[^"\n]*MMM|MMM[^"\n]*d)[^"\n]*"""")
        val users = files.filter { dayAndMonth.containsMatchIn(it.text) && "DateTimeFormatter.ofPattern" in it.text }
        // Both use both: java.time for a clock, a weekday or a month without its day, MonthCase for the rest
        assertThat(users.associate { it.name to Regex("MonthCase\\.of").findAll(it.text).count() })
            .containsExactly("DateTimeFormatters", 3, "MediaViewerDay", 2)
    }
}
