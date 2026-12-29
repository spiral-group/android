/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.messages.impl.timeline

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.dateformatter.test.FakeDateFormatter
import org.junit.Test

/** The «Message text size» page's sample says «today» in the phone's language (the page is Spiral's since the operator's 2026-12-21 word). */
class TimelineSampleDayTest {
    @Test
    fun `the sample's day separator is today's relative day from the date formatter`() {
        val asked = mutableListOf<Pair<DateFormatterMode, Boolean>>()
        val renderer = DefaultTimelineSampleRenderer(
            dateFormatter = FakeDateFormatter { _, mode, useRelative ->
                asked += mode to useRelative
                "Сьогодні"
            },
        )
        assertThat(renderer.formattedToday()).isEqualTo("Сьогодні")
        assertThat(asked).containsExactly(DateFormatterMode.Day to true)
    }
}
