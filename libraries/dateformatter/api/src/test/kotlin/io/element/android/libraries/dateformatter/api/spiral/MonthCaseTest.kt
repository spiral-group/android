/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.libraries.dateformatter.api.spiral

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

class MonthCaseTest {
    private val day = LocalDateTime.of(2026, 5, 3, 14, 5)

    @Test
    fun `a quoted word keeps its letters and a number of a month stays a number`() {
        fun written(pattern: String) = MonthCase.ofPattern(pattern, Locale.UK).format(day)
        assertThat(written("d 'MMMM' MMMM''yy")).isEqualTo("3 MMMM May'26")
        assertThat(written("dd.MM.yyyy")).isEqualTo("03.05.2026")
        assertThat(written("MMM")).isEqualTo("May")
    }

    @Test
    fun `the language's own date is the one java time has where its months are right`() {
        for (locale in listOf(Locale.UK, Locale.US, Locale.GERMANY, Locale.JAPAN)) {
            assertThat(MonthCase.ofLocalized(FormatStyle.LONG, time = null, locale).format(day))
                .isEqualTo(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(day))
            assertThat(MonthCase.ofLocalized(FormatStyle.MEDIUM, FormatStyle.SHORT, locale).format(day))
                .isEqualTo(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale).format(day))
        }
    }
}
