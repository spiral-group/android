/*
 * Copyright 2026 the Spiral authors.
 *
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */

package io.element.android.features.callstab.impl

import android.text.format.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A preview's times as the phone's language has them, in the date formatter's short way, on a Tuesday, 2026-12-22. */
internal object PreviewTimes {
    const val YESTERDAY = "2026-12-21"
    private val sixDaysAgo = LocalDate.of(2026, 12, 16)

    /** [time] is an hour or an ISO date. */
    fun inWords(time: String, locale: Locale): String {
        if (time.count { it == '-' } != 2) return time
        val day = LocalDate.parse(time)
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (day >= sixDaysAgo) "EEE" else "ddMM"), locale).format(day)
    }
}
